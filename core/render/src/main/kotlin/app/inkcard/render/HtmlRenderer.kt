package app.inkcard.render

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.view.View
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.WebViewAssetLoader
import java.io.ByteArrayInputStream
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

class RenderResult(
    val bitmap: Bitmap,
    /** Page height in CSS px (= card px); larger than the card height means the content overflowed. */
    val contentHeight: Int,
    val height: Int,
) {
    val overflowPx: Int get() = (contentHeight - height).coerceAtLeast(0)
}

class RenderTimeoutException : Exception("HTML render timed out")

/**
 * Offscreen WebView renderer (design §3.6). Model HTML is untrusted: no JavaScript, no file or content access,
 * no network; every request other than `appassets` gets an empty response.
 *
 * Call `WebView.enableSlowWholeDocumentDraw()` in `Application.onCreate` before any WebView is created.
 */
class HtmlRenderer(private val context: Context) {

    private val assets = WebViewAssetLoader.Builder()
        .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(context))
        .build()

    /**
     * Renders [html] (already wrapped by [HtmlShell]) to a [width]×[height] ARGB bitmap.
     * [settleMs] is a fallback for when the visual-state callback never fires (WebView not attached to a window).
     */
    suspend fun render(
        html: String,
        width: Int,
        height: Int,
        timeoutMs: Long = 10_000,
        settleMs: Long = 1_500,
    ): RenderResult = withContext(Dispatchers.Main.immediate) {
        val view = createView(width, height)
        try {
            withTimeout(timeoutMs) {
                awaitPageFinished(view, html)
                awaitVisualState(view, settleMs)
            }
            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            bitmap.eraseColor(Color.WHITE)
            view.draw(Canvas(bitmap))
            RenderResult(bitmap, view.contentHeight, height)
        } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
            throw RenderTimeoutException().apply { initCause(e) }
        } finally {
            view.stopLoading()
            view.destroy()
        }
    }

    private fun createView(width: Int, height: Int): WebView {
        val view = WebView(context)
        view.setLayerType(View.LAYER_TYPE_SOFTWARE, null)
        view.setBackgroundColor(Color.WHITE)
        // Unlike the viewport meta tag, this ignores screen density: 100 means one CSS px per physical pixel.
        view.setInitialScale(100)
        view.isVerticalScrollBarEnabled = false
        view.isHorizontalScrollBarEnabled = false
        with(view.settings) {
            javaScriptEnabled = false
            allowFileAccess = false
            allowContentAccess = false
            blockNetworkLoads = true
            blockNetworkImage = true
            useWideViewPort = true
            loadWithOverviewMode = true
            textZoom = 100
            setSupportZoom(false)
            builtInZoomControls = false
            offscreenPreRaster = true
            isAlgorithmicDarkeningAllowed = false
            setGeolocationEnabled(false)
            domStorageEnabled = false
        }
        view.measure(
            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY),
        )
        view.layout(0, 0, width, height)
        return view
    }

    private suspend fun awaitPageFinished(view: WebView, html: String) = suspendCancellableCoroutine { cont ->
        view.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(v: WebView, request: WebResourceRequest): WebResourceResponse =
                assets.shouldInterceptRequest(request.url) ?: EMPTY()

            override fun shouldOverrideUrlLoading(v: WebView, request: WebResourceRequest) = true

            override fun onPageFinished(v: WebView, url: String?) {
                if (cont.isActive) cont.resume(Unit)
            }
        }
        view.loadDataWithBaseURL(BASE_URL, html, "text/html", "utf-8", null)
    }

    /** Waits for the first frame that reflects the loaded DOM, or [settleMs] if the callback does not come. */
    private suspend fun awaitVisualState(view: WebView, settleMs: Long) = suspendCancellableCoroutine { cont ->
        val handler = Handler(Looper.getMainLooper())
        val fallback = Runnable { if (cont.isActive) cont.resume(Unit) }
        handler.postDelayed(fallback, settleMs)
        cont.invokeOnCancellation { handler.removeCallbacks(fallback) }
        view.postVisualStateCallback(1, object : WebView.VisualStateCallback() {
            override fun onComplete(requestId: Long) {
                handler.removeCallbacks(fallback)
                if (cont.isActive) cont.resume(Unit)
            }
        })
    }

    companion object {
        const val BASE_URL = "https://appassets.androidplatform.net/"

        @Suppress("FunctionName")
        private fun EMPTY() = WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
    }
}
