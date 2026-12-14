import KotlinModules
import SwiftUI

@main
struct ShowcaseApp: App {
    var body: some Scene {
        WindowGroup {
            ShowcaseHomeView()
        }
    }
}

struct ShowcaseHomeView: View {
    var body: some View {
        NavigationStack {
            List {
                Section("Core Interop") {
                    NavigationLink("Sealed Classes & Interfaces") {
                        SealedEnumsShowcaseView()
                    }
                    NavigationLink("Kotlin enum class → Swift enum") {
                        KotlinEnumsShowcaseView()
                    }
                    NavigationLink("Flows → AsyncSequence") {
                        FlowsShowcaseView()
                    }
                    NavigationLink("Flows → Combine AnyPublisher") {
                        CombineShowcaseView()
                    }
                    NavigationLink("Cancellable suspend → async throws") {
                        SuspendFunctionsShowcaseView()
                    }
                    NavigationLink("Result & Either → typed throws") {
                        ResultsAndThrowsShowcaseView()
                    }
                    NavigationLink("@Observable ViewModels → SwiftUI") {
                        ObservablesShowcaseView()
                    }
                    NavigationLink("Primitives & 64-bit Unboxing") {
                        PrimitivesShowcaseView()
                    }
                }

                Section("Ergonomics & Type Safety") {
                    NavigationLink("Default Arguments & copy(...)") {
                        DefaultsAndCopyShowcaseView()
                    }
                    NavigationLink("Foundation Bridging (Date, UUID, Data)") {
                        FoundationShowcaseView()
                    }
                    NavigationLink("Clean Naming, Top-Level & @SwiftName") {
                        CleanNamingShowcaseView()
                    }
                    NavigationLink("Value Classes → Wrapper Structs") {
                        ValueClassesShowcaseView()
                    }
                    NavigationLink("@SwiftStruct data class → Swift struct") {
                        SwiftStructsShowcaseView()
                    }
                    NavigationLink("@Immutable → Swift 6 Sendable") {
                        SendableConcurrencyShowcaseView()
                    }
                }
            }
            .navigationTitle("kotlin-swift-support")
        }
    }
}
