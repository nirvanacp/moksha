package computer.nirvana.moksha

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.ByteArrayOutputStream
import java.io.IOException
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ClientPolicyTest {
    @Test fun copyHonorsExactLimitAcrossBuffers() {
        val data = ByteArray(65537) { it.toByte() }
        val output = ByteArrayOutputStream()
        Fetcher.copy(data.inputStream(), output, data.size.toLong())
        assertArrayEquals(data, output.toByteArray())
        output.reset()
        try {
            Fetcher.copy(data.inputStream(), output, 65536L)
            fail("Oversize download accepted")
        } catch (_: IOException) {
            assertTrue(output.size() <= 65536)
        }
    }

    @Test fun serviceRequiresAnHttpsOrigin() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val client = ServiceClient(context, Files(context)) { fail("Unexpected service request") }
        try {
            for (url in listOf("http://example.org", "https://example.org/a", "https://example.org/?a")) {
                assertEquals("Enter an HTTPS origin without a path, query, or credentials.",
                    client.save("probe", "service", url, ""))
            }
            assertEquals("Enter a token for the new address.",
                client.save("probe", "service", "https://example.org", ""))
        } finally {
            client.close()
        }
    }
}
