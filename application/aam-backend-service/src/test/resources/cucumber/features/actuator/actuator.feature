Feature: the health endpoint can be retrieved

    Scenario: client makes call to GET /actuator/health
        When the client calls GET /actuator/health
        Then the client receives an json object
        Then the client receives status code of 200
        And the client receives value UP for property status
        And the client receives value UP at json path /components/couchDb/status
        And the client receives value UP at json path /components/sqs/status

    Scenario: client makes call to GET /actuator/health/readiness
        When the client calls GET /actuator/health/readiness
        Then the client receives status code of 200
        And the client receives value UP for property status
