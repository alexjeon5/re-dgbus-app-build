package net.hanggok.dgbus.store

import kotlin.math.max
import kotlin.math.roundToInt
import net.hanggok.dgbus.model.LatLng

/*
 * Port of public/js/around-trend.js (movement trend of the around list) and the text rules of
 * public/js/around-list.js (state text, distance, meta pieces, title).
 */

internal const val TREND_WINDOW_MS = 12_000L
internal const val TREND_HOLD_MS = 20_000L
internal const val TREND_CHANGE_MS = 8_000L
private const val TREND_MIN_AGE_MS = 5_000L
private const val TREND_DELTA_M = 8.0
private const val TREND_SAMPLE_GAP_MS = 1_000L
private const val NEVER = Long.MIN_VALUE / 4

/** One remembered position of a vehicle. */
data class TrendSample(val t: Long, val p: LatLng)

private fun distanceM(a: LatLng, b: LatLng) = haversineM(a.lat, a.lng, b.lat, b.lng)

private class Decision(val trend: Trend?, val decisive: Boolean)

private fun decision(samples: List<TrendSample>, now: TrendSample, ref: LatLng, previous: Trend?, previousDecisiveAt: Long?): Decision {
    var old: TrendSample? = null
    for (s in samples) {
        val age = now.t - s.t
        if (age < TREND_MIN_AGE_MS || age > TREND_WINDOW_MS) continue
        if (old == null || s.t < old.t) old = s
    }
    if (old == null) return Decision(null, false)
    val delta = distanceM(ref, old.p) - distanceM(ref, now.p)
    if (delta >= TREND_DELTA_M) return Decision(Trend.Toward, true)
    if (delta <= -TREND_DELTA_M) return Decision(Trend.Away, true)
    val held = previousDecisiveAt != null && now.t - previousDecisiveAt <= TREND_HOLD_MS
    return Decision(if (held) previous else null, false)
}

/**
 * Pure classification (web `classifyTrend`): [samples] are earlier positions, [now] the current
 * one, both measured from the same current [ref]. A neutral result inside the hold window keeps
 * [previous].
 */
fun classifyTrend(
    samples: List<TrendSample>,
    now: TrendSample,
    ref: LatLng,
    previous: Trend? = null,
    previousDecisiveAt: Long? = null,
): Trend? = decision(samples, now, ref, previous, previousDecisiveAt).trend

/** Toward first, then neutral, then away; stable inside each group (web `orderByTrend`). */
fun <T> orderByTrend(ids: List<T>, trendOf: (T) -> Trend?): List<T> {
    val groups = listOf(ArrayList<T>(), ArrayList<T>(), ArrayList<T>())
    for (id in ids) {
        groups[when (trendOf(id)) { Trend.Toward -> 0; Trend.Away -> 2; null -> 1 }] += id
    }
    return groups.flatten()
}

/** Per-vehicle trend memory (web `trendFor` + `resetTrends`). Not thread safe: call from one place at a time. */
class AroundTrendEngine {
    private class Record {
        var samples = ArrayList<TrendSample>()
        var trend: Trend? = null
        var decisiveAt = NEVER
        var changedAt = NEVER
    }

    private val records = HashMap<String, Record>()

    /**
     * [usable] is false for lost / stop-level / culled vehicles: their record is dropped and the
     * trend is null. A stopped vehicle (speed 0) keeps its trend without sampling it.
     */
    fun trendFor(id: String, pos: LatLng?, ref: LatLng?, usable: Boolean, speedKmh: Double?, nowMs: Long): Trend? {
        if (!usable || pos == null || ref == null) {
            records.remove(id)
            return null
        }
        val record = records.getOrPut(id) { Record() }
        val last = record.samples.lastOrNull()
        if (last != null && nowMs - last.t < TREND_SAMPLE_GAP_MS) return record.trend
        record.samples = ArrayList(record.samples.filter { nowMs - it.t <= TREND_WINDOW_MS })
        record.samples += TrendSample(nowMs, pos)
        if (speedKmh == 0.0) return record.trend
        val next = decision(record.samples, TrendSample(nowMs, pos), ref, record.trend, record.decisiveAt.takeIf { it != NEVER })
        if (next.trend != record.trend && nowMs - record.changedAt >= TREND_CHANGE_MS) {
            record.trend = next.trend
            record.changedAt = nowMs
        }
        if (next.decisive && next.trend == record.trend) record.decisiveAt = nowMs
        return record.trend
    }

