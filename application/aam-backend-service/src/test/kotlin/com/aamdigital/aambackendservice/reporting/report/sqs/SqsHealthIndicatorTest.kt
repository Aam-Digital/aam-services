package com.aamdigital.aambackendservice.reporting.report.sqs

import com.aamdigital.aambackendservice.reporting.report.di.SqsClientConfiguration
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.springframework.boot.health.contributor.Status
import org.springframework.boot.test.context.runner.ApplicationContextRunner

class SqsHealthIndicatorTest {
    private lateinit var mockWebServer: MockWebServer
    private lateinit var indicator: SqsHealthIndicator

    @BeforeEach
    fun setUp() {
        mockWebServer = MockWebServer()
        mockWebServer.start()
        indicator =
            SqsHealthIndicator(
                SqsClientConfiguration(
                    basePath = mockWebServer.url("/").toString(),
                    basicAuthUsername = "admin",
                    basicAuthPassword = "secret"
                )
            )
    }

    @AfterEach
    fun tearDown() {
        mockWebServer.shutdown()
    }

    @Test
    fun `should be UP when SQS answers`() {
        mockWebServer.enqueue(MockResponse().setResponseCode(200))

        assertThat(indicator.health().status).isEqualTo(Status.UP)
    }

    @Test
    fun `should be UP when SQS answers with an error status because it is reachable`() {
        mockWebServer.enqueue(MockResponse().setResponseCode(404))

        assertThat(indicator.health().status).isEqualTo(Status.UP)
    }

    @ParameterizedTest
    @ValueSource(ints = [502, 503, 504])
    fun `should be DOWN when a proxy in front of SQS cannot reach it`(gatewayStatus: Int) {
        mockWebServer.enqueue(MockResponse().setResponseCode(gatewayStatus))

        assertThat(indicator.health().status).isEqualTo(Status.DOWN)
    }

    @Test
    fun `should be DOWN when SQS does not answer in time`() {
        mockWebServer.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))

        assertThat(indicator.health().status).isEqualTo(Status.DOWN)
    }

    @Test
    fun `should be DOWN when SQS is not reachable`() {
        mockWebServer.shutdown()

        assertThat(indicator.health().status).isEqualTo(Status.DOWN)
    }

    @Test
    fun `should only exist while reporting is enabled`() {
        val runner =
            ApplicationContextRunner()
                .withBean(
                    SqsClientConfiguration::class.java,
                    { SqsClientConfiguration("http://sqs:4984", "admin", "secret") }
                ).withUserConfiguration(SqsHealthIndicator::class.java)

        runner.withPropertyValues("features.reporting.enabled=true").run { context ->
            assertThat(context).hasSingleBean(SqsHealthIndicator::class.java)
        }
        runner.withPropertyValues("features.reporting.enabled=false").run { context ->
            assertThat(context).doesNotHaveBean(SqsHealthIndicator::class.java)
        }
    }
}
