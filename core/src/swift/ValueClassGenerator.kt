package com.fathy.kotlinswiftsupport.swift

import com.fathy.kotlinswiftsupport.PlatformBitSize
import com.fathy.kotlinswiftsupport.model.BridgedValueClassSpec
import com.fathy.kotlinswiftsupport.model.KDocIndex
import com.fathy.kotlinswiftsupport.model.KotlinTypeRef
import com.fathy.kotlinswiftsupport.model.KotlinValueClassDecl
import com.fathy.kotlinswiftsupport.model.ParsedSwiftFunctionName
import com.fathy.kotlinswiftsupport.model.SealedHierarchy
import com.fathy.kotlinswiftsupport.model.ValueClassFunction
import com.fathy.kotlinswiftsupport.model.ValueClassProperty
import com.fathy.kotlinswiftsupport.swift.DocCFormatter.appendDocComment

internal data class GeneratedValueClassArtifacts(
    val swiftFile: GeneratedSwiftFile?,
    val kotlinBridgeFileName: String,
    val kotlinBridgeContent: String?,
)

internal class ValueClassGenerator(
    private val bitSize: PlatformBitSize = PlatformBitSize.BITS_64,
    private val refinePrimitives: Boolean = true,
    private val generateDefaultArgs: Boolean = true,
    private val foundationConfig: FoundationConfig = FoundationConfig.DEFAULT,
) {

    /**
     * Builds the lookup map (by FQN, relative qualified name, flat exported name, and unambiguous
     * simple name) from Kotlin `value class` declarations to their [BridgedValueClassSpec]s.
     */
    fun buildValueClassMap(
        decls: List<KotlinValueClassDecl>,
        customTypeNames: Map<String, String> = emptyMap(),
    ): Map<String, BridgedValueClassSpec> {
        if (decls.isEmpty()) return emptyMap()
        val simpleCounts = decls.groupingBy { it.simpleName }.eachCount()
        val bridgeIdCounts = mutableMapOf<String, Int>()
        val map = linkedMapOf<String, BridgedValueClassSpec>()

        for (decl in decls) {
            val exported = KotlinObjCNaming.exportedTypeName(decl.enclosingNames, decl.simpleName)
            val swiftName = customTypeNames[decl.fqName] ?: exported
            val baseBridgeId = exported.replace(Regex("[^A-Za-z0-9_]"), "_")
            val count = bridgeIdCounts.merge(baseBridgeId, 1, Int::plus)!!
            val bridgeId = if (count == 1) baseBridgeId else "${baseBridgeId}_$count"
            val spec = BridgedValueClassSpec(
                decl = decl,
                swiftName = swiftName,
                bridgeId = bridgeId,
            )
            map[decl.fqName] = spec
            map[decl.relativeQualifiedName] = spec
            map[exported] = spec
            if (simpleCounts[decl.simpleName] == 1) {
                map[decl.simpleName] = spec
            }
        }
        return map
    }

    fun generate(
        specs: List<BridgedValueClassSpec>,
        hierarchies: List<SealedHierarchy>,
        interfaceNames: Set<String>,
        hiddenSealedEnumMap: Map<String, String>,
        hiddenKotlinEnumMap: Map<String, String>,
        valueClassMap: Map<String, BridgedValueClassSpec>,
        subtypeHiddenSwiftNames: Map<String, String>,
        renamedTypeMap: Map<String, String> = emptyMap(),
        memberPropertyRenames: Map<Pair<String, String>, String> = emptyMap(),
        memberFunctionRenames: Map<Pair<String, String>, ParsedSwiftFunctionName> = emptyMap(),
        usedFoundationTypes: MutableSet<FoundationTypeKind>? = null,
        useKotlinxDatetimeInstant: Boolean = false,
        kdoc: KDocIndex = KDocIndex.EMPTY,
    ): GeneratedValueClassArtifacts {
        if (specs.isEmpty()) {
            return GeneratedValueClassArtifacts(
                swiftFile = null,
                kotlinBridgeFileName = KOTLIN_BRIDGE_FILE_NAME,
                kotlinBridgeContent = null,
            )
        }

        val defaultTranslator = SwiftDefaultValueTranslator(
            bitSize = bitSize,
            refinePrimitives = refinePrimitives,
            hiddenSealedEnumMap = hiddenSealedEnumMap,
            hiddenKotlinEnumMap = hiddenKotlinEnumMap,
            hierarchies = hierarchies,
            foundationConfig = foundationConfig,
            renamedTypeMap = renamedTypeMap,
            valueClassMap = valueClassMap,
        )

        val swiftContent = renderSwiftFile(
            specs = specs,
            interfaceNames = interfaceNames,
            hiddenSealedEnumMap = hiddenSealedEnumMap,
            hiddenKotlinEnumMap = hiddenKotlinEnumMap,
            valueClassMap = valueClassMap,
            subtypeHiddenSwiftNames = subtypeHiddenSwiftNames,
            renamedTypeMap = renamedTypeMap,
            memberPropertyRenames = memberPropertyRenames,
            memberFunctionRenames = memberFunctionRenames,
            defaultTranslator = defaultTranslator,
            usedFoundationTypes = usedFoundationTypes,
            kdoc = kdoc,
        )

        val kotlinBridgeContent = renderKotlinBridge(
            specs = specs,
            useKotlinxDatetimeInstant = useKotlinxDatetimeInstant,
        )

        return GeneratedValueClassArtifacts(
            swiftFile = GeneratedSwiftFile(fileName = SWIFT_FILE_NAME, content = swiftContent),
            kotlinBridgeFileName = KOTLIN_BRIDGE_FILE_NAME,
            kotlinBridgeContent = kotlinBridgeContent,
        )
    }

    private fun renderSwiftFile(
        specs: List<BridgedValueClassSpec>,
        interfaceNames: Set<String>,
        hiddenSealedEnumMap: Map<String, String>,
        hiddenKotlinEnumMap: Map<String, String>,
        valueClassMap: Map<String, BridgedValueClassSpec>,
        subtypeHiddenSwiftNames: Map<String, String>,
        renamedTypeMap: Map<String, String>,
        memberPropertyRenames: Map<Pair<String, String>, String>,
        memberFunctionRenames: Map<Pair<String, String>, ParsedSwiftFunctionName>,
        defaultTranslator: SwiftDefaultValueTranslator,
        usedFoundationTypes: MutableSet<FoundationTypeKind>?,
        kdoc: KDocIndex,
    ): String = buildString {
        appendLine("// Generated by kotlin-swift-support. Do not edit manually.")
        appendLine("import Foundation")

        for (spec in specs) {
            val decl = spec.decl
            if (usedFoundationTypes != null) {
                FoundationBridge.collectUsedTypes(decl.underlyingType, foundationConfig, usedFoundationTypes)
            }
            val rawSwiftType = KotlinObjCNaming.mapTypeToSwift(
                typeRef = decl.underlyingType,
                parentTypeParamNames = emptySet(),
                interfaceNames = interfaceNames,
                hiddenSealedEnumMap = hiddenSealedEnumMap,
                hiddenKotlinEnumMap = hiddenKotlinEnumMap,
                bitSize = bitSize,
                unboxPrimitives = refinePrimitives,
                foundationConfig = foundationConfig,
                renamedTypeMap = renamedTypeMap,
                valueClassMap = valueClassMap,
            )
            val underlyingPropSwiftName = memberPropertyRenames[decl.fqName to decl.propertyName] ?: decl.propertyName
            val hasCustomDescription = underlyingPropSwiftName == "description" ||
                decl.bodyProperties.any { (memberPropertyRenames[decl.fqName to it.name] ?: it.name) == "description" }
            val bridgePrefix = bridgeMethodPrefix(spec.bridgeId)
            val receiverArgExpr = SwiftValueBridge.swiftToKotlinExpr(
                expr = "rawValue",
                typeRef = decl.underlyingType,
                bitSize = bitSize,
                refinePrimitives = refinePrimitives,
                hiddenEnumMap = hiddenSealedEnumMap,
                subtypeHiddenSwiftNames = subtypeHiddenSwiftNames,
                hiddenKotlinEnumMap = hiddenKotlinEnumMap,
                foundationConfig = foundationConfig,
                valueClassMap = valueClassMap,
            )

            appendLine()
            appendLine("// MARK: - ${spec.swiftName}")
            appendLine()
            appendDocComment(kdoc.typeDoc(decl.fqName), includeParams = false, includeReturns = false)
            appendLine("public struct ${spec.swiftName}: RawRepresentable, Hashable, Sendable, CustomStringConvertible {")
            appendLine("    public let rawValue: $rawSwiftType")
            appendLine()
            appendLine("    public init(rawValue: $rawSwiftType) {")
            appendLine("        self.rawValue = rawValue")
            appendLine("    }")
            appendLine()
            appendLine("    public init(_ rawValue: $rawSwiftType) {")
            appendLine("        self.rawValue = rawValue")
            appendLine("    }")

            if (underlyingPropSwiftName != "rawValue") {
                val escapedProp = KotlinObjCNaming.escapeSwiftIdentifier(underlyingPropSwiftName)
                appendLine()
                appendDocComment(kdoc.propertyDoc(decl.fqName, decl.propertyName), indent = "    ", includeParams = false, includeReturns = false)
                appendLine("    public var $escapedProp: $rawSwiftType { rawValue }")
            }

            if (!hasCustomDescription) {
                val descExpr = if (rawSwiftType == "String") "rawValue" else "\"\\(rawValue)\""
                appendLine()
                appendLine("    public var description: String { $descExpr }")
            }

            for (prop in decl.bodyProperties) {
                appendLine()
                appendForwardedProperty(
                    decl = decl,
                    prop = prop,
                    bridgePrefix = bridgePrefix,
                    receiverArgExpr = receiverArgExpr,
                    interfaceNames = interfaceNames,
                    hiddenSealedEnumMap = hiddenSealedEnumMap,
                    hiddenKotlinEnumMap = hiddenKotlinEnumMap,
                    valueClassMap = valueClassMap,
                    renamedTypeMap = renamedTypeMap,
                    memberPropertyRenames = memberPropertyRenames,
                    usedFoundationTypes = usedFoundationTypes,
                    kdoc = kdoc,
                )
            }

            for (fn in decl.functions) {
                appendLine()
                appendForwardedFunction(
                    decl = decl,
                    fn = fn,
                    bridgePrefix = bridgePrefix,
                    receiverArgExpr = receiverArgExpr,
                    interfaceNames = interfaceNames,
                    hiddenSealedEnumMap = hiddenSealedEnumMap,
                    hiddenKotlinEnumMap = hiddenKotlinEnumMap,
                    valueClassMap = valueClassMap,
                    subtypeHiddenSwiftNames = subtypeHiddenSwiftNames,
                    renamedTypeMap = renamedTypeMap,
                    memberFunctionRenames = memberFunctionRenames,
                    defaultTranslator = defaultTranslator,
                    usedFoundationTypes = usedFoundationTypes,
                    kdoc = kdoc,
                )
            }

            appendLine("}")
        }
    }

    private fun StringBuilder.appendForwardedProperty(
        decl: KotlinValueClassDecl,
        prop: ValueClassProperty,
        bridgePrefix: String,
        receiverArgExpr: String,
        interfaceNames: Set<String>,
        hiddenSealedEnumMap: Map<String, String>,
        hiddenKotlinEnumMap: Map<String, String>,
        valueClassMap: Map<String, BridgedValueClassSpec>,
        renamedTypeMap: Map<String, String>,
        memberPropertyRenames: Map<Pair<String, String>, String>,
        usedFoundationTypes: MutableSet<FoundationTypeKind>?,
        kdoc: KDocIndex,
    ) {
        if (usedFoundationTypes != null) {
            FoundationBridge.collectUsedTypes(prop.type, foundationConfig, usedFoundationTypes)
        }
        val swiftPropName = KotlinObjCNaming.escapeSwiftIdentifier(
            memberPropertyRenames[decl.fqName to prop.name] ?: prop.name,
        )
        val swiftType = KotlinObjCNaming.mapTypeToSwift(
            typeRef = prop.type,
            parentTypeParamNames = emptySet(),
            interfaceNames = interfaceNames,
            hiddenSealedEnumMap = hiddenSealedEnumMap,
            hiddenKotlinEnumMap = hiddenKotlinEnumMap,
            bitSize = bitSize,
            unboxPrimitives = refinePrimitives,
            foundationConfig = foundationConfig,
            renamedTypeMap = renamedTypeMap,
            valueClassMap = valueClassMap,
        )
        val rawCall = "KotlinSwiftValueClassBridge.shared.${bridgePrefix}_${prop.name}(vcReceiver_: $receiverArgExpr)"
        val converted = SwiftValueBridge.kotlinToSwiftExpr(
            expr = rawCall,
            typeRef = prop.type,
            bitSize = bitSize,
            refinePrimitives = refinePrimitives,
            hiddenEnumMap = hiddenSealedEnumMap,
            hiddenKotlinEnumMap = hiddenKotlinEnumMap,
            foundationConfig = foundationConfig,
            valueClassMap = valueClassMap,
        )
        appendDocComment(kdoc.propertyDoc(decl.fqName, prop.name), indent = "    ", includeParams = false, includeReturns = false)
        appendLine("    public var $swiftPropName: $swiftType {")
        appendLine("        $converted")
        appendLine("    }")
    }

    private fun StringBuilder.appendForwardedFunction(
        decl: KotlinValueClassDecl,
        fn: ValueClassFunction,
        bridgePrefix: String,
        receiverArgExpr: String,
        interfaceNames: Set<String>,
        hiddenSealedEnumMap: Map<String, String>,
        hiddenKotlinEnumMap: Map<String, String>,
        valueClassMap: Map<String, BridgedValueClassSpec>,
        subtypeHiddenSwiftNames: Map<String, String>,
        renamedTypeMap: Map<String, String>,
        memberFunctionRenames: Map<Pair<String, String>, ParsedSwiftFunctionName>,
        defaultTranslator: SwiftDefaultValueTranslator,
        usedFoundationTypes: MutableSet<FoundationTypeKind>?,
        kdoc: KDocIndex,
    ) {
        if (usedFoundationTypes != null) {
            for (p in fn.params) {
                FoundationBridge.collectUsedTypes(p.type, foundationConfig, usedFoundationTypes)
            }
            fn.returnType?.let { FoundationBridge.collectUsedTypes(it, foundationConfig, usedFoundationTypes) }
        }
        val customName = memberFunctionRenames[decl.fqName to fn.name]
        val swiftFunName = KotlinObjCNaming.escapeSwiftIdentifier(customName?.baseName ?: fn.name)
        val paramsSig = TopLevelGenerator.formatSwiftFunctionParams(
            params = fn.params,
            customName = customName,
            mapType = { typeRef ->
                KotlinObjCNaming.mapTypeToSwift(
                    typeRef = typeRef,
                    parentTypeParamNames = emptySet(),
                    interfaceNames = interfaceNames,
                    hiddenSealedEnumMap = hiddenSealedEnumMap,
                    hiddenKotlinEnumMap = hiddenKotlinEnumMap,
                    bitSize = bitSize,
                    unboxPrimitives = refinePrimitives,
                    foundationConfig = foundationConfig,
                    renamedTypeMap = renamedTypeMap,
                    valueClassMap = valueClassMap,
                )
            },
            translateDefault = { p ->
                if (generateDefaultArgs) defaultTranslator.translate(p.rawDefaultExpr, p.type) else null
            },
        )
        val extraArgs = fn.params.joinToString("") { p ->
            val pName = KotlinObjCNaming.escapeSwiftIdentifier(p.name)
            val argExpr = SwiftValueBridge.swiftToKotlinExpr(
                expr = pName,
                typeRef = p.type,
                bitSize = bitSize,
                refinePrimitives = refinePrimitives,
                hiddenEnumMap = hiddenSealedEnumMap,
                subtypeHiddenSwiftNames = subtypeHiddenSwiftNames,
                hiddenKotlinEnumMap = hiddenKotlinEnumMap,
                foundationConfig = foundationConfig,
                valueClassMap = valueClassMap,
            )
            ", $pName: $argExpr"
        }
        val rawCall = "KotlinSwiftValueClassBridge.shared.${bridgePrefix}_${fn.name}(vcReceiver_: $receiverArgExpr$extraArgs)"
        val returnType = fn.returnType
        appendDocComment(kdoc.functionDoc(decl.fqName, fn.name, fn.params.size), indent = "    ")
        if (returnType != null) {
            val swiftRetType = KotlinObjCNaming.mapTypeToSwift(
                typeRef = returnType,
                parentTypeParamNames = emptySet(),
                interfaceNames = interfaceNames,
                hiddenSealedEnumMap = hiddenSealedEnumMap,
                hiddenKotlinEnumMap = hiddenKotlinEnumMap,
                bitSize = bitSize,
                unboxPrimitives = refinePrimitives,
                foundationConfig = foundationConfig,
                renamedTypeMap = renamedTypeMap,
                valueClassMap = valueClassMap,
            )
            val converted = SwiftValueBridge.kotlinToSwiftExpr(
                expr = rawCall,
                typeRef = returnType,
                bitSize = bitSize,
                refinePrimitives = refinePrimitives,
                hiddenEnumMap = hiddenSealedEnumMap,
                hiddenKotlinEnumMap = hiddenKotlinEnumMap,
                foundationConfig = foundationConfig,
                valueClassMap = valueClassMap,
            )
            appendLine("    public func $swiftFunName($paramsSig) -> $swiftRetType {")
            appendLine("        $converted")
            appendLine("    }")
        } else {
            appendLine("    public func $swiftFunName($paramsSig) {")
            appendLine("        $rawCall")
            appendLine("    }")
        }
    }

    private fun renderKotlinBridge(
        specs: List<BridgedValueClassSpec>,
        useKotlinxDatetimeInstant: Boolean,
    ): String = buildString {
        appendLine("// Generated by kotlin-swift-support. Do not edit manually.")
        appendLine("@file:Suppress(\"OPT_IN_USAGE\", \"DEPRECATION\", \"REDUNDANT_OPT_IN\")")
        appendLine("package com.fathy.kotlinswiftsupport.runtime")
        appendLine()
        appendLine("/**")
        appendLine(" * Boxing/unboxing and member forwarding bridge for Kotlin `value class`es exported as Swift structs.")
        appendLine(" */")
        appendLine("object KotlinSwiftValueClassBridge {")

        for ((index, spec) in specs.withIndex()) {
            val decl = spec.decl
            val fqType = decl.fqName
            val rawKotlinType = resolveKotlinType(decl.underlyingType, decl, useKotlinxDatetimeInstant)
            val bridgePrefix = bridgeMethodPrefix(spec.bridgeId)

            if (index > 0) appendLine()
            val rawTypeCheck = if (decl.underlyingType.typeArguments.isNotEmpty()) {
                val base = rawKotlinType.substringBefore('<')
                val stars = decl.underlyingType.typeArguments.joinToString(", ") { "*" }
                "$base<$stars>"
            } else {
                rawKotlinType
            }
            val rawCastExpr = if (decl.underlyingType.typeArguments.isNotEmpty()) {
                "@Suppress(\"UNCHECKED_CAST\") (boxed as $rawKotlinType)"
            } else {
                "boxed"
            }
            // Kotlin/Native unboxes reference-backed value classes in direct (non-generic) Obj-C positions
            // while boxing them inside generic containers (List<V>, LoadingState<V>, Flow<V>), so unbox
            // helpers accept both the boxed wrapper and the unboxed underlying value.
            appendLine("    fun unbox${spec.bridgeId}(boxed: Any?): $rawKotlinType? = when (boxed) {")
            appendLine("        is $fqType -> boxed.${decl.propertyName}")
            appendLine("        is $rawTypeCheck -> $rawCastExpr")
            appendLine("        else -> null")
            appendLine("    }")
            appendLine()
            appendLine("    fun unbox${spec.bridgeId}NonNull(boxed: Any): $rawKotlinType = when (boxed) {")
            appendLine("        is $fqType -> boxed.${decl.propertyName}")
            appendLine("        is $rawTypeCheck -> $rawCastExpr")
            appendLine("        else -> throw ClassCastException(\"Expected $fqType or $rawKotlinType, got \${boxed::class}\")")
            appendLine("    }")
            appendLine()
            appendLine("    fun box${spec.bridgeId}(raw: $rawKotlinType): Any =")
            appendLine("        $fqType(raw)")

            for (prop in decl.bodyProperties) {
                val propType = resolveKotlinType(prop.type, decl, useKotlinxDatetimeInstant)
                appendLine()
                appendLine("    fun ${bridgePrefix}_${prop.name}(vcReceiver_: $rawKotlinType): $propType =")
                appendLine("        $fqType(vcReceiver_).${prop.name}")
            }

            for (fn in decl.functions) {
                val paramsSig = buildString {
                    append("vcReceiver_: $rawKotlinType")
                    for (p in fn.params) {
                        val pType = resolveKotlinType(p.type, decl, useKotlinxDatetimeInstant)
                        append(", ${p.name}: $pType")
                    }
                }
                val callArgs = fn.params.joinToString(", ") { it.name }
                val retSig = fn.returnType?.let { ": ${resolveKotlinType(it, decl, useKotlinxDatetimeInstant)}" } ?: ""
                appendLine()
                appendLine("    fun ${bridgePrefix}_${fn.name}($paramsSig)$retSig =")
                appendLine("        $fqType(vcReceiver_).${fn.name}($callArgs)")
            }
        }

        appendLine("}")
    }

    private fun resolveKotlinType(
        typeRef: KotlinTypeRef,
        decl: KotlinValueClassDecl,
        useKotlinxDatetimeInstant: Boolean,
    ): String {
        if (typeRef.isStarProjection) return "*"
        val name = typeRef.name
        val resolvedBase = when {
            name in KOTLIN_STDLIB_TYPES -> name
            '.' in name && name.first().isLowerCase() -> name
            else -> {
                val firstSeg = name.substringBefore('.')
                val imported = decl.imports[firstSeg]
                when {
                    imported != null && '.' in name -> "$imported.${name.substringAfter('.')}"
                    imported != null -> imported
                    name == "Instant" -> if (useKotlinxDatetimeInstant) "kotlinx.datetime.Instant" else "kotlin.time.Instant"
                    name == "Duration" -> "kotlin.time.Duration"
                    name == "Uuid" -> "kotlin.uuid.Uuid"
                    name in KOTLINX_DATETIME_TYPES -> "kotlinx.datetime.$name"
                    decl.packageName.isNotEmpty() -> "${decl.packageName}.$name"
                    else -> name
                }
            }
        }
        val args = if (typeRef.typeArguments.isNotEmpty()) {
            typeRef.typeArguments.joinToString(", ", prefix = "<", postfix = ">") {
                resolveKotlinType(it, decl, useKotlinxDatetimeInstant)
            }
        } else {
            ""
        }
        val nullable = if (typeRef.isNullable) "?" else ""
        return "$resolvedBase$args$nullable"
    }

    private fun bridgeMethodPrefix(bridgeId: String): String =
        "vc$bridgeId"

    companion object {
        const val SWIFT_FILE_NAME = "KotlinValueClasses.swift"
        const val KOTLIN_BRIDGE_FILE_NAME = "KotlinSwiftValueClassBridge.kt"

        private val KOTLIN_STDLIB_TYPES = setOf(
            "Boolean", "Byte", "Short", "Int", "Long", "Float", "Double", "Char",
            "UByte", "UShort", "UInt", "ULong",
            "String", "CharSequence", "Unit", "Any", "Nothing", "Throwable",
            "List", "MutableList", "Set", "MutableSet", "Map", "MutableMap",
            "Collection", "MutableCollection", "Pair", "Triple",
            "ByteArray", "ShortArray", "IntArray", "LongArray", "FloatArray", "DoubleArray", "BooleanArray", "CharArray",
            "UByteArray", "UShortArray", "UIntArray", "ULongArray",
        )

        private val KOTLINX_DATETIME_TYPES = setOf(
            "LocalDate", "LocalTime", "LocalDateTime", "TimeZone",
        )
    }
}
