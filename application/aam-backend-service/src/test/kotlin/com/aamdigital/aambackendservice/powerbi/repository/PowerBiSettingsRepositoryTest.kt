package com.aamdigital.aambackendservice.powerbi.repository

import com.aamdigital.aambackendservice.common.couchdb.core.BACKEND_STATE_DATABASE
import com.aamdigital.aambackendservice.common.couchdb.core.CouchDbClient
import com.aamdigital.aambackendservice.common.couchdb.core.DefaultCouchDbClient.DefaultCouchDbClientErrorCode
import com.aamdigital.aambackendservice.common.crypto.core.CryptoConfig
import com.aamdigital.aambackendservice.common.crypto.core.CryptoService
import com.aamdigital.aambackendservice.common.error.ExternalSystemException
import com.aamdigital.aambackendservice.common.error.NotFoundException
import com.aamdigital.aambackendservice.powerbi.core.PowerBiCredentials
import com.aamdigital.aambackendservice.powerbi.core.PowerBiDashboard
import com.aamdigital.aambackendservice.powerbi.core.PowerBiSettings
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

class PowerBiSettingsRepositoryTest {
    private val couchDbClient = mock<CouchDbClient>()
    private val cryptoService = CryptoService(CryptoConfig(secret = "test-key"))
    private val repository = CouchDbPowerBiSettingsRepository(couchDbClient, cryptoService)

    private val sales = PowerBiDashboard(key = "sales", name = "Sales", workspaceId = "ws-1", datasetId = "ds-1")

    @Test
    fun `stores the secret encrypted and reads it back decrypted`() {
        // Given
        repository.save(PowerBiSettings(PowerBiCredentials("tenant", "client", "top-secret"), listOf(sales)))
        val body = argumentCaptor<Any>()
        verify(couchDbClient).putDatabaseDocument(
            eq(BACKEND_STATE_DATABASE),
            eq(CouchDbPowerBiSettingsRepository.DOCUMENT_ID),
            body.capture()
        )
        val stored = body.firstValue as PowerBiSettingsDocument
        whenever(
            couchDbClient.getDatabaseDocument(
                database = eq(BACKEND_STATE_DATABASE),
                documentId = eq(CouchDbPowerBiSettingsRepository.DOCUMENT_ID),
                queryParams = any(),
                kClass = eq(PowerBiSettingsDocument::class)
            )
        ).thenReturn(stored)

        // When
        val read = repository.find()

        // Then
        assertThat(jacksonObjectMapper().writeValueAsString(stored)).doesNotContain("top-secret")
        assertThat(read?.credentials?.clientSecret).isEqualTo("top-secret")
        assertThat(read?.dashboards).containsExactly(sales)
    }

    @Test
    fun `a secret that cannot be decrypted counts as not configured, so it can be entered again`() {
        // Given
        repository.save(PowerBiSettings(PowerBiCredentials("tenant", "client", "top-secret"), listOf(sales)))
        val body = argumentCaptor<Any>()
        verify(couchDbClient).putDatabaseDocument(any(), any(), body.capture())
        whenever(
            couchDbClient.getDatabaseDocument(
                database = eq(BACKEND_STATE_DATABASE),
                documentId = eq(CouchDbPowerBiSettingsRepository.DOCUMENT_ID),
                queryParams = any(),
                kClass = eq(PowerBiSettingsDocument::class)
            )
        ).thenReturn(body.firstValue as PowerBiSettingsDocument)
        val otherKey =
            CouchDbPowerBiSettingsRepository(couchDbClient, CryptoService(CryptoConfig(secret = "other-key")))

        // When
        val read = otherKey.find()

        // Then
        assertThat(read?.credentials).isNull()
        assertThat(read?.dashboards).containsExactly(sales)
    }

    @Test
    fun `returns null when no settings were saved yet`() {
        // Given
        whenever(
            couchDbClient.getDatabaseDocument(
                database = any(),
                documentId = any(),
                queryParams = any(),
                kClass = eq(PowerBiSettingsDocument::class)
            )
        ).thenAnswer { throw NotFoundException(code = DefaultCouchDbClientErrorCode.NOT_FOUND) }

        // When / Then
        assertThat(repository.find()).isNull()
    }

    @Test
    fun `permission documents are written for current dashboards and removed for dropped ones`() {
        // Given
        val stock = sales.copy(key = "stock", name = "Stock")
        val old = sales.copy(key = "old")
        whenever(couchDbClient.deleteDatabaseDocument("app", "PowerBiRefresh:old"))
            .thenAnswer { throw ExternalSystemException(code = DefaultCouchDbClientErrorCode.NOT_FOUND) }
        val documents = PowerBiRefreshPermissionDocuments(couchDbClient)

        // When
        documents.write(listOf(sales, stock))
        documents.deleteRemoved(previous = listOf(sales, old), current = listOf(sales, stock))

        // Then
        verify(couchDbClient).putDatabaseDocument("app", "PowerBiRefresh:sales", mapOf("name" to "Sales"))
        verify(couchDbClient).putDatabaseDocument("app", "PowerBiRefresh:stock", mapOf("name" to "Stock"))
        verify(couchDbClient).deleteDatabaseDocument("app", "PowerBiRefresh:old")
    }
}
