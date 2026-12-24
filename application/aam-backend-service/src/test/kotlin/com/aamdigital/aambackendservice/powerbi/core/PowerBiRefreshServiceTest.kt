package com.aamdigital.aambackendservice.powerbi.core

import com.aamdigital.aambackendservice.common.error.ExternalSystemException
import com.aamdigital.aambackendservice.common.error.ForbiddenAccessException
import com.aamdigital.aambackendservice.common.error.NotFoundException
import com.aamdigital.aambackendservice.common.permission.core.PermissionCheckClient
import com.aamdigital.aambackendservice.common.permission.core.PermissionCheckFailedException
import com.aamdigital.aambackendservice.powerbi.client.PowerBiApiClient
import com.aamdigital.aambackendservice.powerbi.client.RecentRefreshes
import com.aamdigital.aambackendservice.powerbi.repository.PowerBiRefreshLog
import com.aamdigital.aambackendservice.powerbi.repository.PowerBiRefreshLogEntry
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.assertj.core.api.Assertions.catchThrowableOfType
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.doThrow
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

class PowerBiRefreshServiceTest {
    private val sales = PowerBiDashboard(key = "sales", name = "Sales", workspaceId = "ws-1", datasetId = "ds-1")
    private val stock = PowerBiDashboard(key = "stock", name = "Stock", workspaceId = "ws-1", datasetId = "ds-2")
    private val credentials = PowerBiCredentials("tenant", "client", "secret")
    private val auth = credentials.toAuthConfig()

    private val settingsService = mock<PowerBiSettingsService>()
    private val apiClient = mock<PowerBiApiClient>()
    private val permissionCheckClient = mock<PermissionCheckClient>()
    private val refreshLog = mock<PowerBiRefreshLog>()
    private val sleeps = mutableListOf<Duration>()
    private var now = Instant.parse("2026-12-15T10:00:00Z")

    /** Time only passes by sleeping, or by what a test lets a request take. */
    private val clock =
        object : Clock() {
            override fun getZone(): ZoneOffset = ZoneOffset.UTC

            override fun withZone(zone: ZoneId): Clock = this

            override fun instant(): Instant = now
        }

    private val service =
        PowerBiRefreshService(
            settingsService = settingsService,
            apiClient = apiClient,
            permissionCheckClient = permissionCheckClient,
            refreshLog = refreshLog,
            options =
                PowerBiRefreshOptions(
                    refreshWait = Duration.ofSeconds(6),
                    pollInterval = Duration.ofSeconds(2),
                    clock = clock,
                    sleep = {
                        sleeps.add(it)
                        now = now.plus(it)
                    }
                )
        )

    @BeforeEach
    fun setUp() {
        whenever(settingsService.find()).thenReturn(PowerBiSettings(credentials, listOf(sales, stock)))
        allow("PowerBiRefresh:sales", "read", true)
        allow("PowerBiRefresh:sales", "update", true)
        allow("PowerBiRefresh:stock", "read", false)
        allow("PowerBiRefresh:stock", "update", false)
        whenever(apiClient.latestRefresh(auth, sales.toDataset()))
            .thenReturn(PowerBiRefreshState(PowerBiRefreshStatus.COMPLETED))
    }

    private fun allow(
        entityId: String,
        action: String,
        permitted: Boolean
    ) {
        whenever(permissionCheckClient.checkPermissionsOrThrow(listOf("user-1"), entityId, action))
            .thenReturn(mapOf("user-1" to permitted))
    }

    private val completedToday =
        listOf(
            PowerBiRefreshState(PowerBiRefreshStatus.COMPLETED, startTime = Instant.parse("2026-12-15T09:00:00Z"))
        )

    private fun loggedEntry(): PowerBiRefreshLogEntry {
        val entry = argumentCaptor<PowerBiRefreshLogEntry>()
        verify(refreshLog).record(entry.capture())
        return entry.firstValue
    }

    @Test
    fun `listDashboards returns only the dashboards the user may read`() {
        // When / Then
        assertThat(service.listDashboards("user-1")).containsExactly(sales)
    }

