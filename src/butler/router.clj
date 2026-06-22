(ns butler.router
  "Multi-provider LLM router with automatic failover and tool-calling support."
  (:require [clojure.string :as str]
            [cheshire.core :as json]
            [babashka.http-client :as http]
            [butler.specs :as specs]))

(def providers
  "Registered provider configurations. Add more at runtime via butler.edn."
  (atom {:naraya {:base-url "https://router.naraya.ai/v1"
                  :key-env "NARAYA_API_KEY"
                  :priority 1
                  :models #{:deepseek-v4-flash-naraya}}
         :openrouter {:base-url "https://openrouter.ai/api/v1"
                      :key-env "OPENROUTER_API_KEY"
                      :priority 2
                      :models #{:claude-sonnet-4 :gpt-4o :llama-3-70b}}
         :ollama {:base-url "http://localhost:11434/v1"
                  :key-env nil
                  :priority 3
                  :models #{:deepseek-coder-v2 :qwen2 :llama-3}}}))

(def ^:private model->provider-cache
  (atom {}))

(defn- resolve-provider [model]
  (or (get @model->provider-cache model)
      (let [result (first (keep (fn [[k v]]
                                  (when ((:models v) model) k))
                                (sort-by (comp :priority val) < @providers)))]
        (when result
          (swap! model->provider-cache assoc model result)
          result))))

(defn- api-key [provider]
  (when-let [env (:key-env provider)]
    (System/getenv env)))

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

(defn- build-json-body [{:keys [model messages tools stream?]}]
  (let [msgs-json (str "[" (str/join "," (map msg->json messages)) "]")
        body {:model (name model)
              :messages (json/parse-string msgs-json true)
              :stream (boolean stream?)}
        body (if tools
               (assoc body :tools (mapv (fn [t]
                                          {:type "function"
                                           :function (dissoc t :execute)})
                                        tools)
                       :tool_choice "auto")
               body)]
    (json/generate-string body)))

(defn- provider-request [provider-key model messages tools stream? timeout-ms]
  (let [provider (get @providers provider-key)
        url (str (:base-url provider) "/chat/completions")
        key (api-key provider)
        body (build-json-body {:model model :messages messages :tools tools :stream? stream?})
        headers {"Content-Type" "application/json"}
        headers (if key (assoc headers "Authorization" (str "Bearer " key)) headers)]
    (try
      (http/post url {:headers headers
                      :body body
                      :timeout (or timeout-ms 30000)
                      :as :json})
      (catch Exception e
        {:error (.getMessage e)}))))

(defn- parse-tool-calls [msg]
  (when-let [tcs (:tool_calls msg)]
    (mapv (fn [tc]
            (let [fn-data (:function tc)]
              {:id (:id tc)
               :name (:name fn-data)
               :arguments (if (string? (:arguments fn-data))
                            (json/parse-string (:arguments fn-data) true)
                            (:arguments fn-data))}))
          tcs)))

(defn- parse-response [resp]
  (if (:error resp)
    {:error (:error resp)}
    (let [body (:body resp)
          choice (first (:choices body))
          msg (:message choice)]
      {:content (:content msg)
       :tool-calls (parse-tool-calls msg)
       :model (:model body)
       :usage (:usage body)})))

(defn chat
  "Send messages to LLM with optional tools and streaming.
   Returns {:content ... :tool-calls [...] :model ... :usage ...}
   On failure: {:error \"reason\"} with remaining providers in :fallbacks"
  ([messages] (chat messages nil nil))
  ([messages tools] (chat messages tools nil))
  ([messages tools {:keys [model provider timeout-ms]
                    :or {model :deepseek-v4-flash-naraya
                         timeout-ms 30000}}]
   ;; Validate inputs at boundary
   (specs/validate! ::specs/messages messages)
   (let [model-kw (if (keyword? model) model (keyword model))
         provider-kw (or provider (resolve-provider model-kw))
         _ (when-not provider-kw
             (throw (Exception. (str "No provider found for model: " model-kw))))
         resp (provider-request provider-kw model-kw messages tools false timeout-ms)]
     (if (:error resp)
       (let [fallbacks (sort-by (comp :priority val) <
                                (dissoc @providers provider-kw))]
         (if (seq fallbacks)
           (recur messages tools
                  (assoc (first (vals (first fallbacks)))
                         :model (first (:models (val (first fallbacks))))
                         :provider (key (first fallbacks))
                         :timeout-ms timeout-ms))
           {:error (str "All providers failed. Last error: " (:error resp))
            :last-error (:error resp)}))
       (parse-response resp)))))

(defn stream
  "Streaming LLM response. Calls on-chunk with partial text chunks.
   Returns full response when complete."
  [messages tools {:keys [model on-chunk on-complete on-error timeout-ms]
                   :or {model :deepseek-v4-flash-naraya
                        timeout-ms 60000}}]
  (let [model-kw (if (keyword? model) model (keyword model))
        provider-kw (resolve-provider model-kw)]
    (if-not provider-kw
      (when on-error (on-error (str "No provider for model: " model-kw)))
      (try
        (http/post (str (:base-url (get @providers provider-kw)) "/chat/completions")
                   {:headers {"Content-Type" "application/json"
                              "Authorization" (str "Bearer " (api-key (get @providers provider-kw)))}
                    :body (build-json-body {:model model-kw :messages messages :tools tools :stream? true})
                    :as :stream
                    :timeout timeout-ms
                    :async true
                    :on-complete (fn [result]
                                   (when on-complete (on-complete (parse-response result))))})
        (catch Exception e
          (when on-error (on-error (.getMessage e))))))))

(defn register-provider!
  "Add or override a provider at runtime. Config from butler.edn."
  [name config]
  (specs/validate! ::specs/provider config)
  (swap! providers assoc name config))

(defn list-models
  "List all available models across providers."
  []
  (into {}
        (map (fn [[k v]] [k (:models v)]))
        @providers))

(defn list-providers
  "List all registered providers with priority."
  []
  (into (sorted-map-by (fn [a b] (compare [(:priority (get @providers a)) a]
                                          [(:priority (get @providers b)) b])))
        (map (fn [[k v]] [k (select-keys v [:base-url :priority :models])]))
        @providers))
