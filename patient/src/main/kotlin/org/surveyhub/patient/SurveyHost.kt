package org.surveyhub.patient

import android.annotation.SuppressLint
import android.app.AlertDialog
import android.content.Context
import android.util.Log
import android.webkit.ConsoleMessage
import android.webkit.JsResult
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import androidx.webkit.WebViewAssetLoader
import androidx.webkit.WebViewClientCompat

private const val DOMAIN = "appassets.androidplatform.net"

/**
 * Builds the WebView that shows the survey renderer. Everything is served from
 * the APK's assets over a virtual https origin (no network access):
 *
 *   https://appassets.androidplatform.net/static/web/survey.html   renderer
 *   https://appassets.androidplatform.net/static/surveys/<CODE>.json   definitions
 */
@SuppressLint("SetJavaScriptEnabled")
fun buildSurveyWebView(context: Context, bridge: KioskBridge): WebView {
    val web = WebView(context)
    web.settings.javaScriptEnabled = true
    web.settings.domStorageEnabled = true
    web.settings.allowFileAccess = false
    web.addJavascriptInterface(bridge, "AndroidKiosk")

    val assetLoader = WebViewAssetLoader.Builder()
        .setDomain(DOMAIN)
        .addPathHandler("/static/", WebViewAssetLoader.AssetsPathHandler(context))
        .build()

    web.webViewClient = object : WebViewClientCompat() {
        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? =
            assetLoader.shouldInterceptRequest(request.url)
    }

    // Without a WebChromeClient the WebView silently swallows confirm() (it
    // returns false), which would dead-end the "Finish" button. Show the
    // dialogs natively and forward console output to logcat.
    web.webChromeClient = object : WebChromeClient() {
        override fun onJsConfirm(view: WebView?, url: String?, message: String?, result: JsResult): Boolean {
            AlertDialog.Builder(context)
                .setMessage(message)
                .setPositiveButton(android.R.string.ok) { _, _ -> result.confirm() }
                .setNegativeButton(android.R.string.cancel) { _, _ -> result.cancel() }
                .setOnCancelListener { result.cancel() }
                .show()
            return true
        }

        override fun onJsAlert(view: WebView?, url: String?, message: String?, result: JsResult): Boolean {
            AlertDialog.Builder(context)
                .setMessage(message)
                .setPositiveButton(android.R.string.ok) { _, _ -> result.confirm() }
                .setOnCancelListener { result.confirm() }
                .show()
            return true
        }

        override fun onConsoleMessage(msg: ConsoleMessage): Boolean {
            Log.i("SurveyWeb", "${msg.message()} @${msg.sourceId()}:${msg.lineNumber()}")
            return true
        }
    }

    web.loadUrl("https://$DOMAIN/static/web/survey.html")
    return web
}
