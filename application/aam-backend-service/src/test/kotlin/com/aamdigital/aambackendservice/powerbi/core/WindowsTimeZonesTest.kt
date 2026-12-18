package com.aamdigital.aambackendservice.powerbi.core

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.time.ZoneId

class WindowsTimeZonesTest {
    @Test
    fun `every mapped zone is known to Java`() {
        // When / Then
        WindowsTimeZones.IANA_BY_WINDOWS_NAME.forEach { (windowsName, ianaId) ->
            assertThat(WindowsTimeZones.toZoneId(windowsName))
                .describedAs("%s -> %s", windowsName, ianaId)
                .isNotNull
        }
    }

    @Test
    fun `a Windows name is mapped and an IANA id is passed through`() {
        // When / Then
        assertThat(WindowsTimeZones.toZoneId("Pacific SA Standard Time")).isEqualTo(ZoneId.of("America/Santiago"))
        assertThat(WindowsTimeZones.toZoneId("UTC")).isEqualTo(ZoneId.of("Etc/UTC"))
        assertThat(WindowsTimeZones.toZoneId("Asia/Kolkata")).isEqualTo(ZoneId.of("Asia/Kolkata"))
    }

    @Test
    fun `an unknown name is null`() {
        // When / Then
        assertThat(WindowsTimeZones.toZoneId("Nowhere Standard Time")).isNull()
    }
}
