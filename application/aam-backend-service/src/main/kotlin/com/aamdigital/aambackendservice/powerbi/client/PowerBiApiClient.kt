package com.aamdigital.aambackendservice.powerbi.client

import com.aamdigital.aambackendservice.common.auth.core.AuthConfig
import com.aamdigital.aambackendservice.common.auth.core.AuthProvider
import com.aamdigital.aambackendservice.common.auth.core.TokenResponse
import com.aamdigital.aambackendservice.common.error.ExternalSystemException
import com.aamdigital.aambackendservice.common.rest.truncateForLog
import com.aamdigital.aambackendservice.powerbi.core.PowerBiDataset
import com.aamdigital.aambackendservice.powerbi.core.PowerBiError
import com.aamdigital.aambackendservice.powerbi.core.PowerBiRefreshState
import com.aamdigital.aambackendservice.powerbi.core.PowerBiRefreshStatus
import com.fasterxml.jackson.annotation.JsonIgnoreProperties
import com.fasterxml.jackson.databind.ObjectMapper
import org.slf4j.LoggerFactory
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.web.client.HttpStatusCodeException
import org.springframework.web.client.RestClient
import org.springframework.web.client.RestClientException
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap

@JsonIgnoreProperties(ignoreUnknown = true)
internal data class RefreshHistoryDto(
    val value: List<RefreshEntryDto> = emptyList()
)

@JsonIgnoreProperties(ignoreUnknown = true)
internal data class RefreshEntryDto(
    val requestId: String? = null,
    val status: String? = null,
    val startTime: String? = null,
    val endTime: String? = null
)

@JsonIgnoreProperties(ignoreUnknown = true)
internal data class RefreshScheduleDto(
    val localTimeZoneId: String? = null
)

/**
 * The recent refreshes of a dataset, newest first.
 *
 * @property timeZoneId the time zone of the dataset's refresh settings, in which Power BI counts its day;
 * null if Power BI did not tell
 */
data class RecentRefreshes(
    val refreshes: List<PowerBiRefreshState>,
    val timeZoneId: String?
)

@JsonIgnoreProperties(ignoreUnknown = true)
internal data class PowerBiErrorDto(
    val error: PowerBiErrorDetailDto? = null
)

@JsonIgnoreProperties(ignoreUnknown = true)
internal data class PowerBiErrorDetailDto(
    val code: String? = null,
    val message: String? = null
)

/**
 * Calls the Power BI REST API to start a dataset refresh and to read the latest one.
 *
 * The credentials are passed per call, so they can come from configuration an admin changes at runtime.
 * [powerBiClient] must be a client with the Power BI API base url set (`.../v1.0/myorg`).
 */
