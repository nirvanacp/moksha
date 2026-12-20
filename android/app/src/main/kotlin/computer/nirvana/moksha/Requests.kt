package computer.nirvana.moksha

import android.net.Uri
import android.view.View
import java.util.function.Consumer

/**
 * What a website asks the shell for, in types that do not depend on the website engine. Each
 * engine wraps its own callback objects in these, so the shell answers every engine the same way.
  */
internal class Requests private constructor() {
    /** A website's file input. `deliver` answers once; later answers are ignored. */
    internal class FileRequest(
        acceptTypes: Array<out String?>?, val multiple: Boolean,
        /** False for a request Moksha does not serve, such as saving a file. */
        val open: Boolean, private var result: Consumer<Array<Uri>?>?
    ) {
        /** The input's `accept` values as the page wrote them, such as `image/ *` or `.pdf`. */
        val acceptTypes: Array<String>

        init {
            this.acceptTypes = acceptTypes?.filterNotNull()?.toTypedArray() ?: emptyArray()
        }

        /** The chosen files, or null for none. */
        fun deliver(files: Array<Uri>?) {
            val pending = result
            result = null
            if (pending != null) pending.accept(files)
        }

        fun cancel() {
            deliver(null)
        }
    }

    /** A website's element shown full screen, such as a video. `exit` tells the website it closed. */
    internal class FullScreen(
        /** The page whose website went full screen. */
        val page: Views.Page, val view: View, private var hidden: Runnable?
    ) {
        fun exit() {
            val pending = hidden
            hidden = null
            if (pending != null) pending.run()
        }
    }

    /** A server's own username and password prompt (HTTP authentication). */
    internal interface AuthRequest {
        fun proceed(user: String, password: String)
        fun cancel()
    }

    /** A website's JavaScript dialog (`alert`, `confirm`, `prompt` or `beforeunload`) waiting for its answer. */
    internal interface DialogResult {
        /** OK; `value` is a prompt's text and null for the other kinds. */
        fun confirm(value: String?)
        fun cancel()
    }
}
