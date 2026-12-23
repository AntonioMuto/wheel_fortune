package it.ruota.core

import java.text.Normalizer

data class Puzzle(val category: String, val text: String)

/** Lettera senza accento (È -> E), oppure null se il carattere non è una lettera. */
fun baseLetter(c: Char): Char? {
    val b = Normalizer.normalize(c.toString(), Normalizer.Form.NFD)[0].uppercaseChar()
    return if (b in 'A'..'Z') b else null
}

/**
 * Tabellone classico: 4 righe da 12, 14, 14 e 12 caselle.
 * Le caselle visibili ai client sono codificate in stringhe da 14 caratteri:
 * ' ' = casella inesistente, '.' = casella vuota, '_' = lettera coperta, altro = carattere scoperto.
 */
class Board(val puzzle: Puzzle) {
    private class Cell(val row: Int, val col: Int, val ch: Char, val base: Char?, var open: Boolean)

    private val cells: List<Cell>

    init {
        val rows = layout(puzzle.text.uppercase())
            ?: throw IllegalArgumentException("La frase non entra nel tabellone: ${puzzle.text}")
        cells = rows.flatMap { (row, line) ->
            val start = (COLS - line.length) / 2
            line.mapIndexedNotNull { i, ch ->
                if (ch == ' ') null
                else baseLetter(ch).let { Cell(row, start + i, ch, it, it == null) }
            }
        }
    }

    val hiddenCount: Int get() = cells.count { !it.open }
    val letterCount: Int get() = cells.count { it.base != null }

    fun hasHidden(filter: (Char) -> Boolean) = cells.any { !it.open && filter(it.base!!) }

    /** Scopre tutte le caselle con la lettera data e restituisce quante sono. */
    fun reveal(letter: Char): Int {
        val hit = cells.filter { !it.open && it.base == letter }
        hit.forEach { it.open = true }
        return hit.size
    }

    /** Scopre una sola casella a caso (round veloce). */
    fun revealRandom(rnd: java.util.Random) {
        val hidden = cells.filter { !it.open }
        if (hidden.isNotEmpty()) hidden[rnd.nextInt(hidden.size)].open = true
    }

    fun revealAll() = cells.forEach { it.open = true }

    /** Le lettere date riempiono, in ordine, le caselle ancora coperte. */
    fun isSolvedBy(letters: String) =
        letters.uppercase() == hiddenLetters()

    fun hiddenLetters() = cells.filter { !it.open }.map { it.base!! }.joinToString("")

    /** La frase come l'ha completata il concorrente, da mostrare quando sbaglia. */
    fun attempt(letters: String): String {
        val it = letters.uppercase().iterator()
        val sb = StringBuilder()
        var last: Cell? = null
        for (c in cells) {
            val l = last
            if (l != null && (l.row != c.row || c.col > l.col + 1)) sb.append(' ')
            sb.append(if (c.open) c.ch else if (it.hasNext()) it.next() else '_')
            last = c
        }
        return sb.toString()
    }

    fun encode(): List<String> {
        val grid = Array(WIDTHS.size) { r ->
            CharArray(COLS) { c -> if (WIDTHS[r] < COLS && (c == 0 || c == COLS - 1)) ' ' else '.' }
        }
        cells.forEach { grid[it.row][it.col] = if (it.open) it.ch else '_' }
        return grid.map { String(it) }
    }

    companion object {
        const val COLS = 14
        val WIDTHS = intArrayOf(12, 14, 14, 12)

        /** Va a capo senza spezzare le parole, usando meno righe possibile e bilanciandole. */
        fun layout(text: String): List<Pair<Int, String>>? {
            val words = text.trim().split(Regex("\\s+"))
            for (first in listOf(1 to 1, 1 to 2, 0 to 2, 0 to 3)) {
                val widths = (first.first..first.second).map { WIDTHS[it] }
                val best = breaks(words, widths)
                    .minByOrNull { lines -> lines.sumOf { it.length * it.length } } ?: continue
                return best.mapIndexed { i, l -> (first.first + i) to l }
            }
            return null
        }

        private fun breaks(words: List<String>, widths: List<Int>): List<List<String>> {
            if (widths.isEmpty()) return if (words.isEmpty()) listOf(emptyList()) else emptyList()
            val out = ArrayList<List<String>>()
            for (n in 1..words.size) {
                val line = words.take(n).joinToString(" ")
                if (line.length > widths[0]) break
                breaks(words.drop(n), widths.drop(1)).forEach { out.add(listOf(line) + it) }
            }
            return out
        }
    }
}
