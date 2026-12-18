package com.aamdigital.aambackendservice.powerbi.core

import com.aamdigital.aambackendservice.common.auth.core.AuthConfig
import com.aamdigital.aambackendservice.common.error.AamException
import com.aamdigital.aambackendservice.common.error.ExternalSystemException
import com.aamdigital.aambackendservice.common.error.ForbiddenAccessException
import com.aamdigital.aambackendservice.common.error.NotFoundException
import com.aamdigital.aambackendservice.common.permission.core.PermissionCheckClient
import com.aamdigital.aambackendservice.powerbi.client.PowerBiApiClient
import com.aamdigital.aambackendservice.powerbi.repository.PowerBiRefreshLog
import com.aamdigital.aambackendservice.powerbi.repository.PowerBiRefreshLogEntry
import com.aamdigital.aambackendservice.powerbi.repository.PowerBiRefreshPermissionDocuments
import org.slf4j.LoggerFactory
import java.time.Clock
import java.time.DateTimeException
import java.time.Duration
import java.time.Instant
import java.time.ZoneId

/**
 * Lists the dashboards a user may see, and starts and reads their Power BI refreshes,
 * each checked against the user's permissions on the dashboard's `PowerBiRefresh` document.
 *
 * @param refreshWait how long [startRefresh] waits for the refresh to finish before answering "running"
 * @param pollInterval how often Power BI is asked while waiting
 * @param authorityBasePath the sign-in service of the Power BI app registration
 */
