(ns butler.obligations
  (:require [clojure.edn :as edn]
            [clojure.java.io :as io]
            [clojure.pprint :as pprint]))

(defn- file-path [data-dir]
  (str data-dir "/obligations.edn"))

(defn load-obls
  "Load recurring obligations/bills."
  [data-dir]
  (let [f (file-path data-dir)]
    (if (.exists (io/file f))
      (edn/read-string (slurp f))
      [])))

(defn save!
  "Persist obligations."
  [data-dir obligations]
  (spit (file-path data-dir)
        (with-out-str (clojure.pprint/pprint obligations))))
