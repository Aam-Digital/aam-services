package com.aamdigital.aambackendservice.powerbi.controller

import com.aamdigital.aambackendservice.powerbi.core.PowerBiDashboard
import com.aamdigital.aambackendservice.powerbi.core.PowerBiRefreshState
import com.aamdigital.aambackendservice.powerbi.core.PowerBiSettings

/** A dashboard as users see it; the Power BI ids stay on the server. */
data class PowerBiDashboardDto(
    val key: String,
    val name: String
)

/**
 * @property status `NONE`, `RUNNING`, `COMPLETED` or `FAILED`
 * @property startTime ISO-8601 timestamp, if Power BI reported one
 * @property endTime ISO-8601 timestamp, missing while running
 * @property refreshesLast24Hours refreshes of any kind started in the last 24 hours; only in the status response
 */
data class PowerBiRefreshStateDto(
    val status: String,
    val startTime: String?,
    val endTime: String?,
    val refreshesLast24Hours: Int? = null
)

/**
 * The settings as the admin API returns them. The client secret is never part of it.
 *
 * @property clientSecretConfigured whether a secret is stored
 */
data class PowerBiSettingsDto(
    val tenantId: String?,
    val clientId: String?,
    val clientSecretConfigured: Boolean,
    val dashboards: List<PowerBiDashboard>
)

/**
 * Request body of `PUT /v1/admin/powerbi/settings`.
 *
 * @property clientSecret a new secret; leave it out or blank to keep the stored one
 */
data class UpdatePowerBiSettingsRequestDto(
    val tenantId: String,
    val clientId: String,
    val clientSecret: String? = null,
    val dashboards: List<PowerBiDashboard> = emptyList()
)

internal fun PowerBiDashboard.toDto() = PowerBiDashboardDto(key = key, name = name)

internal fun PowerBiRefreshState.toDto() =
    PowerBiRefreshStateDto(
        status = status.name,
        startTime = startTime?.toString(),
        endTime = endTime?.toString(),
        refreshesLast24Hours = refreshesLast24Hours
    )

internal fun PowerBiSettings?.toDto() =
    PowerBiSettingsDto(
        tenantId = this?.credentials?.tenantId,
        clientId = this?.credentials?.clientId,
        clientSecretConfigured = this?.credentials != null,
        dashboards = this?.dashboards.orEmpty()
    )
