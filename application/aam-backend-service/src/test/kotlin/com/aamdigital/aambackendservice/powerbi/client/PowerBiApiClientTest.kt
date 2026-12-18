package com.aamdigital.aambackendservice.powerbi.client

import com.aamdigital.aambackendservice.common.auth.core.AuthConfig
import com.aamdigital.aambackendservice.common.auth.core.AuthProvider
import com.aamdigital.aambackendservice.common.auth.core.KeycloakAuthProvider
import com.aamdigital.aambackendservice.common.auth.core.TokenResponse
import com.aamdigital.aambackendservice.common.error.ExternalSystemException
import com.aamdigital.aambackendservice.common.rest.requestFactoryWithTimeout
import com.aamdigital.aambackendservice.powerbi.core.PowerBiDataset
import com.aamdigital.aambackendservice.powerbi.core.PowerBiError
import com.aamdigital.aambackendservice.powerbi.core.PowerBiRefreshStatus
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.catchThrowableOfType
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.mockito.kotlin.mock
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import org.springframework.http.HttpStatus
import org.springframework.web.client.HttpClientErrorException
import org.springframework.web.client.ResourceAccessException
import org.springframework.web.client.RestClient
import java.time.Duration
import java.time.Instant

class PowerBiApiClientTest {
    private val auth =
        AuthConfig(
            clientId = "client",
            clientSecret = "secret",
            tokenEndpoint = "https://login.example/token",
            grantType = "client_credentials",
            scope = "https://analysis.windows.net/powerbi/api/.default"
        )
    private val dataset = PowerBiDataset(workspaceId = "ws-1", datasetId = "ds-1")

    private lateinit var mockWebServer: MockWebServer
    private lateinit var client: PowerBiApiClient

    @BeforeEach
    fun setUp() {
        mockWebServer = MockWebServer()
        mockWebServer.start()
        val authProvider: AuthProvider = mock()
        whenever(authProvider.fetchToken(auth)).thenReturn(TokenResponse("access-token"))
        client =
            PowerBiApiClient(
                // same request factory as the production bean: no automatic retry of a rejected start
                powerBiClient =
                    RestClient
                        .builder()
                        .baseUrl(mockWebServer.url("/v1.0/myorg").toString())
                        .requestFactory(requestFactoryWithTimeout(Duration.ofSeconds(5)))
                        .build(),
                authProvider = authProvider,
                objectMapper = jacksonObjectMapper()
            )
    }

    @AfterEach
    fun tearDown() {
        mockWebServer.shutdown()
    }

    @Test
    fun `startRefresh posts to the dataset refreshes with the bearer token and returns the request id`() {
        mockWebServer.enqueue(MockResponse().setResponseCode(202).addHeader("RequestId", "req-1"))

        assertThat(client.startRefresh(auth, dataset)).isEqualTo("req-1")

        val request = mockWebServer.takeRequest()
        assertThat(request.method).isEqualTo("POST")
        assertThat(request.path).isEqualTo("/v1.0/myorg/groups/ws-1/datasets/ds-1/refreshes")
        assertThat(request.getHeader("Authorization")).isEqualTo("Bearer access-token")
    }

    @Test
    fun `startRefresh maps a running refresh to REFRESH_ALREADY_RUNNING`() {
        mockWebServer.enqueue(
            MockResponse()
                .setResponseCode(400)
                .setBody(
                    """{"error":{"code":"RefreshInProgressException","message":"Another refresh request is already executing"}}"""
                )
        )

        val thrown = catchThrowableOfType(ExternalSystemException::class.java) { client.startRefresh(auth, dataset) }

        assertThat(thrown.code).isEqualTo(PowerBiError.REFRESH_ALREADY_RUNNING)
    }

