(ns isaac.http.routes-spec
  (:require
    [isaac.agent.comm.registry :as comm-registry]
    [isaac.foundation.fs :as fs]
    [isaac.http.routes :as sut]
    [isaac.foundation.nexus :as nexus]
    [speclj.core :refer :all]))

(defn exact-handler [_request]
  {:status 201 :body "exact"})

(defn post-handler [request]
  {:body request :status 202})

(defn webhook-test-handler [request]
  {:status 204 :body request})

(describe "Routes"

  #_{:clj-kondo/ignore [:invalid-arity]}
  (around [it]
    (nexus/-with-nested-nexus {:fs (fs/mem-fs)}
      (binding [comm-registry/*registry* (atom (comm-registry/fresh-registry))
                sut/*registry*           (atom (sut/fresh-registry))]
        (it))))

  (it "dispatches exact routes registered at runtime"
    (sut/register-route! :get "/bibelot" #'exact-handler)
    (should= {:status 201 :body "exact"}
             (sut/handler {:request-method :get :uri "/bibelot"})))

  (it "passes request to exact route handlers"
    (sut/register-route! :post "/thingy" #'post-handler)
    (let [request {:request-method :post :uri "/thingy" :body "payload"}
          opts    {:cfg {:mode :test}}]
      (should= {:status 202 :body (assoc request :config {:mode :test})}
               (sut/handler opts request))))

  (it "routes GET /status to status handler"
    (let [response (sut/handler {:request-method :get :uri "/status"})]
      (should= 200 (:status response))))

  (it "dispatches wildcard webhook routes registered at runtime"
    (sut/register-route! :* "/hooks/*" #'webhook-test-handler)
    (let [request {:request-method :post :uri "/hooks/bibelot"}
          opts    {:cfg {:mode :test}}]
      (should= {:status 204
                :body   (assoc request :config {:mode :test} :route-params {:* "bibelot"})}
               (sut/handler opts request))))

  (it "opens a wildcard only by its declared path, not by the concrete request URI"
    (sut/register-route-entry! {:method :get :path "/shell/*" :handler 'isaac.http.routes-spec/exact-handler
                                :scope :lido :public true})
    (should= #{"/shell/*"} (sut/open-public-paths {:http {:public #{"/shell/*" "/status"}}}))
    (should= true (:public (sut/matched-route {:request-method :get :uri "/shell/style.css"})))
    (should= :* (sut/required-scope {:request-method :get :uri "/status"})))

  (it "keeps a replaced route private when its replacement is not public"
    (sut/register-route-entry! {:method :get :path "/shell" :handler 'isaac.http.routes-spec/exact-handler
                                :public true})
    (sut/register-route-entry! {:method :get :path "/shell" :handler 'isaac.http.routes-spec/exact-handler})
    (should= #{} (sut/open-public-paths {:http {:public #{"/shell"}}})))

  (it "warns only for listed paths without a public module declaration"
    (should= {:warnings [{:key "http.public" :value "/vault is not declared public"}]}
             (sut/validate-public-paths
               {:config {:http {:public #{"/shell/*" "/vault"}}}
                :module-index {:shell {:manifest {:isaac.http/route [{:path "/shell/*" :public true}
                                                                     {:path "/vault"}]}}}})))

  (it "returns 404 for unknown paths"
    (let [response (sut/handler {:request-method :get :uri "/unknown"})]
      (should= 404 (:status response))))

  (it "returns 404 for unknown methods on known paths"
    (let [response (sut/handler {:request-method :post :uri "/status"})]
      (should= 404 (:status response))))

  (it "GET /error throws an exception"
    (should-throw (sut/handler {:request-method :get :uri "/error"})))

  )