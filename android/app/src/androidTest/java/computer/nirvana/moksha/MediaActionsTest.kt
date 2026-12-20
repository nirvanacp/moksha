package computer.nirvana.moksha

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.net.URI
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MediaActionsTest {
    @Test fun denyLocalDestinationsBeforeOpeningSocket() {
        for (url in listOf("http://example.org", "https://127.0.0.1", "https://[::1]", "https://192.168.0.1")) {
            val connection = PublicHttps()
            try {
                connection.open(URI(url), "GET", "/", emptyMap(), null, 128L)
                fail("Local or insecure URL accepted")
            } catch (_: PublicHttps.Refused) {
                assertEquals(0, connection.status)
            } finally {
                connection.close()
            }
        }
    }

    @Test @androidx.test.filters.SdkSuppress(minSdkVersion = 29)
    fun failedSaveReturnsOnlyOpaqueFailure() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val events = LinkedBlockingQueue<JSONObject>()
        val action = JSONObject().put("url", "https://127.0.0.1/placeholder").put("mediaKind", "image")
        Gallery.start(context.contentResolver, 17L, action) { events.add(requireNotNull(it)) }
        val result = requireNotNull(events.poll(5, TimeUnit.SECONDS))
        assertEquals("mediaResult", result.getString("type"))
        assertEquals(17L, result.getLong("saveId"))
        assertEquals("network", result.getString("reason"))
        assertEquals(3, result.length())
    }
}
