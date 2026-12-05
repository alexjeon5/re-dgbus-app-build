package net.hanggok.dgbus.store

import net.hanggok.dgbus.model.LatLng
import net.hanggok.dgbus.model.RouteInfo
import net.hanggok.dgbus.model.ServiceSection
import net.hanggok.dgbus.model.TripsToday
import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/* Pure text and number helpers of the route screen (web `route.js`, `route-panel.js`, `follow.js`, `util.js`). */

private val TYPE_BY_TCD = mapOf(
    "1" to "급행", "2" to "순환", "3" to "간선", "4" to "지선", "6" to "군위", "7" to "직행",
    "G" to "경산", "91" to "경산", "C" to "칠곡", "92" to "칠곡", "Y" to "영천", "93" to "영천",
)

/** Official type label first (`TYPE_BY_TCD`), else from the number's shape. */
internal fun routeTypeLabel(no: String?, tcd: String?): String {
    val n = no.orEmpty().trim()
    TYPE_BY_TCD[tcd.orEmpty()]?.let { return it }
    return when {
        n.startsWith("급행") -> "급행"
        n.startsWith("순환") -> "순환"
        n.startsWith("직행") -> "직행"
        Regex("^[가-힣]+\\d").containsMatchIn(n) -> "지선"
        else -> "간선"
    }
}

/** Header names drop the "(종점)" mark. */
internal fun shortStop(name: String?): String =
    name.orEmpty().replace(Regex("\\s*\\(종점\\)\\s*"), " ").replace(Regex("\\s+"), " ").trim()

/** "A ↔ B", "A 왕복", "A 순환"; the type label while no stop list is known. */
internal fun routeSubtitle(infos: List<RouteInfo>, routeNo: String?, tcd: String?): String {
    // Plain loops and vals only: the earlier `var ends: List<String>?` + `infos.any {}` form was
    // miscompiled by Kotlin/Native ("Unexpected receiver type: noname" on iOS, fine on the JVM).
    var first: String? = null
    var last: String? = null
    var roundTrip = false
    for (i in infos) {
        if (i.roundTrip != null) roundTrip = true
        if (first != null) continue
        for (list in i.stops.values) {
            if (list.isEmpty()) continue
            first = shortStop(list[0].bsNm)
            last = shortStop(list[list.size - 1].bsNm)
            break
        }
    }
    val a = first ?: return routeTypeLabel(routeNo, tcd)
    val b = last ?: a
    return when {
        roundTrip -> "$a 왕복"
        a == b -> "$a 순환"
        else -> "$a ↔ $b"
    }
}

internal fun distM(aLat: Double, aLng: Double, bLat: Double, bLng: Double): Double {
    val rad = PI / 180
    val dLat = (bLat - aLat) * rad
    val dLng = (bLng - aLng) * rad
    val h = sin(dLat / 2).pow(2) + cos(aLat * rad) * cos(bLat * rad) * sin(dLng / 2).pow(2)
    return 12742000 * asin(sqrt(h))
}

internal fun distM(a: LatLng, b: LatLng) = distM(a.lat, a.lng, b.lat, b.lng)

/** "120m", "1.2km". */
internal fun fmtDistText(m: Double): String =
    if (m < 1000) "${max(10L, floor(m / 10 + 0.5).toLong() * 10)}m"
    else { val t = floor(m / 100 + 0.5).toLong(); "${t / 10}.${t % 10}km" }

/** Speed as the web prints it: 30 -> "30", 12.5 -> "12.5". */
internal fun numText(d: Double): String = if (d == floor(d)) d.toLong().toString() else d.toString()

/** Seconds since the KST `gpsTm` "HHMMSS" fix; null when unknown or older than 12 h. */
internal fun gpsAgeSec(gpsTm: String?, nowMs: Long): Int? {
    val s = gpsTm.orEmpty()
    if (s.length < 6) return null
    val h = s.substring(0, 2).toIntOrNull() ?: return null
    val m = s.substring(2, 4).toIntOrNull() ?: return null
    val sec = s.substring(4, 6).toIntOrNull() ?: return null
    val fix = h * 3600 + m * 60 + sec
    val now = (((nowMs / 1000 + 9 * 3600) % 86400 + 86400) % 86400).toInt()
    val age = (now - fix + 86400) % 86400
    return if (age > 43200) null else age
}

