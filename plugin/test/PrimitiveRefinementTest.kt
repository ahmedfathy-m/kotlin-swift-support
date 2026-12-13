package com.fathy.kotlinswiftsupport

import com.fathy.kotlinswiftsupport.parser.FlowMemberParser
import com.fathy.kotlinswiftsupport.parser.SealedMemberParser
import com.fathy.kotlinswiftsupport.parser.SealedTypeParser
import com.fathy.kotlinswiftsupport.swift.ApiNotesBuilder
import com.fathy.kotlinswiftsupport.swift.FlowGenerator
import com.fathy.kotlinswiftsupport.swift.SealedEnumGenerator
import com.fathy.kotlinswiftsupport.swift.SwiftSupportRuntimeGenerator
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class PrimitiveRefinementTest {

    private val sealedParser = SealedTypeParser()
    private val memberParser = SealedMemberParser()
    private val flowParser = FlowMemberParser()

    @Test
    fun `64-bit platform maps Long to Int, Int to Int32, and unboxes all nullable primitives`() {
        val src = """
            package com.example.models

            data class Ticket(
                val id: Long,
                val seatNumber: Int,
                val parentID: Long?,
                val rowNumber: Int?,
                val price: Double?,
                val rating: Float?,
                val isVIP: Boolean?,
                val flags: Byte?,
                val zone: Short?,
                val badge: UByte?,
                val tier: UShort?,
                val code: UInt?,
                val serial: ULong,
                var notesCount: Int?,
                val tagIDs: List<Int>,
                val timestamps: List<Long>,
                val scores: Map<Int, Double>,
            ) {
                fun applyDiscount(amount: Double?, count: Long): Int? = null
            }
        """.trimIndent()

        val owners = memberParser.parseFiles(listOf(src), emptyList(), bitSize = PlatformBitSize.BITS_64)
        assertEquals(1, owners.size)
        val owner = owners.single()
        // Non-null `Int` (`seatNumber`) stays raw `Int32` on 64-bit and does not need refinement.
        assertFalse(owner.properties.any { it.name == "seatNumber" })

        val apiNotes = ApiNotesBuilder("KotlinModules")
        val generator = SealedEnumGenerator(
            objcPrefix = "IosApp",
            hideKotlinTypes = true,
            bitSize = PlatformBitSize.BITS_64,
            refinePrimitives = true,
        )
        val file = generator.generate(emptyList(), emptySet(), owners, apiNotes).single()
        val swift = file.content
        val notes = apiNotes.render()

        assertEquals("KotlinMemberRefinements.swift", file.fileName)
        assertTrue(swift.contains("import Foundation"))
        assertFalse(swift.contains("KotlinInt?"))
        assertFalse(swift.contains("KotlinLong?"))
        assertFalse(swift.contains("KotlinDouble?"))
        assertFalse(swift.contains("KotlinFloat?"))
        assertFalse(swift.contains("KotlinBoolean?"))

        // 64-bit integer width mapping: Long -> Int, ULong -> UInt, Int? -> Int32?
        assertTrue(swift.contains("var id: Int {\n        Int(__id)\n    }"))
        assertTrue(swift.contains("var parentID: Int? {\n        __parentID.map { Int(\$0.int64Value) }\n    }"))
        assertTrue(swift.contains("var rowNumber: Int32? {\n        __rowNumber?.int32Value\n    }"))
        assertTrue(swift.contains("var price: Double? {\n        __price?.doubleValue\n    }"))
        assertTrue(swift.contains("var rating: Float? {\n        __rating?.floatValue\n    }"))
        assertTrue(swift.contains("var isVIP: Bool? {\n        __isVIP?.boolValue\n    }"))
        assertTrue(swift.contains("var flags: Int8? {\n        __flags?.int8Value\n    }"))
        assertTrue(swift.contains("var zone: Int16? {\n        __zone?.int16Value\n    }"))
        assertTrue(swift.contains("var badge: UInt8? {\n        __badge?.uint8Value\n    }"))
        assertTrue(swift.contains("var tier: UInt16? {\n        __tier?.uint16Value\n    }"))
        assertTrue(swift.contains("var code: UInt32? {\n        __code?.uint32Value\n    }"))
        assertTrue(swift.contains("var serial: UInt {\n        UInt(__serial)\n    }"))

        // Mutable var gets both getter and setter.
        assertTrue(swift.contains("var notesCount: Int32? {"))
        assertTrue(swift.contains("get { __notesCount?.int32Value }"))
        assertTrue(swift.contains("set { __notesCount = newValue.map { KotlinInt(int: \$0) } }"))

        // Primitive collections unboxed without KotlinInt/KotlinLong/KotlinDouble.
        assertTrue(swift.contains("var tagIDs: [Int32] {\n        __tagIDs.map { \$0.int32Value }\n    }"))
        assertTrue(swift.contains("var timestamps: [Int] {\n        __timestamps.map { Int(\$0.int64Value) }\n    }"))
        assertTrue(swift.contains("var scores: [Int32: Double] {"))
        assertTrue(swift.contains("Dictionary(uniqueKeysWithValues: __scores.map { (\$0.key.int32Value, \$0.value.doubleValue) })"))

        // Functions refine parameters and return values.
        assertTrue(swift.contains("func applyDiscount(amount: Double?, count: Int) -> Int32? {"))
        assertTrue(swift.contains("__applyDiscount(amount: amount.map { KotlinDouble(double: \$0) }, count: Int64(count))?.int32Value"))

        // API Notes hides refined properties and methods.
        assertTrue(notes.contains("Name: IosAppTicket"))
        assertTrue(notes.contains("SwiftName: __id"))
        assertTrue(notes.contains("SwiftName: __price"))
        assertTrue(notes.contains("SwiftName: \"__applyDiscount(amount:count:)\""))
    }

    @Test
    fun `32-bit platform maps Int to Int, Long to Int64, and refines Int properties`() {
        val src = """
            package com.example.models

            data class Counter(
                val count: Int,
                val optionalCount: Int?,
                val timestamp: Long,
                val optionalTimestamp: Long?,
                val unsignedCount: UInt,
                val unsignedLong: ULong,
            ) {
                fun increment(delta: Int, limit: Int?): Int = count
            }
        """.trimIndent()

        val owners = memberParser.parseFiles(listOf(src), emptyList(), bitSize = PlatformBitSize.BITS_32)
        val owner = owners.single()
        // On 32-bit, non-null Long & ULong stay raw Int64 & UInt64 (no refinement needed).
        assertFalse(owner.properties.any { it.name == "timestamp" })
        assertFalse(owner.properties.any { it.name == "unsignedLong" })
        assertTrue(owner.properties.any { it.name == "count" })
        assertTrue(owner.properties.any { it.name == "unsignedCount" })

        val apiNotes = ApiNotesBuilder("KotlinModules")
        val generator = SealedEnumGenerator(
            objcPrefix = "IosApp",
            hideKotlinTypes = true,
            bitSize = PlatformBitSize.BITS_32,
            refinePrimitives = true,
        )
        val swift = generator.generate(emptyList(), emptySet(), owners, apiNotes).single().content

        assertTrue(swift.contains("var count: Int {\n        Int(__count)\n    }"))
        assertTrue(swift.contains("var optionalCount: Int? {\n        __optionalCount.map { Int(\$0.int32Value) }\n    }"))
        assertTrue(swift.contains("var optionalTimestamp: Int64? {\n        __optionalTimestamp?.int64Value\n    }"))
        assertTrue(swift.contains("var unsignedCount: UInt {\n        UInt(__unsignedCount)\n    }"))
        assertTrue(swift.contains("func increment(delta: Int, limit: Int?) -> Int {"))
        assertTrue(swift.contains("Int(__increment(delta: Int32(delta), limit: limit.map { KotlinInt(int: Int32(\$0)) }))"))
    }

    @Test
    fun `sealed enums convert bit-size integers and nullable primitives in both directions`() {
        val src = """
            package com.example.events

            sealed interface FilterEvent {
                data class PriceRange(val min: Double?, val max: Double?, val updatedAt: Long) : FilterEvent
                data class ByID(val id: Int, val optionalID: Int?) : FilterEvent
            }
        """.trimIndent()

        val parsed = sealedParser.parseFiles(listOf(src), includeEmpty = true)

        val swift64 = SealedEnumGenerator(
            objcPrefix = "IosApp",
            hideKotlinTypes = true,
            bitSize = PlatformBitSize.BITS_64,
        ).generate(parsed.hierarchies, parsed.interfaceNames).single().content

        assertTrue(swift64.contains("case priceRange(min: Double?, max: Double?, updatedAt: Int)"))
        assertTrue(swift64.contains("case byID(id: Int32, optionalID: Int32?)"))
        assertTrue(swift64.contains("return __FilterEventPriceRange(min: min.map { KotlinDouble(double: \$0) }, max: max.map { KotlinDouble(double: \$0) }, updatedAt: Int64(updatedAt))"))
        assertTrue(swift64.contains("return .priceRange(min: item.min?.doubleValue, max: item.max?.doubleValue, updatedAt: Int(item.updatedAt))"))
        assertTrue(swift64.contains("return __FilterEventByID(id: id, optionalID: optionalID.map { KotlinInt(int: \$0) })"))
        assertTrue(swift64.contains("return .byID(id: item.id, optionalID: item.optionalID?.int32Value)"))

        val swift32 = SealedEnumGenerator(
            objcPrefix = "IosApp",
            hideKotlinTypes = true,
            bitSize = PlatformBitSize.BITS_32,
        ).generate(parsed.hierarchies, parsed.interfaceNames).single().content

        assertTrue(swift32.contains("case priceRange(min: Double?, max: Double?, updatedAt: Int64)"))
        assertTrue(swift32.contains("case byID(id: Int, optionalID: Int?)"))
        assertTrue(swift32.contains("return __FilterEventByID(id: Int32(id), optionalID: optionalID.map { KotlinInt(int: Int32(\$0)) })"))
        assertTrue(swift32.contains("return .byID(id: Int(item.id), optionalID: item.optionalID.map { Int(\$0.int32Value) })"))
    }

    @Test
    fun `flows and runtime helpers respect platformBitSize and nullable primitives`() {
        val repoSrc = """
            package com.example.repo

            import kotlinx.coroutines.flow.Flow
            import kotlinx.coroutines.flow.StateFlow

            class MetricsRepository {
                val latestTimestamp: StateFlow<Long?>
                fun observeScores(userID: Long, minScore: Double?): Flow<List<Int>> = TODO()
            }
        """.trimIndent()

        val owners = flowParser.parseFiles(listOf(repoSrc))
        val flowSwift64 = FlowGenerator(
            objcPrefix = "IosApp",
            bitSize = PlatformBitSize.BITS_64,
        ).generate(owners, emptySet()).swiftFile.content

        assertTrue(flowSwift64.contains("var latestTimestamp: KotlinStateFlow<Int?> {"))
        assertTrue(flowSwift64.contains("func observeScores(userID: Int, minScore: Double?) -> KotlinFlow<[Int32]> {"))
        assertTrue(flowSwift64.contains("__observeScores(userID: Int64(userID), minScore: minScore.map { KotlinDouble(double: \$0) })"))

        val runtime64 = SwiftSupportRuntimeGenerator().generate(
            includeSealedProtocol = true,
            includeCastHelpers = true,
            bitSize = PlatformBitSize.BITS_64,
        )
        assertNotNull(runtime64)
        assertTrue(runtime64.content.contains("if T.self == Int.self { return Int(n.int64Value) as! T }"))
        assertTrue(runtime64.content.contains("if let v = value as? Int { return KotlinLong(longLong: Int64(v)) }"))

        val runtime32 = SwiftSupportRuntimeGenerator().generate(
            includeSealedProtocol = true,
            includeCastHelpers = true,
            bitSize = PlatformBitSize.BITS_32,
        )
        assertNotNull(runtime32)
        assertTrue(runtime32.content.contains("if T.self == Int.self { return Int(n.int32Value) as! T }"))
        assertTrue(runtime32.content.contains("if let v = value as? Int { return KotlinInt(int: Int32(v)) }"))

        assertFailsWith<IllegalStateException> {
            PlatformBitSize.fromBits(16)
        }
    }
}
