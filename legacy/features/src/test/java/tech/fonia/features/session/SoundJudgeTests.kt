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
import tech.fonia.words.CtcWords
import tech.fonia.words.Heard
import tech.fonia.words.RoAsrVocabulary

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

    /** What the recogniser puts out for [text] said cleanly, frames and all (iOS `LessonWordsTests.heard`). */
    private fun heard(text: String, confidence: Double = 0.9) = CtcWords.spoken(text, confidence, vocabulary)

    private val vocabulary by lazy { RoAsrVocabulary.bundled() }

    /**
     * „suc” judged by the sound heads as [verdict], then by what the recogniser heard (iOS `LessonWordsTests`); a second
     * listen, when there is one, hears the same as the first, as iOS's stand-in recogniser does.
     */
    private fun suc(heard: Heard?, verdict: Verdict = Verdict.Correct, level: Level = Level.Word, text: String = "suc") =
        SoundJudge.map(result(verdict), content.sound(SoundID.S)).let { bySound ->
            runBlocking { SoundJudge.byWords(bySound, heard, text, "s", level, hearAgain = { heard }) } ?: bySound
        }

    private val lessonWords by lazy { SoundJudge.rivalWords(FoniaContent.romanianWords(ContentSource.directory(contentDir))) }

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
        runBlocking {
            assertNull(SoundJudge.byWords(SoundJudge.map(quiet, content.sound(SoundID.S)), Heard.nothing, "suc", "s", Level.Word))
            assertNull(SoundJudge.byWords(SoundJudge.map(result(Verdict.Unsure), content.sound(SoundID.S)), Heard.nothing, "suc", "s", Level.Word))
        }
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
        // The practised sound said another way, or a sound before the word, is still the word.
        for (same in listOf(heard("tuc"), heard("șuc"), heard("ă suc"))) {
            assertEquals(same.text, Rating.yes, suc(same).verdict.rating)
        }
        // A sentence keeps its word check: another word in it is the word matcher's business.
        assertEquals(Rating.yes, suc(heard("sara are suc"), level = Level.Sentence, text = "Sara are suc.").verdict.rating)
    }

    @Test
    fun lessonWordsAreRivals() {
        // The lessons' words stand by as rivals of the asked one.
        val rivals = lessonWords!!
        assertTrue("${rivals.words.size}", rivals.words.size > 1000)
        assertTrue("cățel" in rivals.words && "la" !in rivals.words)
    }

    @Test
    fun theRivalWordIsNamedForTheAdult() = runBlocking {
        // „cățel” said for „cal”: the lenient lattice alone takes it, the lessons' words do not, and the adult sees it.
        val bySound = SoundJudge.map(result(Verdict.Correct), content.sound(SoundID.L))
        assertNull(SoundJudge.byWords(bySound, heard("cățel"), "cal", "l", Level.Word))
        val judged = SoundJudge.byWords(bySound, heard("cățel"), "cal", "l", Level.Word, rivals = lessonWords)!!
        assertNull(judged.verdict.rating)
        assertEquals("Mai spune o dată", judged.verdict.title)
        assertEquals("Spune „cal”, rar și clar.", judged.verdict.tip)
        assertEquals("Telefonul a auzit „cățel”, nu „cal”.", judged.verdict.adultNote)
        assertEquals(SoundJudge.Cue.Retake, judged.cue)
        // The asked word with another practised sound has no rival: the sound verdict stands.
        val zar = SoundJudge.map(result(Verdict.Correct), content.sound(SoundID.Z))
        assertNull(SoundJudge.byWords(zar, heard("jar"), "zar", "z", Level.Word, rivals = lessonWords))
    }

    @Test
    fun aSecondListenFindsTheWordTheFirstDidNot() = runBlocking {
        val bySound = SoundJudge.map(result(Verdict.Correct), content.sound(SoundID.S))
        var warps = emptyList<Double>()
        // The first listen was not sure of the word; the squeezed one hears it clearly: the sound verdict stands.
        val found = SoundJudge.byWords(bySound, heard("suc", confidence = 0.35), "suc", "s", Level.Word, hearAgain = { warp ->
            warps = warps + warp
            heard("suc")
        })
        assertNull(found)
        assertEquals(listOf(0.82), warps)
        // Nothing heard the first time, the word the second: the same.
        assertNull(SoundJudge.byWords(bySound, Heard.nothing, "suc", "s", Level.Word, hearAgain = { heard("suc") }))
        // A word heard clearly costs one listen.
        warps = emptyList()
        assertNull(SoundJudge.byWords(bySound, heard("suc"), "suc", "s", Level.Word, hearAgain = { warp -> warps = warps + warp; heard("suc") }))
        assertTrue(warps.isEmpty())
        // The second listen is held to more: an unsure word is not taken there either.
        val unsure = SoundJudge.byWords(bySound, heard("suc", confidence = 0.35), "suc", "s", Level.Word, hearAgain = { heard("suc", confidence = 0.45) })
        assertEquals("Mai spune o dată", unsure?.verdict?.title)
        // No second listen without the recogniser, or when it fails: the first decides.
        assertEquals("Mai spune o dată", SoundJudge.byWords(bySound, heard("casă"), "suc", "s", Level.Word, hearAgain = { null })?.verdict?.title)
    }

    @Test
    fun silenceIsARetakeFromTheRealSpec() = runBlocking {
        val judge = SoundJudge(TestScope(), zipa = null) { spec }
        val silence = CapturedClip(FloatArray(48_000), 48_000.0)
        val judged = judge.judge(JudgeRequest(SoundId.S, Level.Word, "sare"), content.sound(SoundID.S), silence)
        assertEquals(SoundJudge.Cue.Retake, judged?.cue)
    }
}