class PowerBiApiClient(
    private val powerBiClient: RestClient,
    private val authProvider: AuthProvider,
    private val objectMapper: ObjectMapper,
    private val clock: Clock = Clock.systemUTC()
) {
    private val logger = LoggerFactory.getLogger(javaClass)

    /** Tokens by credentials; a changed secret is a new key, so it never gets a token of the old one. */
    private val tokens = ConcurrentHashMap<AuthConfig, CachedToken>()

    private class CachedToken(
        val bearer: String,
        val validUntil: Instant
    )

    companion object {
        /** Error code Power BI sends while a refresh of the dataset is still executing. */
        const val REFRESH_IN_PROGRESS_CODE = "RefreshInProgressException"

        /** Header of the start response with the id the refresh has in the history. */
        const val REQUEST_ID_HEADER = "RequestId"

        /** How far back the history is searched for a refresh started by us. */
        private const val HISTORY_SEARCH_DEPTH = 10

        /** How many refreshes are read to count the recent ones; Power BI keeps at most 60 by default. */
        private const val RECENT_REFRESHES = 60

        /** How long a token is reused, which is much shorter than the hour or more Microsoft grants. */
        private val TOKEN_REUSE = Duration.ofMinutes(5)
    }

    /**
     * Starts a refresh. Power BI accepts it with `202` and runs it asynchronously.
     *
     * @return the id of the refresh in the history, or null if Power BI did not send one
     *
     * @throws ExternalSystemException with [PowerBiError.REFRESH_ALREADY_RUNNING] if one is already running,
     * or [PowerBiError.REFRESH_REJECTED] for every other rejection by Power BI (e.g. the daily limit)
     */
    fun startRefresh(
        auth: AuthConfig,
        dataset: PowerBiDataset
    ): String? =
        call(auth, ::mapRejection) { bearer ->
            powerBiClient
                .post()
                .uri(refreshesPath(dataset))
                .header(HttpHeaders.AUTHORIZATION, bearer)
                .contentType(MediaType.APPLICATION_JSON)
                .body(mapOf("notifyOption" to "NoNotification"))
                .retrieve()
                .toBodilessEntity()
                .headers
                .getFirst(REQUEST_ID_HEADER)
        }

    /** The latest refresh of the dataset, or [PowerBiRefreshStatus.NONE] if it has none yet. */
    fun latestRefresh(
        auth: AuthConfig,
        dataset: PowerBiDataset
    ): PowerBiRefreshState =
        fetchHistory(auth, dataset, top = 1).firstOrNull() ?: PowerBiRefreshState(PowerBiRefreshStatus.NONE)

    /**
     * The most recent refreshes of the dataset, newest first, and the time zone Power BI counts its days in.
     * The time zone is optional: if the schedule cannot be read, the refreshes are still returned.
     */
    fun recentRefreshes(
        auth: AuthConfig,
        dataset: PowerBiDataset
    ): RecentRefreshes =
        call(auth, ::requestFailed) { bearer ->
            RecentRefreshes(
                refreshes = parseHistory(getHistory(bearer, dataset, RECENT_REFRESHES)),
                timeZoneId = readTimeZoneId(bearer, dataset)
            )
        }

    /** The refresh with Power BI's [requestId], or null if it is not in the recent history (yet). */
    fun findRefresh(
        auth: AuthConfig,
        dataset: PowerBiDataset,
        requestId: String
    ): PowerBiRefreshState? = fetchHistory(auth, dataset, top = HISTORY_SEARCH_DEPTH).find { it.requestId == requestId }

    /**
     * The shared [AuthProvider] only wraps its own errors, so a rejected sign-in (wrong tenant, client id or secret)
     * or an unreachable sign-in service would end as an unexplained server error.
     */
    private fun bearerFor(auth: AuthConfig): String {
        val now = clock.instant()
        tokens[auth]?.takeIf { now.isBefore(it.validUntil) }?.let { return it.bearer }

        val bearer = "Bearer ${fetchToken(auth).token}"
        tokens.values.removeIf { !now.isBefore(it.validUntil) }
        tokens[auth] = CachedToken(bearer, now.plus(TOKEN_REUSE))
        return bearer
    }

    private fun fetchToken(auth: AuthConfig): TokenResponse =
        try {
            authProvider.fetchToken(auth)
        } catch (ex: HttpStatusCodeException) {
            throw ExternalSystemException(
                cause = ex,
                message = "Power BI sign-in failed. Check the tenant ID, client ID and client secret.",
                code = PowerBiError.SIGN_IN_FAILED
            )
        } catch (ex: RestClientException) {
            throw ExternalSystemException(
                cause = ex,
                message = "Could not reach the Microsoft sign-in service.",
                code = PowerBiError.REQUEST_FAILED
            )
        }

    private fun fetchHistory(
        auth: AuthConfig,
        dataset: PowerBiDataset,
        top: Int
    ): List<PowerBiRefreshState> {
        val raw = call(auth, ::requestFailed) { bearer -> getHistory(bearer, dataset, top) }
        return parseHistory(raw)
    }

    private fun getHistory(
        bearer: String,
        dataset: PowerBiDataset,
        top: Int
    ): String? =
        powerBiClient
            .get()
            .uri("${refreshesPath(dataset)}?\$top=$top")
            .header(HttpHeaders.AUTHORIZATION, bearer)
            .accept(MediaType.APPLICATION_JSON)
            .retrieve()
            .body(String::class.java)

    /** Not essential for the status, so anything that goes wrong reading it only leaves the zone unknown. */
    private fun readTimeZoneId(
        bearer: String,
        dataset: PowerBiDataset
    ): String? =
        try {
            powerBiClient
                .get()
                .uri("${datasetPath(dataset)}/refreshSchedule")
                .header(HttpHeaders.AUTHORIZATION, bearer)
                .accept(MediaType.APPLICATION_JSON)
                .retrieve()
                .body(String::class.java)
                ?.let { objectMapper.readValue(it, RefreshScheduleDto::class.java).localTimeZoneId }
        } catch (ex: Exception) {
            logger.warn("Could not read the refresh schedule of Power BI dataset {}", dataset.datasetId, ex)
            null
        }

    /**
     * Signs in, then runs [request] with the bearer header. A rejection by Power BI is turned into
     * the exception [rejected] chooses, as it means something else for a start than for a read.
     */
    private fun <T> call(
        auth: AuthConfig,
        rejected: (HttpStatusCodeException) -> ExternalSystemException,
        request: (bearer: String) -> T
    ): T {
        val bearer = bearerFor(auth)
        try {
            return request(bearer)
        } catch (ex: HttpStatusCodeException) {
            if (ex.statusCode.value() == HttpStatus.UNAUTHORIZED.value()) {
                tokens.remove(auth)
            }
            throw rejected(ex)
        } catch (ex: RestClientException) {
            throw ExternalSystemException(
                cause = ex,
                message = "Could not reach the Power BI API.",
                code = PowerBiError.REQUEST_FAILED
            )
        }
    }

    internal fun parseHistory(raw: String?): List<PowerBiRefreshState> {
        val entries =
            try {
                objectMapper.readValue(raw, RefreshHistoryDto::class.java).value
            } catch (ex: Exception) {
                throw ExternalSystemException(
                    cause = ex,
                    message = "Could not parse the Power BI refresh history (response body: ${raw.truncateForLog()}).",
                    code = PowerBiError.RESPONSE_PARSING_ERROR
                )
            }

        return entries.map { entry ->
            PowerBiRefreshState(
                status = mapStatus(entry.status),
                startTime = entry.startTime?.let(Instant::parse),
                endTime = entry.endTime?.let(Instant::parse),
                requestId = entry.requestId
            )
        }
    }

    /** Power BI reports a running refresh as `Unknown`; everything that is not completed counts as failed. */
    private fun mapStatus(status: String?): PowerBiRefreshStatus =
        when (status) {
            "Unknown" -> PowerBiRefreshStatus.RUNNING
            "Completed" -> PowerBiRefreshStatus.COMPLETED
            else -> PowerBiRefreshStatus.FAILED
        }

    private fun datasetPath(dataset: PowerBiDataset) = "/groups/${dataset.workspaceId}/datasets/${dataset.datasetId}"

    private fun refreshesPath(dataset: PowerBiDataset) = "${datasetPath(dataset)}/refreshes"

    private fun mapRejection(ex: HttpStatusCodeException): ExternalSystemException {
        if (errorDetail(ex)?.code == REFRESH_IN_PROGRESS_CODE) {
            return ExternalSystemException(
                cause = ex,
                message = "A refresh of this dataset is already running.",
                code = PowerBiError.REFRESH_ALREADY_RUNNING
            )
        }
        // no access to the workspace is a problem of the setup, unlike the daily limit
        val noAccess = ex.statusCode.value() in listOf(HttpStatus.UNAUTHORIZED.value(), HttpStatus.FORBIDDEN.value())
        return rejection(ex, if (noAccess) PowerBiError.REQUEST_FAILED else PowerBiError.REFRESH_REJECTED)
    }

    /** Reading the history failed (e.g. unknown dataset, no access): not a rejected refresh. */
    private fun requestFailed(ex: HttpStatusCodeException) = rejection(ex, PowerBiError.REQUEST_FAILED)

    private fun rejection(
        ex: HttpStatusCodeException,
        code: PowerBiError
    ) = ExternalSystemException(
        cause = ex,
        message = errorDetail(ex)?.message ?: "Power BI rejected the request (HTTP ${ex.statusCode.value()}).",
        code = code
    )

    private fun errorDetail(ex: HttpStatusCodeException): PowerBiErrorDetailDto? =
        try {
            objectMapper.readValue(ex.responseBodyAsString, PowerBiErrorDto::class.java).error
        } catch (ignored: Exception) {
            // not a Power BI error body; callers fall back to the HTTP status
            null
        }
}
