package it.ruota.tv

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.os.Bundle
import android.view.View
import android.view.WindowManager
import android.webkit.JavascriptInterface
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import it.ruota.core.Engine
import it.ruota.core.GameServer
import it.ruota.core.loadPuzzles
import java.io.IOException

/** Avvia il server del gioco e mostra il tabellone a tutto schermo. */
class MainActivity : Activity() {
    private var server: GameServer? = null
    private lateinit var web: WebView

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        web = WebView(this)
        web.setBackgroundColor(getColor(R.color.studio))
        web.settings.apply {
            javaScriptEnabled = true
            mediaPlaybackRequiresUserGesture = false
            textZoom = 100
        }
        web.addJavascriptInterface(Bridge(), "RuotaTv")
        setContentView(web)
        web.requestFocus()

        val port = startServer()
        if (port == null) {
            web.loadData("<h1 style='color:white'>Le porte 8080-8090 sono occupate. Riavvia la TV e riprova.</h1>", "text/html", "utf-8")
            return
        }
        val url = "http://127.0.0.1:$port/tv"
        web.webViewClient = object : WebViewClient() {
            override fun onReceivedError(v: WebView, r: WebResourceRequest, e: WebResourceError) {
                if (r.isForMainFrame) v.postDelayed({ v.loadUrl(url) }, 1000)
            }
        }
        web.loadUrl(url)
    }

    private fun startServer(): Int? {
        val prefs = getSharedPreferences("ruota", Context.MODE_PRIVATE)
        val used = HashSet(prefs.getStringSet("frasi_usate", emptySet())!!)
        val engine = Engine(loadPuzzles(), used = used, onUsedChanged = {
            prefs.edit().putStringSet("frasi_usate", HashSet(it)).apply()
        })
        for (port in 8080..8090) {
            try {
                server = GameServer(port, engine).also { it.launch() }
                return port
            } catch (_: IOException) {
                // porta occupata da un'altra app: prova la successiva
            }
        }
        return null
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        @Suppress("DEPRECATION")
        if (hasFocus) web.systemUiVisibility = View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
            View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
            View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
            View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
    }

    /** Il tasto Indietro apre il menu della partita, da cui si può anche uscire. */
    @Deprecated("Deprecated in Java")
    override fun onBackPressed() = web.evaluateJavascript("window.onTvBack && onTvBack()", null)

    override fun onPause() {
        super.onPause()
        server?.setPaused(true)
    }

    override fun onDestroy() {
        server?.shutdown()
        web.destroy()
        super.onDestroy()
    }

    private inner class Bridge {
        @JavascriptInterface
        fun exit() = runOnUiThread { finish() }
    }
}
