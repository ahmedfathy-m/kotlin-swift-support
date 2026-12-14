package com.fathy.showcase.structs

import com.fathy.showcase.annotations.Identifiable
import com.fathy.showcase.annotations.SwiftStruct
import com.fathy.showcase.enums.Priority
import com.fathy.showcase.valueclasses.EventID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/**
 * Author of an [ArticleDraft] (nested `@SwiftStruct`).
 *
 * @property name Display name.
 * @property handle Optional social handle.
 */
@SwiftStruct(codable = true)
data class DraftAuthor(
    val name: String,
    val handle: String? = null,
)

/**
 * An editable article draft, mirrored as a Swift value-type `struct` (`Hashable`, `Sendable`,
 * `Identifiable`, and `Codable` via `codable = true`): mutate it freely in Swift, persist it with `JSONEncoder`, and pass it
 * back to Kotlin APIs.
 *
 * @property id Stable draft identifier (`EventID` value class).
 * @property title Headline.
 * @property body Article text.
 * @property priority Editorial priority (bridged Kotlin enum).
 * @property tags Free-form tags.
 * @property author Draft author (nested struct).
 * @property updatedAt Last save time (`Date` in Swift).
 */
@SwiftStruct(codable = true)
@Identifiable
data class ArticleDraft(
    val id: EventID,
    val title: String,
    val body: String = "",
    val priority: Priority = Priority.MEDIUM,
    val tags: List<String> = emptyList(),
    val author: DraftAuthor,
    val updatedAt: Instant = Instant.fromEpochSeconds(1_765_000_000L),
)

/** Kotlin-side store whose APIs take and return [ArticleDraft] (bridged as Swift structs). */
class DraftEditor {
    private val _drafts = MutableStateFlow(
        listOf(
            ArticleDraft(
                id = EventID(1L),
                title = "Value types across the bridge",
                body = "Kotlin data classes become Swift structs.",
                priority = Priority.HIGH,
                tags = listOf("swift", "kmp"),
                author = DraftAuthor("Ada", handle = "@ada"),
            ),
            ArticleDraft(
                id = EventID(2L),
                title = "Codable for free",
                author = DraftAuthor("Grace"),
            ),
        ),
    )

    /** All saved drafts. */
    val drafts: StateFlow<List<ArticleDraft>> = _drafts.asStateFlow()

    /** Number of successful [save] calls. */
    var saveCount: Int = 0
        private set

    /**
     * Saves [draft] (inserting or replacing by id), bumping `updatedAt` by one minute.
     *
     * @return The stored draft.
     */
    fun save(draft: ArticleDraft): ArticleDraft {
        val stored = draft.copy(updatedAt = draft.updatedAt + 1.minutes)
        _drafts.update { list ->
            if (list.any { it.id == stored.id }) list.map { if (it.id == stored.id) stored else it } else list + stored
        }
        saveCount++
        return stored
    }

    /** Word count of [draft]'s body, computed in Kotlin. */
    fun wordCount(draft: ArticleDraft): Int = draft.body.split(Regex("\\s+")).count { it.isNotBlank() }
}
