package it.ruota.core

import java.util.Random
import kotlin.math.floor

/**
 * 25 spicchi tutti uguali, sempre nello stesso ordine.
 * L'angolo è la rotazione oraria della ruota; la freccia è fissa in alto.
 */
class Wheel(private val rnd: Random) {
    /** Movimento da animare sulla TV. */
    class Move(val id: Int, val kind: String, val from: Double, val to: Double, val ms: Long)

    var angle = 0.0
        private set
    var move: Move? = null
        private set
    private var ids = 0

    /** Cambia solo il punto di partenza: l'ordine degli spicchi non si tocca. */
    fun shuffle(): Move = go("shuffle", 1, SHUFFLE_MS)

    /** power 0..1 = quanto forte ha lanciato il concorrente: cambia giri e durata, non le probabilità. */
    fun spin(power: Double): Move {
        val p = if (power.isNaN()) 0.5 else power.coerceIn(0.0, 1.0)
        return go("spin", 3 + (p * 4).toInt(), 5000L + (p * 2500).toLong())
    }

    private fun go(kind: String, turns: Int, ms: Long): Move {
        val from = angle
        val seg = rnd.nextInt(SEGMENTS.size)
        // Mai a filo del bordo, così non ci sono dubbi su dove si è fermata.
        val target = mod360(-(seg + 0.12 + rnd.nextDouble() * 0.76) * STEP)
        val to = from + turns * 360 + mod360(target - from)
        angle = mod360(to)
        return Move(++ids, kind, from, to, ms).also { move = it }
    }

    fun current(): String = SEGMENTS[indexAt(angle)]

    companion object {
        const val PASS = "PASSA"
        const val BANKRUPT = "BANCAROTTA"
        const val MYSTERY = "500 ?"
        const val SHUFFLE_MS = 1100L

        /** Per cambiare i premi basta modificare questa lista: gli spicchi restano equidistanti. */
        val SEGMENTS = listOf(
            "2000", "300", "600", BANKRUPT, "400", "800", "200", "500",
            PASS, "700", "300", MYSTERY, PASS, "400", "600", "200", BANKRUPT,
            "500", "900", "300", "700", PASS, "400", "500", "800",
        )
        val STEP = 360.0 / SEGMENTS.size

        fun mod360(a: Double) = ((a % 360) + 360) % 360
        fun indexAt(angle: Double) = floor(mod360(-angle) / STEP).toInt() % SEGMENTS.size
    }
}
