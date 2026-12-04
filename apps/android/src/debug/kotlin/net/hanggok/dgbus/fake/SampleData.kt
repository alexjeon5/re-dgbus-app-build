// Stand-in sample dataset for the fake :shared implementation (package net.hanggok.dgbus).
// Region is stored explicitly on every route/vehicle/arrival — never inferred from route number.
package net.hanggok.dgbus

import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

object SampleData {
    const val CENTER_LAT = 35.8714
    const val CENTER_LNG = 128.6014

    data class StopInfo(val bsId: String, val name: String, val lat: Double, val lng: Double, val stopNo: String, val routesNote: String)

    data class RouteSpec(
        val routeId: String, val routeNo: String, val region: Region, val express: Boolean,
        val forwardHeadsign: String, val reverseHeadsign: String, val stopIds: List<String>,
        val branches: List<BranchChip>, val vehicles: List<VehicleView>,
    )

    val stops: List<StopInfo> = listOf(
        // Daegu center stops (>=6 nearby around 35.8714, 128.6014)
        StopInfo("7001002", "중앙로역", 35.8714, 128.6014, "01-104", "649, 급행1, 410, 100"),
        StopInfo("7001006", "동성로", 35.8732, 128.6002, "01-108", "649, 410, 809"),
        StopInfo("7001008", "국채보상운동기념공원", 35.8704, 128.6048, "01-112", "급행1, 100, 55"),
        StopInfo("7001004", "2.28기념중앙공원", 35.8701, 128.5978, "01-106", "649, 410, 809"),
        StopInfo("7001003", "약령시입구", 35.8686, 128.5955, "01-102", "649, 410"),
        StopInfo("7001005", "대구역", 35.8760, 128.5966, "01-115", "649, 급행1, 555"),
        StopInfo("7001009", "경대병원역", 35.8662, 128.6062, "01-120", "100, 809, 55"),
        StopInfo("7001001", "반월당역(1번출구)", 35.8660, 128.5936, "01-101", "649, 급행1, 직행1, 410"),
        // South & north corridor stops for route 649
        StopInfo("7001010", "수성못오거리", 35.8295, 128.6172, "02-201", "649, 410"),
        StopInfo("7001011", "들안길삼거리", 35.8362, 128.6148, "02-204", "649"),
        StopInfo("7001012", "황금네거리", 35.8435, 128.6120, "02-208", "649, 809"),
        StopInfo("7001013", "대구은행역", 35.8510, 128.6085, "02-212", "649, 100"),
        StopInfo("7001014", "건들바위역", 35.8582, 128.6052, "01-215", "649, 410"),
        StopInfo("7001007", "봉산육거리", 35.8632, 128.5992, "01-218", "649, 410"),
        StopInfo("7001015", "칠성시장", 35.8798, 128.6020, "03-301", "649, 급행1"),
        StopInfo("7001016", "복현오거리", 35.8965, 128.6130, "03-310", "649"),
        StopInfo("7001017", "태전역", 35.9240, 128.5580, "03-325", "649"),
        StopInfo("7001018", "칠곡경대병원역", 35.9550, 128.5635, "03-340", "649"),
        // East / Gyeongsan / Yeongcheon stops
        StopInfo("7001020", "동대구역", 35.8778, 128.6285, "04-401", "급행1, 직행1, 55, 555"),
        StopInfo("7001021", "아양교역", 35.8860, 128.6470, "04-410", "급행1"),
        StopInfo("7001022", "동화사", 35.9780, 128.7040, "04-440", "급행1"),
        StopInfo("7001023", "범어역", 35.8589, 128.6262, "02-420", "100, 809"),
        StopInfo("7001024", "영남대", 35.8362, 128.7535, "11-101", "100, 809"),
        StopInfo("7001025", "경산시장", 35.8225, 128.7385, "11-110", "809"),
        StopInfo("7001026", "안심역", 35.8712, 128.7332, "04-460", "직행1, 55, 555"),
        StopInfo("7001027", "하양역", 35.9125, 128.8180, "11-205", "직행1, 55, 555"),
        StopInfo("7001028", "영천터미널", 35.9685, 128.9360, "12-101", "직행1, 55, 555"),
        StopInfo("7001029", "앞산공원", 35.8280, 128.5840, "05-501", "410"),
    )

