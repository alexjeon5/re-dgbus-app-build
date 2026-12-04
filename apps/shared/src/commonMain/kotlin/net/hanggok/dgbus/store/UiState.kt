package net.hanggok.dgbus.store

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import net.hanggok.dgbus.LiveFeed
import net.hanggok.dgbus.LiveSubscription
import net.hanggok.dgbus.LiveTarget
import net.hanggok.dgbus.Region
import net.hanggok.dgbus.model.RouteStop
import net.hanggok.dgbus.model.StopArrival
import net.hanggok.dgbus.model.Vehicle

/*
 * View data of the screen stores. Everything here is already formatted and region-tagged so the
 * UIs only lay it out. Region always comes from the server (`co`, or `src` on stop arrivals),
 * never from the shape of a route number (CLAUDE.md, region-first rule).
 */

/** `mode` of a live response. [Partial] and [Unknown] cover values outside the v1 enum. */
enum class LiveMode {
    Precise, Fallback, Stop, Partial, Starting, Error, Zoom, Unknown;

    companion object {
        fun of(raw: String?): LiveMode = when (raw) {
            "precise" -> Precise
            "fallback" -> Fallback
            "stop" -> Stop
            "partial" -> Partial
            "starting" -> Starting
            "error" -> Error
            "zoom" -> Zoom
            else -> Unknown
        }
    }
}

/**
 * How trustworthy a vehicle position is (CLAUDE.md rule 3: an estimate is never shown as an
 * official value). [Precise] is a GPS fix from the live feed; [StopLevel] is the last passed stop.
 */
enum class PositionBasis { Precise, StopLevel }

/** Status of one branch (one routeId) of a grouped route response. */
data class BranchUi(
    val routeId: String,
    val mode: LiveMode,
    val message: String,
    /** Official route type of this branch (route search), null until looked up. Pass it to `selectBranch`. */
    val routeTCd: String? = null,
    /** Short direction text from `routeNm` ("덕곡방면(서촌로경유-상행)"), "" when unknown. */
    val label: String = "",
    val express: Boolean = false,
)

/** One vehicle on a map or in a list. */
data class VehicleUi(
    val id: String,
    /** Short plate (4 digits) when known, else the full plate. */
    val plate: String,
    val routeId: String?,
    val routeNo: String,
    val routeTCd: String?,
    /** Direction label from the server ("상행"...), null when absent. */
    val dirLabel: String?,
    val region: Region,
    val express: Boolean,
    /** null = unknown. */
    val lowFloor: Boolean?,
    val model: String?,
    val modelYear: Int?,
    /** null when the vehicle has no known position yet. */
    val lat: Double?,
    val lng: Double?,
    val heading: Double?,
    val basis: PositionBasis,
    val speedKmh: Double?,
    /** Meters from the requested center (home screen). */
    val distM: Int?,
    /** Nearby only: getting closer (true), moving away (false), unknown (null). */
    val approaching: Boolean?,
    /** Nearby only: false = outside the radius, listed as an approaching bus. */
    val inRadius: Boolean?,
    /** `moveDir` of the server ("0"/"1"): key into [RouteUiState.stops]. Null when absent. */
    val moveDir: String? = null,
    /** Stop sequence number in this vehicle's own branch (routeId); see [seqKind]. */
    val seq: Int? = null,
    val seqKind: SeqKind? = null,
    /** bsId of the stop [seq] points to, resolved in this vehicle's own branch (route screen only). */
    val stopBsId: String? = null,
)

/** Whether a vehicle stands at a stop (`At`, stop-level fix) or runs toward it (`Next`, precise fix). */
enum class SeqKind { At, Next }

/** A catalog stop near the user (Home list). */
data class NearbyStopUi(
    val bsId: String,
    val name: String,
    val lat: Double,
    val lng: Double,
    val distM: Int,
    /** "120m", "1.2km". */
    val distText: String,
)

enum class HomeSource { None, Nearby, Area }

