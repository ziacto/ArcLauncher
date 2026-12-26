package dev.arc.launcher.ui.zim

import android.net.Uri
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import dev.arc.launcher.data.zim.ZimLibrary
import java.io.ByteArrayInputStream

/**
 * Serves a ZIM pack to the article WebView and keeps the page offline.
 *
 * Articles load from `https://andy-zim.invalid/<packId>/<namespace>/<path>` (".invalid" can never resolve), so the
 * pack's own relative links, stylesheets and images all come back here through [shouldInterceptRequest] and are read
 * from the ZIM. Every other request (http, https on any other host, ws, …) gets an empty 403 — articles never reach
 * the network. Links to other sites open in the browser, and only when the user tapped them.
 */
class ZimWebClient(
    private val library: ZimLibrary,
    /** Reader CSS (theme colours) injected into every HTML page. */
    private val css: () -> String,
    private val onExternalLink: (Uri) -> Unit,
    /** Called on the main thread when the shown article changes. */
    private val onPage: (packId: String, path: String) -> Unit = { _, _ -> },
) : WebViewClient() {

    override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest): WebResourceResponse =
        serve(request.url, request.isForMainFrame)

    /** The response for [url]: ZIM content for reader URLs, an empty 403 for everything else. */
    fun serve(url: Uri, mainFrame: Boolean = false): WebResourceResponse {
        val (packId, path) = parse(url) ?: return blocked()
        return try {
            val reader = library.reader(packId) ?: return notFound()
            val entry = reader.find(path) ?: return notFound()
            if (entry.isRedirect && mainFrame) {
                // Load the target's own URL so its relative links resolve; a 0-second refresh needs no JavaScript.
                val target = reader.resolve(entry) ?: return notFound()
                return html("<!doctype html><meta http-equiv=\"refresh\" content=\"0; url=${escape(urlFor(packId, target.fullPath))}\">")
            }
            val e = reader.resolve(entry) ?: return notFound()
            val mime = e.mimeType ?: "application/octet-stream"
            if (e.isHtml) {
                html(inject(reader.readBlob(e, 32 shl 20).toString(Charsets.UTF_8), css()))
            } else {
                val blob = reader.openBlob(e)
                val base = mime.substringBefore(';').trim()
                val charset = if (base.startsWith("text/") || base.endsWith("javascript") || base.endsWith("json")) "utf-8" else null
                WebResourceResponse(base, charset, 200, "OK", mapOf("Cache-Control" to "max-age=3600"), blob)
            }
        } catch (e: Throwable) {
            // A broken pack can also end in an Error (a cluster too big for memory, a native decoder fault): the WebView
            // thread must survive it, so the page just reads as missing.
            if (e is VirtualMachineError && e !is OutOfMemoryError) throw e
            notFound()
        }
    }

    override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest): Boolean {
        val u = request.url
        if (parse(u) != null) return false
        if (request.hasGesture() && u.scheme in setOf("http", "https", "mailto", "geo", "tel")) onExternalLink(u)
        return true
    }

    override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
        parse(Uri.parse(url ?: return))?.let { (p, path) -> onPage(p, path) }
    }

    companion object {
        const val HOST = "andy-zim.invalid"

        /** The reader URL of [path] ("C/Foo") in pack [packId]. */
        fun urlFor(packId: String, path: String): String =
            "https://$HOST/$packId/" + path.split('/').joinToString("/") { Uri.encode(it) }

        /** (packId, "<ns>/<path>") for a reader URL, URL-decoded as the ZIM spec requires; null for anything else. */
        fun parse(url: Uri): Pair<String, String>? {
            if (url.scheme != "https" || url.host != HOST) return null
            val p = url.path?.removePrefix("/") ?: return null
            val slash = p.indexOf('/')
            if (slash <= 0 || slash == p.length - 1) return null
            return p.substring(0, slash) to p.substring(slash + 1)
        }

        /** Adds the viewport and reader stylesheet to [html], right after <head> (or at the start). */
        fun inject(html: String, css: String): String {
            val tag = "<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\"><style id=\"andy-reader\">$css</style>"
            val head = Regex("<head\\b[^>]*>", RegexOption.IGNORE_CASE).find(html)
            return if (head != null) html.substring(0, head.range.last + 1) + tag + html.substring(head.range.last + 1) else tag + html
        }

        /**
         * Reader stylesheet: the launcher theme's background, text and accent; readable width; images and tables that
         * fit the phone. On dark themes every block's background is cleared so infoboxes don't stay white.
         */
        fun readerCss(bg: Int, text: Int, dim: Int, accent: Int, dark: Boolean): String {
            fun hex(c: Int) = "#%06x".format(c and 0xFFFFFF)
            val darkRules = if (dark) {
                "body *{background-color:transparent!important;color:inherit!important;border-color:${hex(dim)}55!important}" +
                    "img[src$='.svg'],img.mwe-math-fallback-image-inline,img.mwe-math-fallback-image-display{background:#f4f4f4!important;border-radius:3px}"
            } else ""
            return "html,body{background:${hex(bg)}!important;color:${hex(text)}!important}" +
                "body{max-width:760px;margin:0 auto!important;padding:8px 16px 64px!important;line-height:1.55;" +
                "font-family:sans-serif;overflow-wrap:break-word}" +
                darkRules +
                "a,a *{color:${hex(accent)}!important}" +
                "img,video{max-width:100%!important;height:auto!important}" +
                "table{display:block;overflow-x:auto;max-width:100%}pre{white-space:pre-wrap}"
        }

        private fun escape(s: String) = s.replace("&", "&amp;").replace("\"", "&quot;").replace("<", "&lt;")

        private fun html(body: String) =
            WebResourceResponse("text/html", "utf-8", 200, "OK", emptyMap(), ByteArrayInputStream(body.toByteArray()))

        private fun notFound() = WebResourceResponse(
            "text/html", "utf-8", 404, "Not found", emptyMap(),
            ByteArrayInputStream("<p style=\"font-family:sans-serif\">This page isn't in the offline pack.</p>".toByteArray()),
        )

        private fun blocked() = WebResourceResponse("text/plain", "utf-8", 403, "Offline", emptyMap(), ByteArrayInputStream(ByteArray(0)))
    }
}
