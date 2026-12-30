package drum.app

import android.annotation.SuppressLint
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import org.json.JSONObject

/**
 * alphaTab chart in a WebView (assets/chart.html). Calls into the page are
 * queued until the page has loaded.
 */
class ChartView internal constructor(private val web: WebView) {
    private var ready = false
    private val pending = ArrayList<String>()

    internal fun onPageReady() {
        ready = true
        pending.forEach { web.evaluateJavascript(it, null) }
        pending.clear()
    }

    private fun js(code: String) {
        if (ready) web.evaluateJavascript(code, null) else pending += code
    }

    fun render(alphaTex: String) = js("renderTex(${JSONObject.quote(alphaTex)})")
    fun setTick(tick: Int) = js("setTick($tick)")
    /** Early/late/miss marks of one replay pass, from TakeReview.chartMarksJson(). */
    fun setMarks(json: String) = js("setMarks($json)")
    /** Highlight one grid step while editing, or nothing. */
    fun setSelection(tick: Int?) = js("setSelection($tick)")
    fun setLoopBars(startBar: Int?, endBar: Int?) =
        js(if (startBar == null || endBar == null) "setLoop(0, null)" else "setLoop($startBar, $endBar)")
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun ChartWebView(
    modifier: Modifier = Modifier,
    onBeatTapped: (tick: Int) -> Unit,
    onReady: (ChartView) -> Unit,
) {
    val holder = remember { arrayOfNulls<ChartView>(1) }
    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            WebView(ctx).apply {
                settings.javaScriptEnabled = true
                settings.allowFileAccess = true
                val view = ChartView(this)
                holder[0] = view
                addJavascriptInterface(object {
                    @JavascriptInterface
                    fun onBeatTapped(tick: Int) = post { onBeatTapped(tick) }

                    @JavascriptInterface
                    fun onRendered(bars: Int) = Unit
                }, "DrumBridge")
                webViewClient = object : WebViewClient() {
                    override fun onPageFinished(v: WebView?, url: String?) {
                        view.onPageReady()
                    }
                }
                loadUrl("file:///android_asset/chart.html")
                onReady(view)
            }
        },
    )
    DisposableEffect(Unit) { onDispose { holder[0] = null } }
}
