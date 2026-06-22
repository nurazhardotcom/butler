(ns butler.skills
  "Skill system — load, execute, and auto-generate skills from execution traces.
   Skills are procedural memory: reusable prompt fragments that capture task patterns."
  (:require [clojure.string :as str]
            [clojure.edn :as edn]
            [clojure.java.io :as io]
            [clojure.pprint :as pprint]
            [butler.profiles :as profiles]
            [butler.memory :as memory]))

(def ^:private skills-dir "skills")

(defn- skill-path [profile skill-name]
  (str (profiles/data-dir profile) "/" skills-dir "/" skill-name ".edn"))

(defn list-skills
  "List all skills available for a profile."
  [profile]
  (let [d (str (profiles/data-dir profile) "/" skills-dir)]
    (when (.exists (io/file d))
      (->> (.listFiles (io/file d))
           (filter #(.endsWith (.getName %) ".edn"))
           (mapv (fn [f]
                   (try (edn/read-string (slurp f))
                        (catch Exception _ nil))))
           (remove nil?)
           (sort-by :name)))))

(defn load-skill
  "Load a single skill by name."
  [profile skill-name]
  (let [f (skill-path profile (name skill-name))]
    (when (.exists (io/file f))
      (try (edn/read-string (slurp f))
           (catch Exception _ nil)))))

(defn save-skill!
  "Save or update a skill."
  [profile skill]
  (let [f (skill-path profile (:name skill))]
    (profiles/ensure-dirs! profile)
    (spit f (with-out-str (clojure.pprint/pprint skill)))
    (try
      (memory/store-skill! profile (:name skill) (:description skill) (:prompt skill))
      (catch Exception _ nil))
    :saved))

(defn generate-skill-from-trace
  "Analyze an execution trace and generate a reusable skill.
   Takes trace data (tool calls, prompts, results) and returns a skill map."
  [trace]
  (let [tools-used (mapv :tool (:tool-calls trace))
        steps (->> trace
                   :messages
                   (filter #(= "assistant" (:role %)))
                   (map :content)
                   (remove nil?)
                   (str/join "\n"))
        goal (or (:goal trace) "")]
    {:name (str/replace (str/lower-case (subs goal 0 (min 30 (count goal))))
                        #"[^a-z0-9-]" "-")
     :description (str "Skill for: " goal)
     :prompt (str "When asked about " goal ":\n"
                  "1. Use these tools: " (str/join ", " tools-used) "\n"
                  "2. Follow this pattern:\n" steps)
     :tools tools-used
     :created-at (str (java.time.Instant/now))
     :version 1}))

(defn generate-skills-from-session!
  "Analyze a completed session and generate skills from its execution traces."
  [profile session-id]
  (let [traces-dir (profiles/trace-path profile)
        trace-file (str traces-dir "/" session-id ".edn")]
    (when (.exists (io/file trace-file))
      (try
        (let [trace (edn/read-string (slurp trace-file))
              skill (generate-skill-from-trace trace)]
          (save-skill! profile skill)
          skill)
        (catch Exception _ nil)))))

(defn inject-skills
  "Build the skills section for system prompt injection.
   Returns a string describing applicable skills."
  [profile query]
  (let [skills (list-skills profile)]
    (when (seq skills)
      (str "## Available Skills\n"
           (str/join "\n\n"
                     (map (fn [s]
                            (str "### " (:name s) "\n"
                                 (:description s) "\n"
                                 "Prompt: " (:prompt s)))
                          skills))))))

(defn delete-skill!
  [profile skill-name]
  (let [f (skill-path profile skill-name)]
    (when (.exists (io/file f))
      (io/delete-file f)
      :deleted)))
