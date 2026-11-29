package tech.fonia.words

/**
 * "Was the asked word said?" for a one-word take, from what the Romanian recogniser heard. The sound checks alone
 * praise anything that happens to fit them: a cough's burst passes for an S, „casă” passes for „suc”, a hum passes for
 * an L. A take is only judged when the recogniser's frames fit the word that was asked ([RoWordLattice]), and no other
 * lesson word fits them clearly better ([RoRivalWords]). Port of iOS `RoAskedWord` (FoniaPhones/RoWordsCheck.swift),
 * same thresholds.
 *
 * It never judges the practised sound: its letters are free (a child who says „lac” for „rac” said the right word
 * with the wrong R, and that is the sound judge's business). Pure.
 */
object OtherWord {
    /** Under this certainty what the recogniser wrote is not trusted as the word. The recorded „ger” came back at 0.47. */
    const val MIN_CONFIDENCE = 0.4

    /**
     * Under this certainty a scrap the recogniser wrote is not a word at all. Measured on ESC-50 coughs, whose only
     * scrap came back at 0.13, and on the app's recorded words, the least sure of them at 0.59.
     */
    const val NOISE_CONFIDENCE = 0.3

    /** How far below the model's own best reading the asked word may score and still count as said. */
    const val MIN_SCORE = -7.0

    /**
     * The second listen, when the first did not find the word: the spectrum squeezed by this much ([RoAsrFeatures]),
     * for a voice that sits higher than the adults' the model learnt from. With a pitch raised by 5 semitones, 34 % of
     * the asked words (synthetic) and 40 % (recorded) were heard on the first listen, 55 % and 74 % with the second.
     */
    const val CHILD_WARP = 0.82

    /** The second listen is held to more: it is a second chance for anything, a cough too. */
    const val WARPED_MIN_SCORE = -5.0
    const val WARPED_MIN_CONFIDENCE = 0.5

    /**
     * Under this certainty the word must also stand out: fit the take at least [MIN_MARGIN] better than nothing said
     * ([RoWordLattice.nothingSaid]). A cough the recogniser wrote a short scrap for („tah”, sure 0.51) fits any short
     * word nearly as well as nothing; a word said does not. Coughs taken for a word 1.0 % → 0.1 % on the iOS
     * recogniser's frames, for one recorded word in 173.
     */
    const val SURE_CONFIDENCE = 0.55
    const val MIN_MARGIN = 3.0

    /**
     * Another word ([RoRivalWords]) that fits the take this much better than the asked word was said instead of it. At
     * 0.5 recorded words heard 92.5 % → 91.9 % for near words taken 2.3 % → 2.1 %; at 2, near words taken 2.6 %.
     */
    const val RIVAL_MARGIN = 1.0

    /** The letters of [asked] that spell the practised sound ([sound]: s, ș, z, j, ț, ce, ge, r, l). */
    internal fun targetAt(asked: String, sound: String): BooleanArray {
        val free = BooleanArray(asked.length)
        for (i in asked.indices) {
            val c = asked[i]
            val next = asked.getOrNull(i + 1)
            free[i] = when (sound) {
                "ce" -> c == 'c' && (next == 'e' || next == 'i')
                "ge" -> c == 'g' && (next == 'e' || next == 'i')
                else -> sound.length == 1 && c == sound[0]
            }
        }
        return free
    }

    /**
     * The letters a child or the recogniser puts in place of the practised sound: a hiss for a hiss („tuc”, „șuc” for
     * „suc”), L, I or a throat sound for R, I or U for L. Any other letter there is another word („nu” is not „suc”).
     */
    internal fun substitutes(sound: String): Set<Char> = when (sound) {
        "r" -> "rlidghvju"
        "l" -> "lirdun"
        "ce", "ge" -> "cgțtdsșzj"
        else -> "szțșjtdcfgh"
    }.toSet()

    /**
     * The asked word as written and with the same change at every letter of the practised sound: each substitute,
     * left out, and a hard CH or GH for CE and GE. „rac”, „lac”, „iac”, „ac”… for R: all the asked word.
     */
    internal fun variants(word: String, sound: String): Set<String> {
        val target = targetAt(word, sound)
        val out = linkedSetOf(word)
        if (target.none { it }) return out
        val swaps = substitutes(sound).filter { it != 'h' }.map { it.toString() } + "" +
            if (sound == "ce" || sound == "ge") listOf("ch", "gh") else emptyList()
        for (swap in swaps) {
            out += buildString { for (i in word.indices) if (target[i]) append(swap) else append(word[i]) }
        }
        out.remove("")
        return out
    }

    /**
     * True when the recogniser heard no word in the take: nothing written, or a scrap it was not sure of. What a cough,
     * a clap or a breath leaves: 72 of 80 ESC-50 coughs came back with nothing written.
     */
    fun heardNoWord(heard: Heard): Boolean = heard.words.isEmpty() || heard.confidence < NOISE_CONFIDENCE

    /**
     * What the check found: how well the take's frames fit the word ([RoWordLattice.score], null without frames), how
     * much better than nothing said, the other word that fit it clearly better when one did ([RoRivalWords]), and
     * whether the take counts as the word said.
     */
    data class Fit(val score: Double?, val margin: Double?, val rival: RoRivalWords.Best? = null, val said: Boolean)

    /**
     * Whether [heard] holds the word [asked], the practised [sound] aside: the word itself, with a breath or a false
     * start around it, or with a child's usual swaps, and no word of [rivals] fitting it clearly better. [warped] holds
     * the second listen ([CHILD_WARP]) to its stricter bar. A take without frames is not taken for the word.
     */
    fun check(
        asked: String,
        sound: String,
        heard: Heard,
        warped: Boolean = false,
        rivals: RoRivalWords? = null,
        pieces: RoWordLattice.Pieces? = RoWordLattice.Pieces.bundled,
    ): Fit {
        val frames = heard.frames
        if (frames == null || pieces == null) return Fit(score = null, margin = null, said = false)
        val lattice = RoWordLattice(asked, sound, pieces)
        val score = lattice.score(frames)
        val margin = score - lattice.nothingSaid(frames)
        val sure = heard.confidence >= if (warped) WARPED_MIN_CONFIDENCE else MIN_CONFIDENCE
        val shown = heard.confidence >= SURE_CONFIDENCE || margin >= MIN_MARGIN
        val fits = score >= if (warped) WARPED_MIN_SCORE else MIN_SCORE
        if (heard.words.isEmpty() || !sure || !shown || !fits) return Fit(score = score, margin = margin, said = false)
        val rival = rivals?.best(asked, sound, frames, floor = score + RIVAL_MARGIN)
        return Fit(score = score, margin = margin, rival = rival, said = rival == null)
    }

    fun heard(
        asked: String,
        sound: String,
        heard: Heard,
        warped: Boolean = false,
        rivals: RoRivalWords? = null,
        pieces: RoWordLattice.Pieces? = RoWordLattice.Pieces.bundled,
    ): Boolean = check(asked, sound, heard, warped, rivals, pieces).said
}
