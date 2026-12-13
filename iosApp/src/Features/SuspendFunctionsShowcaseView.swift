import KotlinModules
import SwiftUI

struct SuspendFunctionsShowcaseView: View {
    @State private var repository = DemoArticleRepository()
    @State private var articles: [ArticleSummary] = []
    @State private var greeting = "Loading..."
    @State private var sessionReady = false
    @State private var jobStatus = "Idle"
    @State private var activeJobTask: Task<Void, Never>?
    @State private var cancellationCount = 0
    @State private var completedCount = 0
    @State private var errorStatus = "Tap to test Kotlin exception bridging"

    var body: some View {
        List {
            Section("Cooperative Task Cancellation") {
                Text("Status: \(jobStatus)")
                    .font(.headline)
                HStack {
                    Label("Kotlin cancellations: \(cancellationCount)", systemImage: "xmark.circle")
                    Spacer()
                    Label("Completed: \(completedCount)", systemImage: "checkmark.circle")
                }
                .font(.caption)
                .foregroundStyle(.secondary)

                HStack {
                    Button("Start 3s Kotlin Job") {
                        activeJobTask?.cancel()
                        jobStatus = "Running Kotlin coroutine..."
                        activeJobTask = Task {
                            do {
                                let state = try await repository.runCancellableJob(durationMillis: 3_000)
                                switch state {
                                case .loaded(let message):
                                    jobStatus = message
                                case .failure(let message):
                                    jobStatus = "Failed: \(message)"
                                case .idle, .loading:
                                    jobStatus = "Finished"
                                }
                            } catch is CancellationError {
                                jobStatus = "Cancelled cooperatively!"
                            } catch {
                                jobStatus = "Error: \(error.localizedDescription)"
                            }
                            cancellationCount = repository.cancellationCount
                            completedCount = repository.completedCount
                            activeJobTask = nil
                        }
                    }
                    .buttonStyle(.borderedProminent)
                    .disabled(activeJobTask != nil)

                    Button("Cancel Task") {
                        activeJobTask?.cancel()
                    }
                    .buttonStyle(.bordered)
                    .disabled(activeJobTask == nil)
                }
            }

            Section("Top-Level, ARC Cleanup & @SwiftName") {
                LabeledContent("fetchRemoteGreeting()", value: greeting)
                LabeledContent("initSession()", value: sessionReady ? "Ready" : "Pending")
                Button("Filter Critical Priority (@SwiftName)") {
                    Task {
                        if let critical = try? await repository.fetchByPriority(.critical) {
                            articles = critical
                        }
                    }
                }
                Button("Reload Full Catalog (Default Args)") {
                    Task {
                        if let all = try? await repository.fetchCatalog() {
                            articles = all
                        }
                    }
                }
            }

            Section("Error Bridging (do / catch)") {
                Text(errorStatus)
                    .font(.caption)
                    .foregroundStyle(.secondary)
                Button("Trigger Kotlin Exception") {
                    Task {
                        do {
                            let message = try await repository.simulateFailure()
                            errorStatus = "Unexpected success: \(message)"
                        } catch {
                            errorStatus = "Caught Kotlin error: \(error.localizedDescription)"
                        }
                    }
                }
            }

            Section("Articles (Identifiable + Value Class + Foundation + Enum)") {
                ForEach(articles) { article in
                    VStack(alignment: .leading, spacing: 4) {
                        Text(article.title)
                            .font(.headline)
                        Text("ID #\(article.id.value) · \(Int(article.readTime / 60)) min · \(article.priority.name)")
                            .font(.caption)
                            .foregroundStyle(.secondary)
                    }
                }
            }
        }
        .navigationTitle("Suspend Functions")
        .task {
            do {
                greeting = try await fetchRemoteGreeting()
                sessionReady = try await repository.initSession()
                try await repository.syncBookmarks()
                articles = try await repository.fetchCatalog()
                _ = try await repository.findArticle(id: EventID(1))
            } catch is CancellationError {
                // View disappeared before initial load completed; Kotlin coroutines were cancelled.
            } catch {
                errorStatus = "Load failed: \(error.localizedDescription)"
            }
        }
        .onDisappear {
            activeJobTask?.cancel()
        }
    }
}
