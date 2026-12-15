package com.aamdigital.aambackendservice.powerbi.controller

import com.aamdigital.aambackendservice.common.error.AamException
import com.aamdigital.aambackendservice.common.error.HttpErrorDto
import com.aamdigital.aambackendservice.powerbi.core.PowerBiError
import org.springframework.http.HttpStatus
import org.springframework.http.HttpStatusCode
import org.springframework.http.ResponseEntity

/**
 * Maps the module's errors to HTTP. Power BI's own rejections are not server errors of ours:
 * "already running" is a conflict, any other rejection (e.g. the daily limit) is unprocessable.
 */
internal fun AamException.toResponse(): ResponseEntity<Any> {
    val status: HttpStatusCode =
        when (code) {
            PowerBiError.REFRESH_ALREADY_RUNNING -> HttpStatus.CONFLICT
            PowerBiError.REFRESH_REJECTED -> HttpStatusCode.valueOf(UNPROCESSABLE)
            PowerBiError.DASHBOARD_NOT_FOUND, PowerBiError.NOT_CONFIGURED -> HttpStatus.NOT_FOUND
            PowerBiError.ACCESS_DENIED -> HttpStatus.FORBIDDEN
            PowerBiError.INVALID_SETTINGS -> HttpStatus.BAD_REQUEST
            else -> HttpStatus.BAD_GATEWAY
        }
    return ResponseEntity.status(status).body(HttpErrorDto(errorCode = code.toString(), errorMessage = message ?: ""))
}

private const val UNPROCESSABLE = 422
