package com.fathy.kotlinswiftsupport.swift

import com.fathy.kotlinswiftsupport.model.KotlinTypeRef

enum class FoundationTypeKind {
    INSTANT,
    DURATION,
    UUID,
    BYTE_ARRAY,
    LOCAL_DATE,
    LOCAL_TIME,
    LOCAL_DATE_TIME,
    TIME_ZONE,
}

data class FoundationConfig(
    val enabled: Boolean = true,
    val bridgeByteArray: Boolean = true,
) {
    companion object {
        val DEFAULT = FoundationConfig(enabled = true, bridgeByteArray = true)
        val DISABLED = FoundationConfig(enabled = false, bridgeByteArray = false)
    }
}

internal data class FoundationTypeSpec(
    val kind: FoundationTypeKind,
    val swiftType: String,
    val toSwiftFn: String,
    val toSwiftArgLabel: String,
    val boxedToSwiftFn: String,
    val boxedToSwiftArgLabel: String,
    val toKotlinFn: String,
    val toKotlinArgLabel: String,
    val isValueClass: Boolean = false,
)

internal object FoundationBridge {

    const val KOTLIN_BRIDGE_FILE_NAME = "KotlinSwiftFoundationBridge.kt"
    private const val BRIDGE_OBJ = "KotlinSwiftFoundationBridge.shared"

    private val INSTANT_SPEC = FoundationTypeSpec(
        kind = FoundationTypeKind.INSTANT,
        swiftType = "Date",
        toSwiftFn = "instantToNSDate",
        toSwiftArgLabel = "instant",
        boxedToSwiftFn = "boxedInstantToNSDate",
        boxedToSwiftArgLabel = "value",
        toKotlinFn = "nsDateToInstant",
        toKotlinArgLabel = "date",
    )

    private val DURATION_SPEC = FoundationTypeSpec(
        kind = FoundationTypeKind.DURATION,
        swiftType = "TimeInterval",
        toSwiftFn = "durationToSeconds",
        toSwiftArgLabel = "duration",
        boxedToSwiftFn = "boxedDurationToSeconds",
        boxedToSwiftArgLabel = "duration",
        toKotlinFn = "secondsToDuration",
        toKotlinArgLabel = "seconds",
        isValueClass = true,
    )

    private val UUID_SPEC = FoundationTypeSpec(
        kind = FoundationTypeKind.UUID,
        swiftType = "UUID",
        toSwiftFn = "uuidToNSUUID",
        toSwiftArgLabel = "uuid",
        boxedToSwiftFn = "boxedUuidToNSUUID",
        boxedToSwiftArgLabel = "value",
        toKotlinFn = "nsUUIDToUuid",
        toKotlinArgLabel = "uuid",
    )

    private val BYTE_ARRAY_SPEC = FoundationTypeSpec(
        kind = FoundationTypeKind.BYTE_ARRAY,
        swiftType = "Data",
        toSwiftFn = "byteArrayToNSData",
        toSwiftArgLabel = "bytes",
        boxedToSwiftFn = "boxedByteArrayToNSData",
        boxedToSwiftArgLabel = "value",
        toKotlinFn = "nsDataToByteArray",
        toKotlinArgLabel = "data",
    )

    private val LOCAL_DATE_SPEC = FoundationTypeSpec(
        kind = FoundationTypeKind.LOCAL_DATE,
        swiftType = "DateComponents",
        toSwiftFn = "localDateToNSDateComponents",
        toSwiftArgLabel = "date",
        boxedToSwiftFn = "boxedLocalDateToNSDateComponents",
        boxedToSwiftArgLabel = "value",
        toKotlinFn = "nsDateComponentsToLocalDate",
        toKotlinArgLabel = "components",
    )

    private val LOCAL_TIME_SPEC = FoundationTypeSpec(
        kind = FoundationTypeKind.LOCAL_TIME,
        swiftType = "DateComponents",
        toSwiftFn = "localTimeToNSDateComponents",
        toSwiftArgLabel = "time",
        boxedToSwiftFn = "boxedLocalTimeToNSDateComponents",
        boxedToSwiftArgLabel = "value",
        toKotlinFn = "nsDateComponentsToLocalTime",
        toKotlinArgLabel = "components",
    )

