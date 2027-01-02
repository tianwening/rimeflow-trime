package com.osfans.trime.rimeflow

data class VoiceCapabilities(
    val streamingPartials: Boolean = true,
    val punctuation: Boolean = true,
    val languages: List<String> = listOf("zh-CN"),
    val maxUtteranceSeconds: Int? = 120,
    val authRequired: Boolean = false,
)

data class VoiceSessionOptions(
    val language: String? = null,
    val punctuation: Boolean = true,
)

enum class VoiceErrorCode(val retryable: Boolean) {
    TIMEOUT(true),
    NETWORK(true),
    AUTHENTICATION(false),
    RATE_LIMITED(true),
    INVALID_AUDIO(false),
    PROTOCOL(false),
    CANCELLED(false),
    UNAVAILABLE(true),
    INTERNAL(false),
}

data class VoiceProviderError(
    val code: VoiceErrorCode,
    val message: String,
) {
    val retryable: Boolean get() = code.retryable
}

sealed interface VoiceProviderEvent {
    val sessionId: Long

    data class Partial(override val sessionId: Long, val text: String) : VoiceProviderEvent
    data class Final(override val sessionId: Long, val text: String) : VoiceProviderEvent
    data class Error(override val sessionId: Long, val error: VoiceProviderError) : VoiceProviderEvent
    data class Closed(override val sessionId: Long) : VoiceProviderEvent
}

enum class VoiceGateRejection {
    STALE_SESSION,
    INACTIVE_SESSION,
}

class VoiceSessionGuard(val sessionId: Long) {
    private enum class State { ACTIVE, FINALIZED, CANCELLED, CLOSED }

    private var state = State.ACTIVE

    val isActive: Boolean
        get() = state == State.ACTIVE

    fun cancel() {
        if (state == State.ACTIVE) {
            state = State.CANCELLED
        }
    }

    fun accept(event: VoiceProviderEvent): VoiceGateRejection? {
        if (event.sessionId != sessionId) {
            return VoiceGateRejection.STALE_SESSION
        }
        return when (event) {
            is VoiceProviderEvent.Partial -> {
                if (state == State.ACTIVE) null else VoiceGateRejection.INACTIVE_SESSION
            }
            is VoiceProviderEvent.Final -> {
                if (state != State.ACTIVE) {
                    VoiceGateRejection.INACTIVE_SESSION
                } else {
                    state = State.FINALIZED
                    null
                }
            }
            is VoiceProviderEvent.Error -> {
                if (state != State.ACTIVE && state != State.FINALIZED) {
                    VoiceGateRejection.INACTIVE_SESSION
                } else {
                    state = State.CLOSED
                    null
                }
            }
            is VoiceProviderEvent.Closed -> {
                if (state == State.CLOSED) {
                    VoiceGateRejection.INACTIVE_SESSION
                } else {
                    state = State.CLOSED
                    null
                }
            }
        }
    }
}

interface VoiceProviderSession {
    fun feed(pcm: FloatArray)
    fun finish()
    fun cancel()
}

interface VoiceProvider {
    val capabilities: VoiceCapabilities
    fun start(
        sessionId: Long,
        options: VoiceSessionOptions,
        emit: (VoiceProviderEvent) -> Unit,
    ): VoiceProviderSession
}
