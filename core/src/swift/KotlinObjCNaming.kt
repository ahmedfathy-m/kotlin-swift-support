package com.fathy.kotlinswiftsupport.swift

import com.fathy.kotlinswiftsupport.PlatformBitSize
import com.fathy.kotlinswiftsupport.model.BridgedValueClassSpec
import com.fathy.kotlinswiftsupport.model.KotlinTypeRef
import com.fathy.kotlinswiftsupport.model.isInterfaceMirrorKey

internal data class PrimitiveSpec(
    val swiftType: String,
    val objcRawType: String,
    val boxedClass: String,
    val boxInitLabel: String,
    val unboxAccessor: String,
    val needsWidthCast: Boolean,
)

internal object KotlinObjCNaming {

    /**
     * Kotlin/Native Obj-C exported Swift type name for a declaration with [enclosingNames] + [simpleName].
     *
     * Kotlin/Native emits `swift_name("Outer.Inner")` (dotted) when `Outer` is a non-generic class,
     * and flattens (`OuterInner`) when `Outer` is an interface (Obj-C protocol) or a generic class.
     */
    fun exportedTypeName(enclosingNames: List<String>, simpleName: String): String =
        (enclosingNames + simpleName).joinToString("")

    fun exportedSubtypeName(
        parentEnclosingNames: List<String>,
        parentSimpleName: String,
        parentIsNonGenericClass: Boolean,
        subtypeEnclosingNames: List<String>,
        subtypeSimpleName: String,
    ): String {
        val isDirectNestedInParent = subtypeEnclosingNames == parentEnclosingNames + parentSimpleName
        return if (isDirectNestedInParent && parentIsNonGenericClass) {
            val parentSwiftName = exportedTypeName(parentEnclosingNames, parentSimpleName)
            "$parentSwiftName.$subtypeSimpleName"
        } else {
            exportedTypeName(subtypeEnclosingNames, subtypeSimpleName)
        }
    }

    /**
     * Converts a Kotlin subtype simple name to lowerCamelCase for a Swift enum case, handling leading acronyms.
     * Examples:
     * - `Idle` -> `idle`
     * - `HTTP` -> `http`
     * - `SSLConfig` -> `sslConfig`
     * - `PostDetailRoute` -> `postDetailRoute`
     * - `Default` -> `` `default` ``
     */
    fun toSwiftCaseName(simpleName: String): String {
        if (simpleName.isEmpty()) return simpleName
        val lowered = lowerLeadingAcronym(simpleName)
        return escapeSwiftIdentifier(lowered)
    }

    /**
     * Converts a Kotlin `enum class` entry identifier to Swift `lowerCamelCase`.
     * Examples:
     * - `PENDING` -> `pending`
     * - `IN_PROGRESS` -> `inProgress`
     * - `HTTP_ERROR` -> `httpError`
     * - `VIP_A` -> `vipA`
     * - `V2_BETA` -> `v2Beta`
     * - `InProgress` -> `inProgress`
     * - `DEFAULT` -> `` `default` ``
     */
    fun toSwiftEnumCaseName(entryName: String): String {
        if (entryName.isEmpty()) return entryName
        val leadingUnderscores = entryName.takeWhile { it == '_' }
        val body = entryName.drop(leadingUnderscores.length)
        if (body.isEmpty()) return escapeSwiftIdentifier(entryName)

        val camel = if ('_' in body) {
            val parts = body.split('_').filter { it.isNotEmpty() }
            buildString {
                for ((index, part) in parts.withIndex()) {
                    val isAllCaps = part.none { it.isLowerCase() }
                    if (index == 0) {
                        append(if (isAllCaps) part.lowercase() else lowerLeadingAcronym(part))
                    } else {
                        val normalized = if (isAllCaps) part.lowercase() else part
                        append(normalized.replaceFirstChar { it.uppercaseChar() })
                    }
                }
            }
        } else {
            val isAllCaps = body.none { it.isLowerCase() }
            if (isAllCaps) body.lowercase() else lowerLeadingAcronym(body)
        }
        return escapeSwiftIdentifier("$leadingUnderscores$camel")
    }

