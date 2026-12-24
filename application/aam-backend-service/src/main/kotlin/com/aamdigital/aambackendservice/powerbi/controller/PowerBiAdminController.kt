package com.aamdigital.aambackendservice.powerbi.controller

import com.aamdigital.aambackendservice.common.error.AamException
import com.aamdigital.aambackendservice.common.security.RequiresAdminAccess
import com.aamdigital.aambackendservice.common.security.tokenSubject
import com.aamdigital.aambackendservice.powerbi.ConditionalOnPowerBiApiEnabled
import com.aamdigital.aambackendservice.powerbi.core.PowerBiSettingsService
import org.slf4j.LoggerFactory
import org.springframework.http.ResponseEntity
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

/**
 * Admin API for the Power BI settings: the service principal and the dashboards users can refresh.
 * The client secret can be replaced but is never returned.
 */
@RestController
@RequestMapping("/v1/admin/powerbi/settings")
@ConditionalOnPowerBiApiEnabled
@RequiresAdminAccess
class PowerBiAdminController(
    private val settingsService: PowerBiSettingsService
) {
    private val logger = LoggerFactory.getLogger(javaClass)

    @GetMapping
    fun fetchSettings(): ResponseEntity<Any> = ResponseEntity.ok(settingsService.find().toDto())

    @PutMapping
    fun updateSettings(
        @RequestBody request: UpdatePowerBiSettingsRequestDto,
        authentication: JwtAuthenticationToken
    ): ResponseEntity<Any> =
        try {
            val settings =
                settingsService.update(
                    tenantId = request.tenantId,
                    clientId = request.clientId,
                    clientSecret = request.clientSecret,
                    dashboards = request.dashboards
                )
            logger.info(
                "Power BI settings updated by {} ({} dashboards, secret replaced: {})",
                authentication.tokenSubject,
                settings.dashboards.size,
                !request.clientSecret.isNullOrBlank()
            )
            ResponseEntity.ok(settings.toDto())
        } catch (ex: AamException) {
            ex.toPowerBiResponse()
        }
}
