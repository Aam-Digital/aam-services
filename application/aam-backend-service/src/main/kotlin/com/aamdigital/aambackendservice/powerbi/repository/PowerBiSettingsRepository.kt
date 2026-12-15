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
                PowerBiCredentials(
                    tenantId = document.tenantId,
                    clientId = document.clientId,
                    clientSecret = cryptoService.decrypt(document.clientSecret)
                )
            } else {
                null
            }

        return PowerBiSettings(credentials = credentials, dashboards = document.dashboards)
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
