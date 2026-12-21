package com.fathy.kotlinswiftsupport

import com.fathy.kotlinswiftsupport.pipeline.SwiftSupportPipeline
import com.fathy.kotlinswiftsupport.swift.FoundationBridge
import java.nio.file.Files
import kotlin.io.path.createDirectories
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class FoundationBridgeGeneratorTest {

    @Test
    fun `bridges Instant, Duration, Uuid, ByteArray across properties, init, copy, and Identifiable`() {
        val root = Files.createTempDirectory("kss-foundation-core")
        val srcDir = root.resolve("src").createDirectories()
        val kotlinGenDir = root.resolve("kotlin-gen")

        srcDir.resolve("MatchTicket.kt").writeText(
            """
            package com.example.tickets

            import kotlin.time.Duration
            import kotlin.time.Duration.Companion.minutes
            import kotlin.time.Instant
            import kotlin.uuid.Uuid

            annotation class Identifiable

            @Identifiable
            data class MatchTicket(
                val id: Uuid = Uuid.NIL,
                val kickoff: Instant = Instant.fromEpochSeconds(0),
                val countdown: Duration = 15.minutes,
                val gracePeriod: Duration? = null,
                val qrPayload: ByteArray = ByteArray(0),
                val checkpoints: List<Instant> = emptyList(),
                val intervals: List<Duration> = emptyList(),
                val uniqueDurations: Set<Duration> = emptySet(),
            ) {
                fun reschedule(newKickoff: Instant, shift: Duration = Duration.ZERO): Instant = newKickoff
            }
            """.trimIndent(),
        )

        SwiftSupportPipeline(testSettings()).run(root, kotlinGeneratedDir = kotlinGenDir)

        val swiftDir = root.resolve("generated")
        val membersSwift = swiftDir.resolve("KotlinMemberRefinements.swift").readText()
        val initCopySwift = swiftDir.resolve("KotlinDefaultsAndCopy.swift").readText()
        val identifiableSwift = swiftDir.resolve("IdentifiableConformances.swift").readText()
        val apiNotes = root.resolve("KotlinModules.apinotes").readText()
        val bridgeKt = kotlinGenDir.resolve(FoundationBridge.KOTLIN_BRIDGE_FILE_NAME).readText()

        // Refined properties
        assertContains(membersSwift, "var id: UUID {")
        assertContains(membersSwift, "KotlinSwiftFoundationBridge.shared.uuidToNSUUID(uuid: __id)")
        assertContains(membersSwift, "var kickoff: Date {")
        assertContains(membersSwift, "KotlinSwiftFoundationBridge.shared.instantToNSDate(instant: __kickoff)")
        assertContains(membersSwift, "var countdown: TimeInterval {")
        assertContains(membersSwift, "KotlinSwiftFoundationBridge.shared.durationToSeconds(duration: __countdown)")
        assertContains(membersSwift, "var gracePeriod: TimeInterval? {")
        assertContains(membersSwift, "KotlinSwiftFoundationBridge.shared.boxedDurationToSeconds(duration: __gracePeriod)?.doubleValue")
        assertContains(membersSwift, "var qrPayload: Data {")
        assertContains(membersSwift, "KotlinSwiftFoundationBridge.shared.byteArrayToNSData(bytes: __qrPayload)")
        assertContains(membersSwift, "var checkpoints: [Date] {")
        assertContains(membersSwift, "var intervals: [TimeInterval] {")
        assertContains(membersSwift, "KotlinSwiftFoundationBridge.shared.boxedDurationToSecondsNonNull(duration: \$0)")
        assertContains(membersSwift, "var uniqueDurations: Set<TimeInterval> {")

        // Refined function with Foundation param, default, and return type
        assertContains(membersSwift, "func reschedule(newKickoff: Date, shift: TimeInterval = 0.0) -> Date {")
        assertContains(membersSwift, "KotlinSwiftFoundationBridge.shared.nsDateToInstant(date: newKickoff)")
        assertContains(membersSwift, "KotlinSwiftFoundationBridge.shared.secondsToDuration(seconds: shift)")

        // Convenience init & defaults
        assertContains(initCopySwift, "id: UUID = UUID(uuidString: \"00000000-0000-0000-0000-000000000000\")!")
        assertContains(initCopySwift, "kickoff: Date = Date(timeIntervalSince1970: 0)")
        assertContains(initCopySwift, "countdown: TimeInterval = 900.0")
        assertContains(initCopySwift, "gracePeriod: TimeInterval? = nil")
        assertContains(initCopySwift, "qrPayload: Data = Data()")
        assertContains(initCopySwift, "uniqueDurations: Set(uniqueDurations.map { KotlinSwiftFoundationBridge.shared.secondsToBoxedDuration(seconds: \$0) as! AnyHashable })")

        // Copy reads refined properties and converts back
        assertContains(initCopySwift, "let _id = id ?? self.id")
        assertContains(initCopySwift, "let _kickoff = kickoff ?? self.kickoff")
        assertContains(initCopySwift, "let _gracePeriod = gracePeriod ?? self.gracePeriod")
        assertContains(initCopySwift, "gracePeriod: _gracePeriod.map { KotlinSwiftFoundationBridge.shared.secondsToBoxedDuration(seconds: \$0) }")

        // Identifiable uses UUID as ID
        assertContains(identifiableSwift, "extension MatchTicket: Identifiable {")
        assertContains(identifiableSwift, "public typealias ID = UUID")

        // API Notes hides original properties
        assertContains(apiNotes, "Name: kickoff")
        assertContains(apiNotes, "SwiftName: __kickoff")

        // Generated Kotlin bridge includes ONLY used stdlib Foundation types (no kotlinx.datetime)
        assertContains(bridgeKt, "import kotlin.time.Instant")
        assertContains(bridgeKt, "fun instantToNSDate(instant: Instant): NSDate")
        assertContains(bridgeKt, "fun durationToSeconds(duration: Duration): Double")
        assertContains(bridgeKt, "fun uuidToNSUUID(uuid: Uuid): NSUUID")
        assertContains(bridgeKt, "fun byteArrayToNSData(bytes: ByteArray): NSData")
        assertFalse(bridgeKt.contains("kotlinx.datetime"), "Should not import unused kotlinx.datetime types")
    }

    @Test
    fun `bridges Foundation types in sealed hierarchies and Flows with runtime cast helpers`() {
        val root = Files.createTempDirectory("kss-foundation-sealed-flow")
        val srcDir = root.resolve("src").createDirectories()
        val kotlinGenDir = root.resolve("kotlin-gen")

        srcDir.resolve("Countdown.kt").writeText(
            """
            package com.example.countdown

            import kotlin.time.Duration
            import kotlin.time.Instant
            import kotlin.uuid.Uuid
            import kotlinx.coroutines.flow.Flow
            import kotlinx.coroutines.flow.StateFlow

            @SwiftEnumRepresentable
            sealed interface CountdownEvent {
                data class Started(val id: Uuid, val at: Instant, val remaining: Duration) : CountdownEvent
                data object Expired : CountdownEvent
            }

            class CountdownStore {
                val nextKickoff: StateFlow<Instant> = error("")
                val remaining: Flow<Duration> = error("")
                val events: Flow<CountdownEvent> = error("")
            }
            """.trimIndent(),
        )

        SwiftSupportPipeline(testSettings(enableFlows = true)).run(root, kotlinGeneratedDir = kotlinGenDir)

        val swiftDir = root.resolve("generated")
        val sealedSwift = swiftDir.resolve("SealedEnums.swift").readText()
        val flowsSwift = swiftDir.resolve("KotlinFlows.swift").readText()
        val runtimeSwift = swiftDir.resolve("KotlinSwiftSupport.swift").readText()
        val bridgeKt = kotlinGenDir.resolve(FoundationBridge.KOTLIN_BRIDGE_FILE_NAME).readText()

        assertContains(sealedSwift, "case started(id: UUID, at: Date, remaining: TimeInterval)")
        assertContains(sealedSwift, "KotlinSwiftFoundationBridge.shared.nsUUIDToUuid(uuid: id)")
        assertContains(sealedSwift, "KotlinSwiftFoundationBridge.shared.nsDateToInstant(date: at)")
        assertContains(sealedSwift, "KotlinSwiftFoundationBridge.shared.secondsToDuration(seconds: remaining)")
        assertContains(sealedSwift, "KotlinSwiftFoundationBridge.shared.uuidToNSUUID(uuid: item.id)")
        assertContains(sealedSwift, "KotlinSwiftFoundationBridge.shared.instantToNSDate(instant: item.at)")
        assertContains(sealedSwift, "KotlinSwiftFoundationBridge.shared.durationToSeconds(duration: item.remaining)")

        assertContains(flowsSwift, "var nextKickoff: KotlinStateFlow<Date>")
        assertContains(flowsSwift, "var remaining: KotlinFlow<TimeInterval>")

        assertContains(runtimeSwift, "if T.self == Date.self, let date = KotlinSwiftFoundationBridge.shared.boxedInstantToNSDate(value: value)")
        assertContains(runtimeSwift, "if T.self == UUID.self, let uuid = KotlinSwiftFoundationBridge.shared.boxedUuidToNSUUID(value: value)")
        assertContains(runtimeSwift, "if T.self == TimeInterval.self, let secs = KotlinSwiftFoundationBridge.shared.boxedDurationToSeconds(duration: value)")
        assertFalse(runtimeSwift.contains("boxedByteArrayToNSData"), "Should not emit unused Data cast branch")
        assertFalse(bridgeKt.contains("byteArrayToNSData"), "Should not emit unused ByteArray Kotlin bridge")
    }

    @Test
    fun `bridges kotlinx datetime LocalDate, LocalTime, LocalDateTime, TimeZone and kotlinx Instant`() {
        val root = Files.createTempDirectory("kss-foundation-kotlinx")
        val srcDir = root.resolve("src").createDirectories()
        val kotlinGenDir = root.resolve("kotlin-gen")

        srcDir.resolve("Schedule.kt").writeText(
            """
            package com.example.schedule

            import kotlinx.datetime.Instant
            import kotlinx.datetime.LocalDate
            import kotlinx.datetime.LocalDateTime
            import kotlinx.datetime.LocalTime
            import kotlinx.datetime.TimeZone

            data class MatchSchedule(
                val publishedAt: Instant,
                val matchDay: LocalDate,
                val doorsOpen: LocalTime,
                val kickoffLocal: LocalDateTime,
                val timeZone: TimeZone = TimeZone.UTC,
            )
            """.trimIndent(),
        )

        SwiftSupportPipeline(testSettings()).run(root, kotlinGeneratedDir = kotlinGenDir)

        val swiftDir = root.resolve("generated")
        val membersSwift = swiftDir.resolve("KotlinMemberRefinements.swift").readText()
        val initCopySwift = swiftDir.resolve("KotlinDefaultsAndCopy.swift").readText()
        val bridgeKt = kotlinGenDir.resolve(FoundationBridge.KOTLIN_BRIDGE_FILE_NAME).readText()

        assertContains(membersSwift, "var publishedAt: Date {")
        assertContains(membersSwift, "var matchDay: DateComponents {")
        assertContains(membersSwift, "var doorsOpen: DateComponents {")
        assertContains(membersSwift, "var kickoffLocal: DateComponents {")
        assertContains(membersSwift, "var timeZone: TimeZone {")
        assertContains(initCopySwift, "timeZone: TimeZone = TimeZone(identifier: \"UTC\")!")

        assertContains(bridgeKt, "import kotlinx.datetime.Instant")
        assertContains(bridgeKt, "import kotlinx.datetime.LocalDate")
        assertContains(bridgeKt, "import kotlinx.datetime.LocalTime")
        assertContains(bridgeKt, "import kotlinx.datetime.LocalDateTime")
        assertContains(bridgeKt, "import kotlinx.datetime.TimeZone")
        assertContains(bridgeKt, "fun localDateToNSDateComponents(date: LocalDate): NSDateComponents")
        assertContains(bridgeKt, "fun timeZoneToNSTimeZone(timeZone: TimeZone): NSTimeZone")
        assertFalse(bridgeKt.contains("import kotlin.time.Instant"))
    }

    @Test
    fun `translates kotlinx datetime literal defaults and keeps the Swift name of zone`() {
        val root = Files.createTempDirectory("kss-foundation-defaults")
        val srcDir = root.resolve("src").createDirectories()

        srcDir.resolve("Venue.kt").writeText(
            """
            package com.example.venue

            import kotlinx.datetime.LocalDate
            import kotlinx.datetime.LocalDateTime
            import kotlinx.datetime.LocalTime
            import kotlinx.datetime.TimeZone

            data class Venue(
                val zone: TimeZone = TimeZone.of("Africa/Cairo"),
                val opening: LocalDate = LocalDate(2027, 1, 15),
                val closes: LocalTime = LocalTime(23, 30),
                val firstMatch: LocalDateTime = LocalDateTime(2027, 1, 15, 20, 0, 0, 0),
                val dynamicZone: TimeZone = TimeZone.of(zoneName()),
                val interpolatedZone: TimeZone = TimeZone.of("Africa/${'$'}city"),
                val chainedDay: LocalDate = LocalDate(2027, 1, 15).plus(1, DateTimeUnit.DAY),
            )

            @SwiftEnumRepresentable
            sealed interface VenueEvent {
                data class ChangeZone(val zone: TimeZone) : VenueEvent
                data class Rename(val description: String) : VenueEvent
            }
            """.trimIndent(),
        )

        SwiftSupportPipeline(testSettings()).run(root, kotlinGeneratedDir = root.resolve("kotlin-gen"))

        val swiftDir = root.resolve("generated")
        val initCopySwift = swiftDir.resolve("KotlinDefaultsAndCopy.swift").readText()
        val sealedSwift = swiftDir.resolve("SealedEnums.swift").readText()

        assertContains(initCopySwift, "zone: TimeZone = TimeZone(identifier: \"Africa/Cairo\")!,")
        assertContains(initCopySwift, "opening: DateComponents = DateComponents(year: 2027, month: 1, day: 15),")
        assertContains(initCopySwift, "closes: DateComponents = DateComponents(hour: 23, minute: 30),")
        assertContains(
            initCopySwift,
            "firstMatch: DateComponents = DateComponents(year: 2027, month: 1, day: 15, hour: 20, minute: 0, second: 0, nanosecond: 0),",
        )
        // Non-literal defaults stay required instead of being mistranslated.
        assertContains(initCopySwift, "dynamicZone: TimeZone,")
        assertContains(initCopySwift, "interpolatedZone: TimeZone,")
        assertContains(initCopySwift, "chainedDay: DateComponents\n")

        // Kotlin/Native 2.5 renames only `description` / `class`; `zone` overrides NSObject's `-zone`, so Swift imports it as a method.
        assertContains(sealedSwift, "timeZoneToNSTimeZone(timeZone: item.zone())")
        assertFalse(sealedSwift.contains("item.zone_"))
        assertContains(sealedSwift, "item.description_")
    }

    @Test
    fun `fails generation with a clear message for properties NSObject shadows in Swift`() {
        val root = Files.createTempDirectory("kss-unreachable-property")
        root.resolve("src").createDirectories().resolve("Event.kt").writeText(
            """
            package com.example.event

            @SwiftEnumRepresentable
            sealed interface DraftEvent {
                data class Duplicate(val copy: String) : DraftEvent
            }
            """.trimIndent(),
        )

        val error = assertFailsWith<IllegalStateException> {
            SwiftSupportPipeline(testSettings()).run(root, kotlinGeneratedDir = root.resolve("kotlin-gen"))
        }
        assertContains(error.message.orEmpty(), "'Duplicate.copy' can't be read from Swift")
    }

    @Test
    fun `omits and deletes KotlinSwiftFoundationBridge when no Foundation types are referenced`() {
        val root = Files.createTempDirectory("kss-foundation-unused")
        val srcDir = root.resolve("src").createDirectories()
        val kotlinGenDir = root.resolve("kotlin-gen").createDirectories()
        val staleBridge = kotlinGenDir.resolve(FoundationBridge.KOTLIN_BRIDGE_FILE_NAME)
        staleBridge.writeText("// stale")

        srcDir.resolve("Plain.kt").writeText(
            """
            package com.example.plain

            data class Plain(val id: Long, val title: String)
            """.trimIndent(),
        )

        SwiftSupportPipeline(testSettings(enableFlows = true)).run(root, kotlinGeneratedDir = kotlinGenDir)

        assertFalse(staleBridge.exists(), "Stale KotlinSwiftFoundationBridge.kt should be deleted when unused")
        val runtimeSwift = root.resolve("generated/KotlinSwiftSupport.swift").readText()
        assertFalse(runtimeSwift.contains("KotlinSwiftFoundationBridge"))
    }

    @Test
    fun `respects bridgeByteArray = false and foundation exclude`() {
        val root = Files.createTempDirectory("kss-foundation-opts")
        val srcDir = root.resolve("src").createDirectories()
        val kotlinGenDir = root.resolve("kotlin-gen")

        srcDir.resolve("OptModels.kt").writeText(
            """
            package com.example.opts

            import kotlin.time.Instant

            data class RawBinary(val bytes: ByteArray, val createdAt: Instant)
            data class ExcludedModel(val createdAt: Instant)
            """.trimIndent(),
        )

        SwiftSupportPipeline(
            testSettings(bridgeByteArray = false, foundationExclude = listOf("ExcludedModel")),
        ).run(root, kotlinGeneratedDir = kotlinGenDir)

        val swiftDir = root.resolve("generated")
        val membersSwift = swiftDir.resolve("KotlinMemberRefinements.swift").readText()
        val initCopySwift = swiftDir.resolve("KotlinDefaultsAndCopy.swift").readText()
        val bridgeKt = kotlinGenDir.resolve(FoundationBridge.KOTLIN_BRIDGE_FILE_NAME).readText()

        assertTrue(membersSwift.contains("var createdAt: Date"))
        assertFalse(membersSwift.contains("var bytes: Data"), "ByteArray should not be bridged when bridgeByteArray = false")
        assertContains(initCopySwift, "bytes: KotlinByteArray")
        assertFalse(membersSwift.contains("extension ExcludedModel"), "ExcludedModel should be skipped by foundation.exclude")
        assertFalse(bridgeKt.contains("byteArrayToNSData"))
    }

    private fun testSettings(
        enableFlows: Boolean = false,
        bridgeByteArray: Boolean = true,
        foundationExclude: List<String> = emptyList(),
    ): Settings = object : Settings {
        override val sourceModules: List<String> = listOf(".")
        override val outputDir: String = "generated"
        override val kotlinFrameworkName: String = "KotlinModules"
        override val apiNotesPath: String = "KotlinModules.apinotes"
        override val objcPrefix: String = "IosApp"
        override val platformBitSize: Int = 64
        override val generateSwift: Boolean = true
        override val sealedEnums: SealedEnumsSettings = object : SealedEnumsSettings {
            override val enabled: Boolean = true
            override val exclude: List<String> = emptyList()
        }
        override val enums: EnumsSettings = object : EnumsSettings {
            override val enabled: Boolean = true
            override val hideKotlinTypes: Boolean = true
            override val enumSuffix: String = ""
            override val exclude: List<String> = emptyList()
        }
        override val flows: FlowsSettings = object : FlowsSettings {
            override val enabled: Boolean = enableFlows
            override val exclude: List<String> = emptyList()
        }
        override val primitives: PrimitivesSettings = object : PrimitivesSettings {
            override val enabled: Boolean = true
            override val exclude: List<String> = emptyList()
        }
        override val identifiable: IdentifiableSettings = object : IdentifiableSettings {
            override val enabled: Boolean = true
            override val annotationName: String = "Identifiable"
            override val exclude: List<String> = emptyList()
        }
        override val defaultsAndCopy: DefaultsAndCopySettings = object : DefaultsAndCopySettings {
            override val defaultArguments: Boolean = true
            override val dataClassCopy: Boolean = true
            override val exclude: List<String> = emptyList()
        }
        override val immutable: ImmutableSettings = object : ImmutableSettings {}
        override val foundation: FoundationSettings = object : FoundationSettings {
            override val enabled: Boolean = true
            override val bridgeByteArray: Boolean = bridgeByteArray
            override val exclude: List<String> = foundationExclude
        }
        override val cleanNaming: CleanNamingSettings = object : CleanNamingSettings {}
        override val valueClasses: ValueClassesSettings = object : ValueClassesSettings {}
        override val kdoc: KDocSettings = object : KDocSettings {}
        override val suspendFunctions: SuspendFunctionsSettings = object : SuspendFunctionsSettings {}
        override val resultsAndThrows: ResultsAndThrowsSettings = object : ResultsAndThrowsSettings {}
        override val observables: ObservablesSettings = object : ObservablesSettings {}
        override val combine: CombineSettings = object : CombineSettings {}
        override val swiftStructs: SwiftStructsSettings = object : SwiftStructsSettings {}
        override val interfaceDefaults: InterfaceDefaultsSettings = object : InterfaceDefaultsSettings {}
    }
}
