package com.fathy.showcase.observables

import com.fathy.kotlinswiftsupport.annotations.Observable
import com.fathy.kotlinswiftsupport.annotations.SwiftEnumRepresentable
import com.fathy.showcase.enums.Priority
import com.fathy.showcase.suspendfn.ArticleRepository
import com.fathy.showcase.suspendfn.ArticleSummary
import com.fathy.showcase.suspendfn.DemoArticleRepository
import com.fathy.showcase.valueclasses.EventID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** One-shot UI events emitted by [ArticleListViewModel.events]. */
@SwiftEnumRepresentable
sealed interface ArticleListEvent {
    /** The user opened the article titled [title]. */
    data class Opened(val id: EventID, val title: String) : ArticleListEvent

    /** The article titled [title] was bookmarked. */
    data class Bookmarked(val title: String) : ArticleListEvent
}

/**
 * Classic multi-`StateFlow` MVVM ViewModel (no single `ViewState`), bridged to a same-named
 * `@MainActor @Observable` Swift class by `@Observable`.
 *
 * @property pageSize Number of articles loaded per refresh.
 */
@Observable
class ArticleListViewModel(
    val pageSize: Int = 3,
) : AutoCloseable {
    private val repository: ArticleRepository = DemoArticleRepository()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    private val _articles = MutableStateFlow<List<ArticleSummary>>(emptyList())

    /** Every loaded article. */
    val articles: StateFlow<List<ArticleSummary>> = _articles.asStateFlow()

    private val _isLoading = MutableStateFlow(false)

    /** `true` while a refresh is in flight. */
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

    private val _errorMessage = MutableStateFlow<String?>(null)

    /** User-facing error from the last refresh, if any. */
    val errorMessage: StateFlow<String?> = _errorMessage.asStateFlow()

    /** Search text (two-way bound from SwiftUI). */
    val query = MutableStateFlow("")

    /** Optional priority filter (two-way bound from SwiftUI). */
    val priorityFilter = MutableStateFlow<Priority?>(null)

    /** Articles matching [query] and [priorityFilter] (derived state). */
    val visibleArticles: StateFlow<List<ArticleSummary>> =
        combine(_articles, query, priorityFilter) { list, text, priority ->
            list.filter { article ->
                (text.isBlank() || article.title.contains(text.trim(), ignoreCase = true)) &&
                    (priority == null || article.priority == priority)
            }
        }.stateIn(scope, SharingStarted.Eagerly, emptyList())

    private val _events = MutableSharedFlow<ArticleListEvent>(extraBufferCapacity = 8)

    /** One-shot navigation / toast events (not state). */
    val events: SharedFlow<ArticleListEvent> = _events.asSharedFlow()

    /** Screen title (plain property, forwarded). */
    val title: String = "Articles"

    /** Number of completed refreshes. */
    var refreshCount: Long = 0L
        private set

    /** Reloads the catalog, updating [isLoading], [articles], and [errorMessage]. */
    fun refresh() {
        scope.launch {
            _isLoading.value = true
            _errorMessage.value = null
            try {
                _articles.value = repository.fetchCatalog(limit = pageSize)
                refreshCount++
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _errorMessage.value = e.message ?: "Refresh failed"
            } finally {
                _isLoading.value = false
            }
        }
    }

    /** Emits [ArticleListEvent.Opened] for the article with [id]. */
    fun select(id: EventID) {
        val article = _articles.value.firstOrNull { it.id == id } ?: return
        _events.tryEmit(ArticleListEvent.Opened(id = id, title = article.title))
    }

    /**
     * Bookmarks the article with [id] (cancellable `suspend` function, forwarded as `async throws`).
     *
     * @return `true` when the article exists.
     */
    suspend fun bookmark(id: EventID): Boolean {
        val article = repository.findArticle(id) ?: return false
        _events.emit(ArticleListEvent.Bookmarked(article.title))
        return true
    }

    /**
     * Parses a page size typed by the user (`kotlin.Result`, forwarded as `Result<Int32, any Error>`).
     */
    fun parsePageSize(raw: String): Result<Int> = runCatching {
        raw.trim().toInt().also { require(it in 1..10) { "Page size must be between 1 and 10" } }
    }

    /** Cancels in-flight work; called automatically when the Swift object is deallocated. */
    override fun close() {
        scope.cancel()
    }
}
