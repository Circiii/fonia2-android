package tech.fonia.words

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import tech.fonia.domain.ContentSource
import tech.fonia.domain.FoniaContent
import java.io.File
import kotlin.math.abs

/** The asked-word check and its rivals, with the cases of iOS `RoWordsCheckTests`. */
class OtherWordTests {
    private fun heard(text: String, confidence: Double = 0.9) =
        Heard(text.split(' ').filter { it.isNotEmpty() }.map { HeardWord(it, 0.0, 0.3, confidence) }, 0.4, confidence, 1.0)

    private fun said(asked: String, sound: String, take: String, confidence: Double = 0.95): Boolean =
        OtherWord.heard(asked, sound, spokenTake(take, confidence))

    @Test
    fun anotherWord() {
        assertFalse(said("pară", "r", "val"))
        assertFalse(said("rac", "r", "balon"))
        assertFalse(said("sanie", "s", "mașină"))
        assertFalse(said("lună", "l", "casa"))
        // Seen in the iOS simulator: „casă” said for „suc” was praised for its S.
        assertFalse(said("suc", "s", "casă"))
        assertFalse(said("păsărică", "s", "casă"))
        // Words a letter or two away, which the letter check took for the asked one.
        assertFalse(said("brânză", "z", "rață"))
        assertFalse(said("țânțar", "ț", "geantă"))
        assertFalse(said("suc", "s", "sunca"))
        assertFalse(said("car", "r", "km"))
    }

    @Test
    fun sameWordOtherSound() {
        // The practised sound is the sound judge's business, never the recogniser's.
        assertTrue(said("rac", "r", "lac"))
        assertTrue(said("rac", "r", "iac"))
        assertTrue(said("rac", "r", "ac"))
        assertTrue(said("sanie", "s", "șanie"))
        assertTrue(said("țap", "ț", "tsap"))
        assertTrue(said("cer", "ce", "ser"))
        assertTrue(said("ger", "ge", "jer"))
        assertTrue(said("mure", "r", "mule"))
        assertTrue(said("mașină", "ș", "masina"))
        // A hard G or C, as the recogniser writes it.
        assertTrue(said("ger", "ge", "gher"))
        assertTrue(said("cer", "ce", "cher"))
    }

    @Test
    fun partsAndRepeats() {
        // A breath, a filler or the word itself again around it: still the word.
        assertTrue(said("rac", "r", "ă rac"))
        assertTrue(said("rac", "r", "rac rac"))
    }

    @Test
    fun unsure() {
        assertFalse(said("pară", "r", "pară", confidence = 0.35))
        assertFalse(OtherWord.heard("pară", "r", Heard.nothing))
        // Words without the network's frames are not taken for the word.
        assertFalse(OtherWord.heard("pară", "r", heard("pară")))
        // Seen in the iOS simulator: the recorded „sare” came back as „ri”.
        assertFalse(said("sare", "s", "ri"))
        // Hums and fillers the recogniser wrote down.
        assertFalse(said("leu", "l", "mm"))
        assertFalse(said("suc", "s", "nu știu"))
    }

    @Test
    fun secondListen() {
        // The second listen is held to more.
        val take = spokenTake("pară", confidence = 0.45)
        assertTrue(OtherWord.heard("pară", "r", take))
        assertFalse(OtherWord.heard("pară", "r", take, warped = true))
    }

    @Test
    fun standsOut() {
        // „la” is one piece: one frame is all that sets it apart from silence, as with a cough's scrap.
        val unsure = OtherWord.check("la", "l", spokenTake("la", confidence = 0.45))
        assertFalse(unsure.said)
        assertTrue(abs((unsure.margin ?: 0.0) - RoWordLattice.Costs.standard.outside) < 1e-6, "${unsure.margin}")
        assertTrue(said("la", "l", "la", confidence = 0.6))
        // Two pieces stand out at the same certainty.
        assertTrue(said("rac", "r", "rac", confidence = 0.45))
    }

    @Test
    fun rivalWord() {
        // Another lesson word the take fits better is not the asked word, and is named.
        for ((asked, sound, take) in listOf(Triple("cal", "l", "cățel"), Triple("val", "l", "vaci"))) {
            val heard = spokenTake(take)
            assertTrue(OtherWord.heard(asked, sound, heard), "the lenient lattice alone takes $take for $asked")
            val fit = OtherWord.check(asked, sound, heard, rivals = lessonWords)
            assertFalse(fit.said)
            assertEquals(take, fit.rival?.word)
        }
    }

    @Test
    fun noRivalForTheWord() {
        // The asked word with another practised sound, without its vowel marks or among other words is still the word.
        for ((asked, sound, take) in listOf(
            Triple("zar", "z", "jar"), Triple("rac", "r", "lac"), Triple("ușă", "ș", "usă"), Triple("zebră", "z", "zebra"),
            Triple("cal", "l", "cai"), Triple("rac", "r", "rac"), Triple("rac", "r", "ă rac"), Triple("pară", "r", "pară"),
            Triple("scaun", "s", "tcaun"),
        )) {
            val fit = OtherWord.check(asked, sound, spokenTake(take), rivals = lessonWords)
            assertTrue(fit.said, "$take for $asked: ${fit.rival?.word ?: "-"}")
            assertNull(fit.rival)
        }
    }

    @Test
    fun variants() {
        // Every substitute of the practised sound at once, or left out.
        assertTrue(OtherWord.variants("rac", "r").containsAll(listOf("rac", "lac", "iac", "ac", "gac")))
        assertTrue(OtherWord.variants("ger", "ge").containsAll(listOf("ger", "gher", "jer", "der", "er")))
        assertTrue(OtherWord.variants("sos", "s").containsAll(listOf("sos", "șoș", "tot", "o")))
        assertFalse("șos" in OtherWord.variants("sos", "s"))
        assertEquals(setOf("mama"), OtherWord.variants("mama", "r"))
    }

    @Test
    fun rivalList() {
        // Rivals: three letters or more, letters only, each once.
        val rivals = RoRivalWords(listOf("Rac, rac!", "la", "Ţap", "țap", "a1b2c", "cățel"), bundledPieces)
        assertEquals(listOf("rac", "țap", "cățel"), rivals.words)
    }

    @Test
    fun noWordHeard() {
        assertTrue(OtherWord.heardNoWord(Heard.nothing))
        // What ESC-50 coughs came back as: empty, sometimes with frames of some certainty, or a scrap.
        assertTrue(OtherWord.heardNoWord(Heard(emptyList(), 0.96, 0.6, 2.0)))
        assertTrue(OtherWord.heardNoWord(heard("eni", confidence = 0.13)))
        // The least sure real word in the same run was „supă” at 0.59.
        assertFalse(OtherWord.heardNoWord(heard("supă", confidence = 0.59)))
        assertFalse(OtherWord.heardNoWord(heard("iar", confidence = 0.64)))
    }

    companion object {
        private val lessonWords: RoRivalWords by lazy {
            val content = File(System.getProperty("fonia.content") ?: error("fonia.content is not set: run the tests through Gradle"))
            RoRivalWords(FoniaContent.romanianWords(ContentSource.directory(content)), bundledPieces)
        }
    }
}
