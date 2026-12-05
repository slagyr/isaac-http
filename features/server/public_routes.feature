Feature: Public routes, opened by the operator
  Some doors must answer a client that holds no credential yet, such as a
  web page's shell and scripts, which a browser fetches before it can sign
  in. A route is public only when two parties agree:

  - its module declares the route entry `:public true`, saying it is safe to
    serve without a principal, and
  - the operator lists its path under `:http :public`, opening that door on
    this host.

  Neither can do it alone. A declared route stays behind its scope until the
  operator lists it, and listing a route that was not declared public opens
  nothing. A public request skips the credential check and carries no
  principal; burst throttling and the request log still apply. The server
  logs every public route it opens, at startup and on each config reload, so
  the open doors are always visible (isaac-tg7n).

  @wip
  Scenario: an opened public route answers without credentials and is logged as public
    Given config:
      | http.host   | 0.0.0.0             |
      | http.public | #{"/fixture/shell"} |
    And principal "ci" is configured with secret "ci-secret" and scopes "hail/send"
    And a fixture route GET "/fixture/shell" requires scope "lido" and is declared public
    And the Isaac server is started
    When the client sends GET "/fixture/shell"
    Then the response status is 200
    And the log has entries matching:
      | event         | uri            | public |
      | :http/request | /fixture/shell | true   |

  @wip
  Scenario: a declared-public route the operator has not opened still requires its scope
    Given config:
      | http.host | 0.0.0.0 |
    And principal "ci" is configured with secret "ci-secret" and scopes "hail/send"
    And a fixture route GET "/fixture/lobby" requires scope "lido" and is declared public
    And the Isaac server is started
    When the client sends GET "/fixture/lobby"
    Then the response status is 401
    When the client sends GET "/fixture/lobby" with header "Authorization: Bearer ci-secret"
    Then the response status is 403

  @wip
  Scenario: the operator cannot open a route its module did not declare public
    Given config:
      | http.host   | 0.0.0.0             |
      | http.public | #{"/fixture/vault"} |
    And principal "ci" is configured with secret "ci-secret" and scopes "hail/send"
    And a fixture route GET "/fixture/vault" requires scope "lido"
    And the Isaac server is started
    When the client sends GET "/fixture/vault"
    Then the response status is 401

  @wip
  Scenario: the server logs each public route it opens, at startup and on reload
    Given config:
      | http.host   | 0.0.0.0             |
      | http.public | #{"/fixture/shell"} |
    And principal "ci" is configured with secret "ci-secret" and scopes "hail/send"
    And a fixture route GET "/fixture/shell" requires scope "lido" and is declared public
    And a fixture route GET "/fixture/porch" requires scope "lido" and is declared public
    And the Isaac server is started
    Then the log has entries matching:
      | event              | path           |
      | :http/public-route | /fixture/shell |
    When config changes to:
      | http.public | #{"/fixture/shell" "/fixture/porch"} |
    And the isaac config is reloaded
    Then the log has entries matching:
      | event              | path           |
      | :http/public-route | /fixture/porch |

  @wip
  Scenario: removing a path from the public list closes the door without a restart
    Given config:
      | http.host   | 0.0.0.0             |
      | http.public | #{"/fixture/shell"} |
    And principal "ci" is configured with secret "ci-secret" and scopes "hail/send"
    And a fixture route GET "/fixture/shell" requires scope "lido" and is declared public
    And the Isaac server is started
    When the client sends GET "/fixture/shell"
    Then the response status is 200
    When config changes to:
      | http.public | #{} |
    And the isaac config is reloaded
    And the client sends GET "/fixture/shell"
    Then the response status is 401

  @wip
  Scenario: config validate warns about a public path that no route declares public
    Given config:
      | http.public | #{"/fixture/nowhere"} |
    When isaac is run with "config validate"
    Then the stderr matches:
      | pattern                       |
      | http\.public.*/fixture/nowhere |
    And the stdout contains "OK"
    And the exit code is 0
