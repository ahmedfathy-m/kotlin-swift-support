package com.fathy.kotlinswiftsupport.swift

import com.fathy.kotlinswiftsupport.PlatformBitSize
import com.fathy.kotlinswiftsupport.model.BridgedValueClassSpec
import com.fathy.kotlinswiftsupport.model.KotlinTypeRef
import com.fathy.kotlinswiftsupport.model.isInterfaceMirrorKey
import com.fathy.kotlinswiftsupport.model.observableDowncastHiddenType

/**
 * Shared Kotlin <-> Swift value conversion engine for hidden sealed enums, platform bit-size
 * integer conversions (`Int`/`Long`, `UInt`/`ULong`), nullable boxed primitives (`KotlinInt?`,
 * `KotlinLong?`, `KotlinDouble?`, ...), and collections containing them.
 */
internal object SwiftValueBridge {

    /**
     * Returns true if [typeRef] requires a Swift refinement wrapper solely for primitive/bit-size
     * conversion (e.g., `Long` on 64-bit, `Int` on 32-bit, any nullable primitive like `Int?` or
     * `Double?`, or a `List`/`Set`/`Map` containing primitives).
     */
    fun needsPrimitiveRefinement(
        typeRef: KotlinTypeRef,
        bitSize: PlatformBitSize,
        insideCollection: Boolean = false,
    ): Boolean {
        if (typeRef.isStarProjection) return false
        val simple = typeRef.name.substringAfterLast('.')

        KotlinObjCNaming.primitiveSpec(simple, bitSize)?.let { spec ->
            return typeRef.isNullable || insideCollection || spec.needsWidthCast
        }

        return when (simple) {
            "List", "MutableList", "Set", "MutableSet" -> {
                val elem = typeRef.typeArguments.firstOrNull() ?: return false
                needsPrimitiveRefinement(elem, bitSize, insideCollection = true)
            }
            "Map", "MutableMap" -> {
                val key = typeRef.typeArguments.getOrNull(0)
                val value = typeRef.typeArguments.getOrNull(1)
                (key != null && needsPrimitiveRefinement(key, bitSize, insideCollection = true)) ||
                    (value != null && needsPrimitiveRefinement(value, bitSize, insideCollection = true))
            }
            else -> false
        }
    }

    /**
     * Returns true if [typeRef] directly or inside a `List`/`Set`/`Map` contains a
     * Foundation-bridged type (`Instant`, `Duration`, `Uuid`, `ByteArray`, `LocalDate`, ...).
     */
    fun needsFoundationRefinement(
        typeRef: KotlinTypeRef,
        foundationConfig: FoundationConfig,
    ): Boolean {
        if (!foundationConfig.enabled || typeRef.isStarProjection) return false
        if (FoundationBridge.specFor(typeRef, foundationConfig) != null) return true

        val simple = typeRef.name.substringAfterLast('.')
        return when (simple) {
            "List", "MutableList", "Set", "MutableSet" -> {
                val elem = typeRef.typeArguments.firstOrNull() ?: return false
                needsFoundationRefinement(elem, foundationConfig)
            }
            "Map", "MutableMap" -> {
                val key = typeRef.typeArguments.getOrNull(0)
                val value = typeRef.typeArguments.getOrNull(1)
                (key != null && needsFoundationRefinement(key, foundationConfig)) ||
                    (value != null && needsFoundationRefinement(value, foundationConfig))
            }
            else -> false
        }
    }

