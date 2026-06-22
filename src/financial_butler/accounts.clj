(ns financial-butler.accounts)

(defn compute
  "Compute current financial state from config + live data.
   Returns {:checking N :monthly-debt N :upcoming-expenses N}"
  [account-config transactions obligations]
  (let [checking (or (get-in account-config [:checking :balance]) 0)
        debt (or (get-in account-config [:liabilities :monthly-debt]) 0)
        debt (+ debt (reduce + 0 (map :amount obligations)))
        config-upcoming (get-in account-config [:expenses :upcoming] [])
        upcoming (reduce + 0 (concat config-upcoming (map :amount transactions)))]
    {:checking checking
     :monthly-debt debt
     :upcoming-expenses upcoming}))
