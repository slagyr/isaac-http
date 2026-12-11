(ns isaac.http.auth
  "Principal authentication and handler-level scope enforcement."
  (:require
    [c3kit.apron.util :as util])
  (:import
    (java.nio.charset StandardCharsets)
    (java.security MessageDigest)
    (java.time Instant LocalDate)
    (java.time.format DateTimeParseException)))

(defn sha256 [secret]
  (let [digest (.digest (MessageDigest/getInstance "SHA-256")
                        (.getBytes (str secret) StandardCharsets/UTF_8))]
    (str "sha256:" (apply str (map #(format "%02x" (bit-and % 0xff)) digest)))))

(defn- secure= [left right]
  (MessageDigest/isEqual (.getBytes (str left) StandardCharsets/UTF_8)
                         (.getBytes (str right) StandardCharsets/UTF_8)))

(defn expired? [expires]
  (when (seq expires)
    (try
      (.isBefore (LocalDate/parse expires) (LocalDate/now))
      (catch DateTimeParseException _
        (try
          (.isBefore (Instant/parse expires) (Instant/now))
          (catch DateTimeParseException _
            true))))))

(def ^:dynamic *identity-verifiers* (atom {}))

(defn register-identity-verifier! [verifier]
  (let [id (or (some-> verifier meta :name) verifier)]
    (swap! *identity-verifiers* assoc id
           (if (symbol? verifier)
             (some-> (util/resolve-var verifier) deref)
             verifier))
    id))

(defn register-identity-entry!
  "Per-entry factory for :isaac.http/identity. A MapEntry `[id rule]` is a
   data-shaped OIDC trust rule. A symbol (legacy) is a code verifier."
  [entry]
  (cond
    (or (instance? clojure.lang.MapEntry entry)
        (and (sequential? entry) (= 2 (count entry)) (not (map? entry))))
    (let [[id rule] entry]
      (register-identity-verifier!
        (with-meta (assoc (or rule {}) :id id) {:name id})))

    (symbol? entry)
    (register-identity-verifier! entry)

    (fn? entry)
    (register-identity-verifier! entry)

    (map? entry)
    (register-identity-verifier!
      (with-meta entry {:name (or (:id entry) (:issuer entry) entry)}))

    :else
    (register-identity-verifier! entry)))

(defn identity-verifiers []
  (vals @*identity-verifiers*))

(defn- rule-id [rule]
  (or (:id rule) (:issuer rule)))

(defn- registered-rules
  "Data-shaped rules contributed by modules, keyed by rule id."
  []
  (into {} (map (juxt rule-id identity) (filter map? (identity-verifiers)))))

(defn config-rules
  "Operator-declared trust rules under http.auth.identity, keyed by rule id.
   Trusting an issuer is configuration; the shape is the one modules contribute."
  [cfg]
  (reduce-kv (fn [acc id rule]
               (cond-> acc
                 (map? rule) (assoc id (assoc rule :id id))))
             {}
             (get-in cfg [:http :auth :identity] {})))

(defn identity-rules
  "Registered rules merged with the configured ones. A config rule with a
   registered rule's id wins — the operator overrides the module."
  ([] (identity-rules nil))
  ([cfg] (vals (merge (registered-rules) (config-rules cfg)))))

(defn- overlap-name [name]
  (keyword (str (clojure.core/name name) "@prev")))

(defn- with-overlap-twins [configured]
  (reduce-kv
    (fn [acc name principal]
      (if-let [twin (get principal :previous)]
        (assoc acc (overlap-name name) twin)
        acc))
    configured
    configured))

(defn principals [cfg]
  (let [configured (with-overlap-twins (get-in cfg [:http :auth :principals] {}))
        legacy     (get-in cfg [:http :auth :token])]
    (cond-> configured
      (and (seq legacy) (not (contains? configured :admin)))
      (assoc :admin {:hash (sha256 legacy) :scopes #{:*} :legacy? true}))))

(defn authenticate [cfg bearer]
  (when (seq bearer)
    (let [candidate (sha256 bearer)
          matches   (mapv (fn [[name principal]]
                            [(secure= (:hash principal) candidate) name principal])
                          (principals cfg))]
      (some (fn [[match? name principal]]
              (when match? (assoc principal :name name :via :token)))
            matches))))

(defn authorized? [principal scope]
  (let [scopes (set (map #(if (keyword? %) % (keyword %)) (:scopes principal)))]
    (or (contains? scopes :*)
        (contains? scopes scope)
        (and (nil? (namespace scope))
             (some #(= (name scope) (namespace %)) scopes)))))

(defn valid-expiration? [expires]
  (or (nil? expires)
      (try
        (LocalDate/parse expires)
        true
        (catch DateTimeParseException _
          (try
            (Instant/parse expires)
            true
            (catch DateTimeParseException _
              false))))))

(defn validate-principals [{:keys [config]}]
  (let [principals (get-in config [:http :auth :principals])]
    {:errors
     (vec
       (mapcat
         (fn [[name principal]]
           (let [prefix (str "http.auth.principals." (clojure.core/name name))]
             (cond-> []
               (empty? (:scopes principal))
               (conj {:key (str prefix ".scopes") :value "must not be empty"})

               (not (valid-expiration? (:expires principal)))
               (conj {:key (str prefix ".expires") :value "must be an ISO date (YYYY-MM-DD)"})

               (and (:previous principal)
                    (not (valid-expiration? (get-in principal [:previous :expires]))))
               (conj {:key (str prefix ".previous.expires") :value "must be an ISO date (YYYY-MM-DD)"}))))
         principals))}))

(def ^:private required-rule-keys [:issuer :jwks :audience :principal])

(defn validate-identity-rules
  "A trust rule without issuer, jwks, audience or principal verifies nothing;
   it is a config error, not a silent no-op."
  [{:keys [config]}]
  (let [rules (get-in config [:http :auth :identity])]
    {:errors
     (vec
       (mapcat
         (fn [[id rule]]
           (let [prefix (str "http.auth.identity." (clojure.core/name id))]
             (concat
               (for [rule-key required-rule-keys
                     :when (nil? (get rule rule-key))]
                 {:key   (str prefix "." (clojure.core/name rule-key))
                  :value "must be present"})
               (when (and (map? (:principal rule))
                          (not (or (some? (get-in rule [:principal :name]))
                                   (some? (get-in rule [:principal :name-claim])))))
                 [{:key (str prefix ".principal.name")
                   :value "name or name-claim must be present"}]))))
         rules))}))

(defn require-scope! [request scope]
  (when-not (authorized? (:isaac/principal request) scope)
    (throw (ex-info "forbidden" {:status 403 :isaac.http/reason :scope :scope scope})))
  request)
