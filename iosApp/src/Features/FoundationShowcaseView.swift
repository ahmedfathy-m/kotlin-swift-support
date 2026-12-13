import Foundation
import KotlinModules
import SwiftUI

struct FoundationShowcaseView: View {
    @State private var pass = EventPass.companion.sample

    var body: some View {
        List {
            Section("Stdlib Types (UUID, Date, TimeInterval, Data)") {
                LabeledContent("id (Uuid → UUID)", value: pass.id.uuidString)
                LabeledContent("startsAt (Instant → Date)", value: pass.startsAt.formatted(date: .abbreviated, time: .shortened))
                LabeledContent("duration (Duration → TimeInterval)", value: "\(Int(pass.duration / 60)) min")
                let data: Data = pass.qrData()
                LabeledContent("qrData() (ByteArray → Data)", value: "\(data.count) bytes (Kotlin verified: \(pass.measurePayload(payload: data)))")
            }

            Section("kotlinx-datetime (DateComponents, TimeZone)") {
                LabeledContent("matchDay (LocalDate)", value: "\(pass.matchDay.year ?? 0)-\(pass.matchDay.month ?? 0)-\(pass.matchDay.day ?? 0)")
                LabeledContent("doorsOpen (LocalTime)", value: String(format: "%02d:%02d", pass.doorsOpen.hour ?? 0, pass.doorsOpen.minute ?? 0))
                LabeledContent("localKickoff (LocalDateTime)", value: "\(pass.localKickoff.year ?? 0)-\(pass.localKickoff.month ?? 0)-\(pass.localKickoff.day ?? 0) \(pass.localKickoff.hour ?? 0):00")
                LabeledContent("venueTimeZone", value: pass.venueTimeZone.identifier)
            }

            Section("Actions") {
                Button("Postpone +15 min (default arg)") {
                    pass = pass.postponed()
                }
                Button("New Random UUID") {
                    pass = pass.copy(id: UUID())
                }
                Button("Switch TimeZone (UTC ↔ Africa/Cairo)") {
                    let nextTZ = pass.venueTimeZone.identifier == "UTC"
                        ? TimeZone(identifier: "Africa/Cairo")!
                        : TimeZone(identifier: "UTC")!
                    pass = pass.copy(venueTimeZone: nextTZ)
                }
            }
        }
        .navigationTitle("Foundation Types")
    }
}
