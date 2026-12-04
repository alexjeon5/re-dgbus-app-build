package net.hanggok.dgbus.live

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class MessagesTest {
    private val clientTypes = setOf("sub", "unsub", "ping")

    @Test
    fun everyExampleDecodesAndReencodesJsonEqual() {
        val files = ContractFiles.jsonFiles("examples")
        assertTrue(files.size >= 20, "examples found: ${files.size}")
        for (file in files) {
            val original = ContractFiles.parse(file).jsonObject
            val type = (original["type"] as JsonPrimitive).content
            val again: JsonObject = if (type in clientTypes) {
                val msg = LiveCodec.decodeClient(original) ?: error("${file.name}: client message did not decode")
                LiveCodec.clientToJson(msg)
            } else {
                val msg = LiveCodec.decodeServer(original)
                assertTrue(msg !is UnknownMessage, "${file.name}: decoded as unknown")
                LiveCodec.serverToJson(msg)
            }
            assertTrue(original.sameAs(again), "${file.name}: round trip differs\n  $original\n  $again")
        }
    }

    @Test
    fun clientMessagesEncodeToWireText() {
        val text = LiveCodec.encodeClient(
            SubMsg("r1", 1, SubTarget.Routes(listOf(WireRoute("3000326000", "D"), WireRoute("3000326001")))),
        )
        val obj = ContractFiles.parseObject(text)
        assertEquals("sub", (obj["type"] as JsonPrimitive).content)
        val target = obj["target"]!!.jsonObject
        assertEquals("routes", (target["kind"] as JsonPrimitive).content)
        // routeTCd is omitted when absent, never sent as null
        assertTrue("routeTCd" !in (target["routes"] as kotlinx.serialization.json.JsonArray)[1].jsonObject)
        assertEquals("""{"type":"unsub","id":"r1"}""", LiveCodec.encodeClient(UnsubMsg("r1")))
        assertEquals("""{"type":"ping"}""", LiveCodec.encodeClient(PingMsg()))
    }

    @Test
    fun unknownServerTypeDecodesToUnknown() {
        val m = LiveCodec.decodeServer("""{"type":"tick","n":1}""")
        assertIs<UnknownMessage>(m)
        assertEquals("tick", m.type)
        assertIs<UnknownMessage>(LiveCodec.decodeServer("not json"))
        assertIs<UnknownMessage>(LiveCodec.decodeServer("[1,2]"))
        // a known type that lost a required field is ignored as well, never thrown
        assertIs<UnknownMessage>(LiveCodec.decodeServer("""{"type":"snap","id":"a"}"""))
    }

    @Test
    fun serverMessagesMayGainFields() {
        val m = LiveCodec.decodeServer("""{"type":"pong","t":5,"future":true}""")
        assertEquals(Pong(5), m)
    }

    @Test
    fun aSnapDeltaOrStatusThatDoesNotDecodeIsMarkedMalformedWithItsId() {
        val snap = LiveCodec.decodeServer("""{"type":"snap","id":"s1","gen":"x"}""")
        assertEquals(UnknownMessage("snap", "s1", malformed = true), snap)
        val delta = LiveCodec.decodeServer("""{"type":"delta","id":"s2","gen":1,"seq":1,"updatedAt":1,"add":5}""")
        assertEquals(UnknownMessage("delta", "s2", malformed = true), delta)
        assertEquals(UnknownMessage("status", null, malformed = true), LiveCodec.decodeServer("""{"type":"status"}"""))
        // other types and unknown types stay plain
        assertEquals(UnknownMessage("tick"), LiveCodec.decodeServer("""{"type":"tick"}"""))
        assertEquals(UnknownMessage("pong", null, false), LiveCodec.decodeServer("""{"type":"pong","t":"x"}"""))
    }
}
