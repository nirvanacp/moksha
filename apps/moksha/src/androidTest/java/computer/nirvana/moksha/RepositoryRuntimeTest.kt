package computer.nirvana.moksha

import androidx.test.ext.junit.runners.AndroidJUnit4
import computer.nirvana.moksha.git.Accounts
import computer.nirvana.moksha.git.GitProvider
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.IOException
import java.util.Locale

@RunWith(AndroidJUnit4::class)
class RepositoryRuntimeTest {
    private fun packet(value: String) =
        String.format(Locale.ROOT, "%04x", value.toByteArray().size + 4) + value

    @Test fun referenceListIsParsedAndTruncatedInputRejected() {
        val oid = "1".repeat(40)
        val branch = "refs/heads/develop"
        val refs = GitRemote.parse((
            packet("# service=git-upload-pack\n") + "0000" +
                packet("$oid HEAD\u0000symref=HEAD:$branch\n") +
                packet("$oid $branch\n") + packet("$oid refs/tags/demo\n") + "0000"
            ).byteInputStream())
        assertEquals("develop", refs.defaultBranch)
        assertEquals(oid, refs.branches["develop"])
        assertEquals(oid, refs.tags["demo"])
        assertTrue(GitRemote.parse("0000".byteInputStream()).branches.isEmpty())
        try {
            GitRemote.parse(packet("$oid $branch\n").dropLast(2).byteInputStream())
            fail("A truncated reference must never be accepted")
        } catch (_: IOException) {
            // Expected transport failure.
        }
    }

    @Test fun providerBoundariesAndDiagnosticRedaction() {
        assertTrue(GitProvider.GITHUB.ownsHost("API.GITHUB.COM"))
        assertFalse(GitProvider.GITHUB.ownsHost("github.com.example.org"))
        assertFalse(GitProvider.GITHUB.ownsHost("gitlab.com"))
        assertTrue(GitProvider.GITLAB.ownsHost("gitlab.com"))
        assertNull(Accounts.str(org.json.JSONObject(), "absent"))
        val marker = "synthetic-value"
        val text = "Authorization: Bearer $marker\nhttps://example.org/?access_token=$marker"
        val masked = requireNotNull(Accounts.redact(text))
        assertFalse(masked.contains(marker))
        assertTrue(masked.contains("example.org"))
    }
}
