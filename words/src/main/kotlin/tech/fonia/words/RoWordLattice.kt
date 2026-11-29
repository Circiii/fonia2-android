package tech.fonia.words

import kotlin.math.max
import kotlin.math.min

/**
 * How well the recogniser's frames fit the asked word, said any way a child may say it. The word's letters make a
 * small graph: the practised sound may be any of its usual substitutes or left out, the other letters may take a
 * child's usual swaps at a cost, vowels may lose their marks at a cost. The graph is spelt in the model's own pieces
 * and the best CTC path through it is found over all the frames (Viterbi), each frame scored against the piece the
 * model liked best there. 0 means the word is exactly what the model heard; every unit below is a log-probability
 * the word had to pay. Frames before and after the word cost at most [Costs.outside] each, so a breath or an „ă”
 * beside it does not count against it, but another word in its place does.
 *
 * Port of iOS `RoWordLattice` (FoniaPhones/RoWordLattice.swift), same costs. Measured there on the app's 175 words
 * (synthetic and recorded, ESC-50 coughs, hums and fillers) with [OtherWord]'s bars, against the letter check it
 * replaces: words within two letters of the asked one taken for it 34 % → 9 %, any other word 1.2 % → 0.3 %, hums and
 * fillers 2.7 % → 0.7 %, coughs 0.5 % → 0.1 %. Asked words heard 97 % → 97 % synthetic, 94 % → 92 % recorded, and with
 * the practised sound swapped 83 % → 89 %.
 *
 * [sound] as the content names it (s, ș, z, j, ț, ce, ge, r, l). [asked] may hold several words.
 */
class RoWordLattice(asked: String, sound: String, pieces: Pieces, costs: Costs = Costs.standard) {
    data class Costs(
        /** A letter that is not the practised sound said the way children often say it („gâscă” as „dâscă”), or an R or L left out. */
        val otherLetter: Double = 2.0,
        /** The practised sound left out („ac” for „rac”): an attempt, nearly free. */
        val droppedTarget: Double = 0.5,
        /** A vowel heard with another mark (a, ă, â; î, i): the recogniser often writes „casa” for „casă”. */
        val vowelMark: Double = 0.3,
        /** The most one frame before or after the word may cost. */
        val outside: Double = 2.5,
    ) {
        companion object {
            val standard = Costs()

            /**
             * A word spelt as it is written, vowel marks aside: what another word must fit to win over the asked one
             * ([RoRivalWords]). No swaps, nothing left out.
             */
            val spelled = Costs(otherLetter = Double.POSITIVE_INFINITY, droppedTarget = Double.POSITIVE_INFINITY)
        }
    }

    /** The model's pieces by their text, and the longest one. */
    class Pieces(vocabulary: RoAsrVocabulary) {
        val id: Map<String, Int>
        val longest: Int = vocabulary.tokens.maxOfOrNull { it.length } ?: 1
        val blank: Int = vocabulary.blank

        init {
            val byText = HashMap<String, Int>()
            for ((i, token) in vocabulary.tokens.withIndex()) byText.putIfAbsent(token, i)
            id = byText
        }

        companion object {
            /** The pieces packed with this module, read once. */
            val bundled: Pieces? by lazy { runCatching { Pieces(RoAsrVocabulary.bundled()) }.getOrNull() }
        }
    }

    // States: one per graph node (the blank between pieces) and one per piece arc. Edges carry minus their cost.
    private val symbols: IntArray
    private val outsideStates: BooleanArray
    private val startStates: IntArray
    private val startCosts: DoubleArray
    private val finals: IntArray
    private val edgeFrom: IntArray
    private val edgeTo: IntArray
    private val edgeWeight: DoubleArray
    private val blank: Int = pieces.blank
    private val outside: Double = costs.outside

    init {
        val letters = WordMatcher.words(asked).joinToString(WORD_START.toString())
        val graph = letterGraph(letters, sound, costs)
        val final = graph.final
        val nodes = graph.nodes
        val arcs = pieceArcs(graph.edges, nodes, pieces)
        val symbols = ArrayList<Int>()
        repeat(nodes) { symbols += pieces.blank }
        val outsideStates = ArrayList<Boolean>()
        repeat(nodes) { outsideStates += it == 0 || it == final }
        val startStates = arrayListOf(0)
        val startCosts = arrayListOf(0.0)
        val finals = arrayListOf(final)
        val from = ArrayList<Int>()
        val to = ArrayList<Int>()
        val weight = ArrayList<Double>()
        fun edge(a: Int, b: Int, cost: Double) {
            from += a
            to += b
            weight += -cost
        }
        for (node in 0 until nodes) edge(node, node, 0.0)
        val arcsFrom = List(nodes) { ArrayList<Int>() }
        for ((j, arc) in arcs.withIndex()) arcsFrom[arc.from] += j
        for ((j, arc) in arcs.withIndex()) {
            val state = nodes + j
            symbols += arc.piece
            outsideStates += false
            if (arc.from == 0) {
                startStates += state
                startCosts += arc.cost
            }
            if (arc.to == final) finals += state
            edge(arc.from, state, arc.cost)
            edge(state, state, 0.0)
            edge(state, arc.to, 0.0)
            for (k in arcsFrom[arc.to]) if (arcs[k].piece != arc.piece) edge(state, nodes + k, arcs[k].cost)
        }
        this.symbols = symbols.toIntArray()
        this.outsideStates = outsideStates.toBooleanArray()
        this.startStates = startStates.toIntArray()
        this.startCosts = startCosts.toDoubleArray()
        this.finals = finals.toIntArray()
        edgeFrom = from.toIntArray()
        edgeTo = to.toIntArray()
        edgeWeight = weight.toDoubleArray()
    }

