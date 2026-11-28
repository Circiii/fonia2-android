package tech.fonia.features.session

import java.io.File
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestScope
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import tech.fonia.audio.CapturedClip
import tech.fonia.design.Rating
import tech.fonia.domain.ContentSource
import tech.fonia.domain.FoniaContent
import tech.fonia.domain.SoundID
import tech.fonia.judge.Head
import tech.fonia.judge.JudgeEvidence
import tech.fonia.judge.JudgeRequest
import tech.fonia.judge.JudgeSpec
import tech.fonia.judge.Level
import tech.fonia.judge.SpecVersions
import tech.fonia.judge.TakeResult
import tech.fonia.model.ErrorKind
import tech.fonia.model.SoundId
import tech.fonia.model.Verdict
import tech.fonia.store.Attempt
import tech.fonia.words.Heard
import tech.fonia.words.HeardWord

/** The new judge behind his verdict screens: his words, one short line, never a "wrong", retakes by itself. */
class SoundJudgeTests {
    private val contentDir = File(System.getProperty("fonia.content") ?: error("fonia.content is not set"))
    private val content by lazy { FoniaContent.load(ContentSource.directory(contentDir)) }
    private val spec by lazy { JudgeSpec.load(File(contentDir.absoluteFile.parentFile, "spec")) }

    private fun result(verdict: Verdict) = TakeResult(
        verdict = verdict,
        confidence = 0.9f,
        head = Head.Fast,
        evidence = JudgeEvidence(emptyMap(), null, null, emptyList(), emptySet(), emptyList()),
        versions = SpecVersions("", "", "", "", ""),
    )

    private fun checkLine(title: String) {
        assertTrue(title, title.split(' ').size <= 8)
        assertFalse(title, title.lowercase().contains("greșit"))
    }

    @Test
    fun correctIsHisPraiseAndTheLetterCelebrates() {
        val judged = SoundJudge.map(result(Verdict.Correct), content.sound(SoundID.S))
        assertEquals(Rating.yes, judged.verdict.rating)
        assertTrue(judged.verdict.title in Praise.short)
        assertEquals(SoundJudge.Cue.Correct, judged.cue)
        assertNull(judged.verdict.tip)
    }

    @Test
    fun aNamedErrorIsHisLineAndTheInstructionOnly() {
        val judged = SoundJudge.map(result(Verdict.NamedError(ErrorKind.PlaceSwap, SoundId.Sh)), content.sound(SoundID.S))
        assertEquals("Aproape. A sunat ca Ș", judged.verdict.title)
        assertEquals(SoundJudge.Cue.Instruct, judged.cue)
        assertEquals(ErrorKind.PlaceSwap, judged.kind)
        assertNull(judged.verdict.tip)
        assertFalse(judged.verdict.asksAdult)
        checkLine(judged.verdict.title)
    }

    @Test
    fun unsureAndRetakeAskNoOneAndCountNothing() {
        for (v in listOf(Verdict.Unsure, Verdict.Retake)) {
            val judged = SoundJudge.map(result(v), content.sound(SoundID.R))
            assertEquals("Mai spune o dată", judged.verdict.title)
            assertEquals(SoundJudge.Cue.Retake, judged.cue)
            assertEquals(Attempt.Outcome.Unclear, judged.verdict.outcome)
            assertFalse(judged.verdict.asksAdult)
        }
    }

    @Test
    fun aSureTrialKindShowsTheInstructionNotARetake() {
        val trial = result(Verdict.Unsure).copy(adultNote = tech.fonia.judge.AdultNote(ErrorKind.PlaceSwap, 0.97f, SoundId.Sh, inTrial = true))
        val judged = SoundJudge.map(trial, content.sound(SoundID.S))
        assertEquals(SoundJudge.Cue.Instruct, judged.cue)
        assertEquals(ErrorKind.PlaceSwap, judged.kind)
        assertEquals(Rating.nearly, judged.verdict.rating)
        assertFalse(judged.verdict.title.contains("Ș"))
        checkLine(judged.verdict.title)
        // an unsure one is still said again
        val unsure = result(Verdict.Unsure).copy(adultNote = tech.fonia.judge.AdultNote(ErrorKind.PlaceSwap, 0.6f, SoundId.Sh, inTrial = true))
        assertEquals(SoundJudge.Cue.Retake, SoundJudge.map(unsure, content.sound(SoundID.S)).cue)
    }

    @Test
    fun everyLineIsShortAndKind() {
        for (sound in SoundID.entries) {
            for (kind in ErrorKind.entries) {
                checkLine(SoundJudge.map(result(Verdict.NamedError(kind)), content.sound(sound)).verdict.title)
            }
        }
        checkLine(SoundJudge.map(result(Verdict.Almost), content.sound(SoundID.Sh)).verdict.title)
    }