class PowerBiRefreshService(
    private val settingsService: PowerBiSettingsService,
    private val apiClient: PowerBiApiClient,
    private val permissionCheckClient: PermissionCheckClient,
    private val refreshLog: PowerBiRefreshLog,
    private val refreshWait: Duration,
    private val pollInterval: Duration,
    private val authorityBasePath: String = PowerBiCredentials.DEFAULT_AUTHORITY,
    private val clock: Clock = Clock.systemUTC(),
    private val sleep: (Duration) -> Unit = { Thread.sleep(it) }
) {
    private val logger = LoggerFactory.getLogger(javaClass)

    fun listDashboards(userIdentifier: String): List<PowerBiDashboard> =
        settingsService
            .find()
            ?.dashboards
            .orEmpty()
            .filter { isAllowed(userIdentifier, it, Action.READ) }

    /** The latest refresh of the dashboard's dataset, with the number of refreshes started today. */
    fun latestRefresh(
        userIdentifier: String,
        dashboardKey: String
    ): PowerBiRefreshState {
        val target = resolve(userIdentifier, dashboardKey, Action.READ)
        val recent = apiClient.recentRefreshes(target.auth, target.dataset)
        val dayStart = startOfToday(recent.timeZoneId)
        return (recent.refreshes.firstOrNull() ?: PowerBiRefreshState(PowerBiRefreshStatus.NONE))
            .copy(
                refreshesToday =
                    dayStart?.let { start -> recent.refreshes.count { it.startTime?.isBefore(start) == false } }
            )
    }

    /** When the current day began in [timeZoneId], or null if Power BI sent no zone or one that is not known here. */
    private fun startOfToday(timeZoneId: String?): Instant? {
        val zone =
            timeZoneId?.let {
                try {
                    ZoneId.of(it)
                } catch (ex: DateTimeException) {
                    logger.warn("Unknown time zone '{}' in the Power BI refresh settings", it, ex)
                    null
                }
            } ?: return null
        return clock
            .instant()
            .atZone(zone)
            .toLocalDate()
            .atStartOfDay(zone)
            .toInstant()
    }

    /**
     * Starts a refresh unless one is running, then waits up to [refreshWait] for it to finish.
     *
     * @return the refresh, still [PowerBiRefreshStatus.RUNNING] if it did not finish in time
     * @throws ExternalSystemException with [PowerBiError.REFRESH_ALREADY_RUNNING] if a refresh is running
     */
    fun startRefresh(
        userIdentifier: String,
        dashboardKey: String
    ): PowerBiRefreshState {
        val target = resolve(userIdentifier, dashboardKey, Action.UPDATE)

        val requestId = startUnlessRunning(target, dashboardKey, userIdentifier)
        if (requestId == null) return PowerBiRefreshState(PowerBiRefreshStatus.RUNNING)

        return awaitResult { apiClient.findRefresh(target.auth, target.dataset, requestId) }
            ?: PowerBiRefreshState(status = PowerBiRefreshStatus.RUNNING, requestId = requestId)
    }

    /** Starts the refresh and records who did it, or why it did not start. */
    private fun startUnlessRunning(
        target: ResolvedDashboard,
        dashboardKey: String,
        userIdentifier: String
    ): String? {
        val requestedAt = clock.instant().toString()
        val requestId =
            try {
                // checked first so that a running refresh does not cost one of the dataset's daily refreshes
                if (apiClient.latestRefresh(target.auth, target.dataset).status == PowerBiRefreshStatus.RUNNING) {
                    throw ExternalSystemException(
                        message = "A refresh of this dataset is already running.",
                        code = PowerBiError.REFRESH_ALREADY_RUNNING
                    )
                }
                apiClient.startRefresh(target.auth, target.dataset)
            } catch (ex: AamException) {
                record(dashboardKey, userIdentifier, requestedAt, outcome = ex.code.toString(), requestId = null)
                throw ex
            }

        record(dashboardKey, userIdentifier, requestedAt, outcome = "STARTED", requestId = requestId)
        return requestId
    }

    private fun awaitResult(fetch: () -> PowerBiRefreshState?): PowerBiRefreshState? {
        var waited = Duration.ZERO
        var latest = fetch()
        while (latest?.status.isStillRunning() && waited < refreshWait) {
            sleep(pollInterval)
            waited += pollInterval
            latest = fetch() ?: latest
        }
        return latest
    }

    /** A refresh not in the history yet counts as running. */
    private fun PowerBiRefreshStatus?.isStillRunning() = this == null || this == PowerBiRefreshStatus.RUNNING

    /** What a user does with a dashboard; the permission rules name these actions. */
    private enum class Action(
        val permission: String
    ) {
        READ("read"),
        UPDATE("update")
    }

    private class ResolvedDashboard(
        val auth: AuthConfig,
        val dataset: PowerBiDataset
    )

    private fun resolve(
        userIdentifier: String,
        dashboardKey: String,
        action: Action
    ): ResolvedDashboard {
        val settings = settingsService.find()
        val dashboard =
            settings?.dashboards?.find { it.key == dashboardKey }
                ?: throw NotFoundException(
                    message = "No Power BI dashboard '$dashboardKey'.",
                    code = PowerBiError.DASHBOARD_NOT_FOUND
                )

        // checked before revealing whether the credentials are configured
        if (!isAllowed(userIdentifier, dashboard, action)) {
            throw ForbiddenAccessException(
                message =
                    "Missing '${action.permission}' permission on ${PowerBiRefreshPermissionDocuments.ENTITY_TYPE}.",
                code = PowerBiError.ACCESS_DENIED
            )
        }

        val credentials =
            settings.credentials ?: throw NotFoundException(
                message = "Power BI credentials are not configured.",
                code = PowerBiError.NOT_CONFIGURED
            )
        return ResolvedDashboard(credentials.toAuthConfig(authorityBasePath), dashboard.toDataset())
    }

    private fun isAllowed(
        userIdentifier: String,
        dashboard: PowerBiDashboard,
        action: Action
    ): Boolean =
        permissionCheckClient.checkPermissions(
            userIds = listOf(userIdentifier),
            entityId = PowerBiRefreshPermissionDocuments.documentId(dashboard.key),
            action = action.permission
        )[userIdentifier] == true

    /** A failed log write must not fail the refresh itself, which has already been started. */
    private fun record(
        dashboardKey: String,
        userIdentifier: String,
        requestedAt: String,
        outcome: String,
        requestId: String?
    ) {
        try {
            refreshLog.record(
                PowerBiRefreshLogEntry(
                    dashboardKey = dashboardKey,
                    userIdentifier = userIdentifier,
                    requestedAt = requestedAt,
                    outcome = outcome,
                    requestId = requestId
                )
            )
        } catch (ex: Exception) {
            logger.error("Could not record the Power BI refresh of dashboard {}", dashboardKey, ex)
        }
    }
}