data class HomeUiState(
    val source: HomeSource = HomeSource.None,
    val mode: LiveMode = LiveMode.Starting,
    val message: String = "",
    /** The server asks for a closer map (area `zoom` mode); [vehicles] is empty then. */
    val zoom: Boolean = false,
    val refreshing: Boolean = false,
    /** Search radius in meters the server used. */
    val radius: Int? = null,
    /** Sorted by distance, nearest first. */
    val vehicles: List<VehicleUi> = emptyList(),
    val updatedAt: Double? = null,
    /** Catalog stops within max(100, 300) m of the last GPS fix, nearest first, at most 6. Empty without a fix or catalog. */
    val nearbyStops: List<NearbyStopUi> = emptyList(),
)

/** A stop of the route, for the stop list. */
data class RouteStopUi(
    val bsId: String?,
    val name: String,
    val seq: Int,
    val lat: Double,
    val lng: Double,
    /** Behind the followed vehicle (see [RouteStore.follow]) in its direction: dim it. */
    val passed: Boolean = false,
    /** A vehicle of this direction is standing at this stop (seqKind At). */
    val vehicleHere: Boolean = false,
    /** A vehicle of this direction runs toward this stop (seqKind Next, the stop before it). */
    val vehicleNext: Boolean = false,
    /** Ids of the vehicles counted in [vehicleHere]. */
    val hereIds: List<String> = emptyList(),
    /** Ids of the vehicles counted in [vehicleNext]. */
    val nextIds: List<String> = emptyList(),
)

data class RouteUiState(
    val routeId: String,
    /** The branch selected with `selectBranch` (null = all branches). */
    val routeTCd: String? = null,
    val mode: LiveMode = LiveMode.Starting,
    val message: String = "",
    val branches: List<BranchUi> = emptyList(),
    val vehicles: List<VehicleUi> = emptyList(),
    /** Stops by direction key ("0", "1"); empty until `routeInfo` arrived. */
    val stops: Map<String, List<RouteStopUi>> = emptyMap(),
    /** `routeInfo` failed (the live part still works). */
    val infoError: String? = null,
    val updatedAt: Double? = null,
    /** Route number: from the hint given to `routeStore(routeId, routeNo)`, else from the first vehicle; "" until known. */
    val routeNo: String = "",
    val express: Boolean = false,
    /** From the vehicles' `co`, else from the official `routeTCd` of the branches; Unknown if neither. */
    val region: Region = Region.Unknown,
    /** Vehicle chosen with `RouteStore.follow`; null = none. */
    val followedId: String? = null,
)

/** One arrival row of a stop. */
data class ArrivalUi(
    val routeId: String?,
    /** Route number as the server sent it ("401", "급행1"). */
    val routeLabel: String,
    /** Direction/destination text the server composed, null when absent. */
    val direction: String?,
    /** Yeongcheon BIS rows are tagged `yc`; other rows carry no region (Unknown). */
    val region: Region,
    val express: Boolean,
    val lowFloor: Boolean?,
    /** Big text: "곧 도착", "3분", "14:34 출발", "운행종료"... */
    val etaText: String,
    /** "3정거장 전", "기점 출발 전" or empty. */
    val stopsLeftText: String,
    val minutes: Int?,
    val stopsLeft: Int?,
    /** The value comes from a stop-position estimate, not an official arrival. */
    val estimated: Boolean,
    val serviceEnded: Boolean,
    val preDeparture: Boolean,
)

data class StopUiState(
    val bsId: String,
    /** Resolved from the stop catalog; null until known. */
    val name: String? = null,
    val arrivals: List<ArrivalUi> = emptyList(),
    val arrivalError: String? = null,
    val loaded: Boolean = false,
    val updatedAt: Double? = null,
    /** Position of the stop for the small map; null until the lookup found it. */
    val lat: Double? = null,
    val lng: Double? = null,
)

enum class SearchKind { Route, Stop }

data class SearchHit(
    val kind: SearchKind,
    /** routeId or bsId. */
    val id: String,
    val title: String,
    val subtitle: String?,
    val routeTCd: String?,
    val express: Boolean,
    /** Routes: derived from the official `routeTCd` (G/91 Gyeongsan, Y/93 Yeongcheon, 1-4/6/7 Daegu), else Unknown. Stops: Unknown. */
    val region: Region,
    /** Stops only: tap centers the map here. */
    val lat: Double? = null,
    val lng: Double? = null,
)