/** Web `freshness`: stop-level, else <=10 s live, <=30 s delayed, older lost. */
internal fun routeFreshness(v: VehicleUi, nowMs: Long): Freshness {
    if (v.basis == PositionBasis.StopLevel) return Freshness.StopLevel
    val age = gpsAgeSec(v.gpsTm, nowMs)
    return if (age == null || age <= LIVE_SEC) Freshness.Live else if (age <= LOST_SEC) Freshness.Delayed else Freshness.Lost
}

internal const val LIVE_SEC = 10
internal const val LOST_SEC = 30

/** "실시간 · 3초 전" etc. and whether it is grey. [minAge] = freshest age among precise vehicles. */
internal fun routeStatus(mode: LiveMode, minAge: Int?): Pair<String, Boolean> {
    val label = when (mode) {
        LiveMode.Precise -> "실시간"
        LiveMode.Fallback -> "공식 대체 위치"
        LiveMode.Stop -> "정류장 단위 위치"
        LiveMode.Error -> "연결 오류"
        else -> "조회 중"
    }
    val precise = mode == LiveMode.Precise
    val text = label + if (precise && minAge != null) " · ${max(1, minAge)}초 전" else ""
    return text to (!precise || (minAge != null && minAge > LIVE_SEC))
}

/** "내 근처 정류장까지 3정거장" and its two variants; null when the bus is past the stop or unknown. */
internal fun toMeText(v: VehicleUi, stops: List<RouteStopUi>, near: NearStop?): String? {
    if (near == null || v.seq == null) return null
    val vi = stops.indexOfFirst { it.seq == v.seq }
    if (vi < 0) return null
    val diff = near.i - vi
    return when {
        diff < 0 -> null
        diff == 0 -> if (v.seqKind == SeqKind.At) "내 근처 정류장 정차 중" else "다음은 내 근처 정류장"
        else -> "내 근처 정류장까지 ${diff}정거장"
    }
}

/** Index of the vehicle among [stops]: the stop itself when At, half a stop before it when Next. Null when unknown. */
internal fun busIndex(v: VehicleUi, stops: List<RouteStopUi>): Double? {
    val seq = v.seq ?: return null
    val i = stops.indexOfFirst { it.seq == seq }
    if (i < 0) return null
    return if (v.seqKind == SeqKind.At) i.toDouble() else i - 0.5
}

/** Row dimming of a bus behind the followed one (web `busRowPassed`). */
internal fun busRowPassed(nextIdx: Int?, passedBefore: Int, isFollowed: Boolean, aboveFollowed: Boolean): Boolean =
    !isFollowed && aboveFollowed && nextIdx != null && nextIdx >= 0 && passedBefore >= 0 && nextIdx <= passedBefore

private val AGE_PART = Regex("""\d+초 전""")
private val SPEED_PART = Regex("""(\d+(\.\d+)?km/h|정차 중)""")

/** Drops the speed and age parts of a bus row's meta that the settings hide (web `data-hide-speed`, `data-hide-livetime`). */
internal fun filterBusMeta(meta: List<String>, layers: MapLayers?): List<String> {
    if (layers == null) return meta
    return meta.filter { !(!layers.showLiveTime && AGE_PART.matches(it)) && !(!layers.showSpeed && SPEED_PART.matches(it)) }
}

/** Meta parts of a bus row: branch, freshness, distance from me, speed, age ([layers] hides speed and age). */
internal fun busMeta(v: VehicleUi, branchText: String, me: LatLng?, nowMs: Long, layers: MapLayers? = null): List<String> {
    val fr = routeFreshness(v, nowMs)
    val out = mutableListOf<String>()
    if (branchText.isNotEmpty()) out += branchText
    out += when (fr) {
        Freshness.StopLevel -> "정류장 단위"
        Freshness.Lost -> "마지막 확인 위치"
        Freshness.Live -> "실시간"
        Freshness.Delayed -> "위치 지연"
    }
    if (me != null && v.lat != null && v.lng != null) out += "내 위치에서 " + fmtDistText(distM(me.lat, me.lng, v.lat, v.lng))
    if (fr != Freshness.StopLevel && fr != Freshness.Lost) {
        out += if ((v.speedKmh ?: 0.0) > 0) numText(v.speedKmh!!) + "km/h" else "정차 중"
        gpsAgeSec(v.gpsTm, nowMs)?.let { out += "${max(1, it)}초 전" }
    }
    return filterBusMeta(out, layers)
}

