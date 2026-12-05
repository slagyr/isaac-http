(ns isaac.http.public
  (:require
    [isaac.foundation.reconfigurable :as reconfigurable]
    [isaac.http.routes :as routes]))

(deftype PublicObserver []
  reconfigurable/Reconfigurable
  (on-load [_ _])
  (on-config-change! [_ _ new-http]
    (routes/log-public-routes! {:http new-http}))
  (on-unload [_ _]))

(defn create-observer [_]
  (->PublicObserver))