data class SearchUiState(
    val query: String = "",
    val searching: Boolean = false,
    val routes: List<SearchHit> = emptyList(),
    val stops: List<SearchHit> = emptyList(),
    val error: String? = null,
)

// ---------------------------------------------------------------------------------------------
// mapping helpers
// ---------------------------------------------------------------------------------------------

/** Express / direct routes: `routeTCd` 1 or 7 (CLAUDE.md EXPRESS_TCDS). */
internal fun isExpressCode(routeTCd: String?): Boolean = routeTCd == "1" || routeTCd == "7"

/** Route-number prefix the web also treats as express (급행/직행) when the code is missing. */
private fun expressByName(routeNo: String?): Boolean {
    val n = routeNo?.trim() ?: return false
    return n.startsWith("급") || n.startsWith("직행")
}

/**
 * Express by the official `routeTCd` (1 or 7); [hintTCd] is the type of the route the store asked
 * for when the vehicle item carries none. The number prefix is only the last resort.
 */
internal fun Vehicle.isExpress(hintTCd: String? = null): Boolean {
    val code = routeTCd ?: hintTCd
    return if (code != null) isExpressCode(code) else expressByName(routeNo)
}

/** Region of an official `routeTCd` (never of a route number): G/91 Gyeongsan, Y/93 Yeongcheon, Daegu types 1-4/6/7; others (Chilgok C/92...) Unknown. */
internal fun regionOfRouteTCd(routeTCd: String?): Region = when (routeTCd) {
    "G", "91" -> Region.Gyeongsan
    "Y", "93" -> Region.Yeongcheon
    "1", "2", "3", "4", "6", "7" -> Region.Daegu
    else -> Region.Unknown
}

internal fun Vehicle.toUi(hintTCd: String? = null): VehicleUi {
    val fix = chunks.lastOrNull { it.v.isNotEmpty() }?.v?.last()
    val pos = fix ?: stopPos
    // Same rule as the web tracker: a precise chunk names the NEXT stop (dstBsSeq); a stop-level fix stands AT `seq`.
    val nextSeq = chunks.lastOrNull { it.dstBsSeq != null }?.dstBsSeq
    val kind: SeqKind?
    val stopSeq: Int?
    if (fix != null) {
        stopSeq = nextSeq ?: seq
        kind = if (stopSeq != null) SeqKind.Next else null
    } else {
        stopSeq = seq
        kind = if (seq != null) SeqKind.At else null
    }
    return VehicleUi(
        id = id,
        plate = vhcNo2?.takeIf { it.isNotBlank() } ?: vhcNo.orEmpty(),
        routeId = routeId,
        routeNo = routeNo.orEmpty(),
        routeTCd = routeTCd ?: hintTCd,
        dirLabel = dirLabel,
        region = region,
        express = isExpress(hintTCd),
        lowFloor = lowFloor,
        model = model,
        modelYear = modelYear,
        lat = pos?.lat,
        lng = pos?.lng,
        heading = heading,
        basis = if (fix != null) PositionBasis.Precise else PositionBasis.StopLevel,
        speedKmh = speed,
        distM = distM,
        approaching = approaching,
        inRadius = inRadius,
        moveDir = moveDir,
        seq = stopSeq,
        seqKind = kind,
    )
}

internal fun RouteStop.toUi() = RouteStopUi(bsId, bsNm.orEmpty(), seq, lat, lng)

// --- stop arrivals (same wording as the web, public/js/stop-card.js) ---

private const val NIGHT_START = 40
private const val NIGHT_END = 5 * 60 + 20
private const val NIGHT_FAR_SEC = 7200
private const val DEPART_CLOCK_SEC = 1800
private val CLOCK = Regex("""(\d{1,2}:\d{2})""")
private val PRE_DEPARTURE = Regex("""기점|출발\s*예정""")

/**
 * Formats one arrival. [routeTCd] is the type of the matching `stop_info.routes[]` entry (arrivals carry none). [minuteOfDayKst] (0..1439) is only used for the "no more buses tonight"
 * heuristic of the web; pass null to skip it.
 */