    private val LOCAL_DATE_TIME_SPEC = FoundationTypeSpec(
        kind = FoundationTypeKind.LOCAL_DATE_TIME,
        swiftType = "DateComponents",
        toSwiftFn = "localDateTimeToNSDateComponents",
        toSwiftArgLabel = "dateTime",
        boxedToSwiftFn = "boxedLocalDateTimeToNSDateComponents",
        boxedToSwiftArgLabel = "value",
        toKotlinFn = "nsDateComponentsToLocalDateTime",
        toKotlinArgLabel = "components",
    )

    private val TIME_ZONE_SPEC = FoundationTypeSpec(
        kind = FoundationTypeKind.TIME_ZONE,
        swiftType = "TimeZone",
        toSwiftFn = "timeZoneToNSTimeZone",
        toSwiftArgLabel = "timeZone",
        boxedToSwiftFn = "boxedTimeZoneToNSTimeZone",
        boxedToSwiftArgLabel = "value",
        toKotlinFn = "nsTimeZoneToTimeZone",
        toKotlinArgLabel = "timeZone",
    )

    fun specFor(typeRef: KotlinTypeRef, config: FoundationConfig): FoundationTypeSpec? {
        if (!config.enabled || typeRef.isStarProjection) return null
        return specForName(typeRef.name, config.bridgeByteArray)
    }

    fun specForName(name: String, bridgeByteArray: Boolean = true): FoundationTypeSpec? {
        val isQualified = '.' in name
        if (isQualified) {
            return when (name) {
                "kotlin.time.Instant", "kotlinx.datetime.Instant" -> INSTANT_SPEC
                "kotlin.time.Duration" -> DURATION_SPEC
                "kotlin.uuid.Uuid" -> UUID_SPEC
                "kotlin.ByteArray" -> if (bridgeByteArray) BYTE_ARRAY_SPEC else null
                "kotlinx.datetime.LocalDate" -> LOCAL_DATE_SPEC
                "kotlinx.datetime.LocalTime" -> LOCAL_TIME_SPEC
                "kotlinx.datetime.LocalDateTime" -> LOCAL_DATE_TIME_SPEC
                "kotlinx.datetime.TimeZone" -> TIME_ZONE_SPEC
                else -> null
            }
        }
        return when (name) {
            "Instant" -> INSTANT_SPEC
            "Duration" -> DURATION_SPEC
            "Uuid" -> UUID_SPEC
            "ByteArray" -> if (bridgeByteArray) BYTE_ARRAY_SPEC else null
            "LocalDate" -> LOCAL_DATE_SPEC
            "LocalTime" -> LOCAL_TIME_SPEC
            "LocalDateTime" -> LOCAL_DATE_TIME_SPEC
            "TimeZone" -> TIME_ZONE_SPEC
            else -> null
        }
    }

    fun collectUsedTypes(
        typeRef: KotlinTypeRef,
        config: FoundationConfig,
        out: MutableSet<FoundationTypeKind>,
    ) {
        if (!config.enabled || typeRef.isStarProjection) return
        specFor(typeRef, config)?.let { out += it.kind }
        for (arg in typeRef.typeArguments) {
            collectUsedTypes(arg, config, out)
        }
    }

    fun kotlinToSwiftExpr(
        expr: String,
        typeRef: KotlinTypeRef,
        spec: FoundationTypeSpec,
        insideCollection: Boolean,
    ): String {
        if (spec.isValueClass) {
            // `kotlin.time.Duration` is a value class: non-null direct exports as raw `Int64`,
            // while nullable and collection elements export as boxed `Any?` / `Any`.
            return when {
                typeRef.isNullable -> "$BRIDGE_OBJ.boxedDurationToSeconds(duration: $expr)?.doubleValue"
                insideCollection -> "$BRIDGE_OBJ.boxedDurationToSecondsNonNull(duration: $expr)"
                else -> "$BRIDGE_OBJ.durationToSeconds(duration: $expr)"
            }
        }

        return when {
            insideCollection && typeRef.isNullable ->
                "$BRIDGE_OBJ.${spec.boxedToSwiftFn}(${spec.boxedToSwiftArgLabel}: $expr)"
            typeRef.isNullable ->
                "$expr.map { $BRIDGE_OBJ.${spec.toSwiftFn}(${spec.toSwiftArgLabel}: \$0) }"
            else ->
                "$BRIDGE_OBJ.${spec.toSwiftFn}(${spec.toSwiftArgLabel}: $expr)"
        }
    }

