(ns butler.delegate
  "Sub-agent delegation — spawn isolated sub-processes for parallel work.
   Maps to Hermes Agent's delegate_tool and subagent isolation pattern."
  (:require [clojure.java.shell :as sh]))

(defn spawn-task
  "Spawn a sub-agent task running as a separate Babashka process.
   Returns {:pid :stdout :stderr :exit} when complete."
  [task-def & {:keys [timeout-ms]
               :or {timeout-ms 30000}}]
  (let [task-edn (with-out-str (prn task-def))
        result (sh/sh "bb" "-e"
                       (str "(require '[butler.agent :as agent]) "
                            "(println (:response (agent/process nil "
                            (pr-str task-def) ")))")
                       :timeout timeout-ms)]
    {:exit (:exit result)
     :stdout (:out result)
     :stderr (:err result)
     :success (zero? (:exit result))}))

(defn spawn-parallel
  "Spawn multiple sub-agents in parallel and collect results.
   tasks: [{:query \"...\" :model :...} ...]
   Returns vector of result maps."
  [tasks & {:keys [timeout-ms] :or {timeout-ms 60000}}]
  (let [futures (doall (map (fn [t]
                              (future (spawn-task t :timeout-ms timeout-ms)))
                            tasks))]
    (doall (map deref futures))))

(defn sub-agent-tool
  "Tool definition for delegate. Registers as 'delegate' tool."
  []
  {:name "delegate"
   :description "Delegate a task to a sub-agent for parallel processing"
   :category "system"
   :parameters {:type "object"
                :properties {:task {:type "string" :description "Task description for sub-agent"}
                             :model {:type "string" :description "Model to use (optional)"}}
                :required ["task"]}
   :execute (fn [args _]
              (let [result (spawn-task {:query (:task args)
                                        :model (or (:model args) :deepseek-v4-flash-naraya)})]
                (if (:success result)
                  {:content (:stdout result)}
                  {:error (str "Sub-agent failed: " (:stderr result))})))})
