package com.fathy.showcase.suspendfn

import com.fathy.showcase.annotations.Identifiable
import com.fathy.showcase.annotations.Immutable
import com.fathy.showcase.annotations.SwiftName
import com.fathy.showcase.enums.Priority
import com.fathy.showcase.sealed.LoadingState
import com.fathy.showcase.valueclasses.EventID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/**
 * Immutable article summary returned by cancellable `suspend` repository functions.
 *
 * @property id Unique article identifier (`EventID` value class).
 * @property title Headline shown in the iOS showcase list.
 * @property publishedAt Publication timestamp (`Date` in Swift).
 * @property readTime Estimated reading duration (`TimeInterval` in Swift).
 * @property priority Editorial priority (`Priority` native Swift enum).
 */
@Immutable
@Identifiable
data class ArticleSummary(
    val id: EventID,
    val title: String,
    val publishedAt: Instant = Instant.fromEpochSeconds(1_765_000_000L),
    val readTime: Duration = 4.minutes,
    val priority: Priority = Priority.MEDIUM,
)

/**
 * Clean Architecture repository interface demonstrating cancellable `suspend` function bridging
 * across interfaces, concrete implementations, refined types, default arguments, and error propagation.
 */
interface ArticleRepository {
    /**
     * Fetches up to [limit] articles from the simulated remote catalog.
     *
     * @param limit Maximum number of articles to return.
     * @return List of [ArticleSummary] items.
     */
    suspend fun fetchCatalog(limit: Int = 3): List<ArticleSummary>

    /**
     * Looks up a single article by its type-safe [id].
     *
     * @param id Type-safe [EventID].
     * @return Matching [ArticleSummary], or `null` when absent.
     */
    suspend fun findArticle(id: EventID): ArticleSummary?

    /**
     * Simulates a long-running network operation for [durationMillis] milliseconds.
     *
     * Cancelling the awaiting Swift `Task` immediately cancels this Kotlin coroutine and
     * runs its `CancellationException` cleanup path.
     *
     * @param durationMillis Total simulated work time in milliseconds.
     * @return [LoadingState.Loaded] when finished without cancellation.
     */
    suspend fun runCancellableJob(durationMillis: Long = 3_000L): LoadingState<String>

    /** Performs a fire-and-wait synchronization returning `Unit` (`Void` in Swift). */
    suspend fun syncBookmarks()

    /**
     * Demonstrates Kotlin exception propagation into Swift `do / catch`.
     *
     * @param shouldFail When `true`, throws an [IllegalStateException].
     * @return Success message when [shouldFail] is `false`.
     */
    suspend fun simulateFailure(shouldFail: Boolean = true): String
}

/**
 * In-memory showcase implementation of [ArticleRepository] that tracks cooperative cancellation
 * and completion counts so SwiftUI can observe Kotlin coroutine cancellation live.
 */
class DemoArticleRepository : ArticleRepository {
    private var _cancellationCount: Long = 0L
    private var _completedCount: Long = 0L

    /** Number of times [runCancellableJob] was cancelled cooperatively from Swift. */
    val cancellationCount: Long
        get() = _cancellationCount

    /** Number of times [runCancellableJob] completed normally. */
    val completedCount: Long
        get() = _completedCount

    private val catalog = listOf(
        ArticleSummary(
            id = EventID(1L),
            title = "Cancellable Suspend Functions in KMP",
            publishedAt = Instant.fromEpochSeconds(1_765_000_000L),
            readTime = 5.minutes,
            priority = Priority.HIGH,
        ),
        ArticleSummary(
            id = EventID(2L),
            title = "Zero-Overhead Value Classes on iOS",
            publishedAt = Instant.fromEpochSeconds(1_765_086_400L),
            readTime = 3.minutes,
            priority = Priority.MEDIUM,
        ),
        ArticleSummary(
            id = EventID(3L),
            title = "Swift 6 Strict Concurrency & @Immutable",
            publishedAt = Instant.fromEpochSeconds(1_765_172_800L),
            readTime = 7.minutes,
            priority = Priority.CRITICAL,
        ),
    )

    override suspend fun fetchCatalog(limit: Int): List<ArticleSummary> {
        delay(120L)
        return catalog.take(limit.coerceAtLeast(0))
    }

    override suspend fun findArticle(id: EventID): ArticleSummary? {
        delay(80L)
        return catalog.firstOrNull { it.id == id }
    }

    override suspend fun runCancellableJob(durationMillis: Long): LoadingState<String> {
        try {
            val steps = 20
            val stepMs = (durationMillis / steps).coerceAtLeast(10L)
            repeat(steps) {
                delay(stepMs)
            }
            _completedCount++
            return LoadingState.Loaded("Completed after ${durationMillis}ms")
        } catch (e: CancellationException) {
            _cancellationCount++
            throw e
        }
    }

    override suspend fun syncBookmarks() {
        delay(60L)
    }

    override suspend fun simulateFailure(shouldFail: Boolean): String {
        delay(60L)
        if (shouldFail) {
            throw IllegalStateException("Backend returned HTTP 503 (Simulated)")
        }
        return "Recovered cleanly"
    }

    /** Demonstrates `@SwiftName` with custom argument label on a `suspend` function. */
    @SwiftName("fetchByPriority(_:)")
    suspend fun loadArticlesForPriority(priority: Priority): List<ArticleSummary> {
        delay(80L)
        return catalog.filter { it.priority == priority }
    }

    /** Demonstrates ARC `do*` prefix cleanup on a `suspend` function (`initSession()` in Swift). */
    suspend fun initSession(): Boolean {
        delay(50L)
        return true
    }
}

/**
 * Top-level cancellable `suspend` function bridged directly to module-level Swift.
 *
 * @param name Recipient name.
 * @return Greeting string after a short suspension.
 */
suspend fun fetchRemoteGreeting(name: String = "Swift 6"): String {
    delay(60L)
    return "Hello from cancellable Kotlin coroutine, $name!"
}
