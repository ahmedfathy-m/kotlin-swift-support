import KotlinModules
import SwiftUI

struct FlowsShowcaseView: View {
    @State private var stream = CounterStream()
    @State private var snapshot = CounterSnapshot()
    @State private var eventLog: [String] = []
    @State private var countdownValue: Int?

    var body: some View {
        List {
            Section("KotlinStateFlow<CounterSnapshot> (Inherited from StreamController)") {
                Text("Count: \(snapshot.count)")
                    .font(.title2.bold())
                Text("Status: \(statusDescription)")
                    .font(.subheadline)
                    .foregroundStyle(.secondary)

                HStack {
                    Button("+1") { stream.increment() }
                        .buttonStyle(.borderedProminent)
                    Button("+5") { stream.increment(delta: 5) }
                        .buttonStyle(.bordered)
                    Button("Reset") { stream.reset() }
                        .buttonStyle(.bordered)
                }
            }

            Section("Cold KotlinFlow<Int> Countdown") {
                Text(countdownValue.map { "Tick: \($0)" } ?? "Idle")
                    .font(.headline)
                Button("Run 5 → 0 Countdown") {
                    Task {
                        for await tick in stream.countdown(from: 5) {
                            countdownValue = tick
                        }
                    }
                }
            }

            Section("KotlinSharedFlow<CounterEvent>") {
                if eventLog.isEmpty {
                    Text("No events yet")
                        .foregroundStyle(.secondary)
                } else {
                    ForEach(Array(eventLog.enumerated()), id: \.offset) { _, entry in
                        Text(entry)
                            .font(.caption)
                    }
                }
            }
        }
        .navigationTitle("Kotlin Flows")
        .collect(stream.state) { latest in
            snapshot = latest
        }
        .collect(stream.events) { event in
            switch event {
            case .changed(let delta, let newTotal):
                eventLog.insert("Changed(+\(delta)) → \(newTotal)", at: 0)
            case .reset:
                eventLog.insert("Reset", at: 0)
            }
        }
    }

    private var statusDescription: String {
        switch snapshot.status {
        case .idle: "Idle"
        case .loading: "Loading"
        case .loaded(let value): "Loaded(\(value))"
        case .failure(let message): "Failure(\(message))"
        }
    }
}