    val stopsById: Map<String, StopInfo> = stops.associateBy { it.bsId }

    private fun defaultBranches() = listOf(
        BranchChip(null, "전체", true),
        BranchChip("0", "기점→종점", false),
        BranchChip("1", "종점→기점", false),
    )

    val routes: List<RouteSpec> = listOf(
        RouteSpec(
            "649", "649", Region.Daegu, false, "칠곡경대병원역 방면", "수성못오거리 방면",
            listOf(
                "7001010", "7001011", "7001012", "7001013", "7001014", "7001007",
                "7001001", "7001003", "7001004", "7001002", "7001006", "7001005",
                "7001015", "7001016", "7001017", "7001018",
            ),
            defaultBranches(),
            listOf(
                VehicleView("v-649-1", "649", "649", Region.Daegu, false, true, 35.8510, 128.6085, 345f, "대구70자 1649", 3),
                VehicleView("v-649-2", "649", "649", Region.Daegu, false, true, 35.8701, 128.5978, 25f, "대구70자 2649", 8),
                VehicleView("v-649-3", "649", "649", Region.Daegu, false, false, 35.8798, 128.6020, 15f, "대구70자 3649", 12),
            ),
        ),
        RouteSpec(
            "급행1", "급행1", Region.Daegu, true, "동화사 방면", "반월당역 방면",
            listOf("7001001", "7001002", "7001008", "7001005", "7001015", "7001020", "7001021", "7001022"),
            defaultBranches(),
            listOf(
                VehicleView("v-exp1-1", "급행1", "급행1", Region.Daegu, true, false, 35.8692, 128.5985, 55f, "대구70자 7101", 1),
                VehicleView("v-exp1-2", "급행1", "급행1", Region.Daegu, true, null, 35.8755, 128.6050, 70f, "대구70자 7102", 4),
            ),
        ),
        RouteSpec(
            "직행1", "직행1", Region.Yeongcheon, true, "영천터미널 방면", "반월당역 방면",
            listOf("7001001", "7001002", "7001020", "7001026", "7001027", "7001028"),
            defaultBranches(),
            listOf(VehicleView("v-dir1-1", "직행1", "직행1", Region.Yeongcheon, true, false, 35.8718, 128.6062, 82f, "경북70자 9011", 1)),
        ),
        RouteSpec(
            "410", "410", Region.Daegu, false, "앞산공원 방면", "동성로 방면",
            listOf("7001006", "7001002", "7001004", "7001003", "7001001", "7001007", "7001014", "7001029"),
            defaultBranches(),
            listOf(
                VehicleView("v-410-1", "410", "410", Region.Daegu, false, true, 35.8722, 128.6008, 210f, "대구70자 4101", 1),
                VehicleView("v-410-2", "410", "410", Region.Daegu, false, false, 35.8654, 128.5960, 195f, "대구70자 4108", 4),
            ),
        ),
        RouteSpec(
            "100", "100", Region.Gyeongsan, false, "영남대 방면", "중앙로역 방면",
            listOf("7001002", "7001008", "7001009", "7001013", "7001023", "7001024"),
            defaultBranches(),
            listOf(
                VehicleView("v-gs100-1", "100", "100", Region.Gyeongsan, false, true, 35.8706, 128.6038, 118f, "경북70자 5100", 1),
                VehicleView("v-gs100-2", "100", "100", Region.Gyeongsan, false, false, 35.8658, 128.6075, 132f, "경북70자 5104", 2),
            ),
        ),
        RouteSpec(
            "809", "809", Region.Gyeongsan, false, "경산시장 방면", "동성로 방면",
            listOf("7001006", "7001004", "7001009", "7001023", "7001024", "7001025"),
            defaultBranches(),
            listOf(
                VehicleView("v-gs809-1", "809", "809", Region.Gyeongsan, false, true, 35.8685, 128.6025, 140f, "경북70자 5809", 1),
                VehicleView("v-gs809-2", "809", "809", Region.Gyeongsan, false, null, 35.8620, 128.6110, 125f, "경북70자 5812", 2),
            ),
        ),
        RouteSpec(
            "55", "55", Region.Yeongcheon, false, "영천터미널 방면", "경대병원역 방면",
            listOf("7001009", "7001008", "7001020", "7001026", "7001027", "7001028"),
            defaultBranches(),
            listOf(VehicleView("v-yc55-1", "55", "55", Region.Yeongcheon, false, true, 35.8710, 128.6080, 75f, "경북70자 6055", 1)),
        ),
        RouteSpec(
            "555", "555", Region.Yeongcheon, false, "하양·영천 방면", "대구역 방면",
            listOf("7001005", "7001020", "7001026", "7001027", "7001028"),
            defaultBranches(),
            listOf(VehicleView("v-yc555-1", "555", "555", Region.Yeongcheon, false, false, 35.8758, 128.6010, 88f, "경북70자 6555", 0)),
        ),
    )

