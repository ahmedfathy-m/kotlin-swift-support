import Combine
import KotlinModules
import SwiftUI

/// A legacy `ObservableObject` driven entirely by Combine pipelines built from Kotlin Flows
/// via `asPublisher()` (opt-in `combine.enabled` in `iosApp/module.yaml`).
@MainActor
final class CombineCounterModel: ObservableObject {
    @Published private(set) var count: Int = 0
    @Published private(set) var isEven = true
    @Published private(set) var eventLog: [String] = []
    @Published private(set) var countdownLog: String = "Idle"

    let stream = CounterStream()
    private var cancellables = Set<AnyCancellable>()

    init() {
        // KotlinStateFlow → AnyPublisher: current value first, then every update.
        let counts = stream.state.asPublisher()
            .map(\.count)
            .receive(on: DispatchQueue.main)
            .share()
        counts.assign(to: &$count)
        counts.map { $0 % 2 == 0 }.removeDuplicates().assign(to: &$isEven)

        // KotlinSharedFlow → AnyPublisher, stored in a Set<AnyCancellable>.
        stream.events.asPublisher()
            .receive(on: DispatchQueue.main)
            .sink { [weak self] event in
                MainActor.assumeIsolated {
                    self?.eventLog.insert(Self.describe(event), at: 0)
                }
            }
            .store(in: &cancellables)
    }

    /// Cold `KotlinFlow<Int>`: Combine `collect()` waits for the Kotlin Flow to complete.
    func runCountdown() {
        countdownLog = "Running…"
        stream.countdown(from: 3).asPublisher()
            .collect()
            .receive(on: DispatchQueue.main)
            .sink { [weak self] ticks in
                MainActor.assumeIsolated {
                    self?.countdownLog = "Completed: \(ticks.map(String.init).joined(separator: " → "))"
                }
            }
            .store(in: &cancellables)
    }

    /// `prefix(2)` cancels the Kotlin collector after two elements (subscriber-driven cancellation).
    func takeTwoTicks() {
        countdownLog = "Taking 2…"
        stream.countdown(from: 10).asPublisher()
            .prefix(2)
            .collect()
            .receive(on: DispatchQueue.main)
            .sink { [weak self] ticks in
                MainActor.assumeIsolated {
                    self?.countdownLog = "prefix(2): \(ticks.map(String.init).joined(separator: ", ")) (Kotlin cancelled)"
                }
            }
            .store(in: &cancellables)
    }

    private static func describe(_ event: CounterEvent) -> String {
        switch event {
        case .changed(let delta, let newTotal): "Changed(+\(delta)) → \(newTotal)"
        case .reset: "Reset"
        }
    }
}

struct CombineShowcaseView: View {
    @StateObject private var model = CombineCounterModel()

    var body: some View {
        List {
            Section("KotlinStateFlow → @Published (assign(to:))") {
                Text("Count: \(model.count)")
                    .font(.title2.bold())
                Text(model.isEven ? "Even" : "Odd")
                    .foregroundStyle(.secondary)
                HStack {
                    Button("+1") { model.stream.increment() }
                        .buttonStyle(.borderedProminent)
                    Button("Reset") { model.stream.reset() }
                        .buttonStyle(.bordered)
                }
            }

            Section("Cold KotlinFlow → collect() / prefix(_:)") {
                Text(model.countdownLog)
                    .font(.callout.monospaced())
                Button("Countdown 3 → 0") { model.runCountdown() }
                Button("Take 2 ticks of 10 → 0") { model.takeTwoTicks() }
            }

            Section("KotlinSharedFlow → sink + Set<AnyCancellable>") {
                if model.eventLog.isEmpty {
                    Text("No events yet").foregroundStyle(.secondary)
                }
                ForEach(Array(model.eventLog.prefix(5).enumerated()), id: \.offset) { _, entry in
                    Text(entry).font(.caption)
                }
            }
        }
        .navigationTitle("Combine Publishers")
    }
}
