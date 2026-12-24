package it.ruota.core

import org.json.JSONArray
import org.json.JSONObject
import java.util.Random
import java.util.UUID

enum class Phase {
    LOBBY, INTRO,
    CHOOSE, SHUFFLE, SPIN, CONSONANT, VOWEL, SOLVE,
    /** Spicchio mistero: soldi sicuri o rischio, scelta della carta, carta scoperta. */
    MYSTERY, CARDS, CARD_SHOWN,
    NOTICE,
    FAST_REVEAL, FAST_ANSWER,
    ROUND_END, GAME_OVER
}

class Player(val id: Int, val token: String, val name: String, val color: Int) {
    var total = 0
    var round = 0
    var connected = true
    var offlineMs = 0L
    /** Ha già sbagliato in questo round veloce. */
    var locked = false
}

/**
 * Tutte le regole del gioco. Non conosce rete né Android e non è thread-safe:
 * chi la usa deve chiamarla sempre dallo stesso thread. Il tempo avanza solo con [tick].
 */
class Engine(
    private val puzzles: List<Puzzle>,
    private val rnd: Random = Random(),
    /** Frasi già giocate, per non ripeterle tra una partita e l'altra. */
    private val used: MutableSet<String> = HashSet(),
    private val onUsedChanged: (Set<String>) -> Unit = {},
) {
    /** [sound]: categoria dei file in assets/audio, vuota se non ce n'è una adatta. */
    private class Notice(val kind: String, val text: String, val sub: String, val sound: String)
    private class Result(val winner: Int?, val prize: Int, val solution: String, val sound: String)

    val players = ArrayList<Player>()
    val wheel = Wheel(rnd)

    var phase = Phase.LOBBY
        private set
    var paused = false
        private set
    /** true quando lo stato è cambiato e va rispedito ai client. */
    var dirty = true

    var normalRounds = 5
        private set
    var fastRounds = 5
        private set
    var revealMs = 2500
        private set

    /** Voce di Gerry Scotti durante gli eventi. */
    var voice = true
        private set

    var board: Board? = null
        private set
    var currentId: Int? = null
        private set
    var value = 0
        private set

    /** La ruota si è fermata sullo spicchio mistero. */
    private var mystery = false
    /** Quante lettere ha trovato chi è sul mistero. */
    private var mysteryCount = 0
    private var cardPicked = 0
    private var bankruptCard = 0
    /** Tempo rimasto a chi è di turno ma scollegato; 0 = nessuna attesa in corso. */
    private var awayLeft = 0L
    private var seq = 0
    private var timer = 0L
    private var timerTotal = 0L
    private var chooseLeft = 0L
    private var revealIn = 0L
    private var after: () -> Unit = {}
    private var notice: Notice? = null
    private var result: Result? = null
    private val called = sortedSetOf<Char>()
    private var plan: List<Boolean> = emptyList() // true = round veloce
    private var roundIndex = -1
    private var starterId: Int? = null
    private var fastWinnerId: Int? = null
    private var nextPlayerId = 1

    val current: Player? get() = players.find { it.id == currentId }
    val host: Player? get() = players.firstOrNull { it.connected } ?: players.firstOrNull()
    private val isFast: Boolean get() = plan.getOrElse(roundIndex) { false }
    private val fastNumber: Int get() = plan.take(roundIndex + 1).count { it }
    private val fastPrize: Int get() = if (isFast) FAST_PRIZE else 0

    // ---------------------------------------------------------------- giocatori

    fun join(rawName: String): Player? {
        if (players.size >= MAX_PLAYERS) return null
        val clean = rawName.replace(Regex("\\s+"), " ").trim().take(NAME_MAX).trim()
        if (clean.isEmpty()) return null
        var name = clean
        var n = 2
        while (players.any { it.name.equals(name, ignoreCase = true) }) name = "$clean ${n++}"
        val color = generateSequence(0) { it + 1 }.first { c -> players.none { it.color == c } }
        val p = Player(nextPlayerId++, UUID.randomUUID().toString(), name, color)
        players.add(p)
        dirty = true
        return p
    }

    fun byToken(token: String) = players.find { it.token == token }

    fun setConnected(id: Int, on: Boolean) {
        val p = players.find { it.id == id } ?: return
        if (p.connected != on) dirty = true
        p.connected = on
        p.offlineMs = 0
    }

    fun remove(id: Int) {
        val i = players.indexOfFirst { it.id == id }
        if (i < 0) return
        val wasCurrent = currentId == id
        // Il turno torna al precedente, così nextTurn() passa a chi veniva dopo.
        if (wasCurrent) currentId = players[(i - 1 + players.size) % players.size].id
        if (starterId == id) starterId = players[(i - 1 + players.size) % players.size].id
        players.removeAt(i)
        dirty = true
        if (phase == Phase.LOBBY) return
        if (players.isEmpty()) return toLobby()
        if (wasCurrent) when (phase) {
            in TURN_PHASES -> nextTurn()
            Phase.FAST_ANSWER -> resumeFast()
            Phase.INTRO -> currentId = players[i % players.size].id
            else -> {}
        }
    }

    // ---------------------------------------------------------------- comandi

    /** Mossa di un giocatore. Le mosse fuori turno o fuori fase vengono ignorate. */
    fun play(playerId: Int, msg: JSONObject) {
        if (paused) return
        val p = players.find { it.id == playerId } ?: return
        val type = msg.optString("t")
        if (type == "buzz") return buzz(p)
        if (p.id != currentId) return
        when (type) {
            "spin" -> if (phase == Phase.CHOOSE && consonantsLeft()) {
                val m = wheel.spin(msg.optDouble("power", 0.5))
                enter(Phase.SPIN, m.ms + 1200)
            }
            "shuffle" -> if (phase == Phase.CHOOSE) {
                chooseLeft = timer
                enter(Phase.SHUFFLE, wheel.shuffle().ms)
            }
            "vowel" -> if (phase == Phase.CHOOSE && canBuyVowel(p)) {
                chooseLeft = timer
                enter(Phase.VOWEL, LETTER_MS)
            }
            "solve" -> if (phase == Phase.CHOOSE) {
                chooseLeft = timer
                enter(Phase.SOLVE, SOLVE_MS)
            }
            "back" -> if (phase == Phase.VOWEL || phase == Phase.SOLVE) {
                // Tornare indietro non fa guadagnare tempo.
                chooseLeft = minOf(chooseLeft, timer).coerceAtLeast(5000)
                choose(fresh = false)
            }
            "letter" -> msg.optString("l").firstOrNull()?.let { letter(p, it.uppercaseChar()) }
            "safe" -> if (phase == Phase.MYSTERY) takeSafe(p)
            "risk" -> if (phase == Phase.MYSTERY) {
                bankruptCard = rnd.nextInt(2)
                enter(Phase.CARDS, LETTER_MS)
            }
            "card" -> if (phase == Phase.CARDS) showCard(msg.optInt("n").coerceIn(0, 1))
            "answer" -> answer(p, msg.optString("text"))
        }
    }

    /** Comandi di chi gestisce la partita: il telecomando della TV o il primo giocatore. */
    fun manage(msg: JSONObject) {
        when (msg.optString("t")) {
            "start" -> if (phase == Phase.LOBBY && players.isNotEmpty()) start()
            "settings" -> {
                // La voce si può cambiare sempre, il resto solo prima di iniziare.
                voice = msg.optBoolean("voice", voice)
                dirty = true
                if (phase != Phase.LOBBY) return
                normalRounds = msg.optInt("normal", normalRounds).coerceIn(1, 10)
                fastRounds = msg.optInt("fast", fastRounds).coerceIn(0, 10)
                revealMs = msg.optInt("reveal", revealMs).coerceIn(1000, 6000)
            }
            "pause" -> if (phase != Phase.LOBBY && phase != Phase.GAME_OVER) setPaused(!paused)
            "next" -> if (phase == Phase.ROUND_END && !paused) nextRound()
            "skip" -> if (phase !in listOf(Phase.LOBBY, Phase.GAME_OVER, Phase.ROUND_END)) {
                paused = false
                endRound(null, 0)
            }
            "end" -> if (phase != Phase.LOBBY && phase != Phase.GAME_OVER) gameOver()
            "lobby" -> if (phase == Phase.GAME_OVER) toLobby()
            "kick" -> remove(msg.optInt("id", -1))
        }
    }

    fun setPaused(on: Boolean) {
        if (phase == Phase.LOBBY || phase == Phase.GAME_OVER || paused == on) return
        paused = on
        dirty = true
    }

    // ---------------------------------------------------------------- tempo

    fun tick(ms: Long) {
        players.filter { !it.connected }.forEach { it.offlineMs += ms }
        if (phase == Phase.LOBBY) {
            players.filter { it.offlineMs > LOBBY_GRACE_MS }.forEach { remove(it.id) }
            return
        }
        if (paused || phase == Phase.GAME_OVER || players.none { it.connected }) return

        val p = current
        if (p != null && !p.connected && (phase in INPUT_PHASES || phase == Phase.FAST_ANSWER)) {
            // Il tempo del turno si ferma e parte l'attesa del rientro.
            if (awayLeft == 0L) {
                awayLeft = AWAY_MS
                dirty = true
            }
            awayLeft -= ms
            if (awayLeft <= 0) awayExpired(p)
            return
        }
        if (awayLeft != 0L) {
            awayLeft = 0
            dirty = true
        }

        if (phase == Phase.FAST_REVEAL && timerTotal == 0L) {
            revealIn -= ms
            if (revealIn <= 0) revealNext()
            return
        }
        timer -= ms
        if (timer <= 0) timeUp()
    }

    private fun awayExpired(p: Player) {
        if (phase == Phase.FAST_ANSWER) return wrongFast("${p.name} non è in linea", "Si riparte con le lettere")
        // La lettera l'aveva indovinata: i soldi sicuri del mistero restano suoi.
        if (phase == Phase.MYSTERY) p.round += value * mysteryCount
        pass("info", "${p.name} non è in linea", "Il turno passa")
    }

    private fun timeUp() {
        when (phase) {
            Phase.INTRO -> if (isFast) resumeFast() else choose()
            Phase.CHOOSE, Phase.CONSONANT, Phase.VOWEL, Phase.SOLVE ->
                pass("bad", "Tempo scaduto", "${current?.name ?: ""} perde il turno", "timeout")
            Phase.SHUFFLE -> choose(fresh = false)
            Phase.MYSTERY -> current?.let { takeSafe(it) } ?: nextTurn()
            Phase.CARDS -> showCard(rnd.nextInt(2))
            Phase.CARD_SHOWN -> applyCard()
            Phase.SPIN -> landed()
            Phase.NOTICE -> after()
            Phase.FAST_REVEAL -> endRound(null, 0, "timeout")
            Phase.FAST_ANSWER -> wrongFast("Tempo scaduto", "${current?.name ?: ""} non ha risposto", "timeout")
            Phase.ROUND_END -> nextRound()
            Phase.LOBBY, Phase.GAME_OVER -> {}
        }
    }

    private fun enter(p: Phase, ms: Long) {
        phase = p
        timer = ms
        timerTotal = ms
        seq++
        awayLeft = 0
        if (p != Phase.NOTICE) notice = null
        dirty = true
    }

    private fun announce(kind: String, text: String, sub: String, ms: Long, sound: String = "", then: () -> Unit) {
        notice = Notice(kind, text, sub, sound)
        after = then
        enter(Phase.NOTICE, ms)
    }

    private fun pass(kind: String, text: String, sub: String, sound: String = "") =
        announce(kind, text, sub, 2600, sound) { nextTurn() }

    // ---------------------------------------------------------------- partita

    private fun start() {
        plan = plan(normalRounds, fastRounds)
        roundIndex = -1
        starterId = null
        fastWinnerId = null
        players.forEach { it.total = 0; it.round = 0 }
        nextRound()
    }

    private fun toLobby() {
        paused = false
        board = null
        currentId = null
        result = null
        roundIndex = -1
        plan = emptyList()
        called.clear()
        players.forEach { it.total = 0; it.round = 0; it.locked = false }
        enter(Phase.LOBBY, 0)
    }

    private fun gameOver() {
        paused = false
        currentId = null
        result = null
        players.forEach { it.round = 0; it.locked = false }
        enter(Phase.GAME_OVER, 0)
    }

    private fun nextRound() {
        roundIndex++
        if (roundIndex >= plan.size) return gameOver()
        board = Board(draw())
        called.clear()
        result = null
        value = 0
        players.forEach { it.round = 0; it.locked = false }
        if (isFast) {
            currentId = null
        } else {
            // Chi ha vinto il round veloce parte per primo, altrimenti si va a rotazione.
            val winner = players.find { it.id == fastWinnerId }
            currentId = (winner ?: following(starterId))?.id
            starterId = currentId
            fastWinnerId = null
        }
        enter(Phase.INTRO, 4000)
    }

    private fun draw(): Puzzle {
        var pool = puzzles.filter { it.text !in used }
        if (pool.isEmpty()) {
            used.clear()
            pool = puzzles
        }
        return pool[rnd.nextInt(pool.size)].also {
            used.add(it.text)
            onUsedChanged(used)
        }
    }

    private fun endRound(winner: Player?, prize: Int, sound: String = "") {
        val b = board ?: return
        b.revealAll()
        winner?.let { it.total += prize }
        if (isFast) fastWinnerId = winner?.id
        players.forEach { it.round = 0; it.locked = false }
        currentId = null
        result = Result(winner?.id, prize, b.puzzle.text, if (winner != null) "vittoria" else sound)
        enter(Phase.ROUND_END, 14000)
    }

    // ---------------------------------------------------------------- manche con la ruota

    /** Il giocatore dopo quello dato, anche se scollegato: avrà qualche secondo per rientrare. */
    private fun following(id: Int?): Player? =
        if (players.isEmpty()) null else players[(players.indexOfFirst { it.id == id } + 1) % players.size]

    private fun nextTurn() {
        currentId = following(currentId)?.id
        choose()
    }

    private fun choose(fresh: Boolean = true) {
        value = 0
        mystery = false
        enter(Phase.CHOOSE, if (fresh) CHOOSE_MS else chooseLeft)
        timerTotal = CHOOSE_MS
    }

    private fun landed() {
        val p = current ?: return nextTurn()
        when (val seg = wheel.current()) {
            Wheel.PASS -> pass("pass", "Passa", "${p.name} perde il turno", "passa")
            Wheel.BANKRUPT -> {
                p.round = 0
                pass("bankrupt", "Bancarotta", "${p.name} perde i soldi della manche", "bancarotta")
            }
            else -> {
                mystery = seg == Wheel.MYSTERY
                value = if (mystery) MYSTERY_VALUE else seg.toInt()
                enter(Phase.CONSONANT, LETTER_MS)
            }
        }
    }

    private fun consonantsLeft() = board?.hasHidden { it !in VOWELS } ?: false
    private fun vowelsLeft() = board?.hasHidden { it in VOWELS } ?: false
    private fun canBuyVowel(p: Player) = p.round >= VOWEL_COST && vowelsLeft()

    private fun letter(p: Player, l: Char) {
        val b = board ?: return
        if (l !in 'A'..'Z') return
        val vowel = l in VOWELS
        if (phase != (if (vowel) Phase.VOWEL else Phase.CONSONANT)) return
        if (vowel) p.round -= VOWEL_COST
        // Le lettere uscite non vengono mostrate a nessuno: chi ne ripete una perde il turno.
        if (!called.add(l)) return pass("bad", "La $l è già stata chiamata", "${p.name} perde il turno")
        val n = b.reveal(l)
        if (n == 0) return pass("bad", "La $l non c'è", "${p.name} perde il turno", "nolettera")
        if (mystery && b.hiddenCount > 0) {
            mysteryCount = n
            return enter(Phase.MYSTERY, LETTER_MS)
        }
        val win = if (vowel) 0 else value * n
        p.round += win
        val times = if (n == 1) "C'è una $l" else "Ci sono $n $l"
        val sub = if (vowel) "Vocale pagata ${euro(VOWEL_COST)}" else "+${euro(win)} per ${p.name}"
        announce("good", times, sub, 1700L + n * 350) {
            // Tabellone completo a forza di lettere: la frase è sua.
            val who = current
            if (b.hiddenCount == 0 && who != null) endRound(who, maxOf(who.round, MIN_PRIZE)) else choose()
        }
    }

    // ---------------------------------------------------------------- spicchio mistero

    private fun takeSafe(p: Player) {
        val win = value * mysteryCount
        p.round += win
        announce("good", "Soldi sicuri", "+${euro(win)} per ${p.name}", 1900) { choose() }
    }

    private fun showCard(n: Int) {
        cardPicked = n
        enter(Phase.CARD_SHOWN, 2800)
    }

    private fun applyCard() {
        val p = current ?: return nextTurn()
        if (cardPicked == bankruptCard) {
            p.round = 0
            pass("bankrupt", "Bancarotta", "${p.name} perde i soldi della manche", "bancarotta")
        } else {
            p.round += MYSTERY_PRIZE
            announce("good", "Mistero vinto", "+${euro(MYSTERY_PRIZE)} per ${p.name}", 2200) { choose() }
        }
    }

    private fun answer(p: Player, text: String) {
        val b = board ?: return
        if (phase != Phase.SOLVE && phase != Phase.FAST_ANSWER) return
        if (text.length != b.hiddenCount) return
        val ok = b.isSolvedBy(text)
        if (phase == Phase.SOLVE) {
            if (ok) endRound(p, maxOf(p.round, MIN_PRIZE))
            else pass("bad", "Soluzione sbagliata", b.attempt(text))
        } else {
            if (ok) endRound(p, fastPrize) else wrongFast("Soluzione sbagliata", b.attempt(text))
        }
    }

    // ---------------------------------------------------------------- round veloci

    private fun buzz(p: Player) {
        if (phase != Phase.FAST_REVEAL || p.locked) return
        currentId = p.id
        enter(Phase.FAST_ANSWER, FAST_ANSWER_MS)
    }

    private fun wrongFast(text: String, sub: String, sound: String = "") {
        current?.locked = true
        announce("bad", text, sub, 2200, sound) { resumeFast() }
    }

    private fun resumeFast() {
        currentId = null
        if (players.all { it.locked }) return endRound(null, 0)
        enter(Phase.FAST_REVEAL, 0)
        revealIn = revealMs.toLong()
        if (fastStopped()) lastCall()
    }

    private fun fastStopped(): Boolean {
        val b = board ?: return true
        return b.hiddenCount <= maxOf(2, b.letterCount / 6)
    }

    private fun lastCall() {
        timer = LAST_CALL_MS
        timerTotal = LAST_CALL_MS
        dirty = true
    }

    private fun revealNext() {
        board?.revealRandom(rnd)
        revealIn = revealMs.toLong()
        dirty = true
        // Le ultime lettere restano coperte: conto alla rovescia finale per prenotarsi.
        if (fastStopped()) lastCall()
    }

    // ---------------------------------------------------------------- stato per i client

    fun state(tv: Boolean, playerId: Int?): JSONObject {
        val o = JSONObject()
        o.put("t", "state").put("phase", phase.name).put("seq", seq).put("paused", paused)
        o.put("timer", timer.coerceAtLeast(0)).put("timerTotal", timerTotal)
        o.put("roundNo", roundIndex + 1).put("rounds", plan.size).put("fast", isFast)
        o.put("fastNo", fastNumber).put("fastTotal", plan.count { it }).put("fastPrize", fastPrize)
        o.put("normalNo", roundIndex + 1 - fastNumber).put("normalTotal", plan.count { !it })
        o.put("vowelCost", VOWEL_COST).put("value", value)
        o.put("consonantsLeft", consonantsLeft()).put("vowelsLeft", vowelsLeft())
        o.put("mystery", mystery)
        if (phase == Phase.MYSTERY) o.put("safe", value * mysteryCount)
        if (phase == Phase.CARD_SHOWN) o.put("picked", cardPicked).put("bankruptCard", bankruptCard)
        if (awayLeft > 0) o.put("away", awayLeft).put("awayTotal", AWAY_MS)
        o.put("current", currentId ?: 0).put("host", host?.id ?: 0).put("me", playerId ?: 0)
        o.put("settings", JSONObject().put("normal", normalRounds).put("fast", fastRounds).put("reveal", revealMs).put("voice", voice))
        board?.let {
            o.put("category", it.puzzle.category)
            o.put("rows", JSONArray(it.encode()))
        }
        val ps = JSONArray()
        players.forEach {
            ps.put(
                JSONObject().put("id", it.id).put("name", it.name).put("color", it.color)
                    .put("total", it.total).put("round", it.round).put("on", it.connected).put("locked", it.locked)
            )
        }
        o.put("players", ps)
        notice?.let { o.put("notice", JSONObject().put("kind", it.kind).put("text", it.text).put("sub", it.sub).put("sound", it.sound)) }
        result?.let {
            o.put("result", JSONObject().put("winner", it.winner ?: 0).put("prize", it.prize).put("solution", it.solution).put("sound", it.sound))
        }
        val w = JSONObject().put("segments", JSONArray(Wheel.SEGMENTS))
        val m = wheel.move
        // Mentre gira, solo la TV sa dove si fermerà.
        if (tv && m != null) {
            w.put("move", JSONObject().put("id", m.id).put("kind", m.kind).put("from", m.from).put("to", m.to).put("ms", m.ms))
        }
        w.put("angle", if (phase == Phase.SPIN && !tv) m?.from ?: 0.0 else wheel.angle)
        o.put("wheel", w)
        return o
    }

    companion object {
        /** Unico punto in cui è fissato il limite: il resto del gioco non dipende da questo numero. */
        const val MAX_PLAYERS = 12
        const val NAME_MAX = 12
        const val VOWEL_COST = 500
        const val MIN_PRIZE = 500
        const val FAST_PRIZE = 700
        const val MYSTERY_VALUE = 500
        const val MYSTERY_PRIZE = 3000
        const val CHOOSE_MS = 20_000L
        const val LETTER_MS = 25_000L
        const val SOLVE_MS = 120_000L
        const val FAST_ANSWER_MS = 85_000L
        const val LAST_CALL_MS = 12_000L
        const val AWAY_MS = 15_000L
        const val LOBBY_GRACE_MS = 30_000L
        const val VOWELS = "AEIOU"
        private val INPUT_PHASES = setOf(
            Phase.CHOOSE, Phase.CONSONANT, Phase.VOWEL, Phase.SOLVE, Phase.MYSTERY, Phase.CARDS
        )
        private val TURN_PHASES = INPUT_PHASES + setOf(Phase.SHUFFLE, Phase.SPIN, Phase.CARD_SHOWN)

        fun euro(n: Int) = n.toString().reversed().chunked(3).joinToString(".").reversed() + " €"

        /** Distribuisce i round veloci tra le manche; a parità il veloce viene prima. */
        fun plan(normal: Int, fast: Int): List<Boolean> =
            ((0 until fast).map { (it + 0.5) / fast to true } + (0 until normal).map { (it + 0.5) / normal to false })
                .sortedBy { it.first }.map { it.second }
    }
}