    /** Forget vehicles that are not in [ids] any more. */
    fun retain(ids: Set<String>) {
        records.keys.retainAll(ids)
    }

    fun reset() = records.clear()
}

/** Web `fmtDist`: under 1 km rounded to 10 m (at least 10), else one decimal km. */
internal fun aroundDist(m: Double): String =
    if (m < 1000) "${max(10, (m / 10).roundToInt() * 10)}m" else "${(m / 100).roundToInt() / 10.0}km"

/** Web `aroundState`: big distance and the state text of a row. */
internal fun aroundState(v: VehicleUi, mine: Boolean, trend: Trend?, me: LatLng?, fr: Freshness): Pair<String, String> {
    val pos = if (v.lat != null && v.lng != null) LatLng(v.lat, v.lng) else null
    val fromMe = if (me != null && pos != null) distanceM(me, pos) else null
    val dm = fromMe ?: v.distM?.toDouble()
    val text = when {
        fr == Freshness.Lost -> "위치 확인 중"
        v.speedKmh == 0.0 -> "정차"
        trend == Trend.Toward -> "다가오는 중"
        trend == Trend.Away -> "멀어지는 중"
        !mine && fromMe == null && v.distM != null -> "지도 중심에서"
        else -> ""
    }
    return (dm?.let(::aroundDist) ?: "") to text
}

/** Row title: dirLabel, else "{dstBsNm} 방향", else "방면 확인 중". */
internal fun aroundTitle(v: VehicleUi): String =
    v.dirLabel?.takeIf { it.isNotEmpty() } ?: v.dstBsNm?.takeIf { it.isNotEmpty() }?.let { "$it 방향" } ?: "방면 확인 중"

private fun speedText(s: Double) = if (s == s.toLong().toDouble()) s.toLong().toString() else s.toString()

private fun typeLabel(low: Boolean?) = when (low) { true -> "저상"; false -> "일반"; null -> "" }

private fun modelLabel(model: String?, year: Int?): String {
    val y = if (year != null && year in 1900..2099) (year % 100).toString().padStart(2, '0') + "년식" else ""
    return listOf(y, model?.trim().orEmpty()).filter { it.isNotEmpty() }.joinToString(" · ")
}

/** Web `vehicleMeta`: 저상 (or the type/model details with the vehType layer), plate, "다음 …", speed. */
internal fun aroundMeta(v: VehicleUi, layers: MapLayers): List<String> {
    val out = ArrayList<String>()
    if (layers.vehType) {
        typeLabel(v.lowFloor).takeIf { it.isNotEmpty() }?.let(out::add)
        modelLabel(v.model, v.modelYear).takeIf { it.isNotEmpty() }?.let(out::add)
    } else if (v.lowFloor == true) out += "저상"
    if (layers.showVno) v.plate.takeIf { it.isNotEmpty() }?.let(out::add)
    if (layers.showNextStop) v.dstBsNm?.takeIf { it.isNotEmpty() }?.let { out += "다음 $it" }
    if (layers.showSpeed) v.speedKmh?.takeIf { it > 0 }?.let { out += speedText(it) + "km/h" }
    return out
}

/** Direction text of a collapsed card: dirLabel or "{dstBsNm} 방향", empty when unknown. */
fun aroundCardDir(v: VehicleUi): String =
    v.dirLabel?.takeIf { it.isNotEmpty() } ?: v.dstBsNm?.takeIf { it.isNotEmpty() }?.let { "$it 방향" } ?: ""

/** Bottom text of a collapsed card: "다음 {dstBsNm} · " or "{plate} · ". */
fun aroundCardSub(v: VehicleUi): String =
    (v.dstBsNm?.takeIf { it.isNotEmpty() }?.let { "다음 $it" } ?: v.plate) + " · "

