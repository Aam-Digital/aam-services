Feature: Users start an update of a Power BI dashboard and administrators set the dashboards up

    # Power BI and Microsoft's sign-in are played by a mock server; the saved settings and the
    # PowerBiRefresh documents are real.

    Background:
        Given all default databases are created

    Scenario: Settings and dashboards cannot be used without authentication
        When the client calls GET /v1/admin/powerbi/settings
        Then the client receives status code of 401
        When the client calls GET /v1/powerbi/dashboard
        Then the client receives status code of 401

    Scenario: Only administrators who manage accounts can read the settings
        Given signed in as user app-user with password app-user-password through client app in realm dummy-realm
        When the client calls GET /v1/admin/powerbi/settings
        Then the client receives status code of 403

    Scenario: Without saved settings there are no dashboards and nothing is configured
        Given signed in as user account-admin with password account-admin-password through client app in realm dummy-realm
        When the client calls GET /v1/admin/powerbi/settings
        Then the client receives status code of 200
        Then the client receives value false for property clientSecretConfigured
        Then the client receives property dashboards as array with 0 elements
        When the client calls GET /v1/powerbi/dashboard
        Then the client receives status code of 200
        Then the client receives a json array
        Then the client receives array with 0 elements

    Scenario: An administrator saves the settings and the client secret is never returned
        Given signed in as user account-admin with password account-admin-password through client app in realm dummy-realm
        When the client calls PUT /v1/admin/powerbi/settings with body PowerBiSettings_sales
        Then the client receives status code of 200
        Then the client receives value true for property clientSecretConfigured
        Then the client receives property dashboards as array with 1 elements
        When the client calls GET /v1/admin/powerbi/settings
        Then the client receives status code of 200
        Then the client receives value true for property clientSecretConfigured
        Then the client receives value 11111111-1111-1111-1111-111111111111 for property tenantId
        Then the client receives property dashboards as array with 1 elements

    Scenario: Settings with the same dashboard key twice are rejected
        Given signed in as user account-admin with password account-admin-password through client app in realm dummy-realm
        When the client calls PUT /v1/admin/powerbi/settings with body PowerBiSettings_duplicate_key
        Then the client receives status code of 400

    Scenario: Users of the app see the configured dashboards
        Given signed in as user account-admin with password account-admin-password through client app in realm dummy-realm
        When the client calls PUT /v1/admin/powerbi/settings with body PowerBiSettings_sales
        Then the client receives status code of 200
        Given signed in as user app-user with password app-user-password through client app in realm dummy-realm
        When the client calls GET /v1/powerbi/dashboard
        Then the client receives status code of 200
        Then the client receives array with 1 elements

    Scenario: An update that finishes in time is reported as completed
        Given signed in as user account-admin with password account-admin-password through client app in realm dummy-realm
        When the client calls PUT /v1/admin/powerbi/settings with body PowerBiSettings_sales
        Then the client receives status code of 200
        Given Power BI has a failed refresh of the dataset
        When the client calls GET /v1/powerbi/dashboard/sales/refresh
        Then the client receives status code of 200
        Then the client receives value FAILED for property status
        When the client calls POST /v1/powerbi/dashboard/sales/refresh without body
        Then the client receives status code of 200
        Then the client receives value COMPLETED for property status
        When the client calls GET /v1/powerbi/dashboard/sales/refresh
        Then the client receives status code of 200
        Then the client receives value COMPLETED for property status

    Scenario: The status of a dashboard that was never updated is NONE
        Given signed in as user account-admin with password account-admin-password through client app in realm dummy-realm
        When the client calls PUT /v1/admin/powerbi/settings with body PowerBiSettings_sales
        Then the client receives status code of 200
        When the client calls GET /v1/powerbi/dashboard/sales/refresh
        Then the client receives status code of 200
        Then the client receives value NONE for property status

    Scenario: A dashboard that does not exist cannot be updated
        Given signed in as user account-admin with password account-admin-password through client app in realm dummy-realm
        When the client calls PUT /v1/admin/powerbi/settings with body PowerBiSettings_sales
        Then the client receives status code of 200
        When the client calls POST /v1/powerbi/dashboard/unknown/refresh without body
        Then the client receives status code of 404

    Scenario: An update is not started while another one is running
        Given signed in as user account-admin with password account-admin-password through client app in realm dummy-realm
        When the client calls PUT /v1/admin/powerbi/settings with body PowerBiSettings_sales
        Then the client receives status code of 200
        Given Power BI has a running refresh of the dataset
        When the client calls POST /v1/powerbi/dashboard/sales/refresh without body
        Then the client receives status code of 409

    Scenario: Power BI refusing an update (e.g. the daily limit) is reported with its message
        Given signed in as user account-admin with password account-admin-password through client app in realm dummy-realm
        When the client calls PUT /v1/admin/powerbi/settings with body PowerBiSettings_sales
        Then the client receives status code of 200
        Given Power BI rejects starting a refresh with status 429 and error TooManyRequests
        When the client calls POST /v1/powerbi/dashboard/sales/refresh without body
        Then the client receives status code of 422

    # a token is reused for a few minutes, so the app registration must be one that has not signed in before
    Scenario: A failed sign-in at Microsoft is reported as bad gateway
        Given signed in as user account-admin with password account-admin-password through client app in realm dummy-realm
        When the client calls PUT /v1/admin/powerbi/settings with body PowerBiSettings_other_app_registration
        Then the client receives status code of 200
        Given Microsoft rejects the sign-in of the Power BI app registration
        When the client calls POST /v1/powerbi/dashboard/sales/refresh without body
        Then the client receives status code of 502
