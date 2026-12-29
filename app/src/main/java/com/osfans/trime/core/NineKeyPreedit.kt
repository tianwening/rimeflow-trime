/* SPDX-FileCopyrightText: 2026 RimeFlow contributors */
/* SPDX-License-Identifier: GPL-3.0-or-later */

package com.osfans.trime.core

/**
 * Replaces the digit preedit of the RimeFlow nine-key schema with the pinyin
 * shown in the highlighted candidate's comment.
 *
 * Only applies when the schema is [SCHEMA_ID], the preedit contains digits and
 * separators only, the comment has the same number of syllable groups and each
 * group is pure ASCII letters. Anything else falls back to the original preedit
 * so the user never loses sight of the actual key sequence.
 */
internal object NineKeyPreedit {
    const val SCHEMA_ID = "rimeflow_t9"
    private const val CARET = '\u2038'
    private val PINYIN_TOKEN = Regex("[A-Za-z]+")
    private val SEPARATOR = Regex("[\\s']+")

    private data class Token(val start: Int, val end: Int) {
        val length: Int get() = end - start
    }

    fun transform(
        schemaId: String,
        composition: CompositionProto,
        highlightedComment: String?,
    ): CompositionProto {
        if (schemaId != SCHEMA_ID) return composition
        val preedit = composition.preedit ?: return composition
        val rawCaretIndex = preedit.indexOf(CARET)
        val hasCaret = rawCaretIndex >= 0
        if (hasCaret && preedit.indexOf(CARET, rawCaretIndex + 1) >= 0) return composition
        val text = if (hasCaret) preedit.removeRange(rawCaretIndex, rawCaretIndex + 1) else preedit
        if (text.isEmpty() || text.any { it !in '0'..'9' && !it.isWhitespace() && it != '\'' }) {
            return composition
        }
        val oldTokens = tokens(text)
        val newTokens =
            highlightedComment
                ?.trim()
                ?.split(SEPARATOR)
                ?.filter { it.isNotEmpty() }
                ?: return composition
        if (oldTokens.isEmpty() || oldTokens.size != newTokens.size) return composition
        if (newTokens.any { !PINYIN_TOKEN.matches(it) }) return composition

        val newStarts = IntArray(newTokens.size)
        var position = 0
        for (index in newTokens.indices) {
            newStarts[index] = position
            position += newTokens[index].length + 1
        }
        val newText = newTokens.joinToString(" ")

        fun withoutCaret(offset: Int): Int = if (hasCaret && offset > rawCaretIndex) offset - 1 else offset

        fun mapOffset(offset: Int): Int {
            if (offset <= 0) return 0
            if (offset >= text.length) return newText.length
            for (index in oldTokens.indices) {
                val token = oldTokens[index]
                if (offset <= token.end) {
                    val relative = (offset - token.start).coerceAtLeast(0)
                    val mapped =
                        if (token.length == 0) {
                            0
                        } else {
                            (relative.toFloat() * newTokens[index].length / token.length).toInt()
                        }
                    return newStarts[index] + mapped.coerceIn(0, newTokens[index].length)
                }
            }
            return newText.length
        }

        val mappedCaret = mapOffset(if (hasCaret) rawCaretIndex else withoutCaret(composition.cursorPos))
        val displayPreedit =
            if (hasCaret) {
                newText.substring(0, mappedCaret) + CARET + newText.substring(mappedCaret)
            } else {
                newText
            }
        fun displayOffset(offset: Int): Int = if (hasCaret && offset > mappedCaret) offset + 1 else offset

        return composition.copy(
            length = displayPreedit.length,
            cursorPos = mappedCaret,
            selStart = displayOffset(mapOffset(withoutCaret(composition.selStart))),
            selEnd = displayOffset(mapOffset(withoutCaret(composition.selEnd))),
            preedit = displayPreedit,
        )
    }

    private fun tokens(text: String): List<Token> {
        val result = mutableListOf<Token>()
        var start = -1
        for (index in text.indices) {
            val isDigit = text[index] in '0'..'9'
            if (isDigit && start < 0) start = index
            if (!isDigit && start >= 0) {
                result += Token(start, index)
                start = -1
            }
        }
        if (start >= 0) result += Token(start, text.length)
        return result
    }
}
