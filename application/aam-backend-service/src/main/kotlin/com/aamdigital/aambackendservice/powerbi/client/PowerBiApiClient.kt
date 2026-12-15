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
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.web.client.HttpStatusCodeException
import org.springframework.web.client.RestClient
import org.springframework.web.client.RestClientException
import java.time.Instant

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
    private val objectMapper: ObjectMapper
) {
    companion object {
        /** Error code Power BI sends while a refresh of the dataset is still executing. */
        const val REFRESH_IN_PROGRESS_CODE = "RefreshInProgressException"

        /** Header of the start response with the id the refresh has in the history. */
        const val REQUEST_ID_HEADER = "RequestId"

        /** How far back the history is searched for a refresh started by us. */
        private const val HISTORY_SEARCH_DEPTH = 10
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
    ): String? {
        val token = fetchToken(auth)
        try {
            return powerBiClient
                .post()
                .uri(refreshesPath(dataset))
                .header(HttpHeaders.AUTHORIZATION, "Bearer ${token.token}")
                .contentType(MediaType.APPLICATION_JSON)
                .body(mapOf("notifyOption" to "NoNotification"))
                .retrieve()
                .toBodilessEntity()
                .headers
                .getFirst(REQUEST_ID_HEADER)
        } catch (ex: HttpStatusCodeException) {
            throw mapRejection(ex)
        } catch (ex: RestClientException) {
            throw ExternalSystemException(
                cause = ex,
                message = "Could not reach the Power BI API.",
                code = PowerBiError.REQUEST_FAILED
            )
        }
    }

    /** The latest refresh of the dataset, or [PowerBiRefreshStatus.NONE] if it has none yet. */
    fun latestRefresh(
        auth: AuthConfig,
        dataset: PowerBiDataset
    ): PowerBiRefreshState =
        fetchHistory(auth, dataset, top = 1).firstOrNull() ?: PowerBiRefreshState(PowerBiRefreshStatus.NONE)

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
        val token = fetchToken(auth)
        val raw =
            try {
                powerBiClient
                    .get()
                    .uri("${refreshesPath(dataset)}?\$top=$top")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer ${token.token}")
                    .accept(MediaType.APPLICATION_JSON)
                    .retrieve()
                    .body(String::class.java)
            } catch (ex: HttpStatusCodeException) {
                throw mapRejection(ex)
            } catch (ex: RestClientException) {
                throw ExternalSystemException(
                    cause = ex,
                    message = "Could not reach the Power BI API.",
                    code = PowerBiError.REQUEST_FAILED
                )
            }

        return parseHistory(raw)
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

    private fun refreshesPath(dataset: PowerBiDataset) =
        "/groups/${dataset.workspaceId}/datasets/${dataset.datasetId}/refreshes"

    private fun mapRejection(ex: HttpStatusCodeException): ExternalSystemException {
        val detail =
            try {
                objectMapper.readValue(ex.responseBodyAsString, PowerBiErrorDto::class.java).error
            } catch (ignored: Exception) {
                // not a Power BI error body; fall back to the HTTP status below
                null
            }

        if (detail?.code == REFRESH_IN_PROGRESS_CODE) {
            return ExternalSystemException(
                cause = ex,
                message = "A refresh of this dataset is already running.",
                code = PowerBiError.REFRESH_ALREADY_RUNNING
            )
        }

        return ExternalSystemException(
            cause = ex,
            message = detail?.message ?: "Power BI rejected the request (HTTP ${ex.statusCode.value()}).",
            code = PowerBiError.REFRESH_REJECTED
        )
    }
}
