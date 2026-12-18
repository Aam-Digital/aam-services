package com.aamdigital.aambackendservice.powerbi.controller

import com.aamdigital.aambackendservice.common.error.AamException
import com.aamdigital.aambackendservice.common.error.HttpErrorDto
import com.aamdigital.aambackendservice.common.security.AamAuthorities
import com.aamdigital.aambackendservice.common.security.tokenSubject
import com.aamdigital.aambackendservice.powerbi.ConditionalOnPowerBiApiEnabled
import com.aamdigital.aambackendservice.powerbi.core.PowerBiRefreshService
import org.springframework.http.ResponseEntity
import org.springframework.security.access.prepost.PreAuthorize
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

/**
 * Power BI dashboards for users of the app: list them, start a refresh, read the latest refresh.
 * Each call is checked against the user's permissions on the dashboard's `PowerBiRefresh` document.
 * That check is not done here but in [PowerBiRefreshService], because it depends on the dashboard, which only the
 * service looks up from the settings. The controller only requires a user of the app and reads the user from the token.
 */
@RestController
@RequestMapping("/v1/powerbi/dashboard")
@ConditionalOnPowerBiApiEnabled
@PreAuthorize("hasAuthority('${AamAuthorities.FRONTEND_CLIENT}')")
class PowerBiController(
    private val refreshService: PowerBiRefreshService
) {
    @GetMapping
    fun fetchDashboards(authentication: JwtAuthenticationToken): ResponseEntity<Any> =
        withUser(authentication) { user ->
            refreshService.listDashboards(user).map { it.toDto() }
        }

    @GetMapping("/{dashboardKey}/refresh")
    fun fetchLatestRefresh(
        @PathVariable dashboardKey: String,
        authentication: JwtAuthenticationToken
    ): ResponseEntity<Any> =
        withUser(authentication) { user ->
            refreshService.latestRefresh(user, dashboardKey).toDto()
        }

    /** Waits a short while for the refresh to finish; a `RUNNING` answer means: check the status later. */
    @PostMapping("/{dashboardKey}/refresh")
    fun startRefresh(
        @PathVariable dashboardKey: String,
        authentication: JwtAuthenticationToken
    ): ResponseEntity<Any> =
        withUser(authentication) { user ->
            refreshService.startRefresh(user, dashboardKey).toDto()
        }

    private fun withUser(
        authentication: JwtAuthenticationToken,
        action: (String) -> Any
    ): ResponseEntity<Any> {
        val user =
            authentication.tokenSubject ?: return ResponseEntity.badRequest().body(
                HttpErrorDto(errorCode = "Bad Request", errorMessage = "No subject found in the token.")
            )
        return try {
            ResponseEntity.ok(action(user))
        } catch (ex: AamException) {
            ex.toPowerBiResponse()
        }
    }
}
