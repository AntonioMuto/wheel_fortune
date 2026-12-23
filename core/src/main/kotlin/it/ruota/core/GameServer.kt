package it.ruota.core

import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import fi.iki.elonen.NanoHTTPD
import fi.iki.elonen.NanoWSD
import org.json.JSONObject
import java.io.IOException
import java.net.Inet4Address
import java.net.NetworkInterface
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit

/** Serve le pagine web e tiene i WebSocket di TV e telefoni, tutto sulla stessa porta. */
class GameServer(private val port: Int, private val engine: Engine) : NanoWSD(port) {
    /** Unico thread che tocca [engine] e [clients]. */
    private val loop: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor()
    private val clients = LinkedHashSet<Client>()
    private var url = ""
    private var lastTick = 0L
    private var urlCheck = 0L

    /** Solo per i test su PC. */
    var onChange: ((Engine) -> Unit)? = null

    fun launch() {
        start(SOCKET_TIMEOUT_MS, true)
        lastTick = System.nanoTime()
        loop.scheduleWithFixedDelay({ guarded(::step) }, 0, 100, TimeUnit.MILLISECONDS)
    }

    fun shutdown() {
        loop.shutdownNow()
        stop()
    }

    fun setPaused(on: Boolean) = post { engine.setPaused(on) }

    private fun post(block: () -> Unit) {
        try {
            loop.execute { guarded { block(); flush() } }
        } catch (_: java.util.concurrent.RejectedExecutionException) {
            // server in chiusura
        }
    }

    private fun guarded(block: () -> Unit) {
        // Un'eccezione non gestita fermerebbe per sempre il timer della partita.
        try { block() } catch (e: Exception) { e.printStackTrace() }
    }

    private fun step() {
        val now = System.nanoTime()
        val ms = (now - lastTick) / 1_000_000
        lastTick += ms * 1_000_000
        urlCheck -= ms
        if (urlCheck <= 0) {
            urlCheck = 3000
            val u = localIp()?.let { "http://$it:$port" } ?: ""
            if (u != url) { url = u; engine.dirty = true }
        }
        // Dopo una sospensione del dispositivo non bruciare i timer in un colpo solo.
        engine.tick(ms.coerceAtMost(500))
        flush()
    }

    private fun flush() {
        if (!engine.dirty) return
        engine.dirty = false
        clients.forEach { sendState(it) }
        onChange?.invoke(engine)
    }

    private fun sendState(c: Client) {
        if (c.ready) c.push(engine.state(c.tv, c.playerId).put("url", url).toString())
    }

    private fun receive(c: Client, msg: JSONObject) {
        val type = msg.optString("t")
        when (type) {
            "hello" -> {
                c.ready = true
                // Dalla rete si può guardare /tv, ma i comandi valgono solo sulla TV stessa.
                c.tv = msg.optString("role") == "tv" && c.local
                if (!c.tv) engine.byToken(msg.optString("token"))?.let { bind(c, it) }
                sendState(c)
            }
            "join" -> if (!c.tv && player(c) == null) {
                val p = engine.join(msg.optString("name"))
                if (p == null) c.push(JSONObject().put("t", "full").put("max", Engine.MAX_PLAYERS).toString())
                else {
                    bind(c, p)
                    c.push(JSONObject().put("t", "joined").put("token", p.token).toString())
                }
            }
            "leave" -> player(c)?.let { engine.remove(it.id) }
            in MANAGE -> if (c.tv || (player(c) != null && player(c)?.id == engine.host?.id)) engine.manage(msg)
            else -> player(c)?.let { engine.play(it.id, msg) }
        }
    }

    private fun player(c: Client) = engine.players.find { it.id == c.playerId }

    private fun bind(c: Client, p: Player) {
        c.playerId = p.id
        engine.setConnected(p.id, true)
    }

    private fun dropped(c: Client) {
        if (!clients.remove(c)) return
        c.sender.shutdown()
        val id = c.playerId ?: return
        if (clients.none { it.playerId == id }) engine.setConnected(id, false)
    }

    override fun openWebSocket(handshake: IHTTPSession): WebSocket = Client(handshake)

