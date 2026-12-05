package net.hanggok.dgbus.store

import kotlin.test.Test
import kotlin.test.assertEquals

class FormatTest {
    @Test
    fun fmtDist() {
        // expected strings produced by util.js fmtDist
        val cases = listOf(
            0.0 to "10m", 4.0 to "10m", 15.0 to "20m", 120.0 to "120m", 999.0 to "1000m",
            1000.0 to "1.0km", 1049.0 to "1.0km", 1051.0 to "1.1km", 1150.0 to "1.1km",
            1234.0 to "1.2km", 1250.0 to "1.3km", 2050.0 to "2.0km", 12345.0 to "12.3km",
        )
        for ((m, text) in cases) assertEquals(text, Fmt.fmtDist(m), "fmtDist($m)")
    }

    @Test
    fun shortStop() {
        assertEquals("동대구역", Fmt.shortStop("동대구역(종점)"))
        assertEquals("A B", Fmt.shortStop("  A  (종점) B "))
        assertEquals("반월당", Fmt.shortStop("반월당"))
        assertEquals("", Fmt.shortStop(""))
    }

    @Test
    fun vehicleLabels() {
        assertEquals("저상", Fmt.vehTypeLabel(true, false))
        assertEquals("일반", Fmt.vehTypeLabel(false, true))
        assertEquals("", Fmt.vehTypeLabel(null, false))
        assertEquals("24년식 · 현대 일렉시티", Fmt.vehModelLabel(2024, "현대 일렉시티"))
        assertEquals("05년식", Fmt.vehModelLabel(2005, null))
        assertEquals("현대 일렉시티", Fmt.vehModelLabel(null, " 현대 일렉시티 "))
        assertEquals("", Fmt.vehModelLabel(1899, ""))
        assertEquals("", Fmt.vehModelLabel(2100, null))
    }

    @Test
    fun gpsAge() {
        assertEquals("1초 전", Fmt.gpsAge(0))
        assertEquals("7초 전", Fmt.gpsAge(7))
        assertEquals("", Fmt.gpsAge(null))
    }

    @Test
    fun liveStatusText() {
        assertEquals("실시간 · 3초 전", Fmt.liveStatusText(LiveMode.Precise, 3))
        assertEquals("실시간 · 1초 전", Fmt.liveStatusText(LiveMode.Precise, 0))
        assertEquals("실시간", Fmt.liveStatusText(LiveMode.Precise, null))
        assertEquals("공식 대체 위치", Fmt.liveStatusText(LiveMode.Fallback, 3))
        assertEquals("정류장 단위 위치", Fmt.liveStatusText(LiveMode.Stop, null))
        assertEquals("연결 오류", Fmt.liveStatusText(LiveMode.Error, null))
        assertEquals("조회 중", Fmt.liveStatusText(LiveMode.Starting, null))
        assertEquals("조회 중", Fmt.liveStatusText(LiveMode.Unknown, 5))
    }
}
