package com.aamdigital.aambackendservice.powerbi.di

import com.aamdigital.aambackendservice.common.auth.core.AuthProvider
import com.aamdigital.aambackendservice.common.auth.core.KeycloakAuthProvider
import com.aamdigital.aambackendservice.common.couchdb.core.CouchDbClient
import com.aamdigital.aambackendservice.common.crypto.core.CryptoService
import com.aamdigital.aambackendservice.common.permission.core.PermissionCheckClient
import com.aamdigital.aambackendservice.common.rest.requestFactoryWithTimeout
import com.aamdigital.aambackendservice.powerbi.ConditionalOnPowerBiApiEnabled
import com.aamdigital.aambackendservice.powerbi.client.PowerBiApiClient
import com.aamdigital.aambackendservice.powerbi.core.PowerBiCredentials
import com.aamdigital.aambackendservice.powerbi.core.PowerBiRefreshOptions
import com.aamdigital.aambackendservice.powerbi.core.PowerBiRefreshService
import com.aamdigital.aambackendservice.powerbi.core.PowerBiSettingsService
import com.aamdigital.aambackendservice.powerbi.repository.CouchDbPowerBiSettingsRepository
import com.aamdigital.aambackendservice.powerbi.repository.PowerBiRefreshLog
import com.aamdigital.aambackendservice.powerbi.repository.PowerBiRefreshPermissionDocuments
import com.fasterxml.jackson.databind.ObjectMapper
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.boot.context.properties.ConfigurationProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.web.client.RestClient
import java.time.Duration

/**
 * @property refreshWaitInSeconds how long starting a refresh waits for it to finish before answering "running"
 * @property refreshPollIntervalInSeconds how often Power BI is asked while waiting
 * @property authorityBasePath the sign-in service of the Power BI app registration
 */
@ConfigurationProperties("powerbi-api-client-configuration")
@ConditionalOnPowerBiApiEnabled
class PowerBiApiClientConfiguration(
    val basePath: String = "https://api.powerbi.com/v1.0/myorg",
    val responseTimeoutInSeconds: Int = 30,
    val refreshWaitInSeconds: Int = 30,
    val refreshPollIntervalInSeconds: Int = 2,
    val authorityBasePath: String = PowerBiCredentials.DEFAULT_AUTHORITY
)

@Configuration
@ConditionalOnPowerBiApiEnabled
class PowerBiApiConfiguration {
    @Bean(name = ["powerbi-api-client"])
    fun powerBiRestClient(configuration: PowerBiApiClientConfiguration): RestClient =
        RestClient
            .builder()
            .baseUrl(configuration.basePath)
            .requestFactory(
                requestFactoryWithTimeout(Duration.ofSeconds(configuration.responseTimeoutInSeconds.toLong()))
            ).build()

    /** The sign-in at Microsoft gets the same timeout as the API, so that a hanging sign-in cannot hang a request. */
    @Bean(name = ["powerbi-auth-provider"])
    fun powerBiAuthProvider(
        configuration: PowerBiApiClientConfiguration,
        objectMapper: ObjectMapper
    ): AuthProvider =
        KeycloakAuthProvider(
            httpClient =
                RestClient
                    .builder()
                    .requestFactory(
                        requestFactoryWithTimeout(Duration.ofSeconds(configuration.responseTimeoutInSeconds.toLong()))
                    ).build(),
            objectMapper = objectMapper
        )

    @Bean
    fun powerBiApiClient(
        @Qualifier("powerbi-api-client") restClient: RestClient,
        @Qualifier("powerbi-auth-provider") authProvider: AuthProvider,
        objectMapper: ObjectMapper
    ) = PowerBiApiClient(powerBiClient = restClient, authProvider = authProvider, objectMapper = objectMapper)

    @Bean
    fun powerBiSettingsService(
        couchDbClient: CouchDbClient,
        cryptoService: CryptoService
    ) = PowerBiSettingsService(
        settingsRepository = CouchDbPowerBiSettingsRepository(couchDbClient, cryptoService),
        permissionDocuments = PowerBiRefreshPermissionDocuments(couchDbClient)
    )

    @Bean
    fun powerBiRefreshService(
        settingsService: PowerBiSettingsService,
        apiClient: PowerBiApiClient,
        permissionCheckClient: PermissionCheckClient,
        couchDbClient: CouchDbClient,
        configuration: PowerBiApiClientConfiguration
    ) = PowerBiRefreshService(
        settingsService = settingsService,
        apiClient = apiClient,
        permissionCheckClient = permissionCheckClient,
        refreshLog = PowerBiRefreshLog(couchDbClient),
        options =
            PowerBiRefreshOptions(
                refreshWait = Duration.ofSeconds(configuration.refreshWaitInSeconds.toLong()),
                pollInterval = Duration.ofSeconds(configuration.refreshPollIntervalInSeconds.toLong()),
                authorityBasePath = configuration.authorityBasePath
            )
    )
}