    val allVehicles: List<VehicleView> = routes.flatMap { it.vehicles }

    val initialFavorites: List<Favorite> = listOf(
        Favorite("7001001", FavKind.Stop, "반월당역(1번출구)", "01-101 · 649, 급행1, 직행1, 410", bsId = "7001001"),
        Favorite("7001002", FavKind.Stop, "중앙로역", "01-104 · 649, 급행1, 410, 100", bsId = "7001002"),
    )

    val arrivalsByStop: Map<String, List<ArrivalRow>> = mapOf(
        "7001002" to listOf(
            ArrivalRow("649", "649", Region.Daegu, false, true, "곧 도착", "1정거장 전", "칠곡경대병원역 방면"),
            ArrivalRow("급행1", "급행1", Region.Daegu, true, false, "3분", "2정거장 전", "동화사 방면"),
            ArrivalRow("100", "100", Region.Gyeongsan, false, true, "5분", "3정거장 전", "영남대 방면"),
            ArrivalRow("410", "410", Region.Daegu, false, false, "9분", "6정거장 전", "앞산공원 방면"),
            ArrivalRow("직행1", "직행1", Region.Yeongcheon, true, false, "14분", "4정거장 전", "영천터미널 방면"),
        ),
        "7001001" to listOf(
            ArrivalRow("급행1", "급행1", Region.Daegu, true, false, "2분", "1정거장 전", "동화사 방면"),
            ArrivalRow("649", "649", Region.Daegu, false, true, "4분", "3정거장 전", "칠곡경대병원역 방면"),
            ArrivalRow("410", "410", Region.Daegu, false, true, "7분", "4정거장 전", "앞산공원 방면"),
            ArrivalRow("직행1", "직행1", Region.Yeongcheon, true, null, "16분", "5정거장 전", "영천터미널 방면"),
        ),
        "7001003" to listOf(
            ArrivalRow("649", "649", Region.Daegu, false, true, "3분", "2정거장 전", "칠곡경대병원역 방면"),
            ArrivalRow("410", "410", Region.Daegu, false, false, "6분", "3정거장 전", "앞산공원 방면"),
        ),
        "7001004" to listOf(
            ArrivalRow("649", "649", Region.Daegu, false, true, "곧 도착", "1정거장 전", "칠곡경대병원역 방면"),
            ArrivalRow("809", "809", Region.Gyeongsan, false, true, "4분", "2정거장 전", "경산시장 방면"),
            ArrivalRow("410", "410", Region.Daegu, false, true, "8분", "5정거장 전", "앞산공원 방면"),
        ),
        "7001005" to listOf(
            ArrivalRow("급행1", "급행1", Region.Daegu, true, null, "4분", "2정거장 전", "동화사 방면"),
            ArrivalRow("649", "649", Region.Daegu, false, false, "6분", "3정거장 전", "칠곡경대병원역 방면"),
            ArrivalRow("555", "555", Region.Yeongcheon, false, false, "11분", "4정거장 전", "하양·영천 방면"),
        ),
        "7001006" to listOf(
            ArrivalRow("410", "410", Region.Daegu, false, true, "2분", "1정거장 전", "앞산공원 방면"),
            ArrivalRow("649", "649", Region.Daegu, false, true, "5분", "2정거장 전", "칠곡경대병원역 방면"),
            ArrivalRow("809", "809", Region.Gyeongsan, false, null, "10분", "5정거장 전", "경산시장 방면"),
        ),
        "7001008" to listOf(
            ArrivalRow("100", "100", Region.Gyeongsan, false, true, "곧 도착", "1정거장 전", "영남대 방면"),
            ArrivalRow("55", "55", Region.Yeongcheon, false, true, "6분", "3정거장 전", "영천터미널 방면"),
            ArrivalRow("급행1", "급행1", Region.Daegu, true, false, "8분", "3정거장 전", "동화사 방면"),
        ),
        "7001009" to listOf(
            ArrivalRow("809", "809", Region.Gyeongsan, false, true, "3분", "2정거장 전", "경산시장 방면"),
            ArrivalRow("100", "100", Region.Gyeongsan, false, false, "5분", "3정거장 전", "영남대 방면"),
            ArrivalRow("55", "55", Region.Yeongcheon, false, true, "운행종료", null, "영천터미널 방면"),
        ),
    )

