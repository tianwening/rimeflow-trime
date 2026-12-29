/* SPDX-FileCopyrightText: 2026 RimeFlow contributors */
/* SPDX-License-Identifier: GPL-3.0-or-later */

package com.osfans.trime.core

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe

private fun composition(
    preedit: String,
    cursorPos: Int = preedit.length,
    selStart: Int = preedit.length,
    selEnd: Int = preedit.length,
) = CompositionProto(
    length = preedit.length,
    cursorPos = cursorPos,
    selStart = selStart,
    selEnd = selEnd,
    preedit = preedit,
)

class NineKeyPreeditTest :
    StringSpec({
        "turns digit preedit into the highlighted candidate comment" {
            val result =
                NineKeyPreedit.transform(
                    NineKeyPreedit.SCHEMA_ID,
                    CompositionProto(
                        length = 7,
                        cursorPos = 6,
                        selStart = 0,
                        selEnd = 6,
                        preedit = "64 426\u2038",
                        commitTextPreview = "你好",
                    ),
                    "ni hao",
                )
            result.preedit shouldBe "ni hao\u2038"
            result.length shouldBe 7
            result.cursorPos shouldBe 6
            result.selStart shouldBe 0
            result.selEnd shouldBe 6
            result.commitTextPreview shouldBe "你好"
        }

        "keeps manual apostrophe groups aligned with comment syllables" {
            val result =
                NineKeyPreedit.transform(
                    NineKeyPreedit.SCHEMA_ID,
                    composition("64'426\u2038", cursorPos = 6, selStart = 0, selEnd = 6),
                    "ni hao",
                )
            result.preedit shouldBe "ni hao\u2038"
            result.cursorPos shouldBe 6
        }

        "maps a caret inside a group into the replacement syllable" {
            val result =
                NineKeyPreedit.transform(
                    NineKeyPreedit.SCHEMA_ID,
                    composition("6\u20384", cursorPos = 1, selStart = 0, selEnd = 1),
                    "ni",
                )
            result.preedit shouldBe "n\u2038i"
            result.cursorPos shouldBe 1
            result.selStart shouldBe 0
            result.selEnd shouldBe 1
        }

        "falls back when group counts do not match" {
            val original = composition("64426")
            NineKeyPreedit.transform(NineKeyPreedit.SCHEMA_ID, original, "ni hao a") shouldBe original
        }

        "falls back when the comment is not pure pinyin" {
            val original = composition("64")
            NineKeyPreedit.transform(NineKeyPreedit.SCHEMA_ID, original, "你") shouldBe original
            NineKeyPreedit.transform(NineKeyPreedit.SCHEMA_ID, original, "ni3") shouldBe original
        }

        "falls back when the comment is empty or the preedit is not digits" {
            val original = composition("64")
            NineKeyPreedit.transform(NineKeyPreedit.SCHEMA_ID, original, "") shouldBe original
            NineKeyPreedit.transform(NineKeyPreedit.SCHEMA_ID, original, null) shouldBe original

            val typed = composition("ni")
            NineKeyPreedit.transform(NineKeyPreedit.SCHEMA_ID, typed, "ni") shouldBe typed
        }

        "does not touch other schemas" {
            val original = composition("64")
            NineKeyPreedit.transform("rime_ice", original, "ni") shouldBe original
            NineKeyPreedit.transform("luna_pinyin", original, "ni") shouldBe original
        }
    })