    @Test
    fun `startRefresh maps any other rejection to REFRESH_REJECTED with the Power BI message`() {
        mockWebServer.enqueue(
            MockResponse()
                .setResponseCode(429)
                .setBody("""{"error":{"code":"TooManyRequests","message":"Daily refresh limit reached"}}""")
        )

        val thrown = catchThrowableOfType(ExternalSystemException::class.java) { client.startRefresh(auth, dataset) }

        assertThat(thrown.code).isEqualTo(PowerBiError.REFRESH_REJECTED)
        assertThat(thrown.message).isEqualTo("Daily refresh limit reached")
    }

    private fun clientWithFailingSignIn(failure: Exception): PowerBiApiClient {
        val authProvider: AuthProvider = mock()
        whenever(authProvider.fetchToken(auth)).thenThrow(failure)
        return PowerBiApiClient(RestClient.create(), authProvider, jacksonObjectMapper())
    }

    @Test
    fun `a rejected sign-in is reported as SIGN_IN_FAILED instead of an unexplained server error`() {
        val signInClient = clientWithFailingSignIn(HttpClientErrorException(HttpStatus.UNAUTHORIZED))

        val thrown =
            catchThrowableOfType(ExternalSystemException::class.java) {
                signInClient.startRefresh(auth, dataset)
            }

        assertThat(thrown.code).isEqualTo(PowerBiError.SIGN_IN_FAILED)
    }

    @Test
    fun `an unreachable sign-in service is reported as REQUEST_FAILED`() {
        val signInClient = clientWithFailingSignIn(ResourceAccessException("connection refused"))

        val thrown =
            catchThrowableOfType(ExternalSystemException::class.java) {
                signInClient.latestRefresh(auth, dataset)
            }

        assertThat(thrown.code).isEqualTo(PowerBiError.REQUEST_FAILED)
    }

    @Test
    fun `startRefresh falls back to the HTTP status when the rejection has no Power BI error body`() {
        mockWebServer.enqueue(MockResponse().setResponseCode(429))

        val thrown = catchThrowableOfType(ExternalSystemException::class.java) { client.startRefresh(auth, dataset) }

        assertThat(thrown.code).isEqualTo(PowerBiError.REFRESH_REJECTED)
        assertThat(thrown.message).contains("429")
    }

    @Test
    fun `startRefresh without access to the workspace is REQUEST_FAILED, as that is not the daily limit`() {
        mockWebServer.enqueue(MockResponse().setResponseCode(403))

        val thrown = catchThrowableOfType(ExternalSystemException::class.java) { client.startRefresh(auth, dataset) }

        assertThat(thrown.code).isEqualTo(PowerBiError.REQUEST_FAILED)
        assertThat(thrown.message).contains("403")
    }

    @Test
    fun `the token is fetched once and reused for the next calls`() {
        val authProvider: AuthProvider = mock()
        whenever(authProvider.fetchToken(auth)).thenReturn(TokenResponse("access-token"))
        val reusing = PowerBiApiClient(restClientOf(mockWebServer), authProvider, jacksonObjectMapper())
        repeat(3) { mockWebServer.enqueue(MockResponse().setResponseCode(200).setBody("""{"value":[]}""")) }

        repeat(3) { reusing.latestRefresh(auth, dataset) }

        verify(authProvider, times(1)).fetchToken(auth)
    }

    @Test
    fun `a token the API rejected is not reused`() {
        val authProvider: AuthProvider = mock()
        whenever(authProvider.fetchToken(auth)).thenReturn(TokenResponse("access-token"))
        val reusing = PowerBiApiClient(restClientOf(mockWebServer), authProvider, jacksonObjectMapper())
        mockWebServer.enqueue(MockResponse().setResponseCode(401))
        mockWebServer.enqueue(MockResponse().setResponseCode(200).setBody("""{"value":[]}"""))

        catchThrowableOfType(ExternalSystemException::class.java) { reusing.latestRefresh(auth, dataset) }
        reusing.latestRefresh(auth, dataset)

        verify(authProvider, times(2)).fetchToken(auth)
    }

