(ns butler.evolution
  "Self-evolution engine — inspired by Hermes Agent Self-Evolution (DSPy + GEPA).
   Analyzes execution traces, proposes skill improvements, validates via guardrails."
  (:require [clojure.string :as str]
            [clojure.edn :as edn]
            [clojure.java.io :as io]
            [butler.profiles :as profiles]
            [butler.skills :as skills]
            [butler.router :as router]))

(def ^:private guardrails
  {:max-skill-size 15000
   :max-tool-desc-chars 500
   :tests-required true
   :semantic-preservation true})

(defn collect-traces
  "Collect execution traces from tools and sessions for analysis."
  [profile & [n]]
  (let [traces-dir (profiles/trace-path profile)]
    (when (.exists (io/file traces-dir))
      (->> (.listFiles (io/file traces-dir))
           (sort-by #(.lastModified %) >)
           (take (or n 10))
           (mapv (fn [f]
                   (try (assoc (edn/read-string (slurp f))
                               :id (.getName f)
                               :time (.lastModified f))
                        (catch Exception _ nil))))
           (remove nil?)))))

(defn analyze-trace
  "Analyze a single execution trace for success/failure patterns.
   Returns analysis map with patterns, issues, and improvement suggestions."
  [trace]
  (let [tool-calls (:tool-calls trace [])
        errors (filter #(:error %) tool-calls)
        successes (remove #(:error %) tool-calls)
        patterns (when (seq successes)
                   (let [tools-used (mapv :name successes)]
                     {:frequent-tools (frequencies tools-used)
                      :success-rate (/ (count successes)
                                       (max 1 (count tool-calls)))}))
        issues (mapv (fn [e]
                       {:tool (:name e)
                        :error (:error e)
                        :args (:args e)})
                     errors)]
    {:trace-id (:id trace)
     :total-calls (count tool-calls)
     :success-count (count successes)
     :error-count (count errors)
     :patterns patterns
     :issues issues
     :improvement-suggestions
     (cond-> []
       (seq issues)
       (conj (str "Fix " (count issues) " failing tool calls: "
                  (str/join ", " (map :tool issues)))))
     :evolvable? (and (seq successes) (> (count successes) 3))}))

(defn analyze-all-traces
  "Analyze all recent traces and produce a summary."
  [profile & [n]]
  (let [traces (collect-traces profile n)]
    {:total-traces (count traces)
     :analyses (mapv analyze-trace traces)
     :summary (when (seq traces)
                (let [total-errors (reduce + 0 (map :error-count (map analyze-trace traces)))
                      total-calls (reduce + 0 (map :total-calls (map analyze-trace traces)))]
                  {:total-calls total-calls
                   :total-errors total-errors
                   :overall-error-rate (if (pos? total-calls)
                                        (/ (double total-errors) total-calls)
                                        0)}))}))

(defn propose-skill-improvement
  "Given a skill and trace analysis, propose an improved version via LLM.
   Uses the router to generate a targeted mutation."
  [skill analysis profile]
  (let [messages [{:role "system"
                   :content "You are a skill optimization engine. Given a skill definition and execution trace analysis, propose a specific, targeted improvement. Rules:
- Keep the skill under 15000 characters
- Preserve the original intent
- Only change what needs fixing
- Output in EDN format with :name, :description, :prompt keys"}
                  {:role "user"
                   :content (str "Current skill:\n" (pr-str skill)
                                 "\n\nTrace analysis:\n" (pr-str analysis)
                                 "\n\nPropose improved version:")}]]
    (try
      (let [response (router/chat messages nil {:model :deepseek-v4-flash-naraya})]
        (when-not (:error response)
          (try (edn/read-string (:content response))
               (catch Exception _ nil))))
      (catch Exception _ nil))))

(defn validate-skill
  "Validate a skill against guardrails. Returns {:valid? bool :issues [...]}."
  [skill]
  (let [issues (cond-> []
                 (> (count (str (:prompt skill))) (:max-skill-size guardrails))
                 (conj (str "Skill exceeds max size of " (:max-skill-size guardrails) " chars"))
                 (nil? (:name skill))
                 (conj "Skill missing :name")
                 (nil? (:description skill))
                 (conj "Skill missing :description")
                 (nil? (:prompt skill))
                 (conj "Skill missing :prompt"))]
    {:valid? (empty? issues)
     :issues issues}))

(defn evolve-skill!
  "End-to-end skill evolution: analyze traces → propose improvement → validate → save.
   Returns the evolved skill or nil if validation failed."
  [profile skill-name]
  (if-let [skill (skills/load-skill profile skill-name)]
    (let [analysis (analyze-all-traces profile 20)
          improved (propose-skill-improvement skill analysis profile)]
      (if improved
        (let [validation (validate-skill improved)]
          (if (:valid? validation)
            (do (skills/save-skill! profile improved)
                (assoc improved :evolved-from skill-name :version (:version skill 0)))
            (do (println "Evolution blocked by guardrails:" (:issues validation))
                nil)))
        (do (println "No improvement generated for:" skill-name) nil)))
    (do (println "Skill not found:" skill-name) nil)))

(defn auto-evolve
  "Automatically scan traces, identify skills to improve, and evolve them."
  [profile]
  (let [existing-skills (skills/list-skills profile)
        analysis (analyze-all-traces profile)
        evolvable-traces (filter :evolvable? (:analyses analysis))]
    {:existing-skill-count (count existing-skills)
     :analyzable-trace-count (count evolvable-traces)
     :evolutions (keep (fn [s]
                         (try (evolve-skill! profile (:name s))
                              (catch Exception _ nil)))
                       existing-skills)}))