    fun escapeSwiftIdentifier(name: String): String =
        if (name in SWIFT_KEYWORDS) "`$name`" else name

    /**
     * Objective-C property name of a Kotlin property (the name API Notes `Properties:` entries match).
     * Kotlin/Native appends `_` to `description` and `class` only.
     */
    fun objcPropertyName(kotlinPropertyName: String): String =
        if (kotlinPropertyName in OBJC_NSOBJECT_RESERVED_PROPERTIES) {
            "${kotlinPropertyName}_"
        } else {
            escapeSwiftIdentifier(kotlinPropertyName)
        }

    /**
     * Swift expression (after `instance.`) that reads a Kotlin property on the bridged Objective-C class.
     * Properties overriding an `NSObject` method (`zone`, `retainCount`, `isProxy`) import as methods (`zone()`).
     *
     * @throws IllegalStateException for property names Swift can't reach at all because `NSObject`'s own member
     *   wins (`self`, `retain`, `release`, `autorelease`, `init`, `copy`, `mutableCopy`, `dealloc`).
     */
    fun swiftPropertyAccess(kotlinPropertyName: String, ownerName: String): String {
        check(kotlinPropertyName !in OBJC_SWIFT_UNREACHABLE_PROPERTIES) {
            "kotlin-swift-support: property '$ownerName.$kotlinPropertyName' can't be read from Swift: " +
                "NSObject's '$kotlinPropertyName' shadows it. Rename the Kotlin property."
        }
        return if (kotlinPropertyName in OBJC_NSOBJECT_METHOD_PROPERTIES) {
            "$kotlinPropertyName()"
        } else {
            objcPropertyName(kotlinPropertyName)
        }
    }

    /**
     * Returns true when Kotlin/Native prepends `do` to [kotlinMethodName] in Objective-C to avoid
     * Clang ARC memory-management method families (`alloc`, `copy`, `mutableCopy`, `new`, `init`).
     */
    fun isArcReservedMethodName(kotlinMethodName: String): Boolean {
        val stripped = kotlinMethodName.trimStart('_')
        for (prefix in ARC_METHOD_FAMILY_PREFIXES) {
            if (stripped == prefix) return true
            if (stripped.startsWith(prefix) && stripped.length > prefix.length) {
                val next = stripped[prefix.length]
                if (!next.isLowerCase()) return true
            }
        }
        return false
    }

    /**
     * Objective-C / Swift method base name exported by Kotlin/Native (prepending `do` for ARC
     * method families, e.g. `initKoin` -> `doInitKoin`, `newAttempt` -> `doNewAttempt`).
     */
    fun objcMethodName(kotlinMethodName: String): String =
        if (isArcReservedMethodName(kotlinMethodName)) {
            "do${kotlinMethodName.replaceFirstChar { it.uppercaseChar() }}"
        } else {
            kotlinMethodName
        }

    fun swiftMethodCallName(kotlinMethodName: String): String =
        escapeSwiftIdentifier(objcMethodName(kotlinMethodName))

    fun objcSelector(kotlinMethodName: String, paramNames: List<String>): String {
        val base = objcMethodName(kotlinMethodName)
        if (paramNames.isEmpty()) return base
        val first = paramNames.first().replaceFirstChar { it.uppercaseChar() }
        val rest = paramNames.drop(1).joinToString("") { "$it:" }
        return "$base$first:$rest"
    }

    /**
     * Computes the Objective-C selector and completion-handler parameter label emitted by
     * Kotlin/Native for a `suspend` function.
     *
     * Examples:
     * - `suspend fun ping()` -> `("pingWithCompletionHandler:", "completionHandler")`
     * - `suspend fun initSession()` -> `("doInitSessionWithCompletionHandler:", "completionHandler")`
     * - `suspend fun fetch(id: Long)` -> `("fetchId:completionHandler:", "completionHandler")`
     * - `suspend fun send(completionHandler: String)` -> `("sendCompletionHandler:completionHandler_:", "completionHandler_")`
     */
    fun suspendObjcSelector(kotlinMethodName: String, paramNames: List<String>): Pair<String, String> {
        val base = objcMethodName(kotlinMethodName)
        var completionLabel = "completionHandler"
        while (completionLabel in paramNames) {
            completionLabel += "_"
        }
        val selector = if (paramNames.isEmpty()) {
            "${base}With${completionLabel.replaceFirstChar { it.uppercaseChar() }}:"
        } else {
            val first = paramNames.first().replaceFirstChar { it.uppercaseChar() }
            val rest = paramNames.drop(1).joinToString("") { "$it:" }
            "$base$first:$rest$completionLabel:"
        }
        return selector to completionLabel
    }

