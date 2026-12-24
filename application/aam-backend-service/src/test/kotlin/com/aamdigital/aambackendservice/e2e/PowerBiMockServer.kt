package com.aamdigital.aambackendservice.e2e

import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import java.time.Instant
import java.util.UUID

/**
 * Plays Power BI and Microsoft's sign-in for the e2e scenarios, on the port the e2e configuration points to.
 * A dataset has the refreshes that the scenario gave it plus the ones started through the API, newest first.
 */
internal object PowerBiMockServer {
    private const val PORT = 9006

    private val server = MockWebServer()
    private var started = false

    private var signInAccepted = true
    private var startRejection: Pair<Int, String>? = null
    private var refreshes = mutableListOf<String>()

    @Synchronized
    fun reset() {
        if (!started) {
            server.dispatcher = dispatcher
            server.start(PORT)
            started = true
        }
        signInAccepted = true
        startRejection = null
        refreshes = mutableListOf()
    }

    @Synchronized
    fun rejectSignIn() {
        signInAccepted = false
    }

    @Synchronized
    fun addRefresh(status: String) {
        refreshes.add(0, entry(UUID.randomUUID().toString(), status))
    }

    @Synchronized
    fun rejectStart(
        httpStatus: Int,
        errorCode: String
    ) {
        startRejection = httpStatus to errorCode
    }

    private fun entry(
        requestId: String,
        status: String
    ): String {
        val now = Instant.now()
        val endTime = if (status == "Unknown") "" else ",\"endTime\":\"$now\""
        return "{\"requestId\":\"$requestId\",\"status\":\"$status\",\"startTime\":\"$now\"$endTime}"
    }

    private val dispatcher =
        object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                synchronized(this@PowerBiMockServer) { answer(request) }
        }

    private fun answer(request: RecordedRequest): MockResponse {
        val path = request.path.orEmpty()
        return when {
            path.endsWith("/oauth2/v2.0/token") -> signIn()
            path.contains("/refreshSchedule") -> json(200, "{\"localTimeZoneId\":\"UTC\"}")
            path.contains("/refreshes") && request.method == "POST" -> startRefresh()
            path.contains("/refreshes") -> json(200, "{\"value\":[${refreshes.joinToString(",")}]}")
            else -> MockResponse().setResponseCode(404)
        }
    }

    private fun signIn() =
        if (signInAccepted) {
            json(200, "{\"access_token\":\"e2e-token\",\"token_type\":\"Bearer\",\"expires_in\":3600}")
        } else {
            json(401, "{\"error\":\"invalid_client\",\"error_description\":\"AADSTS7000215: Invalid client secret\"}")
        }

    private fun startRefresh(): MockResponse {
        startRejection?.let { (httpStatus, errorCode) ->
            return json(httpStatus, "{\"error\":{\"code\":\"$errorCode\",\"message\":\"Refused: $errorCode\"}}")
        }
        val requestId = UUID.randomUUID().toString()
        refreshes.add(0, entry(requestId, "Completed"))
        return MockResponse().setResponseCode(202).addHeader("RequestId", requestId)
    }

    private fun json(
        status: Int,
        body: String
    ) = MockResponse().setResponseCode(status).addHeader("Content-Type", "application/json").setBody(body)
}
