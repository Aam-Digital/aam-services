package com.aamdigital.aambackendservice.powerbi.core

import com.aamdigital.aambackendservice.common.error.AamErrorCode
import java.time.Instant

enum class PowerBiError : AamErrorCode {
    REFRESH_ALREADY_RUNNING,
    REFRESH_REJECTED,
    REQUEST_FAILED,
    SIGN_IN_FAILED,
    RESPONSE_PARSING_ERROR,
    NOT_CONFIGURED,
    DASHBOARD_NOT_FOUND,
    ACCESS_DENIED,
    PERMISSION_CHECK_FAILED,
    INVALID_SETTINGS
}

/** The dataset a refresh is started for. */
data class PowerBiDataset(
    val workspaceId: String,
    val datasetId: String
)

enum class PowerBiRefreshStatus {
    /** No refresh has been recorded for the dataset yet. */
    NONE,
    RUNNING,
    COMPLETED,
    FAILED
}

/**
 * @property requestId Power BI's id of the refresh, the same in the response that started it and in the history
 * @property refreshesToday how many refreshes (of any kind, e.g. scheduled ones too) started since the day began in
 * the time zone of the dataset's refresh settings, which is the day Power BI counts its daily limit in, as far as
 * the recent history reaches; only set when the status is read, and null if that time zone is unknown
 * @property nextResetAt when the next day begins in that time zone, so when Power BI's daily count starts again;
 * set together with [refreshesToday]
 */
data class PowerBiRefreshState(
    val status: PowerBiRefreshStatus,
    val startTime: Instant? = null,
    val endTime: Instant? = null,
    val requestId: String? = null,
    val refreshesToday: Int? = null,
    val nextResetAt: Instant? = null
)
