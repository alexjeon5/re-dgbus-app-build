package net.hanggok.dgbus.android

import net.hanggok.dgbus.android.screens.settings.ADVANCED_GROUP
import net.hanggok.dgbus.android.screens.settings.SETTINGS_GROUPS
import net.hanggok.dgbus.android.screens.settings.SettingsRow
import net.hanggok.dgbus.android.screens.settings.THEME_OPTIONS
import net.hanggok.dgbus.android.screens.settings.settingsRows
import net.hanggok.dgbus.store.LayerKey
import net.hanggok.dgbus.store.ThemePref
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsLogicTest {
    @Test
    fun everyLayerHasExactlyOneSwitch() {
        val keys = (SETTINGS_GROUPS + ADVANCED_GROUP).flatMap { g -> g.toggles.map { it.key } }
        assertEquals(LayerKey.entries.toSet(), keys.toSet())
        assertEquals(LayerKey.entries.size, keys.size)
    }

    @Test
    fun themeOptionsFollowTheWebOrder() {
        assertEquals(listOf(ThemePref.Light, ThemePref.Dark, ThemePref.System), THEME_OPTIONS.map { it.first })
        assertEquals(listOf("라이트", "다크", "시스템 따라"), THEME_OPTIONS.map { it.second })
    }

    @Test
    fun groupOrderAndWordingMatchTheWeb() {
        assertEquals(listOf("표시할 정보", "지도", "알림"), SETTINGS_GROUPS.map { it.title })
        assertEquals(
            listOf("차량 번호", "속도", "다음 버스", "다음 정류장 이름", "상세 차종·연식", "정류장 번호", "갱신 시각", "배차 간격 띠", "멀어지는 버스"),
            SETTINGS_GROUPS[0].toggles.map { it.label },
        )
        assertEquals(listOf("정류장", "정류장 이름", "주변 버스", "버스 지나온 꼬리"), SETTINGS_GROUPS[1].toggles.map { it.label })
        assertEquals(listOf("탑승 알림", "하차 알림·진동"), SETTINGS_GROUPS[2].toggles.map { it.label })
        assertEquals(
            listOf("내 위치 따라가기", "다가오는 버스 먼저", "겹친 버스 묶어 보기", "정차 중인 정류장 강조", "급행·직행 정차 정류장 강조"),
            ADVANCED_GROUP.toggles.map { it.label },
        )
    }

    @Test
    fun advancedSwitchesAreHiddenUntilOpened() {
        val closed = settingsRows(advancedOpen = false, version = "0.1.0")
        val open = settingsRows(advancedOpen = true, version = "0.1.0")
        assertFalse(closed.any { it is SettingsRow.Toggle && it.spec.key == LayerKey.FollowMe })
        assertTrue(open.any { it is SettingsRow.Toggle && it.spec.key == LayerKey.FollowMe })
        assertEquals(ADVANCED_GROUP.toggles.size, open.size - closed.size)
        assertEquals("버전 0.1.0", (closed.last() as SettingsRow.Version).text)
        assertEquals(closed.size, closed.map { it.key }.toSet().size)
    }

    @Test
    fun noVersionRowWithoutVersion() {
        assertTrue(settingsRows(false, "").none { it is SettingsRow.Version })
    }

    @Test
    fun updateAndLogoutShowOnlyWhenTheyWork() {
        val plain = settingsRows(false, "0.1.0")
        assertTrue(SettingsRow.Server in plain)
        assertFalse(SettingsRow.Update in plain || SettingsRow.Logout in plain)
        val all = settingsRows(false, "0.1.0", loggedIn = true, canUpdate = true)
        assertTrue(SettingsRow.Update in all && SettingsRow.Logout in all)
    }
}
