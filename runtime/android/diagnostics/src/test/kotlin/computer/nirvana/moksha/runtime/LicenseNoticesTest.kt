package computer.nirvana.moksha.runtime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.IOException

class LicenseNoticesTest {
    @Test fun listsOnlyPlainTextFilesAtTheTopLevel() {
        assertEquals(emptyList<String>(), licenseFiles(emptyArray()))
        assertEquals(listOf("apple.TXT", "Font-OFL.txt"), licenseFiles(arrayOf(
            "nested/data.txt", ".txt", "other.html", "Font-OFL.txt", "apple.TXT", "a\nb.txt"
        )))
    }

    @Test fun readsCompleteTextIncludingNonAsciiAtTheLimit() {
        val notice = "© 原文\n".padEnd(131072, 'z')
        assertEquals(notice, readNotice { notice.byteInputStream() })
        assertNull(readNotice { (notice + "x").byteInputStream() })
    }

    @Test fun handlesMissingOrEmptyFiles() {
        assertNull(readNotice { throw IOException() })
        assertNull(readNotice { "  \n".byteInputStream() })
    }
}
