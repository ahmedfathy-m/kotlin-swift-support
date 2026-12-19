package com.fathy.showcase.observables

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * App-wide ViewModel base class, listed in `observables.baseClasses` (`iosApp/module.yaml`): its subclasses become
 * observable Swift classes without `@Observable`.
 */
abstract class ScreenViewModel<State : Any>(initialState: State) {
    private val _state = MutableStateFlow(initialState)

    /** Current screen state. */
    val state: StateFlow<State> = _state.asStateFlow()

    protected fun setState(newState: State) {
        _state.value = newState
    }
}

/** Not annotated: bridged because it inherits from [ScreenViewModel]. */
class CounterViewModel : ScreenViewModel<String>("Tapped 0 times") {
    private val _count = MutableStateFlow(0)

    /** Number of taps. */
    val count: StateFlow<Int> = _count.asStateFlow()

    /** Counts one tap. */
    fun increment() {
        _count.value++
        setState("Tapped ${_count.value} times")
    }
}
