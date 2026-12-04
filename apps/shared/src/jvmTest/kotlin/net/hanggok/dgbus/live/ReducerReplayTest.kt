package net.hanggok.dgbus.live

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ReducerReplayTest {
    /** routes: vehicle order is not significant (id-keyed set); area/nearby order (distM) is. */
    private fun canonical(resp: JsonObject): JsonObject {
        if (resp["branches"] == null) return resp
        val sorted = resp["vehicles"]!!.jsonArray.sortedBy { (it.jsonObject["id"] as JsonPrimitive).content }
        return JsonObject(resp + ("vehicles" to JsonArray(sorted)))
    }

    @Test
    fun everyStreamRebuildsTheV1Response() {
        val files = ContractFiles.jsonFiles("streams")
        assertTrue(files.size >= 2, "streams found: ${files.size}")
        for (file in files) replay(file.name, ContractFiles.parse(file).jsonObject)
    }

    private fun replay(name: String, stream: JsonObject) {
        val reducers = ReducerSet()
        var sid: String? = null
        var last: JsonObject? = null
        var resyncs = 0
        for ((n, stepEl) in stream["steps"]!!.jsonArray.withIndex()) {
            val step = stepEl.jsonObject
            val at = "$name step $n"
            step["send"]?.let { sent ->
                when (val msg = LiveCodec.decodeClient(sent.jsonObject) ?: error("$at: bad client message")) {
                    is SubMsg -> { sid = msg.id; reducers.onSend(msg) }
                    is UnsubMsg -> reducers.onUnsub(msg.id)
                    is PingMsg -> {}
                }
                return@let
            }
            val recv = step["recv"]?.jsonObject ?: continue
            val msg = LiveCodec.decodeServer(recv)
            assertTrue(msg !is UnknownMessage, "$at: message did not decode")
            val result = reducers.onReceive(msg)
            val id = sid!!

            if (step["ignored"]?.let { (it as JsonPrimitive).booleanOrNull } == true) {
                assertTrue(result.changedIds.isEmpty(), "$at: ignored message reported a change")
                assertNull(result.resubscribe, "$at: ignored message asked for a resubscribe")
                val view = reducers.view(id)
                if (last != null && reducers.contains(id)) {
                    assertNotNull(view, at)
                    assertTrue(last!!.sameAs(canonical(view)), "$at: ignored message changed state")
                }
                continue
            }

            val expectSend = step["expectSend"]?.jsonObject
            if (expectSend != null) {
                val resub = assertNotNull(result.resubscribe, "$at: expected a resync")
                assertEquals((expectSend["id"] as JsonPrimitive).content, resub.id, at)
                assertEquals((expectSend["gen"] as JsonPrimitive).content.toLong(), resub.gen, at)
                resyncs++
            } else {
                assertNull(result.resubscribe, "$at: unexpected resync")
                assertTrue(id in result.changedIds, "$at: change not reported")
            }
            val got = canonical(assertNotNull(reducers.view(id), "$at: no view"))
            val want = canonical(step["v1"]!!.jsonObject)
            assertTrue(want.sameAs(got), "$at: rebuilt v1 response differs\n  want $want\n  got  $got")
            last = got
        }
        if (name.startsWith("routes_mode_changes")) assertEquals(1, resyncs, "$name: one gap, one resync")
    }

    // --- focused cases around the pseudo-code ---

    private fun snap(id: String, gen: Long, seq: Long, reason: String = "sub", kind: String = "routes", vararg vehicles: String) =
        LiveCodec.decodeServer(
            """{"type":"snap","id":"$id","gen":$gen,"seq":$seq,"reason":"$reason","kind":"$kind",
               "data":{"updatedAt":1.0,"mode":"precise","message":"","vehicles":[${vehicles.joinToString(",") { """{"id":"$it","chunks":[]}""" }}]}}""",
        )

    private fun delta(id: String, gen: Long, seq: Long, body: String = """"del":["x"]""") =
        LiveCodec.decodeServer("""{"type":"delta","id":"$id","gen":$gen,"seq":$seq,"updatedAt":2.0,$body}""")

    private val routesTarget = SubTarget.Routes(listOf(WireRoute("3000326000")))

    @Test
    fun unknownIdNeverResyncs() {
        val r = ReducerSet()
        val res = r.onReceive(delta("nope", 1, 5))
        assertTrue(res.changedIds.isEmpty())
        assertNull(res.resubscribe)
        assertNull(r.view("nope"))
    }

    @Test
    fun staleGenerationIsIgnoredWithoutResync() {
        val r = ReducerSet()
        r.onSend(SubMsg("a", 1, routesTarget))
        r.onReceive(snap("a", 1, 0, vehicles = arrayOf("v1", "x")))
        r.onSend(SubMsg("a", 2, routesTarget)) // replace in flight
        // the old generation keeps applying until the pending snap arrives
        assertEquals(setOf("a"), r.onReceive(delta("a", 1, 1)).changedIds)
        r.onReceive(snap("a", 2, 0, vehicles = arrayOf("v9")))
        val late = r.onReceive(delta("a", 1, 2))
        assertTrue(late.changedIds.isEmpty())
        assertNull(late.resubscribe)
        val vehicles = r.view("a")!!["vehicles"]!!.jsonArray
        assertEquals(listOf("v9"), vehicles.map { (it.jsonObject["id"] as JsonPrimitive).content })
    }

    @Test
    fun gapMarksStaleAndAsksForFreshGenOnce() {
        val r = ReducerSet()
        r.onSend(SubMsg("a", 1, routesTarget))
        r.onReceive(snap("a", 1, 0, vehicles = arrayOf("x")))
        val gap = r.onReceive(delta("a", 1, 7))
        val resub = assertNotNull(gap.resubscribe)
        assertEquals(2, resub.gen)
        assertEquals(routesTarget, resub.target)
        assertTrue(r.isStale("a"))
        // everything of the stale generation is ignored now, no second resync
        val again = r.onReceive(delta("a", 1, 8))
        assertNull(again.resubscribe)
        assertTrue(again.changedIds.isEmpty())
        // the old view stays on screen
        assertEquals(1, r.view("a")!!["vehicles"]!!.jsonArray.size)
        r.onReceive(snap("a", 2, 0, vehicles = arrayOf("y")))
        assertTrue(!r.isStale("a"))
    }

    @Test
    fun repeatedSeqCountsAsGap() {
        val r = ReducerSet()
        r.onSend(SubMsg("a", 1, routesTarget))
        r.onReceive(snap("a", 1, 0, vehicles = arrayOf("x")))
        assertNull(r.onReceive(delta("a", 1, 1)).resubscribe)
        assertNotNull(r.onReceive(delta("a", 1, 1)).resubscribe)
    }

    @Test
    fun refusedFirstSubIsForgottenRefusedReplaceKeepsOld() {
        val r = ReducerSet()
        fun err(gen: Long) = LiveCodec.decodeServer(
            """{"type":"error","code":"rate_limited","message":"m","id":"a","gen":$gen,"fatal":false}""",
        )
        r.onSend(SubMsg("a", 1, routesTarget))
        r.onReceive(err(1))
        assertTrue(!r.contains("a"))

        r.onSend(SubMsg("a", 3, routesTarget))
        r.onReceive(snap("a", 3, 0, vehicles = arrayOf("x")))
        r.onSend(SubMsg("a", 4, routesTarget))
        r.onReceive(err(9)) // not our pending gen
        assertEquals(4, r.pendingGen("a"))
        r.onReceive(err(4))
        assertNull(r.pendingGen("a"))
        assertNotNull(r.view("a"))
        assertEquals(setOf("a"), r.onReceive(delta("a", 3, 1)).changedIds)
    }

    @Test
    fun serverResyncDoesNotCancelUnansweredReplace() {
        val r = ReducerSet()
        r.onSend(SubMsg("a", 1, routesTarget))
        r.onReceive(snap("a", 1, 0, vehicles = arrayOf("x")))
        r.onSend(SubMsg("a", 2, routesTarget))
        r.onReceive(snap("a", 1, 5, reason = "resync", vehicles = arrayOf("y")))
        assertEquals(2, r.pendingGen("a"))
        // seq baseline moved to the resync snap
        assertEquals(setOf("a"), r.onReceive(delta("a", 1, 6)).changedIds)
    }

    @Test
    fun chunksWindowKeepsLastFour() {
        val r = ReducerSet()
        r.onSend(SubMsg("a", 1, routesTarget))
        r.onReceive(snap("a", 1, 0, vehicles = arrayOf("x")))
        fun chunk(n: Int) = """{"posNo":$n,"v":[[35.8,128.5]]}"""
        r.onReceive(delta("a", 1, 1, """"upd":[{"id":"x","chunks":[${chunk(1)},${chunk(2)},${chunk(3)}]}]"""))
        r.onReceive(delta("a", 1, 2, """"upd":[{"id":"x","chunks":[${chunk(4)},${chunk(5)}]}]"""))
        val chunks = r.view("a")!!["vehicles"]!!.jsonArray[0].jsonObject["chunks"]!!.jsonArray
        assertEquals(listOf(2, 3, 4, 5), chunks.map { ((it.jsonObject["posNo"]) as JsonPrimitive).content.toInt() })
    }

    @Test
    fun statusReplacesBranchesAndDeletesMissingKeys() {
        val r = ReducerSet()
        r.onSend(SubMsg("m", 1, SubTarget.Area(35.87, 128.6, 800.0)))
        r.onReceive(
            LiveCodec.decodeServer(
                """{"type":"snap","id":"m","gen":1,"seq":0,"reason":"sub","kind":"area",
                    "data":{"updatedAt":1.0,"mode":"partial","message":"","radius":800,"refreshing":true,"vehicles":[]}}""",
            ),
        )
        r.onReceive(
            LiveCodec.decodeServer(
                """{"type":"status","id":"m","gen":1,"seq":1,"updatedAt":2.0,"mode":"precise","message":"","radius":800}""",
            ),
        )
        val view = r.view("m")!!
        assertNull(view["refreshing"])
        assertEquals("precise", (view["mode"] as JsonPrimitive).content)
        assertEquals(JsonArray(emptyList()), view["vehicles"])
    }

    @Test
    fun areaViewIsSortedByDistM() {
        val r = ReducerSet()
        r.onSend(SubMsg("m", 1, SubTarget.Area(35.87, 128.6, 800.0)))
        r.onReceive(
            LiveCodec.decodeServer(
                """{"type":"snap","id":"m","gen":1,"seq":0,"reason":"sub","kind":"area",
                    "data":{"mode":"precise","message":"","radius":800,"vehicles":[{"id":"a","distM":300},{"id":"b","distM":100}]}}""",
            ),
        )
        r.onReceive(
            LiveCodec.decodeServer(
                """{"type":"delta","id":"m","gen":1,"seq":1,"updatedAt":3.0,"add":[{"id":"c","distM":200}],"upd":[{"id":"a","fields":{"distM":50}}]}""",
            ),
        )
        val ids = r.view("m")!!["vehicles"]!!.jsonArray.map { (it.jsonObject["id"] as JsonPrimitive).content }
        assertEquals(listOf("a", "b", "c"), ids)
    }

    @Test
    fun stopSnapIsTheWholeResponseAndUpdatesReplaceIt() {
        val r = ReducerSet()
        r.onSend(SubMsg("st", 1, SubTarget.Stop("7001012300")))
        fun stop(seq: Long, reason: String, text: String) = LiveCodec.decodeServer(
            """{"type":"snap","id":"st","gen":1,"seq":$seq,"reason":"$reason","kind":"stop","data":{"bsNm":"$text","arrivals":[]}}""",
        )
        assertEquals(setOf("st"), r.onReceive(stop(0, "sub", "a")).changedIds)
        assertEquals(setOf("st"), r.onReceive(stop(1, "update", "b")).changedIds)
        assertEquals("b", ((r.view("st")!!["bsNm"]) as JsonPrimitive).content)
        assertNull(r.view("st")!!["vehicles"])
    }

    @Test
    fun fieldsKeepExplicitNullButUnsetRemovesTheKey() {
        val r = ReducerSet()
        r.onSend(SubMsg("a", 1, routesTarget))
        r.onReceive(
            LiveCodec.decodeServer(
                """{"type":"snap","id":"a","gen":1,"seq":0,"reason":"sub","kind":"routes",
                    "data":{"mode":"precise","message":"","vehicles":[{"id":"x","speed":30,"heading":84,"chunks":[]}]}}""",
            ),
        )
        r.onReceive(delta("a", 1, 1, """"upd":[{"id":"x","fields":{"speed":null},"unset":["heading"]}]"""))
        val item = r.view("a")!!["vehicles"]!!.jsonArray[0].jsonObject
        assertTrue(item.containsKey("speed"))
        assertEquals(JsonNull, item["speed"] as JsonElement)
        assertTrue(!item.containsKey("heading"))
    }
}
