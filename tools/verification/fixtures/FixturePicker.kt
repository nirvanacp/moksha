    companion object { private var recreated = false }

    @Deprecated("Disposable picker")
    override fun startActivityForResult(intent: android.content.Intent, requestCode: Int, options: android.os.Bundle?) {
        if (intent.action != android.content.Intent.ACTION_OPEN_DOCUMENT)
            return super.startActivityForResult(intent, requestCode, options)
        if (intent.getStringArrayExtra(android.content.Intent.EXTRA_MIME_TYPES)?.contains("image/gif") == true) {
            window.decorView.post {
                if (recreated) activityResultRegistry.dispatchResult(requestCode, RESULT_CANCELED, null)
                else {
                    recreated = true
                    recreate()
                }
            }
            return
        }
        val image = java.io.File(cacheDir, "test-images/picker.png")
        image.parentFile!!.mkdirs()
        image.outputStream().use {
            android.graphics.Bitmap.createBitmap(8, 8, android.graphics.Bitmap.Config.ARGB_8888)
                .compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
        }
        val uri = androidx.core.content.FileProvider.getUriForFile(this, packageName + ".fixture", image)
        fun page(v: android.view.View): android.webkit.WebView? = when (v) {
            is android.webkit.WebView -> v
            is android.view.ViewGroup -> (0 until v.childCount).firstNotNullOfOrNull { page(v.getChildAt(it)) }
            else -> null
        }
        window.decorView.post {
            checkNotNull(page(window.decorView)).evaluateJavascript("document.body.dataset.owner='second'") {
                check(activityResultRegistry.dispatchResult(requestCode, RESULT_OK, android.content.Intent().setData(uri)))
            }
        }
    }
