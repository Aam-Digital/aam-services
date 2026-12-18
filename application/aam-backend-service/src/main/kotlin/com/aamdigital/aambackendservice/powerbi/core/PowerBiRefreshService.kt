package com.aamdigital.aambackendservice.powerbi.core

import com.aamdigital.aambackendservice.common.auth.core.AuthConfig
import com.aamdigital.aambackendservice.common.error.AamException
import com.aamdigital.aambackendservice.common.error.ExternalSystemException
import com.aamdigital.aambackendservice.common.error.ForbiddenAccessException
import com.aamdigital.aambackendservice.common.error.NotFoundException
import com.aamdigital.aambackendservice.common.permission.core.PermissionCheckClient
import com.aamdigital.aambackendservice.common.permission.core.PermissionCheckFailedException
import com.aamdigital.aambackendservice.powerbi.client.PowerBiApiClient
import com.aamdigital.aambackendservice.powerbi.repository.PowerBiRefreshLog
import com.aamdigital.aambackendservice.powerbi.repository.PowerBiRefreshLogEntry
import com.aamdigital.aambackendservice.powerbi.repository.PowerBiRefreshPermissionDocuments
import org.slf4j.LoggerFactory
import org.springframework.web.client.HttpStatusCodeException
import java.time.Clock
import java.time.ZoneId

/**
 * Lists the dashboards a user may see, and starts and reads their Power BI refreshes,
 * each checked against the user's permissions on the dashboard's `PowerBiRefresh` document.
 *
 * @param options how long [startRefresh] waits for a started refresh and where it signs in
 */
class PowerBiRefreshService(
    private val settingsService: PowerBiSettingsService,
    private val apiClient: PowerBiApiClient,
    private val permissionCheckClient: PermissionCheckClient,
    private val refreshLog: PowerBiRefreshLog,
    private val options: PowerBiRefreshOptions
) {
    private val clock = options.clock
    private val logger = LoggerFactory.getLogger(javaClass)

    fun listDashboards(userIdentifier: String): List<PowerBiDashboard> =
        settingsService
            .find()
            ?.dashboards
            .orEmpty()
            .filter { isAllowed(userIdentifier, it, Action.READ) }

    /**
     * The latest refresh of the dashboard's dataset, with the number of refreshes started today in the time zone of
     * the dataset's refresh settings (the day Power BI counts its daily limit in) and when that day ends.
     */
    fun latestRefresh(
        userIdentifier: String,
        dashboardKey: String
    ): PowerBiRefreshState {
        val target = resolve(userIdentifier, dashboardKey, Action.READ)
        val recent = apiClient.recentRefreshes(target.auth, target.dataset)
        val latest = recent.refreshes.firstOrNull() ?: PowerBiRefreshState(PowerBiRefreshStatus.NONE)
        val zone = recent.timeZoneId?.let { zoneOf(it) } ?: return latest

        val today = clock.instant().atZone(zone).toLocalDate()
        val dayStart = today.atStartOfDay(zone).toInstant()
        return latest.copy(
            refreshesToday = recent.refreshes.count { it.startTime?.isBefore(dayStart) == false },
            nextResetAt = today.plusDays(1).atStartOfDay(zone).toInstant()
        )
    }

    private fun zoneOf(timeZoneId: String): ZoneId? =
        WindowsTimeZones.toZoneId(timeZoneId)
            ?: run {
                logger.warn("Unknown time zone '{}' in the Power BI refresh settings", timeZoneId)
                null
            }

    /**
     * Starts a refresh unless one is running, then waits up to [PowerBiRefreshOptions.refreshWait] for it to finish.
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

        val running = PowerBiRefreshState(status = PowerBiRefreshStatus.RUNNING, requestId = requestId)
        return try {
            awaitResult { apiClient.findRefresh(target.auth, target.dataset, requestId) } ?: running
        } catch (ex: AamException) {
            // the refresh has started, so a failed look at its progress must not be reported as a failed start
            logger.warn("Could not follow the Power BI refresh {} of '{}': {}", requestId, dashboardKey, ex.message, ex)
            running
        }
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
                record(dashboardKey, userIdentifier, requestedAt, outcome = outcomeOf(ex), requestId = null)
                throw ex
            }

        record(dashboardKey, userIdentifier, requestedAt, outcome = "STARTED", requestId = requestId)
        return requestId
    }

    /** The error code, with the HTTP status Power BI answered with, so that e.g. the daily limit can be recognized. */
    private fun outcomeOf(ex: AamException): String {
        val status = (ex.cause as? HttpStatusCodeException)?.statusCode?.value()
        return if (status == null) ex.code.toString() else "${ex.code} (HTTP $status)"
    }

    private fun awaitResult(fetch: () -> PowerBiRefreshState?): PowerBiRefreshState? {
        val deadline = clock.instant().plus(options.refreshWait)
        var latest = fetch()
        while (latest?.status.isStillRunning() && clock.instant() < deadline) {
            options.sleep(options.pollInterval)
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
        return ResolvedDashboard(credentials.toAuthConfig(options.authorityBasePath), dashboard.toDataset())
    }

    private fun isAllowed(
        userIdentifier: String,
        dashboard: PowerBiDashboard,
        action: Action
    ): Boolean =
        try {
            permissionCheckClient.checkPermissionsOrThrow(
                userIds = listOf(userIdentifier),
                entityId = PowerBiRefreshPermissionDocuments.documentId(dashboard.key),
                action = action.permission
            )[userIdentifier] == true
        } catch (ex: PermissionCheckFailedException) {
            throw ExternalSystemException(
                message = "The permissions could not be checked.",
                cause = ex,
                code = PowerBiError.PERMISSION_CHECK_FAILED
            )
        }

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
