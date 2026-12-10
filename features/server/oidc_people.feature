Feature: People sign in through an OIDC trust rule
  A trust rule can admit several people and tell them apart. A set under
  :claims matches any of its members, which makes an allow-list. A
  :principal with :name-claim names each caller from that claim of the
  verified token, so two people admitted by one rule are two principals.
  The request log names the person and the rule that admitted them.

  Background:
    Given an Isaac root at "target/oidc-people-state"
    And config:
      | http.host                                              | 0.0.0.0                                 |
      | http.auth.identity.lantern-staff.issuer                | https://accounts.lantern.test           |
      | http.auth.identity.lantern-staff.jwks                  | https://accounts.lantern.test/certs     |
      | http.auth.identity.lantern-staff.audience              | projects/harbor/topics/push             |
      | http.auth.identity.lantern-staff.claims.email          | #{"ada@harbor.test" "grace@harbor.test"} |
      | http.auth.identity.lantern-staff.claims.email_verified | true                                    |
      | http.auth.identity.lantern-staff.principal.name-claim  | email                                   |
      | http.auth.identity.lantern-staff.principal.scopes      | #{:google/push}                         |
    And no OIDC trust rule is registered by any module
    And the JWKS stub serves the issuer key
    And a fixture route GET "/fixture/scoped" requires scope "google/push"

  @wip
  Scenario: two people admitted by one rule are two principals, each named by their email
    Given the Isaac server is started
    And a signed JWT bearer with claims:
      | email | ada@harbor.test |
    When the client sends GET "/fixture/scoped" with the signed JWT
    Then the response status is 200
    Given a signed JWT bearer with claims:
      | email | grace@harbor.test |
    When the client sends GET "/fixture/scoped" with the signed JWT
    Then the response status is 200
    And the log has entries matching:
      | event         | principal         | via           | uri             |
      | :http/request | ada@harbor.test   | lantern-staff | /fixture/scoped |
      | :http/request | grace@harbor.test | lantern-staff | /fixture/scoped |

  @wip
  Scenario: an email that is not on the rule's list is refused with 401 :claims
    Given the Isaac server is started
    And a signed JWT bearer with claims:
      | email | mallory@harbor.test |
    When the client sends GET "/fixture/scoped" with the signed JWT
    Then the response status is 401
    And the log has entries matching:
      | event         | reason  |
      | :auth/refused | :claims |

  @wip
  Scenario: auth list shows a rule that names people by a claim
    When isaac is run with "http auth list"
    Then the exit code is 0
    And the stdout matches:
      | pattern                      |
      | lantern-staff \(oidc\)       |
      | named by email               |
      | ada@harbor.test              |
      | grace@harbor.test            |
