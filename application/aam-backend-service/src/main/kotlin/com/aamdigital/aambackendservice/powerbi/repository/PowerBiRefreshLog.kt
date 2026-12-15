package com.aamdigital.aambackendservice.powerbi.repository

import com.aamdigital.aambackendservice.common.couchdb.core.BACKEND_STATE_DATABASE
import com.aamdigital.aambackendservice.common.couchdb.core.CouchDbClient
import java.util.UUID

/**
 * Who started a refresh of which dashboard, and with what outcome.
 * Power BI's own history only shows the service principal, not the user.
 *
 * @property requestedAt ISO-8601 timestamp
 * @property outcome `STARTED` or the error code the start failed with
 */
data class PowerBiRefreshLogEntry(
    val dashboardKey: String,
    val userIdentifier: String,
    val requestedAt: String,
    val outcome: String,
    val requestId: String? = null
)

/** One document per entry in the backend state database, which is not replicated to clients. */
class PowerBiRefreshLog(
    private val couchDbClient: CouchDbClient
) {
    companion object {
        const val DOCUMENT_PREFIX = "PowerBiRefreshLog"
    }

    fun record(entry: PowerBiRefreshLogEntry) {
        couchDbClient.putDatabaseDocument(
            database = BACKEND_STATE_DATABASE,
            documentId = "$DOCUMENT_PREFIX:${UUID.randomUUID()}",
            body = entry
        )
    }
}
