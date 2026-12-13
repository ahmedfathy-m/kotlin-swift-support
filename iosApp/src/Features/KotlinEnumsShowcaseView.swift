import KotlinModules
import SwiftUI

struct KotlinEnumsShowcaseView: View {
    @State private var selectedPriority: Priority = .medium
    @State private var selectedStatus: OrderStatus = .pending

    var body: some View {
        List {
            Section("Priority (@Identifiable, CaseIterable, methods & defaults)") {
                ForEach(Priority.allCases) { priority in
                    Button {
                        selectedPriority = priority
                    } label: {
                        HStack {
                            VStack(alignment: .leading) {
                                Text(priority.label)
                                    .font(.headline)
                                Text("SLA: \(priority.slaHours)h · id: \(priority.id) · ordinal: \(priority.ordinal)")
                                    .font(.caption)
                                    .foregroundStyle(.secondary)
                            }
                            Spacer()
                            if priority == selectedPriority {
                                Image(systemName: "checkmark")
                                    .foregroundStyle(.tint)
                            }
                        }
                    }
                    .foregroundStyle(.primary)
                }

                Button("Escalate +1 (default arg)") {
                    selectedPriority = selectedPriority.escalate()
                }
                Button("Escalate +2") {
                    selectedPriority = selectedPriority.escalate(steps: 2)
                }
            }

            Section("OrderStatus (SCREAMING_SNAKE_CASE → lowerCamelCase)") {
                Picker("Status", selection: $selectedStatus) {
                    ForEach(OrderStatus.allCases, id: \.self) { status in
                        Text(status.name).tag(status)
                    }
                }
                Text("isTerminal: \(selectedStatus.isTerminal ? "true" : "false")")
                    .font(.subheadline)
            }
        }
        .navigationTitle("Kotlin Enums")
    }
}
