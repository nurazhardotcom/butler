(ns butler.web
  "Web-based GUI gateway — Babashka HTTP server + HTMX.
   Opens browser automatically, provides chat interface."
  (:require [org.httpkit.server :as http]
            [clojure.string :as str]
            [butler.agent :as agent]
            [butler.tools :as tools]
            [butler.memory :as memory]
            [butler.profiles :as profiles]))

(defonce server (atom nil))
(defonce conversations (atom {}))

(defn- html-response [body]
  {:status 200
   :headers {"Content-Type" "text/html; charset=utf-8"}
   :body body})

(defn- json-response [data]
  {:status 200
   :headers {"Content-Type" "application/json"}
   :body (pr-str data)})

(defn index-page []
  (str/join "\n"
    ["<!DOCTYPE html>"
     "<html>"
     "<head>"
     "  <meta charset='utf-8'>"
     "  <title>Butler</title>"
     "  <script src='https://unpkg.com/htmx.org@1.9.10'></script>"
     "  <style>"
     "    body { font-family: system-ui; margin: 0; background: #1a1a1a; color: #e0e0e0; }"
     "    .container { max-width: 800px; margin: 0 auto; padding: 20px; }"
     "    .header { border-bottom: 1px solid #333; padding-bottom: 10px; margin-bottom: 20px; }"
     "    .messages { height: 500px; overflow-y: auto; border: 1px solid #333; padding: 10px; margin-bottom: 10px; background: #0d0d0d; }"
     "    .message { margin: 10px 0; padding: 8px; border-radius: 4px; }"
     "    .user { background: #2d4a7c; }"
     "    .assistant { background: #1a3d2e; }"
     "    .input-area { display: flex; gap: 10px; }"
     "    input[type='text'] { flex: 1; padding: 10px; background: #0d0d0d; color: #e0e0e0; border: 1px solid #333; border-radius: 4px; }"
     "    button { padding: 10px 20px; background: #2d4a7c; color: #e0e0e0; border: none; border-radius: 4px; cursor: pointer; }"
     "    button:hover { background: #3d5a8c; }"
     "  </style>"
     "</head>"
     "<body>"
     "  <div class='container'>"
     "    <div class='header'>"
     "      <h1>Butler</h1>"
     "      <p>Personal AI Agent — Financial Manager</p>"
     "    </div>"
     "    <div id='messages' class='messages'></div>"
     "    <div class='input-area'>"
     "      <input type='text' id='input' name='message' placeholder='Ask Butler...' "
     "             hx-post='/send' hx-target='#messages' hx-swap='beforeend' "
     "             hx-on='htmx:afterRequest: this.value=\"\"; document.getElementById(\"messages\").scrollTop = 999999'>"
     "      <button hx-post='/send' hx-target='#messages' hx-swap='beforeend' "
     "              hx-include='#input' hx-on='htmx:afterRequest: document.getElementById(\"input\").value=\"\"; document.getElementById(\"messages\").scrollTop = 999999'>"
     "        Send"
     "      </button>"
     "    </div>"
     "  </div>"
     "  <script>"
     "    document.addEventListener('DOMContentLoaded', function() {"
     "      document.getElementById('input').focus();"
     "    });"
     "  </script>"
     "</body>"
     "</html>"]))

(defn handle-send [req]
  (let [msg (get-in req [:params :message])
        session-id "default"
        conv (or (get @conversations session-id)
                 (agent/new-conversation :profile "default"))
        result (agent/process conv msg)
        response (:response result)]
    (swap! conversations assoc session-id (:conversation result))
    {:status 200
     :headers {"Content-Type" "text/html"}
     :body (str "<div class='message user'><strong>You:</strong> " msg "</div>"
                "<div class='message assistant'><strong>Butler:</strong> " response "</div>")}))

(defn handler [req]
  (let [path (:uri req)
        method (:request-method req)]
    (cond
      (and (= path "/") (= method :get))
      (html-response (index-page))

      (and (= path "/send") (= method :post))
      (handle-send req)

      :else
      {:status 404 :body "Not found"})))

(defn start!
  "Start the web server and open browser."
  [port]
  (let [port (or port 3000)]
    (reset! server (http/run-server handler {:port port}))
    (println (str "Butler GUI running at http://localhost:" port))
    (try
      (let [cmd (cond
                  (some #(System/getenv %) ["DISPLAY" "WAYLAND_DISPLAY"])
                  (cond
                    (.exists (java.io.File. "/usr/bin/xdg-open")) ["xdg-open" (str "http://localhost:" port)]
                    (.exists (java.io.File. "/usr/bin/open")) ["open" (str "http://localhost:" port)]
                    :else nil)
                  :else nil)]
        (when cmd
          (apply clojure.java.shell/sh cmd)))
      (catch Exception e
        (println "Could not open browser:" (.getMessage e))))
    (println "Press Ctrl+C to stop.")))

(defn stop! []
  (when-let [s @server]
    (s)
    (reset! server nil)
    (println "Server stopped.")))
