(ns butler.context
  "Three-tier prompt assembly: stable → context → volatile.
   Mirrors Hermes Agent's prompt stability principles."
  (:require [clojure.string :as str]
            [clojure.pprint :as pprint]
            [butler.profiles :as profiles]
            [butler.tools :as tools]
            [butler.memory :as mem]))

(defn- safe-str [s] (or s ""))

(defn build-system-prompt
  "Build the stable system prompt tier — identity, tool guidance, base behavior.
   This tier should not change mid-conversation."
  [{:keys [identity tools]}]
  (let [tool-descs (or (seq (tools/list-tools))
                       (tools/get-tool-definitions))
        tool-text (str/join "\n"
                            (map (fn [t]
                                   (str "  - " (:name t) ": " (:description t)))
                                 tool-descs))]
    (str/join "\n"
              ["You are Butler — a personal AI agent. You manage finances,"
               "recall past conversations, execute tools, and learn from experience."
               ""
               "## Identity"
               (safe-str (:description identity))
               (when (:values identity) (str "\nValues:\n" (:values identity)))
               ""
               "## Available Tools"
               tool-text
               ""
               "## Behavior"
               "- Think step by step before using tools"
               "- Use tools when you need factual data or to take actions"
               "- Be concise and direct"
               "- If you don't know something, search memory or ask"
               ""])))

(defn build-context-tier
  "Build the context tier — profile files, user context, session state.
   Loaded from marker files in the profile."
  [profile session-id]
  (let [config (profiles/load-profile-config profile)]
    (str/join "\n"
              [(when-let [ctx (:context config)]
                 (str "## User Context\n" ctx))
               (when (:financial config)
                 (str "## Financial State\n"
                      (with-out-str (clojure.pprint/pprint (:financial config)))))
               (str "\nSession: " session-id)
               ""])))

(defn build-volatile-tier
  "Build the volatile tier — memory recall, timestamp, current task.
   This changes every request."
  [{:keys [query memory profile context-files]}]
  (let [recalled (when memory
                   (try (mem/search profile query 3)
                        (catch Exception _ nil)))
        notes (when memory
                (try (mem/recall profile query 3)
                     (catch Exception _ nil)))]
    (str/join "\n"
              ["## Current Request"
               (safe-str query)
               ""
               (when (seq recalled)
                 (str "## Related Past Conversations\n"
                      (str/join "\n---\n"
                                (map (fn [r] (str "[" (:session r) "] " (:snippet r)))
                                     recalled))))
               (when (seq notes)
                 (str "\n## Relevant Facts\n"
                      (str/join "\n" (map :content notes))))
               (str "\nCurrent time: " (java.time.LocalDateTime/now))
               ""])))

(defn assemble
  "Assemble the full prompt from all three tiers.
   Returns a vector of messages suitable for the LLM router."
  [{:keys [profile session-id query identity memory tools history context-file-paths]
    :or {profile "default"}}]
  (let [system-tier (build-system-prompt {:identity identity :tools tools})
        context-tier (build-context-tier profile session-id)
        volatile-tier (build-volatile-tier {:query query :memory memory :profile profile})
        messages (or history [])
        context-parts (filter some? [context-file-paths])
        context-docs (when (seq context-parts)
                       (str/join "\n\n" context-parts))]
    (vec (concat
          [{:role "system"
            :content (str/join "\n\n" [system-tier context-tier])}]
          (when context-docs
            [{:role "user" :content (str "Reference context:\n" context-docs)}])
          messages
          [{:role "user" :content (str volatile-tier "\n\n" query)}]))))

(defn estimate-tokens
  "Rough token estimate for a message sequence."
  [messages]
  (reduce + 0
          (map (fn [m]
                 (let [c (or (:content m) "")]
                   (+ 4 (count (str/split c #"\s+")))))
               messages)))
