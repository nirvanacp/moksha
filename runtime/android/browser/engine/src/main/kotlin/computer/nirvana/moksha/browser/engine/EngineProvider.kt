package computer.nirvana.moksha.browser.engine

import android.app.Application
import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.Bundle

/**
 * Starts before the first screen, so that an engine loaded later knows which screens are in front. It
 * also serves the pictures that a website copied, under the authority GeckoView expects.
 */
class EngineProvider : ContentProvider() {
    override fun onCreate(): Boolean {
        (context?.applicationContext as? Application)?.registerActivityLifecycleCallbacks(MokshaEngine.Screens)
        return true
    }

    private val real get() = MokshaEngine.clipboard()
    override fun getType(uri: Uri) = real?.getType(uri)
    override fun getStreamTypes(uri: Uri, filter: String) = real?.getStreamTypes(uri, filter)
    override fun openAssetFile(uri: Uri, mode: String) = real?.openAssetFile(uri, mode)
    override fun query(uri: Uri, projection: Array<String>?, selection: String?, args: Array<String>?,
                       order: String?): Cursor? = real?.query(uri, projection, selection, args, order)
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<String>?) = 0
    override fun delete(uri: Uri, selection: String?, args: Array<String>?) = 0
}
