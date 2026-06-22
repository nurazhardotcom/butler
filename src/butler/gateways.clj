(ns butler.gateways
  "Gateway abstraction — CLI, REPL, and messaging platform adapters."
  (:require [clojure.string :as str]
            [clojure.edn :as edn]
            [butler.agent :as agent]
            [butler.tools :as tools]
            [butler.memory :as memory]
            [butler.skills :as skills]
            [butler.profiles :as profiles]))

;; ─── CLI Gateway ────────────────────────────────────────────────────

(defn cli-gateway
  "Process a single CLI command and print result."
  [args]
  (let [[cmd & rest-args] args]
    (cond
      (re-matches #"\d+" cmd)
      (let [amount (Long/parseLong cmd)]
        (when-let [tool (tools/find-tool "can_afford")]
          (println (:content ((:execute tool) {:amount amount} nil)))))

      (= cmd "ask")
      (let [conv (agent/new-conversation)]
        (-> (agent/process conv (str/join " " rest-args))
            :response
            println))

      :else
      (println "Usage: butler <amount> | butler ask <question>"))))

;; ─── REPL Gateway ───────────────────────────────────────────────────

(defn- format-conversation-header [conv]
  (str "── Butler ── Session: " (:session-id conv) "\n"
       "Type: ask <question>, skills, search <query>, balance, summary, help, exit"))

(defn- handle-repl-command [conv profile trimmed]
  (let [[cmd & args] (str/split trimmed #"\s+")
        cmd (str/lower-case cmd)]
    (case cmd
      "exit" :exit

      "help"
      (do (println "Commands: ask <q>, search <q>, skills, balance, summary, exit")
          {:continue true :conv conv})

      "skills"
      (let [ss (skills/list-skills profile)]
        (if (seq ss)
          (doseq [s ss] (println (str "  " (:name s) " — " (:description s))))
          (println "No skills yet."))
        {:continue true :conv conv})

      "search"
      (let [query (str/join " " args)]
        (if-let [results (try (memory/search profile query) (catch Exception _ nil))]
          (doseq [r results]
            (println (str "  [" (:session r) "] " (:snippet r))))
          (println "No results."))
        {:continue true :conv conv})

      "balance"
      (do (when-let [t (tools/find-tool "can_afford")]
            (let [r ((:execute t) {:amount 0} nil)]
              (println (:content r))))
          {:continue true :conv conv})

      "summary"
      (do (println "Use: ask 'summarize my financial state'")
          {:continue true :conv conv})

      ;; default: pass to agent
      (let [result (agent/process conv trimmed)]
        (println (:response result))
        {:continue true :conv (:conversation result)}))))

(defn repl-gateway
  "Interactive REPL with full agent capabilities."
  ([profile] (repl-gateway profile nil))
  ([profile initial-msg]
   (profiles/ensure-dirs! profile)
   (let [conv (agent/new-conversation :profile profile)
         conv (if initial-msg
                (:conversation (agent/process conv initial-msg))
                conv)]
     (println (format-conversation-header conv))
     (loop [conv conv]
       (print "> ")
       (flush)
       (when-let [line (read-line)]
         (let [trimmed (str/trim line)]
           (if (empty? trimmed)
             (recur conv)
             (let [result (handle-repl-command conv profile trimmed)]
               (if (= result :exit)
                 (println "Goodbye.")
                 (recur (:conv result)))))))))))

;; ─── Gateway Registry ──────────────────────────────────────────────

(def ^:private gateways (atom {}))

(defn register-gateway! [name start-fn stop-fn]
  (swap! gateways assoc name {:start start-fn :stop stop-fn}))

(defn start-gateway [name]
  (when-let [g (get @gateways name)]
    ((:start g))))

(defn stop-gateway [name]
  (when-let [g (get @gateways name)]
    ((:stop g))))

(defn stop-all-gateways []
  (doseq [[_name g] @gateways]
    (try ((:stop g)) (catch Exception _ nil))))

;; ─── Telegram Gateway (minimal) ────────────────────────────────────

(defn telegram-gateway
  "Start Telegram polling bot. Requires TELEGRAM_BOT_TOKEN env var."
  [profile & {:keys [token]}]
  (let [token (or token (System/getenv "TELEGRAM_BOT_TOKEN"))
        base-url (str "https://api.telegram.org/bot" token)]
    (if-not token
      (println "TELEGRAM_BOT_TOKEN not set")
      (do
        (println "Starting Telegram gateway...")
        (future
          (loop [offset nil]
            (try
              (let [url (str base-url "/getUpdates?timeout=30"
                             (when offset (str "&offset=" offset)))
                    resp (slurp (java.net.URL. url))
                    data (edn/read-string resp)
                    updates (:result data)]
                (doseq [update-item updates]
                  (when-let [msg (:message update-item)]
                    (when-let [text (:text msg)]
                      (let [chat-id (get-in msg [:chat :id])
                            conv (agent/new-conversation :profile profile)
                            result (agent/process conv text)]
                        (try
                          (slurp (str base-url "/sendMessage?chat_id=" chat-id
                                      "&text=" (java.net.URLEncoder/encode (:response result))))
                          (catch Exception _ nil))))))
                (recur (inc (:update_id (last updates)))))
              (catch Exception e
                (println "Telegram poll error:" (.getMessage e))
                (Thread/sleep 5000)
                (recur offset)))))))))
