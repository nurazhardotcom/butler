(ns butler.specs
  "Structural validation schemas using clojure.spec.
   Defines data boundaries without type gymnastics — runtime verification at edges."
  (:require [clojure.spec.alpha :as s]))

;; ─── Financial Domain ──────────────────────────────────────────────

(s/def ::balance (s/and number? #(>= % 0)))
(s/def ::monthly-debt (s/and number? #(>= % 0)))
(s/def ::upcoming (s/coll-of number? :kind vector?))

(s/def ::checking (s/keys :req-un [::balance]))
(s/def ::liabilities (s/keys :req-un [::monthly-debt]))
(s/def ::expenses (s/keys :opt-un [::upcoming]))

(s/def ::accounts
  (s/keys :req-un [::checking]
          :opt-un [::liabilities ::expenses]))

(s/def ::emergency-reserve-months (s/and int? #(>= % 0)))

(s/def ::rules
  (s/keys :opt-un [::emergency-reserve-months]))

;; ─── Provider Configuration ────────────────────────────────────────

(s/def ::base-url string?)
(s/def ::key-env (s/nilable string?))
(s/def ::priority int?)
(s/def ::model-keyword keyword?)
(s/def ::models (s/coll-of ::model-keyword :kind set? :min-count 1))

(s/def ::provider
  (s/keys :req-un [::base-url ::priority ::models]
          :opt-un [::key-env]))

(s/def ::providers
  (s/map-of keyword? ::provider))

;; ─── Butler Configuration ──────────────────────────────────────────

(s/def ::profile string?)
(s/def ::config
  (s/keys :req-un [::accounts ::rules ::providers]
          :opt-un [::profile]))

;; ─── Tool System ───────────────────────────────────────────────────

(s/def ::tool-name string?)
(s/def ::tool-description string?)
(s/def ::tool-category #{"system" "file" "memory" "finance"})
(s/def ::tool-parameters map?) ;; JSON Schema format
(s/def ::tool-execute fn?)

(s/def ::tool
  (s/keys :req-un [::tool-name ::tool-description ::tool-parameters ::tool-execute]
          :opt-un [::tool-category]))

(s/def ::tool-args map?)
(s/def ::tool-context map?)

;; ─── LLM Messages ──────────────────────────────────────────────────

(s/def ::role #{"system" "user" "assistant" "tool"})
(s/def ::content (s/nilable string?))
(s/def ::tool-call-id string?)

(s/def ::message
  (s/keys :req-un [::role ::content]
          :opt-un [::tool-call-id]))

(s/def ::messages (s/coll-of ::message :kind vector? :min-count 1))

;; ─── Tool Calls ────────────────────────────────────────────────────

(s/def ::tool-call-name string?)
(s/def ::tool-call-arguments map?)
(s/def ::tool-call-id string?)

(s/def ::tool-call
  (s/keys :req-un [::tool-call-name ::tool-call-arguments ::tool-call-id]))

(s/def ::tool-calls (s/coll-of ::tool-call :kind vector?))

;; ─── Router Response ───────────────────────────────────────────────

(s/def ::response-content (s/nilable string?))
(s/def ::usage map?)
(s/def ::error string?)

(s/def ::router-response
  (s/or :success (s/keys :req-un [::response-content]
                         :opt-un [::tool-calls ::usage])
        :error (s/keys :req-un [::error])))

;; ─── Conversation ──────────────────────────────────────────────────

(s/def ::session-id string?)
(s/def ::metadata map?)

(s/def ::conversation
  (s/keys :req-un [::session-id ::profile ::messages]
          :opt-un [::metadata]))

;; ─── Skills ────────────────────────────────────────────────────────

(s/def ::skill-name string?)
(s/def ::skill-description string?)
(s/def ::skill-prompt string?)
(s/def ::skill-tools (s/coll-of string?))
(s/def ::version int?)

(s/def ::skill
  (s/keys :req-un [::skill-name ::skill-description ::skill-prompt]
          :opt-un [::skill-tools ::version]))

;; ─── Scheduler ─────────────────────────────────────────────────────

(s/def ::task-name string?)
(s/def ::task-cron string?)
(s/def ::task-action fn?)

(s/def ::scheduled-task
  (s/keys :req-un [::task-name ::task-cron ::task-action]))

;; ─── Validation Helpers ────────────────────────────────────────────

(defn validate!
  "Validate data against a spec. Throws on invalid data."
  [spec data]
  (when-not (s/valid? spec data)
    (throw (ex-info (str "Invalid data: " (s/explain-str spec data))
                    {:spec spec :data data :explain (s/explain-data spec data)})))
  data)

(defn valid?
  "Check if data matches spec without throwing."
  [spec data]
  (s/valid? spec data))

(defn conform-or-error
  "Conform data to spec, returning {:ok conformed} or {:error explanation}."
  [spec data]
  (let [conformed (s/conform spec data)]
    (if (= conformed ::s/invalid)
      {:error (s/explain-str spec data)
       :data data}
      {:ok conformed})))