    @Test
    fun `an empty permission answer denies`() {
        // Given
        whenever(permissionCheckClient.checkPermissionsOrThrow(listOf("user-1"), "PowerBiRefresh:sales", "read"))
            .thenReturn(emptyMap())

        // When / Then
        assertThat(service.listDashboards("user-1")).isEmpty()
    }

    @Test
    fun `a failed permission check is a server error and not a denial`() {
        // Given
        whenever(permissionCheckClient.checkPermissionsOrThrow(listOf("user-1"), "PowerBiRefresh:sales", "read"))
            .thenThrow(PermissionCheckFailedException("PowerBiRefresh:sales", RuntimeException("down")))

        // When
        val thrown = catchThrowableOfType(ExternalSystemException::class.java) { service.listDashboards("user-1") }

        // Then
        assertThat(thrown.code).isEqualTo(PowerBiError.PERMISSION_CHECK_FAILED)
    }

    @Test
    fun `startRefresh without update permission is forbidden and starts nothing`() {
        // When / Then
        assertThatThrownBy { service.startRefresh("user-1", "stock") }
            .isInstanceOf(ForbiddenAccessException::class.java)
        verify(apiClient, never()).startRefresh(any(), any())
    }

    @Test
    fun `the status counts the refreshes since the day began in the time zone of the schedule`() {
        // Given
        val now = Instant.parse("2026-12-15T10:00:00Z")
        whenever(apiClient.recentRefreshes(auth, sales.toDataset())).thenReturn(
            RecentRefreshes(
                listOf(
                    PowerBiRefreshState(PowerBiRefreshStatus.COMPLETED, startTime = now.minusSeconds(60)),
                    PowerBiRefreshState(PowerBiRefreshStatus.FAILED, startTime = now.minus(Duration.ofHours(9))),
                    PowerBiRefreshState(PowerBiRefreshStatus.COMPLETED, startTime = now.minus(Duration.ofHours(11)))
                ),
                timeZoneId = "UTC"
            )
        )

        // When
        val state = service.latestRefresh("user-1", "sales")

        // Then
        assertThat(state.status).isEqualTo(PowerBiRefreshStatus.COMPLETED)
        assertThat(state.refreshesToday).isEqualTo(2)
        assertThat(state.nextResetAt).isEqualTo(Instant.parse("2026-12-16T00:00:00Z"))
    }

    @Test
    fun `the day of another time zone begins at its own midnight`() {
        // Given
        // 10:00 UTC is 15:30 in Kolkata, where the day began at 18:30 UTC the day before
        whenever(apiClient.recentRefreshes(auth, sales.toDataset())).thenReturn(
            RecentRefreshes(
                listOf(
                    PowerBiRefreshState(
                        PowerBiRefreshStatus.COMPLETED,
                        startTime = Instant.parse("2026-12-14T19:00:00Z")
                    ),
                    PowerBiRefreshState(
                        PowerBiRefreshStatus.COMPLETED,
                        startTime = Instant.parse("2026-12-14T18:00:00Z")
                    )
                ),
                timeZoneId = "Asia/Kolkata"
            )
        )

        // When
        val state = service.latestRefresh("user-1", "sales")

        // Then
        assertThat(state.refreshesToday).isEqualTo(1)
        assertThat(state.nextResetAt).isEqualTo(Instant.parse("2026-12-15T18:30:00Z"))
    }

    @Test
    fun `a Windows time zone name from Power BI is understood`() {
        // Given
        // 10:00 UTC is 07:00 in Santiago (UTC-3 in December), where the day began at 03:00 UTC
        whenever(apiClient.recentRefreshes(auth, sales.toDataset())).thenReturn(
            RecentRefreshes(
                listOf(
                    PowerBiRefreshState(
                        PowerBiRefreshStatus.COMPLETED,
                        startTime = Instant.parse("2026-12-15T03:30:00Z")
                    ),
                    PowerBiRefreshState(
                        PowerBiRefreshStatus.COMPLETED,
                        startTime = Instant.parse("2026-12-15T02:30:00Z")
                    )
                ),
                timeZoneId = "Pacific SA Standard Time"
            )
        )

        // When
        val state = service.latestRefresh("user-1", "sales")

        // Then
        assertThat(state.refreshesToday).isEqualTo(1)
        assertThat(state.nextResetAt).isEqualTo(Instant.parse("2026-12-16T03:00:00Z"))
    }