    /**
     * Computes the Objective-C selector emitted by Kotlin/Native for a non-`suspend` `@Throws` function.
     *
     * Examples:
     * - `@Throws(Ex::class) fun check()` -> `"checkAndReturnError:"`
     * - `@Throws(Ex::class) fun initSession()` -> `"doInitSessionAndReturnError:"`
     * - `@Throws(Ex::class) fun authorize(amount: Long)` -> `"authorizeAmount:error:"`
     * - `@Throws(Ex::class) fun handle(error: String)` -> `"handleError:error_:"`
     */
    fun throwsObjcSelector(kotlinMethodName: String, paramNames: List<String>): String {
        val base = objcMethodName(kotlinMethodName)
        if (paramNames.isEmpty()) {
            return "${base}AndReturnError:"
        }
        var errorLabel = "error"
        while (errorLabel in paramNames) {
            errorLabel += "_"
        }
        val first = paramNames.first().replaceFirstChar { it.uppercaseChar() }
        val rest = paramNames.drop(1).joinToString("") { "$it:" }
        return "$base$first:$rest$errorLabel:"
    }

    /**
     * Maps a Kotlin type reference to its Swift type as exposed by Kotlin/Native Objective-C interop,
     * optionally substituting hidden sealed types (and subtypes) with their generated Swift enums.
     *
     * @param typeRef Kotlin type reference (after subtype -> parent type parameter substitution).
     * @param parentTypeParamNames Type parameter names declared on the enclosing Swift enum (e.g. `{"T"}`).
     * @param interfaceNames Known Kotlin interfaces in the scanned codebase (exported as Swift protocols).
     * @param hiddenSealedEnumMap Map of Kotlin sealed type name (or subtype name) -> Swift enum name.
     * @param insideCollection Whether this type appears as a generic argument of `List`/`Set`/`Map`
     *   (where Kotlin primitives are boxed into `KotlinInt`, `KotlinBoolean`, etc.).
     * @param insideSwiftGeneric Whether this type appears as a generic argument of a Swift enum
     *   (where Kotlin `Unit` maps to `Void` and primitives stay Swift primitives rather than Obj-C boxes).
     */
    fun mapTypeToSwift(
        typeRef: KotlinTypeRef,
        parentTypeParamNames: Set<String>,
        interfaceNames: Set<String>,
        hiddenSealedEnumMap: Map<String, String> = emptyMap(),
        hiddenKotlinEnumMap: Map<String, String> = emptyMap(),
        insideCollection: Boolean = false,
        insideSwiftGeneric: Boolean = false,
        bitSize: PlatformBitSize = PlatformBitSize.BITS_64,
        unboxPrimitives: Boolean = true,
        foundationConfig: FoundationConfig = FoundationConfig.DEFAULT,
        renamedTypeMap: Map<String, String> = emptyMap(),
        valueClassMap: Map<String, BridgedValueClassSpec> = emptyMap(),
    ): String {
        if (typeRef.isStarProjection) return "Any"

        if (typeRef.isTypedFunctionType) {
            val params = typeRef.functionParamTypes.joinToString(", ") { param ->
                mapTypeToSwift(
                    typeRef = param,
                    parentTypeParamNames = parentTypeParamNames,
                    interfaceNames = interfaceNames,
                    hiddenSealedEnumMap = hiddenSealedEnumMap,
                    hiddenKotlinEnumMap = hiddenKotlinEnumMap,
                    insideCollection = false,
                    insideSwiftGeneric = false,
                    bitSize = bitSize,
                    unboxPrimitives = unboxPrimitives,
                    foundationConfig = foundationConfig,
                    renamedTypeMap = renamedTypeMap,
                    valueClassMap = valueClassMap,
                )
            }
            val ret = mapTypeToSwift(
                typeRef = typeRef.functionReturnType!!,
                parentTypeParamNames = parentTypeParamNames,
                interfaceNames = interfaceNames,
                hiddenSealedEnumMap = hiddenSealedEnumMap,
                hiddenKotlinEnumMap = hiddenKotlinEnumMap,
                insideCollection = false,
                insideSwiftGeneric = true,
                bitSize = bitSize,
                unboxPrimitives = unboxPrimitives,
                foundationConfig = foundationConfig,
                renamedTypeMap = renamedTypeMap,
                valueClassMap = valueClassMap,
            )
            val fnType = "($params) -> $ret"
            return if (typeRef.isNullable) "($fnType)?" else fnType
        }

        val baseName = typeRef.name
        val simpleName = baseName.substringAfterLast('.')

        // 1. Type parameter belonging to the enclosing generic Swift enum.
        if (baseName in parentTypeParamNames) {
            return if (typeRef.isNullable) "$baseName?" else baseName
        }

        // 2. Hidden sealed type (or sealed subtype) -> generated Swift enum.
        val hiddenEnumName = hiddenSealedEnumMap[baseName] ?: hiddenSealedEnumMap[simpleName]
        if (hiddenEnumName != null) {
            val withArgs = if (typeRef.typeArguments.isNotEmpty()) {
                val mappedArgs = typeRef.typeArguments.joinToString(", ") { arg ->
                    mapTypeToSwift(
                        typeRef = arg,
                        parentTypeParamNames = parentTypeParamNames,
                        interfaceNames = interfaceNames,
                        hiddenSealedEnumMap = hiddenSealedEnumMap,
                        hiddenKotlinEnumMap = hiddenKotlinEnumMap,
                        insideCollection = false,
                        insideSwiftGeneric = true,
                        bitSize = bitSize,
                        unboxPrimitives = unboxPrimitives,
                        foundationConfig = foundationConfig,
                        renamedTypeMap = renamedTypeMap,
                        valueClassMap = valueClassMap,
                    )
                }
                "$hiddenEnumName<$mappedArgs>"
            } else {
                hiddenEnumName
            }
            return if (typeRef.isNullable) "$withArgs?" else withArgs
        }

        // 2b. Hidden Kotlin enum class / `@SwiftStruct` / `@Observable` / mirrored interface.
        val hiddenKotlinEnumName = hiddenKotlinEnumMap[baseName] ?: hiddenKotlinEnumMap[simpleName]
        if (hiddenKotlinEnumName != null) {
            val isMirrorInterface = hiddenKotlinEnumMap.isInterfaceMirrorKey(baseName) ||
                hiddenKotlinEnumMap.isInterfaceMirrorKey(simpleName)
            val typeName = if (isMirrorInterface) "any $hiddenKotlinEnumName" else hiddenKotlinEnumName
            return when {
                !typeRef.isNullable -> typeName
                isMirrorInterface -> "($typeName)?"
                else -> "$typeName?"
            }
        }

        // 2c. Bridged Kotlin value class -> generated Swift RawRepresentable wrapper struct.
        val valueClassSpec = valueClassMap[baseName] ?: valueClassMap[simpleName]
        if (valueClassSpec != null) {
            return if (typeRef.isNullable) "${valueClassSpec.swiftName}?" else valueClassSpec.swiftName
        }

        // 3. Kotlin collections -> Swift bridged collections.
        when (simpleName) {
            "List", "MutableList" -> {
                val elem = typeRef.typeArguments.firstOrNull()
                    ?.let {
                        mapTypeToSwift(
                            typeRef = it,
                            parentTypeParamNames = parentTypeParamNames,
                            interfaceNames = interfaceNames,
                            hiddenSealedEnumMap = hiddenSealedEnumMap,
                            hiddenKotlinEnumMap = hiddenKotlinEnumMap,
                            insideCollection = true,
                            bitSize = bitSize,
                            unboxPrimitives = unboxPrimitives,
                            foundationConfig = foundationConfig,
                            renamedTypeMap = renamedTypeMap,
                            valueClassMap = valueClassMap,
                        )
                    }
                    ?: "Any"
                val arrayType = "[$elem]"
                return if (typeRef.isNullable) "$arrayType?" else arrayType
            }
            "Set", "MutableSet" -> {
                val elem = typeRef.typeArguments.firstOrNull()
                    ?.let {
                        mapTypeToSwift(
                            typeRef = it,
                            parentTypeParamNames = parentTypeParamNames,
                            interfaceNames = interfaceNames,
                            hiddenSealedEnumMap = hiddenSealedEnumMap,
                            hiddenKotlinEnumMap = hiddenKotlinEnumMap,
                            insideCollection = true,
                            bitSize = bitSize,
                            unboxPrimitives = unboxPrimitives,
                            foundationConfig = foundationConfig,
                            renamedTypeMap = renamedTypeMap,
                            valueClassMap = valueClassMap,
                        )
                    }
                    ?: "Any"
                val setType = "Set<$elem>"
                return if (typeRef.isNullable) "$setType?" else setType
            }
            "Map", "MutableMap" -> {
                val key = typeRef.typeArguments.getOrNull(0)
                    ?.let {
                        mapTypeToSwift(
                            typeRef = it,
                            parentTypeParamNames = parentTypeParamNames,
                            interfaceNames = interfaceNames,
                            hiddenSealedEnumMap = hiddenSealedEnumMap,
                            hiddenKotlinEnumMap = hiddenKotlinEnumMap,
                            insideCollection = true,
                            bitSize = bitSize,
                            unboxPrimitives = unboxPrimitives,
                            foundationConfig = foundationConfig,
                            renamedTypeMap = renamedTypeMap,
                            valueClassMap = valueClassMap,
                        )
                    }
                    ?: "AnyHashable"
                val value = typeRef.typeArguments.getOrNull(1)
                    ?.let {
                        mapTypeToSwift(
                            typeRef = it,
                            parentTypeParamNames = parentTypeParamNames,
                            interfaceNames = interfaceNames,
                            hiddenSealedEnumMap = hiddenSealedEnumMap,
                            hiddenKotlinEnumMap = hiddenKotlinEnumMap,
                            insideCollection = true,
                            bitSize = bitSize,
                            unboxPrimitives = unboxPrimitives,
                            foundationConfig = foundationConfig,
                            renamedTypeMap = renamedTypeMap,
                            valueClassMap = valueClassMap,
                        )
                    }
                    ?: "Any"
                val mapType = "[$key: $value]"
                return if (typeRef.isNullable) "$mapType?" else mapType
            }
        }

        // 4. Kotlin Unit inside a Swift generic enum (e.g. `LoadingState<Unit>` -> `LoadingState<Void>`).
        if (simpleName == "Unit" && insideSwiftGeneric) {
            return if (typeRef.isNullable) "Void?" else "Void"
        }

        // 5. Kotlin primitives (bit-size aware and unboxed when `unboxPrimitives` is true).
        primitiveSpec(simpleName, bitSize)?.let { spec ->
            if (unboxPrimitives) {
                return if (typeRef.isNullable) "${spec.swiftType}?" else spec.swiftType
            }
            return when {
                insideSwiftGeneric -> if (typeRef.isNullable) "${spec.objcRawType}?" else spec.objcRawType
                typeRef.isNullable -> "${spec.boxedClass}?"
                insideCollection -> spec.boxedClass
                else -> spec.objcRawType
            }
        }
        if (simpleName == "Char") {
            return if (typeRef.isNullable) "Any?" else "unichar"
        }

        // 5b. Foundation-bridged types (`Instant` -> `Date`, `Duration` -> `TimeInterval`, `Uuid` -> `UUID`, `ByteArray` -> `Data`, ...).
        FoundationBridge.specFor(typeRef, foundationConfig)?.let { spec ->
            return if (typeRef.isNullable) "${spec.swiftType}?" else spec.swiftType
        }

        // 6. Built-in Kotlin stdlib types.
        STDLIB_MAP[simpleName]?.let { mapped ->
            return if (typeRef.isNullable) "$mapped?" else mapped
        }

        // 7. User-defined Kotlin types (strip package prefix and dots for nested types like `com.ex.Outer.Inner` -> `OuterInner`).
        val typeSegments = baseName.split('.').dropWhile { it.isNotEmpty() && it.first().isLowerCase() }
        val rawExportedName = (typeSegments.ifEmpty { listOf(simpleName) }).joinToString("")
        val exportedName = renamedTypeMap[baseName]
            ?: renamedTypeMap[rawExportedName]
            ?: renamedTypeMap[simpleName]
            ?: rawExportedName
        val isInterface = baseName in interfaceNames ||
            simpleName in interfaceNames ||
            rawExportedName in interfaceNames

        if (isInterface) {
            // Objective-C protocols do not carry generic parameters in Swift.
            return if (typeRef.isNullable) "(any $exportedName)?" else "any $exportedName"
        }

        val withArgs = if (typeRef.typeArguments.isNotEmpty()) {
            val mappedArgs = typeRef.typeArguments.joinToString(", ") { arg ->
                mapTypeToSwift(
                    typeRef = arg,
                    parentTypeParamNames = parentTypeParamNames,
                    interfaceNames = interfaceNames,
                    hiddenSealedEnumMap = hiddenSealedEnumMap,
                    insideCollection = true,
                    bitSize = bitSize,
                    unboxPrimitives = false,
                    foundationConfig = FoundationConfig.DISABLED,
                    renamedTypeMap = renamedTypeMap,
                )
            }
            "$exportedName<$mappedArgs>"
        } else {
            exportedName
        }

        return if (typeRef.isNullable) "$withArgs?" else withArgs
    }

