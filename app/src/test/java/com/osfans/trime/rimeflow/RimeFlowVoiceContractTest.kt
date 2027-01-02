/*
 * SPDX-FileCopyrightText: 2027 RimeFlow contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.rimeflow

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe

class RimeFlowVoiceContractTest :
    StringSpec({
        "retryable error codes match contract" {
            VoiceErrorCode.TIMEOUT.retryable shouldBe true
            VoiceErrorCode.NETWORK.retryable shouldBe true
            VoiceErrorCode.RATE_LIMITED.retryable shouldBe true
            VoiceErrorCode.UNAVAILABLE.retryable shouldBe true
            VoiceErrorCode.AUTHENTICATION.retryable shouldBe false
            VoiceErrorCode.CANCELLED.retryable shouldBe false
        }

        "session guard filters stale duplicate and cancelled events" {
            val guard = VoiceSessionGuard(7L)
            guard.accept(VoiceProviderEvent.Partial(6L, "old")) shouldBe VoiceGateRejection.STALE_SESSION
            guard.accept(VoiceProviderEvent.Partial(7L, "draft")).shouldBeNull()
            guard.accept(VoiceProviderEvent.Final(7L, "done")).shouldBeNull()
            guard.accept(VoiceProviderEvent.Final(7L, "dup")) shouldBe VoiceGateRejection.INACTIVE_SESSION
            guard.accept(VoiceProviderEvent.Closed(7L)).shouldBeNull()
            guard.accept(VoiceProviderEvent.Closed(7L)) shouldBe VoiceGateRejection.INACTIVE_SESSION

            val cancelled = VoiceSessionGuard(8L)
            cancelled.cancel()
            cancelled.accept(VoiceProviderEvent.Partial(8L, "late")) shouldBe VoiceGateRejection.INACTIVE_SESSION
            cancelled.accept(VoiceProviderEvent.Closed(8L)).shouldBeNull()
        }
    })