    @Test
    fun `the count is left out if the time zone is missing`() {
        // Given
        whenever(apiClient.recentRefreshes(auth, sales.toDataset()))
            .thenReturn(RecentRefreshes(completedToday, timeZoneId = null))

        // When / Then
        assertThat(service.latestRefresh("user-1", "sales").refreshesToday).isNull()
    }

    @Test
    fun `the count and the reset are left out if the time zone is not known`() {
        // Given
        whenever(apiClient.recentRefreshes(auth, sales.toDataset()))
            .thenReturn(RecentRefreshes(completedToday, timeZoneId = "Nowhere Standard Time"))

        // When
        val state = service.latestRefresh("user-1", "sales")

        // Then
        assertThat(state.refreshesToday).isNull()
        assertThat(state.nextResetAt).isNull()
    }

    @Test
    fun `the status of a dataset without refreshes is none, used zero times`() {
        // Given
        whenever(apiClient.recentRefreshes(auth, sales.toDataset()))
            .thenReturn(RecentRefreshes(emptyList(), timeZoneId = "UTC"))

        // When
        val state = service.latestRefresh("user-1", "sales")

        // Then
        assertThat(state.status).isEqualTo(PowerBiRefreshStatus.NONE)
        assertThat(state.refreshesToday).isEqualTo(0)
    }

    @Test
    fun `an unknown dashboard is not found`() {
        // When / Then
        assertThatThrownBy { service.latestRefresh("user-1", "unknown") }
            .isInstanceOf(NotFoundException::class.java)
    }

    @Test
    fun `missing credentials are reported only to users with permission`() {
        // Given
        whenever(settingsService.find()).thenReturn(PowerBiSettings(null, listOf(sales, stock)))

        // When
        val thrown = catchThrowableOfType(NotFoundException::class.java) { service.latestRefresh("user-1", "sales") }

        // Then
        assertThat(thrown.code).isEqualTo(PowerBiError.NOT_CONFIGURED)
        assertThatThrownBy { service.latestRefresh("user-1", "stock") }
            .isInstanceOf(ForbiddenAccessException::class.java)
    }

    @Test
    fun `startRefresh does not start a second refresh while one is running, and logs the attempt`() {
        // Given
        whenever(apiClient.latestRefresh(auth, sales.toDataset()))
            .thenReturn(PowerBiRefreshState(PowerBiRefreshStatus.RUNNING))

        // When
        val thrown =
            catchThrowableOfType(ExternalSystemException::class.java) { service.startRefresh("user-1", "sales") }

        // Then
        assertThat(thrown.code).isEqualTo(PowerBiError.REFRESH_ALREADY_RUNNING)
        verify(apiClient, never()).startRefresh(any(), any())
        assertThat(loggedEntry().outcome).isEqualTo("REFRESH_ALREADY_RUNNING")
    }

    @Test
    fun `startRefresh waits until the started refresh has finished`() {
        // Given
        whenever(apiClient.startRefresh(auth, sales.toDataset())).thenReturn("req-1")
        whenever(apiClient.findRefresh(auth, sales.toDataset(), "req-1")).thenReturn(
            null,
            PowerBiRefreshState(PowerBiRefreshStatus.RUNNING, requestId = "req-1"),
            PowerBiRefreshState(PowerBiRefreshStatus.COMPLETED, requestId = "req-1")
        )

        // When
        val state = service.startRefresh("user-1", "sales")

        // Then
        assertThat(state.status).isEqualTo(PowerBiRefreshStatus.COMPLETED)
        assertThat(sleeps).hasSize(2)
        assertThat(loggedEntry())
            .isEqualTo(
                PowerBiRefreshLogEntry(
                    dashboardKey = "sales",
                    userIdentifier = "user-1",
                    requestedAt = "2026-12-15T10:00:00Z",
                    outcome = "STARTED",
                    requestId = "req-1"
                )
            )
    }

