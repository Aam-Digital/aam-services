package com.aamdigital.aambackendservice.reporting.report.sqs

import com.aamdigital.aambackendservice.reporting.ConditionalOnReportingEnabled
import com.aamdigital.aambackendservice.reporting.report.di.SqsClientConfiguration
import org.springframework.boot.health.contributor.Health
import org.springframework.boot.health.contributor.HealthIndicator
import org.springframework.http.HttpStatus
import org.springframework.http.client.SimpleClientHttpRequestFactory
import org.springframework.stereotype.Component
import org.springframework.web.client.RestClient
import org.springframework.web.client.RestClientResponseException
import java.time.Duration

/**
 * Reports whether SQS answers, as component `sqs` of the aggregate `/actuator/health`. Only exists
 * while reporting is enabled, because reporting is the only module that needs SQS.
 *
 * Reachability only: SQS has no health endpoint, and its only authenticated requests are real
 * queries. `GET /` answers with its server info without checking credentials; an HTTP response,
 * including an error status, proves SQS is up. Down is a connection failure, a timeout or a gateway
 * status (502, 503, 504), with which a reverse proxy in front of SQS reports that it is unreachable.
 * Wrong SQS credentials are therefore not detected here.
 */
@Component
@ConditionalOnReportingEnabled
class SqsHealthIndicator(
    configuration: SqsClientConfiguration
) : HealthIndicator {
    private val restClient: RestClient =
        RestClient
            .builder()
            .baseUrl(configuration.basePath)
            .requestFactory(
                SimpleClientHttpRequestFactory().apply {
                    setConnectTimeout(Duration.ofSeconds(2))
                    setReadTimeout(Duration.ofSeconds(3))
                }
            ).defaultHeaders { it.setBasicAuth(configuration.basicAuthUsername, configuration.basicAuthPassword) }
            .build()

    override fun health(): Health =
        try {
            restClient
                .get()
                .uri("/")
                .retrieve()
                .toBodilessEntity()
            Health.up().build()
        } catch (e: RestClientResponseException) {
            if (e.statusCode in GATEWAY_ERRORS) {
                Health.down().withDetail("reason", "HTTP ${e.statusCode.value()}").build()
            } else {
                Health.up().build()
            }
        } catch (e: Exception) {
            Health.down().withDetail("reason", e.javaClass.simpleName).build()
        }

    private companion object {
        val GATEWAY_ERRORS =
            setOf(HttpStatus.BAD_GATEWAY, HttpStatus.SERVICE_UNAVAILABLE, HttpStatus.GATEWAY_TIMEOUT)
    }
}
