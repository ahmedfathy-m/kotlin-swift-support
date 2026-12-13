import KotlinModules
import SwiftUI

struct ResultsAndThrowsShowcaseView: View {
    @State private var repository = CheckoutRepository()
    @State private var quantityText = "2"
    @State private var couponText = "SWIFT25"
    @State private var currencyText = "egp"
    @State private var amountCents = 1_999
    @State private var log: [String] = []
    @State private var isSubmitting = false

    var body: some View {
        List {
            Section("kotlin.Result<T> → Result<T, any Error>") {
                TextField("Quantity", text: $quantityText)
                Button("parseQuantity(raw:)") {
                    switch repository.parseQuantity(raw: quantityText) {
                    case .success(let quantity):
                        record("Parsed quantity: \(quantity)")
                    case .failure(let error):
                        record("Parse failed: \(error.localizedDescription)")
                    }
                }
                TextField("Currency", text: $currencyText)
                Button("parseCurrencyCode(raw:) (top-level)") {
                    record(describe(parseCurrencyCode(raw: currencyText)))
                }
                Button("lastReceipt (property)") {
                    record("lastReceipt: \(describe(repository.lastReceipt.map { "#\($0.id)" }))")
                }
            }

            Section("Either<E, T> → typed throws(E)") {
                TextField("Coupon", text: $couponText)
                Button("applyCoupon(code:)") {
                    do throws(CheckoutError) {
                        let discount = try repository.applyCoupon(code: couponText)
                        record("Coupon accepted: \(discount)% off")
                    } catch {
                        // `error` is statically `CheckoutError`: the switch is exhaustive.
                        record("Coupon rejected: \(message(for: error))")
                    }
                }
            }

            Section("@Throws(Single::class) → typed throws") {
                Stepper("Amount: \(amountCents) ¢", value: $amountCents, in: 0...100_000, step: 10_000)
                Button("authorize(amountCents:)") {
                    do throws(PaymentDeclinedException) {
                        let receipt = try repository.authorize(amountCents: amountCents)
                        record("Authorized receipt #\(receipt.id)")
                    } catch {
                        record("Declined: \(error.message ?? "unknown")")
                    }
                }
                Button("refund(receiptId: 2) (multi-exception → untyped throws)") {
                    do {
                        try repository.refund(receiptId: 2)
                        record("Refunded")
                    } catch {
                        record("Refund failed: \(error.localizedDescription)")
                    }
                }
            }

            Section("suspend + Either / Result") {
                Button(isSubmitting ? "Submitting..." : "submitOrder(quantity:)") {
                    isSubmitting = true
                    Task {
                        defer { isSubmitting = false }
                        let quantity = Int32(quantityText.trimmingCharacters(in: .whitespaces)) ?? 0
                        do {
                            switch try await repository.submitOrder(quantity: quantity) {
                            case .success(let receipt):
                                record("Order placed: #\(receipt.id) for \(receipt.amountCents) ¢")
                            case .failure(let error):
                                record("Order failed: \(message(for: error))")
                            }
                        } catch is CancellationError {
                            record("Order cancelled")
                        } catch {
                            record("Unexpected error: \(error.localizedDescription)")
                        }
                    }
                }
                .disabled(isSubmitting)
                Button("fetchExchangeRate(currency:)") {
                    Task {
                        do {
                            let rate = try await repository.fetchExchangeRate(currency: currencyText)
                            record("Rate: \(describe(rate.map { String($0) }))")
                        } catch {
                            record("Unexpected error: \(error.localizedDescription)")
                        }
                    }
                }
            }

            Section("Log") {
                ForEach(Array(log.enumerated().reversed()), id: \.offset) { _, line in
                    Text(line)
                        .font(.caption.monospaced())
                }
            }
        }
        .navigationTitle("Result & Typed Throws")
    }

    private func record(_ line: String) {
        log.append(line)
    }

    private func describe(_ result: Result<String, any Error>) -> String {
        switch result {
        case .success(let value): "success(\(value))"
        case .failure(let error): "failure(\(error.localizedDescription))"
        }
    }

    private func message(for error: CheckoutError) -> String {
        switch error {
        case .invalidCoupon(let code): "Unknown coupon \"\(code)\""
        case .outOfStock(let available): "Only \(available) left in stock"
        case .emptyCart: "Your cart is empty"
        }
    }
}
