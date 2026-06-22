(ns financial-butler.mcp-server
  "MCP (Model Context Protocol) server for the Financial Butler.
   Lets LLMs ask 'can I afford this?' as a tool."
  (:require [clojure.string :as str]
            [clojure.edn :as edn]
            [financial-butler.rules :as rules]
            [financial-butler.accounts :as accounts]
            [financial-butler.transactions :as txns]
            [financial-butler.obligations :as obls]
            [babashka.json :as json]))

(def config-file (or (System/getenv "BUTLER_CONFIG") "butler.edn"))
(def data-dir (or (System/getenv "BUTLER_DATA") ".butler"))

(defn- load-state []
  (let [config (try (edn/read-string (slurp config-file))
                    (catch Exception _ {:rules {:emergency-reserve-months 3}}))
        txns-data (txns/load data-dir)
        obligations (obls/load data-dir)
        accts (accounts/compute (:accounts config) txns-data obligations)]
    {:config config :accounts accts}))

(def tools
  [{:name "can_afford"
    :description "Check if a purchase amount is affordable given current finances"
    :input_schema {:type "object"
                   :properties {:amount {:type "number" :description "Purchase amount in dollars"}}
                   :required ["amount"]}}
   {:name "financial_summary"
    :description "Get current financial snapshot: balance, debt, upcoming expenses, runway"
    :input_schema {:type "object" :properties {} :required []}}])

(defn- handle-request [method params]
  (case method
    "ping" {:pong true}
    "list_tools" {:tools tools}
    "call_tool" (let [name (:name params)
                      args (:arguments params)]
                  (case name
                    "can_afford" (let [{:keys [state]} (load-state)
                                       amount (Long/parseLong (str (:amount args)))]
                                   (if (:approved (rules/can-afford? (:accounts state) (:rules (:config state)) amount))
                                     {:content [{:type "text" :text (str "Approved. $" amount " fits.")}]}
                                     {:content [{:type "text" :text (str "Declined. $" amount " exceeds discretionary.")}]}))
                    "financial_summary" (let [{:keys [state]} (load-state)]
                                          {:content [{:type "text" :text (pr-str (:accounts state))}]})
                    {:error "unknown tool"}))
    {:error (str "unknown method: " method)}))

(defn -main [& args]
  (let [mode (or (first args) "stdio")]
    (case mode
      "stdio" (loop []
                (when-let [line (read-line)]
                  (try (let [msg (json/read-str line :key-fn keyword)
                             response (handle-request (:method msg) (:params msg))]
                         (println (json/write-str response))
                         (flush))
                       (catch Exception e
                         (println (json/write-str {:error (.getMessage e)}))
                         (flush)))
                  (recur)))
      (println "Usage: mcp_server.clj [stdio]"))))
