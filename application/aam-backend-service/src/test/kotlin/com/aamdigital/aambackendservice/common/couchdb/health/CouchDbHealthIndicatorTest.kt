package com.aamdigital.aambackendservice.common.couchdb.health

import com.aamdigital.aambackendservice.common.couchdb.di.CouchDbClientConfiguration
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.boot.health.contributor.Status
import java.util.concurrent.TimeUnit

class CouchDbHealthIndicatorTest {
    private lateinit var mockWebServer: MockWebServer
    private lateinit var indicator: CouchDbHealthIndicator

    @BeforeEach
    fun setUp() {
        mockWebServer = MockWebServer()
        mockWebServer.start()
        indicator =
            CouchDbHealthIndicator(
                CouchDbClientConfiguration(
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
    fun `should be UP when CouchDB authenticates the configured user`() {
        mockWebServer.enqueue(session("""{"ok":true,"userCtx":{"name":"admin","roles":["_admin"]}}"""))

        assertThat(indicator.health().status).isEqualTo(Status.UP)

        val request = mockWebServer.takeRequest(5, TimeUnit.SECONDS)!!
        assertThat(request.path).isEqualTo("/_session")
        assertThat(request.getHeader("Authorization")).startsWith("Basic ")
    }

    @Test
    fun `should be DOWN when CouchDB treats the request as anonymous`() {
        mockWebServer.enqueue(session("""{"ok":true,"userCtx":{"name":null,"roles":[]}}"""))

        assertThat(indicator.health().status).isEqualTo(Status.DOWN)
    }

    @Test
    fun `should be DOWN when the credentials are rejected`() {
        mockWebServer.enqueue(MockResponse().setResponseCode(401))

        assertThat(indicator.health().status).isEqualTo(Status.DOWN)
    }

    @Test
    fun `should be DOWN when CouchDB does not answer in time`() {
        mockWebServer.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))

        assertThat(indicator.health().status).isEqualTo(Status.DOWN)
    }

    private fun session(body: String) =
        MockResponse()
            .setResponseCode(200)
            .setHeader("Content-Type", "application/json")
            .setBody(body)
}
