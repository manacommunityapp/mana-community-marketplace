Feature: Marketplace microservice API and admin permission guards

  Background:
    * url baseUrl

  Scenario: Unauthenticated requests are blocked and marketplace categories + admin metrics honor permissions
    * configure headers = null
    Given path '/api/v1/marketplace/categories'
    When method GET
    Then match [401, 403] contains responseStatus

    Given path '/api/v1/marketplace/categories'
    And header Authorization = 'Bearer ' + residentToken
    When method GET
    Then match [200, 403] contains responseStatus

    Given path '/api/v1/marketplace/admin/metrics'
    And header Authorization = 'Bearer ' + residentToken
    When method GET
    Then status 403

    Given path '/api/v1/marketplace/admin/metrics'
    And header Authorization = 'Bearer ' + adminToken
    When method GET
    Then match [200, 403] contains responseStatus