    fun arrivalsForStop(bsId: String): List<ArrivalRow> {
        arrivalsByStop[bsId]?.let { return it }
        val serving = routes.filter { bsId in it.stopIds }
        if (serving.isEmpty()) {
            return listOf(ArrivalRow("649", "649", Region.Daegu, false, true, "5분", "3정거장 전", "칠곡경대병원역 방면"))
        }
        return serving.mapIndexed { idx, r ->
            ArrivalRow(r.routeId, r.routeNo, r.region, r.express, r.vehicles.firstOrNull()?.lowFloor, "${3 + idx * 4}분", "${idx + 2}정거장 전", r.forwardHeadsign)
        }
    }

    fun findRoute(routeId: String): RouteSpec =
        routes.firstOrNull { it.routeId == routeId || it.routeNo == routeId } ?: routes.first()

    fun polylineFor(stopIds: List<String>): List<Pair<Double, Double>> {
        val pts = stopIds.mapNotNull { stopsById[it] }.map { it.lat to it.lng }
        if (pts.size < 2) return pts
        val out = ArrayList<Pair<Double, Double>>(pts.size * 2 - 1)
        for (i in 0 until pts.lastIndex) {
            out.add(pts[i])
            out.add((pts[i].first + pts[i + 1].first) / 2.0 to (pts[i].second + pts[i + 1].second) / 2.0)
        }
        out.add(pts.last())
        return out
    }

    fun nearbyStops(lat: Double, lng: Double, limit: Int = 8): List<StopSummary> =
        stops.map { s -> StopSummary(s.bsId, s.name, s.lat, s.lng, distanceMeters(lat, lng, s.lat, s.lng), s.stopNo) }
            .sortedBy { it.distanceM ?: Int.MAX_VALUE }
            .take(limit)

    val searchHits: List<SearchHit> = buildList {
        for (r in routes) {
            val label = when (r.region) { Region.Daegu -> "대구"; Region.Gyeongsan -> "경산"; Region.Yeongcheon -> "영천" }
            add(SearchHit(FavKind.Route, r.routeNo, "$label · ${r.forwardHeadsign}", null, r.routeId, r.region, r.express))
        }
        for (s in stops) add(SearchHit(FavKind.Stop, s.name, "${s.stopNo} · ${s.routesNote}", s.bsId, null, null, false))
    }

    fun distanceMeters(lat1: Double, lng1: Double, lat2: Double, lng2: Double): Int {
        val dLat = (lat2 - lat1) * PI / 180.0
        val dLng = (lng2 - lng1) * PI / 180.0
        val a = sin(dLat / 2.0) * sin(dLat / 2.0) +
            cos(lat1 * PI / 180.0) * cos(lat2 * PI / 180.0) * sin(dLng / 2.0) * sin(dLng / 2.0)
        return (6371000.0 * 2.0 * atan2(sqrt(a), sqrt(1.0 - a))).roundToInt()
    }
}
