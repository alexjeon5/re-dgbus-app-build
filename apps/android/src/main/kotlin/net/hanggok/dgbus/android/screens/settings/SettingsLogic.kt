package net.hanggok.dgbus.android.screens.settings

import net.hanggok.dgbus.ServerId
import net.hanggok.dgbus.store.LayerKey
import net.hanggok.dgbus.store.ThemePref

/** One switch of the settings: the layer it flips, the web label, and a caption only where the label alone is unclear. */
internal data class ToggleSpec(val key: LayerKey, val label: String, val hint: String? = null)

internal data class SettingsGroup(val title: String, val toggles: List<ToggleSpec>)

/** Theme choices in the web order: 라이트, 다크, 시스템 따라. */
internal val THEME_OPTIONS: List<Pair<ThemePref, String>> = listOf(
    ThemePref.Light to "라이트",
    ThemePref.Dark to "다크",
    ThemePref.System to "시스템 따라",
)

/** The servers in the order of the settings. */
internal val SERVER_OPTIONS: List<Pair<ServerId, String>> = ServerId.entries.map { it to it.label }

/** Groups in the web order (public/index.html `#settings`). */
internal val SETTINGS_GROUPS: List<SettingsGroup> = listOf(
    SettingsGroup(
        "표시할 정보",
        listOf(
            ToggleSpec(LayerKey.ShowVno, "차량 번호"),
            ToggleSpec(LayerKey.ShowSpeed, "속도"),
            ToggleSpec(LayerKey.ShowNextBus, "다음 버스", "두 번째 도착 시간"),
            ToggleSpec(LayerKey.ShowNextStop, "다음 정류장 이름"),
            ToggleSpec(LayerKey.VehType, "상세 차종·연식"),
            ToggleSpec(LayerKey.ShowStopNo, "정류장 번호"),
            ToggleSpec(LayerKey.ShowLiveTime, "갱신 시각"),
            ToggleSpec(LayerKey.Strip, "배차 간격 띠", "노선 전체 버스"),
            ToggleSpec(LayerKey.ShowAway, "멀어지는 버스"),
        ),
    ),
    SettingsGroup(
        "지도",
        listOf(
            ToggleSpec(LayerKey.Stops, "정류장"),
            ToggleSpec(LayerKey.Names, "정류장 이름"),
            ToggleSpec(LayerKey.Nearby, "주변 버스"),
            ToggleSpec(LayerKey.Tail, "버스 지나온 꼬리"),
        ),
    ),
    SettingsGroup(
        "알림",
        listOf(
            ToggleSpec(LayerKey.Detect, "탑승 알림", "버스와 이동 시 확인"),
            ToggleSpec(LayerKey.RideAlert, "하차 알림·진동", "하차 한 정거장 전"),
        ),
    ),
)

/** The folded "고급" group. */
internal val ADVANCED_GROUP = SettingsGroup(
    "고급",
    listOf(
        ToggleSpec(LayerKey.FollowMe, "내 위치 따라가기", "주변 버스 지도 이동"),
        ToggleSpec(LayerKey.ApproachSort, "다가오는 버스 먼저"),
        ToggleSpec(LayerKey.Cluster, "겹친 버스 묶어 보기"),
        ToggleSpec(LayerKey.StopHi, "정차 중인 정류장 강조"),
        ToggleSpec(LayerKey.ExpressHi, "급행·직행 정차 정류장 강조"),
    ),
)

/** One row of the settings list. [key] is stable. */
internal sealed interface SettingsRow {
    val key: String

    data object Theme : SettingsRow {
        override val key get() = "theme"
    }

    data object Server : SettingsRow {
        override val key get() = "server"
    }

    data object Update : SettingsRow {
        override val key get() = "update"
    }

    data class Header(val text: String) : SettingsRow {
        override val key get() = "h:$text"
    }

    data class Toggle(val spec: ToggleSpec) : SettingsRow {
        override val key get() = "t:${spec.key.name}"
    }

    data object AdvancedFold : SettingsRow {
        override val key get() = "adv"
    }

    data object Logout : SettingsRow {
        override val key get() = "logout"
    }

    data class Version(val text: String) : SettingsRow {
        override val key get() = "version"
    }
}

internal fun settingsRows(
    advancedOpen: Boolean,
    version: String,
    loggedIn: Boolean = false,
    canUpdate: Boolean = false,
): List<SettingsRow> {
    val out = ArrayList<SettingsRow>()
    out += SettingsRow.Header("화면")
    out += SettingsRow.Theme
    out += SettingsRow.Header("서버")
    out += SettingsRow.Server
    for (g in SETTINGS_GROUPS) {
        out += SettingsRow.Header(g.title)
        g.toggles.forEach { out += SettingsRow.Toggle(it) }
    }
    out += SettingsRow.AdvancedFold
    if (advancedOpen) ADVANCED_GROUP.toggles.forEach { out += SettingsRow.Toggle(it) }
    if (canUpdate) out += SettingsRow.Update
    if (loggedIn) out += SettingsRow.Logout
    if (version.isNotBlank()) out += SettingsRow.Version("버전 $version")
    return out
}
