package app.firsthand.platform

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.webkit.WebView
import android.webkit.WebViewClient
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json

/**
 * Loads a page the way the phone's own browser would, for publishers that refuse a plain HTTP request (bot checks, scripts that
 * build the page). A hidden WebView runs the page's scripts and passes the same checks a visit from Chrome does; once it holds
 * article paragraphs, the rendered HTML is handed back for the normal text extractor. Used only when a plain fetch was refused or
 * came back with no article, and only for a story the user opened. Images and media are not loaded.
 */
object WebFetch {
    private val one = Mutex() // one hidden browser at a time

    /** The rendered page, plus the first video stream (HLS preferred, else a plain file) its player asked for, if any. */
    class Result(val html: String, val stream: String?)

    private val mediaReq = Regex("(?i)\\.(m3u8|mp4|m4v|webm)(\\?|#|$)")
    private val adReq = Regex("(?i)(doubleclick|googlesyndication|imasdk|/ads?/|[/_.-]ads?[/_.-]|adserver|pubads|preroll|beacon|tracking)")

    suspend fun html(ctx: Context, url: String, timeoutMs: Long = 20_000, referer: String? = null): String? = fetch(ctx, url, timeoutMs, referer)?.html

    @SuppressLint("SetJavaScriptEnabled")
    suspend fun fetch(ctx: Context, url: String, timeoutMs: Long = 20_000, referer: String? = null): Result? = one.withLock {
        withContext(Dispatchers.Main) {
            withTimeoutOrNull(timeoutMs + 5_000) {
                suspendCancellableCoroutine<Result?> { cont ->
                    val handler = Handler(Looper.getMainLooper())
                    val web = WebView(ctx.applicationContext)
                    var finished = false
                    val media = java.util.concurrent.CopyOnWriteArrayList<String>()
                    fun stream() = media.firstOrNull { it.substringBefore('?').endsWith(".m3u8", true) } ?: media.firstOrNull()
                    fun finish(html: String?) {
                        if (finished) return
                        finished = true
                        handler.removeCallbacksAndMessages(null)
                        runCatching { web.stopLoading(); web.destroy() }
                        if (cont.isActive) cont.resume(html?.let { Result(it, stream()) })
                    }
                    var pollNow: () -> Unit = {} // set below: the client is built before poll() is declared
                    web.settings.apply {
                        javaScriptEnabled = true; domStorageEnabled = true
                        blockNetworkImage = true; mediaPlaybackRequiresUserGesture = false
                        allowFileAccess = false; allowContentAccess = false; javaScriptCanOpenWindowsAutomatically = false
                    }
                    // A script-built player asks for its stream by address; note it, so the story can play the video natively.
                    web.webViewClient = object : WebViewClient() {
                        // If the page's renderer dies (heavy, video-laden pages), Android kills the whole app unless this says it was handled.
                        override fun onRenderProcessGone(view: WebView, detail: android.webkit.RenderProcessGoneDetail): Boolean { finish(null); return true }
                        // The page has loaded: look for the article straight away instead of waiting for the next tick.
                        override fun onPageFinished(view: WebView, url: String?) { if (!finished) handler.post { pollNow() } }
                        override fun shouldInterceptRequest(view: WebView, request: android.webkit.WebResourceRequest): android.webkit.WebResourceResponse? {
                            val u = request.url.toString()
                            if (u.startsWith("http") && mediaReq.containsMatchIn(u) && !adReq.containsMatchIn(u) && u !in media && media.size < 20) media += u
                            return null
                        }
                    }
                    val started = SystemClock.uptimeMillis()
                    // Poll (quickly: most pages are readable as soon as they load) until the page holds a few real paragraphs (a bot check usually reloads into the article), or time runs out.
                    fun poll() {
                        if (finished) return
                        web.evaluateJavascript("(function(){var v=document.querySelectorAll('video');for(var i=0;i<v.length;i++){v[i].muted=true;try{var r=v[i].play();if(r&&r.catch)r.catch(function(){})}catch(e){}}})()", null)
                        web.evaluateJavascript(
                            "(function(){var n=0,p=document.querySelectorAll('p');for(var i=0;i<p.length;i++){if((p[i].innerText||'').length>60)n++}return n})()",
                        ) { r ->
                            val paragraphs = r?.trim('"')?.toIntOrNull() ?: 0
                            if (paragraphs >= 3 || (media.isNotEmpty() && SystemClock.uptimeMillis() - started > 4_000) || SystemClock.uptimeMillis() - started > timeoutMs) {
                                web.evaluateJavascript("document.documentElement.outerHTML") { html ->
                                    finish(html?.let { runCatching { Json.decodeFromString<String>(it) }.getOrNull() })
                                }
                            } else { handler.removeCallbacksAndMessages(null); handler.postDelayed({ poll() }, 400) }
                        }
                    }
                    pollNow = { poll() }
                    cont.invokeOnCancellation { handler.post { finish(null) } }
                    if (referer != null) web.loadUrl(url, mapOf("Referer" to referer)) else web.loadUrl(url)
                    handler.postDelayed({ poll() }, 600)
                }
            }
        }
    }
}
