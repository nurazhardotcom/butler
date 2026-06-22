(ns butler.dev
  "Development utilities for REPL-driven workflow.
   Connect via: bb task nrepl
   Then evaluate individual expressions to inject, test, and verify live."
  (:require [butler.core :as core]
            [butler.tools :as tools]
            [butler.memory :as memory]
            [butler.router :as router]
            [butler.specs :as specs]))

(defonce system (atom nil))

(defn init!
  "Initialize the Butler system for interactive development.
   Call this once after connecting to nREPL."
  []
  (reset! system (core/init! (core/load-config "butler.edn")))
  (println "✓ Butler system initialized"))

(defn reload!
  "Hot-reload all namespaces and reinitialize system.
   Use after modifying source files."
  []
  (doseq [ns ['butler.core 'butler.tools 'butler.memory
              'butler.router 'butler.specs 'butler.dev]]
    (require ns :reload))
  (println "✓ Namespaces reloaded")
  (init!))

(defn list-tools
  "List all registered tools."
  []
  (doseq [tool (tools/list-tools)]
    (println (str "  " (:name tool) " — " (:description tool)))))

(defn test-tool
  "Execute a tool by name with sample args."
  [tool-name args]
  (let [result (tools/execute tool-name args (:system @system))]
    (println "Result:" result)
    result))

(defn check-memory
  "Check memory system status."
  []
  (println "Memory stats:" (memory/stats "default")))

(defn list-providers
  "List configured LLM providers."
  []
  (doseq [[k v] (router/list-providers)]
    (println (str "  " k " — " (:base-url v) " [priority " (:priority v) "]"))))

(println "Dev utilities loaded. Run (init!) to start the system.")
