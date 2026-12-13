import KotlinModules
import SwiftUI

struct ValueClassesShowcaseView: View {
    @State private var reservation = TicketReservation()

    var body: some View {
        List {
            Section("Type-Safe Value Class Structs (Identifiable ID = EventID)") {
                LabeledContent("EventID (Long)", value: "#\(reservation.id.value)")
                LabeledContent("VenueID (Long)", value: "#\(reservation.venueID.value)")
                LabeledContent("SeatCode (String)", value: "\(reservation.seat.code) · Section \(reservation.seat.section) · \(reservation.seat.isFrontRow() ? "Front Row" : "Standard")")
                LabeledContent("Total (MoneyEGP)", value: reservation.total.formatted)
                LabeledContent("Discount (MoneyEGP?)", value: reservation.discount?.formatted ?? "None")
                LabeledContent("Net Total", value: reservation.netTotal.formatted)
                LabeledContent("Extra Seats ([SeatCode])", value: reservation.extraSeats.map(\.code).joined(separator: ", "))
                LabeledContent("Tags (Set<TagLabel>)", value: reservation.tags.map(\.text).sorted().joined(separator: ", "))
                LabeledContent("LoadingState<SeatCode>", value: seatStatusLabel)
            }

            Section("Actions") {
                Button("+EGP 75 via total.adding(other:)") {
                    reservation = reservation.copy(total: reservation.total.adding(other: MoneyEGP(75)))
                }
                Button(reservation.discount == nil ? "Apply EGP 100 Discount" : "Clear Discount (.some(nil))") {
                    if reservation.discount == nil {
                        reservation = reservation.copy(discount: MoneyEGP(100))
                    } else {
                        reservation = reservation.copy(discount: .some(nil))
                    }
                }
                Button("Toggle Seat (A-1 ↔ VIP-4)") {
                    let next = reservation.seat.isFrontRow() ? SeatCode("VIP-4") : SeatCode("A-1")
                    reservation = reservation.copy(seat: next, seatStatus: .loaded(value: next))
                }
                Button("Add Extra Seat") {
                    let next = SeatCode("\(reservation.seat.section)-\(reservation.extraSeats.count + 2)")
                    reservation = reservation.copy(extraSeats: reservation.extraSeats + [next])
                }
                Button("Reset") {
                    reservation = TicketReservation()
                }
            }
        }
        .navigationTitle("Value Classes")
    }

    private var seatStatusLabel: String {
        switch reservation.seatStatus {
        case .idle: "Idle"
        case .loading: "Loading"
        case .loaded(let seat): "Loaded(\(seat.code))"
        case .failure(let message): "Failure(\(message))"
        }
    }
}
