(ns butler.core
  (:require [butler.rules :as rules]
            [butler.accounts :as accounts]
            [butler.transactions :as txns]
            [butler.obligations :as obls]
            [butler.router :as router]
            [butler.tools :as tools]
            [butler.memory :as memory]
            [butler.agent :as agent]
            [butler.skills :as skills]
            [butler.evolution :as evolution]
            [butler.scheduler :as scheduler]
            [butler.gateways :as gateways]
            [butler.profiles :as profiles]
            [clojure.edn :as edn]
            [clojure.string :as str]))

(def config-file (or (System/getenv "BUTLER_CONFIG") "butler.edn"))
(def data-dir (or (System/getenv "BUTLER_DATA")
                  (str (System/getProperty "user.dir") "/.butler")))

;; ─── Configuration ─────────────────────────────────────────────────

(defn load-config [path]
  (try (edn/read-string (slurp path))
       (catch Exception _
         {:version 2
          :accounts {:checking {:balance 0}
                     :liabilities {:monthly-debt 0}
                     :expenses {:upcoming []}}
          :rules {:emergency-reserve-months 3}
          :providers {:naraya {:base-url "https://router.naraya.ai/v1"
                               :key-env "NARAYA_API_KEY"
                               :priority 1
                               :models #{:deepseek-v4-flash-naraya}}}
          :profile "default"})))

;; ─── Financial formatting (backward compat) ────────────────────────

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

;; ─── Financial tools (register as Butler tools) ────────────────────

(defn- register-financial-tools [config accounts-state]
  (tools/register!
    {:name "can_afford"
     :description "Check if a purchase amount is affordable given current finances"
     :category "finance"
     :parameters {:type "object"
                  :properties {:amount {:type "number" :description "Purchase amount in dollars"}}
                  :required ["amount"]}
     :execute (fn [args _]
                (let [amt (Long/parseLong (str (:amount args)))
                      result (rules/can-afford? accounts-state (:rules config) amt)]
                  (if (:approved result)
                    {:content (format-verdict result amt)}
                    {:content (format-verdict result amt)})))})
  (tools/register!
    {:name "financial_summary"
     :description "Get current financial snapshot: balance, debt, upcoming expenses, runway"
     :category "finance"
     :parameters {:type "object" :properties {} :required []}
     :execute (fn [_ _]
                {:content (format-summary accounts-state config)})}))

;; ─── Initialization ─────────────────────────────────────────────────

(defn init!
  "Initialize all subsystems. Called at startup."
  [config]
  (let [profile (:profile config "default")]
    (profiles/ensure-dirs! profile)
    (let [txns-data (txns/load-txns data-dir)
          obligations (obls/load-obls data-dir)
          accounts-state (accounts/compute (:accounts config) txns-data obligations)]
      ;; Register providers from config
      (doseq [[name provider] (:providers config)]
        (router/register-provider! name provider))
      ;; Register financial tools
      (register-financial-tools config accounts-state)
      ;; Init memory
      (try (memory/init! profile) (catch Exception _ nil))
      ;; Start scheduler
      (scheduler/start!)
      {:config config
       :profile profile
       :accounts-state accounts-state})))

;; ─── CLI dispatch ──────────────────────────────────────────────────

(defn cli-dispatch [args state]
  (let [[cmd & rest] args
        config (:config state)
        profile (:profile state)
        accounts-state (:accounts-state state)]
    (case cmd
      "repl" (gateways/repl-gateway profile)
      "ask" (let [conv (agent/new-conversation :profile profile)
                  query (str/join " " rest)]
              (println (-> (agent/process conv query) :response)))
      "search" (let [query (str/join " " rest)]
                 (if-let [results (try (memory/search profile query 5) (catch Exception _ nil))]
                   (doseq [r results]
                     (println (str "  [" (:session r) "] " (:snippet r))))
                   (println "No results.")))
      "skills" (let [ss (skills/list-skills profile)]
                 (if (seq ss)
                   (doseq [s ss]
                     (println (str "  " (:name s) " - " (:description s))))
                   (println "No skills yet.")))
      "evolve" (let [result (evolution/auto-evolve profile)]
                 (println "Evolution complete:" (pr-str result)))
      "memory" (let [stats (try (memory/stats profile) (catch Exception _ nil))]
                 (if stats
                   (println "Memory:" (pr-str stats))
                   (println "Memory not available.")))
      "providers" (doseq [[k v] (router/list-providers)]
                    (println (str "  " k " - " (:base-url v) " [priority " (:priority v) "]")))
      "models" (doseq [[p ms] (router/list-models)]
                 (println (str "  " p ": " (str/join ", " (map name ms)))))
      "gateway" (case (first rest)
                  "telegram" (gateways/telegram-gateway profile)
                  (println "Gateways: telegram"))
      "help" (println "Commands: repl, ask <q>, search <q>, skills, evolve, memory, providers, models, gateway, help")
      ;; Backward compatible: single number = affordability check
      (when (re-matches #"\d+" cmd)
        (let [amount (Long/parseLong cmd)]
          (println (format-verdict
                    (rules/can-afford? accounts-state (:rules config) amount) amount)))))))

;; ─── Main entry point ──────────────────────────────────────────────

(defn -main [& args]
  (let [config (load-config config-file)
        state (init! config)]
    (if (seq args)
      (cli-dispatch args state)
      (gateways/repl-gateway (:profile state)))))
