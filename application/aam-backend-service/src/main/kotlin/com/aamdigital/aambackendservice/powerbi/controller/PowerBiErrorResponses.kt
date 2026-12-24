package com.aamdigital.aambackendservice.powerbi.controller

import com.aamdigital.aambackendservice.common.error.AamException
import com.aamdigital.aambackendservice.common.error.HttpErrorDto
import com.aamdigital.aambackendservice.powerbi.core.PowerBiError
import org.slf4j.LoggerFactory
import org.springframework.http.HttpStatus
import org.springframework.http.HttpStatusCode
import org.springframework.http.ResponseEntity

private val logger = LoggerFactory.getLogger("com.aamdigital.aambackendservice.powerbi.controller.PowerBiErrors")

/** Problems of the instance's setup or of Power BI itself, which nobody can fix in the code. */
private val EXTERNAL_PROBLEMS =
    setOf(PowerBiError.REFRESH_REJECTED, PowerBiError.SIGN_IN_FAILED, PowerBiError.REQUEST_FAILED)

/**
 * Maps the module's errors to HTTP. Power BI's own rejections are not server errors of ours:
 * "already running" is a conflict, any other rejection (e.g. the daily limit) is unprocessable.
 *
 * Failures are logged with their cause: as a warning if Power BI or the instance's configuration is at fault
 * (e.g. an expired client secret), as an error for anything else that is answered with a server error.
 */
internal fun AamException.toPowerBiResponse(): ResponseEntity<Any> {
    val status: HttpStatusCode =
        when (code) {
            PowerBiError.REFRESH_ALREADY_RUNNING -> HttpStatus.CONFLICT
            PowerBiError.REFRESH_REJECTED -> HttpStatusCode.valueOf(UNPROCESSABLE)
            PowerBiError.DASHBOARD_NOT_FOUND, PowerBiError.NOT_CONFIGURED -> HttpStatus.NOT_FOUND
            PowerBiError.ACCESS_DENIED -> HttpStatus.FORBIDDEN
            PowerBiError.INVALID_SETTINGS -> HttpStatus.BAD_REQUEST
            else -> HttpStatus.BAD_GATEWAY
        }
    log(status)
    return ResponseEntity.status(status).body(HttpErrorDto(errorCode = code.toString(), errorMessage = message ?: ""))
}

private fun AamException.log(status: HttpStatusCode) {
    when {
        code in EXTERNAL_PROBLEMS -> logger.warn("Power BI request failed ({}): {}", code, message, this)
        status.is5xxServerError -> logger.error("Power BI request failed ({}): {}", code, message, this)
    }
}

private const val UNPROCESSABLE = 422
