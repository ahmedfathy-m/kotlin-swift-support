import KotlinModules
import SwiftUI

/// `@Observable class ArticleListViewModel` (Kotlin) → same-named `@MainActor @Observable` Swift class.
///
/// Plain `@State` ownership: every `StateFlow` is a tracked property SwiftUI observes directly, the
/// `MutableStateFlow`s bind two-way with `$viewModel.query`, and `close()` runs when the view goes away.
struct ObservablesShowcaseView: View {
    @State private var viewModel = ArticleListViewModel(pageSize: 3)
    /// Not annotated in Kotlin: bridged through `observables.baseClasses`.
    @State private var counter = CounterViewModel()
    @State private var eventLog: [String] = []

    var body: some View {
        List {
            Section("Tracked StateFlows") {
                LabeledContent("title (plain property)", value: viewModel.title)
                LabeledContent("isLoading", value: viewModel.isLoading ? "true" : "false")
                LabeledContent("articles.count", value: "\(viewModel.articles.count)")
                LabeledContent("refreshCount", value: "\(viewModel.refreshCount)")
                if let error = viewModel.errorMessage {
                    Text(error).foregroundStyle(.red)
                }
                Button(viewModel.isLoading ? "Refreshing…" : "refresh()") {
                    viewModel.refresh()
                }
                .disabled(viewModel.isLoading)
            }

            Section("baseClasses (no annotation)") {
                LabeledContent("count", value: "\(counter.count)")
                Button(counter.state) { counter.increment() }
            }

            Section("Two-way MutableStateFlows") {
                TextField("Search titles", text: $viewModel.query)
                Picker("Priority", selection: $viewModel.priorityFilter) {
                    Text("Any").tag(Priority?.none)
                    ForEach(Priority.allCases, id: \.self) { priority in
                        Text(String(describing: priority).capitalized).tag(Optional(priority))
                    }
                }
            }

            Section("visibleArticles (derived in Kotlin)") {
                if viewModel.visibleArticles.isEmpty {
                    Text(viewModel.articles.isEmpty ? "Tap refresh() to load" : "No matches")
                        .foregroundStyle(.secondary)
                }
                ForEach(viewModel.visibleArticles) { article in
                    Button {
                        viewModel.select(id: article.id)
                    } label: {
                        VStack(alignment: .leading) {
                            Text(article.title)
                            Text(String(describing: article.priority).capitalized)
                                .font(.caption)
                                .foregroundStyle(.secondary)
                        }
                    }
                    .swipeActions {
                        Button("Bookmark") {
                            Task {
                                do {
                                    let found = try await viewModel.bookmark(id: article.id)
                                    if !found { eventLog.insert("Bookmark: not found", at: 0) }
                                } catch {
                                    eventLog.insert("Bookmark failed: \(error.localizedDescription)", at: 0)
                                }
                            }
                        }
                        .tint(.orange)
                    }
                }
            }

            Section("events (SharedFlow, not tracked)") {
                if eventLog.isEmpty {
                    Text("Tap or swipe an article").foregroundStyle(.secondary)
                }
                ForEach(Array(eventLog.prefix(5).enumerated()), id: \.offset) { _, entry in
                    Text(entry).font(.caption.monospaced())
                }
            }

            Section("Result forwarding") {
                Button("parsePageSize(raw: \"42\")") {
                    switch viewModel.parsePageSize(raw: "42") {
                    case .success(let size): eventLog.insert("Page size: \(size)", at: 0)
                    case .failure(let error): eventLog.insert("Rejected: \(error.localizedDescription)", at: 0)
                    }
                }
            }
        }
        .navigationTitle("@Observable ViewModel")
        .task { viewModel.refresh() }
        .collect(viewModel.events) { event in
            switch event {
            case .opened(_, let title):
                eventLog.insert("Opened \"\(title)\"", at: 0)
            case .bookmarked(let title):
                eventLog.insert("Bookmarked \"\(title)\"", at: 0)
            }
        }
    }
}
