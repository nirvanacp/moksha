package computer.nirvana.moksha.probe.embedded

import androidx.test.platform.app.InstrumentationRegistry
import computer.nirvana.moksha.runtime.RendererBridge
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class EndpointTest {
    private fun config(id: String) = """{
        "appletId":"$id","revision":"1","target":"kotlin","entry":"Main",
        "origins":["https://example.org"],"contexts":[
            {"id":"$id","startUrl":"https://example.org/","lazy":true}],
        "websiteRoutes":[{"id":"root","pattern":"/","screen":"home","onError":"website"}],
        "routes":["home","edit","preview","details"],"capabilities":[],"feeds":{},"commands":{},
        "services":[],"classification":"memory"
    }"""

    private fun open(renderer: RendererBridge, id: String): String {
        val response = JSONObject(renderer.request("""{
            "contract":1,"id":"1","kind":"request","operation":"open","timeoutMs":1000,
            "body":{"appletId":"$id","contracts":[1],"lifetime":"view","features":["storage"]}
        }"""))
        val ready = response.getJSONObject("body")
        assertEquals(0, ready.getJSONArray("capabilities").length())
        assertEquals(id, ready.getJSONArray("contexts").getString(0))
        return ready.getString("session")
    }

    @Test fun staleBrowserEvents() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            RendererBridge.attach(config("main")).use { bridge ->
                open(bridge, "main")
                fun send(event: String) = JSONObject(bridge.reportBrowser("main", event))
                fun observe(turn: Int) = send("""{"kind":"observed","generation":1,"turn":$turn,
                    "url":"https://example.org/?page=$turn"}""")
                fun status(turn: Int, value: String, signedIn: Boolean = false) = send(
                    """{"kind":"page","generation":1,"turn":$turn,"status":"$value",
                        "signedIn":$signedIn,"stale":false}""")
                val first = observe(1)
                assertFalse(first.getBoolean("website"))
                val deadline = first.getLong("deadline")
                assertTrue(observe(1).isNull("deadline"))
                val next = observe(2).getLong("deadline")
                assertEquals("outOfSync", send("""{"kind":"deadline","token":$deadline}""").getString("transportError"))
                assertEquals("contextReplaced", status(1, "auth").getString("transportError"))
                assertTrue(send("""{"kind":"deadline","token":$next}""").getBoolean("website"))
                assertTrue(status(2, "auth").getBoolean("website"))
                assertTrue(status(2, "ready").getBoolean("website"))
                assertFalse(status(2, "ready", true).getBoolean("website"))
                assertTrue(send("""{"kind":"pin"}""").getBoolean("website"))
                assertTrue(observe(3).getBoolean("website"))
                assertFalse(send("""{"kind":"done"}""").getBoolean("website"))
                assertTrue(send("""{"kind":"lost","generation":1}""").getBoolean("website"))
                assertEquals("contextReplaced", status(3, "ready").getString("transportError"))
                assertEquals("contextReplaced", observe(4).getString("transportError"))
                assertTrue(send("""{"kind":"observed","generation":2,"turn":1,
                    "url":"https://example.org/unknown"}""").getBoolean("website"))
            }
        }
    }

    @Test fun replayScreenHistory() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val trace = instrumentation.context.assets.open("history.json").bufferedReader().use {
            JSONArray(it.readText())
        }
        instrumentation.runOnMainSync {
            RendererBridge.attach(config("main")).use { bridge ->
                val session = open(bridge, "main")
                for (index in 0 until trace.length()) {
                    val step = trace.getJSONArray(index)
                    val body = JSONObject().put("mode", step.getString(0))
                    if (!step.isNull(1)) {
                        body.put("destination", JSONObject().put("name", step.getString(1))
                            .put("parameters", JSONObject()))
                    }
                    val request = JSONObject().put("contract", 1).put("kind", "request")
                        .put("session", session).put("id", (index + 2).toString())
                        .put("operation", "navigate").put("timeoutMs", 1000).put("body", body)
                    val reply = JSONObject(bridge.request(request.toString()))
                    assertEquals("reply", reply.getString("kind"))
                    assertEquals(step.getString(2), reply.getJSONObject("body").getString("name"))
                }
            }
        }
    }

    @Test fun isolatesAndRetires() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            assertTrue(runCatching {
                RendererBridge.attach(config("a").replace("example.org/", "other.org/")).close()
            }.exceptionOrNull() is IllegalArgumentException)
            RendererBridge.attach(config("a")).use { first ->
                RendererBridge.attach(config("b")).use { second ->
                    val a = open(first, "a")
                    val b = open(second, "b")
                    assertNotEquals(a, b)
                    val close = """{"contract":1,"id":"2","kind":"request","operation":"close",
                        "timeoutMs":1000,"session":"$a","body":{}}"""
                    assertEquals("contextReplaced", JSONObject(second.request(close)).getString("transportError"))
                    assertEquals("reply", JSONObject(first.request(close)).getString("kind"))
                    assertEquals("contextReplaced", JSONObject(first.request(close)).getString("transportError"))
                    assertEquals("reply", JSONObject(second.request(close.replace(a, b))).getString("kind"))
                }
            }
            repeat(32) { RendererBridge.attach(config("a")).use { open(it, "a") } }
        }
    }
}
