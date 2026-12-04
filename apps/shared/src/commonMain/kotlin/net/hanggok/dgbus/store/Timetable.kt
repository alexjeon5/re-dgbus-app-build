package net.hanggok.dgbus.store

import kotlin.time.Clock
import net.hanggok.dgbus.api.DgbusApi
import net.hanggok.dgbus.model.StopArrival

/** Departure state of a stop screen with no arrivals (web `timetable.js departureState`). */
sealed interface DepartureState {
    data class Upcoming(val firstClock: String) : DepartureState
    data class Ended(val lastClock: String?, val text: String) : DepartureState
    data class Closed(val dayText: String) : DepartureState
    data object None : DepartureState
}

data class RouteToday(val service: Boolean, val reason: String?, val text: String)

class TimetableRepository(private val api: DgbusApi, private val clock: Clock = Clock.System) {
    suspend fun state(routeNo: String, routeId: String, dir: String): DepartureState = DepartureState.None
    fun peek(routeNo: String, routeId: String, dir: String, afterMs: Long): String? = null
    fun lastBusTag(routeNo: String, routeId: String, dir: String): String = ""
    fun today(routeNo: String): RouteToday? = null
}

/** A bus candidate for the grouped arrival row (front/rear bus). */
data class GroupCandidate(val arrival: StopArrival, val rank: Int)

/** Stop arrival helpers, ports of the helpers of `stop-card.js`. STUB. */
object Arrivals {
    fun isServiceEnded(a: StopArrival, nowMs: Long): Boolean = false
    fun isPreDeparture(a: StopArrival, nowMs: Long): Boolean = false
    fun departClock(a: StopArrival, nowMs: Long): String = ""
    fun etaText(a: StopArrival, nowMs: Long): String = ""
    fun groupBuses(arrivals: List<StopArrival>, nowMs: Long): List<GroupCandidate> = emptyList()
}