    private fun heard(text: String, confidence: Double = 0.9) =
        Heard(text.split(' ').filter { it.isNotEmpty() }.map { HeardWord(it, 0.0, 0.3, confidence) }, 0.4, confidence, 1.0)

    /** „suc” judged by the sound heads as [verdict], then by what the recogniser heard (iOS `LessonWordsTests`). */
    private fun suc(heard: Heard?, verdict: Verdict = Verdict.Correct, level: Level = Level.Word, text: String = "suc") =
        SoundJudge.map(result(verdict), content.sound(SoundID.S)).let { SoundJudge.byWords(it, heard, text, "s", level) ?: it }

    @Test
    fun coughIsNotPraised() {
        // A cough's burst passes the S check as a hiss; the recogniser is left with nothing, or a scrap it is not sure of.
        for (cough in listOf(Heard.nothing, heard("eni", confidence = 0.13))) {
            for (bySound in listOf(Verdict.Correct, Verdict.Almost, Verdict.NamedError(ErrorKind.PlaceSwap, SoundId.Sh))) {
                val judged = suc(cough, bySound)
                assertNull(judged.verdict.rating)
                assertEquals("Nu am auzit cuvântul", judged.verdict.title)
                assertEquals("Spune „suc”, rar și clar.", judged.verdict.tip)
                assertEquals("Telefonul n-a auzit niciun cuvânt.", judged.verdict.adultNote)
                assertEquals(SoundJudge.Cue.Retake, judged.cue)
                assertEquals(Attempt.Outcome.Unclear, judged.verdict.outcome)
                assertFalse(judged.verdict.keepsTake)
                assertFalse(judged.joinedReference)
                assertNull(judged.dot)
                checkLine(judged.verdict.title)
            }
        }
        // A sentence the sound heads judged, with no word heard, is not taken as said either.
        val sentence = suc(Heard.nothing, level = Level.Sentence, text = "Sara are suc.")
        assertEquals("Nu am auzit propoziția", sentence.verdict.title)
        assertNull(sentence.verdict.rating)
        // A capture problem or an undecided take keeps its own line.
        val quiet = result(Verdict.Retake).copy(retakeReason = tech.fonia.judge.RetakeReason.TooQuiet)
        assertNull(SoundJudge.byWords(SoundJudge.map(quiet, content.sound(SoundID.S)), Heard.nothing, "suc", "s", Level.Word))
        assertNull(SoundJudge.byWords(SoundJudge.map(result(Verdict.Unsure), content.sound(SoundID.S)), Heard.nothing, "suc", "s", Level.Word))
        // The word heard: the sound verdict stands. Without the recogniser too.
        assertEquals(Rating.yes, suc(heard("suc")).verdict.rating)
        assertEquals(Rating.yes, suc(null).verdict.rating)
    }

    @Test
    fun onlyTheAskedWordIsJudged() {
        for (other in listOf(heard("casă"), heard("mm"), heard("nu știu"), heard("suc", confidence = 0.35))) {
            val judged = suc(other)
            assertNull(other.text, judged.verdict.rating)
            assertEquals(other.text, "Mai spune o dată", judged.verdict.title)
            assertEquals(other.text, "Telefonul a auzit „${other.text}”, nu „suc”.", judged.verdict.adultNote)
            assertEquals(other.text, SoundJudge.Cue.Retake, judged.cue)
            checkLine(judged.verdict.title)
        }
        // Not only praise: an "almost" for another word is not the word's either.
        assertEquals("Mai spune o dată", suc(heard("casă"), Verdict.Almost).verdict.title)
        // A letter added by the recogniser, or the practised sound said another way, is still the word.
        for (same in listOf(heard("sunc"), heard("tuc"), heard("ă suc"))) {
            assertEquals(same.text, Rating.yes, suc(same).verdict.rating)
        }
        // A sentence keeps its word check: another word in it is the word matcher's business.
        assertEquals(Rating.yes, suc(heard("sara are suc"), level = Level.Sentence, text = "Sara are suc.").verdict.rating)
    }

    @Test
    fun silenceIsARetakeFromTheRealSpec() = runBlocking {
        val judge = SoundJudge(TestScope(), zipa = null) { spec }
        val silence = CapturedClip(FloatArray(48_000), 48_000.0)
        val judged = judge.judge(JudgeRequest(SoundId.S, Level.Word, "sare"), content.sound(SoundID.S), silence)
        assertEquals(SoundJudge.Cue.Retake, judged?.cue)
    }
}
