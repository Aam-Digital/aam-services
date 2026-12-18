package com.aamdigital.aambackendservice.powerbi.core

import com.aamdigital.aambackendservice.common.error.InvalidArgumentException
import com.aamdigital.aambackendservice.powerbi.repository.PowerBiRefreshPermissionDocuments
import com.aamdigital.aambackendservice.powerbi.repository.PowerBiSettingsRepository
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.mockito.kotlin.any
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.inOrder
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

class PowerBiSettingsServiceTest {
    private val repository = mock<PowerBiSettingsRepository>()
    private val permissionDocuments = mock<PowerBiRefreshPermissionDocuments>()
    private val service = PowerBiSettingsService(repository, permissionDocuments)

    private val sales = PowerBiDashboard(key = "sales", name = "Sales", workspaceId = "ws-1", datasetId = "ds-1")
    private val stock = PowerBiDashboard(key = "stock", name = "Stock", workspaceId = "ws-1", datasetId = "ds-2")

    @Test
    fun `update writes the documents, stores the settings, then deletes the documents of removed dashboards`() {
        // Given
        whenever(repository.find()).thenReturn(
            PowerBiSettings(PowerBiCredentials("tenant", "client", "old-secret"), listOf(sales, stock))
        )

        // When
        service.update("tenant", "client", "new-secret", listOf(sales))

        // Then
        val saved = argumentCaptor<PowerBiSettings>()
        val order = inOrder(permissionDocuments, repository)
        order.verify(permissionDocuments).write(listOf(sales))
        order.verify(repository).save(saved.capture())
        order.verify(permissionDocuments).deleteRemoved(previous = listOf(sales, stock), current = listOf(sales))
        assertThat(saved.firstValue.credentials?.clientSecret).isEqualTo("new-secret")
    }

    @Test
    fun `update without a secret keeps the stored one`() {
        // Given
        whenever(repository.find()).thenReturn(
            PowerBiSettings(PowerBiCredentials("tenant", "client", "stored-secret"), emptyList())
        )

        // When
        val settings = service.update("tenant", "client", clientSecret = " ", dashboards = listOf(sales))

        // Then
        assertThat(settings.credentials?.clientSecret).isEqualTo("stored-secret")
    }

    @Test
    fun `update without a secret fails when none is stored yet`() {
        // Given
        whenever(repository.find()).thenReturn(null)

        // When / Then
        assertThatThrownBy { service.update("tenant", "client", clientSecret = null, dashboards = emptyList()) }
            .isInstanceOf(InvalidArgumentException::class.java)
            .hasMessageContaining("clientSecret")
        verify(repository, never()).save(any())
    }

    @ParameterizedTest
    @ValueSource(strings = ["Sales", "sales/other", "-sales", "", "sales report"])
    fun `update rejects dashboard keys that are not safe in document ids and paths`(key: String) {
        // When / Then
        assertThatThrownBy { service.update("tenant", "client", "secret", listOf(sales.copy(key = key))) }
            .isInstanceOf(InvalidArgumentException::class.java)
        verify(repository, never()).save(any())
    }

    @Test
    fun `update rejects ids with path characters`() {
        // When / Then
        assertThatThrownBy {
            service.update("tenant", "client", "secret", listOf(sales.copy(datasetId = "ds-1/../other")))
        }.isInstanceOf(InvalidArgumentException::class.java)
    }

    @Test
    fun `update rejects duplicate dashboard keys`() {
        // When / Then
        assertThatThrownBy { service.update("tenant", "client", "secret", listOf(sales, sales.copy(name = "Again"))) }
            .isInstanceOf(InvalidArgumentException::class.java)
            .hasMessageContaining("unique")
    }

    @Test
    fun `update rejects more than 100 dashboards`() {
        // Given
        val dashboards = (0..100).map { sales.copy(key = "d$it") }

        // When / Then
        assertThatThrownBy { service.update("tenant", "client", "secret", dashboards) }
            .isInstanceOf(InvalidArgumentException::class.java)
            .hasMessageContaining("100")
    }

    @Test
    fun `credentials never print the secret`() {
        // When / Then
        assertThat(PowerBiCredentials("tenant", "client", "top-secret").toString()).doesNotContain("top-secret")
    }
}
