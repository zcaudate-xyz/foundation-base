(ns app.manage.config-test
  (:require [app.manage.config :as config]
            [app.manage :as manage]
            [app.manage.services :as services]
            [clojure.java.io :as io])
  (:use code.test))

(def publication {:sample {:path-resource "generated/value.txt" :create-fn (fn [] "actual publication")}})

^{:refer app.manage.config/compile-project :id declarative-service}
(fact "one service declaration configures supervision and its linked preview"
  (let [project (config/compile-project
                 {:id 'example :root "." :targets {:ui {:sources [] :outputs [] :render (fn [_] {})}}
                  :dev-servers [{:id :web :url "http://127.0.0.1:3196" :preview-target :ui :preview-path "/research"
                                 :command ["node" "server.mjs"]
                                 :companions [{:directory "." :command ["lein" "watch"]}]}]})]
    [(get-in project [:dev-servers 0 :command])
     (:previews project) (:web-pipeline project)])
  => [["node" ".cache/app.manage/config/runner.mjs" ".cache/app.manage/config/services.json" "web"]
      [{:id :web :label "web" :server :web :target :ui :url "http://127.0.0.1:3196/research"}] nil])

^{:refer app.manage.config/compile-project :id malformed-declaration}
(fact "invalid adapters, shell commands and escaped working directories fail before startup"
  (mapv (fn [declaration]
          (try (config/compile-project declaration) :accepted
               (catch Exception _ :rejected)))
        [{:targets {:broken {:adapter :typo}}}
         {:dev-servers [{:id :web :url "http://127.0.0.1:3196" :command "node server"}]}
         {:dev-servers [{:id :web :url "http://127.0.0.1:3196" :directory "../outside" :command ["node" "server"]}]}
         {:dev-servers [{:id :web :url "http://127.0.0.1:3196" :command ["node" "server"] :companions [{:command "lein watch"}]}]}])
  => [:rejected :rejected :rejected :rejected])

^{:refer app.manage.config/render-target :id pure-publication}
(fact "publication adapters invoke the declared renderer without writing project outputs"
  (let [root (.toFile (java.nio.file.Files/createTempDirectory "manage-config-" (make-array java.nio.file.attribute.FileAttribute 0)))
        project (config/compile-project
                 {:id 'example :root (str root) :default-targets [:publication]
                  :targets {:publication {:adapter :publication :publication 'app.manage.config-test/publication
                                          :sources [] :outputs ["generated/value.txt"]}}})]
    (try
      [(:artifacts (manage/render project))
       (.exists (io/file root "generated/value.txt"))
       (.exists (io/file root ".cache"))]
      (finally (.delete root))))
  => [{"generated/value.txt" "actual publication"} false false])

^{:refer app.manage.config/check-files :id assets}
(fact "file checks report missing assets and reject paths outside the project"
  [(config/check-files {:root "."} ["does-not-exist.test"])
   (try (config/check-files {:root "."} ["../outside"]) :accepted (catch Exception _ :rejected))]
  => [{:status :error :missing ["does-not-exist.test"]} :rejected])

(defn custom-pages [] {"home" {"routes" ["/"] "models" {} "actions" {}}})
^{:refer app.manage.config/compile-project :id custom-page-registry}
(fact "custom application registries can be referenced directly without an inventory adapter"
  (let [project (config/compile-project
                 {:id 'example :root "." :default-targets []
                  :pages {:application 'app.manage.config-test/custom-pages}
                  :manifest {:sources [] :depends []}})]
    (mapv #(select-keys % [:id :routes]) ((:pages project))))
  => [{:id "home" :routes ["/"]}])
