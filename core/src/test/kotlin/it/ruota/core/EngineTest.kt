package it.ruota.core

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.util.Random

class EngineTest {
    private fun msg(t: String, vararg kv: Pair<String, Any>) = JSONObject().put("t", t).apply { kv.forEach { put(it.first, it.second) } }

    private fun game(text: String = "La torre di Pisa", players: Int = 3, normal: Int = 1, fast: Int = 0, seed: Long = 1): Engine {
        val e = Engine(listOf(Puzzle("Test", text)), Random(seed))
        repeat(players) { e.join("G${it + 1}") }
        e.manage(msg("settings", "normal" to normal, "fast" to fast))
        e.manage(msg("start"))
        return e
    }

    private fun Engine.until(vararg p: Phase, max: Int = 3000) {
        var n = 0
        while (phase !in p) { tick(100); assertTrue("bloccato in $phase", n++ < max) }
    }

    /** Fa girare la ruota finché [id] si ferma su un premio normale, o sul mistero. */
    private fun Engine.spinTo(id: Int, mystery: Boolean = false) {
        repeat(3000) {
            until(Phase.CHOOSE)
            val me = currentId!!
            play(me, msg("spin")); until(Phase.CONSONANT, Phase.NOTICE)
            if (phase == Phase.CONSONANT) {
                if (me == id && (wheel.current() == Wheel.MYSTERY) == mystery) return
                play(me, msg("letter", "l" to "Z")) // assente: passa il turno
            }
        }
        fail("mai lo spicchio cercato")
    }

    @Test fun `tutte le frasi entrano nel tabellone e non sono doppie`() {
        val all = loadPuzzles()
        assertTrue(all.size >= 150)
        assertEquals(all.size, all.map { it.text }.toSet().size)
        all.forEach { p ->
            val b = Board(p)
            assertEquals(4, b.encode().size)
            b.encode().forEach { assertEquals(14, it.length) }
            assertTrue(p.text, p.text.all { it.isLetter() || it in " ',?!" })
            b.revealAll()
            val shown = b.encode().joinToString(" ") { it.replace('.', ' ') }.trim().replace(Regex("\\s+"), " ")
            assertEquals(p.text.uppercase(), shown)
        }
    }

    @Test fun `ruota con un solo 2000 e spicchi raggiungibili in modo uniforme`() {
        fun n(x: String) = Wheel.SEGMENTS.count { it == x }
        assertEquals(listOf(25, 1, 1, 3, 2, 0), listOf(Wheel.SEGMENTS.size, n("2000"), n(Wheel.MYSTERY), n(Wheel.PASS), n(Wheel.BANKRUPT), n("1000")))
        val w = Wheel(Random(3))
        val hits = IntArray(Wheel.SEGMENTS.size)
        repeat(25000) {
            val from = w.angle
            val m = if (it % 2 == 0) w.spin(it % 11 / 10.0) else w.shuffle()
            assertEquals(from, m.from, 1e-9)
            assertTrue(m.to - m.from >= 360)
            assertEquals(Wheel.mod360(m.to), w.angle, 1e-6)
            hits[Wheel.indexAt(m.to)]++
        }
        hits.forEach { assertTrue("$it", it in 800..1200) }
    }

    @Test fun `lo shuffle cambia solo la partenza e non regala tempo`() {
        val e = game(); e.until(Phase.CHOOSE)
        val who = e.currentId!!; val a = e.wheel.angle; val segs = Wheel.SEGMENTS.toList()
        repeat(50) { e.tick(100) }
        e.play(who, msg("shuffle")); assertEquals(Phase.SHUFFLE, e.phase)
        e.play(who, msg("spin")); assertEquals(Phase.SHUFFLE, e.phase)
        e.until(Phase.CHOOSE)
        assertNotEquals(a, e.wheel.angle, 1e-6)
        assertEquals(segs, Wheel.SEGMENTS); assertEquals(who, e.currentId)
        assertTrue(e.state(false, who).getLong("timer") <= 15_000)
    }

    @Test fun `consonante presente paga valore per quantita`() {
        val e = game(); e.spinTo(1)
        val v = e.value
        e.play(1, msg("letter", "l" to "A")); assertEquals(Phase.CONSONANT, e.phase) // vocale non ammessa
        e.play(2, msg("letter", "l" to "R")); assertEquals(Phase.CONSONANT, e.phase) // non è il suo turno
        e.play(1, msg("letter", "l" to "R"))
        assertEquals(v * 2, e.players[0].round)
        e.until(Phase.CHOOSE); assertEquals(1, e.currentId)
    }

