package com.aamdigital.aambackendservice.powerbi.repository

import com.aamdigital.aambackendservice.common.couchdb.core.CouchDbClient
import com.aamdigital.aambackendservice.common.couchdb.core.DefaultCouchDbClient.DefaultCouchDbClientErrorCode
import com.aamdigital.aambackendservice.common.error.ExternalSystemException
import com.aamdigital.aambackendservice.powerbi.core.PowerBiDashboard

/**
 * Keeps one `PowerBiRefresh:<dashboard key>` document per dashboard in the `app` database.
 *
 * replication-backend checks permissions against a real document, so the role rules for the
 * `PowerBiRefresh` entity type only apply if this document exists: `read` to see a dashboard and its
 * refresh status, `update` to start a refresh. Without the document every check is denied.
 */
class PowerBiRefreshPermissionDocuments(
    private val couchDbClient: CouchDbClient
) {
    companion object {
        const val ENTITY_TYPE = "PowerBiRefresh"
        private const val APP_DATABASE = "app"

        fun documentId(dashboardKey: String) = "$ENTITY_TYPE:$dashboardKey"
    }

    /** Writes the document of each dashboard. */
    fun write(dashboards: List<PowerBiDashboard>) {
        dashboards.forEach { dashboard ->
            couchDbClient.putDatabaseDocument(
                database = APP_DATABASE,
                documentId = documentId(dashboard.key),
                body = mapOf("name" to dashboard.name)
            )
        }
    }

    /** Deletes the documents of the [previous] dashboards that are no longer in [current]. */
    fun deleteRemoved(
        previous: List<PowerBiDashboard>,
        current: List<PowerBiDashboard>
    ) {
        val currentKeys = current.map { it.key }.toSet()
        previous.filterNot { it.key in currentKeys }.forEach { removed ->
            try {
                couchDbClient.deleteDatabaseDocument(database = APP_DATABASE, documentId = documentId(removed.key))
            } catch (ex: ExternalSystemException) {
                if (ex.code != DefaultCouchDbClientErrorCode.NOT_FOUND) throw ex
            }
        }
    }
}
