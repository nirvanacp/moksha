package computer.nirvana.moksha.probe.embedded

import androidx.test.platform.app.InstrumentationRegistry
import computer.nirvana.moksha.SiteGrants
import computer.nirvana.moksha.WebViewSites
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Test

class ProfileTest {
    @Test fun isolatedSignOut() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val origin = "https://profile.invalid"
        val done = CountDownLatch(1)
        val names = listOf("probe-first", "probe-second")
        val fixture = JSONObject().put("version", 1).put("cookies", JSONArray().put(
            JSONObject().put("domain", "profile.invalid").put("url", origin)
                .put("name", "fixture").put("value", "sample").put("secure", true)
        ))
        try {
            instrumentation.runOnMainSync {
                check(WebViewSites.profilesSupported())
                val (first, second) = names.map { WebViewSites.profile(context, it) }
                check(first.importCookies(fixture) == 1)
                first.grants.set(origin, SiteGrants.CAMERA, true)
                check(first.hasCookies(origin) && !second.hasCookies(origin))
                check(second.grants.get(origin, SiteGrants.CAMERA) == null)
                second.importCookies(fixture)
                second.grants.set(origin, SiteGrants.CAMERA, false)
                first.signOut(listOf(origin), listOf("$origin/path")) { done.countDown() }
            }
            check(done.await(10, TimeUnit.SECONDS))
            instrumentation.runOnMainSync {
                val (first, second) = names.map { WebViewSites.profile(context, it) }
                check(!first.hasCookies(origin) && second.hasCookies(origin))
                check(first.grants.get(origin, SiteGrants.CAMERA) == null)
                check(second.grants.get(origin, SiteGrants.CAMERA) == false)
            }
        } finally {
            // Loaded WebView profiles can refuse deletion until process exit.
            // Exercise deferred deletion and clear both synthetic stores before fixture teardown.
            val cleared = CountDownLatch(names.size)
            instrumentation.runOnMainSync {
                for (name in names) {
                    val grants = SiteGrants(context, name)
                    val before = grants.get(origin, SiteGrants.CAMERA)
                    if (WebViewSites.delete(context, name)) {
                        check(grants.get(origin, SiteGrants.CAMERA) == null)
                        cleared.countDown()
                    } else {
                        check(grants.get(origin, SiteGrants.CAMERA) == before)
                        WebViewSites.profile(context, name).clearAll { cleared.countDown() }
                    }
                }
            }
            check(cleared.await(10, TimeUnit.SECONDS))
        }
    }
}
