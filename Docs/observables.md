# `@Observable` Classes → SwiftUI Observable Classes (`observables`)

Shared ViewModels and stores that expose `StateFlow`s normally require writing a repetitive Swift wrapper class for every ViewModel just to bridge `StateFlow` updates into SwiftUI observation and tie cleanup to `deinit`.

`observables` generates a same-named Swift class automatically (`KotlinObservables.swift`), turning every public `StateFlow` into a SwiftUI-tracked property and forwarding all other members. It supports both Apple's modern **Observation** framework (`@Observable`, iOS 17+) and **Combine** (`ObservableObject` + `@Published`, iOS 13+), and can optionally mirror your Kotlin superclass hierarchy in Swift (`traceInheritance: true`).

## Kotlin

The plugin emits `com.fathy.kotlinswiftsupport.annotations.Observable` automatically when `observables.emitAnnotation` is `true` — no hand-written annotation class is required:

```kotlin
import com.fathy.kotlinswiftsupport.annotations.Observable

@Observable
class ArticleListViewModel(val pageSize: Int = 3) : AutoCloseable {
    val articles: StateFlow<List<ArticleSummary>> = ...
    val isLoading: StateFlow<Boolean> = ...
    val query: MutableStateFlow<String> = MutableStateFlow("")
    val events: SharedFlow<ArticleListEvent> = ...

    fun refresh() { ... }
    suspend fun bookmark(id: EventID): Boolean = ...
    override fun close() { ... }
}
```

### Without annotations (`baseClasses`)

List your ViewModel base classes to bridge all their subclasses without annotating each one. This adds to the annotation: annotated classes are bridged as well, and a class matching both is bridged once.

```yaml
observables:
  baseClasses:
    - androidx.lifecycle.ViewModel
    - com.example.presentation.base.BaseViewModel
```

```kotlin
abstract class BaseViewModel<State : Any>(initial: State) : ViewModel() { ... }  // skipped: abstract

class HomeViewModel : BaseViewModel<HomeState>(HomeState())  // bridged
class SettingsViewModel : ViewModel()                        // bridged

@Observable
class SessionStore { ... }                                   // bridged: annotated
```

- **Indirect subclasses count**, as long as the classes in between are scanned (`sourceModules`). If `BaseViewModel` comes from a library or an unscanned module, the plugin cannot see that it extends `ViewModel`, so list `BaseViewModel` too.
- **Unsupported subclasses are skipped**, not reported: abstract, generic, sealed, and non-public classes, and objects. Annotating such a class with `@Observable` is still an error.
- **Use `exclude`** to leave out individual subclasses.
- **Names** are fully qualified, or simple to match any package. Interfaces work too.

## Generated Swift & SwiftUI Usage

### Observation framework (`type: swiftObservation`, default)

```swift
// Generated inside KotlinModules (KotlinObservables.swift):
@MainActor
@Observable
public final class ArticleListViewModel: _KotlinBridgedObservable {
    public private(set) var articles: [ArticleSummary]
    public private(set) var isLoading: Bool
    public var query: String                           // two-way: writes MutableStateFlow.value
    public var events: KotlinSharedFlow<ArticleListEvent> { get }

    public convenience init(pageSize: Int32 = 3)
    public func refresh()
    public func bookmark(id: EventID, isolation: isolated (any Actor)? = #isolation) async throws -> Bool
}

// SwiftUI view — zero boilerplate wrapper needed
struct ArticleListView: View {
    @State private var viewModel = ArticleListViewModel()

    var body: some View {
        VStack {
            TextField("Search", text: $viewModel.query)
            List(viewModel.articles) { article in
                Text(article.title)
            }
        }
        .collect(viewModel.events) { event in
            handle(event)
        }
    }
}
```

### Combine (`type: combine`)

Set `observables.type: combine` to target `ObservableObject` + `@Published` instead of `@Observable`:

```swift
@MainActor
public final class ArticleListViewModel: ObservableObject, _KotlinBridgedObservable {
    @Published public private(set) var articles: [ArticleSummary]
    @Published public private(set) var isLoading: Bool
    @Published public var query: String
    ...
}
```

## Class Hierarchy Mirroring (`traceInheritance: true`)

By default (`traceInheritance: false`), each bridged class is generated as a standalone `final` Swift class that flattens inherited members from scanned superclasses.

