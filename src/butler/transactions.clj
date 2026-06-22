(ns butler.transactions
  (:require [clojure.edn :as edn]
            [clojure.java.io :as io]
            [clojure.pprint :as pprint]))

(defn- file-path [data-dir]
  (str data-dir "/history/transactions.edn"))

(defn load-txns
  "Load all transactions, newest first."
  [data-dir]
  (let [f (file-path data-dir)]
    (if (.exists (io/file f))
      (vec (reverse (edn/read-string (slurp f))))
      [])))

(defn record!
  "Record a transaction with timestamp."
  [data-dir desc amount]
  (let [f (file-path data-dir)
        txns (conj (load-txns data-dir)
                   {:date (java.time.LocalDate/now)
                    :desc desc
                    :amount amount})
        db (vec (reverse txns))]
    (spit f (with-out-str (pprint/pprint db)))))

(defn recent
  "Most recent N transactions."
  [data-dir & [n]]
  (take (or n 20) (load-txns data-dir)))
