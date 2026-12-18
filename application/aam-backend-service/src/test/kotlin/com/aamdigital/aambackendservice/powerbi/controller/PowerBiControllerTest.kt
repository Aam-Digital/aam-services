package com.aamdigital.aambackendservice.powerbi.controller

import com.aamdigital.aambackendservice.common.error.ExternalSystemException
import com.aamdigital.aambackendservice.common.error.ForbiddenAccessException
import com.aamdigital.aambackendservice.common.error.HttpErrorDto
import com.aamdigital.aambackendservice.common.error.InvalidArgumentException
import com.aamdigital.aambackendservice.powerbi.core.PowerBiCredentials
import com.aamdigital.aambackendservice.powerbi.core.PowerBiDashboard
import com.aamdigital.aambackendservice.powerbi.core.PowerBiError
import com.aamdigital.aambackendservice.powerbi.core.PowerBiRefreshService
import com.aamdigital.aambackendservice.powerbi.core.PowerBiSettings
import com.aamdigital.aambackendservice.powerbi.core.PowerBiSettingsService
import com.fasterxml.jackson.databind.exc.MismatchedInputException
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import com.fasterxml.jackson.module.kotlin.readValue
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken

class PowerBiControllerTest {
    private val refreshService = mock<PowerBiRefreshService>()
    private val settingsService = mock<PowerBiSettingsService>()
    private val controller = PowerBiController(refreshService)
    private val adminController = PowerBiAdminController(settingsService)

    private fun token(subject: String?) =
        JwtAuthenticationToken(
            Jwt
                .withTokenValue("token")
                .header("alg", "none")
                .claim("azp", "app")
                .apply { if (subject != null) subject(subject) }
                .build()
        )

    @ParameterizedTest
    @CsvSource(
        "REFRESH_ALREADY_RUNNING, 409",
        "REFRESH_REJECTED, 422",
        "REQUEST_FAILED, 502",
        "SIGN_IN_FAILED, 502",
        "PERMISSION_CHECK_FAILED, 502"
    )
    fun `Power BI errors of a start map to their HTTP status`(
        code: PowerBiError,
        status: Int
    ) {
        // Given
        whenever(refreshService.startRefresh("user-1", "sales"))
            .thenAnswer { throw ExternalSystemException(message = "Power BI says no", code = code) }

        // When
        val response = controller.startRefresh("sales", token("user-1"))

        // Then
        assertThat(response.statusCode.value()).isEqualTo(status)
        assertThat((response.body as HttpErrorDto).errorCode).isEqualTo(code.name)
    }

    @Test
    fun `a missing permission is forbidden`() {
        // Given
        whenever(refreshService.latestRefresh("user-1", "sales"))
            .thenAnswer { throw ForbiddenAccessException(message = "no", code = PowerBiError.ACCESS_DENIED) }

        // When / Then
        assertThat(controller.fetchLatestRefresh("sales", token("user-1")).statusCode.value()).isEqualTo(403)
    }

    @Test
    fun `a token without subject is rejected`() {
        // When / Then
        assertThat(controller.fetchDashboards(token(null)).statusCode.value()).isEqualTo(400)
    }

    @Test
    fun `the admin settings never contain the client secret`() {
        // Given
        whenever(settingsService.find()).thenReturn(
            PowerBiSettings(
                PowerBiCredentials("tenant", "client", "top-secret"),
                listOf(PowerBiDashboard("sales", "Sales", "ws-1", "ds-1"))
            )
        )

        // When
        val body = adminController.fetchSettings().body as PowerBiSettingsDto

        // Then
        assertThat(body.clientSecretConfigured).isTrue()
        assertThat(body.toString()).doesNotContain("top-secret")
    }

    @Test
    fun `an update with invalid settings is a bad request`() {
        // Given
        whenever(settingsService.update("tenant", "client", null, emptyList()))
            .thenAnswer { throw InvalidArgumentException(message = "bad", code = PowerBiError.INVALID_SETTINGS) }

        // When
        val response =
            adminController.updateSettings(
                UpdatePowerBiSettingsRequestDto("tenant", "client", null, emptyList()),
                token("admin-1")
            )

        // Then
        assertThat(response.statusCode.value()).isEqualTo(400)
    }

    @Test
    fun `an update without a new secret passes none on and answers without the secret`() {
        // Given
        val settings =
            PowerBiSettings(
                PowerBiCredentials("tenant", "client", "stored-secret"),
                listOf(PowerBiDashboard("sales", "Sales", "ws-1", "ds-1"))
            )
        whenever(settingsService.update("tenant", "client", null, settings.dashboards)).thenReturn(settings)

        // When
        val response =
            adminController.updateSettings(
                UpdatePowerBiSettingsRequestDto("tenant", "client", null, settings.dashboards),
                token("admin-1")
            )

        // Then
        assertThat(response.statusCode.value()).isEqualTo(200)
        assertThat((response.body as PowerBiSettingsDto).clientSecretConfigured).isTrue()
        assertThat(response.body.toString()).doesNotContain("stored-secret")
    }

    @Test
    fun `a settings update must name the dashboards, as the ones left out are deleted`() {
        // Given
        val mapper = jacksonObjectMapper()

        // When / Then
        assertThatThrownBy {
            mapper.readValue<UpdatePowerBiSettingsRequestDto>("""{"tenantId": "tenant", "clientId": "client"}""")
        }.isInstanceOf(MismatchedInputException::class.java)
        assertThat(
            mapper
                .readValue<UpdatePowerBiSettingsRequestDto>(
                    """{"tenantId": "tenant", "clientId": "client", "dashboards": []}"""
                ).dashboards
        ).isEmpty()
    }
}