    @Test
    fun `a started refresh is answered as running when looking at its progress fails`() {
        // Given
        whenever(apiClient.startRefresh(auth, sales.toDataset())).thenReturn("req-1")
        whenever(apiClient.findRefresh(auth, sales.toDataset(), "req-1"))
            .thenAnswer { throw ExternalSystemException(message = "429", code = PowerBiError.REQUEST_FAILED) }

        // When
        val state = service.startRefresh("user-1", "sales")

        // Then
        assertThat(state.status).isEqualTo(PowerBiRefreshStatus.RUNNING)
        assertThat(state.requestId).isEqualTo("req-1")
        assertThat(loggedEntry().outcome).isEqualTo("STARTED")
    }

    @Test
    fun `the time the requests take counts towards the wait`() {
        // Given
        whenever(apiClient.startRefresh(auth, sales.toDataset())).thenReturn("req-1")
        whenever(apiClient.findRefresh(auth, sales.toDataset(), "req-1")).thenAnswer {
            now = now.plusSeconds(5)
            PowerBiRefreshState(PowerBiRefreshStatus.RUNNING, requestId = "req-1")
        }

        // When
        val state = service.startRefresh("user-1", "sales")

        // Then
        assertThat(state.status).isEqualTo(PowerBiRefreshStatus.RUNNING)
        assertThat(sleeps).hasSize(1)
    }

    @Test
    fun `startRefresh answers running when the refresh takes longer than the wait`() {
        // Given
        whenever(apiClient.startRefresh(auth, sales.toDataset())).thenReturn("req-1")
        whenever(apiClient.findRefresh(auth, sales.toDataset(), "req-1"))
            .thenReturn(PowerBiRefreshState(PowerBiRefreshStatus.RUNNING, requestId = "req-1"))

        // When
        val state = service.startRefresh("user-1", "sales")

        // Then
        assertThat(state.status).isEqualTo(PowerBiRefreshStatus.RUNNING)
        assertThat(sleeps).hasSize(3)
    }

    @Test
    fun `startRefresh answers running without waiting when Power BI sent no request id`() {
        // Given
        whenever(apiClient.startRefresh(auth, sales.toDataset())).thenReturn(null)

        // When / Then
        assertThat(service.startRefresh("user-1", "sales").status).isEqualTo(PowerBiRefreshStatus.RUNNING)
        verify(apiClient, never()).findRefresh(any(), any(), any())
    }

    @Test
    fun `a rejected start is logged with its error code`() {
        // Given
        whenever(apiClient.startRefresh(auth, sales.toDataset())).thenAnswer {
            throw ExternalSystemException(message = "Daily limit", code = PowerBiError.REFRESH_REJECTED)
        }

        // When / Then
        assertThatThrownBy { service.startRefresh("user-1", "sales") }.hasMessage("Daily limit")
        assertThat(loggedEntry().outcome).isEqualTo("REFRESH_REJECTED")
    }

    @Test
    fun `a failing log write does not fail a started refresh`() {
        // Given
        whenever(apiClient.startRefresh(auth, sales.toDataset())).thenReturn("req-1")
        whenever(apiClient.findRefresh(eq(auth), eq(sales.toDataset()), eq("req-1")))
            .thenReturn(PowerBiRefreshState(PowerBiRefreshStatus.COMPLETED, requestId = "req-1"))
        doThrow(RuntimeException("CouchDB down")).whenever(refreshLog).record(any())

        // When / Then
        assertThat(service.startRefresh("user-1", "sales").status).isEqualTo(PowerBiRefreshStatus.COMPLETED)
    }
}
