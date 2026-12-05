package net.hanggok.dgbus.model

import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import net.hanggok.dgbus.Region
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ModelDecodeTest {
    private val json = DgbusJson.json

    private fun contract(path: String): JsonElement {
        val dir = File(requireNotNull(System.getProperty("contract.dir")) { "contract.dir not set" })
        return json.parseToJsonElement(File(dir, path).readText())
    }

    private fun contractFiles(sub: String): List<File> {
        val dir = File(requireNotNull(System.getProperty("contract.dir")), sub)
        return dir.listFiles { f -> f.extension == "json" }!!.sortedBy { it.name }
    }

    private fun live(o: JsonElement): LiveSnapshot = json.decodeFromJsonElement(LiveSnapshot.serializer(), o)

    @Test
    fun v2SnapExamplesDecode() {
        val files = contractFiles("v2/examples").filter { it.name.startsWith("snap_") }
        assertTrue(files.isNotEmpty())
        for (f in files) {
            val data = json.parseToJsonElement(f.readText()).jsonObject.getValue("data")
            val snap = live(data)
            val vehicles = data.jsonObject["vehicles"]!!.jsonArray
            assertEquals(vehicles.size, snap.vehicles.size, f.name)
            assertTrue(snap.vehicles.all { it.id.isNotEmpty() }, f.name)
        }
    }

    @Test
    fun areaSnapExposesFields() {
        val data = contract("v2/examples/snap_area.json").jsonObject.getValue("data")
        val s = live(data)
        assertEquals("precise", s.mode)
        assertEquals(800, s.radius)
        val v = s.vehicles.single()
        assertEquals("crf-2002", v.id)
        assertEquals("5678", v.vhcNo2)
        assertEquals(Region.Daegu, v.region)
        assertEquals("D", v.routeTCd)
        assertEquals("1", v.moveDir)
        assertEquals(312, v.distM)
        assertEquals(18.0, v.speed)
        assertEquals(200.0, v.heading)
        assertEquals(false, v.lowFloor)
        assertNull(v.model)
        val c = v.chunks.single()
        assertEquals(3, c.posNo)
        assertEquals(LatLng(35.8712, 128.6001), c.v.single())
    }

    @Test
    fun zoomHasNoUpdatedAt() {
        val s = live(contract("v2/examples/snap_area_zoom.json").jsonObject.getValue("data"))
        assertEquals("zoom", s.mode)
        assertEquals(1400, s.radius)
        assertNull(s.updatedAt)
        assertTrue(s.vehicles.isEmpty())
    }

    @Test
    fun nearbySnapHasApproachingAndInRadius() {
        val v = live(contract("v2/examples/snap_nearby.json").jsonObject.getValue("data")).vehicles.single()
        assertEquals(true, v.approaching)
        assertEquals(true, v.inRadius)
    }

    @Test
    fun routesSnapHasBranches() {
        val s = live(contract("v2/examples/snap_routes.json").jsonObject.getValue("data"))
        assertEquals("3000326000,3000326001", s.routeId)
        assertEquals(setOf("3000326000", "3000326001"), s.branches.keys)
        assertEquals("starting", s.branches.getValue("3000326001").mode)
        assertEquals("준비 중", s.branches.getValue("3000326001").message)
        val v = s.vehicles.single()
        assertEquals("급행1", v.routeNo)
        assertEquals("D", v.vhcTCd)
        assertEquals(true, v.lowFloor)
        assertEquals(2022, v.modelYear)
        assertEquals(2, v.chunks.single().v.size)
        assertEquals(12, v.chunks.single().dstBsSeq)
    }

    @Test
    fun streamsPayloadsDecode() {
        val files = contractFiles("v2/streams")
        assertTrue(files.isNotEmpty())
        var decoded = 0
        for (f in files) {
            val steps = json.parseToJsonElement(f.readText()).jsonObject.getValue("steps").jsonArray
            for (step in steps) {
                val o = step.jsonObject
                val recv = o["recv"]?.jsonObject
                if (recv != null) {
                    recv["data"]?.let { live(it); decoded++ }
                    for (key in listOf("add")) {
                        recv[key]?.jsonArray?.forEach {
                            json.decodeFromJsonElement(Vehicle.serializer(), it); decoded++
                        }
                    }
                }
                o["v1"]?.let { v1 -> if (v1 is JsonObject) { live(v1); decoded++ } }
            }
        }
        assertTrue(decoded > 0)
    }

    @Test
    fun looseFieldsAcceptStringsAndNumbers() {
        val v = json.decodeFromString(
            Vehicle.serializer(),
            """{"id":"o1234","vhcNo2":1234,"routeNo":401,"routeTCd":"D","moveDir":0,"bsId":7001012300,
               "seq":"12","speed":"31.5","co":"yc","stopPos":[35.5,128.5],"unknownField":true}""",
        )
        assertEquals("1234", v.vhcNo2)
        assertEquals("401", v.routeNo)
        assertEquals("0", v.moveDir)
        assertEquals("7001012300", v.bsId)
        assertEquals(12, v.seq)
        assertEquals(31.5, v.speed)
        assertEquals(LatLng(35.5, 128.5), v.stopPos)
        assertEquals(Region.Yeongcheon, v.region)
        assertTrue(v.chunks.isEmpty())
    }

    @Test
    fun nullAndMissingLooseFieldsAreNull() {
        val v = json.decodeFromString(
            Vehicle.serializer(),
            """{"id":"x","vhcNo2":null,"speed":null,"seq":null,"moveDir":null,"co":""}""",
        )
        assertNull(v.vhcNo2); assertNull(v.speed); assertNull(v.seq); assertNull(v.moveDir)
        assertEquals(Region.Unknown, v.region)
    }

    @Test
    fun regionComesFromCoOnly() {
        assertEquals(Region.Daegu, regionOf("dg"))
        assertEquals(Region.Gyeongsan, regionOf("gs"))
        assertEquals(Region.Yeongcheon, regionOf("yc"))
        assertEquals(Region.Unknown, regionOf(""))
        assertEquals(Region.Unknown, regionOf("xx"))
        assertEquals(Region.Unknown, regionOf(null))
    }

    @Test
    fun fallbackVehicleDecodes() {
        val s = json.decodeFromString(
            LiveSnapshot.serializer(),
            """{"routeId":"3000326000","updatedAt":1.5,"mode":"fallback","message":"",
               "vehicles":[{"id":"o1111","vhcNo2":"1111","routeId":"3000326000","routeNo":"401","moveDir":"1",
               "bsId":"7001012300","seq":4,"lowFloor":true,"stopPos":[35.1,128.1],"co":"dg","model":null,"modelYear":null}]}""",
        )
        val v = s.vehicles.single()
        assertEquals("fallback", s.mode)
        assertEquals(4, v.seq)
        assertEquals(LatLng(35.1, 128.1), v.stopPos)
        assertTrue(v.chunks.isEmpty())
    }

    @Test
    fun routesSearchAndInfo() {
        val search = json.decodeFromString(
            RoutesSearchResponse.serializer(),
            """{"routes":[{"routeId":"3000326000","routeNo":"401","routeNm":"401","routeTCd":"D",
               "stNm":"A","edNm":"B","roundTrip":{"dir":"0","turnSeq":12}},
               {"routeId":"3000326001","routeNo":null,"routeNm":null,"routeTCd":null}]}""",
        )
        assertEquals(2, search.routes.size)
        assertEquals(12, search.routes[0].roundTrip?.turnSeq)
        assertNull(search.routes[1].stNm)

        val info = json.decodeFromString(
            RouteInfo.serializer(),
            """{"routeId":"3000326000","stops":{"0":[{"bsId":"7001012300","bsNm":"반월당","seq":1,"lat":35.8,"lng":128.5,"extra":1}],"1":[]},
               "lines":{"0":[[[35.8,128.5],[35.81,128.51]]],"1":[]}}""",
        )
        assertEquals("반월당", info.stops.getValue("0").single().bsNm)
        assertEquals(LatLng(35.81, 128.51), info.lines.getValue("0").single()[1])
        assertNull(info.roundTrip)
    }

    @Test
    fun tripsDeparturesAndTimetableDays() {
        val trips = json.decodeFromString(
            RoutesTripsResponse.serializer(),
            """{"date":"20261204","trips":{"0":40,"1":38},"service":[{"title":"401","first":"05:30","firstFrom":"A","last":"23:10","lastFrom":"B"}],
               "today":{"date":"20261204","dayType":"1","dayTypeName":"평일","service":true,"reason":null,"offered":["1"],"offeredNames":["평일"],"operatesNote":null},
               "dTCd":"1","gaps":[{"routeId":"3000326000","dTCd":"1"}],"fetchedAt":1796000000}""",
        )
        assertEquals(40, trips.trips.getValue("0"))
        assertEquals("05:30", trips.service.single().first)
        assertEquals(true, trips.today?.service)
        assertEquals(1796000000L, trips.fetchedAt)

        val dep = json.decodeFromString(
            DeparturesResponse.serializer(),
            """{"date":"20261204","dTCd":"1","dayType":"1","dayTypeName":"평일","holiday":null,"service":true,"origin":"A",
               "times":["05:30","05:50"],"last":{"time":"23:10","endAt":null,"endTime":null,"short":false},
               "shortTrips":[{"time":"22:00","endAt":"C"}],"cols":[{"n":"A","t":["05:30"]}]}""",
        )
        assertEquals(2, dep.times.size)
        assertEquals("23:10", dep.last?.time)
        assertEquals("C", dep.shortTrips.single().endAt)
        assertEquals("A", dep.cols.single().n)

        val noService = json.decodeFromString(
            DeparturesResponse.serializer(),
            """{"date":"20261204","dTCd":null,"dayType":null,"dayTypeName":null,"holiday":null,"service":false,
               "origin":null,"times":[],"reason":"no-table","offered":["2"],"offeredNames":["일요일·공휴일"]}""",
        )
        assertEquals(false, noService.service)
        assertEquals("no-table", noService.reason)

        val days = json.decodeFromString(
            TimetableDaysResponse.serializer(),
            """{"types":[{"dTCd":"1","name":"평일","fetchedAt":1796000000.5,"count":3},{"dTCd":"2","name":"일요일·공휴일","fetchedAt":null,"count":0}]}""",
        )
        assertEquals(2, days.types.size)
        assertNull(days.types[1].fetchedAt)
    }

    @Test
    fun stopsModels() {
        val search = json.decodeFromString(
            StopsSearchResponse.serializer(),
            """{"ready":true,"stops":[{"bsId":"7001012300","bsNm":"반월당","lat":35.8,"lng":128.5,"wincId":"1234","routes":"401,급행1"}]}""",
        )
        assertTrue(search.ready)
        assertEquals("1234", search.stops.single().wincId)

        val catalog = json.decodeFromString(
            ListSerializer(CatalogEntry.serializer()),
            """[["7001012300","반월당",35.8,128.5],["7001012301","교대",35.9,128.6]]""",
        )
        assertEquals(CatalogEntry("7001012301", "교대", 35.9, 128.6), catalog[1])
        val back = json.encodeToJsonElement(ListSerializer(CatalogEntry.serializer()), catalog)
        assertTrue(back is JsonArray)
        assertEquals("반월당", back.jsonArray[0].jsonArray[1].jsonPrimitive.content)

        val info = json.decodeFromString(
            StopInfoResponse.serializer(),
            """{"bsId":"7001012300","index":{"ready":true,"builtAt":1.0,"routes":10,"stops":20,"building":false,"error":""},
               "routes":[{"routeId":"3000326000","routeNo":401,"routeTCd":"D","moveDir":"0","seq":3,"note":null,"leg":"out",
                          "origin":"A","dest":"B","via":null,"label":"A→B"}],
               "arrivals":[{"routeId":"3000326000","routeNo":"401","moveDir":"0","vhcNo2":"1234","lowFloor":true,"model":null,"modelYear":null,
                            "arrState":"전","arrTime":180,"bsGap":2,"bsNm":"반월당","origin":null,"dest":null,"via":null,"label":null,
                            "src":"yc","estimated":true}],
               "arrivalError":"","updatedAt":1796000000.2,
               "usage":{"date":"2026-12-04","total":10,"limit":1000,"ratio":0.01,"level":"ok"}}""",
        )
        assertEquals("401", info.routes.single().routeNo)
        assertEquals("out", info.routes.single().leg)
        val a = info.arrivals.single()
        assertEquals(180, a.arrTime)
        assertEquals(2, a.bsGap)
        assertEquals("yc", a.src)
        assertEquals(true, a.estimated)
        assertNotNull(info.usage)
        assertEquals(10, info.usage.total)
    }

    @Test
    fun miscModels() {
        assertEquals("0123456789ab", json.decodeFromString(BuildResponse.serializer(), """{"build":"0123456789ab"}""").build)
        val ip = json.decodeFromString(GeoIpResponse.serializer(), """{"lat":35.87,"lng":128.6,"source":"cf"}""")
        assertEquals(35.87, ip.lat)
        val none = json.decodeFromString(GeoIpResponse.serializer(), """{"lat":null,"lng":null,"source":"none"}""")
        assertNull(none.lat)
        val h = json.decodeFromString(
            HealthResponse.serializer(),
            """{"ok":true,"trackers":["3000326000"],"officialKey":true,
               "stopIndex":{"ready":true,"builtAt":1.0,"routes":1,"stops":2,"building":false,"error":""},
               "stopCatalog":{"ready":true,"stops":2,"builtAt":1.0,"building":false,"error":""},
               "blogFleet":{"vehicles":5,"updatedAt":null,"error":null},
               "nearby":{"gridRoutes":1,"gridBuilding":false,"scanners":0,"areaScanners":1,"areaBudget":10},
               "officialUsage":{"date":"2026-12-04","total":1,"limit":10,"ratio":0.1,"level":"ok","byEndpoint":{"getPos02":1}},
               "future":"x"}""",
        )
        assertTrue(h.ok)
        assertEquals(1, h.officialUsage?.byEndpoint?.get("getPos02"))
        assertNull(h.blogFleet?.updatedAt)
    }
}
