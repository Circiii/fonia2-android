package tech.fonia.words

import kotlin.math.min

/**
 * "Was the asked word heard?" for a one-word take, from what the Romanian recogniser heard. The sound checks alone
 * praised a cough (its burst passes the S check as a hiss), a hum („mmm” passes for an L) and another word whose
 * alignment happened to fit („casă” for „suc”). So a one-word take is judged only when the recogniser heard the word
 * asked. Port of iOS `RoAskedWord` (FoniaPhones/RoWordsCheck.swift), same thresholds.
 *
 * It never judges the practised sound: the letters of the target sound are free, so a child who says „tuc” for „suc”
 * or „lac” for „rac” said the asked word, and how the sound came out is the sound judge's business. Pure.
 */
object OtherWord {
    /** Under this certainty what the recogniser wrote is not trusted as the word. The recorded „ger” came back at 0.47. */
    const val MIN_CONFIDENCE = 0.4

    /**
     * Under this certainty a scrap the recogniser wrote is not a word at all. Measured on ESC-50 coughs, whose only
     * scrap came back at 0.13, and on the app's recorded words, the least sure of them at 0.59.
     */
    const val NOISE_CONFIDENCE = 0.3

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

    /** Lowercase letters only; vowels without their marks (the recogniser mixes ă/a and â/î), consonants as they are. */
    internal fun fold(text: String): String = buildString {
        for (c in text.lowercase()) {
            when (c) {
                'ă', 'â' -> append('a')
                'î' -> append('i')
                'ş' -> append('ș')
                'ţ' -> append('ț')
                else -> if (c.isLetter()) append(c)
            }
        }
    }

    /**
     * Letter edits between [asked] and [heard] with the target sound's letters free: dropping a free letter, or putting
     * one of [allowed] in its place, costs nothing; every letter heard that was not asked costs one. With [within],
     * letters heard before or after the word cost nothing: the edits of the word's best place inside [heard]
     * („steastea” holds „stea”).
     */
    internal fun edits(asked: String, free: BooleanArray, allowed: Set<Char>, heard: String, within: Boolean = false): Int {
        val n = asked.length
        val m = heard.length
        if (n == 0) return if (within) 0 else m
        var prev = IntArray(m + 1) { if (within) 0 else it }
        for (i in 1..n) {
            val cost = if (free[i - 1]) 0 else 1
            val cur = IntArray(m + 1)
            cur[0] = prev[0] + cost
            for (j in 1..m) {
                val same = asked[i - 1] == heard[j - 1] || (free[i - 1] && heard[j - 1] in allowed)
                cur[j] = min(prev[j - 1] + if (same) 0 else 1, min(prev[j] + cost, cur[j - 1] + 1))
            }
            prev = cur
        }
        return if (within) prev.min() else prev[m]
    }

    /**
     * A CE or GE said hard is written „che”, „ghe”: for those sounds the H is the sound said another way, not a letter
     * more („gher” for „ger”).
     */
    internal fun hardened(heard: String, sound: String): String {
        if (sound != "ce" && sound != "ge") return heard
        return buildString {
            for (i in heard.indices) {
                val afterHard = heard[i] == 'h' && i > 0 && (heard[i - 1] == 'c' || heard[i - 1] == 'g')
                if (!afterHard) append(heard[i])
            }
        }
    }

    /**
     * True when the recogniser heard no word in the take: nothing written, or a scrap it was not sure of. What a cough,
     * a clap or a breath leaves: 72 of 80 ESC-50 coughs came back with nothing written.
     */
    fun heardNoWord(heard: Heard): Boolean = heard.words.isEmpty() || heard.confidence < NOISE_CONFIDENCE

    /**
     * True when [heard] holds the word [asked], the practised [sound] aside: the word itself, with more around it (a
     * false start, the word twice), or off by one letter in three (the recogniser drops and adds letters on a short
     * take). Measured on iOS on the app's 175 words, recorded and synthetic: 94-97 % of them heard, 2 % of other words
     * and 3 % of hums and fillers („mmm”, „nu știu”) taken for them.
     */
    fun heardAsked(asked: String, sound: String, heard: Heard): Boolean {
        val a = fold(asked)
        if (a.isEmpty() || heard.words.isEmpty() || heard.confidence < MIN_CONFIDENCE) return false
        val free = targetAt(a, sound)
        val allowed = substitutes(sound)
        // Everything heard as one word, and each heard word on its own (a breath or an "ă" beside it).
        val pieces = (listOf(heard.text) + heard.words.map { it.text }).map { hardened(fold(it), sound) }.filter { it.isNotEmpty() }
        if (pieces.any { edits(a, free, allowed, it, within = true) == 0 }) return true
        val closest = pieces.minOfOrNull { edits(a, free, allowed, it) } ?: return false
        return closest <= a.length / 3
    }
}
