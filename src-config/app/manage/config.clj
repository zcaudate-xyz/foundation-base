(ns app.manage.config
  "EDN project declarations over the standard app.manage interfaces."
  (:require [app.manage :as manage]
            [app.manage.make :as make]
            [app.manage.manifest :as manifest]
            [app.manage.server :as server]
            [app.manage.services :as services]
            [clojure.edn :as edn]
            [clojure.java.io :as io]
            [clojure.string :as str]
            [clojure.data.json :as json]))

(defn value [reference]
  (if (symbol? reference) (var-get (requiring-resolve reference)) reference))

(defn read-config [path]
  (with-open [reader (java.io.PushbackReader. (io/reader path))]
    (let [config (edn/read {:eof nil} reader)]
      (when-not (map? config) (throw (ex-info "Workbench config must be an EDN map" {:path path})))
      config)))

(defn page-inventory [{:keys [provider sites]}]
  (into (sorted-map)
        (for [[site {:keys [source-root]}] (sort-by key (value sites))
              {:keys [path namespace requirements]} ((value provider) source-root)
              :let [prefix (str/replace source-root #"/$" "")
                    relative (str/replace (str (.relativize (.toPath (io/file prefix)) (.toPath (io/file path)))) "\\" "/")
                    suffix (-> relative (str/replace #"\.clj$" "") (str/replace "_" "-"))
                    route (str "/" (str/replace suffix #"(^|/)index$" "$1"))
                    route (if (= route "/") route (str/replace route #"/$" ""))]]
          [(str (name site) "/" namespace)
           {"routes" [(str "/" (name site) route)] "site" (name site) "route" route
            "source" path "namespace" (str namespace) "requirements" requirements
            "models" {} "actions" {} "runtime" "Contract declaration; runtime verification not configured"}])))

(defn render-target [{:keys [adapter config publication load] :as declaration} context]
  (case adapter
    :publication
    (do (doseq [module load] (require module))
        (into {} (for [[_ {:keys [path-resource create-fn]}] (value publication)]
                   [path-resource ((value create-fn))])))
    :make-modules
    (let [{:keys [build default]} @(:instance (value config))
          sections (for [section default :when (#{:module.directory :module.single} (:type section))]
                     (update section :target #(str build (or % ""))))]
      (make/render-sections context {:sections sections}))
    (throw (ex-info "Unknown target adapter" {:adapter adapter}))))

(defn check-files [project paths]
  (let [missing (vec (remove #(.isFile (manage/project-file project %)) paths))]
    {:status (if (seq missing) :error :ok) :missing missing}))

(defn step [declaration]
  (if (= :files-exist (:adapter declaration))
    (-> declaration (dissoc :adapter :paths)
        (assoc :run (fn [{:keys [project]}] (check-files project (:paths declaration)))))
    (if (:adapter declaration)
      (throw (ex-info "Unknown step adapter" {:adapter (:adapter declaration)})) declaration)))

(defn service-definition [declaration]
  (let [{:keys [id companions command]} declaration]
    (when-not (and id (vector? command) (seq command) (every? string? command))
      (throw (ex-info "Service needs an id and command vector" {:id id})))
    (doseq [{:keys [env]} (cons declaration companions)]
      (when-not (or (nil? env) (and (map? env) (every? string? (concat (keys env) (vals env)))))
        (throw (ex-info "Service environment must contain string keys and values" {:id id}))))
    (doseq [item companions]
      (when-not (and (vector? (:command item)) (seq (:command item)) (every? string? (:command item)))
        (throw (ex-info "Companion needs a command vector" {:id id}))))
    (-> declaration
        (dissoc :companions :required-files :required-message :preview-target :preview-path :directory :env)
        (assoc :command ["node" ".cache/app.manage/config/runner.mjs"
                         ".cache/app.manage/config/services.json" (name id)]))))

(defn compile-project [config]
  (let [servers (:dev-servers config)
        project (-> (merge (value (:base-project config))
                           (dissoc config :base-project :pages :port :manifest :targets))
                    (update :project-sources #(vec (distinct %)))
                    (assoc :dev-servers (mapv service-definition servers))
                    (update :targets merge
                            (into {} (for [[id declaration] (:targets config)]
                                       [id (if (:adapter declaration)
                                             (assoc (dissoc declaration :adapter :config :publication :load)
                                                    :render (partial render-target declaration)) declaration)])))
                    (update :web-pipeline #(when % (into {} (for [[id stage] %]
                                                     [id (update stage :steps (fn [steps] (mapv step steps)))])))))
        previews (vec (for [{:keys [id label url preview-target preview-path]} servers :when preview-target]
                        {:id id :label (or label (name id)) :server id :target preview-target
                         :url (str url (or preview-path ""))}))
        project (update project :previews #(into (vec %) previews))]
    (services/definitions project)
    (doseq [{:keys [directory required-files companions]} servers
            path (concat (when directory [directory]) required-files (keep :directory companions))]
      (when-not (= "." path) (manage/project-file project path)))
    (doseq [[id declaration] (:targets config)]
      (when (and (:adapter declaration) (not (#{:publication :make-modules} (:adapter declaration))))
        (throw (ex-info "Unknown target adapter" {:target id :adapter (:adapter declaration)}))))
    (if-let [pages (:pages config)]
      (manifest/with-workbench project
        (merge (:manifest config) (if (:provider pages) {:application #(page-inventory pages)} pages)))
      project)))

(defn project [path]
  (let [config (read-config path)]
    (compile-project (update config :project-sources (fnil conj []) path))))

(defn prepare-services! [project config]
  (let [directory (manage/project-file project ".cache/app.manage/config")]
    (.mkdirs directory)
    (spit (io/file directory "runner.mjs") (slurp (io/resource "assets/app.manage/config-runner.mjs")))
    (spit (io/file directory "services.json") (json/write-str (:dev-servers config)))))

(defn serve! [path options]
  (let [config (read-config path) compiled (project path)]
    (prepare-services! compiled config)
    (server/start! (constantly compiled) (merge {:port (or (:port config) 8130)} options))))

(defn -main [path & args]
  (if (seq args)
    (do (intern 'app.manage.config 'PROJECT (project path))
        (apply manage/-main "app.manage.config/PROJECT" args))
    (let [server (serve! path {})]
      (.addShutdownHook (Runtime/getRuntime) (Thread. #(server/stop! server)))
      (println (str "app.manage: http://127.0.0.1:" (:port server)))
      @(promise))))
