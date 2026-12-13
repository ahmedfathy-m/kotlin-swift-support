import KotlinModules
import SwiftUI

struct SealedEnumsShowcaseView: View {
    private let helper = SealedDemoHelper()
    @State private var state: LoadingState<String> = .idle
    @State private var error: NetworkError = .offline

    var body: some View {
        List {
            Section("LoadingState<String> (Generic Sealed Interface)") {
                Text(renderedState)
                    .font(.headline)
                Text("Kotlin describe(_:): \(helper.describe(state: state))")
                    .font(.caption)
                    .foregroundStyle(.secondary)

                Button("Set .idle") { state = .idle }
                Button("Set .loading") { state = .loading }
                Button("Set .loaded via Kotlin makeLoaded(_:)") {
                    state = helper.makeLoaded(text: "Tickets Ready")
                }
                Button("Set .failure(message:)") {
                    state = .failure(message: "Connection reset")
                }
            }

            Section("NetworkError (Sealed Class)") {
                Text(helper.errorMessage(error: error))
                    .font(.headline)
                Button("Offline") { error = .offline }
                Button("Timeout") { error = .timeout }
                Button("ServerError(503)") {
                    error = .serverError(statusCode: 503, reason: "Maintenance")
                }
            }

            Section("Empty Sealed Interface") {
                Text("EmptyEffect type: \(String(describing: EmptyEffect.self))")
                    .font(.caption)
                    .foregroundStyle(.secondary)
            }
        }
        .navigationTitle("Sealed Enums")
    }

    private var renderedState: String {
        switch state {
        case .idle:
            "Idle"
        case .loading:
            "Loading..."
        case .loaded(let value):
            "Loaded(\(value))"
        case .failure(let message):
            "Failure(\(message))"
        }
    }
}
