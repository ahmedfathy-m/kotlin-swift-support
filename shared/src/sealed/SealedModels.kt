package com.fathy.showcase.sealed

import com.fathy.kotlinswiftsupport.annotations.SwiftEnumRepresentable

/** Represents the lifecycle of an asynchronous load. */
@SwiftEnumRepresentable
sealed interface LoadingState<out T> {
    /** Load has not started yet. */
    data object Idle : LoadingState<Nothing>

    /** Load is currently in progress. */
    data object Loading : LoadingState<Nothing>

    /** Load succeeded with [value]. */
    data class Loaded<T>(val value: T) : LoadingState<T>

    /** Load failed with a user-facing [message]. */
    data class Failure(val message: String) : LoadingState<Nothing>
}

/** Structured domain error exported as a direct-name Swift enum. */
@SwiftEnumRepresentable
sealed class NetworkError {
    /** Device has no active internet connection. */
    data object Offline : NetworkError()

    /** Request exceeded the timeout threshold. */
    data object Timeout : NetworkError()

    /** Backend responded with an unexpected HTTP [statusCode] and [reason]. */
    data class ServerError(val statusCode: Long, val reason: String) : NetworkError()
}

/** Empty sealed interface exported as an uninhabited `Sealed, Hashable` Swift enum. */
@SwiftEnumRepresentable
sealed interface EmptyEffect

/** Demonstrates refined properties and methods accepting/returning Swift sealed enums directly. */
class SealedDemoHelper {
    /** Formats a [LoadingState] of text into a concise summary string. */
    fun describe(state: LoadingState<String>): String = when (state) {
        LoadingState.Idle -> "Idle (not started)"
        LoadingState.Loading -> "Loading..."
        is LoadingState.Loaded -> "Loaded: ${state.value}"
        is LoadingState.Failure -> "Failed: ${state.message}"
    }

    /** Maps a [NetworkError] to a user-readable message. */
    fun errorMessage(error: NetworkError): String = when (error) {
        NetworkError.Offline -> "No internet connection"
        NetworkError.Timeout -> "The request timed out"
        is NetworkError.ServerError -> "HTTP ${error.statusCode}: ${error.reason}"
    }

    /** Wraps [text] in [LoadingState.Loaded]. */
    fun makeLoaded(text: String): LoadingState<String> = LoadingState.Loaded(text)
}
