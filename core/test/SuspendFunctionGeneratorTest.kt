package com.fathy.kotlinswiftsupport

import com.fathy.kotlinswiftsupport.pipeline.SwiftSupportPipeline
import java.nio.file.Files
import kotlin.io.path.createDirectories
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SuspendFunctionGeneratorTest {

    @Test
    fun `bridges class, interface, override, object, and top-level suspend functions with API Notes and cancellation bridge`() {
        val root = Files.createTempDirectory("kss-suspend-core")
        try {
            val srcDir = root.resolve("src").createDirectories()
            val kotlinGenDir = root.resolve("kotlin-gen").createDirectories()

            srcDir.resolve("ArticleRepo.kt").writeText(
                """
                package com.example.repo

                annotation class SwiftName(val value: String)

                data class Article(val id: Long, val title: String)

                interface ArticleRepository {
                    /**
                     * Fetches an article by [id].
                     *
                     * @param id Unique article identifier.
                     * @return Matching article or null.
                     */
                    suspend fun fetchArticle(id: Long): Article?

                    /** Synchronizes all cached articles. */
                    suspend fun syncAll()
                }

                class RemoteArticleRepository : ArticleRepository {
                    override suspend fun fetchArticle(id: Long): Article? = null
                    override suspend fun syncAll() {}

                    @SwiftName("search(_:limit:)")
                    suspend fun searchArticles(query: String, limit: Int = 20): List<Article> = emptyList()

                    suspend fun initSession(): Boolean = true
                }

                object SessionApi {
                    suspend fun ping(): String = "pong"
                }

                /** Top-level suspend helper. */
                @SwiftName("fetchServerTime()")
                suspend fun loadServerEpoch(): Long = 0L
                """.trimIndent(),
            )

            SwiftSupportPipeline(testSettings()).run(root, kotlinGeneratedDir = kotlinGenDir)

            val swift = root.resolve("generated/KotlinSuspendFunctions.swift").readText()
            val kotlinBridge = kotlinGenDir.resolve("KotlinSwiftSuspendBridge.kt").readText()
            val apiNotes = root.resolve("KotlinModules.apinotes").readText()

            // Runtime helper + Sendable handle conformance.
            assertContains(swift, "extension KotlinSwiftSuspendHandle: @unchecked Sendable {}")
            assertContains(swift, "private final class _KotlinSuspendState<Value>: @unchecked Sendable")
            assertContains(swift, "withTaskCancellationHandler")
            assertContains(swift, "withCheckedThrowingContinuation")
            assertContains(swift, "CancellationError()")
            assertContains(swift, "error.asError()")

            // Interface extension + KDoc preservation.
            assertContains(swift, "public extension ArticleRepository {")
            assertContains(swift, "/// Fetches an article by `id`.")
            assertContains(swift, "func fetchArticle(id: Int, isolation: isolated (any Actor)? = #isolation) async throws -> Article? {")
            assertContains(swift, "id: Int64(id),")
            assertContains(swift, "func syncAll(isolation: isolated (any Actor)? = #isolation) async throws {")
            assertContains(swift, "kssOnSuccess_: { _kssSuccess(()) },")

            // Override on RemoteArticleRepository MUST NOT duplicate extension methods already on ArticleRepository,
            // while still exposing RemoteArticleRepository's own methods (`search(_:limit:)` and `initSession()`).
            assertContains(swift, "public extension RemoteArticleRepository {")
            assertContains(swift, "func search(_ query: String, limit: Int32 = 20, isolation: isolated (any Actor)? = #isolation) async throws -> [Article] {")
            assertContains(swift, "func initSession(isolation: isolated (any Actor)? = #isolation) async throws -> Bool {")
            assertContains(swift, "_kssSuccess(_kssRaw.boolValue)")
            val remoteBlock = swift.substringAfter("public extension RemoteArticleRepository {").substringBefore("\n}")
            assertFalse(remoteBlock.contains("func fetchArticle("), "Override should not duplicate interface extension method")
            assertFalse(remoteBlock.contains("func syncAll("), "Override should not duplicate interface extension method")

            // Object + top-level suspend functions.
            assertContains(swift, "public extension SessionApi {")
            assertContains(swift, "func ping(isolation: isolated (any Actor)? = #isolation) async throws -> String {")
            assertContains(swift, "/// Top-level suspend helper.")
            assertContains(swift, "public func fetchServerTime(isolation: isolated (any Actor)? = #isolation) async throws -> Int {")
            assertContains(swift, "_kssSuccess(Int(_kssRaw.int64Value))")

            // API Notes hide raw completionHandler selectors on interface, override class, object, and top-level facade.
            assertContains(apiNotes, "Name: IosAppArticleRepository")
            assertContains(apiNotes, "Selector: \"fetchArticleId:completionHandler:\"")
            assertContains(apiNotes, "SwiftName: \"__fetchArticle(id:completionHandler:)\"")
            assertContains(apiNotes, "Selector: \"syncAllWithCompletionHandler:\"")
            assertContains(apiNotes, "SwiftName: \"__syncAll(completionHandler:)\"")
            assertContains(apiNotes, "Name: IosAppRemoteArticleRepository")
            assertContains(apiNotes, "Selector: \"searchArticlesQuery:limit:completionHandler:\"")
            assertContains(apiNotes, "Selector: \"doInitSessionWithCompletionHandler:\"")
            assertContains(apiNotes, "Name: IosAppSessionApi")
            assertContains(apiNotes, "Selector: \"pingWithCompletionHandler:\"")
            assertContains(apiNotes, "Name: IosAppArticleRepoKt")
            assertContains(apiNotes, "SwiftName: __ArticleRepoKt")

            // Kotlin cancellation bridge.
            assertContains(kotlinBridge, "class KotlinSwiftSuspendHandle")
            assertContains(kotlinBridge, "object KotlinSwiftSuspendBridge")
            assertContains(kotlinBridge, "job.invokeOnCompletion")
            assertContains(kotlinBridge, "fun s_ArticleRepository_fetchArticle(")
            assertContains(kotlinBridge, "kssReceiver_: com.example.repo.ArticleRepository,")
            assertContains(kotlinBridge, "kssOnSuccess_: (com.example.repo.Article?) -> Unit,")
            assertContains(kotlinBridge, "fun s_ArticleRepo_loadServerEpoch(")
            assertContains(kotlinBridge, "com.example.repo.loadServerEpoch()")
        } finally {
            root.toFile().deleteRecursively()
        }
    }

    @Test
    fun `refines enums, sealed enums, Foundation types, value classes, collections, and Flow returns in suspend functions`() {
        val root = Files.createTempDirectory("kss-suspend-types")
        try {
            val srcDir = root.resolve("src").createDirectories()
            val kotlinGenDir = root.resolve("kotlin-gen").createDirectories()

            srcDir.resolve("Domain.kt").writeText(
                """
                package com.example.domain

                import kotlin.time.Duration
                import kotlin.time.Duration.Companion.seconds
                import kotlin.time.Instant
                import kotlin.uuid.Uuid
                import kotlinx.coroutines.flow.Flow

                value class EventID(val raw: Long) {
                    suspend fun resolveName(): String = "Event-${'$'}raw"
                }

                value class SeatCode(val code: String)

                enum class TicketStatus {
                    ACTIVE,
                    USED;

                    suspend fun refreshLabel(): String = name
                }

                @SwiftEnumRepresentable
                sealed interface LoadResult<out T> {
                    data class Ok<T>(val value: T) : LoadResult<T>
                    data class Err(val reason: String) : LoadResult<Nothing>
                }

                class TicketService {
                    suspend fun reserve(
                        eventId: EventID,
                        seat: SeatCode,
                        status: TicketStatus = TicketStatus.ACTIVE,
                        timeout: Duration = 30.seconds,
                    ): LoadResult<EventID> = LoadResult.Ok(eventId)

                    suspend fun listTimestamps(ids: List<Long>): List<Instant> = emptyList()
                    suspend fun lookupSeats(codes: Set<SeatCode>): Map<SeatCode, EventID> = emptyMap()
                    suspend fun nullableCount(): Long? = null
                    suspend fun fetchDuration(): Duration = 5.seconds
                    suspend fun fetchUuid(): Uuid? = null
                    suspend fun openUpdates(): Flow<TicketStatus> = TODO()
                }
                """.trimIndent(),
            )

            SwiftSupportPipeline(testSettings(flowsEnabled = true)).run(root, kotlinGeneratedDir = kotlinGenDir)

            val swift = root.resolve("generated/KotlinSuspendFunctions.swift").readText()
            val kotlinBridge = kotlinGenDir.resolve("KotlinSwiftSuspendBridge.kt").readText()

            // Value class suspend method.
            assertContains(swift, "public extension EventID {")
            assertContains(swift, "func resolveName(isolation: isolated (any Actor)? = #isolation) async throws -> String {")
            assertContains(swift, "kssReceiver_: Int64(rawValue),")
            assertContains(kotlinBridge, "com.example.domain.EventID(kssReceiver_).resolveName()")

            // Enum class suspend method.
            assertContains(swift, "public extension TicketStatus {")
            assertContains(swift, "func refreshLabel(isolation: isolated (any Actor)? = #isolation) async throws -> String {")
            assertContains(swift, "kssReceiver_: self.kotlinValue,")

            // Complex refined params & returns on TicketService.
            assertContains(
                swift,
                "func reserve(eventId: EventID, seat: SeatCode, status: TicketStatus = .active, timeout: TimeInterval = 30.0, isolation: isolated (any Actor)? = #isolation) async throws -> LoadResult<EventID> {",
            )
            assertContains(swift, "eventId: Int64(eventId.rawValue),")
            assertContains(swift, "seat: seat.rawValue,")
            assertContains(swift, "status: status.kotlinValue,")
            assertContains(swift, "timeout: KotlinSwiftFoundationBridge.shared.secondsToDuration(seconds: timeout),")
            assertContains(swift, "_kssSuccess(LoadResult._fromSealed(_kssRaw))")

            assertContains(swift, "func listTimestamps(ids: [Int], isolation: isolated (any Actor)? = #isolation) async throws -> [Date] {")
            assertContains(swift, "ids: ids.map { KotlinLong(longLong: Int64(\$0)) },")
            assertContains(swift, "_kssSuccess(_kssRaw.map { KotlinSwiftFoundationBridge.shared.instantToNSDate(instant: \$0) })")

            assertContains(swift, "func lookupSeats(codes: Set<SeatCode>, isolation: isolated (any Actor)? = #isolation) async throws -> [SeatCode: EventID] {")
            assertContains(swift, "func nullableCount(isolation: isolated (any Actor)? = #isolation) async throws -> Int? {")
            assertContains(swift, "_kssSuccess(_kssRaw.map { Int(\$0.int64Value) })")

            assertContains(swift, "func fetchDuration(isolation: isolated (any Actor)? = #isolation) async throws -> TimeInterval {")
            assertContains(swift, "_kssSuccess(KotlinSwiftFoundationBridge.shared.boxedDurationToSecondsNonNull(duration: _kssRaw))")

            assertContains(swift, "func fetchUuid(isolation: isolated (any Actor)? = #isolation) async throws -> UUID? {")
            assertContains(swift, "_kssSuccess(_kssRaw.map { KotlinSwiftFoundationBridge.shared.uuidToNSUUID(uuid: \$0) })")

            assertContains(swift, "func openUpdates(isolation: isolated (any Actor)? = #isolation) async throws -> KotlinFlow<TicketStatus> {")
            assertContains(swift, "_kssSuccess(KotlinFlow(_kssRaw))")

            // Foundation bridge generated on-demand with all used types.
            val foundationBridge = kotlinGenDir.resolve("KotlinSwiftFoundationBridge.kt").readText()
            assertContains(foundationBridge, "instantToNSDate")
            assertContains(foundationBridge, "boxedDurationToSecondsNonNull")
            assertContains(foundationBridge, "uuidToNSUUID")
        } finally {
            root.toFile().deleteRecursively()
        }
    }

    @Test
    fun `handles overloads, generic owner protocol wrapper, generic interface override, and hygienic parameter names`() {
        val root = Files.createTempDirectory("kss-suspend-edge")
        try {
            val srcDir = root.resolve("src").createDirectories()
            val kotlinGenDir = root.resolve("kotlin-gen").createDirectories()

            srcDir.resolve("EdgeCases.kt").writeText(
                """
                package com.example.edge

                interface GenericRepo<T> {
                    suspend fun getById(id: Long): T
                }

                class StringRepo : GenericRepo<String> {
                    override suspend fun getById(id: Long): String = id.toString()
                }

                abstract class BaseWorker<T> {
                    suspend fun heartbeat(): Boolean = true
                    suspend fun compute(input: T): T = input
                }

                class HygienicService {
                    suspend fun send(state: String, handle: Int, isolation: String, completionHandler: String): String = state
                    suspend fun load(id: Long): String = ""
                    suspend fun load(slug: String): String = ""
                    suspend fun exprNoType() = "skipped"
                }
                """.trimIndent(),
            )

            SwiftSupportPipeline(testSettings()).run(root, kotlinGeneratedDir = kotlinGenDir)

            val swift = root.resolve("generated/KotlinSuspendFunctions.swift").readText()
            val kotlinBridge = kotlinGenDir.resolve("KotlinSwiftSuspendBridge.kt").readText()
            val apiNotes = root.resolve("KotlinModules.apinotes").readText()

            // Concrete override of generic interface DOES get its own concrete wrapper.
            assertContains(swift, "public extension StringRepo {")
            assertContains(swift, "func getById(id: Int, isolation: isolated (any Actor)? = #isolation) async throws -> String {")

            // Generic class non-type-param method uses helper protocol pattern; type-param method skipped.
            assertContains(swift, "public protocol _BaseWorkerSuspendRefined {}")
            assertContains(swift, "extension BaseWorker: _BaseWorkerSuspendRefined {}")
            assertContains(swift, "func heartbeat(isolation: isolated (any Actor)? = #isolation) async throws -> Bool {")
            assertContains(swift, "kssReceiver_: (self as! BaseWorker<AnyObject>),")
            assertFalse(swift.contains("func compute("))
            assertContains(kotlinBridge, "kssReceiver_: com.example.edge.BaseWorker<*>,")

            // Overloads disambiguated in Kotlin bridge; expression-body without explicit return type skipped.
            assertContains(kotlinBridge, "fun s_HygienicService_load(")
            assertContains(kotlinBridge, "fun s_HygienicService_load_2(")
            assertFalse(swift.contains("exprNoType"))

            // Hygienic isolation + completionHandler collision mangling.
            assertContains(swift, "_kssIsolation: isolated (any Actor)? = #isolation")
            assertContains(apiNotes, "Selector: \"sendState:handle:isolation:completionHandler:completionHandler_:\"")
            assertContains(apiNotes, "SwiftName: \"__send(state:handle:isolation:completionHandler:completionHandler_:)\"")
        } finally {
            root.toFile().deleteRecursively()
        }
    }

    @Test
    fun `respects exclude list, disables cleanly, and removes stale bridge file`() {
        val root = Files.createTempDirectory("kss-suspend-toggle")
        try {
            val srcDir = root.resolve("src").createDirectories()
            val kotlinGenDir = root.resolve("kotlin-gen").createDirectories()

            srcDir.resolve("Services.kt").writeText(
                """
                package com.example.svc

                class IncludedService {
                    suspend fun run(): String = "ok"
                }

                class ExcludedService {
                    suspend fun run(): String = "skip"
                }
                """.trimIndent(),
            )

            // First run with ExcludedService excluded.
            SwiftSupportPipeline(
                testSettings(suspendExclude = listOf("ExcludedService")),
            ).run(root, kotlinGeneratedDir = kotlinGenDir)

            val swift = root.resolve("generated/KotlinSuspendFunctions.swift").readText()
            assertContains(swift, "public extension IncludedService {")
            assertFalse(swift.contains("ExcludedService"))
            assertTrue(kotlinGenDir.resolve("KotlinSwiftSuspendBridge.kt").exists())

            // Second run with suspendFunctions disabled removes both generated Swift and Kotlin bridge files.
            SwiftSupportPipeline(
                testSettings(suspendEnabled = false),
            ).run(root, kotlinGeneratedDir = kotlinGenDir)

            assertFalse(root.resolve("generated/KotlinSuspendFunctions.swift").exists())
            assertFalse(kotlinGenDir.resolve("KotlinSwiftSuspendBridge.kt").exists())
        } finally {
            root.toFile().deleteRecursively()
        }
    }

    @Test
    fun `bridges top-level suspend extensions across enums, sealed enums, primitives, and Foundation types with nullable receivers and SwiftName`() {
        val root = Files.createTempDirectory("kss-suspend-extensions")
        try {
            val srcDir = root.resolve("src").createDirectories()
            val kotlinGenDir = root.resolve("kotlin-gen").createDirectories()

            srcDir.resolve("SuspendExt.kt").writeText(
                """
                package com.example.sext

                import com.fathy.kotlinswiftsupport.annotations.SwiftEnumRepresentable
                import kotlin.time.Duration
                import kotlin.time.Instant
                import kotlin.uuid.Uuid
                import kotlinx.datetime.LocalDate
                import kotlinx.datetime.TimeZone

                annotation class SwiftName(val value: String)

                enum class TicketStatus {
                    ACTIVE,
                    USED,
                }

                @SwiftEnumRepresentable
                sealed interface LoadResult<out T> {
                    data object Idle : LoadResult<Nothing>
                    data class Ok<T>(val value: T) : LoadResult<T>
                }

                @SwiftEnumRepresentable
                sealed class AppError {
                    data object Network : AppError()
                }

                // 1. Kotlin enum class
                suspend fun TicketStatus.fetchDescription(): String = name
                @SwiftName("description(orDefault:)")
                suspend fun TicketStatus?.fetchDescriptionOr(fallback: String): String = this?.name ?: fallback

                // 2. Sealed interface & sealed class
                suspend fun LoadResult<*>.refreshAsync(): Boolean = true
                suspend fun LoadResult<*>?.retryIfMissing(): Boolean = this == null
                suspend fun AppError.reportAsync(): Boolean = true
                @SwiftName("recover(with:)")
                suspend fun AppError?.recoverWith(code: Long): Boolean = true

                // 3. Primitives & String
                @SwiftName("lookup(_:)")
                suspend fun String.fetchScore(limit: Int = 5): Long = 1L
                @SwiftName("lookupOrFallback(_:)")
                suspend fun String?.fetchScoreOr(fallback: Long): Long = fallback
                suspend fun Long.loadItemName(): String = ""
                suspend fun Long?.loadItemNameOr(fallback: String): String = fallback
                suspend fun Int?.fetchOrZero(): Int = this ?: 0

                // 4. Foundation types
                suspend fun Instant.formatRemote(): String = ""
                @SwiftName("resolve(orFallback:)")
                suspend fun Instant?.resolveRemote(fallback: String): String = fallback
                suspend fun Uuid.resolveUser(): String = ""
                suspend fun Uuid?.resolveUserOrNull(): String? = null
                suspend fun Duration.sleepAndTag(): String = ""
                suspend fun Duration?.orDefaultAsync(): Duration = TODO()
                suspend fun ByteArray.uploadAsync(): Boolean = true
                suspend fun ByteArray?.uploadOrSkip(): Boolean = false
                suspend fun LocalDate.fetchSchedule(): List<String> = emptyList()
                suspend fun TimeZone.fetchOffset(): Int = 0
                """.trimIndent(),
            )

            SwiftSupportPipeline(testSettings()).run(root, kotlinGeneratedDir = kotlinGenDir)

            val swift = root.resolve("generated/KotlinSuspendFunctions.swift").readText()
            val kotlinBridge = kotlinGenDir.resolve("KotlinSwiftSuspendBridge.kt").readText()
            val foundationBridge = kotlinGenDir.resolve("KotlinSwiftFoundationBridge.kt").readText()

            // 1. Kotlin enum class (non-null + nullable)
            assertContains(swift, "public extension TicketStatus {")
            assertContains(swift, "func fetchDescription(isolation: isolated (any Actor)? = #isolation) async throws -> String {")
            assertContains(swift, "kssReceiver_: self.kotlinValue,")
            assertContains(swift, "public extension Optional where Wrapped == TicketStatus {")
            assertContains(swift, "func description(orDefault fallback: String, isolation: isolated (any Actor)? = #isolation) async throws -> String {")
            assertContains(swift, "kssReceiver_: self?.kotlinValue,")

            // 2. Sealed interface & sealed class (non-null + nullable)
            assertContains(swift, "public extension LoadResult {")
            assertContains(swift, "func refreshAsync(isolation: isolated (any Actor)? = #isolation) async throws -> Bool {")
            assertContains(swift, "public extension Optional where Wrapped: Sealed, Wrapped.SealedType == any __LoadResult {")
            assertContains(swift, "func retryIfMissing(isolation: isolated (any Actor)? = #isolation) async throws -> Bool {")
            assertContains(swift, "kssReceiver_: self?.sealedValue,")
            assertContains(swift, "public extension AppError {")
            assertContains(swift, "func reportAsync(isolation: isolated (any Actor)? = #isolation) async throws -> Bool {")
            assertContains(swift, "public extension Optional where Wrapped == AppError {")
            assertContains(swift, "func recover(with code: Int, isolation: isolated (any Actor)? = #isolation) async throws -> Bool {")

            // 3. Primitives & String (non-null + nullable)
            assertContains(swift, "public extension String {")
            assertContains(swift, "func lookup(_ limit: Int32 = 5, isolation: isolated (any Actor)? = #isolation) async throws -> Int {")
            assertContains(swift, "public extension Optional where Wrapped == String {")
            assertContains(swift, "func lookupOrFallback(_ fallback: Int, isolation: isolated (any Actor)? = #isolation) async throws -> Int {")
            assertContains(swift, "public extension Int {")
            assertContains(swift, "func loadItemName(isolation: isolated (any Actor)? = #isolation) async throws -> String {")
            assertContains(swift, "kssReceiver_: Int64(self),")
            assertContains(swift, "public extension Optional where Wrapped == Int {")
            assertContains(swift, "kssReceiver_: self.map { KotlinLong(longLong: Int64(\$0)) },")
            assertContains(swift, "public extension Optional where Wrapped == Int32 {")
            assertContains(swift, "kssReceiver_: self.map { KotlinInt(int: \$0) },")

            // 4. Foundation types (non-null + nullable)
            assertContains(swift, "public extension Date {")
            assertContains(swift, "func formatRemote(isolation: isolated (any Actor)? = #isolation) async throws -> String {")
            assertContains(swift, "kssReceiver_: KotlinSwiftFoundationBridge.shared.nsDateToInstant(date: self),")
            assertContains(swift, "public extension Optional where Wrapped == Date {")
            assertContains(swift, "func resolve(orFallback fallback: String, isolation: isolated (any Actor)? = #isolation) async throws -> String {")
            assertContains(swift, "kssReceiver_: self.map { KotlinSwiftFoundationBridge.shared.nsDateToInstant(date: \$0) },")

            assertContains(swift, "public extension UUID {")
            assertContains(swift, "func resolveUser(isolation: isolated (any Actor)? = #isolation) async throws -> String {")
            assertContains(swift, "public extension Optional where Wrapped == UUID {")
            assertContains(swift, "func resolveUserOrNull(isolation: isolated (any Actor)? = #isolation) async throws -> String? {")

            assertContains(swift, "public extension TimeInterval {")
            assertContains(swift, "func sleepAndTag(isolation: isolated (any Actor)? = #isolation) async throws -> String {")
            assertContains(swift, "public extension Optional where Wrapped == TimeInterval {")
            assertContains(swift, "func orDefaultAsync(isolation: isolated (any Actor)? = #isolation) async throws -> TimeInterval {")

            assertContains(swift, "public extension Data {")
            assertContains(swift, "func uploadAsync(isolation: isolated (any Actor)? = #isolation) async throws -> Bool {")
            assertContains(swift, "public extension Optional where Wrapped == Data {")
            assertContains(swift, "func uploadOrSkip(isolation: isolated (any Actor)? = #isolation) async throws -> Bool {")

            assertContains(swift, "public extension DateComponents {")
            assertContains(swift, "func fetchSchedule(isolation: isolated (any Actor)? = #isolation) async throws -> [String] {")
            assertContains(swift, "public extension TimeZone {")
            assertContains(swift, "func fetchOffset(isolation: isolated (any Actor)? = #isolation) async throws -> Int32 {")

            // Kotlin bridge imports and receiver types
            assertContains(kotlinBridge, "import com.example.sext.fetchDescription")
            assertContains(kotlinBridge, "import com.example.sext.fetchDescriptionOr")
            assertContains(kotlinBridge, "import com.example.sext.fetchScore")
            assertContains(kotlinBridge, "import com.example.sext.formatRemote")
            assertContains(kotlinBridge, "kssReceiver_: com.example.sext.TicketStatus,")
            assertContains(kotlinBridge, "kssReceiver_: com.example.sext.TicketStatus?,")
            assertContains(kotlinBridge, "kssReceiver_: com.example.sext.LoadResult<*>,")
            assertContains(kotlinBridge, "kssReceiver_: com.example.sext.LoadResult<*>?,")
            assertContains(kotlinBridge, "kssReceiver_: com.example.sext.AppError,")
            assertContains(kotlinBridge, "kssReceiver_: com.example.sext.AppError?,")
            assertContains(kotlinBridge, "kssReceiver_: String,")
            assertContains(kotlinBridge, "kssReceiver_: String?,")
            assertContains(kotlinBridge, "kssReceiver_: Long,")
            assertContains(kotlinBridge, "kssReceiver_: Long?,")
            assertContains(kotlinBridge, "kssReceiver_: Int?,")
            assertContains(kotlinBridge, "kssReceiver_: kotlin.time.Instant,")
            assertContains(kotlinBridge, "kssReceiver_: kotlin.time.Instant?,")
            assertContains(kotlinBridge, "kssReceiver_: kotlin.uuid.Uuid,")
            assertContains(kotlinBridge, "kssReceiver_: kotlin.uuid.Uuid?,")
            assertContains(kotlinBridge, "kssReceiver_: kotlin.time.Duration,")
            assertContains(kotlinBridge, "kssReceiver_: kotlin.time.Duration?,")
            assertContains(kotlinBridge, "kssReceiver_: ByteArray,")
            assertContains(kotlinBridge, "kssReceiver_: ByteArray?,")
            assertContains(kotlinBridge, "kssReceiver_: kotlinx.datetime.LocalDate,")
            assertContains(kotlinBridge, "kssReceiver_: kotlinx.datetime.TimeZone,")

            // Foundation bridge generated on demand
            assertContains(foundationBridge, "nsDateToInstant")
            assertContains(foundationBridge, "nsUUIDToUuid")
            assertContains(foundationBridge, "secondsToDuration")
            assertContains(foundationBridge, "nsDataToByteArray")
            assertContains(foundationBridge, "nsDateComponentsToLocalDate")
            assertContains(foundationBridge, "nsTimeZoneToTimeZone")
        } finally {
            root.toFile().deleteRecursively()
        }
    }

    private fun testSettings(
        flowsEnabled: Boolean = false,
        suspendEnabled: Boolean = true,
        suspendExclude: List<String> = emptyList(),
        resultsAndThrowsEnabled: Boolean = false,
    ): Settings = object : Settings {
        override val sourceModules: List<String> = listOf(".")
        override val outputDir: String = "generated"
        override val kotlinFrameworkName: String = "KotlinModules"
        override val apiNotesPath: String = "KotlinModules.apinotes"
        override val objcPrefix: String = "IosApp"
        override val platformBitSize: Int = 64
        override val generateSwift: Boolean = true
        override val sealedEnums: SealedEnumsSettings = object : SealedEnumsSettings {}
        override val enums: EnumsSettings = object : EnumsSettings {}
        override val flows: FlowsSettings = object : FlowsSettings {
            override val enabled: Boolean = flowsEnabled
        }
        override val primitives: PrimitivesSettings = object : PrimitivesSettings {}
        override val identifiable: IdentifiableSettings = object : IdentifiableSettings {}
        override val immutable: ImmutableSettings = object : ImmutableSettings {}
        override val defaultsAndCopy: DefaultsAndCopySettings = object : DefaultsAndCopySettings {}
        override val foundation: FoundationSettings = object : FoundationSettings {}
        override val cleanNaming: CleanNamingSettings = object : CleanNamingSettings {}
        override val valueClasses: ValueClassesSettings = object : ValueClassesSettings {}
        override val kdoc: KDocSettings = object : KDocSettings {}
        override val suspendFunctions: SuspendFunctionsSettings = object : SuspendFunctionsSettings {
            override val enabled: Boolean = suspendEnabled
            override val exclude: List<String> = suspendExclude
        }
        override val resultsAndThrows: ResultsAndThrowsSettings = object : ResultsAndThrowsSettings {
            override val enabled: Boolean = resultsAndThrowsEnabled
        }
        override val observables: ObservablesSettings = object : ObservablesSettings {}
        override val combine: CombineSettings = object : CombineSettings {}
        override val swiftStructs: SwiftStructsSettings = object : SwiftStructsSettings {}
        override val interfaceDefaults: InterfaceDefaultsSettings = object : InterfaceDefaultsSettings {}
    }
}