    fun primitiveSpec(simpleName: String, bitSize: PlatformBitSize): PrimitiveSpec? = when (simpleName) {
        "Boolean" -> PrimitiveSpec("Bool", "Bool", "KotlinBoolean", "bool", "boolValue", needsWidthCast = false)
        "Byte" -> PrimitiveSpec("Int8", "Int8", "KotlinByte", "char", "int8Value", needsWidthCast = false)
        "UByte" -> PrimitiveSpec("UInt8", "UInt8", "KotlinUByte", "unsignedChar", "uint8Value", needsWidthCast = false)
        "Short" -> PrimitiveSpec("Int16", "Int16", "KotlinShort", "short", "int16Value", needsWidthCast = false)
        "UShort" -> PrimitiveSpec("UInt16", "UInt16", "KotlinUShort", "unsignedShort", "uint16Value", needsWidthCast = false)
        "Int" -> when (bitSize) {
            PlatformBitSize.BITS_64 -> PrimitiveSpec("Int32", "Int32", "KotlinInt", "int", "int32Value", needsWidthCast = false)
            PlatformBitSize.BITS_32 -> PrimitiveSpec("Int", "Int32", "KotlinInt", "int", "int32Value", needsWidthCast = true)
        }
        "UInt" -> when (bitSize) {
            PlatformBitSize.BITS_64 -> PrimitiveSpec("UInt32", "UInt32", "KotlinUInt", "unsignedInt", "uint32Value", needsWidthCast = false)
            PlatformBitSize.BITS_32 -> PrimitiveSpec("UInt", "UInt32", "KotlinUInt", "unsignedInt", "uint32Value", needsWidthCast = true)
        }
        "Long" -> when (bitSize) {
            PlatformBitSize.BITS_64 -> PrimitiveSpec("Int", "Int64", "KotlinLong", "longLong", "int64Value", needsWidthCast = true)
            PlatformBitSize.BITS_32 -> PrimitiveSpec("Int64", "Int64", "KotlinLong", "longLong", "int64Value", needsWidthCast = false)
        }
        "ULong" -> when (bitSize) {
            PlatformBitSize.BITS_64 -> PrimitiveSpec("UInt", "UInt64", "KotlinULong", "unsignedLongLong", "uint64Value", needsWidthCast = true)
            PlatformBitSize.BITS_32 -> PrimitiveSpec("UInt64", "UInt64", "KotlinULong", "unsignedLongLong", "uint64Value", needsWidthCast = false)
        }
        "Float" -> PrimitiveSpec("Float", "Float", "KotlinFloat", "float", "floatValue", needsWidthCast = false)
        "Double" -> PrimitiveSpec("Double", "Double", "KotlinDouble", "double", "doubleValue", needsWidthCast = false)
        else -> null
    }

