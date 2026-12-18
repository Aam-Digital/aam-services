package com.aamdigital.aambackendservice.powerbi.repository

import com.aamdigital.aambackendservice.common.couchdb.core.BACKEND_STATE_DATABASE
import com.aamdigital.aambackendservice.common.couchdb.core.CouchDbClient
import com.aamdigital.aambackendservice.common.crypto.core.CryptoService
import com.aamdigital.aambackendservice.common.crypto.core.EncryptedData
import com.aamdigital.aambackendservice.common.error.NotFoundException
import com.aamdigital.aambackendservice.powerbi.core.PowerBiCredentials
import com.aamdigital.aambackendservice.powerbi.core.PowerBiDashboard
import com.aamdigital.aambackendservice.powerbi.core.PowerBiSettings
import com.fasterxml.jackson.annotation.JsonIgnoreProperties
import org.slf4j.LoggerFactory

interface PowerBiSettingsRepository {
    /** The stored settings, or null if an admin has not saved any yet. */
    fun find(): PowerBiSettings?

    fun save(settings: PowerBiSettings)
}

@JsonIgnoreProperties(ignoreUnknown = true)
internal data class PowerBiSettingsDocument(
    val tenantId: String? = null,
    val clientId: String? = null,
    val clientSecret: EncryptedData? = null,
    val dashboards: List<PowerBiDashboard> = emptyList()
)

/**
 * One document in the backend state database, which is not replicated to clients.
 * The client secret is stored encrypted.
 */
class CouchDbPowerBiSettingsRepository(
    private val couchDbClient: CouchDbClient,
    private val cryptoService: CryptoService
) : PowerBiSettingsRepository {
    private val logger = LoggerFactory.getLogger(javaClass)

    companion object {
        const val DOCUMENT_ID = "PowerBiSettings:default"
    }

    override fun find(): PowerBiSettings? {
        val document =
            try {
                couchDbClient.getDatabaseDocument(
                    database = BACKEND_STATE_DATABASE,
                    documentId = DOCUMENT_ID,
                    kClass = PowerBiSettingsDocument::class
                )
            } catch (_: NotFoundException) {
                return null
            }

        val credentials =
            if (document.tenantId != null && document.clientId != null && document.clientSecret != null) {
                decryptSecret(document.clientSecret)?.let {
                    PowerBiCredentials(tenantId = document.tenantId, clientId = document.clientId, clientSecret = it)
                }
            } else {
                null
            }

        return PowerBiSettings(credentials = credentials, dashboards = document.dashboards)
    }

    /**
     * The secret cannot be decrypted after `crypto-configuration.secret` changed. It then counts as not configured,
     * so that an admin can enter it again; failing here would lock them out of the settings.
     */
    private fun decryptSecret(encrypted: EncryptedData): String? =
        try {
            cryptoService.decrypt(encrypted)
        } catch (ex: Exception) {
            logger.warn("The stored Power BI client secret cannot be decrypted, so it must be entered again.", ex)
            null
        }

    override fun save(settings: PowerBiSettings) {
        couchDbClient.putDatabaseDocument(
            database = BACKEND_STATE_DATABASE,
            documentId = DOCUMENT_ID,
            body =
                PowerBiSettingsDocument(
                    tenantId = settings.credentials?.tenantId,
                    clientId = settings.credentials?.clientId,
                    clientSecret = settings.credentials?.let { cryptoService.encrypt(it.clientSecret) },
                    dashboards = settings.dashboards
                )
        )
    }
}
