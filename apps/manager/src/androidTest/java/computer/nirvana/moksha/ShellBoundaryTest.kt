package computer.nirvana.moksha

import android.content.pm.ShortcutManager
import androidx.core.content.FileProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ShellBoundaryTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun grantScopeAndRevocation() {
        val first = SiteGrants(context, "test-first")
        val second = SiteGrants(context, "test-second")
        val origin = "https://example.org"
        val kind = SiteGrants.CAMERA
        try {
            first.set(origin, kind, false)
            assertEquals(false, first.get(origin, kind))
            first.set(origin, kind, true)
            assertEquals(true, first.get(origin, kind))
            assertNull(first.get("https://other.example.org", kind))
            assertNull(first.get(origin, SiteGrants.LOCATION))
            assertNull(second.get(origin, kind))
            first.forget(origin, kind)
            assertNull(first.get(origin, kind))
            first.set(origin, kind, true)
            second.set(origin, kind, false)
            first.clearAll()
            assertNull(first.get(origin, kind))
            assertEquals(false, second.get(origin, kind))
        } finally {
            first.clearAll()
            second.clearAll()
        }
    }

    @Test fun exportedCopyExpiresAndStagingIsPrivate() {
        val authority = context.packageName + ".logs"
        val root = File(context.cacheDir, "shared-exports")
        root.mkdirs()
        val file = File.createTempFile("probe", ".txt", root)
        try {
            file.writeText("example")
            val uri = FileProvider.getUriForFile(context, authority, file)
            assertEquals("example", context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() })
            for (other in listOf(File(context.cacheDir, "pending"), File(root, "../pending"), File(context.filesDir, "pending"))) {
                try {
                    FileProvider.getUriForFile(context, authority, other)
                    fail("Provider exposed non-exported file")
                } catch (_: IllegalArgumentException) {
                    // Expected for an unregistered root.
                }
            }
            assertTrue(file.delete())
            try {
                context.contentResolver.openInputStream(uri)?.close()
                fail("Expired export opened")
            } catch (_: java.io.FileNotFoundException) {
                // The old URI cannot reopen deleted content.
            }
        } finally {
            file.delete()
        }
    }

    @Test fun launcherDropsRemovedAndIncompatibleEntries() {
        val shortcuts = Shortcuts(context.applicationContext)
        val manager = requireNotNull(context.getSystemService(ShortcutManager::class.java))
        val id = "probe.example"
        fun entry() = manager.dynamicShortcuts.singleOrNull { Shortcuts.appletId(it.id) == id }
        try {
            shortcuts.opened(id, "Example", null, null)
            val intent = requireNotNull(entry()?.intent)
            assertEquals(AppletEntryActivity::class.java.name, intent.component?.className)
            assertEquals(id, Router.appletId(intent))
            shortcuts.update(JSONArray().put(JSONObject().put("appletId", id).put("status", "incompatible")))
            assertNull(entry())
            shortcuts.opened(id, "Example", null, null)
            assertNotNull(entry())
            shortcuts.forget(id)
            assertNull(entry())
        } finally {
            shortcuts.forget(id)
        }
    }
}
