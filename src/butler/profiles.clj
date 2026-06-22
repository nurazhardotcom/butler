(ns butler.profiles
  "Profile isolation — each profile has independent config, memory, sessions."
  (:require [clojure.edn :as edn]
            [clojure.java.io :as io]
            [clojure.pprint :as pprint]
            [clojure.string :as str]))

(def ^:private base-dir
  (or (System/getenv "BUTLER_DATA")
      (str (System/getProperty "user.dir") "/.butler")))

(defn data-dir
  "Get the data directory for a profile. Defaults to 'default'."
  ([] (data-dir "default"))
  ([profile]
   (str base-dir "/profiles/" (name profile))))

(defn ensure-dirs!
  "Create profile directory structure if not exists."
  ([] (ensure-dirs! "default"))
  ([profile]
   (let [d (data-dir profile)]
     (io/make-parents (str d "/.keep"))
     (io/make-parents (str d "/history/.keep"))
     (io/make-parents (str d "/skills/.keep"))
     (io/make-parents (str d "/traces/.keep"))
     d)))

(defn list-profiles []
  (let [profiles-dir (str base-dir "/profiles")]
    (when (.exists (io/file profiles-dir))
      (->> (.listFiles (io/file profiles-dir))
           (filter #(.isDirectory %))
           (map #(.getName %))
           (sort)))))

(defn profile-config-path
  "Path to the profile's EDN config file."
  [profile]
  (str (data-dir profile) "/profile.edn"))

(defn load-profile-config
  "Load profile configuration from EDN file."
  [profile]
  (let [f (profile-config-path profile)]
    (when (.exists (io/file f))
      (try (edn/read-string (slurp f))
           (catch Exception _ nil)))))

(defn save-profile-config!
  "Save profile configuration."
  [profile config]
  (ensure-dirs! profile)
  (spit (profile-config-path profile)
        (with-out-str (clojure.pprint/pprint config))))

(defn load-context-file
  "Load a context file (MD or EDN) for prompt injection.
   Supports the LDC file format: reads the file and extracts key sections."
  [path]
  (when (.exists (io/file path))
    (try
      (let [content (slurp path)]
        {:path path
         :content content
         :lines (count (str/split-lines content))})
      (catch Exception _ nil))))

(defn trace-path
  "Path for execution trace files."
  ([profile] (trace-path profile nil))
  ([profile session-id]
   (let [d (str (data-dir profile) "/traces")]
     (io/make-parents (str d "/.keep"))
     (if session-id
       (str d "/" session-id ".edn")
       d))))
