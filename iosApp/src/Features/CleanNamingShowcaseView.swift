import KotlinModules
import SwiftUI

struct CleanNamingShowcaseView: View {
    @State private var discountActive = true
    @State private var enthusiastic = false

    private var calculator: PricingCalculator {
        PricingCalculator(isDiscountActive: discountActive)
    }

    var body: some View {
        List {
            Section("Module-Level Top-Level Bridging (No *Kt Facade)") {
                LabeledContent("defaultCurrencyCode", value: defaultCurrencyCode)
                LabeledContent("formatGreeting(...)", value: formatGreeting(name: "Swift Developer", enthusiastic: enthusiastic))
                LabeledContent("formatMoney(_:currency:)", value: formatMoney(450, currency: defaultCurrencyCode))
                Toggle("Enthusiastic Greeting", isOn: $enthusiastic)
            }

            Section("@SwiftName & ARC do* Prefix Cleanup") {
                Toggle("calculator.isDiscountActive", isOn: $discountActive)
                LabeledContent("initSession(code:) (no doInit)", value: calculator.initSession(code: "KSS-01"))
                LabeledContent("newQuote(base: 500) (no doNew)", value: "\(calculator.newQuote(base: 500))")
                LabeledContent("quote(for: 500) (default tax 14%)", value: "\(calculator.quote(for: 500))")
                LabeledContent("quote(for: 500, taxPercent: 20)", value: "\(calculator.quote(for: 500, taxPercent: 20))")
            }
        }
        .navigationTitle("Clean Naming")
    }
}
