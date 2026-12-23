package it.ruota.core

/** Puzzle nel file frasi.txt: una riga per frase, "Definizione|Frase". */
fun loadPuzzles(): List<Puzzle> =
    Engine::class.java.getResourceAsStream("/frasi.txt")!!.bufferedReader(Charsets.UTF_8).readLines()
        .filter { it.isNotBlank() && !it.startsWith("#") }
        .map { it.split("|", limit = 2).let { (c, t) -> Puzzle(c.trim(), t.trim()) } }

/** Per provare il gioco su PC senza TV: ./gradlew :core:run e poi http://localhost:8080/tv */
fun main(args: Array<String>) {
    val port = args.firstNotNullOfOrNull { it.toIntOrNull() } ?: 8080
    // Per provare lo spicchio speciale senza aspettarlo: la ruota si ferma sempre lì.
    val rnd = if ("--mistero" !in args) java.util.Random() else object : java.util.Random() {
        override fun nextInt(bound: Int) =
            if (bound == Wheel.SEGMENTS.size) Wheel.SEGMENTS.indexOf(Wheel.MYSTERY) else super.nextInt(bound)
    }
    val server = GameServer(port, Engine(loadPuzzles(), rnd))
    if ("--debug" in args) server.onChange = { e -> println("${e.phase} hidden=${e.board?.hiddenLetters()}"); System.out.flush() }
    server.launch()
    println("TV:       http://localhost:$port/tv")
    println("Telefoni: http://${GameServer.localIp() ?: "localhost"}:$port")
    Thread.currentThread().join()
}