    @Test fun `consonante assente passa il turno`() {
        val e = game(); e.spinTo(1)
        e.play(1, msg("letter", "l" to "Z")); e.until(Phase.CHOOSE)
        assertEquals(2, e.currentId); assertEquals(0, e.players[0].round)
    }

    @Test fun `la vocale costa e serve averne i soldi`() {
        val e = game("Città è più è più è", 1); e.until(Phase.CHOOSE)
        e.play(1, msg("vowel")); assertEquals(Phase.CHOOSE, e.phase)
        e.players[0].round = 700
        e.play(1, msg("vowel")); assertEquals(Phase.VOWEL, e.phase)
        e.play(1, msg("back")); assertEquals(Phase.CHOOSE, e.phase); assertEquals(700, e.players[0].round)
        e.play(1, msg("vowel")); e.play(1, msg("letter", "l" to "E"))
        assertEquals(200, e.players[0].round)
        assertTrue(e.board!!.encode().joinToString("").contains("È")) // l'accento si vede
    }

    @Test fun `bancarotta azzera la manche ma non il totale`() {
        for (seed in 1L..200L) {
            val e = game(seed = seed, players = 2); e.until(Phase.CHOOSE)
            e.players[0].round = 900; e.players[0].total = 1500
            e.play(1, msg("spin")); e.until(Phase.CONSONANT, Phase.NOTICE)
            if (e.wheel.current() == Wheel.BANKRUPT) {
                assertEquals(0, e.players[0].round); assertEquals(1500, e.players[0].total)
                e.until(Phase.CHOOSE); assertEquals(2, e.currentId); return
            }
        }
        fail("mai bancarotta")
    }

    @Test fun `soluzione giusta incassa, sbagliata passa`() {
        val e = game(); e.until(Phase.CHOOSE)
        e.players[1].round = 1200; e.players[0].round = 800
        e.play(1, msg("solve")); e.play(1, msg("answer", "text" to "corta")); assertEquals(Phase.SOLVE, e.phase)
        e.play(1, msg("answer", "text" to "LATORREDIPISO")); e.until(Phase.CHOOSE); assertEquals(2, e.currentId)
        e.play(2, msg("solve")); e.play(2, msg("answer", "text" to "latorredipisa"))
        assertEquals(Phase.ROUND_END, e.phase)
        assertEquals(1200, e.players[1].total); assertEquals(0, e.players[0].total)
        e.manage(msg("next")); assertEquals(Phase.GAME_OVER, e.phase)
    }

    @Test fun `round veloce con prenotazione ed errore`() {
        val e = game(fast = 1); e.until(Phase.FAST_REVEAL)
        val h = e.board!!.hiddenCount
        repeat(26) { e.tick(100) }
        assertEquals(h - 1, e.board!!.hiddenCount)
        e.play(2, msg("buzz")); e.play(3, msg("buzz")); assertEquals(2, e.currentId)
        val frozen = e.board!!.hiddenCount
        repeat(100) { e.tick(100) }; assertEquals(frozen, e.board!!.hiddenCount)
        e.play(2, msg("answer", "text" to "Z".repeat(frozen))); e.until(Phase.FAST_REVEAL)
        e.play(2, msg("buzz")); assertEquals(Phase.FAST_REVEAL, e.phase)
        e.play(3, msg("buzz")); e.play(3, msg("answer", "text" to e.board!!.hiddenLetters()))
        assertEquals(700, e.players[2].total)
        e.until(Phase.CHOOSE); assertEquals(3, e.currentId) // chi vince il veloce parte
    }

    @Test fun `round veloce senza risposte finisce da solo`() {
        val e = game(fast = 1); e.until(Phase.FAST_REVEAL); e.until(Phase.ROUND_END)
        assertTrue(e.players.all { it.total == 0 })
    }

    @Test fun `cinque manche e cinque veloci alternati`() {
        val p = Engine.plan(5, 5)
        assertEquals(listOf(true, false, true, false, true, false, true, false, true, false), p)
        assertEquals(5, Engine.plan(3, 5).count { it }); assertEquals(3, Engine.plan(3, 0).size)
    }

    @Test fun `chi si disconnette o esce non blocca la partita`() {
        val e = game(); e.until(Phase.CHOOSE)
        e.setConnected(1, false); e.until(Phase.NOTICE); e.until(Phase.CHOOSE); assertEquals(2, e.currentId)
        e.remove(2); assertEquals(3, e.currentId); assertEquals(Phase.CHOOSE, e.phase)
        e.remove(3); e.remove(1); assertEquals(Phase.LOBBY, e.phase)
    }

