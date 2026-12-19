package com.vishwa.neverup.domain

import java.util.Locale

data class EmergencyEvaluation(
    val matchedWordsCount: Int,
    val totalWords: Int,
    val isCompleted: Boolean,
    val firstMismatchIndex: Int? = null,
    val expectedWord: String? = null,
    val typedWord: String? = null
)

/** Evaluates the 50-word Emergency dismissal challenge without wiping valid typed progress. */
object EmergencyChallengeEvaluator {

    const val PASSAGE: String =
        "Every morning is a new chance to stand up and begin again. " +
            "Small steps taken each day build a strong body and a strong mind. " +
            "Never ever give up on yourself, because the work you do today " +
            "shapes the person you will be tomorrow. Get up now and keep going."

    val rawTargetWords: List<String> = splitTokens(PASSAGE)
    val normalizedTargetWords: List<String> = rawTargetWords.map(::normalizeWord)

    fun evaluate(typedText: String): EmergencyEvaluation {
        val typedTokens = splitTokens(typedText)
        val normalizedTyped = typedTokens.map(::normalizeWord).filter { it.isNotEmpty() }

        var matchedPrefix = 0
        val compareLimit = minOf(normalizedTyped.size, normalizedTargetWords.size)
        while (matchedPrefix < compareLimit &&
            normalizedTyped[matchedPrefix] == normalizedTargetWords[matchedPrefix]
        ) {
            matchedPrefix++
        }

        val hasMismatch = matchedPrefix < normalizedTyped.size && matchedPrefix < normalizedTargetWords.size
        val extraWords = normalizedTyped.size > normalizedTargetWords.size

        val mismatchIdx = when {
            hasMismatch -> matchedPrefix
            extraWords -> normalizedTargetWords.size
            else -> null
        }

        val expected = if (hasMismatch) rawTargetWords[matchedPrefix] else null
        val typedAtMismatch = when {
            hasMismatch -> typedTokens.getOrNull(matchedPrefix)
            extraWords -> typedTokens.getOrNull(normalizedTargetWords.size)
            else -> null
        }

        val completed = matchedPrefix == normalizedTargetWords.size &&
            normalizedTyped.size == normalizedTargetWords.size

        return EmergencyEvaluation(
            matchedWordsCount = matchedPrefix,
            totalWords = normalizedTargetWords.size,
            isCompleted = completed,
            firstMismatchIndex = mismatchIdx,
            expectedWord = expected,
            typedWord = typedAtMismatch
        )
    }

    fun splitTokens(text: String): List<String> =
        text.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }

    fun normalizeWord(token: String): String =
        token.lowercase(Locale.US).replace(Regex("[^a-z0-9']"), "")
}
