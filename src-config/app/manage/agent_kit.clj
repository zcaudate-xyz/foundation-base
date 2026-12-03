(ns app.manage.agent-kit
  "Packaged entry point for the portable repository agent kit."
  (:require [clojure.java.io :as io]
            [app.manage.process :as process]))
(defn -main [& args]
  (let [file (java.io.File/createTempFile "app-manage-agent-kit-" ".mjs")]
    (try
      (spit file (slurp (io/resource "assets/app.manage/agent-kit/agent-kit.mjs")))
      (let [result (process/run {:root "." :command (into ["node" (str file)] args) :timeout-ms 120000})]
        (print (:stdout result)) (flush) (binding [*out* *err*] (print (:stderr result)) (flush))
        (.delete file)
        (System/exit (or (:exit result) 1)))
      (finally (.delete file)))))