    /**
     * Returns true if [typeRef] directly or inside a `List`/`Set`/`Map` contains a
     * bridged Kotlin `value class`.
     */
    fun needsValueClassRefinement(
        typeRef: KotlinTypeRef,
        valueClassMap: Map<String, BridgedValueClassSpec>,
    ): Boolean {
        if (valueClassMap.isEmpty() || typeRef.isStarProjection) return false
        val simple = typeRef.name.substringAfterLast('.')
        if (valueClassMap.containsKey(typeRef.name) || valueClassMap.containsKey(simple)) return true
        return when (simple) {
            "List", "MutableList", "Set", "MutableSet" -> {
                val elem = typeRef.typeArguments.firstOrNull() ?: return false
                needsValueClassRefinement(elem, valueClassMap)
            }
            "Map", "MutableMap" -> {
                val key = typeRef.typeArguments.getOrNull(0)
                val value = typeRef.typeArguments.getOrNull(1)
                (key != null && needsValueClassRefinement(key, valueClassMap)) ||
                    (value != null && needsValueClassRefinement(value, valueClassMap))
            }
            else -> false
        }
    }

    /**
     * Generates a Swift expression converting a raw Obj-C/Kotlin expression [expr] of Kotlin type
     * [typeRef] into its refined Swift representation.
     */
    fun kotlinToSwiftExpr(
        expr: String,
        typeRef: KotlinTypeRef,
        bitSize: PlatformBitSize,
        refinePrimitives: Boolean,
        hiddenEnumMap: Map<String, String>,
        hiddenKotlinEnumMap: Map<String, String> = emptyMap(),
        insideCollection: Boolean = false,
        foundationConfig: FoundationConfig = FoundationConfig.DEFAULT,
        valueClassMap: Map<String, BridgedValueClassSpec> = emptyMap(),
        ownerTypeParamNames: Set<String> = emptySet(),
    ): String {
        val simple = typeRef.name.substringAfterLast('.')

        // 0. Typed Kotlin function type `(P1, ...) -> R` (Obj-C block -> Swift closure).
        if (typeRef.isTypedFunctionType) {
            val paramTypes = typeRef.functionParamTypes
            val retType = typeRef.functionReturnType!!
            fun wrapBlock(blockExpr: String): String {
                val paramNames = paramTypes.indices.map { "_kssP$it" }
                val paramHeader = if (paramNames.isEmpty()) "" else "${paramNames.joinToString(", ")} in "
                val convertedArgs = paramTypes.mapIndexed { i, pType ->
                    swiftToKotlinExpr(
                        expr = paramNames[i],
                        typeRef = pType,
                        bitSize = bitSize,
                        refinePrimitives = refinePrimitives,
                        hiddenEnumMap = hiddenEnumMap,
                        hiddenKotlinEnumMap = hiddenKotlinEnumMap,
                        insideCollection = !pType.isNullable,
                        foundationConfig = foundationConfig,
                        valueClassMap = valueClassMap,
                        ownerTypeParamNames = ownerTypeParamNames,
                    )
                }.joinToString(", ")
                val call = "$blockExpr($convertedArgs)"
                val isVoidReturn = retType.name == "Unit" && !retType.isNullable
                val body = if (isVoidReturn) {
                    call
                } else {
                    kotlinToSwiftExpr(
                        expr = call,
                        typeRef = retType,
                        bitSize = bitSize,
                        refinePrimitives = refinePrimitives,
                        hiddenEnumMap = hiddenEnumMap,
                        hiddenKotlinEnumMap = hiddenKotlinEnumMap,
                        insideCollection = !retType.isNullable,
                        foundationConfig = foundationConfig,
                        valueClassMap = valueClassMap,
                        ownerTypeParamNames = ownerTypeParamNames,
                    )
                }
                return "{ $paramHeader$body }"
            }
            return if (typeRef.isNullable) {
                "$expr.map { _kssFn in ${wrapBlock("_kssFn")} }"
            } else {
                wrapBlock(expr)
            }
        }

        // 0b. Type containing an enclosing generic class's type parameter (erased to `Any?` across Obj-C).
        if (ownerTypeParamNames.isNotEmpty() && KotlinObjCNaming.containsTypeParam(typeRef, ownerTypeParamNames)) {
            return if (typeRef.isNullable) "_kotlinSwiftOptionalCast($expr)" else "_kotlinSwiftCast($expr)"
        }

        // 1. Hidden sealed type -> Swift enum.
        val enumName = hiddenEnumMap[typeRef.name] ?: hiddenEnumMap[simple]
        if (enumName != null) {
            return if (typeRef.isNullable) {
                "$expr.map($enumName._fromSealed)"
            } else {
                "$enumName._fromSealed($expr)"
            }
        }

        // 1b. Hidden Kotlin enum class / `@SwiftStruct` / `@Observable` / mirrored interface.
        val kotlinEnumName = hiddenKotlinEnumMap[typeRef.name] ?: hiddenKotlinEnumMap[simple]
        if (kotlinEnumName != null) {
            val isMirrorInterface = hiddenKotlinEnumMap.isInterfaceMirrorKey(typeRef.name) ||
                hiddenKotlinEnumMap.isInterfaceMirrorKey(simple)
            val fromFn = if (isMirrorInterface) {
                "${InterfaceDefaultsGenerator.bridgeEnumName(kotlinEnumName)}.fromKotlin"
            } else {
                "$kotlinEnumName._fromKotlin"
            }
            return if (typeRef.isNullable) {
                "$expr.map($fromFn)"
            } else {
                "$fromFn($expr)"
            }
        }

        // 1c. Bridged Kotlin value class -> Swift RawRepresentable struct.
        val vcSpec = valueClassMap[typeRef.name] ?: valueClassMap[simple]
        if (vcSpec != null) {
            val isDirectUnboxed = !insideCollection && !typeRef.isNullable && isUnboxedInObjC(vcSpec, valueClassMap)
            return when {
                typeRef.isNullable -> {
                    val unboxCall = "KotlinSwiftValueClassBridge.shared.unbox${vcSpec.bridgeId}(boxed: $expr)"
                    val rawSwiftOpt = kotlinToSwiftExpr(
                        expr = unboxCall,
                        typeRef = vcSpec.decl.underlyingType.copy(isNullable = true),
                        bitSize = bitSize,
                        refinePrimitives = refinePrimitives,
                        hiddenEnumMap = hiddenEnumMap,
                        hiddenKotlinEnumMap = hiddenKotlinEnumMap,
                        insideCollection = false,
                        foundationConfig = foundationConfig,
                        valueClassMap = valueClassMap,
                    )
                    val receiver = if ("?." in rawSwiftOpt) "($rawSwiftOpt)" else rawSwiftOpt
                    "$receiver.map(${vcSpec.swiftName}.init(rawValue:))"
                }
                !isDirectUnboxed -> {
                    val unboxCall = "KotlinSwiftValueClassBridge.shared.unbox${vcSpec.bridgeId}NonNull(boxed: $expr)"
                    val rawSwift = kotlinToSwiftExpr(
                        expr = unboxCall,
                        typeRef = vcSpec.decl.underlyingType,
                        bitSize = bitSize,
                        refinePrimitives = refinePrimitives,
                        hiddenEnumMap = hiddenEnumMap,
                        hiddenKotlinEnumMap = hiddenKotlinEnumMap,
                        insideCollection = false,
                        foundationConfig = foundationConfig,
                        valueClassMap = valueClassMap,
                    )
                    "${vcSpec.swiftName}(rawValue: $rawSwift)"
                }
                else -> {
                    val rawSwift = kotlinToSwiftExpr(
                        expr = expr,
                        typeRef = vcSpec.decl.underlyingType,
                        bitSize = bitSize,
                        refinePrimitives = refinePrimitives,
                        hiddenEnumMap = hiddenEnumMap,
                        hiddenKotlinEnumMap = hiddenKotlinEnumMap,
                        insideCollection = false,
                        foundationConfig = foundationConfig,
                        valueClassMap = valueClassMap,
                    )
                    "${vcSpec.swiftName}(rawValue: $rawSwift)"
                }
            }
        }

        // 2. Primitives (nullable boxed, collection boxed, or bit-size width cast).
        if (refinePrimitives) {
            KotlinObjCNaming.primitiveSpec(simple, bitSize)?.let { spec ->
                return when {
                    insideCollection && typeRef.isNullable -> {
                        if (spec.needsWidthCast) {
                            "($expr as? ${spec.boxedClass}).map { ${spec.swiftType}(\$0.${spec.unboxAccessor}) }"
                        } else {
                            "($expr as? ${spec.boxedClass})?.${spec.unboxAccessor}"
                        }
                    }
                    typeRef.isNullable -> {
                        if (spec.needsWidthCast) {
                            "$expr.map { ${spec.swiftType}(\$0.${spec.unboxAccessor}) }"
                        } else {
                            "$expr?.${spec.unboxAccessor}"
                        }
                    }
                    insideCollection -> {
                        if (spec.needsWidthCast) {
                            "${spec.swiftType}($expr.${spec.unboxAccessor})"
                        } else {
                            "$expr.${spec.unboxAccessor}"
                        }
                    }
                    spec.needsWidthCast -> "${spec.swiftType}($expr)"
                    else -> expr
                }
            }
        }

        // 2b. Foundation-bridged types (`Instant` -> `Date`, `Duration` -> `TimeInterval`, `Uuid` -> `UUID`, ...).
        FoundationBridge.specFor(typeRef, foundationConfig)?.let { spec ->
            return FoundationBridge.kotlinToSwiftExpr(
                expr = expr,
                typeRef = typeRef,
                spec = spec,
                insideCollection = insideCollection,
            )
        }

        // 3. Collections.
        when (simple) {
            "List", "MutableList" -> {
                val elem = typeRef.typeArguments.firstOrNull() ?: return expr
                val elemConv = kotlinToSwiftExpr(
                    expr = "\$0",
                    typeRef = elem,
                    bitSize = bitSize,
                    refinePrimitives = refinePrimitives,
                    hiddenEnumMap = hiddenEnumMap,
                    hiddenKotlinEnumMap = hiddenKotlinEnumMap,
                    insideCollection = true,
                    foundationConfig = foundationConfig,
                    valueClassMap = valueClassMap,
                )
                if (elemConv == "\$0") return expr
                return if (typeRef.isNullable) {
                    "$expr?.map { $elemConv }"
                } else {
                    "$expr.map { $elemConv }"
                }
            }
            "Set", "MutableSet" -> {
                val elem = typeRef.typeArguments.firstOrNull() ?: return expr
                val elemConv = kotlinToSwiftExpr(
                    expr = "\$0",
                    typeRef = elem,
                    bitSize = bitSize,
                    refinePrimitives = refinePrimitives,
                    hiddenEnumMap = hiddenEnumMap,
                    hiddenKotlinEnumMap = hiddenKotlinEnumMap,
                    insideCollection = true,
                    foundationConfig = foundationConfig,
                    valueClassMap = valueClassMap,
                )
                if (elemConv == "\$0") return expr
                return if (typeRef.isNullable) {
                    "$expr.map { Set(\$0.map { $elemConv }) }"
                } else {
                    "Set($expr.map { $elemConv })"
                }
            }
            "Map", "MutableMap" -> {
                val keyType = typeRef.typeArguments.getOrNull(0)
                val valType = typeRef.typeArguments.getOrNull(1)
                val keyConv = keyType?.let {
                    kotlinToSwiftExpr(
                        expr = "\$0.key",
                        typeRef = it,
                        bitSize = bitSize,
                        refinePrimitives = refinePrimitives,
                        hiddenEnumMap = hiddenEnumMap,
                        hiddenKotlinEnumMap = hiddenKotlinEnumMap,
                        insideCollection = true,
                        foundationConfig = foundationConfig,
                        valueClassMap = valueClassMap,
                    )
                } ?: "\$0.key"
                val valConvEntry = valType?.let {
                    kotlinToSwiftExpr(
                        expr = "\$0.value",
                        typeRef = it,
                        bitSize = bitSize,
                        refinePrimitives = refinePrimitives,
                        hiddenEnumMap = hiddenEnumMap,
                        hiddenKotlinEnumMap = hiddenKotlinEnumMap,
                        insideCollection = true,
                        foundationConfig = foundationConfig,
                        valueClassMap = valueClassMap,
                    )
                } ?: "\$0.value"

                if (keyConv == "\$0.key" && valConvEntry == "\$0.value") return expr
                if (keyConv == "\$0.key" && valType != null) {
                    val valConv = kotlinToSwiftExpr(
                        expr = "\$0",
                        typeRef = valType,
                        bitSize = bitSize,
                        refinePrimitives = refinePrimitives,
                        hiddenEnumMap = hiddenEnumMap,
                        hiddenKotlinEnumMap = hiddenKotlinEnumMap,
                        insideCollection = true,
                        foundationConfig = foundationConfig,
                        valueClassMap = valueClassMap,
                    )
                    return if (typeRef.isNullable) {
                        "$expr?.mapValues { $valConv }"
                    } else {
                        "$expr.mapValues { $valConv }"
                    }
                }
                return if (typeRef.isNullable) {
                    "$expr.map { Dictionary(uniqueKeysWithValues: \$0.map { ($keyConv, $valConvEntry) }) }"
                } else {
                    "Dictionary(uniqueKeysWithValues: $expr.map { ($keyConv, $valConvEntry) })"
                }
            }
        }

        return expr
    }

