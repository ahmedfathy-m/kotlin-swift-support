package com.fathy.kotlinswiftsupport.swift

import com.fathy.kotlinswiftsupport.PlatformBitSize
import com.fathy.kotlinswiftsupport.model.BridgedValueClassSpec
import com.fathy.kotlinswiftsupport.model.InterfaceDefaultFunction
import com.fathy.kotlinswiftsupport.model.InterfaceDefaultProperty
import com.fathy.kotlinswiftsupport.model.InterfaceDefaultsDecl
import com.fathy.kotlinswiftsupport.model.InterfaceDefaultsScanResult
import com.fathy.kotlinswiftsupport.model.KDocIndex
import com.fathy.kotlinswiftsupport.model.KotlinTypeRef
import com.fathy.kotlinswiftsupport.model.ParsedSwiftFunctionName
import com.fathy.kotlinswiftsupport.model.SealedFunctionParam
import com.fathy.kotlinswiftsupport.model.SealedHierarchy
import com.fathy.kotlinswiftsupport.model.SealedKind
import com.fathy.kotlinswiftsupport.model.isInterfaceMirrorKey
import com.fathy.kotlinswiftsupport.parser.SuspendFunctionParser
import com.fathy.kotlinswiftsupport.swift.DocCFormatter.appendDocComment

internal data class GeneratedInterfaceDefaultsArtifacts(
    val swiftFile: GeneratedSwiftFile?,
    val kotlinBridgeFileName: String,
    val kotlinBridgeContent: String?,
)

/**
 * Emits `KotlinInterfaceDefaults.swift` and `KotlinSwiftInterfaceDefaultsBridge.kt` (Option A: Swift
 * Mirror Protocol).
 *
 * For each qualifying Kotlin `interface`:
 * - Hides the Objective-C `@protocol` as `__Name` in Clang API Notes.
 * - Generates a pure-Swift `public protocol Name: AnyObject` (inheriting any mirrored superinterfaces)
 *   where abstract Kotlin members remain required and Kotlin defaults are provided in `public extension Name`.
 * - Generates a Kotlin `by delegate` + `super<Name>` bridge helper so Kotlin default bodies dispatch
 *   abstract calls and Swift overrides back into the Swift conformer dynamically without recursion.
 * - Generates an identity-preserving bidirectional adapter (`_NameBridge`, `_NameSwiftAdapter`,
 *   `_NameKotlinProxy`) using `NSMapTable.weakToWeakObjects()` so Swift and Kotlin instances round-trip
 *   without retain cycles or losing object identity.
 */
