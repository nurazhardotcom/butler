(ns financial-butler.rules)

(defn can-afford?
  "Check if purchase-amount is affordable given current financial state.
   Returns {:approved bool :headroom N | :shortfall N}"
  [accounts {:keys [emergency-reserve-months]} purchase-amount]
  (let [balance (get accounts :checking 0)
        debt (get accounts :monthly-debt 0)
        expenses (get accounts :upcoming-expenses 0)
        reserve (* expenses (or emergency-reserve-months 3))
        discretionary (- balance debt expenses reserve)]
    (if (>= discretionary purchase-amount)
      {:approved true :headroom discretionary}
      {:approved false :shortfall (- purchase-amount discretionary)})))

(defn monthly-burn-rate
  "Total predictable monthly outflows: debt + avg expenses / reserve factor"
  [accounts rules-config]
  (let [debt (get accounts :monthly-debt 0)
        expenses (get accounts :upcoming-expenses 0)
        months (or (:emergency-reserve-months rules-config) 3)
        monthly-expenses (if (> months 0) (/ expenses months) 0)]
    (+ debt monthly-expenses)))

(defn runway
  "Months until depletion at current burn rate"
  [accounts rules-config]
  (let [balance (get accounts :checking 0)
        burn (monthly-burn-rate accounts rules-config)]
    (if (pos? burn) (/ balance burn) Float/POSITIVE_INFINITY)))
