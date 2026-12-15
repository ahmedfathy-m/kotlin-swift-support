package com.fathy.showcase.flows

import com.fathy.kotlinswiftsupport.annotations.SwiftEnumRepresentable
import com.fathy.showcase.annotations.Immutable
import com.fathy.showcase.sealed.LoadingState
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.update

/** Snapshot emitted by [CounterStream.state]. */
@Immutable
data class CounterSnapshot(
    /** Current counter value. */
    val count: Long = 0L,
    /** Last recorded status as a generic [LoadingState]. */
    val status: LoadingState<Long> = LoadingState.Idle,
)

/** One-shot event emitted by [CounterStream.events]. */
@SwiftEnumRepresentable
sealed interface CounterEvent {
    /** Emitted whenever the counter changes by [delta]. */
    data class Changed(val delta: Long, val newTotal: Long) : CounterEvent

    /** Emitted when the counter is reset back to zero. */
    data object Reset : CounterEvent
}

/** Generic base controller proving inherited `StateFlow` refinement and inherited KDoc preservation. */
abstract class StreamController<S> {
    /** Emits the latest state snapshot to Swift as `KotlinStateFlow<S>`. */
    abstract val state: StateFlow<S>
}

/**
 * Interactive Flow showcase exposing `StateFlow`, `SharedFlow`, and a cold `Flow<Long>` countdown
 * bridged to Swift `AsyncSequence` (`KotlinStateFlow`, `KotlinSharedFlow`, `KotlinFlow`).
 */
class CounterStream : StreamController<CounterSnapshot>() {
    private val _state = MutableStateFlow(CounterSnapshot())
    override val state: StateFlow<CounterSnapshot> = _state.asStateFlow()

    private val _events = MutableSharedFlow<CounterEvent>(extraBufferCapacity = 16)

    /** Hot stream of one-shot [CounterEvent] notifications. */
    val events: SharedFlow<CounterEvent> = _events.asSharedFlow()

    /** Increments the counter by [delta] and emits a [CounterEvent.Changed] event. */
    fun increment(delta: Long = 1L) {
        var nextTotal = 0L
        _state.update { current ->
            nextTotal = current.count + delta
            current.copy(count = nextTotal, status = LoadingState.Loaded(nextTotal))
        }
        _events.tryEmit(CounterEvent.Changed(delta = delta, newTotal = nextTotal))
    }

    /** Resets the counter to zero and emits [CounterEvent.Reset]. */
    fun reset() {
        _state.value = CounterSnapshot(count = 0L, status = LoadingState.Idle)
        _events.tryEmit(CounterEvent.Reset)
    }

    /**
     * Emits a finite countdown from [from] down to `0` (250 ms per tick) to demonstrate
     * `KotlinFlow<Int>` completion and cooperative Swift `Task` cancellation.
     *
     * @param from Starting tick value.
     * @return Cold countdown stream.
     */
    fun countdown(from: Long = 5L): Flow<Long> = flow {
        for (tick in from downTo 0L) {
            emit(tick)
            if (tick > 0L) delay(250L)
        }
    }
}
