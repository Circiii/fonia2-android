package tech.fonia.domain

import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The words a child in a lesson most likely says, for the word check to tell the asked word from another. Port of iOS `RomanianWordsTests`. */
@DisplayName("Romanian words of the lessons")
class RomanianWordsTests {
    private val words = FoniaContent.romanianWords(ContentSource.directory(Paths.content))

    @Test
    fun everyWordOnce() {
        assertTrue(words.size > 1000, "${words.size} words")
        assertEquals(words.size, words.toSet().size)
    }

    @ParameterizedTest
    @ValueSource(strings = ["rac", "cățel", "zână", "suc", "mașină", "țânțar"])
    fun holdsTheLessonWord(word: String) {
        assertTrue(word in words)
    }

    @Test
    fun lowerCaseLettersWithCommaBelow() {
        val letters = "abcdefghijklmnopqrstuvwxyzăâîșț".toSet()
        val odd = words.filter { it.isEmpty() || !it.all { c -> c in letters } }
        assertTrue(odd.isEmpty(), "${odd.take(5)}")
    }
}