    fun swiftToKotlinExpr(
        expr: String,
        typeRef: KotlinTypeRef,
        spec: FoundationTypeSpec,
        insideCollection: Boolean,
        needsHashableKey: Boolean = false,
    ): String {
        if (spec.isValueClass) {
            return when {
                insideCollection && typeRef.isNullable -> {
                    val base = "$expr.map { $BRIDGE_OBJ.secondsToBoxedDuration(seconds: \$0) } ?? NSNull()"
                    if (needsHashableKey) "($base) as! AnyHashable" else base
                }
                typeRef.isNullable ->
                    "$expr.map { $BRIDGE_OBJ.secondsToBoxedDuration(seconds: \$0) }"
                insideCollection -> {
                    val base = "$BRIDGE_OBJ.secondsToBoxedDuration(seconds: $expr)"
                    if (needsHashableKey) "$base as! AnyHashable" else base
                }
                else ->
                    "$BRIDGE_OBJ.secondsToDuration(seconds: $expr)"
            }
        }

        return when {
            insideCollection && typeRef.isNullable ->
                "$expr.map { $BRIDGE_OBJ.${spec.toKotlinFn}(${spec.toKotlinArgLabel}: \$0) } ?? NSNull()"
            typeRef.isNullable ->
                "$expr.map { $BRIDGE_OBJ.${spec.toKotlinFn}(${spec.toKotlinArgLabel}: \$0) }"
            else ->
                "$BRIDGE_OBJ.${spec.toKotlinFn}(${spec.toKotlinArgLabel}: $expr)"
        }
    }

    /**
     * Determines whether scanned Kotlin sources import `kotlinx.datetime.Instant` without
     * importing `kotlin.time.Instant`, so the generated bridge uses the matching `Instant` type.
     */
    fun detectKotlinxDatetimeInstant(sources: List<String>): Boolean {
        var sawKotlinxInstant = false
        var sawStdlibInstant = false
        for (source in sources) {
            if (source.contains("kotlinx.datetime.Instant")) {
                sawKotlinxInstant = true
            }
            if (source.contains("kotlin.time.Instant")) {
                sawStdlibInstant = true
            }
        }
        return sawKotlinxInstant && !sawStdlibInstant
    }

