package computer.nirvana.moksha

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import androidx.webkit.WebViewOutcomeReceiver
import androidx.webkit.WebViewStartUpConfig
import androidx.webkit.WebViewStartUpResult
import androidx.webkit.WebViewStartupException
import java.util.concurrent.atomic.AtomicBoolean

object WebFeatures {
    private val requested = AtomicBoolean()

    /** Start once per process and never retain the first window in the callback. */
    @SuppressLint("UnsafeOptInUsageError")
    @JvmStatic fun startUp(context: Context) {
        if (Perf.webViewStartUpOff() || !requested.compareAndSet(false, true)) return
        val config = WebViewStartUpConfig.Builder { task -> Thread(task, "moksha-webview-start").start() }.build()
        WebViewCompat.startUpWebView(context.applicationContext, config,
            object : WebViewOutcomeReceiver<WebViewStartUpResult, WebViewStartupException> {
                override fun onResult(result: WebViewStartUpResult) {
                    if (Perf.trace()) Perf.log("webviewStartUp mainThreadMs=${result.totalTimeInUiThreadMillis}")
                }

                override fun onError(error: WebViewStartupException) {
                    if (Perf.trace()) Perf.log("webviewStartUp failed ${error.javaClass.simpleName}")
                }
            })
    }

    @JvmStatic fun supported() = has(WebViewFeature.WEB_MESSAGE_LISTENER) &&
        has(WebViewFeature.DOCUMENT_START_SCRIPT)

    @JvmStatic fun has(feature: String) = WebViewFeature.isFeatureSupported(feature)

    @JvmStatic fun providerVersion(activity: Activity): String {
        val info = WebViewCompat.getCurrentWebViewPackage(activity) ?: return "unknown"
        return "${info.packageName} ${info.versionName}"
    }
}
