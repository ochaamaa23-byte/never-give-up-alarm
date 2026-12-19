package com.vishwa.neverup.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EmergencyChallengeEvaluatorTest {

    @Test
    fun `passage has exactly 50 words`() {
        assertEquals(50, EmergencyChallengeEvaluator.rawTargetWords.size)
        assertEquals(50, EmergencyChallengeEvaluator.normalizedTargetWords.size)
    }

    @Test
    fun `accepts case insensitive matching and punctuation variations when all 50 words match`() {
        val lowercaseNoPunct = EmergencyChallengeEvaluator.PASSAGE
            .lowercase()
            .replace(".", "")
            .replace(",", "")
        val result = EmergencyChallengeEvaluator.evaluate(lowercaseNoPunct)
        assertTrue(result.isCompleted)
        assertEquals(50, result.matchedWordsCount)
        assertNull(result.firstMismatchIndex)
    }

    @Test
    fun `reports mismatch word index without discarding prior matched count`() {
        val words = EmergencyChallengeEvaluator.rawTargetWords.take(5).toMutableList()
        // Corrupt word #3 (0-based index 2)
        words[2] = "wrongword"
        val result = EmergencyChallengeEvaluator.evaluate(words.joinToString(" "))
        assertFalse(result.isCompleted)
        assertEquals(2, result.matchedWordsCount)
        assertEquals(2, result.firstMismatchIndex)
        assertEquals("is", result.expectedWord)
        assertNotNull(result.typedWord)
    }

    @Test
    fun `partial input never completes challenge`() {
        val half = EmergencyChallengeEvaluator.rawTargetWords.take(49).joinToString(" ")
        val result = EmergencyChallengeEvaluator.evaluate(half)
        assertFalse(result.isCompleted)
        assertEquals(49, result.matchedWordsCount)
    }
}
