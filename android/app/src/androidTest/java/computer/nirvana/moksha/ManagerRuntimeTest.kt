package computer.nirvana.moksha

import android.view.View
import androidx.test.core.app.ActivityScenario
import android.view.ViewGroup
import android.view.inspector.WindowInspector
import android.widget.TextView
import computer.nirvana.moksha.settings.Brand
import android.widget.FrameLayout
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import computer.nirvana.moksha.ui.Pages
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ManagerRuntimeTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext

    @androidx.test.filters.SdkSuppress(minSdkVersion = 29)
    @Test fun debugConsentFollowsShellTheme() {
        assertEquals("computer.nirvana.moksha.dev", context.packageName)
        val original = Brand.theme()
        try {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                for (theme in Brand.Theme.entries) {
                    scenario.onActivity {
                        Brand.setTheme(it, theme)
                        requireNotNull(it.shell).debugMenu("example.com")
                    }
                    instrumentation.waitForIdleSync()
                    instrumentation.runOnMainSync {
                        fun text(view: View, label: String): TextView? {
                            if (view is TextView && view.text.toString() == label && view.isShown) return view
                            if (view is ViewGroup) for (index in 0 until view.childCount)
                                text(view.getChildAt(index), label)?.let { return it }
                            return null
                        }
                        val dialog = WindowInspector.getGlobalWindowViews().single {
                            text(it, "Run in debug mode?") != null
                        }
                        assertTrue(requireNotNull(text(dialog, "Cancel")).performClick())
                    }
                    instrumentation.waitForIdleSync()
                    assertFalse(DebugLog.on("example.com"))
                }
            }
        } finally {
            instrumentation.runOnMainSync { Brand.setTheme(context, original) }
        }
    }

    @Test fun disappearingPageRestoresAccessibilityAndBackStack() {
        assertEquals("computer.nirvana.moksha.dev", context.packageName)
        instrumentation.runOnMainSync {
            val container = FrameLayout(context)
            val host = View(context)
            val pages = Pages(context)
            container.addView(host)
            container.addView(pages.root)
            var available = true
            pages.push("base", { View(context) }, null, false)
            pages.push("detail", { if (available) View(context) else null }, null, true)
            assertEquals("detail", pages.top())
            assertEquals(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS, host.importantForAccessibility)
            available = false
            pages.refresh()
            assertEquals("base", pages.top())
            assertEquals(1, pages.root.childCount)
            assertEquals(View.VISIBLE, pages.root.getChildAt(0).visibility)
            pages.push("missing", { null }, null, true)
            assertEquals("base", pages.top())
            available = true
            pages.push("detail", { if (available) View(context) else null }, null, false)
            available = false
            pages.rebuildAll()
            assertEquals("base", pages.top())
            assertTrue(pages.back())
            assertFalse(pages.back())
            assertNull(pages.top())
            assertEquals(View.GONE, pages.root.visibility)
            assertEquals(View.IMPORTANT_FOR_ACCESSIBILITY_AUTO, host.importantForAccessibility)
        }
    }
}
