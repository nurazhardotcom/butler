(ns butler.tools
  "Auto-registering tool registry with protocol-based dispatch."
  (:require [clojure.string :as str]
            [clojure.java.shell :as sh]
            [butler.memory :as memory]
            [butler.specs :as specs]))

(defonce registry (atom {}))
(defonce execution-history (atom []))

(defn register! [tool-map]
  (specs/validate! ::specs/tool tool-map)
  (swap! registry assoc (:name tool-map) tool-map))

(defn find-tool [name]
  (get @registry (keyword name)))

(defn list-tools []
  (vals @registry))

(defn execute [name args ctx]
  (if-let [tool (find-tool name)]
    (try
      (let [result ((:execute tool) args ctx)]
        (swap! execution-history conj
               {:tool name :args args :result result
                :time (str (java.time.Instant/now))})
        (if (map? result)
          result
          {:content (str result)}))
      (catch Exception e
        (let [err {:error (.getMessage e) :type (.getName (class e))}]
          (swap! execution-history conj
                 {:tool name :args args :result err :error true
                  :time (str (java.time.Instant/now))})
          err)))
    {:error (str "Unknown tool: " name)}))

(defn get-tool-definitions []
  (mapv (fn [t]
          {:type "function"
           :function {:name (name (:name t))
                      :description (:description t)
                      :parameters (:parameters t)}})
        (vals @registry)))

(defn execution-traces
  ([] @execution-history)
  ([n] (take n @execution-history))
  ([tool-name n] (filter #(= (:tool %) tool-name) (take n @execution-history))))

(defn clear-execution-history! []
  (reset! execution-history []))

;; Built-in tools

(register!
 {:name "echo"
  :description "Echo input back. Useful for testing tool calling."
  :category "system"
  :parameters {:type "object"
               :properties {:message {:type "string" :description "Message to echo"}}
               :required ["message"]}
  :execute (fn [args _]
             {:content (str "Echo: " (:message args))})})

(register!
 {:name "read_file"
  :description "Read contents of a file at the given path."
  :category "file"
  :parameters {:type "object"
               :properties {:path {:type "string" :description "Absolute file path"}}
               :required ["path"]}
  :execute (fn [args _]
             (try
               {:content (slurp (:path args))}
               (catch Exception e
                 {:error (str "Cannot read file: " (.getMessage e))})))})

(register!
 {:name "write_file"
  :description "Write content to a file at the given path."
  :category "file"
  :parameters {:type "object"
               :properties {:path {:type "string" :description "Absolute file path"}
                            :content {:type "string" :description "Content to write"}}
               :required ["path" "content"]}
  :execute (fn [args _]
             (try
               (spit (:path args) (:content args))
               {:content (str "Wrote " (count (:content args)) " bytes to " (:path args))}
               (catch Exception e
                 {:error (str "Cannot write file: " (.getMessage e))})))})

(register!
 {:name "shell"
  :description "Execute a shell command and return output."
  :category "system"
  :parameters {:type "object"
               :properties {:command {:type "string" :description "Shell command to run"}
                            :timeout {:type "number" :description "Timeout in ms (optional)"}}
               :required ["command"]}
  :execute (fn [args _]
             (let [cmd (:command args)
                   t (or (:timeout args) 30000)]
               (try
                 (let [result (sh/sh "bash" "-c" cmd :timeout t)]
                   (if (zero? (:exit result))
                     {:content (:out result)}
                     {:content (str "Exit code " (:exit result) ":\n" (:err result))}))
                 (catch Exception e
                   {:error (str "Shell error: " (.getMessage e))}))))})

(register!
 {:name "search_memory"
  :description "Search past conversations and memories using full-text search."
  :category "memory"
  :parameters {:type "object"
               :properties {:query {:type "string" :description "Search query"}
                            :limit {:type "number" :description "Max results (default 5)"}}
               :required ["query"]}
  :execute (fn [args {:keys [profile]}]
             (try
               (let [results (memory/search profile (:query args) (or (:limit args) 5))]
                 {:content (str "Found " (count results) " results:\n"
                                (str/join "\n---\n"
                                          (map (fn [r]
                                                 (str "[" (:session r) "] " (:snippet r)))
                                               results)))})
               (catch Exception _
                 {:content "Memory system not available."})))})

(register!
 {:name "list_tools"
  :description "List all available tools the agent can use."
  :category "system"
  :parameters {:type "object" :properties {} :required []}
  :execute (fn [_ _]
             (let [tools (list-tools)]
               {:content (str/join "\n" (map #(str "  " (:name %) " — " (:description %)) tools))}))})

(register!
 {:name "read_config"
  :description "Read the current butler configuration."
  :category "system"
  :parameters {:type "object" :properties {} :required []}
  :execute (fn [_ ctx]
             {:content (pr-str (:config ctx))})})

(register!
 {:name "store_memory"
  :description "Store a durable fact or note in persistent memory."
  :category "memory"
  :parameters {:type "object"
               :properties {:content {:type "string" :description "Fact or note to remember"}
                            :tags {:type "string" :description "Comma-separated tags (optional)"}}
               :required ["content"]}
  :execute (fn [args {:keys [profile]}]
             (try
               (memory/store-note! profile (:content args)
                                   {:tags (when (:tags args)
                                            (str/split (:tags args) #","))
                                    :profile profile})
               {:content "Memory stored."}
               (catch Exception _
                 {:content "Memory system not available."})))})

(defn configure-from-config [config]
  (when-let [tool-config (:tools config)]
    (doseq [[name settings] tool-config]
      (when-let [existing (find-tool name)]
        (register! (merge existing settings))))))