    /**
     * Returns true if [typeRef] directly or recursively contains any type parameter in [typeParamNames].
     */
    fun containsTypeParam(typeRef: KotlinTypeRef, typeParamNames: Set<String>): Boolean {
        if (typeParamNames.isEmpty()) return false
        if (typeRef.name in typeParamNames) return true
        return typeRef.typeArguments.any { containsTypeParam(it, typeParamNames) }
    }

    private fun lowerLeadingAcronym(name: String): String {
        if (!name[0].isUpperCase()) return name
        var upperRun = 0
        while (upperRun < name.length && name[upperRun].isUpperCase()) {
            upperRun++
        }
        return when {
            upperRun == 1 -> name[0].lowercaseChar() + name.substring(1)
            upperRun == name.length -> name.lowercase()
            else -> name.substring(0, upperRun - 1).lowercase() + name.substring(upperRun - 1)
        }
    }

    private val STDLIB_MAP = mapOf(
        "String" to "String",
        "CharSequence" to "String",
        "Unit" to "KotlinUnit",
        "Any" to "Any",
        "Throwable" to "KotlinThrowable",
        "Exception" to "KotlinThrowable",
        "RuntimeException" to "KotlinThrowable",
        "Error" to "KotlinThrowable",
        "ByteArray" to "KotlinByteArray",
        "ShortArray" to "KotlinShortArray",
        "IntArray" to "KotlinIntArray",
        "LongArray" to "KotlinLongArray",
        "FloatArray" to "KotlinFloatArray",
        "DoubleArray" to "KotlinDoubleArray",
        "BooleanArray" to "KotlinBooleanArray",
        "CharArray" to "KotlinCharArray",
        "UByteArray" to "KotlinUByteArray",
        "UShortArray" to "KotlinUShortArray",
        "UIntArray" to "KotlinUIntArray",
        "ULongArray" to "KotlinULongArray",
    )

