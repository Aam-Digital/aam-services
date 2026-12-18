package com.aamdigital.aambackendservice.powerbi.core

import com.aamdigital.aambackendservice.common.error.InvalidArgumentException
import com.aamdigital.aambackendservice.powerbi.repository.PowerBiRefreshPermissionDocuments
import com.aamdigital.aambackendservice.powerbi.repository.PowerBiSettingsRepository

/**
 * Admin-managed Power BI settings: the service principal and the dashboards users can refresh.
 */
class PowerBiSettingsService(
    private val settingsRepository: PowerBiSettingsRepository,
    private val permissionDocuments: PowerBiRefreshPermissionDocuments
) {
    fun find(): PowerBiSettings? = settingsRepository.find()

    /**
     * Replaces the settings. A missing or blank [clientSecret] keeps the stored one,
     * so the admin UI never needs to load the secret to change something else.
     */
    fun update(
        tenantId: String,
        clientId: String,
        clientSecret: String?,
        dashboards: List<PowerBiDashboard>
    ): PowerBiSettings {
        PowerBiSettingsValidation.validate(tenantId, clientId, dashboards)

        val previous = settingsRepository.find()
        val secret =
            clientSecret?.takeIf { it.isNotBlank() }
                ?: previous?.credentials?.clientSecret
                ?: throw InvalidArgumentException(
                    message = "clientSecret is required.",
                    code = PowerBiError.INVALID_SETTINGS
                )

        val settings =
            PowerBiSettings(
                credentials = PowerBiCredentials(tenantId = tenantId, clientId = clientId, clientSecret = secret),
                dashboards = dashboards
            )
        // documents first and removals last, so that a failure in between never leaves saved settings
        // whose dashboards have no document (every permission check on them would be denied)
        permissionDocuments.write(dashboards)
        settingsRepository.save(settings)
        permissionDocuments.deleteRemoved(previous = previous?.dashboards ?: emptyList(), current = dashboards)
        return settings
    }
}
