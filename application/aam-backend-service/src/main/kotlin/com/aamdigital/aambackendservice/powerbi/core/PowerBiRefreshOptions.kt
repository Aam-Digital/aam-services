package com.aamdigital.aambackendservice.powerbi.core

import java.time.Clock
import java.time.Duration

/**
 * How [PowerBiRefreshService] waits for a started refresh and where it signs in.
 *
 * @property refreshWait how long starting a refresh waits for it to finish before answering "running",
 * counted on [clock] so that the time the requests to Power BI take is included
 * @property pollInterval how often Power BI is asked while waiting
 * @property authorityBasePath the sign-in service of the Power BI app registration
 * @property sleep pauses between two polls
 */
data class PowerBiRefreshOptions(
    val refreshWait: Duration,
    val pollInterval: Duration,
    val authorityBasePath: String = PowerBiCredentials.DEFAULT_AUTHORITY,
    val clock: Clock = Clock.systemUTC(),
    val sleep: (Duration) -> Unit = { Thread.sleep(it) }
)
