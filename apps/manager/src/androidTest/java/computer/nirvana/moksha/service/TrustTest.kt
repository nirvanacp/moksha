package computer.nirvana.moksha.service

import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test

class TrustTest {
    @Test fun grantIsInstallationAndManifestSpecific() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val owner = Installation.resolve(context.packageManager, android.os.Process.myUid())
        assertEquals(context.packageName, owner.name)
        val grant = Grant(owner, "a".repeat(32), "b".repeat(64))
        val store = Grants(context)
        assertFalse(store.allowed(grant))
        try {
            assertTrue(store.approve(grant))
            assertTrue(store.allowed(grant))
            for (changed in listOf(
                owner.copy(uid = owner.uid + 1), owner.copy(name = "other"),
                owner.copy(certificate = "c".repeat(64)), owner.copy(installed = owner.installed + 1)
            )) assertFalse(store.allowed(grant.copy(owner = changed)))
            assertFalse(store.allowed(grant.copy(nonce = "c".repeat(32))))
            assertFalse(store.allowed(grant.copy(manifest = "d".repeat(64))))
            assertTrue(runCatching { grant.copy(nonce = "") }.isFailure)
            assertTrue(runCatching { grant.copy(manifest = "x".repeat(64)) }.isFailure)
        } finally {
            assertTrue(store.revoke(owner.name))
        }
        assertFalse(store.allowed(grant))
    }
}