    /**
     * The best path's score: 0 when the asked word is exactly what the model heard, more negative the further off.
     * −∞ when no frame or no spelling fits.
     */
    fun score(frames: CtcFrames): Double = score(frames, best(frames))

    /**
     * −∞ as soon as the score can no longer reach [floor]: no frame and no edge ever adds to a path, so the best path
     * so far bounds the end.
     */
    internal fun score(frames: CtcFrames, best: FloatArray, floor: Double = Double.NEGATIVE_INFINITY): Double {
        val rows = frames.rows
        val width = frames.width
        val count = symbols.size
        if (rows <= 0 || count <= 0 || blank >= width || best.size != rows) return Double.NEGATIVE_INFINITY
        val logProbs = frames.logProbs
        var alpha = DoubleArray(count) { Double.NEGATIVE_INFINITY }
        var next = DoubleArray(count)
        val emit = DoubleArray(count)
        fun below(): Boolean {
            if (floor == Double.NEGATIVE_INFINITY) return false
            var top = Double.NEGATIVE_INFINITY
            for (s in 0 until count) if (alpha[s] > top) top = alpha[s]
            return top < floor
        }
        fun emissions(t: Int) {
            val row = t * width
            val bestHere = best[t]
            val blankHere = (logProbs[row + blank] - bestHere).toDouble()
            for (s in 0 until count) {
                emit[s] = if (outsideStates[s]) max(blankHere, -outside) else (logProbs[row + symbols[s]] - bestHere).toDouble()
            }
        }
        emissions(0)
        for (i in startStates.indices) alpha[startStates[i]] = emit[startStates[i]] - startCosts[i]
        if (below()) return Double.NEGATIVE_INFINITY
        for (t in 1 until rows) {
            next.fill(Double.NEGATIVE_INFINITY)
            for (e in edgeFrom.indices) {
                val value = alpha[edgeFrom[e]] + edgeWeight[e]
                if (value > next[edgeTo[e]]) next[edgeTo[e]] = value
            }
            emissions(t)
            for (s in 0 until count) next[s] += emit[s]
            val swap = alpha
            alpha = next
            next = swap
            if (below()) return Double.NEGATIVE_INFINITY
        }
        var end = Double.NEGATIVE_INFINITY
        for (s in finals) if (alpha[s] > end) end = alpha[s]
        return if (end < floor) Double.NEGATIVE_INFINITY else end
    }

    /**
     * What the frames score with no word in them, every frame priced as one before or after the word. [score] minus
     * this is how much better the word explains the take than nothing said: little for a cough the recogniser wrote a
     * scrap for, a lot for a word said.
     */
    fun nothingSaid(frames: CtcFrames): Double {
        if (blank >= frames.width) return Double.NEGATIVE_INFINITY
        var total = 0.0
        for (t in 0 until frames.rows) {
            val row = t * frames.width
            var top = Float.NEGATIVE_INFINITY
            for (v in 0 until frames.width) if (frames.logProbs[row + v] > top) top = frames.logProbs[row + v]
            total += max((frames.logProbs[row + blank] - top).toDouble(), -outside)
        }
        return total
    }

    /** One letter edge of the graph. A null [letter]: nothing said. */
    internal class LetterEdge(val from: Int, val to: Int, val letter: Char?, val cost: Double)

    internal class LetterGraph(val edges: List<LetterEdge>, val final: Int, val nodes: Int)

    internal class PieceArc(val from: Int, val to: Int, val piece: Int, val cost: Double)