    @Test fun `la soluzione non arriva mai ai telefoni prima della fine`() {
        val e = game("Meglio tardi che mai"); e.until(Phase.CHOOSE)
        assertFalse(e.state(false, 1).toString().contains("Meglio", true))
        e.play(1, msg("spin")); assertFalse(e.state(false, 1).getJSONObject("wheel").has("move"))
    }

    @Test fun `la pausa ferma tutto`() {
        val e = game(); e.until(Phase.CHOOSE); e.manage(msg("pause"))
        repeat(1000) { e.tick(100) }
        e.play(1, msg("spin")); assertEquals(Phase.CHOOSE, e.phase); assertEquals(1, e.currentId)
    }

    @Test fun `una lettera gia chiamata fa perdere il turno e non si vede da nessuna parte`() {
        val e = game(); e.spinTo(1); e.play(1, msg("letter", "l" to "R")); e.until(Phase.CHOOSE)
        val before = e.players[0].round
        assertFalse(e.state(false, 1).has("called")); assertFalse(e.state(true, null).has("called"))
        e.spinTo(1); val r = e.players[0].round
        e.play(1, msg("letter", "l" to "R"))
        assertEquals(Phase.NOTICE, e.phase); assertTrue(e.state(true, null).getJSONObject("notice").getString("text").contains("già"))
        assertEquals(r, e.players[0].round); assertTrue(before > 0)
        e.until(Phase.CHOOSE); assertEquals(2, e.currentId)
    }

    @Test fun `mistero lettera assente passa la mano`() {
        val e = game(); e.spinTo(1, mystery = true); e.play(1, msg("letter", "l" to "Z"))
        e.until(Phase.CHOOSE); assertEquals(2, e.currentId)
    }

    @Test fun `mistero soldi sicuri`() {
        val e = game(); e.spinTo(1, mystery = true); val r = e.players[0].round
        e.play(1, msg("letter", "l" to "R")); assertEquals(Phase.MYSTERY, e.phase)
        assertEquals(1000, e.state(false, 1).getInt("safe"))
        e.play(2, msg("safe")); assertEquals(Phase.MYSTERY, e.phase)
        e.play(1, msg("safe")); assertEquals(r + 1000, e.players[0].round)
        e.until(Phase.CHOOSE); assertEquals(1, e.currentId)
    }

    @Test fun `mistero carte tremila o bancarotta`() {
        var won = 0; var lost = 0
        for (seed in 1L..60L) {
            val e = game(seed = seed); e.spinTo(1, mystery = true); e.players[0].round = 900; e.players[0].total = 50
            e.play(1, msg("letter", "l" to "R")); e.play(1, msg("card", "n" to 0)); assertEquals(Phase.MYSTERY, e.phase)
            e.play(1, msg("risk")); assertEquals(Phase.CARDS, e.phase)
            assertFalse(e.state(true, null).has("bankruptCard")) // nessuno può sbirciare
            e.play(1, msg("card", "n" to seed.toInt() % 2)); assertEquals(Phase.CARD_SHOWN, e.phase)
            e.until(Phase.CHOOSE); assertEquals(50, e.players[0].total)
            if (e.currentId == 1) { won++; assertEquals(3900, e.players[0].round) } else { lost++; assertEquals(0, e.players[0].round) }
        }
        assertTrue("$won $lost", won > 15 && lost > 15)
    }

    @Test fun `chi e scollegato ha 15 secondi per rientrare`() {
        val e = game(); e.until(Phase.CHOOSE); repeat(100) { e.tick(100) }
        e.setConnected(1, false); repeat(145) { e.tick(100) }
        assertEquals(Phase.CHOOSE, e.phase); assertTrue(e.state(true, null).getLong("away") in 1..1000)
        e.setConnected(1, true); e.tick(100)
        assertFalse(e.state(true, null).has("away")); assertEquals(1, e.currentId)
        assertEquals(9_900L, e.state(true, null).getLong("timer")) // il tempo del turno era fermo
        // Se il turno arriva a chi è già scollegato, l'attesa parte comunque da 15 secondi.
        e.setConnected(2, false);
        e.until(Phase.NOTICE); e.until(Phase.CHOOSE); assertEquals(2, e.currentId)
        repeat(149) { e.tick(100) }; assertEquals(Phase.CHOOSE, e.phase)
        e.tick(100); assertEquals(Phase.NOTICE, e.phase); e.until(Phase.CHOOSE); assertEquals(3, e.currentId)
    }

