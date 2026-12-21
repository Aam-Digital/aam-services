package com.aamdigital.aambackendservice.reporting.report.sqs

import com.aamdigital.aambackendservice.reporting.ConditionalOnReportingEnabled
import com.aamdigital.aambackendservice.reporting.report.di.SqsClientConfiguration
import org.springframework.boot.health.contributor.Health
import org.springframework.boot.health.contributor.HealthIndicator
import org.springframework.http.client.SimpleClientHttpRequestFactory
import org.springframework.stereotype.Component
import org.springframework.web.client.HttpStatusCodeException
import org.springframework.web.client.RestClient
import java.time.Duration

/**
 * Reports whether SQS answers, as component `sqs` of the aggregate `/actuator/health`. Only exists
 * while reporting is enabled, because reporting is the only module that needs SQS.
 *
 * Reachability only: any HTTP response, including an error status, proves SQS is up and answering.
 * Only a connection failure or timeout counts as down.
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
        } catch (e: HttpStatusCodeException) {
            Health.up().build()
        } catch (e: Exception) {
            Health.down().withDetail("reason", e.javaClass.simpleName).build()
        }
}