    private fun restClientOf(server: MockWebServer) =
        RestClient
            .builder()
            .baseUrl(server.url("/v1.0/myorg").toString())
            .requestFactory(requestFactoryWithTimeout(Duration.ofSeconds(5)))
            .build()

    private fun clientWithRealSignIn(tokenServer: MockWebServer) =
        PowerBiApiClient(
            powerBiClient = restClientOf(mockWebServer),
            authProvider = KeycloakAuthProvider(RestClient.create(), jacksonObjectMapper()),
            objectMapper = jacksonObjectMapper()
        ).also { mockWebServer.enqueue(MockResponse().setResponseCode(200).setBody("""{"value":[]}""")) }
            .let { it to auth.copy(tokenEndpoint = tokenServer.url("/tenant/oauth2/v2.0/token").toString()) }

    @Test
    fun `the sign-in asks the token endpoint for the client credentials and uses the token it gets`() {
        val tokenServer = MockWebServer().apply { start() }
        tokenServer.enqueue(MockResponse().setResponseCode(200).setBody("""{"access_token":"issued-token"}"""))
        val (signingIn, authAtServer) = clientWithRealSignIn(tokenServer)

        signingIn.latestRefresh(authAtServer, dataset)

        val tokenRequest = tokenServer.takeRequest()
        assertThat(tokenRequest.path).isEqualTo("/tenant/oauth2/v2.0/token")
        assertThat(tokenRequest.body.readUtf8())
            .contains("grant_type=client_credentials")
            .contains("client_id=client")
            .contains("scope=")
        assertThat(mockWebServer.takeRequest().getHeader("Authorization")).isEqualTo("Bearer issued-token")
        tokenServer.shutdown()
    }

    @Test
    fun `a sign-in that Microsoft rejects is SIGN_IN_FAILED`() {
        val tokenServer = MockWebServer().apply { start() }
        tokenServer.enqueue(
            MockResponse()
                .setResponseCode(401)
                .setBody("""{"error":"invalid_client","error_description":"AADSTS7000215: Invalid client secret"}""")
        )
        val (signingIn, authAtServer) = clientWithRealSignIn(tokenServer)

        val thrown =
            catchThrowableOfType(ExternalSystemException::class.java) { signingIn.latestRefresh(authAtServer, dataset) }

        assertThat(thrown.code).isEqualTo(PowerBiError.SIGN_IN_FAILED)
        assertThat(thrown.cause?.message).contains("AADSTS7000215")
        tokenServer.shutdown()
    }

    @Test
    fun `a rejected status read is REQUEST_FAILED, not a rejected refresh`() {
        mockWebServer.enqueue(
            MockResponse()
                .setResponseCode(404)
                .setBody("""{"error":{"code":"ItemNotFound","message":"Dataset not found"}}""")
        )

        val thrown = catchThrowableOfType(ExternalSystemException::class.java) { client.latestRefresh(auth, dataset) }

        assertThat(thrown.code).isEqualTo(PowerBiError.REQUEST_FAILED)
        assertThat(thrown.message).isEqualTo("Dataset not found")
    }

    @ParameterizedTest
    @CsvSource(
        "Unknown, RUNNING",
        "Completed, COMPLETED",
        "Failed, FAILED",
        "Cancelled, FAILED",
        "Disabled, FAILED"
    )
    fun `latestRefresh maps the Power BI status`(
        powerBiStatus: String,
        expected: PowerBiRefreshStatus
    ) {
        mockWebServer.enqueue(
            MockResponse().setBody(
                """{"value":[{"status":"$powerBiStatus","startTime":"2026-12-14T14:49:31.213Z","endTime":"2026-12-14T14:49:37.247Z"}]}"""
            )
        )

        val state = client.latestRefresh(auth, dataset)

        assertThat(state.status).isEqualTo(expected)
        assertThat(state.startTime).isEqualTo(Instant.parse("2026-12-14T14:49:31.213Z"))
        assertThat(state.endTime).isEqualTo(Instant.parse("2026-12-14T14:49:37.247Z"))
        assertThat(mockWebServer.takeRequest().path)
            .isEqualTo("/v1.0/myorg/groups/ws-1/datasets/ds-1/refreshes?\$top=1")
    }

