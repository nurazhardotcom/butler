(ns financial-butler.core
  (:require [financial-butler.rules :as rules]
            [financial-butler.accounts :as accounts]
            [financial-butler.transactions :as txns]
            [financial-butler.obligations :as obls]
            [clojure.edn :as edn]
            [clojure.string :as str]))

(def config-file (or (System/getenv "BUTLER_CONFIG") "butler.edn"))
(def data-dir (or (System/getenv "BUTLER_DATA") ".butler"))

(defn ensure-dirs! []
  (clojure.java.io/make-parents (str data-dir "/.keep"))
  (clojure.java.io/make-parents (str data-dir "/history/.keep")))

(defn load-config [path]
  (try (edn/read-string (slurp path))
       (catch Exception _
         (println "No config at" path "- using defaults")
         {:accounts {:checking {:balance 0}
                     :liabilities {:monthly-debt 0}
                     :expenses {:upcoming []}}
          :rules {:emergency-reserve-months 3}})))

(defn save-config [config]
  (spit config-file (with-out-str (clojure.pprint/pprint config))))

(defn format-verdict [result amount]
  (let [a (Math/abs ^long amount)]
    (if (:approved result)
      (str "✓ Approved — $" a " fits within discretionary budget.\n"
           "  Remaining headroom: $" (:headroom result))
      (str "✗ Not now — $" a " exceeds available discretionary funds.\n"
           "  Shortfall: $" (:shortfall result)
           "\n  Options: defer, reduce amount, or reallocate from another category."))))

(defn format-summary [accounts config]
  (let [rules-config (:rules config)
        balance (get accounts :checking 0)
        debt (get accounts :monthly-debt 0)
        expenses (get accounts :upcoming-expenses 0)
        reserve (* expenses (or (:emergency-reserve-months rules-config) 3))
        discretionary (- balance debt expenses reserve)]
    (str "── Financial Snapshot ──\n"
         "  Checking:         $" balance "\n"
         "  Monthly debt:     $" debt "\n"
         "  Upcoming (30d):   $" expenses "\n"
         "  Emergency fund:   $" reserve "\n"
         "  Discretionary:    $" discretionary "\n"
         "────────────────────────")))

(defn handle-command [cmd args config accounts-state]
  (case cmd
    "check" (let [amount (Long/parseLong (first args))]
              (println (format-verdict
                        (rules/can-afford? accounts-state (:rules config) amount) amount)))
    "balance" (println "Checking:" (get accounts-state :checking 0))
    "summary" (println (format-summary accounts-state config))
    "txn" (let [[desc amount-str] args
                amount (Long/parseLong amount-str)]
            (txns/record! data-dir desc amount)
            (println "Recorded: $" amount "—" desc))
    "history" (doseq [t (take 20 (txns/recent data-dir))]
                (println (str (:date t) "  $" (:amount t) "  " (:desc t))))
    "obligations" (doseq [o (obls/load data-dir)]
                    (println (str "  " (:name o) " - $" (:amount o) "/" (:period o))))
    "help" (println "Commands: check <amt>, balance, summary, txn <desc> <amt>, history, obligations, help, exit")
    "exit" (println "Goodbye.") (System/exit 0)
    (println "Unknown:" cmd ". Try: help")))

(defn repl [{:keys [config accounts-state]}]
  (println "── Financial Butler ──")
  (println "Ask me: check <amount>, balance, summary, txn, history, help")
  (loop []
    (print "> ") (flush)
    (let [line (read-line)]
      (when line
        (let [trimmed (str/trim line)]
          (when (seq trimmed)
            (let [[cmd & args] (str/split trimmed #"\s+")]
              (handle-command cmd args config accounts-state))))
        (recur)))))

(defn -main [& args]
  (ensure-dirs!)
  (let [config (load-config config-file)
        txns-data (txns/load data-dir)
        obligations (obls/load data-dir)
        accounts-state (accounts/compute (:accounts config) txns-data obligations)]
    (if (seq args)
      (let [amount (Long/parseLong (first args))]
        (println (format-verdict
                  (rules/can-afford? accounts-state (:rules config) amount) amount)))
      (repl {:config config :accounts-state accounts-state}))))
