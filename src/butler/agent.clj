(ns butler.agent
  "Core agent conversation loop — LLM routing, tool dispatch, memory integration.
   Mirrors Hermes Agent's AIAgent class with Clojure idioms."
  (:require [butler.router :as router]
            [butler.tools :as tools]
            [butler.context :as context]
            [butler.memory :as memory]))

(defrecord Conversation [session-id profile messages memory metadata])

(defn new-conversation
  "Create a new conversation session."
  [& {:keys [profile metadata]
      :or {profile "default"}}]
  (let [session-id (str (java.time.Instant/now))]
    (->Conversation session-id profile [] nil (or metadata {}))))

(defn- bind-memory [conversation]
  (when conversation
    (let [mem (try
                (memory/init! (:profile conversation))
                (catch Exception _ nil))]
      (assoc conversation :memory mem))))

(defn- inject-context [conversation query identity]
  (context/assemble
    {:profile (:profile conversation)
     :session-id (:session-id conversation)
     :query query
     :identity identity
     :memory (:memory conversation)
     :tools true
     :history (:messages conversation)}))

(defn- execute-tool-calls [conversation tool-calls]
  (let [ctx {:config {} :memory (:memory conversation)
             :profile (:profile conversation)
             :session-id (:session-id conversation)}]
    (mapv (fn [tc]
            (let [result (tools/execute (:name tc) (:arguments tc) ctx)
                  content (or (:content result) (:error result) (pr-str result))]
              {:role "tool"
               :tool_call_id (:id tc)
               :content (if (string? content) content (pr-str content))}))
          tool-calls)))

(defn- store-trace [conversation messages tool-calls response]
  (try
    (let [profile (:profile conversation)
          sid (:session-id conversation)]
      (doseq [msg messages]
        (memory/store-message! profile sid (:role msg) (:content msg)))
      (doseq [tc tool-calls]
        (memory/store-message! profile sid "tool"
          (str "Called " (:name tc) " with " (pr-str (:arguments tc)))))
      (memory/store-message! profile sid "assistant" (:content response)))
    (catch Exception _ nil)))

(defn process
  "Process a single user message through the agent loop.
   Returns {:response \"...\" :conversation updated-conv :tool-calls [...]}."
  [conversation user-message & {:keys [identity model]
                                :or {model :deepseek-v4-flash-naraya}}]
  (let [conv (or conversation (new-conversation))
        conv (if (nil? (:memory conv)) (bind-memory conv) conv)
        system-msgs (inject-context conv user-message identity)
        all-msgs system-msgs

        response (router/chat all-msgs (tools/get-tool-definitions)
                              {:model model :timeout-ms 60000})]

    (if (:error response)
      {:response (str "Error: " (:error response))
       :conversation conv
       :error (:error response)}

      (let [tool-calls (:tool-calls response)
            content (:content response)]

        (if (seq tool-calls)
          (let [results (execute-tool-calls conv tool-calls)
                follow-up (router/chat
                           (concat all-msgs
                                   [{:role (if content "assistant" "system")
                                     :content (or content "Using tools...")}]
                                   results)
                           (tools/get-tool-definitions)
                           {:model model :timeout-ms 60000})
                final-msg (or (:content follow-up) content)]
            (store-trace conv
                         (concat [{:role "user" :content user-message}]
                                 [{:role (if content "assistant" "system")
                                   :content (or content "Using tools...")}]
                                 results
                                 [{:role "assistant" :content final-msg}])
                         tool-calls final-msg)
            {:response final-msg
             :conversation (update conv :messages concat
                                   [{:role "user" :content user-message}
                                    {:role "assistant" :content final-msg}])
             :tool-calls tool-calls
             :tool-results results})

          (do
            (store-trace conv
                         [{:role "user" :content user-message}
                          {:role "assistant" :content content}]
                         [] content)
            {:response content
             :conversation (update conv :messages concat
                                   [{:role "user" :content user-message}
                                    {:role "assistant" :content content}])}))))))

(defn process-stream
  "Process a message with streaming response.
   Calls on-chunk with partial text, on-tool-call when tools are requested."
  [conversation user-message
   & {:keys [on-chunk on-tool-call on-complete on-error identity model]
      :or {model :deepseek-v4-flash-naraya}}]
  (let [conv (or conversation (new-conversation))
        conv (if (nil? (:memory conv)) (bind-memory conv) conv)
        system-msgs (inject-context conv user-message identity)]
    (router/stream system-msgs (tools/get-tool-definitions)
                   {:model model
                    :on-chunk on-chunk
                    :on-complete (fn [response]
                                   (let [tcs (:tool-calls response)]
                                     (if (seq tcs)
                                       (when on-tool-call (on-tool-call tcs))
                                       (when on-complete response))))
                    :on-error on-error})))
