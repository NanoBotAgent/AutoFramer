package com.autoframer.core.fsm

/**
 * The camera flow state machine. Pure and total: every (state, event) pair has
 * a defined outcome — invalid events are rejected (stay + reason), never throw.
 *
 * States: LIVE_PREVIEW → SCANNING → CANDIDATE_READY → LOCKED_CROP → CAPTURING
 * → GRADING → SAVED → LIVE_PREVIEW, with explicit error paths back to
 * LIVE_PREVIEW / LOCKED_CROP.
 */
enum class CameraState {
    LIVE_PREVIEW,
    SCANNING,
    CANDIDATE_READY,
    LOCKED_CROP,
    CAPTURING,
    GRADING,
    SAVED,
}

sealed class Event {
    data object ScanStarted : Event()
    data class CandidateFound(val stable: Boolean) : Event()
    data object CandidateLost : Event()
    data object UserLocked : Event()
    data object UserUnlocked : Event()
    data object UserAdjusted : Event()
    data object CaptureRequested : Event()
    data object Captured : Event()
    data object CaptureFailed : Event()
    data class Graded(val ok: Boolean) : Event()
    data object Saved : Event()
    data object SaveFailed : Event()
    data object Reset : Event()
}

data class Transition(
    val from: CameraState,
    val to: CameraState,
    val event: Event,
    val accepted: Boolean,
    val reason: String? = null,
) {
    val isSelfTransition: Boolean get() = accepted && from == to
}

object CameraStateMachine {

    private val table: Map<CameraState, Map<Class<out Event>, Pair<CameraState, String>>> = mapOf(
        CameraState.LIVE_PREVIEW to mapOf(
            Event.ScanStarted::class.java to (CameraState.SCANNING to "auto-scan armed"),
            Event.UserLocked::class.java to (CameraState.LOCKED_CROP to "manual box locked"),
            Event.CaptureRequested::class.java to (CameraState.CAPTURING to "direct capture"),
            Event.Reset::class.java to (CameraState.LIVE_PREVIEW to "already live"),
        ),
        CameraState.SCANNING to mapOf(
            Event.CandidateFound::class.java to (CameraState.CANDIDATE_READY to "stable candidate"),
            Event.CandidateLost::class.java to (CameraState.LIVE_PREVIEW to "no subject"),
            Event.Reset::class.java to (CameraState.LIVE_PREVIEW to "user cancel"),
        ),
        CameraState.CANDIDATE_READY to mapOf(
            Event.UserLocked::class.java to (CameraState.LOCKED_CROP to "locked"),
            Event.CandidateLost::class.java to (CameraState.LIVE_PREVIEW to "subject left frame"),
            Event.Reset::class.java to (CameraState.LIVE_PREVIEW to "user cancel"),
            Event.UserAdjusted::class.java to (CameraState.CANDIDATE_READY to "re-scored"),
        ),
        CameraState.LOCKED_CROP to mapOf(
            Event.UserAdjusted::class.java to (CameraState.LOCKED_CROP to "drag/resize"),
            Event.UserUnlocked::class.java to (CameraState.CANDIDATE_READY to "unlocked, keep candidate"),
            Event.CaptureRequested::class.java to (CameraState.CAPTURING to "shutter"),
            Event.Reset::class.java to (CameraState.LIVE_PREVIEW to "discard crop"),
        ),
        CameraState.CAPTURING to mapOf(
            Event.Captured::class.java to (CameraState.GRADING to "frame captured"),
            Event.CaptureFailed::class.java to (CameraState.LOCKED_CROP to "capture error, crop kept"),
            Event.Reset::class.java to (CameraState.LIVE_PREVIEW to "abort capture"),
        ),
        CameraState.GRADING to mapOf(
            Event.Graded::class.java to (CameraState.GRADING to "graded preview updated"),
            Event.Saved::class.java to (CameraState.SAVED to "exported to gallery"),
            Event.SaveFailed::class.java to (CameraState.GRADING to "export error, graded kept"),
            Event.Reset::class.java to (CameraState.LIVE_PREVIEW to "retake"),
        ),
        CameraState.SAVED to mapOf(
            Event.Reset::class.java to (CameraState.LIVE_PREVIEW to "back to viewfinder"),
        ),
    )

    fun transition(state: CameraState, event: Event): Transition {
        val row = table[state] ?: emptyMap()
        val target = row[event.javaClass]
        return if (target != null) {
            Transition(state, target.first, event, accepted = true, reason = target.second)
        } else {
            Transition(
                state, state, event, accepted = false,
                reason = "event ${event.javaClass.simpleName} not allowed in $state",
            )
        }
    }

    /** Analysis runs only while unlocked and not capturing/grading. */
    fun analysisActive(state: CameraState): Boolean =
        state == CameraState.LIVE_PREVIEW || state == CameraState.SCANNING ||
            state == CameraState.CANDIDATE_READY
}