internal fun StopArrival.toUi(routeTCd: String? = null, minuteOfDayKst: Int? = null): ArrivalUi {
    val gap = bsGap
    val ended = bsNm == "운행종료" || arrState == "운행종료" ||
        (minuteOfDayKst != null && minuteOfDayKst in NIGHT_START until NIGHT_END &&
            !(gap != null && gap > 0) && (arrTime == null || arrTime >= NIGHT_FAR_SEC))
    val pre = !ended && !(gap != null && gap > 0) && PRE_DEPARTURE.containsMatchIn(arrState.orEmpty())
    val clock = if (pre) CLOCK.find(bsNm.orEmpty())?.value else null
    val sec = arrTime
    val eta = when {
        ended -> "운행종료"
        pre && sec != null -> when {
            sec >= DEPART_CLOCK_SEC && clock != null -> "$clock 출발"
            sec < 60 -> "곧 출발"
            else -> "${(sec + 59) / 60}분 후 출발"
        }
        arrState == "전" || arrState == "도착" || (sec != null && sec < 60) -> "곧 도착"
        sec != null -> "${(sec + 59) / 60}분"
        else -> arrState?.takeIf { it.isNotBlank() } ?: "—"
    }
    val left = when {
        ended -> ""
        gap != null && gap > 0 -> "${gap}정거장 전"
        pre -> "기점 출발 전"
        else -> ""
    }
    return ArrivalUi(
        routeId = routeId,
        routeLabel = routeNo.orEmpty(),
        direction = label,
        region = if (src == "yc") Region.Yeongcheon else Region.Unknown,
        express = if (routeTCd != null) isExpressCode(routeTCd) else expressByName(routeNo),
        lowFloor = lowFloor,
        etaText = eta,
        stopsLeftText = left,
        minutes = if (ended || sec == null) null else (sec + 59) / 60,
        stopsLeft = gap?.takeIf { it > 0 },
        estimated = estimated == true,
        serviceEnded = ended,
        preDeparture = pre,
    )
}

// ---------------------------------------------------------------------------------------------
// live subscription lifecycle shared by the stores
// ---------------------------------------------------------------------------------------------

/**
 * Owns one [LiveSubscription] of a store. The store describes what it wants through [wanted]
 * (a target while it is started, null while stopped) and calls [sync] after every change; the
 * binding opens, moves or closes the subscription to match.
 *
 * Thread-safe: [sync] may be called from any thread. Calls are serialized without a lock: the
 * caller that finds the binding idle becomes the owner and reconciles until no other call
 * arrived meanwhile, so the result always matches the latest [wanted] and two racing starts
 * open exactly one subscription. A call that loses the race returns before the owner is done.
 *
 * With [reopenOnKindChange] a target of another kind (Nearby to Area) closes the subscription
 * and opens a new one, so views of the old kind that are still in flight are never delivered.
 *
 * An update that [onUpdate] cannot handle goes to [onBadUpdate] and the collection continues.
 */
internal class LiveBinding(
    private val feed: LiveFeed,
    private val scope: CoroutineScope,
    private val reopenOnKindChange: Boolean = false,
    private val wanted: () -> LiveTarget?,
    private val onUpdate: (JsonObject) -> Unit,
    private val onBadUpdate: (Exception) -> Unit,
) {
    // Only touched by the current owner of [gate]; the gate's atomic operations order the hand-over.
    private var sub: LiveSubscription? = null
    private var job: Job? = null
    private var opened: LiveTarget? = null

    private val serial = Serialized(::reconcile)

    fun sync() = serial.run()

    private fun reconcile() {
        val want = wanted()
        val current = sub
        when {
            want == null -> close()
            current == null -> open(want)
            want == opened -> Unit
            reopenOnKindChange && want::class != opened!!::class -> {
                close()
                open(want)
            }
            else -> {
                current.replace(want)
                opened = want
            }
        }
    }

    private fun open(target: LiveTarget) {
        val s = feed.open(target)
        sub = s
        opened = target
        job = scope.launch {
            s.updates.collect {
                try {
                    onUpdate(it)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    onBadUpdate(e)
                }
            }
        }
    }

    private fun close() {
        job?.cancel()
        job = null
        sub?.close()
        sub = null
        opened = null
    }
}
