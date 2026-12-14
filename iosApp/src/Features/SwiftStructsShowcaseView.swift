import KotlinModules
import SwiftUI

/// `@SwiftStruct data class ArticleDraft` (Kotlin) → same-named Swift `struct`
/// (`Hashable`, `Sendable`, `Codable`, `Identifiable`).
struct SwiftStructsShowcaseView: View {
    @State private var editor = DraftEditor()
    @State private var drafts: [ArticleDraft] = []
    /// A plain Swift value: editing it never touches Kotlin until `save(draft:)`.
    @State private var working = ArticleDraft(
        id: EventID(rawValue: 3),
        title: "Untitled",
        author: DraftAuthor(name: "You")
    )
    @State private var lastSaved: ArticleDraft?
    @State private var json = ""
    @State private var roundTripMessage = ""

    var body: some View {
        List {
            Section("Value semantics (bindings into a struct)") {
                TextField("Title", text: $working.title)
                TextField("Body", text: $working.body, axis: .vertical)
                Picker("Priority", selection: $working.priority) {
                    ForEach(Priority.allCases, id: \.self) { priority in
                        Text(priority.name.capitalized).tag(priority)
                    }
                }
                TextField("Author", text: $working.author.name)
                LabeledContent("Unsaved changes", value: working == lastSaved ? "No" : "Yes")
                LabeledContent("wordCount(draft:) (Kotlin)", value: "\(editor.wordCount(draft: working))")
                Button("save(draft:) → Kotlin") {
                    let stored = editor.save(draft: working)
                    working = stored
                    lastSaved = stored
                }
            }

            Section("Codable (JSONEncoder / JSONDecoder)") {
                Button("Encode working draft") {
                    let encoder = JSONEncoder()
                    encoder.outputFormatting = [.prettyPrinted, .sortedKeys]
                    encoder.dateEncodingStrategy = .iso8601
                    let data = (try? encoder.encode(working)) ?? Data()
                    json = String(decoding: data, as: UTF8.self)

                    let decoder = JSONDecoder()
                    decoder.dateDecodingStrategy = .iso8601
                    let decoded = try? decoder.decode(ArticleDraft.self, from: data)
                    roundTripMessage = decoded == working ? "Round trip equal ✓" : "Round trip mismatch"
                }
                if !json.isEmpty {
                    Text(json).font(.caption2.monospaced())
                    Text(roundTripMessage).foregroundStyle(.secondary)
                }
            }

            Section("StateFlow<List<ArticleDraft>> → [ArticleDraft]") {
                ForEach(drafts) { draft in
                    Button {
                        working = draft
                        lastSaved = draft
                    } label: {
                        VStack(alignment: .leading) {
                            Text(draft.title)
                            Text("#\(draft.id.rawValue) · \(draft.priority.name.capitalized) · \(draft.author.name) · \(draft.tags.joined(separator: ", "))")
                                .font(.caption)
                                .foregroundStyle(.secondary)
                        }
                    }
                }
                LabeledContent("saveCount", value: "\(editor.saveCount)")
            }
        }
        .navigationTitle("@SwiftStruct")
        .collect(editor.drafts) { drafts = $0 }
    }
}
