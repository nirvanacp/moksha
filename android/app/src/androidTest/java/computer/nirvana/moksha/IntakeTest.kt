package computer.nirvana.moksha

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.ByteArrayOutputStream
import java.nio.file.Files as NioFiles
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class IntakeTest {
    private fun archive(vararg entries: Pair<String, ByteArray>): ByteArray {
        val bytes = ByteArrayOutputStream()
        ZipOutputStream(bytes).use { zip ->
            for ((name, contents) in entries) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(contents)
                zip.closeEntry()
            }
        }
        return bytes.toByteArray()
    }

    @Test fun anonymousDownloadsWaitForPageName() {
        for (url in listOf("blob:https://example.com/id", "data:text/plain,hello")) {
            assertNull(Downloads.initialName(url, false, null, "text/plain"))
            assertNull(Downloads.initialName(url, false, "attachment", "text/plain"))
            assertEquals("x.txt", Downloads.initialName(url, false, "attachment; filename=\"x.txt\"", "text/plain"))
        }
        assertEquals("story.txt", Downloads.initialName("https://example.com/story.txt", true, null, "text/plain"))
    }

    @Test fun linkTrimmingPreservesBackslash() {
        val link = "https://example.com/path\\"
        assertEquals(link, MainActivity.trimLink(link + "\"."))
    }

    @Test fun archivePrioritizesPublishedAndCountsSkippedFiles() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val parent = NioFiles.createTempDirectory(context.cacheDir.toPath(), "intake").toFile()
        try {
            val name = "applet-sample.bundle.json"
            val bytes = archive(name to byteArrayOf(1), "published/$name" to byteArrayOf(2))
            val scan = AppletArchive.zip(bytes.inputStream(), parent)
            try {
                val item = scan.applets.single()
                assertEquals("sample", item.id)
                assertNull(item.release)
                assertArrayEquals(byteArrayOf(2), item.bundle.readBytes())
            } finally {
                scan.delete()
            }
            val ignored = archive("notes.txt" to ByteArray(2 * 1024 * 1024))
            try {
                AppletArchive.zip(ignored.inputStream(), parent)
                fail("An ignored entry must still count toward the expansion limit")
            } catch (expected: AppletArchive.Problem) {
                assertTrue(expected.message.orEmpty().contains("packed too tightly"))
            }
            assertTrue(requireNotNull(parent.list()).isEmpty())
        } finally {
            parent.deleteRecursively()
        }
    }

    @Test fun notificationLinksStayOnDeclaredOrigins() {
        fun problem(url: String) = Notifications.problem("notice", "Title", null, url, listOf("https://example.org"))
        assertNull(problem("https://EXAMPLE.org:443/path"))
        assertEquals("url", problem("http://example.org"))
        assertEquals("url", problem("https://example.org:8443"))
        assertEquals("url", problem("https://example.org.invalid"))
        assertEquals("url", problem("https://guest@example.org"))
    }
}