    /**
     * Generates a Swift expression converting a refined Swift expression [expr] into the raw
     * Obj-C/Kotlin representation expected by Kotlin type [typeRef].
     */
    fun swiftToKotlinExpr(
        expr: String,
        typeRef: KotlinTypeRef,
        bitSize: PlatformBitSize,
        refinePrimitives: Boolean,
        hiddenEnumMap: Map<String, String>,
        subtypeHiddenSwiftNames: Map<String, String> = emptyMap(),
        hiddenKotlinEnumMap: Map<String, String> = emptyMap(),
        insideCollection: Boolean = false,
        foundationConfig: FoundationConfig = FoundationConfig.DEFAULT,
        needsHashableKey: Boolean = false,
        valueClassMap: Map<String, BridgedValueClassSpec> = emptyMap(),
        ownerTypeParamNames: Set<String> = emptySet(),
    ): String {
        val simple = typeRef.name.substringAfterLast('.')

        // 0. Typed Kotlin function type `(P1, ...) -> R` (Swift closure -> Obj-C block).
        if (typeRef.isTypedFunctionType) {
            val paramTypes = typeRef.functionParamTypes
            val retType = typeRef.functionReturnType!!
            fun wrapClosure(fnExpr: String): String {
                val paramNames = paramTypes.indices.map { "_kssP$it" }
                val paramHeader = if (paramNames.isEmpty()) "" else "${paramNames.joinToString(", ")} in "
                val convertedArgs = paramTypes.mapIndexed { i, pType ->
                    kotlinToSwiftExpr(
                        expr = paramNames[i],
                        typeRef = pType,
                        bitSize = bitSize,
                        refinePrimitives = refinePrimitives,
                        hiddenEnumMap = hiddenEnumMap,
                        hiddenKotlinEnumMap = hiddenKotlinEnumMap,
                        insideCollection = !pType.isNullable,
                        foundationConfig = foundationConfig,
                        valueClassMap = valueClassMap,
                        ownerTypeParamNames = ownerTypeParamNames,
                    )
                }.joinToString(", ")
                val call = "$fnExpr($convertedArgs)"
                val isVoidReturn = retType.name == "Unit" && !retType.isNullable
                val body = if (isVoidReturn) {
                    call
                } else {
                    swiftToKotlinExpr(
                        expr = call,
                        typeRef = retType,
                        bitSize = bitSize,
                        refinePrimitives = refinePrimitives,
                        hiddenEnumMap = hiddenEnumMap,
                        subtypeHiddenSwiftNames = subtypeHiddenSwiftNames,
                        hiddenKotlinEnumMap = hiddenKotlinEnumMap,
                        insideCollection = !retType.isNullable,
                        foundationConfig = foundationConfig,
                        valueClassMap = valueClassMap,
                        ownerTypeParamNames = ownerTypeParamNames,
                    )
                }
                return "{ $paramHeader$body }"
            }
            return if (typeRef.isNullable) {
                "$expr.map { _kssFn in ${wrapClosure("_kssFn")} }"
            } else {
                wrapClosure(expr)
            }
        }

        // 0b. Type containing an enclosing generic class's type parameter (erased to `Any?` across Obj-C).
        if (ownerTypeParamNames.isNotEmpty() && KotlinObjCNaming.containsTypeParam(typeRef, ownerTypeParamNames)) {
            return "_kotlinSwiftToKotlin($expr)"
        }

        // 1. Concrete hidden sealed subtype parameter (e.g. `route: PostDetailRoute`).
        val subtypeHidden = subtypeHiddenSwiftNames[typeRef.name] ?: subtypeHiddenSwiftNames[simple]
        if (subtypeHidden != null) {
            return if (typeRef.isNullable) {
                "$expr.map { \$0.sealedValue as! $subtypeHidden }"
            } else {
                "$expr.sealedValue as! $subtypeHidden"
            }
        }

        // 2. Hidden sealed parent type.
        val enumName = hiddenEnumMap[typeRef.name] ?: hiddenEnumMap[simple]
        if (enumName != null) {
            return if (typeRef.isNullable) "$expr?.sealedValue" else "$expr.sealedValue"
        }

        // 2b. Hidden Kotlin enum class / `@SwiftStruct` / `@Observable` / mirrored interface.
        val kotlinEnumName = hiddenKotlinEnumMap[typeRef.name] ?: hiddenKotlinEnumMap[simple]
        if (kotlinEnumName != null) {
            val isMirrorInterface = hiddenKotlinEnumMap.isInterfaceMirrorKey(typeRef.name) ||
                hiddenKotlinEnumMap.isInterfaceMirrorKey(simple)
            if (isMirrorInterface) {
                val toFn = "${InterfaceDefaultsGenerator.bridgeEnumName(kotlinEnumName)}.toKotlin"
                return if (typeRef.isNullable) "$expr.map($toFn)" else "$toFn($expr)"
            }
            val downcastHidden = hiddenKotlinEnumMap.observableDowncastHiddenType(typeRef.name)
                ?: hiddenKotlinEnumMap.observableDowncastHiddenType(simple)
            if (downcastHidden != null) {
                return if (typeRef.isNullable) {
                    "$expr.map { \$0.kotlinValue as! $downcastHidden }"
                } else {
                    "($expr.kotlinValue as! $downcastHidden)"
                }
            }
            return if (typeRef.isNullable) "$expr?.kotlinValue" else "$expr.kotlinValue"
        }

        // 2c. Bridged Kotlin value class.
        // Kotlin/Native unboxes value classes in direct (non-generic) positions for both primitives
        // and references (nullable reference-backed value classes are also unboxed, while nullable
        // primitive-backed value classes and all generic/collection elements are boxed).
        val vcSpec = valueClassMap[typeRef.name] ?: valueClassMap[simple]
        if (vcSpec != null) {
            val isPrimitiveBacked = isUnboxedInObjC(vcSpec, valueClassMap)
            fun rawKotlinExpr(v: String): String = swiftToKotlinExpr(
                expr = "$v.rawValue",
                typeRef = vcSpec.decl.underlyingType,
                bitSize = bitSize,
                refinePrimitives = refinePrimitives,
                hiddenEnumMap = hiddenEnumMap,
                subtypeHiddenSwiftNames = subtypeHiddenSwiftNames,
                hiddenKotlinEnumMap = hiddenKotlinEnumMap,
                insideCollection = false,
                foundationConfig = foundationConfig,
                valueClassMap = valueClassMap,
            )
            fun boxExpr(v: String): String {
                val boxed = "KotlinSwiftValueClassBridge.shared.box${vcSpec.bridgeId}(raw: ${rawKotlinExpr(v)})"
                return if (needsHashableKey) "$boxed as! AnyHashable" else boxed
            }
            return when {
                insideCollection && typeRef.isNullable -> "$expr.map { ${boxExpr("\$0")} } ?? NSNull()"
                insideCollection -> boxExpr(expr)
                typeRef.isNullable && isPrimitiveBacked -> "$expr.map { ${boxExpr("\$0")} }"
                typeRef.isNullable -> "$expr.map { ${rawKotlinExpr("\$0")} }"
                else -> rawKotlinExpr(expr)
            }
        }

        // 3. Primitives.
        if (refinePrimitives) {
            KotlinObjCNaming.primitiveSpec(simple, bitSize)?.let { spec ->
                fun boxExpr(v: String): String = if (spec.needsWidthCast) {
                    "${spec.boxedClass}(${spec.boxInitLabel}: ${spec.objcRawType}($v))"
                } else {
                    "${spec.boxedClass}(${spec.boxInitLabel}: $v)"
                }

                return when {
                    insideCollection && typeRef.isNullable -> {
                        "$expr.map { ${boxExpr("\$0")} } ?? NSNull()"
                    }
                    typeRef.isNullable -> {
                        "$expr.map { ${boxExpr("\$0")} }"
                    }
                    insideCollection -> boxExpr(expr)
                    spec.needsWidthCast -> "${spec.objcRawType}($expr)"
                    else -> expr
                }
            }
        }

        // 3b. Foundation-bridged types.
        FoundationBridge.specFor(typeRef, foundationConfig)?.let { spec ->
            return FoundationBridge.swiftToKotlinExpr(
                expr = expr,
                typeRef = typeRef,
                spec = spec,
                insideCollection = insideCollection,
                needsHashableKey = needsHashableKey,
            )
        }

        // 4. Collections.
        when (simple) {
            "List", "MutableList" -> {
                val elem = typeRef.typeArguments.firstOrNull() ?: return expr
                val elemConv = swiftToKotlinExpr(
                    expr = "\$0",
                    typeRef = elem,
                    bitSize = bitSize,
                    refinePrimitives = refinePrimitives,
                    hiddenEnumMap = hiddenEnumMap,
                    subtypeHiddenSwiftNames = subtypeHiddenSwiftNames,
                    hiddenKotlinEnumMap = hiddenKotlinEnumMap,
                    insideCollection = true,
                    foundationConfig = foundationConfig,
                    valueClassMap = valueClassMap,
                )
                if (elemConv == "\$0") return expr
                return if (typeRef.isNullable) {
                    "$expr?.map { $elemConv }"
                } else {
                    "$expr.map { $elemConv }"
                }
            }
            "Set", "MutableSet" -> {
                val elem = typeRef.typeArguments.firstOrNull() ?: return expr
                val elemConv = swiftToKotlinExpr(
                    expr = "\$0",
                    typeRef = elem,
                    bitSize = bitSize,
                    refinePrimitives = refinePrimitives,
                    hiddenEnumMap = hiddenEnumMap,
                    subtypeHiddenSwiftNames = subtypeHiddenSwiftNames,
                    hiddenKotlinEnumMap = hiddenKotlinEnumMap,
                    insideCollection = true,
                    foundationConfig = foundationConfig,
                    needsHashableKey = true,
                    valueClassMap = valueClassMap,
                )
                if (elemConv == "\$0") return expr
                return if (typeRef.isNullable) {
                    "$expr.map { Set(\$0.map { $elemConv }) }"
                } else {
                    "Set($expr.map { $elemConv })"
                }
            }
            "Map", "MutableMap" -> {
                val keyType = typeRef.typeArguments.getOrNull(0)
                val valType = typeRef.typeArguments.getOrNull(1)
                val keyConv = keyType?.let {
                    swiftToKotlinExpr(
                        expr = "\$0.key",
                        typeRef = it,
                        bitSize = bitSize,
                        refinePrimitives = refinePrimitives,
                        hiddenEnumMap = hiddenEnumMap,
                        subtypeHiddenSwiftNames = subtypeHiddenSwiftNames,
                        hiddenKotlinEnumMap = hiddenKotlinEnumMap,
                        insideCollection = true,
                        foundationConfig = foundationConfig,
                        needsHashableKey = true,
                        valueClassMap = valueClassMap,
                    )
                } ?: "\$0.key"
                val valConvEntry = valType?.let {
                    swiftToKotlinExpr(
                        expr = "\$0.value",
                        typeRef = it,
                        bitSize = bitSize,
                        refinePrimitives = refinePrimitives,
                        hiddenEnumMap = hiddenEnumMap,
                        subtypeHiddenSwiftNames = subtypeHiddenSwiftNames,
                        hiddenKotlinEnumMap = hiddenKotlinEnumMap,
                        insideCollection = true,
                        foundationConfig = foundationConfig,
                        valueClassMap = valueClassMap,
                    )
                } ?: "\$0.value"

                if (keyConv == "\$0.key" && valConvEntry == "\$0.value") return expr
                if (keyConv == "\$0.key" && valType != null) {
                    val valConv = swiftToKotlinExpr(
                        expr = "\$0",
                        typeRef = valType,
                        bitSize = bitSize,
                        refinePrimitives = refinePrimitives,
                        hiddenEnumMap = hiddenEnumMap,
                        subtypeHiddenSwiftNames = subtypeHiddenSwiftNames,
                        hiddenKotlinEnumMap = hiddenKotlinEnumMap,
                        insideCollection = true,
                        foundationConfig = foundationConfig,
                        valueClassMap = valueClassMap,
                    )
                    return if (typeRef.isNullable) {
                        "$expr?.mapValues { $valConv }"
                    } else {
                        "$expr.mapValues { $valConv }"
                    }
                }
                return if (typeRef.isNullable) {
                    "$expr.map { Dictionary(uniqueKeysWithValues: \$0.map { ($keyConv, $valConvEntry) }) }"
                } else {
                    "Dictionary(uniqueKeysWithValues: $expr.map { ($keyConv, $valConvEntry) })"
                }
            }
        }

        return expr
    }

