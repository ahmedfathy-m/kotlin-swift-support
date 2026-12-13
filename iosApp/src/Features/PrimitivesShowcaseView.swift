import KotlinModules
import SwiftUI

struct PrimitivesShowcaseView: View {
    @State private var metrics = MetricsSnapshot()

    var body: some View {
        List {
            Section("64-bit Platform Integer Mapping") {
                LabeledContent("totalRequests (Long → Int)", value: "\(metrics.totalRequests)")
                LabeledContent("retryLimit (Int → Int32)", value: "\(metrics.retryLimit)")
            }

            Section("Unboxed Nullable Primitives (No KotlinLong / KotlinDouble)") {
                LabeledContent("errorRate (Double?)", value: metrics.errorRate.map { String(format: "%.3f", $0) } ?? "nil")
                LabeledContent("latencyMillis (Long? → Int?)", value: metrics.latencyMillis.map { "\($0) ms" } ?? "nil")
                LabeledContent("healthy (Boolean? → Bool?)", value: metrics.healthy.map { $0 ? "true" : "false" } ?? "nil")

                Button("Toggle Optional Fields") {
                    if metrics.latencyMillis == nil {
                        metrics = metrics.copy(errorRate: 0.015, latencyMillis: 42, healthy: true)
                    } else {
                        metrics = metrics.copy(errorRate: .some(nil), latencyMillis: .some(nil), healthy: .some(nil))
                    }
                }
            }

            Section("Unboxed Primitive Collections") {
                LabeledContent("recentCounts ([Int])", value: metrics.recentCounts.map(String.init).joined(separator: ", "))
                LabeledContent("totalSamples(bonus: 10)", value: "\(metrics.totalSamples(bonus: 10))")
                ForEach(metrics.bucketRates.keys.sorted(), id: \.self) { percentile in
                    if let rate = metrics.bucketRates[percentile] {
                        LabeledContent("p\(percentile)", value: String(format: "%.2f", rate))
                    }
                }
            }
        }
        .navigationTitle("Primitives")
    }
}