    private inner class Client(h: IHTTPSession) : WebSocket(h) {
        val local = h.remoteIpAddress.let { it.startsWith("127.") || it == "::1" || it == "0:0:0:0:0:0:0:1" }
        var tv = false
        var ready = false
        var playerId: Int? = null
        /** Un telefono lento non deve bloccare gli altri: ogni client ha la sua coda. */
        val sender: ExecutorService = Executors.newSingleThreadExecutor()

        fun push(text: String) {
            try {
                sender.execute { try { send(text) } catch (_: IOException) { post { dropped(this) } } }
            } catch (_: java.util.concurrent.RejectedExecutionException) {
                // client già chiuso
            }
        }

        override fun onOpen() = post { clients.add(this) }
        override fun onClose(code: WebSocketFrame.CloseCode?, reason: String?, byRemote: Boolean) = post { dropped(this) }
        override fun onPong(pong: WebSocketFrame?) {}
        override fun onException(e: IOException?) = post { dropped(this) }
        override fun onMessage(frame: WebSocketFrame) {
            val text = frame.textPayload ?: return
            if (text.length > 2000) return
            val msg = try { JSONObject(text) } catch (_: Exception) { return }
            if (msg.optString("t") == "ping") return push("{\"t\":\"pong\"}")
            post { receive(this, msg) }
        }
    }

    // ---------------------------------------------------------------- HTTP

    override fun serveHttp(session: IHTTPSession): Response {
        val path = when (session.uri) {
            "/" -> "/phone.html"
            "/tv" -> "/tv.html"
            "/qr.svg" -> return ok("image/svg+xml", qrSvg(session.parameters["u"]?.firstOrNull() ?: "").toByteArray())
            else -> session.uri
        }
        val mime = MIME[path.substringAfterLast('.')]
        val data = if (mime == null || ".." in path) null
        else GameServer::class.java.getResourceAsStream("/web$path")?.use { it.readBytes() }
        if (data == null) return newFixedLengthResponse(Response.Status.NOT_FOUND, "text/plain", "Pagina non trovata")
        return ok(mime!!, data)
    }

    private fun ok(mime: String, data: ByteArray): Response =
        newFixedLengthResponse(Response.Status.OK, mime, data.inputStream(), data.size.toLong()).apply {
            addHeader("Cache-Control", if (mime == "font/woff2") "max-age=86400" else "no-cache")
        }

    companion object {
        /** I client mandano un ping ogni 4 s: oltre questo tempo il telefono è considerato perso. */
        private const val SOCKET_TIMEOUT_MS = 15_000
        private val MANAGE = setOf("start", "settings", "pause", "next", "skip", "end", "lobby", "kick")
        private val MIME = mapOf(
            "html" to "text/html; charset=utf-8", "css" to "text/css; charset=utf-8",
            "js" to "application/javascript; charset=utf-8", "mp3" to "audio/mpeg", "json" to "application/json; charset=utf-8", "woff2" to "font/woff2", "svg" to "image/svg+xml",
        )

        /** Indirizzo della TV nella rete di casa. */
        fun localIp(): String? = try {
            NetworkInterface.getNetworkInterfaces().toList()
                .filter { it.isUp && !it.isLoopback && !it.isVirtual && !it.isPointToPoint }
                .flatMap { n -> n.inetAddresses.toList().filterIsInstance<Inet4Address>().map { n to it } }
                .filter { it.second.isSiteLocalAddress }
                .minByOrNull { (n, a) ->
                    val name = n.name.lowercase()
                    val base = if (name.startsWith("wlan") || name.startsWith("eth")) 0 else 10
                    base + if (a.hostAddress!!.startsWith("192.168.")) 0 else 1
                }?.second?.hostAddress
        } catch (_: Exception) {
            null
        }

        fun qrSvg(text: String): String {
            val m = QRCodeWriter().encode(
                text.take(200).ifEmpty { "-" }, BarcodeFormat.QR_CODE, 0, 0, mapOf(EncodeHintType.MARGIN to 2)
            )
            val d = StringBuilder()
            for (y in 0 until m.height) for (x in 0 until m.width) if (m.get(x, y)) d.append("M$x ${y}h1v1h-1z")
            return "<svg xmlns='http://www.w3.org/2000/svg' viewBox='0 0 ${m.width} ${m.height}' " +
                "shape-rendering='crispEdges'><path fill='#fff' d='M0 0h${m.width}v${m.height}H0z'/><path d='$d'/></svg>"
        }
    }
}