internal class InterfaceDefaultsGenerator(
    private val objcPrefix: String = "IosApp",
    private val bitSize: PlatformBitSize = PlatformBitSize.BITS_64,
    private val refinePrimitives: Boolean = true,
    private val foundationConfig: FoundationConfig = FoundationConfig.DEFAULT,
    private val foundationExcludes: Set<String> = emptySet(),
    private val stripDoPrefix: Boolean = true,
    private val cleanNamingExcludes: Set<String> = emptySet(),
) {

    fun generate(
        scanResult: InterfaceDefaultsScanResult,
        swiftNames: Map<String, String>,
        hierarchies: List<SealedHierarchy> = emptyList(),
        interfaceNames: Set<String> = emptySet(),
        hiddenSealedEnumMap: Map<String, String> = emptyMap(),
        subtypeHiddenSwiftNames: Map<String, String> = emptyMap(),
        hiddenKotlinEnumMap: Map<String, String> = emptyMap(),
        renamedTypeMap: Map<String, String> = emptyMap(),
        memberPropertyRenames: Map<Pair<String, String>, String> = emptyMap(),
        memberFunctionRenames: Map<Pair<String, String>, ParsedSwiftFunctionName> = emptyMap(),
        valueClassMap: Map<String, BridgedValueClassSpec> = emptyMap(),
        apiNotes: ApiNotesBuilder? = null,
        usedFoundationTypes: MutableSet<FoundationTypeKind>? = null,
        useKotlinxDatetimeInstant: Boolean = false,
        kdoc: KDocIndex = KDocIndex.EMPTY,
    ): GeneratedInterfaceDefaultsArtifacts {
        val interfaces = scanResult.interfaces
        if (interfaces.isEmpty()) {
            return GeneratedInterfaceDefaultsArtifacts(
                swiftFile = null,
                kotlinBridgeFileName = KOTLIN_BRIDGE_FILE_NAME,
                kotlinBridgeContent = null,
            )
        }

        // Lookup for raw Obj-C types of hidden sealed hierarchies (`any __LoadingState` / `__AppError`).
        val sealedRawObjcTypeByKey = buildSealedRawObjcTypeMap(hierarchies)

        // Build deterministic Kotlin bridge method names for every default property accessor and method.
        val bridgeIdCounts = mutableMapOf<String, Int>()
        fun allocateBridgeId(base: String): String {
            val count = bridgeIdCounts.merge(base, 1, Int::plus)!!
            return if (count == 1) base else "${base}_$count"
        }

        val specs = interfaces.mapIndexed { index, iface ->
            val swiftName = swiftNames.getValue(iface.fqName)
            val safeOwner = KotlinObjCNaming.exportedTypeName(iface.enclosingNames, iface.simpleName)
                .replace(Regex("[^A-Za-z0-9_]"), "_")
            val alias = "_KssIface$index"
            val propBridgeIds = linkedMapOf<String, Pair<String, String?>>()
            for (prop in iface.properties) {
                if (!prop.emitDefaultOnSelf || !prop.hasCompleteDefault) continue
                val safeProp = prop.name.replace(Regex("[^A-Za-z0-9_]"), "_")
                val getId = allocateBridgeId("default_${safeOwner}_get_$safeProp")
                val setId = if (prop.isMutable && prop.hasDefaultSetter) {
                    allocateBridgeId("default_${safeOwner}_set_$safeProp")
                } else {
                    null
                }
                propBridgeIds[prop.name] = getId to setId
            }
            val fnBridgeIds = linkedMapOf<InterfaceDefaultFunction, String>()
            for (fn in iface.functions) {
                if (!fn.emitDefaultOnSelf || !fn.hasDefaultBody) continue
                val safeFn = fn.name.replace(Regex("[^A-Za-z0-9_]"), "_")
                fnBridgeIds[fn] = allocateBridgeId("default_${safeOwner}_$safeFn")
            }
            InterfaceRenderSpec(
                decl = iface,
                swiftName = swiftName,
                hiddenObjcSwiftName = hiddenSwiftName(swiftName),
                kotlinImportAlias = alias,
                bridgeClassName = "_Bridge_$safeOwner$index",
                propBridgeIds = propBridgeIds,
                fnBridgeIds = fnBridgeIds,
            )
        }

        // Register Clang API Notes to hide each Objective-C protocol as `__Name`.
        if (apiNotes != null) {
            for (spec in specs) {
                val exported = KotlinObjCNaming.exportedTypeName(spec.decl.enclosingNames, spec.decl.simpleName)
                apiNotes.hideType(
                    objcName = "$objcPrefix$exported",
                    swiftName = spec.hiddenObjcSwiftName,
                    isProtocol = true,
                )
            }
        }

        val swiftContent = renderSwiftFile(
            specs = specs,
            swiftNames = swiftNames,
            sealedRawObjcTypeByKey = sealedRawObjcTypeByKey,
            interfaceNames = interfaceNames,
            hiddenSealedEnumMap = hiddenSealedEnumMap,
            subtypeHiddenSwiftNames = subtypeHiddenSwiftNames,
            hiddenKotlinEnumMap = hiddenKotlinEnumMap,
            renamedTypeMap = renamedTypeMap,
            memberPropertyRenames = memberPropertyRenames,
            memberFunctionRenames = memberFunctionRenames,
            valueClassMap = valueClassMap,
            usedFoundationTypes = usedFoundationTypes,
            useKotlinxDatetimeInstant = useKotlinxDatetimeInstant,
            kdoc = kdoc,
        )

        val kotlinBridgeContent = renderKotlinBridge(
            specs = specs,
            scanResult = scanResult,
            useKotlinxDatetimeInstant = useKotlinxDatetimeInstant,
        )

        return GeneratedInterfaceDefaultsArtifacts(
            swiftFile = GeneratedSwiftFile(fileName = SWIFT_FILE_NAME, content = swiftContent),
            kotlinBridgeFileName = KOTLIN_BRIDGE_FILE_NAME,
            kotlinBridgeContent = kotlinBridgeContent,
        )
    }

    private data class InterfaceRenderSpec(
        val decl: InterfaceDefaultsDecl,
        val swiftName: String,
        val hiddenObjcSwiftName: String,
        val kotlinImportAlias: String,
        val bridgeClassName: String,
        val propBridgeIds: Map<String, Pair<String, String?>>,
        val fnBridgeIds: Map<InterfaceDefaultFunction, String>,
    )

    private fun renderSwiftFile(
        specs: List<InterfaceRenderSpec>,
        swiftNames: Map<String, String>,
        sealedRawObjcTypeByKey: Map<String, String>,
        interfaceNames: Set<String>,
        hiddenSealedEnumMap: Map<String, String>,
        subtypeHiddenSwiftNames: Map<String, String>,
        hiddenKotlinEnumMap: Map<String, String>,
        renamedTypeMap: Map<String, String>,
        memberPropertyRenames: Map<Pair<String, String>, String>,
        memberFunctionRenames: Map<Pair<String, String>, ParsedSwiftFunctionName>,
        valueClassMap: Map<String, BridgedValueClassSpec>,
        usedFoundationTypes: MutableSet<FoundationTypeKind>?,
        useKotlinxDatetimeInstant: Boolean,
        kdoc: KDocIndex,
    ): String = buildString {
        appendLine("// Generated by kotlin-swift-support. Do not edit manually.")
        appendLine("import Foundation")
        appendLine()
        appendLine("// MARK: - Interface Default Method Bridge Runtime")
        appendLine()
        appendLine("internal protocol _KotlinInterfaceProxy: AnyObject {")
        appendLine("    var _rawKotlinObject: AnyObject { get }")
        appendLine("}")
        appendLine()
        appendLine("internal protocol _SwiftInterfaceAdapter: AnyObject {")
        appendLine("    var _rawSwiftObject: AnyObject { get }")
        appendLine("}")

        for (spec in specs) {
            val decl = spec.decl
            val fq = decl.fqName
            val swiftName = spec.swiftName
            val hidden = spec.hiddenObjcSwiftName
            val bridgeName = bridgeEnumName(swiftName)
            val adapterName = "_${swiftName}SwiftAdapter"
            val proxyName = "_${swiftName}KotlinProxy"

            val ifaceFoundation = if (
                decl.simpleName in foundationExcludes ||
                decl.relativeQualifiedName in foundationExcludes ||
                fq in foundationExcludes
            ) {
                FoundationConfig.DISABLED
            } else {
                foundationConfig
            }
            val allowStripDoPrefix = stripDoPrefix &&
                decl.simpleName !in cleanNamingExcludes &&
                decl.relativeQualifiedName !in cleanNamingExcludes &&
                fq !in cleanNamingExcludes

            fun recordFoundation(typeRef: KotlinTypeRef) {
                if (usedFoundationTypes != null && ifaceFoundation.enabled) {
                    FoundationBridge.collectUsedTypes(typeRef, ifaceFoundation, usedFoundationTypes)
                }
            }

            fun mapRefined(typeRef: KotlinTypeRef): String {
                recordFoundation(typeRef)
                return KotlinObjCNaming.mapTypeToSwift(
                    typeRef = typeRef,
                    parentTypeParamNames = emptySet(),
                    interfaceNames = interfaceNames,
                    hiddenSealedEnumMap = hiddenSealedEnumMap,
                    hiddenKotlinEnumMap = hiddenKotlinEnumMap,
                    bitSize = bitSize,
                    unboxPrimitives = refinePrimitives,
                    foundationConfig = ifaceFoundation,
                    renamedTypeMap = renamedTypeMap,
                    valueClassMap = valueClassMap,
                )
            }

            fun mapRawObjc(typeRef: KotlinTypeRef, insideCollection: Boolean = false): String =
                mapRawObjcType(
                    typeRef = typeRef,
                    insideCollection = insideCollection,
                    sealedRawObjcTypeByKey = sealedRawObjcTypeByKey,
                    interfaceNames = interfaceNames,
                    hiddenKotlinEnumMap = hiddenKotlinEnumMap,
                    renamedTypeMap = renamedTypeMap,
                    valueClassMap = valueClassMap,
                    useKotlinxDatetimeInstant = useKotlinxDatetimeInstant,
                )

            fun propSwiftName(prop: InterfaceDefaultProperty): String {
                val ownerFq = prop.declaringOwnerFqName ?: fq
                val raw = memberPropertyRenames[fq to prop.name]
                    ?: memberPropertyRenames[ownerFq to prop.name]
                    ?: prop.name
                return KotlinObjCNaming.escapeSwiftIdentifier(raw)
            }

            fun propObjcName(prop: InterfaceDefaultProperty): String =
                KotlinObjCNaming.objcPropertyName(prop.name)

            fun fnCustomName(fn: InterfaceDefaultFunction): ParsedSwiftFunctionName? {
                val ownerFq = fn.declaringOwnerFqName ?: fq
                return memberFunctionRenames[fq to fn.name] ?: memberFunctionRenames[ownerFq to fn.name]
            }

            fun fnSwiftBaseName(fn: InterfaceDefaultFunction): String {
                val custom = fnCustomName(fn)
                val raw = when {
                    custom != null -> custom.baseName
                    allowStripDoPrefix && fn.name != "init" -> fn.name
                    else -> KotlinObjCNaming.objcMethodName(fn.name)
                }
                return KotlinObjCNaming.escapeSwiftIdentifier(raw)
            }

            fun fnObjcName(fn: InterfaceDefaultFunction): String =
                KotlinObjCNaming.swiftMethodCallName(fn.name)

            fun formatRefinedParams(fn: InterfaceDefaultFunction): String =
                TopLevelGenerator.formatSwiftFunctionParams(
                    params = fn.params,
                    customName = fnCustomName(fn),
                    mapType = ::mapRefined,
                    translateDefault = { null },
                )

            fun formatRawObjcParams(params: List<SealedFunctionParam>): String =
                params.joinToString(", ") { p ->
                    val pName = KotlinObjCNaming.escapeSwiftIdentifier(p.name)
                    val escaping = if (p.type.isTypedFunctionType && !p.type.isNullable) "@escaping " else ""
                    val rawType = "$escaping${mapRawObjc(p.type)}"
                    "$pName: $rawType"
                }

            fun callRefinedArgs(fn: InterfaceDefaultFunction, exprFor: (SealedFunctionParam) -> String): String {
                val custom = fnCustomName(fn)
                return fn.params.mapIndexed { i, p ->
                    val value = exprFor(p)
                    when (val label = custom?.parameterLabels?.getOrNull(i) ?: p.name) {
                        "_" -> value
                        "var", "let", "inout" -> "`$label`: $value"
                        else -> "$label: $value"
                    }
                }.joinToString(", ")
            }

            fun callRawObjcArgs(params: List<SealedFunctionParam>, exprFor: (SealedFunctionParam) -> String): String =
                params.joinToString(", ") { p ->
                    val label = when (p.name) {
                        "var", "let", "inout" -> "`${p.name}`"
                        else -> p.name
                    }
                    "$label: ${exprFor(p)}"
                }

            fun toSwift(expr: String, typeRef: KotlinTypeRef): String =
                SwiftValueBridge.kotlinToSwiftExpr(
                    expr = expr,
                    typeRef = typeRef,
                    bitSize = bitSize,
                    refinePrimitives = refinePrimitives,
                    hiddenEnumMap = hiddenSealedEnumMap,
                    hiddenKotlinEnumMap = hiddenKotlinEnumMap,
                    foundationConfig = ifaceFoundation,
                    valueClassMap = valueClassMap,
                )

            fun toKotlin(expr: String, typeRef: KotlinTypeRef): String =
                SwiftValueBridge.swiftToKotlinExpr(
                    expr = expr,
                    typeRef = typeRef,
                    bitSize = bitSize,
                    refinePrimitives = refinePrimitives,
                    hiddenEnumMap = hiddenSealedEnumMap,
                    subtypeHiddenSwiftNames = subtypeHiddenSwiftNames,
                    hiddenKotlinEnumMap = hiddenKotlinEnumMap,
                    foundationConfig = ifaceFoundation,
                    valueClassMap = valueClassMap,
                )

            appendLine()
            appendLine("// MARK: - $swiftName")
            appendLine()

            // 1. Swift mirror protocol declaration.
            val superProtocols = decl.mirroredSuperinterfaceFqNames.mapNotNull { swiftNames[it] }
            val inheritanceClause = if (superProtocols.isEmpty()) "AnyObject" else superProtocols.joinToString(", ")
            appendDocComment(kdoc.typeDoc(fq), includeParams = false, includeReturns = false)
            appendLine("public protocol $swiftName: $inheritanceClause {")
            for (prop in decl.properties) {
                if (prop.inheritedFromMirroredSuper) continue
                val propDoc = listOfNotNull(fq, prop.declaringOwnerFqName).distinct()
                    .firstNotNullOfOrNull { kdoc.propertyDoc(it, prop.name) }
                appendDocComment(propDoc, indent = "    ", includeParams = false, includeReturns = false)
                val accessors = if (prop.isMutable) "{ get set }" else "{ get }"
                appendLine("    var ${propSwiftName(prop)}: ${mapRefined(prop.type)} $accessors")
            }
            for (fn in decl.functions) {
                if (fn.inheritedFromMirroredSuper) continue
                val fnDoc = listOfNotNull(fq, fn.declaringOwnerFqName).distinct()
                    .firstNotNullOfOrNull { kdoc.functionDoc(it, fn.name, fn.params.size) }
                appendDocComment(fnDoc, indent = "    ")
                val returnClause = fn.returnType?.let { " -> ${mapRefined(it)}" } ?: ""
                appendLine("    func ${fnSwiftBaseName(fn)}(${formatRefinedParams(fn)})$returnClause")
            }
            appendLine("}")

            // 2. Default implementations backed by Kotlin `super<Name>` helpers.
            val defaultProps = decl.properties.filter { it.emitDefaultOnSelf && it.hasCompleteDefault }
            val defaultFns = decl.functions.filter { it.emitDefaultOnSelf && it.hasDefaultBody }
            if (defaultProps.isNotEmpty() || defaultFns.isNotEmpty()) {
                appendLine()
                appendLine("public extension $swiftName {")
                for (prop in defaultProps) {
                    val (getId, setId) = spec.propBridgeIds.getValue(prop.name)
                    val swiftType = mapRefined(prop.type)
                    val rawGet = "$KOTLIN_BRIDGE_OBJECT.shared.$getId(kssReceiver: $bridgeName.toKotlin(self))"
                    val getExpr = toSwift(rawGet, prop.type)
                    if (prop.isMutable && setId != null) {
                        val setArg = toKotlin("newValue", prop.type)
                        appendLine("    var ${propSwiftName(prop)}: $swiftType {")
                        appendLine("        get { $getExpr }")
                        appendLine("        set { $KOTLIN_BRIDGE_OBJECT.shared.$setId(kssReceiver: $bridgeName.toKotlin(self), value: $setArg) }")
                        appendLine("    }")
                    } else {
                        appendLine("    var ${propSwiftName(prop)}: $swiftType {")
                        appendLine("        $getExpr")
                        appendLine("    }")
                    }
                }
                for (fn in defaultFns) {
                    val bridgeId = spec.fnBridgeIds.getValue(fn)
                    val receiverParam = uniqueReceiverParamName(fn.params)
                    val returnClause = fn.returnType?.let { " -> ${mapRefined(it)}" } ?: ""
                    val args = buildList {
                        add("$receiverParam: $bridgeName.toKotlin(self)")
                        for (p in fn.params) {
                            val label = when (p.name) {
                                "var", "let", "inout" -> "`${p.name}`"
                                else -> p.name
                            }
                            add("$label: ${toKotlin(KotlinObjCNaming.escapeSwiftIdentifier(p.name), p.type)}")
                        }
                    }.joinToString(", ")
                    val rawCall = "$KOTLIN_BRIDGE_OBJECT.shared.$bridgeId($args)"
                    val body = fn.returnType?.let { toSwift(rawCall, it) } ?: rawCall
                    appendLine("    func ${fnSwiftBaseName(fn)}(${formatRefinedParams(fn)})$returnClause {")
                    appendLine("        $body")
                    appendLine("    }")
                }
                appendLine("}")
            }

            // 3. Convenience conversion on concrete Kotlin implementations conforming to `__Name`.
            appendLine()
            appendLine("public extension $hidden {")
            appendLine("    func as$swiftName() -> any $swiftName {")
            appendLine("        $bridgeName.fromKotlin(self)")
            appendLine("    }")
            appendLine("}")

            // 4. Identity-preserving bidirectional bridge.
            appendLine()
            appendLine("internal enum $bridgeName {")
            appendLine("    private nonisolated(unsafe) static let lock = NSLock()")
            appendLine("    private nonisolated(unsafe) static let toKotlinTable = NSMapTable<AnyObject, $adapterName>.weakToWeakObjects()")
            appendLine("    private nonisolated(unsafe) static let fromKotlinTable = NSMapTable<AnyObject, $proxyName>.weakToWeakObjects()")
            appendLine()
            appendLine("    static func toKotlin(_ value: any $swiftName) -> any $hidden {")
            appendLine("        if let proxy = value as? any _KotlinInterfaceProxy, let raw = proxy._rawKotlinObject as? any $hidden {")
            appendLine("            return raw")
            appendLine("        }")
            appendLine("        let key: AnyObject = value")
            appendLine("        lock.lock()")
            appendLine("        if let existing = toKotlinTable.object(forKey: key) {")
            appendLine("            lock.unlock()")
            appendLine("            return existing")
            appendLine("        }")
            appendLine("        let adapter = $adapterName(value)")
            appendLine("        toKotlinTable.setObject(adapter, forKey: key)")
            appendLine("        lock.unlock()")
            appendLine("        return adapter")
            appendLine("    }")
            appendLine()
            appendLine("    static func fromKotlin(_ value: any $hidden) -> any $swiftName {")
            appendLine("        if let adapter = value as? any _SwiftInterfaceAdapter, let swift = adapter._rawSwiftObject as? any $swiftName {")
            appendLine("            return swift")
            appendLine("        }")
            appendLine("        let key: AnyObject = value")
            appendLine("        lock.lock()")
            appendLine("        if let existing = fromKotlinTable.object(forKey: key) {")
            appendLine("            lock.unlock()")
            appendLine("            return existing")
            appendLine("        }")
            appendLine("        let proxy = $proxyName(value)")
            appendLine("        fromKotlinTable.setObject(proxy, forKey: key)")
            appendLine("        lock.unlock()")
            appendLine("        return proxy")
            appendLine("    }")
            appendLine("}")

            // 5. Swift -> Kotlin Objective-C adapter.
            appendLine()
            appendLine("internal final class $adapterName: NSObject, $hidden, _SwiftInterfaceAdapter {")
            appendLine("    let swiftObject: any $swiftName")
            appendLine("    var _rawSwiftObject: AnyObject { swiftObject }")
            appendLine()
            appendLine("    init(_ swiftObject: any $swiftName) {")
            appendLine("        self.swiftObject = swiftObject")
            appendLine("    }")
            for (prop in decl.properties) {
                val rawType = mapRawObjc(prop.type)
                val getExpr = toKotlin("swiftObject.${propSwiftName(prop)}", prop.type)
                appendLine()
                if (prop.isMutable) {
                    val setExpr = toSwift("newValue", prop.type)
                    appendLine("    var ${propObjcName(prop)}: $rawType {")
                    appendLine("        get { $getExpr }")
                    appendLine("        set { swiftObject.${propSwiftName(prop)} = $setExpr }")
                    appendLine("    }")
                } else {
                    appendLine("    var ${propObjcName(prop)}: $rawType {")
                    appendLine("        $getExpr")
                    appendLine("    }")
                }
            }
            for (fn in decl.functions) {
                val rawReturn = fn.returnType?.let { " -> ${mapRawObjc(it)}" } ?: ""
                val callArgs = callRefinedArgs(fn) { p ->
                    toSwift(KotlinObjCNaming.escapeSwiftIdentifier(p.name), p.type)
                }
                val swiftCall = "swiftObject.${fnSwiftBaseName(fn)}($callArgs)"
                val body = fn.returnType?.let { toKotlin(swiftCall, it) } ?: swiftCall
                appendLine()
                appendLine("    func ${fnObjcName(fn)}(${formatRawObjcParams(fn.params)})$rawReturn {")
                appendLine("        $body")
                appendLine("    }")
            }
            appendLine("}")

            // 6. Kotlin -> Swift proxy.
            appendLine()
            appendLine("internal final class $proxyName: $swiftName, _KotlinInterfaceProxy {")
            appendLine("    let kotlinObject: any $hidden")
            appendLine("    var _rawKotlinObject: AnyObject { kotlinObject }")
            appendLine()
            appendLine("    init(_ kotlinObject: any $hidden) {")
            appendLine("        self.kotlinObject = kotlinObject")
            appendLine("    }")
            for (prop in decl.properties) {
                val swiftType = mapRefined(prop.type)
                val getExpr = toSwift("kotlinObject.${propObjcName(prop)}", prop.type)
                appendLine()
                if (prop.isMutable) {
                    val setExpr = toKotlin("newValue", prop.type)
                    appendLine("    var ${propSwiftName(prop)}: $swiftType {")
                    appendLine("        get { $getExpr }")
                    appendLine("        set { kotlinObject.${propObjcName(prop)} = $setExpr }")
                    appendLine("    }")
                } else {
                    appendLine("    var ${propSwiftName(prop)}: $swiftType {")
                    appendLine("        $getExpr")
                    appendLine("    }")
                }
            }
            for (fn in decl.functions) {
                val returnClause = fn.returnType?.let { " -> ${mapRefined(it)}" } ?: ""
                val callArgs = callRawObjcArgs(fn.params) { p ->
                    toKotlin(KotlinObjCNaming.escapeSwiftIdentifier(p.name), p.type)
                }
                val objcCall = "kotlinObject.${fnObjcName(fn)}($callArgs)"
                val body = fn.returnType?.let { toSwift(objcCall, it) } ?: objcCall
                appendLine()
                appendLine("    func ${fnSwiftBaseName(fn)}(${formatRefinedParams(fn)})$returnClause {")
                appendLine("        $body")
                appendLine("    }")
            }
            appendLine("}")
        }
    }

    private fun renderKotlinBridge(
        specs: List<InterfaceRenderSpec>,
        scanResult: InterfaceDefaultsScanResult,
        useKotlinxDatetimeInstant: Boolean,
    ): String? {
        val specsWithDefaults = specs.filter { it.propBridgeIds.isNotEmpty() || it.fnBridgeIds.isNotEmpty() }
        if (specsWithDefaults.isEmpty()) return null

        return buildString {
            appendLine("// Generated by kotlin-swift-support. Do not edit manually.")
            appendLine("@file:Suppress(\"ClassName\", \"FunctionName\", \"REDUNDANT_PROJECTION\")")
            appendLine("package com.fathy.kotlinswiftsupport.runtime")
            appendLine()
            for (spec in specsWithDefaults) {
                appendLine("import ${spec.decl.fqName} as ${spec.kotlinImportAlias}")
            }
            appendLine()
            appendLine("object $KOTLIN_BRIDGE_OBJECT {")

            for (spec in specsWithDefaults) {
                val alias = spec.kotlinImportAlias
                val bridgeClass = spec.bridgeClassName
                appendLine("    private class $bridgeClass(")
                appendLine("        private val delegate: $alias,")
                appendLine("    ) : $alias by delegate {")

                for (prop in spec.decl.properties) {
                    val ids = spec.propBridgeIds[prop.name] ?: continue
                    val ktType = resolveKotlinType(prop.type, spec.decl, scanResult, useKotlinxDatetimeInstant)
                    val safeName = prop.name.replace(Regex("[^A-Za-z0-9_]"), "_")
                    appendLine("        fun __default_get_$safeName(): $ktType = super<$alias>.${prop.name}")
                    if (ids.second != null) {
                        appendLine("        fun __default_set_$safeName(value: $ktType) { super<$alias>.${prop.name} = value }")
                    }
                }
                for (fn in spec.decl.functions) {
                    val bridgeId = spec.fnBridgeIds[fn] ?: continue
                    val paramsSig = fn.params.joinToString(", ") { p ->
                        "${p.name}: ${resolveKotlinType(p.type, spec.decl, scanResult, useKotlinxDatetimeInstant)}"
                    }
                    val callArgs = fn.params.joinToString(", ") { it.name }
                    val retType = fn.returnType?.let {
                        ": ${resolveKotlinType(it, spec.decl, scanResult, useKotlinxDatetimeInstant)}"
                    } ?: ""
                    appendLine("        fun __$bridgeId($paramsSig)$retType = super<$alias>.${fn.name}($callArgs)")
                }
                appendLine("    }")
                appendLine()

                for (prop in spec.decl.properties) {
                    val (getId, setId) = spec.propBridgeIds[prop.name] ?: continue
                    val ktType = resolveKotlinType(prop.type, spec.decl, scanResult, useKotlinxDatetimeInstant)
                    val safeName = prop.name.replace(Regex("[^A-Za-z0-9_]"), "_")
                    appendLine("    fun $getId(kssReceiver: $alias): $ktType =")
                    appendLine("        $bridgeClass(kssReceiver).__default_get_$safeName()")
                    if (setId != null) {
                        appendLine("    fun $setId(kssReceiver: $alias, value: $ktType) {")
                        appendLine("        $bridgeClass(kssReceiver).__default_set_$safeName(value)")
                        appendLine("    }")
                    }
                }
                for (fn in spec.decl.functions) {
                    val bridgeId = spec.fnBridgeIds[fn] ?: continue
                    val receiverParam = uniqueReceiverParamName(fn.params)
                    val paramsSig = buildList {
                        add("$receiverParam: $alias")
                        for (p in fn.params) {
                            add("${p.name}: ${resolveKotlinType(p.type, spec.decl, scanResult, useKotlinxDatetimeInstant)}")
                        }
                    }.joinToString(", ")
                    val callArgs = fn.params.joinToString(", ") { it.name }
                    val retType = fn.returnType?.let {
                        ": ${resolveKotlinType(it, spec.decl, scanResult, useKotlinxDatetimeInstant)}"
                    } ?: ""
                    appendLine("    fun $bridgeId($paramsSig)$retType =")
                    appendLine("        $bridgeClass($receiverParam).__$bridgeId($callArgs)")
                }
                appendLine()
            }
            appendLine("}")
        }
    }

    private fun resolveKotlinType(
        typeRef: KotlinTypeRef,
        owner: InterfaceDefaultsDecl,
        scanResult: InterfaceDefaultsScanResult,
        useKotlinxDatetimeInstant: Boolean,
    ): String {
        if (typeRef.isStarProjection) return "*"
        if (typeRef.isTypedFunctionType) {
            val params = typeRef.functionParamTypes.joinToString(", ") {
                resolveKotlinType(it, owner, scanResult, useKotlinxDatetimeInstant)
            }
            val ret = typeRef.functionReturnType?.let {
                resolveKotlinType(it, owner, scanResult, useKotlinxDatetimeInstant)
            } ?: "Unit"
            val fn = "($params) -> $ret"
            return if (typeRef.isNullable) "($fn)?" else fn
        }
        val raw = typeRef.name
        val simple = raw.substringAfterLast('.')
        val fq = when {
            raw in KOTLIN_BUILTINS -> raw
            simple == "Instant" && (raw == "Instant" || raw == "kotlin.time.Instant" || raw == "kotlinx.datetime.Instant") ->
                if (raw.contains('.')) raw else if (useKotlinxDatetimeInstant) "kotlinx.datetime.Instant" else "kotlin.time.Instant"
            simple == "Duration" && (raw == "Duration" || raw == "kotlin.time.Duration") -> "kotlin.time.Duration"
            simple == "Uuid" && (raw == "Uuid" || raw == "kotlin.uuid.Uuid") -> "kotlin.uuid.Uuid"
            simple in KOTLINX_DATETIME_TYPES && (raw == simple || raw == "kotlinx.datetime.$simple") -> "kotlinx.datetime.$simple"
            else -> SuspendFunctionParser.resolveTypeFqName(
                raw = raw,
                packageName = owner.packageName,
                enclosingNames = owner.enclosingNames,
                imports = owner.imports,
                wildcardImports = owner.wildcardImports.toList(),
                knownTypeFqNames = scanResult.knownTypeFqNames,
                knownTypesBySimple = scanResult.knownTypesBySimpleName,
            )
        }
        val withArgs = if (typeRef.typeArguments.isEmpty()) {
            fq
        } else {
            val args = typeRef.typeArguments.joinToString(", ") {
                resolveKotlinType(it, owner, scanResult, useKotlinxDatetimeInstant)
            }
            "$fq<$args>"
        }
        return if (typeRef.isNullable) "$withArgs?" else withArgs
    }

    private fun mapRawObjcType(
        typeRef: KotlinTypeRef,
        insideCollection: Boolean,
        sealedRawObjcTypeByKey: Map<String, String>,
        interfaceNames: Set<String>,
        hiddenKotlinEnumMap: Map<String, String>,
        renamedTypeMap: Map<String, String>,
        valueClassMap: Map<String, BridgedValueClassSpec>,
        useKotlinxDatetimeInstant: Boolean,
    ): String {
        if (typeRef.isStarProjection) return "Any"
        if (typeRef.isTypedFunctionType) {
            val params = typeRef.functionParamTypes.joinToString(", ") { p ->
                mapRawObjcType(
                    typeRef = p,
                    insideCollection = !p.isNullable,
                    sealedRawObjcTypeByKey = sealedRawObjcTypeByKey,
                    interfaceNames = interfaceNames,
                    hiddenKotlinEnumMap = hiddenKotlinEnumMap,
                    renamedTypeMap = renamedTypeMap,
                    valueClassMap = valueClassMap,
                    useKotlinxDatetimeInstant = useKotlinxDatetimeInstant,
                )
            }
            val retRef = typeRef.functionReturnType!!
            val ret = if (retRef.name == "Unit" && !retRef.isNullable) {
                "Void"
            } else {
                mapRawObjcType(
                    typeRef = retRef,
                    insideCollection = !retRef.isNullable,
                    sealedRawObjcTypeByKey = sealedRawObjcTypeByKey,
                    interfaceNames = interfaceNames,
                    hiddenKotlinEnumMap = hiddenKotlinEnumMap,
                    renamedTypeMap = renamedTypeMap,
                    valueClassMap = valueClassMap,
                    useKotlinxDatetimeInstant = useKotlinxDatetimeInstant,
                )
            }
            val fn = "($params) -> $ret"
            return if (typeRef.isNullable) "($fn)?" else fn
        }

        val baseName = typeRef.name
        val simple = baseName.substringAfterLast('.')

        // Hidden @SwiftEnumRepresentable sealed types -> their raw hidden Obj-C protocol/class.
        val sealedRaw = sealedRawObjcTypeByKey[baseName] ?: sealedRawObjcTypeByKey[simple]
        if (sealedRaw != null) {
            return when {
                !typeRef.isNullable -> sealedRaw
                sealedRaw.startsWith("any ") -> "($sealedRaw)?"
                else -> "$sealedRaw?"
            }
        }

        // Hidden Kotlin enums, @SwiftStruct, @Observable, and mirrored interfaces -> their hidden `__Name`.
        val hiddenBridged = hiddenKotlinEnumMap[baseName] ?: hiddenKotlinEnumMap[simple]
        if (hiddenBridged != null) {
            val isMirrorIface = hiddenKotlinEnumMap.isInterfaceMirrorKey(baseName) ||
                hiddenKotlinEnumMap.isInterfaceMirrorKey(simple)
            val hiddenName = "__$hiddenBridged"
            val raw = if (isMirrorIface) "any $hiddenName" else hiddenName
            return when {
                !typeRef.isNullable -> raw
                isMirrorIface -> "($raw)?"
                else -> "$raw?"
            }
        }

        // Value classes: unboxed in direct non-null (or reference-backed nullable) positions, boxed `Any`/`Any?` otherwise.
        val vcSpec = valueClassMap[baseName] ?: valueClassMap[simple]
        if (vcSpec != null) {
            val isPrimitiveBacked = SwiftValueBridge.isUnboxedInObjC(vcSpec, valueClassMap)
            return when {
                !insideCollection && (!typeRef.isNullable || !isPrimitiveBacked) ->
                    mapRawObjcType(
                        typeRef = vcSpec.decl.underlyingType.copy(isNullable = typeRef.isNullable || vcSpec.decl.underlyingType.isNullable),
                        insideCollection = false,
                        sealedRawObjcTypeByKey = sealedRawObjcTypeByKey,
                        interfaceNames = interfaceNames,
                        hiddenKotlinEnumMap = hiddenKotlinEnumMap,
                        renamedTypeMap = renamedTypeMap,
                        valueClassMap = valueClassMap,
                        useKotlinxDatetimeInstant = useKotlinxDatetimeInstant,
                    )
                typeRef.isNullable -> "Any?"
                else -> "Any"
            }
        }

        // Foundation types -> raw Kotlin/Native Obj-C exported types.
        FoundationBridge.specFor(typeRef, FoundationConfig.DEFAULT)?.let { spec ->
            val raw = when (spec.kind) {
                FoundationTypeKind.BYTE_ARRAY -> "KotlinByteArray"
                FoundationTypeKind.DURATION -> when {
                    insideCollection -> "Any"
                    typeRef.isNullable -> "Any"
                    else -> "Int64"
                }
                FoundationTypeKind.UUID -> "KotlinUuid"
                FoundationTypeKind.INSTANT -> if (useKotlinxDatetimeInstant) "Kotlinx_datetimeInstant" else "KotlinInstant"
                FoundationTypeKind.LOCAL_DATE -> "Kotlinx_datetimeLocalDate"
                FoundationTypeKind.LOCAL_TIME -> "Kotlinx_datetimeLocalTime"
                FoundationTypeKind.LOCAL_DATE_TIME -> "Kotlinx_datetimeLocalDateTime"
                FoundationTypeKind.TIME_ZONE -> "Kotlinx_datetimeTimeZone"
            }
            return if (typeRef.isNullable) "$raw?" else raw
        }

        // Collections.
        when (simple) {
            "List", "MutableList" -> {
                val elem = typeRef.typeArguments.firstOrNull()?.let {
                    mapRawObjcType(it, true, sealedRawObjcTypeByKey, interfaceNames, hiddenKotlinEnumMap, renamedTypeMap, valueClassMap, useKotlinxDatetimeInstant)
                } ?: "Any"
                return if (typeRef.isNullable) "[$elem]?" else "[$elem]"
            }
            "Set", "MutableSet" -> {
                val elem = typeRef.typeArguments.firstOrNull()?.let {
                    mapRawObjcType(it, true, sealedRawObjcTypeByKey, interfaceNames, hiddenKotlinEnumMap, renamedTypeMap, valueClassMap, useKotlinxDatetimeInstant)
                } ?: "AnyHashable"
                return if (typeRef.isNullable) "Set<$elem>?" else "Set<$elem>"
            }
            "Map", "MutableMap" -> {
                val k = typeRef.typeArguments.getOrNull(0)?.let {
                    mapRawObjcType(it, true, sealedRawObjcTypeByKey, interfaceNames, hiddenKotlinEnumMap, renamedTypeMap, valueClassMap, useKotlinxDatetimeInstant)
                } ?: "AnyHashable"
                val v = typeRef.typeArguments.getOrNull(1)?.let {
                    mapRawObjcType(it, true, sealedRawObjcTypeByKey, interfaceNames, hiddenKotlinEnumMap, renamedTypeMap, valueClassMap, useKotlinxDatetimeInstant)
                } ?: "Any"
                return if (typeRef.isNullable) "[$k: $v]?" else "[$k: $v]"
            }
        }

        // Everything else (primitives, stdlib, hidden enums/structs/observables/mirrored interfaces via renamedTypeMap, regular classes/interfaces).
        return KotlinObjCNaming.mapTypeToSwift(
            typeRef = typeRef,
            parentTypeParamNames = emptySet(),
            interfaceNames = interfaceNames,
            hiddenSealedEnumMap = emptyMap(),
            hiddenKotlinEnumMap = emptyMap(),
            insideCollection = insideCollection,
            bitSize = bitSize,
            unboxPrimitives = false,
            foundationConfig = FoundationConfig.DISABLED,
            renamedTypeMap = renamedTypeMap,
            valueClassMap = emptyMap(),
        )
    }

    private fun buildSealedRawObjcTypeMap(hierarchies: List<SealedHierarchy>): Map<String, String> = buildMap {
        for (h in hierarchies) {
            if (!h.isSwiftEnumRepresentable) continue
            val parentFlat = KotlinObjCNaming.exportedTypeName(h.enclosingNames, h.simpleName)
            val hidden = "__$parentFlat"
            val rawType = when {
                h.kind == SealedKind.INTERFACE -> "any $hidden"
                h.isGeneric -> "$hidden<${h.typeParameters.joinToString(", ") { "AnyObject" }}>"
                else -> hidden
            }
            put(h.fqName, rawType)
            put(h.relativeQualifiedName, rawType)
            put(parentFlat, rawType)
            put(h.simpleName, rawType)
        }
    }

    private fun uniqueReceiverParamName(params: List<SealedFunctionParam>): String {
        val existing = params.map { it.name }.toSet()
        var candidate = "kssReceiver"
        while (candidate in existing) candidate += "_"
        return candidate
    }

    companion object {
        const val SWIFT_FILE_NAME = "KotlinInterfaceDefaults.swift"
        const val KOTLIN_BRIDGE_FILE_NAME = "KotlinSwiftInterfaceDefaultsBridge.kt"
        private const val KOTLIN_BRIDGE_OBJECT = "KotlinSwiftInterfaceDefaultsBridge"

        fun hiddenSwiftName(swiftName: String): String = "__$swiftName"
        fun bridgeEnumName(swiftName: String): String = "_${swiftName}Bridge"

        fun buildInterfaceMirrorMap(
            interfaces: List<InterfaceDefaultsDecl>,
            swiftNames: Map<String, String>,
        ): Map<String, String> {
            if (interfaces.isEmpty()) return emptyMap()
            val simpleCounts = interfaces.groupingBy { it.simpleName }.eachCount()
            return buildMap {
                for (iface in interfaces) {
                    val swiftName = swiftNames.getValue(iface.fqName)
                    put(iface.fqName, swiftName)
                    put(iface.relativeQualifiedName, swiftName)
                    put(KotlinObjCNaming.exportedTypeName(iface.enclosingNames, iface.simpleName), swiftName)
                    if (simpleCounts[iface.simpleName] == 1) {
                        put(iface.simpleName, swiftName)
                    }
                }
            }
        }

        private val KOTLIN_BUILTINS = setOf(
            "Boolean", "Byte", "Short", "Int", "Long",
            "UByte", "UShort", "UInt", "ULong",
            "Float", "Double", "Char", "String",
            "Any", "Unit", "Nothing", "ByteArray",
            "List", "MutableList", "Set", "MutableSet", "Map", "MutableMap",
        )
        private val KOTLINX_DATETIME_TYPES = setOf("LocalDate", "LocalTime", "LocalDateTime", "TimeZone")
    }
}
