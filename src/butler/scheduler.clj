(ns butler.scheduler
  "Cron-like scheduler for recurring tasks and automations."
  (:require [clojure.edn :as edn]
            [clojure.java.io :as io]
            [clojure.pprint :as pprint]
            [clojure.core.async :as async :refer [go <! >! timeout chan close!]]
            [butler.profiles :as profiles]))

(def ^:private schedules (atom {}))
(def ^:private running (atom true))

(defn parse-cron
  "Simple cron expression parser. Supports:
   - 'every <n> <unit>' (minute, hour, day)
   - 'daily at <HH:MM>'
   - 'hourly'
   Very basic — not a full cron parser."
  [expr]
  (cond
    (re-find #"every (\d+) (minute|hour|day)s?" expr)
    (let [[_ n unit] (re-find #"every (\d+) (minute|hour|day)s?" expr)
          ms (* (Long/parseLong n)
                (case unit
                  "minute" 60000
                  "hour" 3600000
                  "day" 86400000))]
      {:interval-ms ms :type :interval})
    (re-find #"daily at (\d+):(\d+)" expr)
    (let [[_ h m] (re-find #"daily at (\d+):(\d+)" expr)]
      {:type :daily :hour (Long/parseLong h) :minute (Long/parseLong m)})
    (= expr "hourly")
    {:interval-ms 3600000 :type :interval}
    :else {:type :unknown :raw expr}))

(defn register-task!
  "Register a recurring task.
   task: {:name :cron :action fn :profile \"default\"}"
  [task]
  (let [name (:name task)]
    (swap! schedules assoc name task)
    name))

(defn unregister-task! [name]
  (swap! schedules dissoc name))

(defn list-tasks []
  (vals @schedules))

(defn- should-run? [task]
  (let [cron (parse-cron (:cron task))]
    (case (:type cron)
      :interval true
      :daily (let [now (java.time.LocalTime/now)]
               (and (= (:hour cron) (.getHour now))
                    (= (:minute cron) (.getMinute now))))
      false)))

(defn- execute-task [task]
  (try
    ((:action task))
    (catch Exception e
      (println "Scheduler task failed:" (:name task) (.getMessage e)))))

(defn start!
  "Start the scheduler loop in a background thread."
  []
  (alter-var-root #'running (constantly true))
  (go
    (while @running
      (doseq [[name task] @schedules]
        (when (should-run? task)
          (execute-task task)))
      (<! (timeout 60000))))
  :scheduler-started)

(defn stop! []
  (alter-var-root #'running (constantly false))
  :scheduler-stopped)

(defn save-schedules!
  "Persist schedules to profile."
  [profile]
  (let [f (str (profiles/data-dir profile) "/schedules.edn")]
    (spit f (with-out-str (clojure.pprint/pprint @schedules)))))

(defn load-schedules!
  "Load persisted schedules."
  [profile]
  (let [f (str (profiles/data-dir profile) "/schedules.edn")]
    (when (.exists (io/file f))
      (try
        (let [loaded (edn/read-string (slurp f))]
          (swap! schedules merge loaded))
        (catch Exception _ nil)))))