    /**
     * Properties whose Objective-C and Swift name Kotlin/Native suffixes with `_` (verified with Kotlin 2.5.0).
     * Every other `NSObject` collision only renames the Objective-C getter (`getter=hash_`) and keeps its name;
     * see [OBJC_NSOBJECT_METHOD_PROPERTIES] and [OBJC_SWIFT_UNREACHABLE_PROPERTIES] for how Swift then sees it.
     */
    private val OBJC_NSOBJECT_RESERVED_PROPERTIES = setOf(
        "description",
        "class",
    )

    /** Properties Swift imports as methods because they override an `NSObject` method (verified with Kotlin 2.5.0). */
    private val OBJC_NSOBJECT_METHOD_PROPERTIES = setOf(
        "zone",
        "retainCount",
        "isProxy",
    )

    /** Properties Swift resolves to `NSObject`'s own member instead (verified with Kotlin 2.5.0). */
    private val OBJC_SWIFT_UNREACHABLE_PROPERTIES = setOf(
        "self",
        "retain",
        "release",
        "autorelease",
        "init",
        "copy",
        "mutableCopy",
        "dealloc",
    )

    private val ARC_METHOD_FAMILY_PREFIXES = listOf(
        "mutableCopy",
        "alloc",
        "copy",
        "init",
        "new",
    )

    private val SWIFT_KEYWORDS = setOf(
        "associatedtype", "class", "deinit", "enum", "extension", "fileprivate", "func",
        "import", "init", "inout", "internal", "let", "open", "operator", "private",
        "precedencegroup", "protocol", "public", "rethrows", "static", "struct", "subscript",
        "typealias", "var", "break", "case", "catch", "continue", "default", "defer", "do",
        "else", "fallthrough", "for", "guard", "if", "in", "repeat", "return", "switch",
        "throw", "where", "while", "Any", "as", "false", "is", "nil", "self", "Self",
        "super", "throws", "true", "try", "Type", "Protocol",
    )
}