    /**
     * Generates `KotlinSwiftFoundationBridge.kt` containing ONLY the conversion helpers for
     * [usedTypes]. Returns `null` when [usedTypes] is empty so projects not using Foundation
     * types incur zero generated Kotlin code or imports.
     */
    fun generateKotlinBridge(
        usedTypes: Set<FoundationTypeKind>,
        useKotlinxDatetimeInstant: Boolean = false,
    ): String? {
        if (usedTypes.isEmpty()) return null

        val hasInstant = FoundationTypeKind.INSTANT in usedTypes
        val hasDuration = FoundationTypeKind.DURATION in usedTypes
        val hasUuid = FoundationTypeKind.UUID in usedTypes
        val hasByteArray = FoundationTypeKind.BYTE_ARRAY in usedTypes
        val hasLocalDate = FoundationTypeKind.LOCAL_DATE in usedTypes
        val hasLocalTime = FoundationTypeKind.LOCAL_TIME in usedTypes
        val hasLocalDateTime = FoundationTypeKind.LOCAL_DATE_TIME in usedTypes
        val hasTimeZone = FoundationTypeKind.TIME_ZONE in usedTypes
        val hasDateComponents = hasLocalDate || hasLocalTime || hasLocalDateTime

        val imports = sortedSetOf<String>()
        if (hasInstant) {
            if (useKotlinxDatetimeInstant) {
                imports += "kotlinx.datetime.Instant"
            } else {
                imports += "kotlin.time.ExperimentalTime"
                imports += "kotlin.time.Instant"
            }
            imports += "kotlin.math.floor"
            imports += "kotlin.math.round"
            imports += "platform.Foundation.NSDate"
            imports += "platform.Foundation.dateWithTimeIntervalSince1970"
            imports += "platform.Foundation.timeIntervalSince1970"
        }
        if (hasDuration) {
            imports += "kotlin.time.Duration"
            imports += "kotlin.time.Duration.Companion.seconds"
            imports += "kotlin.time.DurationUnit"
        }
        if (hasUuid) {
            imports += "kotlin.uuid.ExperimentalUuidApi"
            imports += "kotlin.uuid.Uuid"
            imports += "platform.Foundation.NSUUID"
        }
        if (hasByteArray) {
            imports += "kotlinx.cinterop.BetaInteropApi"
            imports += "kotlinx.cinterop.ExperimentalForeignApi"
            imports += "kotlinx.cinterop.addressOf"
            imports += "kotlinx.cinterop.convert"
            imports += "kotlinx.cinterop.usePinned"
            imports += "platform.Foundation.NSData"
            imports += "platform.Foundation.create"
            imports += "platform.posix.memcpy"
        }
        if (hasDateComponents) {
            imports += "kotlinx.cinterop.ExperimentalForeignApi"
            imports += "kotlinx.cinterop.convert"
            imports += "platform.Foundation.NSDateComponentUndefined"
            imports += "platform.Foundation.NSDateComponents"
        }
        if (hasLocalDate) imports += "kotlinx.datetime.LocalDate"
        if (hasLocalTime) imports += "kotlinx.datetime.LocalTime"
        if (hasLocalDateTime) imports += "kotlinx.datetime.LocalDateTime"
        if (hasTimeZone) {
            imports += "kotlinx.datetime.TimeZone"
            imports += "platform.Foundation.NSTimeZone"
            imports += "platform.Foundation.systemTimeZone"
            imports += "platform.Foundation.timeZoneWithName"
        }

        return buildString {
            appendLine("// Generated by kotlin-swift-support. Do not edit manually.")
            appendLine("@file:Suppress(\"OPT_IN_USAGE\", \"DEPRECATION\", \"REDUNDANT_OPT_IN\")")
            appendLine("package com.fathy.kotlinswiftsupport.runtime")
            appendLine()
            for (imp in imports) {
                appendLine("import $imp")
            }
            appendLine()
            appendLine("/**")
            appendLine(" * Bidirectional bridge between Kotlin date/time/UUID/binary types and Apple Foundation types.")
            appendLine(" */")
            appendLine("object KotlinSwiftFoundationBridge {")

            var needsBlankLine = false
            fun sectionSeparator() {
                if (needsBlankLine) appendLine()
                needsBlankLine = true
            }

            if (hasInstant) {
                sectionSeparator()
                val optIn = if (useKotlinxDatetimeInstant) "" else "    @OptIn(ExperimentalTime::class)\n"
                append(optIn)
                appendLine("    fun instantToNSDate(instant: Instant): NSDate {")
                appendLine("        val seconds = instant.epochSeconds.toDouble() + instant.nanosecondsOfSecond.toDouble() / 1_000_000_000.0")
                appendLine("        return NSDate.dateWithTimeIntervalSince1970(seconds)")
                appendLine("    }")
                appendLine()
                append(optIn)
                appendLine("    fun nsDateToInstant(date: NSDate): Instant {")
                appendLine("        val interval = date.timeIntervalSince1970")
                appendLine("        val wholeSeconds = floor(interval)")
                appendLine("        val epochSeconds = wholeSeconds.toLong()")
                appendLine("        val nanos = round((interval - wholeSeconds) * 1_000_000_000.0).toInt()")
                appendLine("        return Instant.fromEpochSeconds(epochSeconds, nanos)")
                appendLine("    }")
                appendLine()
                append(optIn)
                appendLine("    fun boxedInstantToNSDate(value: Any?): NSDate? =")
                appendLine("        (value as? Instant)?.let { instantToNSDate(it) }")
            }

            if (hasDuration) {
                sectionSeparator()
                appendLine("    fun durationToSeconds(duration: Duration): Double =")
                appendLine("        duration.toDouble(DurationUnit.SECONDS)")
                appendLine()
                appendLine("    fun secondsToDuration(seconds: Double): Duration =")
                appendLine("        seconds.seconds")
                appendLine()
                appendLine("    fun boxedDurationToSeconds(duration: Any?): Double? =")
                appendLine("        (duration as? Duration)?.toDouble(DurationUnit.SECONDS)")
                appendLine()
                appendLine("    fun boxedDurationToSecondsNonNull(duration: Any): Double =")
                appendLine("        (duration as Duration).toDouble(DurationUnit.SECONDS)")
                appendLine()
                appendLine("    fun secondsToBoxedDuration(seconds: Double): Any =")
                appendLine("        seconds.seconds")
            }

            if (hasUuid) {
                sectionSeparator()
                appendLine("    @OptIn(ExperimentalUuidApi::class)")
                appendLine("    fun uuidToNSUUID(uuid: Uuid): NSUUID =")
                appendLine("        NSUUID(uUIDString = uuid.toString())")
                appendLine()
                appendLine("    @OptIn(ExperimentalUuidApi::class)")
                appendLine("    fun nsUUIDToUuid(uuid: NSUUID): Uuid =")
                appendLine("        Uuid.parse(uuid.UUIDString)")
                appendLine()
                appendLine("    @OptIn(ExperimentalUuidApi::class)")
                appendLine("    fun boxedUuidToNSUUID(value: Any?): NSUUID? =")
                appendLine("        (value as? Uuid)?.let { uuidToNSUUID(it) }")
            }

            if (hasByteArray) {
                sectionSeparator()
                appendLine("    @OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)")
                appendLine("    fun byteArrayToNSData(bytes: ByteArray): NSData {")
                appendLine("        if (bytes.isEmpty()) return NSData()")
                appendLine("        return bytes.usePinned { pinned ->")
                appendLine("            NSData.create(bytes = pinned.addressOf(0), length = bytes.size.convert())")
                appendLine("        }")
                appendLine("    }")
                appendLine()
                appendLine("    @OptIn(ExperimentalForeignApi::class)")
                appendLine("    fun nsDataToByteArray(data: NSData): ByteArray {")
                appendLine("        val size = data.length.toInt()")
                appendLine("        if (size == 0) return ByteArray(0)")
                appendLine("        val src = data.bytes ?: return ByteArray(0)")
                appendLine("        val result = ByteArray(size)")
                appendLine("        result.usePinned { pinned ->")
                appendLine("            memcpy(pinned.addressOf(0), src, data.length)")
                appendLine("        }")
                appendLine("        return result")
                appendLine("    }")
                appendLine()
                appendLine("    fun boxedByteArrayToNSData(value: Any?): NSData? =")
                appendLine("        (value as? ByteArray)?.let { byteArrayToNSData(it) }")
            }

            if (hasLocalDate) {
                sectionSeparator()
                appendLine("    @OptIn(ExperimentalForeignApi::class)")
                appendLine("    fun localDateToNSDateComponents(date: LocalDate): NSDateComponents =")
                appendLine("        NSDateComponents().apply {")
                appendLine("            year = date.year.convert()")
                appendLine("            month = (date.month.ordinal + 1).convert()")
                appendLine("            day = date.dayOfMonth.convert()")
                appendLine("        }")
                appendLine()
                appendLine("    fun nsDateComponentsToLocalDate(components: NSDateComponents): LocalDate =")
                appendLine("        LocalDate(")
                appendLine("            components.year.toInt(),")
                appendLine("            components.month.toInt(),")
                appendLine("            components.day.toInt(),")
                appendLine("        )")
                appendLine()
                appendLine("    fun boxedLocalDateToNSDateComponents(value: Any?): NSDateComponents? =")
                appendLine("        (value as? LocalDate)?.let { localDateToNSDateComponents(it) }")
            }

            if (hasLocalTime) {
                sectionSeparator()
                appendLine("    @OptIn(ExperimentalForeignApi::class)")
                appendLine("    fun localTimeToNSDateComponents(time: LocalTime): NSDateComponents =")
                appendLine("        NSDateComponents().apply {")
                appendLine("            hour = time.hour.convert()")
                appendLine("            minute = time.minute.convert()")
                appendLine("            second = time.second.convert()")
                appendLine("            nanosecond = time.nanosecond.convert()")
                appendLine("        }")
                appendLine()
                appendLine("    fun nsDateComponentsToLocalTime(components: NSDateComponents): LocalTime =")
                appendLine("        LocalTime(")
                appendLine("            if (components.hour == NSDateComponentUndefined) 0 else components.hour.toInt(),")
                appendLine("            if (components.minute == NSDateComponentUndefined) 0 else components.minute.toInt(),")
                appendLine("            if (components.second == NSDateComponentUndefined) 0 else components.second.toInt(),")
                appendLine("            if (components.nanosecond == NSDateComponentUndefined) 0 else components.nanosecond.toInt(),")
                appendLine("        )")
                appendLine()
                appendLine("    fun boxedLocalTimeToNSDateComponents(value: Any?): NSDateComponents? =")
                appendLine("        (value as? LocalTime)?.let { localTimeToNSDateComponents(it) }")
            }

            if (hasLocalDateTime) {
                sectionSeparator()
                appendLine("    @OptIn(ExperimentalForeignApi::class)")
                appendLine("    fun localDateTimeToNSDateComponents(dateTime: LocalDateTime): NSDateComponents =")
                appendLine("        NSDateComponents().apply {")
                appendLine("            year = dateTime.year.convert()")
                appendLine("            month = (dateTime.month.ordinal + 1).convert()")
                appendLine("            day = dateTime.dayOfMonth.convert()")
                appendLine("            hour = dateTime.hour.convert()")
                appendLine("            minute = dateTime.minute.convert()")
                appendLine("            second = dateTime.second.convert()")
                appendLine("            nanosecond = dateTime.nanosecond.convert()")
                appendLine("        }")
                appendLine()
                appendLine("    fun nsDateComponentsToLocalDateTime(components: NSDateComponents): LocalDateTime =")
                appendLine("        LocalDateTime(")
                appendLine("            components.year.toInt(),")
                appendLine("            components.month.toInt(),")
                appendLine("            components.day.toInt(),")
                appendLine("            if (components.hour == NSDateComponentUndefined) 0 else components.hour.toInt(),")
                appendLine("            if (components.minute == NSDateComponentUndefined) 0 else components.minute.toInt(),")
                appendLine("            if (components.second == NSDateComponentUndefined) 0 else components.second.toInt(),")
                appendLine("            if (components.nanosecond == NSDateComponentUndefined) 0 else components.nanosecond.toInt(),")
                appendLine("        )")
                appendLine()
                appendLine("    fun boxedLocalDateTimeToNSDateComponents(value: Any?): NSDateComponents? =")
                appendLine("        (value as? LocalDateTime)?.let { localDateTimeToNSDateComponents(it) }")
            }

            if (hasTimeZone) {
                sectionSeparator()
                appendLine("    fun timeZoneToNSTimeZone(timeZone: TimeZone): NSTimeZone =")
                appendLine("        NSTimeZone.timeZoneWithName(timeZone.id) ?: NSTimeZone.systemTimeZone")
                appendLine()
                appendLine("    fun nsTimeZoneToTimeZone(timeZone: NSTimeZone): TimeZone =")
                appendLine("        TimeZone.of(timeZone.name)")
                appendLine()
                appendLine("    fun boxedTimeZoneToNSTimeZone(value: Any?): NSTimeZone? =")
                appendLine("        (value as? TimeZone)?.let { timeZoneToNSTimeZone(it) }")
            }

            appendLine("}")
        }
    }
}