    @Test fun `i round veloci valgono sempre 700`() {
        val e = game(normal = 1, fast = 3)
        val seen = ArrayList<Int>()
        while (e.phase != Phase.GAME_OVER) {
            e.until(Phase.INTRO, Phase.GAME_OVER)
            if (e.phase == Phase.INTRO) { val s = e.state(true, null); if (s.getBoolean("fast")) seen.add(s.getInt("fastPrize")); e.manage(msg("skip")); e.manage(msg("next")) }
        }
        assertEquals(listOf(700, 700, 700), seen)
    }

    private fun Engine.sound(key: String = "notice") = state(true, null).getJSONObject(key).getString("sound")

    @Test fun `ogni evento ha il suo suono`() {
        val e = game(); e.until(Phase.CHOOSE); assertEquals(20_000L, e.state(true, null).getLong("timer"))
        e.until(Phase.NOTICE); assertEquals("timeout", e.sound())
        e.spinTo(1); e.play(1, msg("letter", "l" to "Z")) // già chiamata oppure assente
        assertTrue(e.sound() in listOf("nolettera", ""))
        val seen = HashSet<String>()
        repeat(200) {
            e.until(Phase.CHOOSE); e.play(e.currentId!!, msg("spin")); e.until(Phase.CONSONANT, Phase.NOTICE)
            if (e.phase == Phase.NOTICE) { assertEquals(if (e.wheel.current() == Wheel.PASS) "passa" else "bancarotta", e.sound()); seen.add(e.sound()) }
        }
        assertEquals(setOf("passa", "bancarotta"), seen)
        e.until(Phase.CHOOSE); val id = e.currentId!!; e.play(id, msg("solve")); assertEquals(120_000L, e.state(true, null).getLong("timer"))
        e.play(id, msg("answer", "text" to e.board!!.hiddenLetters())); assertEquals("vittoria", e.sound("result"))
        val f = game(fast = 1); f.until(Phase.FAST_REVEAL); f.until(Phase.ROUND_END); assertEquals("timeout", f.sound("result"))
        val g = game(); g.spinTo(1); g.play(1, msg("letter", "l" to "W")); assertEquals("nolettera", g.sound())
    }

    @Test fun `i file audio ci sono per ogni categoria`() {
        val names = javaClass.getResourceAsStream("/web/audio/index.json")!!.reader().readText()
        for (k in listOf("bancarotta", "nolettera", "passa", "timeout", "vittoria")) assertTrue(k, names.contains(k + "_", true))
    }

    @Test fun `la voce si cambia anche in pausa ma il resto no`() {
        val e = game(normal = 3); e.until(Phase.CHOOSE); e.manage(msg("pause"))
        e.manage(msg("settings", "voice" to false, "normal" to 9))
        val s = e.state(true, null).getJSONObject("settings")
        assertFalse(s.getBoolean("voice")); assertEquals(3, s.getInt("normal")); assertTrue(e.paused)
        e.manage(msg("settings", "normal" to 9)); assertFalse(e.voice)
    }

    @Test fun `partite casuali complete non si bloccano mai`() {
        for (seed in 1L..150L) {
            val r = Random(seed)
            val e = Engine(loadPuzzles(), Random(seed))
            repeat(1 + r.nextInt(5)) { e.join("P$it") }
            e.manage(msg("settings", "normal" to 2, "fast" to 2)); e.manage(msg("start"))
            var n = 0
            while (e.phase != Phase.GAME_OVER && e.phase != Phase.LOBBY) {
                assertTrue("seed $seed bloccato in ${e.phase}", n++ < 60_000)
                val id = e.currentId ?: e.players[r.nextInt(e.players.size)].id
                when (r.nextInt(12)) {
                    0 -> e.play(id, msg("spin", "power" to r.nextDouble()))
                    1 -> e.play(id, msg("vowel"))
                    2 -> e.play(id, msg("solve"))
                    3 -> e.play(id, msg("shuffle"))
                    4, 5 -> e.play(id, msg("letter", "l" to ('A' + r.nextInt(26)).toString()))
                    6 -> e.play(id, msg(listOf("safe", "risk", "card")[r.nextInt(3)], "n" to r.nextInt(2)))
                    7 -> if (r.nextInt(6) == 0) e.play(id, msg("buzz"))
                    8 -> e.play(id, msg("answer", "text" to if (r.nextInt(8) == 0) e.board!!.hiddenLetters() else "Q".repeat(e.board!!.hiddenCount)))
                    9 -> if (r.nextInt(400) == 0) e.remove(id)
                    10 -> if (r.nextInt(50) == 0) e.setConnected(id, r.nextBoolean()) else e.players.forEach { e.setConnected(it.id, true) }
                }
                e.tick(200)
                assertTrue(e.players.all { it.round >= 0 && it.total >= 0 })
                e.state(true, null); e.state(false, id)
            }
        }
    }
}
