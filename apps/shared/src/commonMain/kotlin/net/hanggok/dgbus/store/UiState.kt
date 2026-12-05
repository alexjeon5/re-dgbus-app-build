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
import net.hanggok.dgbus.model.LatLng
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
    /** Full plate (`vhcNo`), for the map label fallback. */
    val vhcNo: String? = null,
    /** `gpsTm` "HHMMSS" KST of the newest fix, null when unknown. */
    val gpsTm: String? = null,
    /** Name of the stop the bus runs toward (newest chunk `dstBsNm`). */
    val dstBsNm: String? = null,
    /** 1 m vertices per chunk, oldest first; feeds the motion engine. */
    val chunks: List<TrackChunk> = emptyList(),
    /** Stop-level fix position (basis == StopLevel). */
    val stopPos: LatLng? = null,
)

/** Age class of a vehicle fix (web `freshness`). */
enum class Freshness { Live, Delayed, Lost, StopLevel }

/** One chunk of the precise track: 1 m spaced vertices. */
data class TrackChunk(val posNo: Int, val speedKmh: Double?, val points: List<LatLng>)

/** A stop of the catalog as the map needs it. */
data class CatalogStopUi(val bsId: String, val name: String, val lat: Double, val lng: Double)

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
    val aroundSource: AroundSource = AroundSource.None,
    /** Status line under the list title ("찾는 중", "주변 버스 조회 실패: …", ...). */
    val aroundMessage: String = "",
    /** "내 주변" / "이 지역" + count "N대". */
    val title: String = "",
    val rows: List<AroundRowUi> = emptyList(),
    /** Me mode paused because the user panned away. */
    val paused: Boolean = false,
    val clamped: Boolean = false,
    val clampedRadiusKm: Double? = null,
    val favoriteCards: List<StopCardUi> = emptyList(),
    val nearChips: List<NearbyStopUi> = emptyList(),
    val selectedNearBsId: String? = null,
    /** `usage.level == "warn"`: "오늘 조회량 증가로 갱신 지연". */
    val budgetWarn: Boolean = false,
)

enum class AroundSource { None, Me, Map }

enum class Trend { Toward, Away }

/** One row of the around list. */
data class AroundRowUi(
    val vehicle: VehicleUi,
    val trend: Trend?,
    /** "120m", "1.2km". */
    val distText: String,
    /** "정차", "다가오는 중", "멀어지는 중", "지도 중심에서", "위치 확인 중". */
    val stateText: String,
    /** dirLabel or "{dstBsNm} 방향" / "방면 확인 중". */
    val title: String,
    val meta: List<String>,
)

/** A favourite stop card on the home screen: arrivals polled by the store. */
data class StopCardUi(
    val favoriteId: String,
    val bsId: String,
    val title: String,
    /** Route filter text or "전체 노선". */
    val subtitle: String,
    val arrivals: List<ArrivalUi>,
    val loading: Boolean,
    val error: String?,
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
    /** Official lines by direction key, one list of points per part (not smoothed; see [smoothPath]). */
    val lines: Map<String, List<List<LatLng>>> = emptyMap(),
    /** "A ↔ B", "A 왕복", "A 순환" or the type label. */
    val subtitle: String = "",
    /** Official type label (`TYPE_BY_TCD`). */
    val typeLabel: String = "",
    val circular: Boolean = false,
    /** "실시간 · 3초 전", "공식 대체 위치", "연결 오류"... */
    val statusText: String = "",
    /** The status is older than 10 s (grey). */
    val statusStale: Boolean = false,
    val rows: List<RouteListRowUi> = emptyList(),
    /** Active direction ("0"/"1"); null until known. */
    val dir: String? = null,
    val dirTabs: List<DirTabUi> = emptyList(),
    val serviceLine: String = "",
    /** Per-section lines ("구역 · 첫차 05:30 · 막차 22:10") the service line expands to; empty unless there is more than one section. */
    val serviceRows: List<String> = emptyList(),
    val closedLine: String = "",
    val repNote: String = "",
    val nearPin: NearPinUi? = null,
    val gapStrip: GapStripUi? = null,
    val follow: FollowBarUi? = null,
    /** true = "전체 노선" (all branches). */
    val branchAll: Boolean = true,
    /** routeId of the branch the list shows, null with [branchAll]. */
    val listBranchId: String? = null,
)