/** Status of one vehicle for the follow bar (web `liveStatus`); [layers] hides the speed and age parts. */
internal fun vehicleStatus(v: VehicleUi, nowMs: Long, layers: MapLayers? = null): Pair<String, Boolean> {
    val fr = routeFreshness(v, nowMs)
    if (fr == Freshness.StopLevel) return "정류장 단위 위치" to true
    val age = gpsAgeSec(v.gpsTm, nowMs)
    val showAge = layers?.showLiveTime != false
    val moving = if (layers?.showSpeed == false) null else if ((v.speedKmh ?: 0.0) > 0) numText(v.speedKmh!!) + "km/h" else "정차 중"
    return when (fr) {
        Freshness.Lost -> "위치 확인 중" + (if (showAge && age != null) " · ${age}초 전" else "") to true
        Freshness.Delayed ->
            (if (showAge && age != null) "위치 ${age}초 전" else "위치 지연") + (if (moving != null) " · $moving" else "") to true
        else -> "실시간" + (if (age != null && showAge) " · ${max(1, age)}초 전" else "") + (if (moving != null) " · $moving" else "") to false
    }
}

internal fun vehTypeText(lowFloor: Boolean?): String = when (lowFloor) { true -> "저상"; false -> "일반"; null -> "" }

internal fun vehModelText(modelYear: Int?, model: String?): String {
    val m = model.orEmpty().trim()
    val y = if (modelYear != null && modelYear in 1900..2099) (modelYear % 100).toString().padStart(2, '0') + "년식" else ""
    return listOf(y, m).filter { it.isNotEmpty() }.joinToString(" · ")
}

// ---- first/last bus line and the closed notice (web `updateServiceLine`, `closedMessage`) ----

private fun clockMinutes(t: String): Int {
    val p = t.split(':')
    return (p.getOrNull(0)?.toIntOrNull() ?: 0) * 60 + (p.getOrNull(1)?.toIntOrNull() ?: 0)
}

/** "첫차 05:30 (기점) · 막차 23:20 (기점)": earliest first and latest last bus of [pick]; "" when there are none. */
internal fun serviceLineText(pick: List<ServiceSection>): String {
    val first = pick.filter { !it.first.isNullOrEmpty() }.fold(null as ServiceSection?) { a, x ->
        if (a == null || clockMinutes(x.first!!) < clockMinutes(a.first!!)) x else a
    }
    val last = pick.filter { !it.last.isNullOrEmpty() }.fold(null as ServiceSection?) { a, x ->
        if (a == null || clockMinutes(x.last!!) > clockMinutes(a.last!!)) x else a
    }
    fun at(t: String, from: String?) = t + if (!from.isNullOrEmpty()) " ($from)" else ""
    val parts = mutableListOf<String>()
    if (first != null) parts += "첫차 " + at(first.first!!, first.firstFrom)
    if (last != null) parts += "막차 " + at(last.last!!, last.lastFrom)
    return parts.joinToString(" · ")
}

/** Web `updateServiceLine` expanded list: one line per section. */
internal fun serviceRowTexts(pick: List<ServiceSection>): List<String> = pick.map { x ->
    val first = x.first?.takeIf { it.isNotEmpty() }?.let { "첫차 $it" }
    val last = x.last?.takeIf { it.isNotEmpty() }?.let { "막차 $it" }
    (x.title ?: "전체") + " · " + listOfNotNull(first, last).joinToString(" · ")
}

private fun operatesText(offered: List<String>, note: String?): String {
    val n = note?.trim().orEmpty()
    if (n.isNotEmpty()) return n + "에만 운행"
    val set = offered.toSet()
    if ("0" in set || set.none { it == "1" || it == "2" || it == "4" }) return ""
    val names = mutableListOf<String>()
    if ("1" in set) names += "평일"
    if ("4" in set) names += if ("2" in set) "토" else "토요일"
    if ("2" in set) names += if (set.size == 1) "휴일" else "일·공휴일"
    return names.joinToString("·") + "에만 운행"
}

/** "오늘(평일)은 운행하지 않아요 · 토요일에만 운행"; "" unless the official data says the route does not run today. */
internal fun routeClosedText(today: TripsToday?): String {
    if (today == null || today.service != false) return ""
    val raw = today.dayTypeName.orEmpty().trim()
    val day = if (raw.contains("공휴일") || raw.contains("일요일")) "휴일" else raw
    val text = operatesText(today.offered, today.operatesNote)
    return "오늘" + (if (day.isNotEmpty()) "($day)" else "") + "은 운행하지 않아요" + (if (text.isNotEmpty()) " · $text" else "")
}
