package tech.fonia.words

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** The asked-word gate, with the cases of iOS `RoWordsCheckTests`. */
class OtherWordTests {
    private fun heard(text: String, confidence: Double = 0.9) =
        Heard(text.split(' ').filter { it.isNotEmpty() }.map { HeardWord(it, 0.0, 0.3, confidence) }, 0.4, confidence, 1.0)

    @Test
    fun anotherWord() {
        assertFalse(OtherWord.heardAsked("pară", "r", heard("val")))
        assertFalse(OtherWord.heardAsked("rac", "r", heard("balon")))
        assertFalse(OtherWord.heardAsked("sanie", "s", heard("mașină")))
        assertFalse(OtherWord.heardAsked("lună", "l", heard("casa")))
        // Seen in the iOS simulator: „casă” said for „suc” was praised for its S.
        assertFalse(OtherWord.heardAsked("suc", "s", heard("casă")))
        assertFalse(OtherWord.heardAsked("păsărică", "s", heard("casă")))
    }

    @Test
    fun sameWordOtherSound() {
        // The practised sound is the sound judge's business, never the recogniser's.
        assertTrue(OtherWord.heardAsked("rac", "r", heard("lac")))
        assertTrue(OtherWord.heardAsked("rac", "r", heard("iac")))
        assertTrue(OtherWord.heardAsked("rac", "r", heard("ac")))
        assertTrue(OtherWord.heardAsked("sanie", "s", heard("șanie")))
        assertTrue(OtherWord.heardAsked("țap", "ț", heard("tsap")))
        assertTrue(OtherWord.heardAsked("cer", "ce", heard("ser")))
        assertTrue(OtherWord.heardAsked("ger", "ge", heard("jer")))
        assertTrue(OtherWord.heardAsked("mure", "r", heard("mule")))
        assertTrue(OtherWord.heardAsked("mașină", "ș", heard("masina")))
        // A hard G or C, as the recogniser writes it.
        assertTrue(OtherWord.heardAsked("ger", "ge", heard("gher")))
        assertTrue(OtherWord.heardAsked("gem", "ge", heard("che")))
    }

    @Test
    fun slips() {
        // What the recogniser wrote for synthetic words: „sunc”, „sulpă”, „șan”. One letter in three, not more.
        assertTrue(OtherWord.heardAsked("supă", "s", heard("sulpă")))
        assertTrue(OtherWord.heardAsked("șah", "ș", heard("șan")))
        assertTrue(OtherWord.heardAsked("suc", "s", heard("sunc")))
        assertFalse(OtherWord.heardAsked("suc", "s", heard("sunca")))
        assertFalse(OtherWord.heardAsked("car", "r", heard("km")))
    }

    @Test
    fun unsure() {
        assertFalse(OtherWord.heardAsked("pară", "r", heard("pară", confidence = 0.35)))
        assertFalse(OtherWord.heardAsked("pară", "r", Heard.nothing))
        // Seen in the iOS simulator: the recorded „sare” came back as „ri”.
        assertFalse(OtherWord.heardAsked("sare", "s", heard("ri")))
        // Hums and fillers the recogniser wrote down.
        assertFalse(OtherWord.heardAsked("leu", "l", heard("mm")))
        assertFalse(OtherWord.heardAsked("suc", "s", heard("nu știu")))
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

    @Test
    fun partsAndRepeats() {
        // A breath or a filler beside the word, the word twice, a sound before it: still the word.
        assertTrue(OtherWord.heardAsked("rac", "r", heard("ă rac")))
        assertTrue(OtherWord.heardAsked("stea", "s", heard("steastea")))
        assertTrue(OtherWord.heardAsked("rață", "ț", heard("zdrață")))
    }
}