/** One row of the route stop/bus list. */
sealed interface RouteListRowUi {
    data class Stop(val stop: RouteStopUi, val passed: Boolean, val nearMe: Boolean, val rideTarget: Boolean, val distText: String?) : RouteListRowUi
    data class Bus(val vehicle: VehicleUi, val followed: Boolean, val passedBehind: Boolean, val meta: List<String>, val toMeText: String?) : RouteListRowUi
    data class ForkHead(val key: String, val open: Boolean, val label: String, val busCount: Int) : RouteListRowUi
    data class ForkBranch(val label: String) : RouteListRowUi
}

/** Direction tab: title "{shortStop(dest)} 방면", count "N대". */
data class DirTabUi(val dir: String, val title: String, val count: Int)

/** "내 근처 정류장" pin block of the route screen. */
data class NearPinUi(val label: String, val stopName: String, val meta: String, val eta: String, val pre: Boolean, val bsId: String)

/** Dispatch-gap strip (layer `strip`): positions 0..1 along the direction. */
data class GapStripUi(val startName: String, val endName: String, val busFractions: List<Double>, val meFraction: Double?)

/** Follow bar texts, same wording as the web. */
data class FollowBarUi(
    val routeNo: String,
    val title: String,
    val status: String,
    val stale: Boolean,
    val detail: String,
    val toMe: String?,
    val vehLine: String?,
    val canRide: Boolean,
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
    /** Direction of the row (web `moveDir`), so the route screen opens in it; null when the server sent none. */
    val moveDir: String? = null,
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
    val wincId: String? = null,
    /** Same-name stop on the other side of the road (unique match within 300 m), else null. */
    val opposite: CatalogStopUi? = null,
    val currentBlock: CurRouteBlockUi? = null,
    val groups: List<ArrivalGroupUi> = emptyList(),
    /** "빠른 순 · N개 노선" / "정차 노선". */
    val listLabel: String = "",
    /** Footer lines: "HH:MM:SS 기준", error text, "노선 정보 준비 중". */
    val footer: List<String> = emptyList(),
    val refreshing: Boolean = false,
)

/** Current-route block of the stop screen (opened from a route). */
data class CurRouteBlockUi(
    val title: String,
    val buses: List<BusLineUi>,
    val trackIndex: Int?,
    val trackLength: Int,
    /** Vehicle id of the first arrival's bus when it is on the route map ("이 버스 따라가기"), else null. */
    val followVehicleId: String? = null,
    /** Direction to switch to for "반대 방향"; null on a circular route (no button). */
    val reverseDir: String? = null,
)

/** One bus line of an arrival row: "{N정거장 전/곧 도착} {bus-at stop · 저상 · note}". */
data class BusLineUi(val gapText: String, val text: String, val lowFloor: Boolean?, val vehicleNo: String?)

/** One time column ("이번 차"/"다음 차"): big text plus the gap text above it. */
data class TimeCellUi(val gapText: String, val text: String, val estimated: Boolean, val preDeparture: Boolean, val departClock: String? = null)

data class ArrivalRowUi(
    val routeId: String?, val moveDir: String?, val label: String,
    val front: BusLineUi?, val rear: BusLineUi?, val t1: TimeCellUi, val t2: TimeCellUi,
    val ended: Boolean, val closed: Boolean,
)

data class ArrivalGroupUi(
    val routeNo: String, val routeTCd: String?, val express: Boolean,
    val head: ArrivalRowUi, val children: List<ArrivalRowUi>, val open: Boolean,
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
    val wincId: String? = null,
    /** Stops: "번호 {wincId} · 경유 {routes}" source. */
    val routesText: String? = null,
    /** Short branch text of a route hit (`routeNm` parentheses). */
    val branchLabel: String = "",
    val roundTrip: Boolean = false,
    val startName: String? = null,
    val endName: String? = null,
    /** Official type label ("직행", "경산"...). */
    val typeLabel: String = "",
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
        speedKmh = speed ?: chunks.lastOrNull { it.speed != null }?.speed,
        distM = distM,
        approaching = approaching,
        inRadius = inRadius,
        moveDir = moveDir,
        seq = stopSeq,
        seqKind = kind,
        vhcNo = vhcNo,
        gpsTm = gpsTm ?: chunks.lastOrNull { it.gpsTm != null }?.gpsTm,
        dstBsNm = chunks.lastOrNull { !it.dstBsNm.isNullOrBlank() }?.dstBsNm,
        chunks = chunks.map { TrackChunk(it.posNo, it.speed, it.v) },
        stopPos = stopPos,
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
        moveDir = moveDir,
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
                } catch (e: Exception) { recordSwiftSafeError(e)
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
