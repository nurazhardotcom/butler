(ns butler.llm
  "Legacy LLM bridge — kept for backward compatibility.
   New code should use butler.router instead."
  (:require [clojure.java.shell :as sh]
            [clojure.edn :as edn]
            [clojure.string :as str]))

(def script-path (or (System/getenv "LLM_BRIDGE_SCRIPT")
                     (str (System/getProperty "user.dir") "/scripts/llm_api.py")))

(defn- json-encode [x]
  (cond
    (string? x) (str \" (-> x (str/replace "\\" "\\\\") (str/replace "\"" "\\\"") (str/replace "\n" "\\n")) \")
    (number? x) (str x)
    (keyword? x) (json-encode (name x))
    (true? x) "true" (false? x) "false" (nil? x) "null"
    (map? x) (str "{" (str/join "," (map (fn [[k v]] (str (json-encode k) ":" (json-encode v))) x)) "}")
    (coll? x) (str "[" (str/join "," (map json-encode x)) "]")
    :else (str x)))

(defn- msg->json [m]
  (let [role (:role m)]
    (str "{\"role\":" (json-encode role)
         (if (= role "tool")
           (str ",\"tool_call_id\":" (json-encode (:tool_call_id m)))
           "")
         ",\"content\":" (json-encode (:content m)) "}")))

(def tool-defs
  [{:type "function"
    :function {:name "can_afford"
               :description "Check if a purchase amount is affordable"
               :parameters {:type "object"
                            :properties {:amount {:type "number" :description "Amount"}}
                            :required ["amount"]}}}
   {:type "function"
    :function {:name "financial_summary"
               :description "Get financial snapshot"
               :parameters {:type "object" :properties {} :required []}}}])

(defn- build-body [messages]
  (let [msgs-json (str "[" (str/join "," (map msg->json messages)) "]")
        tools-json (json-encode tool-defs)]
    (str "{\"model\":\"deepseek-v4-flash-naraya\",\"messages\":"
         msgs-json ",\"tools\":" tools-json ",\"tool_choice\":\"auto\"}")))

(defn- call-api [messages]
  (let [body (build-body messages)
        result (sh/sh "python3" script-path :in body :timeout 60000)]
    (if (zero? (:exit result))
      (edn/read-string (:out result))
      (throw (Exception. (str "API error: " (:err result)))))))

(defn chat
  "Send messages + execute tool calls. Returns final assistant response text."
  [messages tool-fns]
  (let [response (call-api messages)]
    (if-let [tool-calls (:tool-calls response)]
      (let [results (mapv (fn [tc]
                            (let [f (get tool-fns (:name tc))
                                  result (if f (f (:arguments tc)) {:error (str "unknown: " (:name tc))})]
                              {:role "tool"
                               :tool_call_id (:id tc)
                               :content (json-encode result)}))
                          tool-calls)]
        (recur (concat messages [{:role "assistant" :content nil}] results) tool-fns))
      (:content response))))
