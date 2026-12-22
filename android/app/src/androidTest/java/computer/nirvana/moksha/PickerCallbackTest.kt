package computer.nirvana.moksha

import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PickerCallbackTest {
    @Test fun lateResultAfterCancellationIsIgnored() {
        val replies = mutableListOf<Array<Uri>?>()
        val request = Requests.FileRequest(null, false, true) { replies.add(it) }
        request.cancel()
        request.deliver(arrayOf(Uri.parse("content://example/file")))
        assertEquals(1, replies.size)
        assertNull(replies.single())
    }

    @Test fun reentrantCancelCannotAnswerTwice() {
        val uri = Uri.parse("content://example/file")
        var count = 0
        lateinit var request: Requests.FileRequest
        request = Requests.FileRequest(arrayOf("image/*"), false, true) {
            count++
            assertEquals(uri, it?.single())
            request.cancel()
        }
        request.deliver(arrayOf(uri))
        assertEquals(1, count)
    }
}
