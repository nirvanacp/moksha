package computer.nirvana.moksha.probe.embedded

import androidx.test.platform.app.InstrumentationRegistry
import computer.nirvana.moksha.runtime.RendererBridge
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class EndpointTest {
    private fun config(id: String) = """{
        "appletId":"$id","revision":"1","target":"kotlin","entry":"Main",
        "origins":["https://example.org"],"contexts":[
            {"id":"$id","startUrl":"https://example.org/","lazy":true}],
        "routes":["home"],"capabilities":[],"feeds":{},"commands":{},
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
