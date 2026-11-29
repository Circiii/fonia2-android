package tech.fonia.words

import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.Arguments
import org.junit.jupiter.params.provider.MethodSource
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** A take as the recogniser would put it out for [text] said cleanly ([CtcWords.spoken]). */
internal fun spokenTake(text: String, confidence: Double = 0.95): Heard = CtcWords.spoken(text, confidence, RoAsrVocabulary.bundled())

internal val bundledPieces: RoWordLattice.Pieces get() = RoWordLattice.Pieces.bundled ?: error("the recogniser's pieces are bundled")

/** The asked-word lattice, with the cases of iOS `RoWordLatticeTests`. */
@DisplayName("Asked-word lattice")
class RoWordLatticeTests {
    private fun score(asked: String, sound: String, said: String): Double =
        RoWordLattice(asked, sound, bundledPieces).score(spokenTake(said).frames!!)

    private fun near(expected: Double, actual: Double, tolerance: Double = 1e-6) =
        assertTrue(abs(actual - expected) < tolerance, "$actual vs $expected")

    @Test
    fun exactWord() {
        near(0.0, score("rac", "r", "rac"))
        near(0.0, score("țânțar", "ț", "țânțar"))
        near(0.0, score("Mașină", "ș", "mașină"))
    }

    @Test
    fun practisedSound() {
        // The practised sound is free; left out it costs a little.
        near(0.0, score("rac", "r", "lac"))
        near(0.0, score("ger", "ge", "gher"))
        near(0.0, score("țap", "ț", "tsap"))
        near(-RoWordLattice.Costs.standard.droppedTarget, score("rac", "r", "ac"))
    }

    @Test
    fun otherLetters() {
        val costs = RoWordLattice.Costs.standard
        near(-costs.otherLetter, score("gâscă", "s", "dâscă"))
        near(-costs.vowelMark, score("mașină", "ș", "mașina"))
    }

    @Test
    fun spelled() {
        // A word spelt as written takes vowel marks only.
        val frames = spokenTake("dâscă").frames!!
        fun fit(word: String, costs: RoWordLattice.Costs) = RoWordLattice(word, "", bundledPieces, costs).score(frames)
        near(0.0, fit("dâscă", RoWordLattice.Costs.spelled))
        near(-RoWordLattice.Costs.spelled.vowelMark, fit("dâsca", RoWordLattice.Costs.spelled))
        // The swap the asked word allows at 2 is not open to a word spelt as written.
        near(-RoWordLattice.Costs.standard.otherLetter, fit("gâscă", RoWordLattice.Costs.standard))
        assertTrue(fit("gâscă", RoWordLattice.Costs.spelled) < fit("gâscă", RoWordLattice.Costs.standard) - 3)
    }

    @Test
    fun floor() {
        // A score stopped at a floor it cannot reach is −∞, and is the same above it.
        val frames = spokenTake("lac").frames!!
        val lattice = RoWordLattice("rac", "", bundledPieces, RoWordLattice.Costs.spelled)
        val best = RoWordLattice.best(frames)
        val full = lattice.score(frames)
        assertTrue(full < -1)
        assertEquals(full, lattice.score(frames, best, floor = full - 0.1))
        assertEquals(Double.NEGATIVE_INFINITY, lattice.score(frames, best, floor = full + 0.1))
    }

    @Test
    fun around() {
        // „ă” is two pieces, „▁” and „ă”: two frames outside the word.
        near(-2 * RoWordLattice.Costs.standard.outside, score("rac", "r", "ă rac"))
    }

    @Test
    fun anotherWord() {
        assertTrue(score("suc", "s", "casă") < OtherWord.MIN_SCORE)
        assertTrue(score("rac", "r", "balon") < OtherWord.MIN_SCORE)
        assertTrue(score("leu", "l", "mm") < OtherWord.MIN_SCORE)
    }

    /**
     * The same frames as `parity.py` beside the Python prototype the thresholds were measured with: a seeded
     * generator, 4 × uniform logits, +10 on the pieces of a path, then log-softmax. Same cases as iOS.
     */
    @ParameterizedTest
    @MethodSource("parityCases")
    fun pythonParity(asked: String, sound: String, path: List<String>, seed: Long, expected: Double) {
        val vocabulary = RoAsrVocabulary.bundled()
        val pieces = bundledPieces
        val rows = 8
        val width = vocabulary.size
        var x = seed
        val logProbs = FloatArray(rows * width)
        for (t in 0 until rows) {
            val logits = DoubleArray(width)
            for (v in 0 until width) {
                x = x * 6_364_136_223_846_793_005L + 1_442_695_040_888_963_407L
                logits[v] = 4 * (x ushr 11).toDouble() / (1L shl 53).toDouble()
            }
            if (t < path.size) logits[if (path[t].isEmpty()) vocabulary.blank else pieces.id.getValue(path[t])] += 10.0
            val top = logits.max()
            val total = logits.fold(0.0) { sum, l -> sum + exp(l - top) }
            for (v in 0 until width) logProbs[t * width + v] = (logits[v] - top - ln(total)).toFloat()
        }
        val got = RoWordLattice(asked, sound, pieces).score(CtcFrames(logProbs, rows, width))
        assertTrue(abs(got - expected) < 1e-3, "$got vs $expected")
    }

    companion object {
        @JvmStatic
        fun parityCases(): List<Arguments> = listOf(
            Arguments.of("rac", "r", listOf("", "▁la", "▁la", "", "c", ""), 7L, -2.218513256890019),
            Arguments.of("rac", "r", listOf("", "▁ca", "", "să", ""), 8L, -8.197028193605703),
            Arguments.of("suc", "s", listOf("", "▁s", "u", "c", ""), 9L, -6.984024590212187),
            Arguments.of("ger", "ge", listOf("", "▁g", "h", "e", "r", ""), 10L, -3.1797513202498457),
            Arguments.of("ger", "ge", emptyList<String>(), 11L, -6.980389751856293),
        )
    }
}
