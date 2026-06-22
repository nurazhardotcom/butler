(ns butler.memory
  "Persistent memory system using SQLite FTS5 via Python bridge.
   Stores sessions, messages, durable facts, and provides full-text search."
  (:require [clojure.java.shell :as sh]
            [clojure.java.io :as io]
            [clojure.edn :as edn]
            [clojure.string :as str]
            [cheshire.core :as json]
            [butler.profiles :as profiles]))

(def ^:private default-script
  (str (System/getProperty "user.dir") "/scripts/sqlite_bridge.py"))

(defn- bridge-path []
  (or (System/getenv "BUTLER_SQLITE_BRIDGE") default-script))

(defn- db-path [profile]
  (str (profiles/data-dir profile) "/memory.db"))

(defn- call-bridge [profile & args]
  (let [db (db-path profile)
        script (bridge-path)
        cmd (str/join " " (cons (str script " " db) (map pr-str args)))]
    (try
      (let [result (sh/sh "python3" script db :in (str/join "\n" args) :timeout 10000)]
        (if (zero? (:exit result))
          (edn/read-string (:out result))
          {:error (:err result)}))
      (catch Exception e
        {:error (.getMessage e)}))))

(defn init!
  "Initialize the database — create tables if they don't exist."
  [profile]
  (let [db (db-path profile)]
    (clojure.java.io/make-parents (str db ".keep"))
    (call-bridge profile "init")
    :initialized))

(defn store-session!
  "Store a complete conversation session."
  [profile session-id messages metadata]
  (call-bridge profile "store_session"
               (pr-str session-id)
               (json/generate-string messages)
               (json/generate-string (or metadata {}))))

(defn store-message!
  "Store a single message in a session."
  [profile session-id role content]
  (call-bridge profile "store_message"
               (pr-str session-id) (pr-str role) content))

(defn store-note!
  "Store a durable fact/note in memory."
  [profile content {:keys [tags source] :as metadata}]
  (call-bridge profile "store_note"
               content
               (json/generate-string (or metadata {}))))

(defn store-skill!
  "Store a generated skill."
  [profile skill-name description prompt]
  (call-bridge profile "store_skill"
               (pr-str skill-name) (pr-str description) prompt))

(defn search
  "Full-text search across sessions and notes. Returns [{:session :snippet :relevance}]."
  [profile query & [limit]]
  (let [result (call-bridge profile "search" query (str (or limit 5)))]
    (if (:error result)
      result
      (edn/read-string (:out result)))))

(defn recall
  "Recall durable facts matching query."
  [profile query & [limit]]
  (let [result (call-bridge profile "recall" query (str (or limit 5)))]
    (if (:error result)
      result
      (edn/read-string (:out result)))))

(defn list-sessions
  "List recent sessions."
  [profile & [limit]]
  (let [result (call-bridge profile "list_sessions" (str (or limit 20)))]
    (if (:error result)
      result
      (edn/read-string (:out result)))))

(defn get-session
  "Get all messages for a session."
  [profile session-id]
  (let [result (call-bridge profile "get_session" (pr-str session-id))]
    (if (:error result)
      result
      (edn/read-string (:out result)))))

(defn get-note
  "Get a specific note by ID."
  [profile note-id]
  (let [result (call-bridge profile "get_note" (str note-id))]
    (if (:error result)
      result
      (edn/read-string (:out result)))))

(defn get-skills
  "List all stored skills."
  [profile]
  (let [result (call-bridge profile "list_skills")]
    (if (:error result)
      result
      (edn/read-string (:out result)))))

(defn delete-session!
  "Delete a session and its messages."
  [profile session-id]
  (call-bridge profile "delete_session" (pr-str session-id)))

(defn stats
  "Get memory statistics."
  [profile]
  (let [result (call-bridge profile "stats")]
    (if (:error result)
      result
      (edn/read-string (:out result)))))
