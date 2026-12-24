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
 * @property refreshesToday refreshes of any kind started today in the dataset's time zone; only in the status response
 * @property nextResetAt ISO-8601 timestamp when the next day begins in that time zone, when the count starts again
 */
data class PowerBiRefreshStateDto(
    val status: String,
    val startTime: String?,
    val endTime: String?,
    val refreshesToday: Int? = null,
    val nextResetAt: String? = null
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
 * @property dashboards all dashboards; required, because the ones left out are deleted (`[]` removes all of them)
 */
data class UpdatePowerBiSettingsRequestDto(
    val tenantId: String,
    val clientId: String,
    val clientSecret: String? = null,
    val dashboards: List<PowerBiDashboard>
)

internal fun PowerBiDashboard.toDto() = PowerBiDashboardDto(key = key, name = name)

internal fun PowerBiRefreshState.toDto() =
    PowerBiRefreshStateDto(
        status = status.name,
        startTime = startTime?.toString(),
        endTime = endTime?.toString(),
        refreshesToday = refreshesToday,
        nextResetAt = nextResetAt?.toString()
    )

internal fun PowerBiSettings?.toDto() =
    PowerBiSettingsDto(
        tenantId = this?.credentials?.tenantId,
        clientId = this?.credentials?.clientId,
        clientSecretConfigured = this?.credentials != null,
        dashboards = this?.dashboards.orEmpty()
    )