    @Test
    fun `recentRefreshes reads the recent history, newest first, and the time zone of the schedule`() {
        mockWebServer.enqueue(
            MockResponse().setBody(
                """{"value":[{"status":"Completed","refreshType":"ViaApi","startTime":"2026-12-16T07:13:24.707Z"},{"status":"Failed","startTime":"2026-12-16T06:58:37.460Z"}]}"""
            )
        )
        mockWebServer.enqueue(
            MockResponse().setBody("""{"days":["Monday"],"times":["05:00"],"localTimeZoneId":"UTC"}""")
        )

        val recent = client.recentRefreshes(auth, dataset)

        assertThat(recent.refreshes.map { it.status })
            .containsExactly(PowerBiRefreshStatus.COMPLETED, PowerBiRefreshStatus.FAILED)
        assertThat(recent.timeZoneId).isEqualTo("UTC")
        assertThat(mockWebServer.takeRequest().path)
            .isEqualTo("/v1.0/myorg/groups/ws-1/datasets/ds-1/refreshes?\$top=60")
        assertThat(mockWebServer.takeRequest().path)
            .isEqualTo("/v1.0/myorg/groups/ws-1/datasets/ds-1/refreshSchedule")
    }

    @Test
    fun `recentRefreshes still returns the refreshes if the schedule cannot be read`() {
        mockWebServer.enqueue(
            MockResponse().setBody("""{"value":[{"status":"Completed","startTime":"2026-12-16T07:13:24.707Z"}]}""")
        )
        mockWebServer.enqueue(MockResponse().setResponseCode(404))

        val recent = client.recentRefreshes(auth, dataset)

        assertThat(recent.refreshes).hasSize(1)
        assertThat(recent.timeZoneId).isNull()
    }

    @Test
    fun `latestRefresh has no end time while the refresh is running`() {
        mockWebServer.enqueue(
            MockResponse().setBody("""{"value":[{"status":"Unknown","startTime":"2026-12-14T14:49:31.213Z"}]}""")
        )

        val state = client.latestRefresh(auth, dataset)

        assertThat(state.status).isEqualTo(PowerBiRefreshStatus.RUNNING)
        assertThat(state.endTime).isNull()
    }

    @Test
    fun `findRefresh returns the refresh with the request id from the recent history`() {
        mockWebServer.enqueue(
            MockResponse().setBody(
                """{"value":[{"requestId":"req-2","status":"Unknown"},{"requestId":"req-1","status":"Completed"}]}"""
            )
        )

        val state = client.findRefresh(auth, dataset, "req-1")

        assertThat(state?.status).isEqualTo(PowerBiRefreshStatus.COMPLETED)
        assertThat(mockWebServer.takeRequest().path).endsWith("/refreshes?\$top=10")
    }

    @Test
    fun `findRefresh returns null while the refresh is not in the history yet`() {
        mockWebServer.enqueue(MockResponse().setBody("""{"value":[{"requestId":"older","status":"Completed"}]}"""))

        assertThat(client.findRefresh(auth, dataset, "req-1")).isNull()
    }

    @Test
    fun `latestRefresh returns NONE when the dataset has no refresh yet`() {
        mockWebServer.enqueue(MockResponse().setBody("""{"value":[]}"""))

        assertThat(client.latestRefresh(auth, dataset).status).isEqualTo(PowerBiRefreshStatus.NONE)
    }

    @Test
    fun `latestRefresh reports an unparsable response with its body`() {
        mockWebServer.enqueue(MockResponse().setBody("not-json"))

        val thrown = catchThrowableOfType(ExternalSystemException::class.java) { client.latestRefresh(auth, dataset) }

        assertThat(thrown.code).isEqualTo(PowerBiError.RESPONSE_PARSING_ERROR)
        assertThat(thrown.message).contains("not-json")
    }
}
