package com.aamdigital.aambackendservice.common.couchdb.health

import com.aamdigital.aambackendservice.common.couchdb.di.CouchDbClientConfiguration
import com.fasterxml.jackson.databind.JsonNode
import org.springframework.boot.health.contributor.Health
import org.springframework.boot.health.contributor.HealthIndicator
import org.springframework.http.client.SimpleClientHttpRequestFactory
import org.springframework.stereotype.Component
import org.springframework.web.client.RestClient
import java.time.Duration

/**
 * Reports whether CouchDB is reachable and accepts the configured credentials, as component `couchDb`
 * of the aggregate `/actuator/health`. Not part of readiness/liveness on purpose (see Dockerfile).
 *
 * Asks `_session` instead of `_up`: CouchDB answers 401 for wrong credentials, and 200 with a null
 * user name when the request was anonymous, so a misconfigured password is caught as well.
 */
@Component
class CouchDbHealthIndicator(
    configuration: CouchDbClientConfiguration
) : HealthIndicator {
    // own client with short timeouts: the shared couch-db-client has none and a hung CouchDB would
    // otherwise hang the public health endpoint
    private val restClient: RestClient =
        RestClient
            .builder()
            .baseUrl(configuration.basePath.trimEnd('/') + "/")
            .requestFactory(
                SimpleClientHttpRequestFactory().apply {
                    setConnectTimeout(Duration.ofSeconds(2))
                    setReadTimeout(Duration.ofSeconds(3))
                }
            ).defaultHeaders { it.setBasicAuth(configuration.basicAuthUsername, configuration.basicAuthPassword) }
            .build()

    override fun health(): Health =
        try {
            val session =
                restClient
                    .get()
                    .uri("_session")
                    .retrieve()
                    .body(JsonNode::class.java)
            if (session?.path("userCtx")?.path("name")?.isTextual == true) {
                Health.up().build()
            } else {
                Health.down().withDetail("reason", "CouchDB did not authenticate the configured user").build()
            }
        } catch (e: Exception) {
            Health.down().withDetail("reason", e.javaClass.simpleName).build()
        }
}
