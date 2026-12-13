import KotlinModules
import SwiftUI

struct SendableConcurrencyShowcaseView: View {
    @State private var payload = ConcurrencyPayload()
    @State private var detachedSummary = "Tap below to cross an actor boundary via Task.detached"

    var body: some View {
        List {
            Section("Swift 6 Strict Concurrency (@Immutable → Sendable)") {
                Text(detachedSummary)
                    .font(.subheadline)

                Button("Process ConcurrencyPayload in Task.detached") {
                    let captured: ConcurrencyPayload = payload
                    Task {
                        let summary = await Task.detached(priority: .userInitiated) {
                            let seatLabel: String = switch captured.activeSeat {
                            case .idle: "Idle"
                            case .loading: "Loading"
                            case .loaded(let seat): seat.code
                            case .failure(let message): message
                            }
                            return "Processed off-MainActor: \(captured.draft.title) · Seat \(seatLabel) · Net \(captured.reservation.netTotal.formatted) · Requests \(captured.metrics.totalRequests)"
                        }.value
                        detachedSummary = summary
                    }
                }
            }
        }
        .navigationTitle("@Immutable → Sendable")
    }
}
