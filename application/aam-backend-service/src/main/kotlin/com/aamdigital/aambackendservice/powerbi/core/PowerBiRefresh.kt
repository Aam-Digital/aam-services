package com.aamdigital.aambackendservice.powerbi.core

import com.aamdigital.aambackendservice.common.error.AamErrorCode
import java.time.Instant

enum class PowerBiError : AamErrorCode {
    REFRESH_ALREADY_RUNNING,
    REFRESH_REJECTED,
    REQUEST_FAILED,
    RESPONSE_PARSING_ERROR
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

data class PowerBiRefreshState(
    val status: PowerBiRefreshStatus,
    val startTime: Instant? = null,
    val endTime: Instant? = null
)