When `traceInheritance: true` is enabled:
- Every scanned Kotlin superclass of a bridged class (stopping before interfaces and third-party library classes such as `androidx.lifecycle.ViewModel`) is also generated as an observable Swift base class.
- Generated Swift subclasses inherit directly from that base class (`public final class PostsViewModel: BaseViewModel<PostsState, PostsEvent, PostsEffect>`) without duplicating inherited `StateFlow`s, methods, or `deinit` cleanup.
- `suspend` functions on a generic base class (including those using the base class's type parameters, such as `suspend fun setEvent(event: Event, until: (State) -> Boolean)`) and eligible top-level `suspend` extensions targeting it are generated once on the base class (or a constrained `extension BaseViewModel where ...`) and inherited by every subclass, so they are also available in `extension BaseViewModel`.
- Swift extensions can target the shared base class (`extension BaseViewModel { ... }`).

## How It Works

- **Same name, hidden Kotlin backing object:** The generated Swift class takes the Kotlin class's name (or its `@SwiftName`). The underlying Kotlin class is hidden as `__Name` in `KotlinModules.apinotes` and kept `private` inside the Swift wrapper; bridged APIs (such as DI factories) automatically convert between `__Name` and the generated Swift class.
- **Tracked `StateFlow` properties:**
  - Every public `StateFlow<T>` becomes a `public private(set) var`, seeded synchronously from `StateFlow.value` (avoiding an empty initial-render flash) and updated by `@MainActor` collector tasks that hold `self` weakly.
  - Every public `MutableStateFlow<T>` becomes a two-way `public var` whose setter writes back to Kotlin `setValue(_:)` (skipping duplicate echo updates), enabling direct SwiftUI bindings like `$viewModel.query`.
- **Member forwarding:**
  - `SharedFlow` and `Flow` properties and Flow-returning methods pass through untracked so you can collect them with `.collect(viewModel.events)` or `for await`.
  - Plain properties, companion members (`static`), functions, cancellable `suspend` functions (including typed lambda parameters and constrained top-level `suspend` extensions matching the subclass's generic bounds), and `Result` / `Either` / `@Throws` functions forward cleanly with refined Swift types, defaults, ARC `do*` cleanup, `@SwiftName`, and DocC comments.
- **Automatic lifecycle cleanup:** `deinit` cancels all collector tasks and calls `close()` when the Kotlin class implements `AutoCloseable` (`close()` is not forwarded as a public Swift method).
- **Multi-module annotation emission:** In multi-module projects, set `observables.emitAnnotation: true` on the module that owns your ViewModels (e.g. `presentation/module.yaml`) and `observables.emitAnnotation: false` on downstream modules (`iosApp/module.yaml`) to avoid duplicate annotation classes.
- **Validation (both `generateSwift` modes):** Annotated types must be public, non-generic, non-abstract classes (not interfaces, objects, enums, sealed classes, or value classes). Requires `flows.enabled: true`.

## Configuration

```yaml
plugins:
  kotlin-swift-support:
    observables:
      enabled: true
      emitAnnotation: true
      type: swiftObservation   # swiftObservation (default) | combine
      traceInheritance: false
      baseClasses: []          # e.g. [androidx.lifecycle.ViewModel]
      exclude: []
```

| Option | Default | Description |
| --- | --- | --- |
| `enabled` | `true` | Enable or disable observable Swift class generation. Requires `flows.enabled: true`. |
| `emitAnnotation` | `true` | Emit `com.fathy.kotlinswiftsupport.annotations.Observable` into this module's generated Kotlin sources. Set `false` on downstream modules in multi-module projects. |
| `type` | `"swiftObservation"` | Observation backend: `"swiftObservation"` (`@Observable`, iOS 17+) or `"combine"` (`ObservableObject` + `@Published`, iOS 13+). |
| `traceInheritance` | `false` | Mirror scanned Kotlin superclasses (stopping before external library types) as Swift superclasses instead of flattening inherited members. |
| `baseClasses` | `[]` | Simple or fully-qualified names of classes whose subclasses are bridged without `@Observable`, in addition to annotated classes. |
| `exclude` | `[]` | Simple, relative qualified, or fully-qualified names of types to skip. |

---

[← Back to README](../README.md)
