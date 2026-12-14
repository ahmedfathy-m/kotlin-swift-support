package com.fathy.kotlinswiftsupport.swift

import com.fathy.kotlinswiftsupport.PlatformBitSize
import com.fathy.kotlinswiftsupport.model.BridgedValueClassSpec
import com.fathy.kotlinswiftsupport.model.KotlinTypeRef
import com.fathy.kotlinswiftsupport.model.isSwiftStructKey
import com.fathy.kotlinswiftsupport.model.SealedHierarchy
import com.fathy.kotlinswiftsupport.model.SubtypeKind

/**
 * Translates Kotlin default parameter expressions into valid Swift default value expressions
 * for generated `convenience init(...)` and `func` wrappers.
 *
 * Returns `null` for complex/dynamic expressions that cannot be safely evaluated in Swift,
 * allowing callers to omit the Swift default on that parameter without breaking compilation.
 */
internal class SwiftDefaultValueTranslator(
    private val bitSize: PlatformBitSize,
    private val refinePrimitives: Boolean,
    private val hiddenSealedEnumMap: Map<String, String>,
    private val hiddenKotlinEnumMap: Map<String, String>,
    hierarchies: List<SealedHierarchy> = emptyList(),
    private val zeroArgConstructibleTypes: Set<String> = emptySet(),
    private val foundationConfig: FoundationConfig = FoundationConfig.DEFAULT,
    private val renamedTypeMap: Map<String, String> = emptyMap(),
    private val valueClassMap: Map<String, BridgedValueClassSpec> = emptyMap(),
) {
    /** Maps sealed object subtype names (simple, qualified, FQN) -> Swift case name (e.g. `Idle` -> `.idle`). */
    private val sealedObjectCases: Map<String, String> = buildMap {
        for (h in hierarchies) {
            for (sub in h.subtypes) {
                if (sub.kind == SubtypeKind.OBJECT || sub.kind == SubtypeKind.DATA_OBJECT) {
                    val caseExpr = ".${KotlinObjCNaming.toSwiftCaseName(sub.simpleName)}"
                    put(sub.simpleName, caseExpr)
                    put(sub.relativeQualifiedName, caseExpr)
                    put(sub.fqName, caseExpr)
                    put("${h.simpleName}.${sub.simpleName}", caseExpr)
                    put("${h.relativeQualifiedName}.${sub.simpleName}", caseExpr)
                }
            }
        }
    }

    fun translate(
        rawExpr: String?,
        typeRef: KotlinTypeRef,
        ownerSwiftName: String? = null,
        companionProperties: Map<String, KotlinTypeRef?> = emptyMap(),
    ): String? {
        val expr = rawExpr?.trim()?.takeIf { it.isNotEmpty() } ?: return null

        // 1. Null literal
        if (expr == "null") {
            return if (typeRef.isNullable) "nil" else null
        }

        // 2. Boolean literals
        if (expr == "true" || expr == "false") {
            return expr
        }

        // 3. Plain double-quoted string literal (no Kotlin `$` interpolation)
        if (expr.length >= 2 && expr.startsWith("\"") && expr.endsWith("\"") && !expr.startsWith("\"\"\"")) {
            val inner = expr.substring(1, expr.length - 1)
            if (!hasUnescapedDollar(inner)) {
                return expr
            }
            return null
        }

        // 4. Numeric literals (with optional leading +/- and Kotlin suffixes L, UL, U, f, F)
        translateNumericLiteral(expr)?.let { return it }

        val simple = typeRef.name.substringAfterLast('.')

        // 5. Empty collections
        when (expr) {
            "emptyList()", "listOf()", "mutableListOf()" -> return "[]"
            "emptySet()", "setOf()", "mutableSetOf()" -> return "[]"
            "emptyMap()", "mapOf()", "mutableMapOf()" -> return "[:]"
        }

        // 6. Populated `listOf(...)` / `setOf(...)`
        for (prefix in listOf("listOf(", "mutableListOf(", "setOf(", "mutableSetOf(")) {
            if (expr.startsWith(prefix) && expr.endsWith(")")) {
                val inner = expr.substring(prefix.length, expr.length - 1).trim()
                if (inner.isEmpty()) return "[]"
                val elemType = typeRef.typeArguments.firstOrNull() ?: return null
                val rawArgs = splitTopLevel(inner, ',')
                val translated = rawArgs.map { arg ->
                    translate(arg, elemType, ownerSwiftName, companionProperties) ?: return null
                }
                return "[${translated.joinToString(", ")}]"
            }
        }

        // 7. Populated `mapOf(k to v, ...)`
        for (prefix in listOf("mapOf(", "mutableMapOf(")) {
            if (expr.startsWith(prefix) && expr.endsWith(")")) {
                val inner = expr.substring(prefix.length, expr.length - 1).trim()
                if (inner.isEmpty()) return "[:]"
                val keyType = typeRef.typeArguments.getOrNull(0) ?: return null
                val valType = typeRef.typeArguments.getOrNull(1) ?: return null
                val entries = splitTopLevel(inner, ',')
                val translated = entries.map { entry ->
                    val parts = splitTopLevelInfixTo(entry) ?: return null
                    val k = translate(parts.first, keyType, ownerSwiftName, companionProperties) ?: return null
                    val v = translate(parts.second, valType, ownerSwiftName, companionProperties) ?: return null
                    "$k: $v"
                }
                return "[${translated.joinToString(", ")}]"
            }
        }

        // 7b. Foundation type default expressions (`Duration.ZERO`, `5.seconds`, `Uuid.NIL`, `ByteArray(0)`, `Instant.DISTANT_PAST`, `TimeZone.UTC`, ...).
        FoundationBridge.specFor(typeRef, foundationConfig)?.let { spec ->
            translateFoundationDefault(expr, spec.kind)?.let { return it }
        }

        // 7c. Bridged Kotlin value class constructor call (`EventID(42L)` / `MoneyEGP(amount = 0L)` -> `EventID(rawValue: 42)`).
        val vcSpec = valueClassMap[typeRef.name] ?: valueClassMap[simple]
        if (vcSpec != null) {
            val decl = vcSpec.decl
            val ctorNames = listOf(decl.simpleName, decl.relativeQualifiedName, decl.fqName).distinct()
            val rawInner = callArguments(expr, ctorNames)
            if (rawInner != null && rawInner.isNotEmpty()) {
                val strippedArg = rawInner
                    .removePrefix("${decl.propertyName} =")
                    .removePrefix("${decl.propertyName}=")
                    .trim()
                val translatedInner = translate(strippedArg, decl.underlyingType, ownerSwiftName, companionProperties)
                if (translatedInner != null) {
                    return "${vcSpec.swiftName}(rawValue: $translatedInner)"
                }
            }
        }

        // 8. Hidden Kotlin enum entry (`TicketCategory.GENERAL_ADMISSION` -> `.generalAdmission`)
        val isHiddenKotlinEnum = (hiddenKotlinEnumMap.containsKey(typeRef.name) || hiddenKotlinEnumMap.containsKey(simple)) &&
            !hiddenKotlinEnumMap.isSwiftStructKey(typeRef.name) && !hiddenKotlinEnumMap.isSwiftStructKey(simple)
        if (isHiddenKotlinEnum && '.' in expr && '(' !in expr) {
            val enumPrefix = expr.substringBeforeLast('.')
            val entryName = expr.substringAfterLast('.')
            if (enumPrefix == simple || enumPrefix == typeRef.name || enumPrefix.endsWith(".$simple")) {
                return ".${KotlinObjCNaming.toSwiftEnumCaseName(entryName)}"
            }
        }

        // 9. Hidden sealed object subtype (`LoadingState.Idle` -> `.idle`, `LaunchRoute` -> `.launchRoute`)
        val isHiddenSealed = hiddenSealedEnumMap.containsKey(typeRef.name) ||
            hiddenSealedEnumMap.containsKey(simple)
        if (isHiddenSealed && '(' !in expr) {
            sealedObjectCases[expr]?.let { return it }
            // Also check `Parent.Sub` when `expr` is qualified.
            val tailTwo = expr.split('.').takeLast(2).joinToString(".")
            sealedObjectCases[tailTwo]?.let { return it }
        }

        // 10. Public companion property on the enclosing class (`DEFAULT_TIERS` or `Companion.DEFAULT_TIERS`).
        if (ownerSwiftName != null && '(' !in expr) {
            val propName = when {
                expr in companionProperties -> expr
                expr.startsWith("Companion.") && expr.removePrefix("Companion.") in companionProperties ->
                    expr.removePrefix("Companion.")
                else -> null
            }
            if (propName != null) {
                val compType = companionProperties[propName] ?: typeRef
                val access = "$ownerSwiftName.companion.${KotlinObjCNaming.swiftPropertyAccess(propName, "$ownerSwiftName.Companion")}"
                return SwiftValueBridge.kotlinToSwiftExpr(
                    expr = access,
                    typeRef = compType,
                    bitSize = bitSize,
                    refinePrimitives = refinePrimitives,
                    hiddenEnumMap = hiddenSealedEnumMap,
                    hiddenKotlinEnumMap = hiddenKotlinEnumMap,
                    foundationConfig = foundationConfig,
                    valueClassMap = valueClassMap,
                )
            }
        }

        // 11. Zero-arg constructor call of a concrete Kotlin class (e.g. `TicketDraft()` -> `TicketDraft()`)
        if (expr.endsWith("()") && expr.dropLast(2).matches(Regex("[A-Z][A-Za-z0-9_.]*"))) {
            val ctorTarget = expr.dropLast(2)
            val segments = ctorTarget.split('.').dropWhile { it.isNotEmpty() && it.first().isLowerCase() }
            val rawCtor = segments.joinToString("")
            val swiftCtor = renamedTypeMap[ctorTarget] ?: renamedTypeMap[rawCtor] ?: rawCtor
            val targetSwiftSimple = renamedTypeMap[typeRef.name] ?: renamedTypeMap[simple] ?: simple
            if (swiftCtor.isNotEmpty() && swiftCtor == targetSwiftSimple && swiftCtor in zeroArgConstructibleTypes) {
                return "$swiftCtor()"
            }
        }

        return null
    }

    private fun translateFoundationDefault(expr: String, kind: FoundationTypeKind): String? = when (kind) {
        FoundationTypeKind.DURATION -> when (expr) {
            "Duration.ZERO", "kotlin.time.Duration.ZERO" -> "0.0"
            "Duration.INFINITE", "kotlin.time.Duration.INFINITE" -> "Double.infinity"
            else -> translateDurationUnitExpr(expr)
        }
        FoundationTypeKind.UUID -> when (expr) {
            "Uuid.NIL", "kotlin.uuid.Uuid.NIL" -> "UUID(uuidString: \"00000000-0000-0000-0000-000000000000\")!"
            else -> null
        }
        FoundationTypeKind.BYTE_ARRAY -> when (expr) {
            "ByteArray(0)", "byteArrayOf()" -> "Data()"
            else -> null
        }
        FoundationTypeKind.INSTANT -> when (expr) {
            "Instant.DISTANT_PAST", "kotlin.time.Instant.DISTANT_PAST", "kotlinx.datetime.Instant.DISTANT_PAST" ->
                "Date.distantPast"
            "Instant.DISTANT_FUTURE", "kotlin.time.Instant.DISTANT_FUTURE", "kotlinx.datetime.Instant.DISTANT_FUTURE" ->
                "Date.distantFuture"
            else -> translateInstantFactoryExpr(expr)
        }
        FoundationTypeKind.TIME_ZONE -> when (expr) {
            "TimeZone.UTC", "kotlinx.datetime.TimeZone.UTC" -> "TimeZone(identifier: \"UTC\")!"
            "TimeZone.currentSystemDefault()", "kotlinx.datetime.TimeZone.currentSystemDefault()" -> "TimeZone.current"
            else -> translateTimeZoneOfExpr(expr)
        }
        FoundationTypeKind.LOCAL_DATE ->
            translateDateComponentsConstructor(expr, "LocalDate", listOf("year", "month", "day"), requiredArgs = 3)
        FoundationTypeKind.LOCAL_TIME ->
            translateDateComponentsConstructor(expr, "LocalTime", listOf("hour", "minute", "second", "nanosecond"), requiredArgs = 2)
        FoundationTypeKind.LOCAL_DATE_TIME ->
            translateDateComponentsConstructor(
                expr,
                "LocalDateTime",
                listOf("year", "month", "day", "hour", "minute", "second", "nanosecond"),
                requiredArgs = 5,
            )
    }

    /** `TimeZone.of("Africa/Cairo")` (plain string literal) -> `TimeZone(identifier: "Africa/Cairo")!`. */
    private fun translateTimeZoneOfExpr(expr: String): String? {
        val inner = callArguments(expr, listOf("TimeZone.of", "kotlinx.datetime.TimeZone.of")) ?: return null
        if (inner.length < 2 || !inner.startsWith('"') || !inner.endsWith('"') || inner.startsWith("\"\"\"")) return null
        val literal = inner.substring(1, inner.length - 1)
        if ('"' in literal.replace("\\\"", "") || hasUnescapedDollar(literal)) return null
        return "TimeZone(identifier: \"$literal\")!"
    }

    /**
     * `LocalDate(2027, 1, 15)` / `LocalTime(23, 30)` / `LocalDateTime(2027, 1, 15, 20, 0)` with positional
     * integer literals -> `DateComponents(year: 2027, month: 1, day: 15)` etc. (the same fields the bridge fills).
     */
    private fun translateDateComponentsConstructor(
        expr: String,
        simpleName: String,
        labels: List<String>,
        requiredArgs: Int,
    ): String? {
        val inner = callArguments(expr, listOf(simpleName, "kotlinx.datetime.$simpleName")) ?: return null
        val args = splitTopLevel(inner, ',').map { it.trim() }.filter { it.isNotEmpty() }
        if (args.size < requiredArgs || args.size > labels.size) return null
        val values = args.map { arg ->
            val number = translateNumericLiteral(arg) ?: return null
            number.replace("_", "").toLongOrNull()?.toString() ?: return null
        }
        return values.zip(labels).joinToString(prefix = "DateComponents(", postfix = ")") { (value, label) -> "$label: $value" }
    }

    /** Returns the trimmed argument list of `name(...)` for any of [names], or null when [expr] isn't that call. */
    private fun callArguments(expr: String, names: List<String>): String? {
        for (name in names) {
            val prefix = "$name("
            if (expr.startsWith(prefix) && expr.endsWith(")")) {
                return expr.substring(prefix.length, expr.length - 1).trim()
            }
        }
        return null
    }

    private fun translateDurationUnitExpr(expr: String): String? {
        val dot = expr.lastIndexOf('.')
        if (dot <= 0) return null
        val numPart = translateNumericLiteral(expr.substring(0, dot).trim()) ?: return null
        val numVal = numPart.replace("_", "").toDoubleOrNull() ?: return null
        val unit = expr.substring(dot + 1).trim()
        val seconds = when (unit) {
            "seconds" -> numVal
            "minutes" -> numVal * 60.0
            "hours" -> numVal * 3600.0
            "days" -> numVal * 86400.0
            "milliseconds" -> numVal / 1000.0
            else -> return null
        }
        return seconds.toString()
    }

    private fun translateInstantFactoryExpr(expr: String): String? {
        val secPrefixes = listOf(
            "Instant.fromEpochSeconds(",
            "kotlin.time.Instant.fromEpochSeconds(",
            "kotlinx.datetime.Instant.fromEpochSeconds(",
        )
        for (prefix in secPrefixes) {
            if (expr.startsWith(prefix) && expr.endsWith(")")) {
                val inner = expr.substring(prefix.length, expr.length - 1).trim()
                val num = translateNumericLiteral(inner) ?: return null
                return "Date(timeIntervalSince1970: $num)"
            }
        }
        val msPrefixes = listOf(
            "Instant.fromEpochMilliseconds(",
            "kotlin.time.Instant.fromEpochMilliseconds(",
            "kotlinx.datetime.Instant.fromEpochMilliseconds(",
        )
        for (prefix in msPrefixes) {
            if (expr.startsWith(prefix) && expr.endsWith(")")) {
                val inner = expr.substring(prefix.length, expr.length - 1).trim()
                val num = translateNumericLiteral(inner)?.replace("_", "")?.toDoubleOrNull() ?: return null
                return "Date(timeIntervalSince1970: ${num / 1000.0})"
            }
        }
        return null
    }

    private fun hasUnescapedDollar(inner: String): Boolean {
        var i = 0
        while (i < inner.length) {
            val c = inner[i]
            if (c == '\\') {
                i += 2
                continue
            }
            if (c == '$') return true
            i++
        }
        return false
    }

    private fun translateNumericLiteral(expr: String): String? {
        val sign = when {
            expr.startsWith("-") -> "-"
            expr.startsWith("+") -> "+"
            else -> ""
        }
        val body = expr.drop(sign.length).trim()
        if (body.isEmpty() || !body[0].isDigit()) return null

        val lower = body.lowercase()
        val stripped = when {
            lower.endsWith("ul") || lower.endsWith("lu") -> body.dropLast(2)
            lower.endsWith("u") || lower.endsWith("l") -> body.dropLast(1)
            (lower.endsWith("f")) && !lower.startsWith("0x") -> body.dropLast(1)
            else -> body
        }
        if (stripped.isEmpty()) return null

        val validNumber = if (stripped.startsWith("0x", ignoreCase = true)) {
            stripped.drop(2).matches(Regex("[0-9A-Fa-f_]+"))
        } else if (stripped.startsWith("0b", ignoreCase = true)) {
            stripped.drop(2).matches(Regex("[01_]+"))
        } else {
            stripped.matches(Regex("[0-9][0-9_]*(\\.[0-9_]+)?([eE][+-]?[0-9_]+)?"))
        }
        return if (validNumber) "$sign$stripped" else null
    }

    private fun splitTopLevel(input: String, delimiter: Char): List<String> {
        val parts = mutableListOf<String>()
        val current = StringBuilder()
        var paren = 0
        var bracket = 0
        var angle = 0
        var inString = false
        var escaped = false

        for (ch in input) {
            if (inString) {
                current.append(ch)
                if (escaped) {
                    escaped = false
                } else if (ch == '\\') {
                    escaped = true
                } else if (ch == '"') {
                    inString = false
                }
                continue
            }
            when (ch) {
                '"' -> { inString = true; current.append(ch) }
                '(' -> { paren++; current.append(ch) }
                ')' -> { paren--; current.append(ch) }
                '[' -> { bracket++; current.append(ch) }
                ']' -> { bracket--; current.append(ch) }
                '<' -> { angle++; current.append(ch) }
                '>' -> { angle--; current.append(ch) }
                delimiter -> if (paren == 0 && bracket == 0 && angle == 0) {
                    val trimmed = current.toString().trim()
                    if (trimmed.isNotEmpty()) parts += trimmed
                    current.clear()
                } else {
                    current.append(ch)
                }
                else -> current.append(ch)
            }
        }
        val tail = current.toString().trim()
        if (tail.isNotEmpty()) parts += tail
        return parts
    }

    private fun splitTopLevelInfixTo(entry: String): Pair<String, String>? {
        var paren = 0
        var inString = false
        var escaped = false
        var i = 0
        while (i < entry.length) {
            val ch = entry[i]
            if (inString) {
                if (escaped) escaped = false
                else if (ch == '\\') escaped = true
                else if (ch == '"') inString = false
                i++
                continue
            }
            when (ch) {
                '"' -> inString = true
                '(' -> paren++
                ')' -> paren--
                else -> if (paren == 0 &&
                    entry.startsWith(" to ", startIndex = i)
                ) {
                    val left = entry.substring(0, i).trim()
                    val right = entry.substring(i + 4).trim()
                    if (left.isNotEmpty() && right.isNotEmpty()) return left to right
                }
            }
            i++
        }
        return null
    }
}
