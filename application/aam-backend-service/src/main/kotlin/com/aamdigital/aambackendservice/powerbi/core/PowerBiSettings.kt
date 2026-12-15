package com.aamdigital.aambackendservice.powerbi.core

import com.aamdigital.aambackendservice.common.auth.core.AuthConfig
import com.aamdigital.aambackendservice.common.error.InvalidArgumentException

/**
 * The Entra ID app registration (service principal) the backend calls Power BI with.
 */
class PowerBiCredentials(
    val tenantId: String,
    val clientId: String,
    val clientSecret: String
) {
    companion object {
        const val DEFAULT_AUTHORITY = "https://login.microsoftonline.com"
    }

    fun toAuthConfig(authorityBasePath: String = DEFAULT_AUTHORITY) =
        AuthConfig(
            clientId = clientId,
            clientSecret = clientSecret,
            tokenEndpoint = "$authorityBasePath/$tenantId/oauth2/v2.0/token",
            grantType = "client_credentials",
            scope = "https://analysis.windows.net/powerbi/api/.default"
        )

    /** Never prints the secret, e.g. when the settings end up in a log line. */
    override fun toString() = "PowerBiCredentials(tenantId=$tenantId, clientId=$clientId)"
}

/**
 * A Power BI dataset that users can refresh, under a [key] used in the API paths
 * and in the id of its `PowerBiRefresh` permission document.
 */
data class PowerBiDashboard(
    val key: String,
    val name: String,
    val workspaceId: String,
    val datasetId: String
) {
    fun toDataset() = PowerBiDataset(workspaceId = workspaceId, datasetId = datasetId)
}

data class PowerBiSettings(
    val credentials: PowerBiCredentials?,
    val dashboards: List<PowerBiDashboard>
)

/** Keys and ids end up in CouchDB document ids and Power BI request paths, so only safe characters pass. */
internal object PowerBiSettingsValidation {
    private val KEY = Regex("^[a-z0-9][a-z0-9-]{0,49}$")
    private val ID = Regex("^[A-Za-z0-9-]{1,64}$")
    private const val MAX_NAME_LENGTH = 100
    private const val MAX_DASHBOARDS = 100

    fun validate(
        tenantId: String,
        clientId: String,
        dashboards: List<PowerBiDashboard>
    ) {
        requireValid(ID.matches(tenantId), "tenantId is invalid.")
        requireValid(ID.matches(clientId), "clientId is invalid.")
        requireValid(dashboards.size <= MAX_DASHBOARDS, "At most $MAX_DASHBOARDS dashboards.")
        dashboards.forEach { dashboard ->
            requireValid(
                KEY.matches(dashboard.key),
                "Dashboard key '${dashboard.key}' is invalid: lower-case letters, digits and '-', at most 50."
            )
            requireValid(
                dashboard.name.isNotBlank() && dashboard.name.length <= MAX_NAME_LENGTH,
                "Dashboard '${dashboard.key}' needs a name of at most $MAX_NAME_LENGTH characters."
            )
            requireValid(ID.matches(dashboard.workspaceId), "workspaceId of dashboard '${dashboard.key}' is invalid.")
            requireValid(ID.matches(dashboard.datasetId), "datasetId of dashboard '${dashboard.key}' is invalid.")
        }
        val duplicates = dashboards.groupBy { it.key }.filterValues { it.size > 1 }.keys
        requireValid(duplicates.isEmpty(), "Dashboard keys must be unique: ${duplicates.joinToString()}.")
    }

    private fun requireValid(
        valid: Boolean,
        message: String
    ) {
        if (!valid) throw InvalidArgumentException(message = message, code = PowerBiError.INVALID_SETTINGS)
    }
}