    companion object {
        internal const val WORD_START = '▁'

        /** Swaps children make on letters that are not the one practised. */
        private val childSwaps: Map<Char, String> = mapOf(
            'r' to "li", 'l' to "i", 's' to "șțz", 'ș' to "sț", 'z' to "sjd", 'j' to "zș", 'ț' to "ts", 'c' to "t", 'g' to "d",
            'v' to "b", 'f' to "p",
        )

        /** C and G before E or I sound as CE and GE, and are swapped as those. */
        private val softSwaps: Map<Char, String> = mapOf('c' to "țsș", 'g' to "zjd")
        private val vowelSwaps: Map<Char, String> = mapOf('a' to "ăâ", 'ă' to "aâ", 'â' to "îăa", 'î' to "âi", 'i' to "î")

        /**
         * Each frame's best log-probability, which every score is taken against. Worked out once for a take that many
         * words are scored on.
         */
        internal fun best(frames: CtcFrames): FloatArray = FloatArray(frames.rows) { t ->
            val row = t * frames.width
            var top = Float.NEGATIVE_INFINITY
            for (v in 0 until frames.width) if (frames.logProbs[row + v] > top) top = frames.logProbs[row + v]
            top
        }

        /**
         * Node 0, then the word-start mark, then one node after each letter; the last of those is the end. Extra nodes
         * carry a practised sound written with two letters.
         */
        internal fun letterGraph(word: String, sound: String, costs: Costs): LetterGraph {
            val edges = arrayListOf(LetterEdge(0, 1, WORD_START, 0.0))
            var nodes = word.length + 2
            val target = OtherWord.targetAt(word, sound)
            val substitutes = OtherWord.substitutes(sound)
            for ((i, c) in word.withIndex()) {
                val u = i + 1
                val v = i + 2
                val next = word.getOrNull(i + 1)
                val says = LinkedHashMap<Char, Double>()
                says[c] = 0.0
                fun add(letters: Iterable<Char>, cost: Double) {
                    if (!cost.isFinite()) return
                    for (s in letters) if (s !in says) says[s] = cost
                }
                if (target[i]) {
                    add(substitutes, 0.0)
                    if (costs.droppedTarget.isFinite()) edges += LetterEdge(u, v, null, costs.droppedTarget)
                    // Two letters for one sound: a hard CE or GE („che”, „ghe”), a Ț written „ts”.
                    val pairs = when (sound) {
                        "ce", "ge" -> listOf('c' to 'h', 'g' to 'h')
                        "ț" -> listOf('t' to 's')
                        else -> emptyList()
                    }
                    for ((first, second) in pairs) {
                        val middle = nodes
                        nodes += 1
                        edges += LetterEdge(u, middle, first, 0.0)
                        edges += LetterEdge(middle, v, second, 0.0)
                    }
                } else {
                    val soft = next == 'e' || next == 'i'
                    add(((if (soft) softSwaps[c] else null) ?: childSwaps[c] ?: "").asIterable(), costs.otherLetter)
                    if ((c == 'r' || c == 'l') && costs.otherLetter.isFinite()) edges += LetterEdge(u, v, null, costs.otherLetter)
                }
                add((vowelSwaps[c] ?: "").asIterable(), costs.vowelMark)
                for ((s, cost) in says) edges += LetterEdge(u, v, s, cost)
            }
            return LetterGraph(edges, word.length + 1, nodes)
        }

        /**
         * Every piece of the model that spells a run of letters through the graph, from node to node, at the cheapest
         * cost. Only a piece's first letter may be the word-start mark.
         */
        internal fun pieceArcs(edges: List<LetterEdge>, nodeCount: Int, pieces: Pieces): List<PieceArc> {
            val spoken = List(nodeCount) { ArrayList<LetterEdge>() }
            for (e in edges) if (e.letter != null) spoken[e.from] += e
            val reach = silentReach(edges, nodeCount)
            data class Key(val from: Int, val to: Int, val piece: Int)
            class Spelling(val node: Int, val text: String, val cost: Double)
            val cheapest = HashMap<Key, Double>()
            for (start in 0 until nodeCount) {
                val stack = ArrayDeque<Spelling>()
                stack.addLast(Spelling(start, "", 0.0))
                while (stack.isNotEmpty()) {
                    val top = stack.removeLast()
                    for (e in spoken[top.node]) {
                        val letter = e.letter ?: continue
                        val longer = top.text + letter
                        if (longer.length > pieces.longest || (longer.length > 1 && letter == WORD_START)) continue
                        val piece = pieces.id[longer]
                        for ((z, silent) in reach[e.to]) {
                            val total = top.cost + e.cost + silent
                            if (piece != null) {
                                val key = Key(start, z, piece)
                                cheapest[key] = min(cheapest[key] ?: Double.POSITIVE_INFINITY, total)
                            }
                            stack.addLast(Spelling(z, longer, total))
                        }
                    }
                }
            }
            return cheapest.map { (key, cost) -> PieceArc(key.from, key.to, key.piece, cost) }
                .sortedWith(compareBy<PieceArc> { it.from }.thenBy { it.to }.thenBy { it.piece })
        }

        /** For each node, where it leads with nothing said and at what cost (itself at 0). */
        internal fun silentReach(edges: List<LetterEdge>, nodeCount: Int): List<Map<Int, Double>> {
            val silent = List(nodeCount) { ArrayList<LetterEdge>() }
            for (e in edges) if (e.letter == null) silent[e.from] += e
            return List(nodeCount) { start ->
                val best = LinkedHashMap<Int, Double>()
                best[start] = 0.0
                val stack = ArrayDeque<Int>()
                stack.addLast(start)
                while (stack.isNotEmpty()) {
                    val x = stack.removeLast()
                    val here = best[x] ?: 0.0
                    for (e in silent[x]) {
                        if (here + e.cost < (best[e.to] ?: Double.POSITIVE_INFINITY)) {
                            best[e.to] = here + e.cost
                            stack.addLast(e.to)
                        }
                    }
                }
                best
            }
        }
    }
}