    /**
     * Kotlin/Native Objective-C export unboxes non-null Kotlin `value class`es ONLY when their
     * underlying type is a Kotlin primitive (`Boolean`, `Byte`, `Short`, `Int`, `Long`, `Float`,
     * `Double`, `UByte`, `UShort`, `UInt`, `ULong`, `Char`). Reference-backed value classes
     * (such as `String` or `Uuid`) are always exported as `id` (`Any`) in Objective-C.
     */
    internal fun isUnboxedInObjC(
        spec: BridgedValueClassSpec,
        valueClassMap: Map<String, BridgedValueClassSpec>,
        visited: Set<String> = emptySet(),
    ): Boolean {
        if (spec.decl.fqName in visited) return false
        val underlying = spec.decl.underlyingType
        if (underlying.isNullable) return false
        val simple = underlying.name.substringAfterLast('.')
        if (simple in OBJC_UNBOXED_VALUE_CLASS_PRIMITIVES) return true
        val nested = valueClassMap[underlying.name] ?: valueClassMap[simple]
        return nested != null && isUnboxedInObjC(nested, valueClassMap, visited + spec.decl.fqName)
    }

    private val OBJC_UNBOXED_VALUE_CLASS_PRIMITIVES = setOf(
        "Boolean", "Byte", "Short", "Int", "Long", "Float", "Double",
        "UByte", "UShort", "UInt", "ULong", "Char",
    )
}
