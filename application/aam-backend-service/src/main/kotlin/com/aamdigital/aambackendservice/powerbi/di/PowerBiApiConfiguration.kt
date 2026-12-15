package com.aamdigital.aambackendservice.powerbi.di

import com.aamdigital.aambackendservice.common.rest.requestFactoryWithTimeout
import com.aamdigital.aambackendservice.powerbi.ConditionalOnPowerBiApiEnabled
import org.springframework.boot.context.properties.ConfigurationProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.web.client.RestClient
import java.time.Duration

@ConfigurationProperties("powerbi-api-client-configuration")
@ConditionalOnPowerBiApiEnabled
class PowerBiApiClientConfiguration(
    val basePath: String = "https://api.powerbi.com/v1.0/myorg",
    val responseTimeoutInSeconds: Int = 30
)

@Configuration
@ConditionalOnPowerBiApiEnabled
class PowerBiApiConfiguration {
    @Bean(name = ["powerbi-api-client"])
    fun powerBiApiClient(configuration: PowerBiApiClientConfiguration): RestClient =
        RestClient
            .builder()
            .baseUrl(configuration.basePath)
            .requestFactory(
                requestFactoryWithTimeout(Duration.ofSeconds(configuration.responseTimeoutInSeconds.toLong()))
            ).build()
}
