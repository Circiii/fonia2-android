package tech.fonia.words

import kotlin.math.max

/**
 * Other words a take may hold instead of the asked one, each spelt as it is written ([RoWordLattice.Costs.spelled]).
 * The asked word's lattice is lenient on purpose, to take a child's way of saying it, and that leniency also lets a
 * word a letter or two away fit it: „cățel” fits „cal”, „zână” fits „zar”. When another word fits the take clearly
 * better than the asked word does, the child said that word.
 *
 * The asked word said with another practised sound is never a rival („lac” for „rac”, „jar” for „zar”): that is an
 * attempt at the asked word, and the sound judge's business. Words shorter than [MIN_LETTERS], or more than one letter
 * shorter than the asked word, are left out: they win on a scrap of the asked word („să” in „ușă”) and would turn
 * children away who said it.
 *
 * Port of iOS `RoRivalWords` (FoniaPhones/RoRivalWords.swift). Measured there with the lessons' own words (every word
 * of three letters or more in the content's Romanian texts, 1121 today) on the iOS recogniser's frames, against the
 * lattice alone: lesson words within two letters of the asked one taken for it 8.7 % → 2.3 % (24 of 1034), any other
 * word 0.3 % → 0.1 %, hums and fillers 0.7 % → 0.5 %, coughs 0.1 % → 0.1 %. Asked words heard 96.6 % → 96.0 %
 * synthetic, 92.5 % → 92.5 % recorded, 89.2 % → 87.9 % with the practised sound swapped, and 1 to 2 points fewer with
 * the voice raised 3 or 5 semitones. A near word that is not among them is still taken 6.7 % of the time.
 *
 * [words] in any case and with any punctuation; each is spelt once, letters only.
 */
class RoRivalWords(words: List<String>, pieces: RoWordLattice.Pieces) {
    val words: List<String>
    private val lattices: List<RoWordLattice>

    init {
        val seen = HashSet<String>()
        val kept = ArrayList<String>()
        for (text in words) {
            for (word in WordMatcher.words(text)) {
                if (word.length >= MIN_LETTERS && word.none { it.isDigit() } && seen.add(word)) kept += word
            }
        }
        this.words = kept
        lattices = kept.map { RoWordLattice(it, "", pieces, RoWordLattice.Costs.spelled) }
    }

    data class Best(val word: String, val score: Double)

    /**
     * The rival that fits [frames] best and at least [floor], or null when none does. The asked word written without
     * its vowel marks is not a rival either: the recogniser often writes „zebra” for „zebră”.
     */
    fun best(against: String, sound: String, frames: CtcFrames, floor: Double = Double.NEGATIVE_INFINITY): Best? {
        val word = WordMatcher.words(against).joinToString(" ")
        val same = OtherWord.variants(word, sound).mapTo(HashSet()) { unmarked(it) }
        val best = RoWordLattice.best(frames)
        var top: Best? = null
        for ((i, rival) in words.withIndex()) {
            if (rival.length < word.length - 1 || unmarked(rival) in same) continue
            val score = lattices[i].score(frames, best, floor = max(floor, top?.score ?: floor))
            if (score >= floor && score > (top?.score ?: Double.NEGATIVE_INFINITY)) top = Best(rival, score)
        }
        return top
    }

    companion object {
        /** The fewest letters a rival may have. */
        const val MIN_LETTERS = 3

        /** A, Ă and Â as A; Î as I. */
        internal fun unmarked(word: String): String = buildString {
            for (c in word) append(if (c == 'ă' || c == 'â') 'a' else if (c == 'î') 'i' else c)
        }
    }
}
