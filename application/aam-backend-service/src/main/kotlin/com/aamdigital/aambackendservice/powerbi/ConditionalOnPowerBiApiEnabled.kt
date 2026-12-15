package com.aamdigital.aambackendservice.powerbi

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty

/**
 * Activates the annotated bean only when the powerbi-api feature flag is enabled.
 * Single source of truth for the `features.powerbi-api.enabled` property.
 */
@Target(AnnotationTarget.CLASS)
@Retention(AnnotationRetention.RUNTIME)
@ConditionalOnProperty(
    prefix = "features.powerbi-api",
    name = ["enabled"],
    havingValue = "true",
    matchIfMissing = false
)
annotation class ConditionalOnPowerBiApiEnabled
