import KotlinModules
import SwiftUI

struct DefaultsAndCopyShowcaseView: View {
    @State private var draft = BookingDraft()
    @State private var lastAction = "Initial BookingDraft()"

    var body: some View {
        List {
            Section("Current BookingDraft") {
                LabeledContent("Title", value: draft.title)
                LabeledContent("Priority", value: draft.priority.label)
                LabeledContent("Seats", value: "\(draft.seats)")
                LabeledContent("Workshop", value: draft.includeWorkshop ? "Included" : "No")
                LabeledContent("Promo", value: draft.promoCode ?? "None")
                LabeledContent("Tags", value: draft.tags.joined(separator: ", "))
                LabeledContent("totalUSD()", value: "$\(draft.totalUSD())")
                LabeledContent("totalUSD(discountPercent: 20)", value: "$\(draft.totalUSD(discountPercent: 20))")
                Text(lastAction)
                    .font(.caption)
                    .foregroundStyle(.secondary)
            }

            Section("Convenience init(...) Defaults") {
                Button("Reset via BookingDraft()") {
                    draft = BookingDraft()
                    lastAction = "BookingDraft()"
                }
                Button("Partial init(title:priority:seats:)") {
                    draft = BookingDraft(title: "KMP Workshop", priority: .high, seats: 4)
                    lastAction = "BookingDraft(title:priority:seats:)"
                }
            }

            Section("Idiomatic data class copy(...)") {
                Button("+1 Seat via copy(seats:)") {
                    draft = draft.copy(seats: min(draft.seats + 1, 10))
                    lastAction = "draft.copy(seats: \(draft.seats))"
                }
                Button("Toggle Workshop") {
                    draft = draft.copy(includeWorkshop: !draft.includeWorkshop)
                    lastAction = "draft.copy(includeWorkshop: \(draft.includeWorkshop))"
                }
                Button("Apply Promo") {
                    draft = draft.copy(promoCode: "SWIFT20")
                    lastAction = "draft.copy(promoCode: \"SWIFT20\")"
                }
                Button("Clear Promo (.some(nil))") {
                    draft = draft.copy(promoCode: .some(nil))
                    lastAction = "draft.copy(promoCode: .some(nil))"
                }
            }
        }
        .navigationTitle("Defaults & Copy")
    }
}
