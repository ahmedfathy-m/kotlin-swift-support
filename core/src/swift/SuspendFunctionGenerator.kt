package com.fathy.kotlinswiftsupport.swift

import com.fathy.kotlinswiftsupport.PlatformBitSize
import com.fathy.kotlinswiftsupport.model.BridgedValueClassSpec
import com.fathy.kotlinswiftsupport.model.EitherTypeSpec
import com.fathy.kotlinswiftsupport.model.FlowKind
import com.fathy.kotlinswiftsupport.model.KDocIndex
import com.fathy.kotlinswiftsupport.model.KotlinTypeRef
import com.fathy.kotlinswiftsupport.model.SealedHierarchy
import com.fathy.kotlinswiftsupport.model.SealedKind
import com.fathy.kotlinswiftsupport.model.SuspendEitherStyle
import com.fathy.kotlinswiftsupport.model.SuspendFunctionDecl
import com.fathy.kotlinswiftsupport.model.SuspendFunctionOwner
import com.fathy.kotlinswiftsupport.model.SuspendOwnerKind
import com.fathy.kotlinswiftsupport.model.SuspendScanResult
import com.fathy.kotlinswiftsupport.parser.ResultThrowsParser
import com.fathy.kotlinswiftsupport.parser.SuspendFunctionParser
import com.fathy.kotlinswiftsupport.swift.DocCFormatter.appendDocComment

internal data class GeneratedSuspendArtifacts(
    val swiftFile: GeneratedSwiftFile?,
    val kotlinBridgeFileName: String,
    val kotlinBridgeContent: String?,
    val collectedErrorSwiftTypes: Set<String> = emptySet(),
    val usedKotlinSuspendError: Boolean = false,
    /** Maps `(ownerFqName, decl)` to its generated `KotlinSwiftSuspendBridge` method name for generic observable owners. */
    val genericBridgeIds: Map<Pair<String, SuspendFunctionDecl>, String> = emptyMap(),
)

private sealed interface SuspendReturnBridge {
    data object Standard : SuspendReturnBridge
    data class KotlinResult(val successType: KotlinTypeRef?) : SuspendReturnBridge
    data class Either(
        val failureType: KotlinTypeRef,
        val successType: KotlinTypeRef?,
        val eitherSpec: EitherTypeSpec,
    ) : SuspendReturnBridge
}

private data class BridgedSuspendEntry(
    val owner: SuspendFunctionOwner,
    val fn: SuspendFunctionDecl,
    val bridgeId: String,
    val ownerSwiftName: String,
    val receiverSwiftExpr: String?,
    val receiverKotlinType: String?,
    val valueClassSpec: BridgedValueClassSpec? = null,
    val returnBridge: SuspendReturnBridge = SuspendReturnBridge.Standard,
    val extensionHeaderOverride: String? = null,
)

private data class ExtensionReceiverSwiftTarget(
    val markName: String,
    val extensionHeader: String,
    val canonicalKey: String,
    val isNullable: Boolean,
    val receiverSwiftExpr: String,
    val receiverKotlinType: String,
    val foundationKind: FoundationTypeKind? = null,
)

internal class SuspendFunctionGenerator(
    private val objcPrefix: String = "IosApp",
    private val bitSize: PlatformBitSize = PlatformBitSize.BITS_64,
    private val refinePrimitives: Boolean = true,
    private val generateDefaultArgs: Boolean = true,
    private val flowsEnabled: Boolean = true,
    private val foundationConfig: FoundationConfig = FoundationConfig.DEFAULT,
    private val foundationExcludes: Set<String> = emptySet(),
    private val stripDoPrefix: Boolean = true,
    private val cleanNamingExcludes: Set<String> = emptySet(),
    private val bridgeTopLevelFacadeHide: Boolean = true,
    private val resultsAndThrowsEnabled: Boolean = false,
    private val eitherTypeNames: Set<String> = emptySet(),
    private val eitherTypeMap: Map<String, EitherTypeSpec> = emptyMap(),
    private val suspendEitherStyle: SuspendEitherStyle = SuspendEitherStyle.RESULT,
) {

    fun generate(
        scanResult: SuspendScanResult,
        hierarchies: List<SealedHierarchy> = emptyList(),
        interfaceNames: Set<String> = emptySet(),
        hiddenSealedEnumMap: Map<String, String> = emptyMap(),
        hiddenSealedSubtypeFqNames: Set<String> = emptySet(),
        hiddenKotlinEnumMap: Map<String, String> = emptyMap(),
        subtypeHiddenSwiftNames: Map<String, String> = emptyMap(),
        renamedTypeMap: Map<String, String> = emptyMap(),
        valueClassMap: Map<String, BridgedValueClassSpec> = emptyMap(),
        apiNotes: ApiNotesBuilder? = null,
        usedFoundationTypes: MutableSet<FoundationTypeKind>? = null,
        useKotlinxDatetimeInstant: Boolean = false,
        kdoc: KDocIndex = KDocIndex.EMPTY,
        observableAncestorsByFqName: Map<String, Set<String>> = emptyMap(),
    ): GeneratedSuspendArtifacts {
        val owners = scanResult.owners.filter { owner ->
            when (owner.kind) {
                SuspendOwnerKind.VALUE_CLASS -> valueClassMap.containsKey(owner.fqName)
                SuspendOwnerKind.CLASS_OR_OBJECT,
                SuspendOwnerKind.INTERFACE,
                -> owner.fqName !in hiddenSealedSubtypeFqNames
                else -> true
            }
        }

        if (owners.isEmpty()) {
            return GeneratedSuspendArtifacts(
                swiftFile = null,
                kotlinBridgeFileName = KOTLIN_BRIDGE_FILE_NAME,
                kotlinBridgeContent = null,
            )
        }

        // Track non-generic owners that emit Swift wrappers for (name, arity) so subclasses overriding
        // a scanned non-generic base class/interface hide their Obj-C selector without duplicating
        // a Swift extension method (Swift forbids overriding non-@objc extension declarations).
        val declaredByNonGenericOwner = mutableMapOf<String, MutableSet<Pair<String, Int>>>()
        val declaredByGenericOwner = mutableMapOf<String, MutableSet<Pair<String, Int>>>()
        for (owner in owners) {
            if (owner.kind == SuspendOwnerKind.TOP_LEVEL) continue
            val targetMap = if (owner.isGeneric) declaredByGenericOwner else declaredByNonGenericOwner
            val set = targetMap.getOrPut(owner.fqName) { mutableSetOf() }
            for (fn in owner.functions) {
                if (!fn.isOverride && fn.extensionPackageName == null) {
                    set += fn.name to fn.params.size
                }
            }
        }

        val bridgeIdCounts = mutableMapOf<String, Int>()
        val hiddenBaseMethods = mutableSetOf<Pair<String, String>>()
        val bridgedByOwner = linkedMapOf<SuspendFunctionOwner, MutableList<BridgedSuspendEntry>>()
        val allBridgedEntries = mutableListOf<BridgedSuspendEntry>()
        val genericBridgeIds = linkedMapOf<Pair<String, SuspendFunctionDecl>, String>()
        val emittedExtensionReceiverSigs = mutableSetOf<String>()

        for (owner in owners) {
            val ownerFoundation = ownerFoundationConfig(owner)
            val extReceiverTarget = if (owner.kind == SuspendOwnerKind.EXTENSION_RECEIVER) {
                resolveExtensionReceiverTarget(
                    owner = owner,
                    scanResult = scanResult,
                    hierarchies = hierarchies,
                    hiddenSealedEnumMap = hiddenSealedEnumMap,
                    hiddenKotlinEnumMap = hiddenKotlinEnumMap,
                    renamedTypeMap = renamedTypeMap,
                    ownerFoundation = ownerFoundation,
                    useKotlinxDatetimeInstant = useKotlinxDatetimeInstant,
                ) ?: continue
            } else {
                null
            }
            val isHiddenSealed = owner.kind == SuspendOwnerKind.SEALED && owner.fqName in hiddenSealedEnumMap
            if (isHiddenSealed) {
                val hierarchy = hierarchies.firstOrNull { it.fqName == owner.fqName }
                if (hierarchy != null && !SealedEnumGenerator.canConformToSealed(hierarchy)) {
                    continue
                }
            }
            val isHiddenEnum = owner.kind == SuspendOwnerKind.ENUM && owner.fqName in hiddenKotlinEnumMap
            val vcSpec = if (owner.kind == SuspendOwnerKind.VALUE_CLASS) valueClassMap[owner.fqName] else null

            val ownerObjc = when (owner.kind) {
                SuspendOwnerKind.TOP_LEVEL -> "$objcPrefix${owner.facadeClassName}"
                else -> "$objcPrefix${KotlinObjCNaming.exportedTypeName(owner.enclosingNames, owner.simpleName)}"
            }
            val ownerSwiftName = when {
                extReceiverTarget != null -> extReceiverTarget.markName
                owner.kind == SuspendOwnerKind.TOP_LEVEL -> owner.facadeClassName
                isHiddenSealed -> hiddenSealedEnumMap[owner.fqName]!!
                isHiddenEnum -> hiddenKotlinEnumMap[owner.fqName]!!
                vcSpec != null -> vcSpec.swiftName
                else -> renamedTypeMap[owner.fqName]
                    ?: KotlinObjCNaming.exportedTypeName(owner.enclosingNames, owner.simpleName)
            }

            // Hide top-level `*Kt` facade completely if it only contains bridged suspend functions.
            val hideWholeTopLevelFacade = owner.kind == SuspendOwnerKind.TOP_LEVEL &&
                bridgeTopLevelFacadeHide &&
                !owner.hasOtherPublicTopLevel

            if (apiNotes != null && hideWholeTopLevelFacade) {
                apiNotes.hideType(
                    objcName = ownerObjc,
                    swiftName = "__${owner.facadeClassName}",
                    isProtocol = false,
                )
            }

            for (fn in owner.functions) {
                if (owner.kind == SuspendOwnerKind.SEALED && !isHiddenSealed && owner.isGeneric && fn.extensionPackageName != null) {
                    continue
                }
                if (extReceiverTarget != null) {
                    val swiftName = swiftFunctionName(fn, owner)
                    val sigKey = buildString {
                        append(extReceiverTarget.canonicalKey)
                        append(if (extReceiverTarget.isNullable) "?" else "")
                        append('.')
                        append(swiftName)
                        append('(')
                        fn.params.forEachIndexed { idx, p ->
                            val label = fn.swiftName?.parameterLabels?.getOrNull(idx) ?: p.name
                            val pType = mapSwift(p.type, owner, interfaceNames, hiddenSealedEnumMap, hiddenKotlinEnumMap, renamedTypeMap, valueClassMap)
                            append("$label:$pType,")
                        }
                        append(')')
                    }
                    if (!emittedExtensionReceiverSigs.add(sigKey)) continue
                    extReceiverTarget.foundationKind?.let { usedFoundationTypes?.add(it) }
                }

                // Always hide the raw Kotlin/Native Obj-C completionHandler method on visible types
                // (including override subclasses so the unhidden Obj-C overload doesn't leak).
                // Top-level extension functions live on `*Kt` rather than as instance methods on the receiver.
                if (apiNotes != null && !isHiddenSealed && !isHiddenEnum && vcSpec == null && !hideWholeTopLevelFacade && fn.extensionPackageName == null) {
                    val (selector, completionLabel) = KotlinObjCNaming.suspendObjcSelector(fn.name, fn.params.map { it.name })
                    val swiftParams = (fn.params.map { it.name } + completionLabel).joinToString("") { "$it:" }
                    val targetObjc = fn.declaringOwnerObjcSuffix?.let { "$objcPrefix$it" } ?: ownerObjc
                    val targetIsProtocol = if (fn.declaringOwnerFqName != null) fn.declaringOwnerIsInterface else owner.isInterface
                    if (fn.declaringOwnerFqName == null || hiddenBaseMethods.add(targetObjc to selector)) {
                        apiNotes.hideMethod(
                            ownerObjcName = targetObjc,
                            isProtocol = targetIsProtocol,
                            selector = selector,
                            swiftName = "__${fn.name}($swiftParams)",
                            methodKind = if (owner.kind == SuspendOwnerKind.TOP_LEVEL) "Class" else "Instance",
                        )
                    }
                }

                // Skip emitting a duplicate Swift extension for overrides already emitted on a scanned
                // non-generic base class/interface, or on a traced generic `@Observable` ancestor.
                if (fn.isOverride && (
                        hasNonGenericAncestorDeclaring(owner.fqName, fn.name, fn.params.size, scanResult.supertypeMap, declaredByNonGenericOwner) ||
                            observableAncestorsByFqName[owner.fqName].orEmpty().any { ancFq ->
                                declaredByGenericOwner[ancFq]?.contains(fn.name to fn.params.size) == true
                            }
                        )
                ) {
                    continue
                }

                val ownerIdPart = when (owner.kind) {
                    SuspendOwnerKind.TOP_LEVEL -> owner.fileNameStem.replaceFirstChar { it.uppercaseChar() }
                    else -> KotlinObjCNaming.exportedTypeName(owner.enclosingNames, owner.simpleName)
                }.replace(Regex("[^A-Za-z0-9_]"), "_")
                val baseBridgeId = "s_${ownerIdPart}_${fn.name.replace(Regex("[^A-Za-z0-9_]"), "_")}"
                val count = bridgeIdCounts.merge(baseBridgeId, 1, Int::plus)!!
                val bridgeId = if (count == 1) baseBridgeId else "${baseBridgeId}_$count"

                val receiverSwiftExpr = when {
                    extReceiverTarget != null -> extReceiverTarget.receiverSwiftExpr
                    owner.kind == SuspendOwnerKind.TOP_LEVEL -> null
                    isHiddenSealed -> "self.sealedValue"
                    isHiddenEnum -> "self.kotlinValue"
                    vcSpec != null -> SwiftValueBridge.swiftToKotlinExpr(
                        expr = "rawValue",
                        typeRef = vcSpec.decl.underlyingType,
                        bitSize = bitSize,
                        refinePrimitives = refinePrimitives,
                        hiddenEnumMap = hiddenSealedEnumMap,
                        subtypeHiddenSwiftNames = subtypeHiddenSwiftNames,
                        hiddenKotlinEnumMap = hiddenKotlinEnumMap,
                        foundationConfig = foundationConfig,
                        valueClassMap = valueClassMap,
                    )
                    owner.isGeneric && !owner.isInterface -> {
                        val erasedClass = "$ownerSwiftName<${owner.typeParameters.joinToString(", ") { "AnyObject" }}>"
                        "(self as! $erasedClass)"
                    }
                    else -> "self"
                }

                val receiverKotlinType = when {
                    extReceiverTarget != null -> extReceiverTarget.receiverKotlinType
                    owner.kind == SuspendOwnerKind.TOP_LEVEL -> null
                    vcSpec != null -> resolveKotlinType(
                        typeRef = vcSpec.decl.underlyingType,
                        owner = owner,
                        scanResult = scanResult,
                        useKotlinxDatetimeInstant = useKotlinxDatetimeInstant,
                    )
                    owner.isGeneric -> {
                        val stars = owner.typeParameters.joinToString(", ", prefix = "<", postfix = ">") { "*" }
                        "${owner.fqName}$stars"
                    }
                    else -> owner.fqName
                }

                val returnBridge = effectiveReturnBridge(
                    fn = fn,
                    owner = owner,
                    scanResult = scanResult,
                    interfaceNames = interfaceNames,
                    hiddenSealedEnumMap = hiddenSealedEnumMap,
                    hiddenKotlinEnumMap = hiddenKotlinEnumMap,
                    renamedTypeMap = renamedTypeMap,
                    valueClassMap = valueClassMap,
                )
                val entry = BridgedSuspendEntry(
                    owner = owner,
                    fn = fn,
                    bridgeId = bridgeId,
                    ownerSwiftName = ownerSwiftName,
                    receiverSwiftExpr = receiverSwiftExpr,
                    receiverKotlinType = receiverKotlinType,
                    valueClassSpec = vcSpec,
                    returnBridge = returnBridge,
                    extensionHeaderOverride = extReceiverTarget?.extensionHeader,
                )
                bridgedByOwner.getOrPut(owner) { mutableListOf() } += entry
                allBridgedEntries += entry
                if (fn.usesOwnerTypeParams) {
                    genericBridgeIds[owner.fqName to fn] = bridgeId
                }
            }
        }

        if (allBridgedEntries.isEmpty()) {
            return GeneratedSuspendArtifacts(
                swiftFile = null,
                kotlinBridgeFileName = KOTLIN_BRIDGE_FILE_NAME,
                kotlinBridgeContent = null,
            )
        }

        val collectedErrorSwiftTypes = linkedSetOf<String>()
        var usedKotlinSuspendError = false
        for (entry in allBridgedEntries) {
            val rb = entry.returnBridge
            if (rb is SuspendReturnBridge.Either) {
                val failureSwift = KotlinObjCNaming.mapTypeToSwift(
                    typeRef = rb.failureType,
                    parentTypeParamNames = emptySet(),
                    interfaceNames = interfaceNames,
                    hiddenSealedEnumMap = hiddenSealedEnumMap,
                    hiddenKotlinEnumMap = hiddenKotlinEnumMap,
                    bitSize = bitSize,
                    unboxPrimitives = refinePrimitives,
                    foundationConfig = ownerFoundationConfig(entry.owner),
                    renamedTypeMap = renamedTypeMap,
                    valueClassMap = valueClassMap,
                )
                if (ResultThrowsGenerator.canConformToSwiftError(failureSwift)) {
                    collectedErrorSwiftTypes += failureSwift
                }
                if (suspendEitherStyle == SuspendEitherStyle.TYPED_THROWS) {
                    usedKotlinSuspendError = true
                }
            }
        }

        val swiftContent = renderSwiftFile(
            bridgedByOwner = bridgedByOwner,
            hierarchies = hierarchies,
            interfaceNames = interfaceNames,
            hiddenSealedEnumMap = hiddenSealedEnumMap,
            hiddenKotlinEnumMap = hiddenKotlinEnumMap,
            subtypeHiddenSwiftNames = subtypeHiddenSwiftNames,
            renamedTypeMap = renamedTypeMap,
            valueClassMap = valueClassMap,
            usedFoundationTypes = usedFoundationTypes,
            includeTypedAwaitHelper = usedKotlinSuspendError,
            kdoc = kdoc,
        )

        val kotlinBridgeContent = renderKotlinBridge(
            entries = allBridgedEntries,
            scanResult = scanResult,
            useKotlinxDatetimeInstant = useKotlinxDatetimeInstant,
        )

        return GeneratedSuspendArtifacts(
            swiftFile = GeneratedSwiftFile(fileName = SWIFT_FILE_NAME, content = swiftContent),
            kotlinBridgeFileName = KOTLIN_BRIDGE_FILE_NAME,
            kotlinBridgeContent = kotlinBridgeContent,
            collectedErrorSwiftTypes = collectedErrorSwiftTypes,
            usedKotlinSuspendError = usedKotlinSuspendError,
            genericBridgeIds = genericBridgeIds,
        )
    }

    /**
     * [classifyReturnBridge], falling back to the standard bridge when an `Either` failure type can't
     * conform to Swift `Error` (`Result<T, E>` / `throws(KotlinSuspendError<E>)` require `E: Error`).
     */
    private fun effectiveReturnBridge(
        fn: SuspendFunctionDecl,
        owner: SuspendFunctionOwner,
        scanResult: SuspendScanResult,
        interfaceNames: Set<String>,
        hiddenSealedEnumMap: Map<String, String>,
        hiddenKotlinEnumMap: Map<String, String>,
        renamedTypeMap: Map<String, String>,
        valueClassMap: Map<String, BridgedValueClassSpec>,
    ): SuspendReturnBridge {
        val rb = classifyReturnBridge(fn.returnType, owner, scanResult)
        if (rb !is SuspendReturnBridge.Either) return rb
        val ownerTpSet = if (fn.usesOwnerTypeParams) owner.typeParameters.toSet() else emptySet()
        if (ownerTpSet.isNotEmpty() && KotlinObjCNaming.containsTypeParam(rb.failureType, ownerTpSet)) {
            return SuspendReturnBridge.Standard
        }
        val failureSwift = mapSwift(rb.failureType, owner, interfaceNames, hiddenSealedEnumMap, hiddenKotlinEnumMap, renamedTypeMap, valueClassMap)
        return if (ResultThrowsGenerator.canConformToSwiftError(failureSwift)) rb else SuspendReturnBridge.Standard
    }

    private fun mapSwift(
        typeRef: KotlinTypeRef,
        owner: SuspendFunctionOwner,
        interfaceNames: Set<String>,
        hiddenSealedEnumMap: Map<String, String>,
        hiddenKotlinEnumMap: Map<String, String>,
        renamedTypeMap: Map<String, String>,
        valueClassMap: Map<String, BridgedValueClassSpec>,
        insideSwiftGeneric: Boolean = false,
        parentTypeParamNames: Set<String> = emptySet(),
    ): String = KotlinObjCNaming.mapTypeToSwift(
        typeRef = typeRef,
        parentTypeParamNames = parentTypeParamNames,
        interfaceNames = interfaceNames,
        hiddenSealedEnumMap = hiddenSealedEnumMap,
        hiddenKotlinEnumMap = hiddenKotlinEnumMap,
        insideSwiftGeneric = insideSwiftGeneric,
        bitSize = bitSize,
        unboxPrimitives = refinePrimitives,
        foundationConfig = ownerFoundationConfig(owner),
        renamedTypeMap = renamedTypeMap,
        valueClassMap = valueClassMap,
    )

    /** Swift base name of the wrapper [generate] emits for [fn] (`@SwiftName`, ARC `do*` cleanup). */
    internal fun swiftFunctionName(fn: SuspendFunctionDecl, owner: SuspendFunctionOwner): String {
        val allowStripDoPrefix = stripDoPrefix && !isExcluded(owner, cleanNamingExcludes)
        val raw = when {
            fn.swiftName != null -> fn.swiftName.baseName
            allowStripDoPrefix && fn.name != "init" -> fn.name
            else -> KotlinObjCNaming.objcMethodName(fn.name)
        }
        return KotlinObjCNaming.escapeSwiftIdentifier(raw)
    }

    /**
     * The effects and return clause of the wrapper [generate] emits for [fn], e.g. `async throws`,
     * `async throws -> Result<Receipt, CheckoutError>`, or `async throws(KotlinSuspendError<E>) -> T`.
     */
    internal fun swiftEffectsAndReturn(
        fn: SuspendFunctionDecl,
        owner: SuspendFunctionOwner,
        scanResult: SuspendScanResult,
        interfaceNames: Set<String>,
        hiddenSealedEnumMap: Map<String, String>,
        hiddenKotlinEnumMap: Map<String, String>,
        renamedTypeMap: Map<String, String>,
        valueClassMap: Map<String, BridgedValueClassSpec>,
    ): String {
        val ownerTpSet = if (fn.usesOwnerTypeParams) owner.typeParameters.toSet() else emptySet()
        fun map(t: KotlinTypeRef, generic: Boolean) =
            mapSwift(t, owner, interfaceNames, hiddenSealedEnumMap, hiddenKotlinEnumMap, renamedTypeMap, valueClassMap, generic, ownerTpSet)
        return when (val rb = effectiveReturnBridge(fn, owner, scanResult, interfaceNames, hiddenSealedEnumMap, hiddenKotlinEnumMap, renamedTypeMap, valueClassMap)) {
            is SuspendReturnBridge.KotlinResult ->
                "async throws -> Result<${rb.successType?.let { map(it, true) } ?: "Void"}, any Error>"
            is SuspendReturnBridge.Either -> {
                val failure = map(rb.failureType, false)
                if (suspendEitherStyle == SuspendEitherStyle.TYPED_THROWS) {
                    "async throws(KotlinSuspendError<$failure>)" + (rb.successType?.let { " -> ${map(it, false)}" } ?: "")
                } else {
                    "async throws -> Result<${rb.successType?.let { map(it, true) } ?: "Void"}, $failure>"
                }
            }
            SuspendReturnBridge.Standard -> {
                val rt = fn.returnType
                val flow = rt?.let { detectFlowReturn(it) }
                when {
                    rt == null -> "async throws"
                    flow != null -> "async throws -> ${flow.first.swiftTypeName}<${map(flow.second, true)}>"
                    else -> "async throws -> ${map(rt, false)}"
                }
            }
        }
    }

    private fun classifyReturnBridge(
        returnType: KotlinTypeRef?,
        owner: SuspendFunctionOwner,
        scanResult: SuspendScanResult,
    ): SuspendReturnBridge {
        if (!resultsAndThrowsEnabled || returnType == null) return SuspendReturnBridge.Standard
        if (ResultThrowsParser.isKotlinResultType(returnType)) {
            val inner = returnType.typeArguments[0].takeUnless { it.name == "Unit" && !it.isNullable }
            return SuspendReturnBridge.KotlinResult(successType = inner)
        }
        if (ResultThrowsParser.isConfiguredEitherType(returnType, eitherTypeNames)) {
            val failure = returnType.typeArguments[0]
            val success = returnType.typeArguments[1]
            if (!failure.isNullable) {
                val resolvedEither = SuspendFunctionParser.resolveTypeFqName(
                    raw = returnType.name,
                    packageName = owner.packageName,
                    enclosingNames = owner.enclosingNames,
                    imports = owner.imports,
                    wildcardImports = owner.wildcardImports,
                    knownTypeFqNames = scanResult.knownTypeFqNames,
                    knownTypesBySimple = scanResult.knownTypesBySimpleName,
                )
                val spec = eitherTypeMap[resolvedEither]
                    ?: eitherTypeMap[returnType.name]
                    ?: eitherTypeMap[returnType.name.substringAfterLast('.')]
                if (spec != null) {
                    return SuspendReturnBridge.Either(
                        failureType = failure,
                        successType = success.takeUnless { it.name == "Unit" && !it.isNullable },
                        eitherSpec = spec,
                    )
                }
            }
        }
        return SuspendReturnBridge.Standard
    }

    private fun hasNonGenericAncestorDeclaring(
        ownerFqName: String,
        funName: String,
        arity: Int,
        supertypeMap: Map<String, List<String>>,
        declaredByNonGenericOwner: Map<String, Set<Pair<String, Int>>>,
    ): Boolean {
        val visited = mutableSetOf(ownerFqName)
        val queue = ArrayDeque<String>()
        supertypeMap[ownerFqName]?.forEach { queue.addLast(it) }
        while (queue.isNotEmpty()) {
            val current = queue.removeFirst()
            if (!visited.add(current)) continue
            if (declaredByNonGenericOwner[current]?.contains(funName to arity) == true) {
                return true
            }
            supertypeMap[current]?.forEach { queue.addLast(it) }
        }
        return false
    }

    private fun renderSwiftFile(
        bridgedByOwner: Map<SuspendFunctionOwner, List<BridgedSuspendEntry>>,
        hierarchies: List<SealedHierarchy>,
        interfaceNames: Set<String>,
        hiddenSealedEnumMap: Map<String, String>,
        hiddenKotlinEnumMap: Map<String, String>,
        subtypeHiddenSwiftNames: Map<String, String>,
        renamedTypeMap: Map<String, String>,
        valueClassMap: Map<String, BridgedValueClassSpec>,
        usedFoundationTypes: MutableSet<FoundationTypeKind>?,
        includeTypedAwaitHelper: Boolean,
        kdoc: KDocIndex,
    ): String = buildString {
        appendLine("// Generated by kotlin-swift-support. Do not edit manually.")
        appendLine("import Foundation")
        appendLine()
        append(renderSuspendRuntime(includeTypedAwaitHelper))

        for ((owner, allEntries) in bridgedByOwner) {
            val entries = allEntries.filterNot { it.fn.usesOwnerTypeParams }
            if (entries.isEmpty()) continue
            val ownerFoundation = ownerFoundationConfig(owner)
            val allowStripDoPrefix = stripDoPrefix && !isExcluded(owner, cleanNamingExcludes)
            val defaultTranslator = SwiftDefaultValueTranslator(
                bitSize = bitSize,
                refinePrimitives = refinePrimitives,
                hiddenSealedEnumMap = hiddenSealedEnumMap,
                hiddenKotlinEnumMap = hiddenKotlinEnumMap,
                hierarchies = hierarchies,
                foundationConfig = ownerFoundation,
                renamedTypeMap = renamedTypeMap,
                valueClassMap = valueClassMap,
            )

            appendLine()
            val ownerSwiftName = entries.first().ownerSwiftName
            appendLine("// MARK: - $ownerSwiftName")
            appendLine()

            when {
                owner.kind == SuspendOwnerKind.TOP_LEVEL -> {
                    for ((index, entry) in entries.withIndex()) {
                        if (index > 0) appendLine()
                        appendDocComment(kdoc.topLevelFunctionDoc(owner.fileNameStem, entry.fn.name, entry.fn.params.size))
                        appendSwiftFunction(
                            entry = entry,
                            indent = "",
                            visibilityPrefix = "public ",
                            allowStripDoPrefix = allowStripDoPrefix,
                            interfaceNames = interfaceNames,
                            hiddenSealedEnumMap = hiddenSealedEnumMap,
                            hiddenKotlinEnumMap = hiddenKotlinEnumMap,
                            subtypeHiddenSwiftNames = subtypeHiddenSwiftNames,
                            renamedTypeMap = renamedTypeMap,
                            valueClassMap = valueClassMap,
                            defaultTranslator = defaultTranslator,
                            ownerFoundation = ownerFoundation,
                            usedFoundationTypes = usedFoundationTypes,
                        )
                    }
                }
                owner.kind == SuspendOwnerKind.EXTENSION_RECEIVER -> {
                    val header = entries.first().extensionHeaderOverride ?: "public extension $ownerSwiftName"
                    appendLine("$header {")
                    for ((index, entry) in entries.withIndex()) {
                        if (index > 0) appendLine()
                        appendSwiftFunction(
                            entry = entry,
                            indent = "    ",
                            visibilityPrefix = "",
                            allowStripDoPrefix = allowStripDoPrefix,
                            interfaceNames = interfaceNames,
                            hiddenSealedEnumMap = hiddenSealedEnumMap,
                            hiddenKotlinEnumMap = hiddenKotlinEnumMap,
                            subtypeHiddenSwiftNames = subtypeHiddenSwiftNames,
                            renamedTypeMap = renamedTypeMap,
                            valueClassMap = valueClassMap,
                            defaultTranslator = defaultTranslator,
                            ownerFoundation = ownerFoundation,
                            usedFoundationTypes = usedFoundationTypes,
                        )
                    }
                    appendLine("}")
                }
                owner.isGeneric && !owner.isInterface && owner.kind != SuspendOwnerKind.SEALED -> {
                    val protocolName = "_${ownerSwiftName}SuspendRefined"
                    appendLine("public protocol $protocolName {}")
                    appendLine("extension $ownerSwiftName: $protocolName {}")
                    appendLine("public extension $protocolName {")
                    for ((index, entry) in entries.withIndex()) {
                        if (index > 0) appendLine()
                        val fnDoc = listOfNotNull(owner.fqName, entry.fn.declaringOwnerFqName).distinct()
                            .firstNotNullOfOrNull { kdoc.functionDoc(it, entry.fn.name, entry.fn.params.size) }
                        appendDocComment(fnDoc, indent = "    ")
                        appendSwiftFunction(
                            entry = entry,
                            indent = "    ",
                            visibilityPrefix = "",
                            allowStripDoPrefix = allowStripDoPrefix,
                            interfaceNames = interfaceNames,
                            hiddenSealedEnumMap = hiddenSealedEnumMap,
                            hiddenKotlinEnumMap = hiddenKotlinEnumMap,
                            subtypeHiddenSwiftNames = subtypeHiddenSwiftNames,
                            renamedTypeMap = renamedTypeMap,
                            valueClassMap = valueClassMap,
                            defaultTranslator = defaultTranslator,
                            ownerFoundation = ownerFoundation,
                            usedFoundationTypes = usedFoundationTypes,
                        )
                    }
                    appendLine("}")
                }
                else -> {
                    appendLine("public extension $ownerSwiftName {")
                    for ((index, entry) in entries.withIndex()) {
                        if (index > 0) appendLine()
                        val fnDoc = listOfNotNull(owner.fqName, entry.fn.declaringOwnerFqName).distinct()
                            .firstNotNullOfOrNull { kdoc.functionDoc(it, entry.fn.name, entry.fn.params.size) }
                        appendDocComment(fnDoc, indent = "    ")
                        appendSwiftFunction(
                            entry = entry,
                            indent = "    ",
                            visibilityPrefix = "",
                            allowStripDoPrefix = allowStripDoPrefix,
                            interfaceNames = interfaceNames,
                            hiddenSealedEnumMap = hiddenSealedEnumMap,
                            hiddenKotlinEnumMap = hiddenKotlinEnumMap,
                            subtypeHiddenSwiftNames = subtypeHiddenSwiftNames,
                            renamedTypeMap = renamedTypeMap,
                            valueClassMap = valueClassMap,
                            defaultTranslator = defaultTranslator,
                            ownerFoundation = ownerFoundation,
                            usedFoundationTypes = usedFoundationTypes,
                        )
                    }
                    appendLine("}")
                }
            }
        }
    }

    private fun renderSuspendRuntime(includeTypedAwaitHelper: Boolean): String {
        val failureExpr = if (resultsAndThrowsEnabled) "error" else "error.asError()"
        val typedHelper = if (includeTypedAwaitHelper) {
            """

        private final class _KotlinTypedSuspendState<Value, Failure: Error>: @unchecked Sendable {
            private let lock = NSLock()
            private var continuation: CheckedContinuation<Result<Value, KotlinSuspendError<Failure>>, Never>?
            private var pendingResult: Result<Value, KotlinSuspendError<Failure>>?
            private var handle: KotlinSwiftSuspendHandle?
            private var cancelRequested = false
            private var settled = false

            func setContinuation(_ cont: CheckedContinuation<Result<Value, KotlinSuspendError<Failure>>, Never>) {
                lock.lock()
                if let result = pendingResult {
                    pendingResult = nil
                    lock.unlock()
                    cont.resume(returning: result)
                    return
                }
                continuation = cont
                lock.unlock()
            }

            func setHandle(_ handle: KotlinSwiftSuspendHandle) {
                lock.lock()
                if settled {
                    lock.unlock()
                    return
                }
                if cancelRequested {
                    lock.unlock()
                    handle.cancel()
                    return
                }
                self.handle = handle
                lock.unlock()
            }

            func resolve(_ result: Result<Value, KotlinSuspendError<Failure>>) {
                lock.lock()
                if settled {
                    lock.unlock()
                    return
                }
                settled = true
                handle = nil
                if let cont = continuation {
                    continuation = nil
                    lock.unlock()
                    cont.resume(returning: result)
                } else {
                    pendingResult = result
                    lock.unlock()
                }
            }

            func requestCancel() {
                lock.lock()
                if cancelRequested || settled {
                    lock.unlock()
                    return
                }
                cancelRequested = true
                let h = handle
                handle = nil
                lock.unlock()
                h?.cancel()
            }
        }

        @inline(__always)
        internal func _kotlinSwiftAwaitTyped<Value, Failure: Error>(
            isolation: isolated (any Actor)? = #isolation,
            _ start: (
                _ onSuccess: @escaping (Value) -> Void,
                _ onDomainFailure: @escaping (Failure) -> Void,
                _ onFailure: @escaping (KotlinThrowable) -> Void,
                _ onCancelled: @escaping () -> Void
            ) -> KotlinSwiftSuspendHandle
        ) async throws(KotlinSuspendError<Failure>) -> Value {
            if Task.isCancelled {
                throw .cancelled
            }
            let state = _KotlinTypedSuspendState<Value, Failure>()
            let result = await withTaskCancellationHandler {
                await withCheckedContinuation { continuation in
                    state.setContinuation(continuation)
                    let handle = start(
                        { value in
                            state.resolve(.success(value))
                        },
                        { domainError in
                            state.resolve(.failure(.failure(domainError)))
                        },
                        { error in
                            state.resolve(.failure(.unexpected($failureExpr)))
                        },
                        {
                            state.resolve(.failure(.cancelled))
                        }
                    )
                    state.setHandle(handle)
                }
            } onCancel: {
                state.requestCancel()
            }
            return try result.get()
        }
            """.trimIndent() + "\n"
        } else {
            ""
        }
        return """
        // MARK: - Cancellable Kotlin Suspend Bridge Runtime

        extension KotlinSwiftSuspendHandle: @unchecked Sendable {}

        private final class _KotlinSuspendState<Value>: @unchecked Sendable {
            private let lock = NSLock()
            private var continuation: CheckedContinuation<Value, any Error>?
            private var pendingResult: Result<Value, any Error>?
            private var handle: KotlinSwiftSuspendHandle?
            private var cancelRequested = false
            private var settled = false

            func setContinuation(_ cont: CheckedContinuation<Value, any Error>) {
                lock.lock()
                if let result = pendingResult {
                    pendingResult = nil
                    lock.unlock()
                    cont.resume(with: result)
                    return
                }
                continuation = cont
                lock.unlock()
            }

            func setHandle(_ handle: KotlinSwiftSuspendHandle) {
                lock.lock()
                if settled {
                    lock.unlock()
                    return
                }
                if cancelRequested {
                    lock.unlock()
                    handle.cancel()
                    return
                }
                self.handle = handle
                lock.unlock()
            }

            func resolve(_ result: Result<Value, any Error>) {
                lock.lock()
                if settled {
                    lock.unlock()
                    return
                }
                settled = true
                handle = nil
                if let cont = continuation {
                    continuation = nil
                    lock.unlock()
                    cont.resume(with: result)
                } else {
                    pendingResult = result
                    lock.unlock()
                }
            }

            func requestCancel() {
                lock.lock()
                if cancelRequested || settled {
                    lock.unlock()
                    return
                }
                cancelRequested = true
                let h = handle
                handle = nil
                lock.unlock()
                h?.cancel()
            }
        }

        @inline(__always)
        internal func _kotlinSwiftAwait<Value>(
            isolation: isolated (any Actor)? = #isolation,
            _ start: (
                _ onSuccess: @escaping (Value) -> Void,
                _ onFailure: @escaping (KotlinThrowable) -> Void,
                _ onCancelled: @escaping () -> Void
            ) -> KotlinSwiftSuspendHandle
        ) async throws -> Value {
            if Task.isCancelled {
                throw CancellationError()
            }
            let state = _KotlinSuspendState<Value>()
            return try await withTaskCancellationHandler {
                try await withCheckedThrowingContinuation { continuation in
                    state.setContinuation(continuation)
                    let handle = start(
                        { value in
                            state.resolve(.success(value))
                        },
                        { error in
                            state.resolve(.failure($failureExpr))
                        },
                        {
                            state.resolve(.failure(CancellationError()))
                        }
                    )
                    state.setHandle(handle)
                }
            } onCancel: {
                state.requestCancel()
            }
        }
        """.trimIndent() + "\n" + typedHelper
    }

    /**
     * Renders a Swift `async throws` method directly on a generic `@Observable` superclass (or its
     * constrained `extension`), calling `KotlinSwiftSuspendBridge.shared.<bridgeId>(kssReceiver_: kotlinObject, ...)`.
     */
    internal fun renderGenericObservableMethod(
        decl: SuspendFunctionDecl,
        owner: SuspendFunctionOwner,
        bridgeId: String,
        scanResult: SuspendScanResult,
        hierarchies: List<SealedHierarchy>,
        interfaceNames: Set<String>,
        hiddenSealedEnumMap: Map<String, String>,
        hiddenKotlinEnumMap: Map<String, String>,
        subtypeHiddenSwiftNames: Map<String, String>,
        renamedTypeMap: Map<String, String>,
        valueClassMap: Map<String, BridgedValueClassSpec>,
        usedFoundationTypes: MutableSet<FoundationTypeKind>?,
        visibilityPrefix: String = "public ",
    ): String {
        val ownerFoundation = ownerFoundationConfig(owner)
        val allowStripDoPrefix = stripDoPrefix && !isExcluded(owner, cleanNamingExcludes)
        val defaultTranslator = SwiftDefaultValueTranslator(
            bitSize = bitSize,
            refinePrimitives = refinePrimitives,
            hiddenSealedEnumMap = hiddenSealedEnumMap,
            hiddenKotlinEnumMap = hiddenKotlinEnumMap,
            hierarchies = hierarchies,
            foundationConfig = ownerFoundation,
            renamedTypeMap = renamedTypeMap,
            valueClassMap = valueClassMap,
        )
        val returnBridge = effectiveReturnBridge(
            fn = decl,
            owner = owner,
            scanResult = scanResult,
            interfaceNames = interfaceNames,
            hiddenSealedEnumMap = hiddenSealedEnumMap,
            hiddenKotlinEnumMap = hiddenKotlinEnumMap,
            renamedTypeMap = renamedTypeMap,
            valueClassMap = valueClassMap,
        )
        val entry = BridgedSuspendEntry(
            owner = owner,
            fn = decl,
            bridgeId = bridgeId,
            ownerSwiftName = renamedTypeMap[owner.fqName]
                ?: KotlinObjCNaming.exportedTypeName(owner.enclosingNames, owner.simpleName),
            receiverSwiftExpr = "kotlinObject",
            receiverKotlinType = null,
            returnBridge = returnBridge,
        )
        return buildString {
            appendSwiftFunction(
                entry = entry,
                indent = "    ",
                visibilityPrefix = visibilityPrefix,
                allowStripDoPrefix = allowStripDoPrefix,
                interfaceNames = interfaceNames,
                hiddenSealedEnumMap = hiddenSealedEnumMap,
                hiddenKotlinEnumMap = hiddenKotlinEnumMap,
                subtypeHiddenSwiftNames = subtypeHiddenSwiftNames,
                renamedTypeMap = renamedTypeMap,
                valueClassMap = valueClassMap,
                defaultTranslator = defaultTranslator,
                ownerFoundation = ownerFoundation,
                usedFoundationTypes = usedFoundationTypes,
                ownerTypeParamNames = owner.typeParameters.toSet(),
            )
        }
    }

    private fun StringBuilder.appendSwiftFunction(
        entry: BridgedSuspendEntry,
        indent: String,
        visibilityPrefix: String,
        allowStripDoPrefix: Boolean,
        interfaceNames: Set<String>,
        hiddenSealedEnumMap: Map<String, String>,
        hiddenKotlinEnumMap: Map<String, String>,
        subtypeHiddenSwiftNames: Map<String, String>,
        renamedTypeMap: Map<String, String>,
        valueClassMap: Map<String, BridgedValueClassSpec>,
        defaultTranslator: SwiftDefaultValueTranslator,
        ownerFoundation: FoundationConfig,
        usedFoundationTypes: MutableSet<FoundationTypeKind>?,
        ownerTypeParamNames: Set<String> = emptySet(),
    ) {
        val fn = entry.fn
        if (usedFoundationTypes != null) {
            for (p in fn.params) {
                FoundationBridge.collectUsedTypes(p.type, ownerFoundation, usedFoundationTypes)
            }
            when (val rb = entry.returnBridge) {
                is SuspendReturnBridge.KotlinResult -> {
                    rb.successType?.let { FoundationBridge.collectUsedTypes(it, ownerFoundation, usedFoundationTypes) }
                }
                is SuspendReturnBridge.Either -> {
                    rb.successType?.let { FoundationBridge.collectUsedTypes(it, ownerFoundation, usedFoundationTypes) }
                    FoundationBridge.collectUsedTypes(rb.failureType, ownerFoundation, usedFoundationTypes)
                }
                SuspendReturnBridge.Standard -> {
                    fn.returnType?.let { rt ->
                        val flowInfo = detectFlowReturn(rt)
                        if (flowInfo != null) {
                            FoundationBridge.collectUsedTypes(flowInfo.second, ownerFoundation, usedFoundationTypes)
                        } else {
                            FoundationBridge.collectUsedTypes(rt, ownerFoundation, usedFoundationTypes)
                        }
                    }
                }
            }
        }

        val rawSwiftFunName = when {
            fn.swiftName != null -> fn.swiftName.baseName
            allowStripDoPrefix && fn.name != "init" -> fn.name
            else -> KotlinObjCNaming.objcMethodName(fn.name)
        }
        val swiftFunName = KotlinObjCNaming.escapeSwiftIdentifier(rawSwiftFunName)

        val paramsSig = TopLevelGenerator.formatSwiftFunctionParams(
            params = fn.params,
            customName = fn.swiftName,
            mapType = { typeRef ->
                KotlinObjCNaming.mapTypeToSwift(
                    typeRef = typeRef,
                    parentTypeParamNames = ownerTypeParamNames,
                    interfaceNames = interfaceNames,
                    hiddenSealedEnumMap = hiddenSealedEnumMap,
                    hiddenKotlinEnumMap = hiddenKotlinEnumMap,
                    bitSize = bitSize,
                    unboxPrimitives = refinePrimitives,
                    foundationConfig = ownerFoundation,
                    renamedTypeMap = renamedTypeMap,
                    valueClassMap = valueClassMap,
                )
            },
            translateDefault = { p ->
                if (generateDefaultArgs) defaultTranslator.translate(p.rawDefaultExpr, p.type) else null
            },
        )

        val bridgeArgs = mutableListOf<String>()
        if (entry.receiverSwiftExpr != null) {
            bridgeArgs += "kssReceiver_: ${entry.receiverSwiftExpr}"
        }
        for (p in fn.params) {
            val pName = KotlinObjCNaming.escapeSwiftIdentifier(p.name)
            val argExpr = SwiftValueBridge.swiftToKotlinExpr(
                expr = pName,
                typeRef = p.type,
                bitSize = bitSize,
                refinePrimitives = refinePrimitives,
                hiddenEnumMap = hiddenSealedEnumMap,
                subtypeHiddenSwiftNames = subtypeHiddenSwiftNames,
                hiddenKotlinEnumMap = hiddenKotlinEnumMap,
                foundationConfig = ownerFoundation,
                valueClassMap = valueClassMap,
                ownerTypeParamNames = ownerTypeParamNames,
            )
            bridgeArgs += "$pName: $argExpr"
        }

        val isolationParamName = if (fn.params.any { it.name == "isolation" }) "_kssIsolation" else "isolation"
        val isolationParamDecl = "$isolationParamName: isolated (any Actor)? = #isolation"
        val fullParamsSig = if (paramsSig.isEmpty()) isolationParamDecl else "$paramsSig, $isolationParamDecl"

        when (val rb = entry.returnBridge) {
            is SuspendReturnBridge.KotlinResult -> {
                val swiftValueType = rb.successType?.let {
                    KotlinObjCNaming.mapTypeToSwift(
                        typeRef = it,
                        parentTypeParamNames = ownerTypeParamNames,
                        interfaceNames = interfaceNames,
                        hiddenSealedEnumMap = hiddenSealedEnumMap,
                        hiddenKotlinEnumMap = hiddenKotlinEnumMap,
                        insideSwiftGeneric = true,
                        bitSize = bitSize,
                        unboxPrimitives = refinePrimitives,
                        foundationConfig = ownerFoundation,
                        renamedTypeMap = renamedTypeMap,
                        valueClassMap = valueClassMap,
                    )
                } ?: "Void"
                val onSuccessClosure = if (rb.successType == null) {
                    "{ _kssSuccess(.success(())) }"
                } else {
                    val converted = convertCallbackReturnValue(
                        expr = "_kssRaw",
                        returnType = rb.successType,
                        hiddenSealedEnumMap = hiddenSealedEnumMap,
                        hiddenKotlinEnumMap = hiddenKotlinEnumMap,
                        ownerFoundation = ownerFoundation,
                        valueClassMap = valueClassMap,
                        ownerTypeParamNames = ownerTypeParamNames,
                    )
                    "{ _kssRaw in _kssSuccess(.success($converted)) }"
                }
                bridgeArgs += "kssOnSuccess_: $onSuccessClosure"
                bridgeArgs += "kssOnResultFailure_: { _kssErr in _kssSuccess(.failure(_kssErr)) }"
                bridgeArgs += "kssOnFailure_: _kssFailure"
                bridgeArgs += "kssOnCancelled_: _kssCancelled"

                appendLine("${indent}${visibilityPrefix}func $swiftFunName($fullParamsSig) async throws -> Result<$swiftValueType, any Error> {")
                appendLine("$indent    try await _kotlinSwiftAwait(isolation: $isolationParamName) { _kssSuccess, _kssFailure, _kssCancelled in")
                appendLine("$indent        KotlinSwiftSuspendBridge.shared.${entry.bridgeId}(")
                for ((i, arg) in bridgeArgs.withIndex()) {
                    val comma = if (i < bridgeArgs.lastIndex) "," else ""
                    appendLine("$indent            $arg$comma")
                }
                appendLine("$indent        )")
                appendLine("$indent    }")
                appendLine("$indent}")
            }
            is SuspendReturnBridge.Either -> {
                val swiftValueType = rb.successType?.let {
                    KotlinObjCNaming.mapTypeToSwift(
                        typeRef = it,
                        parentTypeParamNames = ownerTypeParamNames,
                        interfaceNames = interfaceNames,
                        hiddenSealedEnumMap = hiddenSealedEnumMap,
                        hiddenKotlinEnumMap = hiddenKotlinEnumMap,
                        insideSwiftGeneric = suspendEitherStyle == SuspendEitherStyle.RESULT,
                        bitSize = bitSize,
                        unboxPrimitives = refinePrimitives,
                        foundationConfig = ownerFoundation,
                        renamedTypeMap = renamedTypeMap,
                        valueClassMap = valueClassMap,
                    )
                } ?: "Void"
                val swiftFailureType = KotlinObjCNaming.mapTypeToSwift(
                    typeRef = rb.failureType,
                    parentTypeParamNames = ownerTypeParamNames,
                    interfaceNames = interfaceNames,
                    hiddenSealedEnumMap = hiddenSealedEnumMap,
                    hiddenKotlinEnumMap = hiddenKotlinEnumMap,
                    bitSize = bitSize,
                    unboxPrimitives = refinePrimitives,
                    foundationConfig = ownerFoundation,
                    renamedTypeMap = renamedTypeMap,
                    valueClassMap = valueClassMap,
                )
                val errConverted = convertCallbackReturnValue(
                    expr = "_kssErr",
                    returnType = rb.failureType,
                    hiddenSealedEnumMap = hiddenSealedEnumMap,
                    hiddenKotlinEnumMap = hiddenKotlinEnumMap,
                    ownerFoundation = ownerFoundation,
                    valueClassMap = valueClassMap,
                    ownerTypeParamNames = ownerTypeParamNames,
                )
                if (suspendEitherStyle == SuspendEitherStyle.TYPED_THROWS) {
                    val onSuccessClosure = if (rb.successType == null) {
                        "{ _kssSuccess(()) }"
                    } else {
                        val converted = convertCallbackReturnValue(
                            expr = "_kssRaw",
                            returnType = rb.successType,
                            hiddenSealedEnumMap = hiddenSealedEnumMap,
                            hiddenKotlinEnumMap = hiddenKotlinEnumMap,
                            ownerFoundation = ownerFoundation,
                            valueClassMap = valueClassMap,
                            ownerTypeParamNames = ownerTypeParamNames,
                        )
                        "{ _kssRaw in _kssSuccess($converted) }"
                    }
                    bridgeArgs += "kssOnSuccess_: $onSuccessClosure"
                    bridgeArgs += "kssOnResultFailure_: { _kssErr in _kssDomainFailure($errConverted) }"
                    bridgeArgs += "kssOnFailure_: _kssFailure"
                    bridgeArgs += "kssOnCancelled_: _kssCancelled"

                    val retSig = if (rb.successType == null) "" else " -> $swiftValueType"
                    appendLine("${indent}${visibilityPrefix}func $swiftFunName($fullParamsSig) async throws(KotlinSuspendError<$swiftFailureType>)$retSig {")
                    appendLine("$indent    try await _kotlinSwiftAwaitTyped(isolation: $isolationParamName) { _kssSuccess, _kssDomainFailure, _kssFailure, _kssCancelled in")
                    appendLine("$indent        KotlinSwiftSuspendBridge.shared.${entry.bridgeId}(")
                    for ((i, arg) in bridgeArgs.withIndex()) {
                        val comma = if (i < bridgeArgs.lastIndex) "," else ""
                        appendLine("$indent            $arg$comma")
                    }
                    appendLine("$indent        )")
                    appendLine("$indent    }")
                    appendLine("$indent}")
                } else {
                    val onSuccessClosure = if (rb.successType == null) {
                        "{ _kssSuccess(.success(())) }"
                    } else {
                        val converted = convertCallbackReturnValue(
                            expr = "_kssRaw",
                            returnType = rb.successType,
                            hiddenSealedEnumMap = hiddenSealedEnumMap,
                            hiddenKotlinEnumMap = hiddenKotlinEnumMap,
                            ownerFoundation = ownerFoundation,
                            valueClassMap = valueClassMap,
                            ownerTypeParamNames = ownerTypeParamNames,
                        )
                        "{ _kssRaw in _kssSuccess(.success($converted)) }"
                    }
                    bridgeArgs += "kssOnSuccess_: $onSuccessClosure"
                    bridgeArgs += "kssOnResultFailure_: { _kssErr in _kssSuccess(.failure($errConverted)) }"
                    bridgeArgs += "kssOnFailure_: _kssFailure"
                    bridgeArgs += "kssOnCancelled_: _kssCancelled"

                    appendLine("${indent}${visibilityPrefix}func $swiftFunName($fullParamsSig) async throws -> Result<$swiftValueType, $swiftFailureType> {")
                    appendLine("$indent    try await _kotlinSwiftAwait(isolation: $isolationParamName) { _kssSuccess, _kssFailure, _kssCancelled in")
                    appendLine("$indent        KotlinSwiftSuspendBridge.shared.${entry.bridgeId}(")
                    for ((i, arg) in bridgeArgs.withIndex()) {
                        val comma = if (i < bridgeArgs.lastIndex) "," else ""
                        appendLine("$indent            $arg$comma")
                    }
                    appendLine("$indent        )")
                    appendLine("$indent    }")
                    appendLine("$indent}")
                }
            }
            SuspendReturnBridge.Standard -> {
                val flowReturn = fn.returnType?.let { detectFlowReturn(it) }
                val returnSig = when {
                    fn.returnType == null -> ""
                    flowReturn != null -> {
                        val (flowKind, elemType) = flowReturn
                        val swiftElem = KotlinObjCNaming.mapTypeToSwift(
                            typeRef = elemType,
                            parentTypeParamNames = ownerTypeParamNames,
                            interfaceNames = interfaceNames,
                            hiddenSealedEnumMap = hiddenSealedEnumMap,
                            hiddenKotlinEnumMap = hiddenKotlinEnumMap,
                            insideSwiftGeneric = true,
                            bitSize = bitSize,
                            unboxPrimitives = refinePrimitives,
                            foundationConfig = ownerFoundation,
                            renamedTypeMap = renamedTypeMap,
                            valueClassMap = valueClassMap,
                        )
                        " -> ${flowKind.swiftTypeName}<$swiftElem>"
                    }
                    else -> {
                        val rType = KotlinObjCNaming.mapTypeToSwift(
                            typeRef = fn.returnType,
                            parentTypeParamNames = ownerTypeParamNames,
                            interfaceNames = interfaceNames,
                            hiddenSealedEnumMap = hiddenSealedEnumMap,
                            hiddenKotlinEnumMap = hiddenKotlinEnumMap,
                            bitSize = bitSize,
                            unboxPrimitives = refinePrimitives,
                            foundationConfig = ownerFoundation,
                            renamedTypeMap = renamedTypeMap,
                            valueClassMap = valueClassMap,
                        )
                        " -> $rType"
                    }
                }
                val onSuccessClosure = when {
                    fn.returnType == null -> "{ _kssSuccess(()) }"
                    flowReturn != null -> "{ _kssRaw in _kssSuccess(${flowReturn.first.swiftTypeName}(_kssRaw)) }"
                    else -> {
                        val converted = convertCallbackReturnValue(
                            expr = "_kssRaw",
                            returnType = fn.returnType,
                            hiddenSealedEnumMap = hiddenSealedEnumMap,
                            hiddenKotlinEnumMap = hiddenKotlinEnumMap,
                            ownerFoundation = ownerFoundation,
                            valueClassMap = valueClassMap,
                            ownerTypeParamNames = ownerTypeParamNames,
                        )
                        "{ _kssRaw in _kssSuccess($converted) }"
                    }
                }
                bridgeArgs += "kssOnSuccess_: $onSuccessClosure"
                bridgeArgs += "kssOnFailure_: _kssFailure"
                bridgeArgs += "kssOnCancelled_: _kssCancelled"

                appendLine("${indent}${visibilityPrefix}func $swiftFunName($fullParamsSig) async throws$returnSig {")
                appendLine("$indent    try await _kotlinSwiftAwait(isolation: $isolationParamName) { _kssSuccess, _kssFailure, _kssCancelled in")
                appendLine("$indent        KotlinSwiftSuspendBridge.shared.${entry.bridgeId}(")
                for ((i, arg) in bridgeArgs.withIndex()) {
                    val comma = if (i < bridgeArgs.lastIndex) "," else ""
                    appendLine("$indent            $arg$comma")
                }
                appendLine("$indent        )")
                appendLine("$indent    }")
                appendLine("$indent}")
            }
        }
    }

    /**
     * Converts the value delivered by Kotlin's `kssOnSuccess_: (T) -> Unit` callback into the
     * refined Swift return type. Because Kotlin `Function1<T, Unit>` is generic in Objective-C,
     * non-null primitives, `Char`, `Duration`, and `value class`es arrive boxed as `KotlinInt`/
     * `KotlinLong`/`KotlinChar`/`Any`, while nullable primitives arrive as `KotlinInt?`/`KotlinLong?`
     * (never `NSNull`).
     */
    private fun convertCallbackReturnValue(
        expr: String,
        returnType: KotlinTypeRef,
        hiddenSealedEnumMap: Map<String, String>,
        hiddenKotlinEnumMap: Map<String, String>,
        ownerFoundation: FoundationConfig,
        valueClassMap: Map<String, BridgedValueClassSpec>,
        ownerTypeParamNames: Set<String> = emptySet(),
    ): String {
        if (ownerTypeParamNames.isNotEmpty() && KotlinObjCNaming.containsTypeParam(returnType, ownerTypeParamNames)) {
            return if (returnType.isNullable) "_kotlinSwiftOptionalCast($expr)" else "_kotlinSwiftCast($expr)"
        }
        val simple = returnType.name.substringAfterLast('.')

        // 1. Primitives: always boxed in Kotlin `Function1<T, Unit>`.
        KotlinObjCNaming.primitiveSpec(simple, bitSize)?.let { spec ->
            return when {
                returnType.isNullable && refinePrimitives -> {
                    if (spec.needsWidthCast) {
                        "$expr.map { ${spec.swiftType}(\$0.${spec.unboxAccessor}) }"
                    } else {
                        "$expr?.${spec.unboxAccessor}"
                    }
                }
                returnType.isNullable && !refinePrimitives -> expr
                refinePrimitives && spec.needsWidthCast -> "${spec.swiftType}($expr.${spec.unboxAccessor})"
                else -> "$expr.${spec.unboxAccessor}"
            }
        }

        // 2. Char: boxed as `KotlinChar` when non-null in `Function1<Char, Unit>`.
        if (simple == "Char" && !returnType.isNullable) {
            return "$expr.uint16Value"
        }

        // 3. Foundation types: `Duration` is a value class (always boxed in `Function1`),
        // while class-based Foundation types arrive typed (`KotlinInstant?`, `KotlinUuid?`, etc.).
        FoundationBridge.specFor(returnType, ownerFoundation)?.let { spec ->
            return FoundationBridge.kotlinToSwiftExpr(
                expr = expr,
                typeRef = returnType,
                spec = spec,
                insideCollection = spec.isValueClass,
            )
        }

        // 4. Bridged value classes: always boxed in `Function1`.
        if (valueClassMap.containsKey(returnType.name) || valueClassMap.containsKey(simple)) {
            return SwiftValueBridge.kotlinToSwiftExpr(
                expr = expr,
                typeRef = returnType,
                bitSize = bitSize,
                refinePrimitives = refinePrimitives,
                hiddenEnumMap = hiddenSealedEnumMap,
                hiddenKotlinEnumMap = hiddenKotlinEnumMap,
                insideCollection = true,
                foundationConfig = ownerFoundation,
                valueClassMap = valueClassMap,
            )
        }

        // 5. All other types (collections, sealed enums, Kotlin enums, classes, interfaces, String, Any).
        return SwiftValueBridge.kotlinToSwiftExpr(
            expr = expr,
            typeRef = returnType,
            bitSize = bitSize,
            refinePrimitives = refinePrimitives,
            hiddenEnumMap = hiddenSealedEnumMap,
            hiddenKotlinEnumMap = hiddenKotlinEnumMap,
            insideCollection = false,
            foundationConfig = ownerFoundation,
            valueClassMap = valueClassMap,
        )
    }

    private fun detectFlowReturn(returnType: KotlinTypeRef): Pair<FlowKind, KotlinTypeRef>? {
        if (!flowsEnabled || returnType.isNullable) return null
        val kind = when (returnType.name.substringAfterLast('.')) {
            "Flow" -> FlowKind.FLOW
            "SharedFlow", "MutableSharedFlow" -> FlowKind.SHARED_FLOW
            "StateFlow", "MutableStateFlow" -> FlowKind.STATE_FLOW
            else -> return null
        }
        val elem = returnType.typeArguments.firstOrNull() ?: KotlinTypeRef("Any")
        return kind to elem
    }

    private fun renderKotlinBridge(
        entries: List<BridgedSuspendEntry>,
        scanResult: SuspendScanResult,
        useKotlinxDatetimeInstant: Boolean,
    ): String = buildString {
        appendLine("// Generated by kotlin-swift-support. Do not edit manually.")
        appendLine("@file:Suppress(\"OPT_IN_USAGE\", \"DEPRECATION\", \"REDUNDANT_OPT_IN\", \"UNCHECKED_CAST\")")
        appendLine("package com.fathy.kotlinswiftsupport.runtime")
        appendLine()
        appendLine("import kotlinx.coroutines.CancellationException")
        appendLine("import kotlinx.coroutines.CoroutineScope")
        appendLine("import kotlinx.coroutines.Dispatchers")
        appendLine("import kotlinx.coroutines.Job")
        appendLine("import kotlinx.coroutines.SupervisorJob")
        appendLine("import kotlinx.coroutines.launch")
        val extensionImports = entries
            .mapNotNull { entry ->
                val extPkg = entry.fn.extensionPackageName
                if (!extPkg.isNullOrEmpty() && extPkg != "com.fathy.kotlinswiftsupport.runtime") {
                    "$extPkg.${entry.fn.name}"
                } else {
                    null
                }
            }
            .distinct()
            .sorted()
        for (extImport in extensionImports) {
            appendLine("import $extImport")
        }
        appendLine()
        appendLine("/**")
        appendLine(" * Cancellation handle for a Kotlin `suspend` call bridged to Swift `async throws`.")
        appendLine(" */")
        appendLine("class KotlinSwiftSuspendHandle internal constructor(")
        appendLine("    private val job: Job,")
        appendLine(") {")
        appendLine("    fun cancel() {")
        appendLine("        job.cancel()")
        appendLine("    }")
        appendLine("}")
        appendLine()
        appendLine("/**")
        appendLine(" * Coroutine bridge launching Kotlin `suspend` functions with a cancellable [KotlinSwiftSuspendHandle].")
        appendLine(" */")
        appendLine("object KotlinSwiftSuspendBridge {")
        appendLine("    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)")
        appendLine()
        appendLine("    private inline fun <T> launchSuspend(")
        appendLine("        crossinline onSuccess: (T) -> Unit,")
        appendLine("        crossinline onFailure: (Throwable) -> Unit,")
        appendLine("        crossinline onCancelled: () -> Unit,")
        appendLine("        crossinline block: suspend () -> T,")
        appendLine("    ): KotlinSwiftSuspendHandle {")
        appendLine("        val job = scope.launch {")
        appendLine("            try {")
        appendLine("                val result = block()")
        appendLine("                onSuccess(result)")
        appendLine("            } catch (e: CancellationException) {")
        appendLine("                onCancelled()")
        appendLine("                throw e")
        appendLine("            } catch (t: Throwable) {")
        appendLine("                onFailure(t)")
        appendLine("            }")
        appendLine("        }")
        appendLine("        job.invokeOnCompletion { cause ->")
        appendLine("            if (cause is CancellationException) {")
        appendLine("                onCancelled()")
        appendLine("            } else if (cause != null) {")
        appendLine("                onFailure(cause)")
        appendLine("            }")
        appendLine("        }")
        appendLine("        return KotlinSwiftSuspendHandle(job)")
        appendLine("    }")

        for (entry in entries) {
            val owner = entry.owner
            val fn = entry.fn
            val ownerTpSet = if (fn.usesOwnerTypeParams) owner.typeParameters.toSet() else emptySet()
            val effectiveBounds = if (fn.receiverTypeParamConstraints.isEmpty()) {
                owner.typeParameterBounds
            } else {
                owner.typeParameterBounds + fn.receiverTypeParamConstraints
            }
            val erasedBounds = if (ownerTpSet.isNotEmpty()) {
                SuspendFunctionParser.resolveErasedTypeParamBounds(owner.typeParameters, effectiveBounds)
                    ?: owner.typeParameters.associateWith { KotlinTypeRef("Any", isNullable = true) }
            } else {
                emptyMap()
            }

            fun substituteBounds(ref: KotlinTypeRef): KotlinTypeRef {
                erasedBounds[ref.name]?.let { bound ->
                    return bound.copy(isNullable = bound.isNullable || ref.isNullable)
                }
                return ref.copy(typeArguments = ref.typeArguments.map { substituteBounds(it) })
            }

            fun resolveBoundType(ref: KotlinTypeRef): String =
                resolveKotlinType(substituteBounds(ref), owner, scanResult, useKotlinxDatetimeInstant)

            fun resolveBridgeParamType(ref: KotlinTypeRef): String {
                if (ownerTpSet.isEmpty() || !KotlinObjCNaming.containsTypeParam(ref, ownerTpSet)) {
                    return resolveKotlinType(ref, owner, scanResult, useKotlinxDatetimeInstant)
                }
                if (ref.isTypedFunctionType) {
                    val pStr = ref.functionParamTypes.joinToString(", ") { pt ->
                        if (KotlinObjCNaming.containsTypeParam(pt, ownerTpSet)) "Any?"
                        else resolveKotlinType(pt, owner, scanResult, useKotlinxDatetimeInstant)
                    }
                    val rt = ref.functionReturnType!!
                    val rStr = if (KotlinObjCNaming.containsTypeParam(rt, ownerTpSet)) "Any?"
                    else resolveKotlinType(rt, owner, scanResult, useKotlinxDatetimeInstant)
                    val fnSig = "($pStr) -> $rStr"
                    return if (ref.isNullable) "($fnSig)?" else fnSig
                }
                return "Any?"
            }

            fun resolveBridgeCallbackType(ref: KotlinTypeRef, allowFlowCovariance: Boolean = false): String {
                if (ownerTpSet.isEmpty() || !KotlinObjCNaming.containsTypeParam(ref, ownerTpSet)) {
                    return resolveKotlinType(ref, owner, scanResult, useKotlinxDatetimeInstant)
                }
                if (allowFlowCovariance) {
                    detectFlowReturn(ref)?.let { (flowKind, _) ->
                        val kotlinFlowName = when (flowKind) {
                            FlowKind.FLOW -> "kotlinx.coroutines.flow.Flow"
                            FlowKind.SHARED_FLOW -> "kotlinx.coroutines.flow.SharedFlow"
                            FlowKind.STATE_FLOW -> "kotlinx.coroutines.flow.StateFlow"
                        }
                        return "$kotlinFlowName<Any?>"
                    }
                }
                return "Any?"
            }

            val params = mutableListOf<String>()
            if (entry.receiverKotlinType != null) {
                params += "kssReceiver_: ${entry.receiverKotlinType}"
            }
            for (p in fn.params) {
                params += "${p.name}: ${resolveBridgeParamType(p.type)}"
            }

            val callArgs = fn.params.joinToString(", ") { p ->
                if (ownerTpSet.isEmpty() || !KotlinObjCNaming.containsTypeParam(p.type, ownerTpSet)) {
                    p.name
                } else if (p.type.isTypedFunctionType) {
                    val paramNames = p.type.functionParamTypes.indices.map { "_kssP$it" }
                    val paramHeader = if (paramNames.isEmpty()) "" else "${paramNames.joinToString(", ")} -> "
                    val rt = p.type.functionReturnType!!
                    fun wrapLambda(fnRef: String): String {
                        val invoke = "$fnRef(${paramNames.joinToString(", ")})"
                        val body = if (KotlinObjCNaming.containsTypeParam(rt, ownerTpSet)) {
                            val target = resolveBoundType(rt)
                            if (target == "Any?") invoke else "$invoke as $target"
                        } else {
                            invoke
                        }
                        return "{ $paramHeader$body }"
                    }
                    if (p.type.isNullable) {
                        "${p.name}?.let { _kssFn -> ${wrapLambda("_kssFn")} }"
                    } else {
                        wrapLambda(p.name)
                    }
                } else {
                    val target = resolveBoundType(p.type)
                    if (target == "Any?") p.name else "${p.name} as $target"
                }
            }
            val receiverCallExpr = if (ownerTpSet.isNotEmpty() && owner.isGeneric) {
                val typeArgs = owner.typeParameters.joinToString(", ") { tp ->
                    resolveKotlinType(erasedBounds.getValue(tp), owner, scanResult, useKotlinxDatetimeInstant)
                }
                "(kssReceiver_ as ${owner.fqName}<$typeArgs>)"
            } else {
                "kssReceiver_"
            }
            val callExpr = when {
                owner.kind == SuspendOwnerKind.TOP_LEVEL -> {
                    val target = if (owner.packageName.isNotEmpty()) "${owner.packageName}.${fn.name}" else fn.name
                    "$target($callArgs)"
                }
                entry.valueClassSpec != null -> "${owner.fqName}(kssReceiver_).${fn.name}($callArgs)"
                else -> "$receiverCallExpr.${fn.name}($callArgs)"
            }

            when (val rb = entry.returnBridge) {
                is SuspendReturnBridge.KotlinResult -> {
                    val retKotlinType = rb.successType?.let { resolveBridgeCallbackType(it) }
                    params += if (retKotlinType != null) "kssOnSuccess_: ($retKotlinType) -> Unit" else "kssOnSuccess_: () -> Unit"
                    params += "kssOnResultFailure_: (Throwable) -> Unit"
                    params += "kssOnFailure_: (Throwable) -> Unit"
                    params += "kssOnCancelled_: () -> Unit"

                    appendLine()
                    appendLine("    fun ${entry.bridgeId}(")
                    for (param in params) appendLine("        $param,")
                    appendLine("    ): KotlinSwiftSuspendHandle = launchSuspend({ _ -> }, kssOnFailure_, kssOnCancelled_) {")
                    appendLine("        val res = $callExpr")
                    appendLine("        if (res.isSuccess) {")
                    if (retKotlinType != null) {
                        appendLine("            kssOnSuccess_(res.getOrNull() as $retKotlinType)")
                    } else {
                        appendLine("            kssOnSuccess_()")
                    }
                    appendLine("        } else {")
                    appendLine("            kssOnResultFailure_(res.exceptionOrNull()!!)")
                    appendLine("        }")
                    appendLine("    }")
                }
                is SuspendReturnBridge.Either -> {
                    val retKotlinType = rb.successType?.let { resolveBridgeCallbackType(it) }
                    val failKotlinType = resolveKotlinType(rb.failureType, owner, scanResult, useKotlinxDatetimeInstant)
                    params += if (retKotlinType != null) "kssOnSuccess_: ($retKotlinType) -> Unit" else "kssOnSuccess_: () -> Unit"
                    params += "kssOnResultFailure_: ($failKotlinType) -> Unit"
                    params += "kssOnFailure_: (Throwable) -> Unit"
                    params += "kssOnCancelled_: () -> Unit"

                    appendLine()
                    appendLine("    fun ${entry.bridgeId}(")
                    for (param in params) appendLine("        $param,")
                    appendLine("    ): KotlinSwiftSuspendHandle = launchSuspend({ _ -> }, kssOnFailure_, kssOnCancelled_) {")
                    appendLine("        when (val res = $callExpr) {")
                    if (retKotlinType != null) {
                        appendLine("            is ${rb.eitherSpec.rightSubtypeFqName} -> kssOnSuccess_(res.${rb.eitherSpec.rightPropertyName} as $retKotlinType)")
                    } else {
                        appendLine("            is ${rb.eitherSpec.rightSubtypeFqName} -> kssOnSuccess_()")
                    }
                    appendLine("            is ${rb.eitherSpec.leftSubtypeFqName} -> kssOnResultFailure_(res.${rb.eitherSpec.leftPropertyName} as $failKotlinType)")
                    appendLine("        }")
                    appendLine("    }")
                }
                SuspendReturnBridge.Standard -> {
                    val retKotlinType = fn.returnType?.let { resolveBridgeCallbackType(it, allowFlowCovariance = true) }
                    if (retKotlinType != null) {
                        params += "kssOnSuccess_: ($retKotlinType) -> Unit"
                    } else {
                        params += "kssOnSuccess_: () -> Unit"
                    }
                    params += "kssOnFailure_: (Throwable) -> Unit"
                    params += "kssOnCancelled_: () -> Unit"

                    appendLine()
                    appendLine("    fun ${entry.bridgeId}(")
                    for (param in params) appendLine("        $param,")
                    if (retKotlinType != null) {
                        appendLine("    ): KotlinSwiftSuspendHandle = launchSuspend(kssOnSuccess_, kssOnFailure_, kssOnCancelled_) {")
                    } else {
                        appendLine("    ): KotlinSwiftSuspendHandle = launchSuspend({ _ -> kssOnSuccess_() }, kssOnFailure_, kssOnCancelled_) {")
                    }
                    appendLine("        $callExpr")
                    appendLine("    }")
                }
            }
        }

        appendLine("}")
    }

    private fun resolveKotlinType(
        typeRef: KotlinTypeRef,
        owner: SuspendFunctionOwner,
        scanResult: SuspendScanResult,
        useKotlinxDatetimeInstant: Boolean,
    ): String {
        if (typeRef.isStarProjection) return "*"
        if (typeRef.isTypedFunctionType) {
            val params = typeRef.functionParamTypes.joinToString(", ") {
                resolveKotlinType(it, owner, scanResult, useKotlinxDatetimeInstant)
            }
            val ret = resolveKotlinType(typeRef.functionReturnType!!, owner, scanResult, useKotlinxDatetimeInstant)
            val fn = "($params) -> $ret"
            return if (typeRef.isNullable) "($fn)?" else fn
        }
        val name = typeRef.name
        val resolvedBase = when {
            name in KOTLIN_STDLIB_TYPES -> name
            name in KOTLINX_COROUTINES_FLOW_TYPES -> "kotlinx.coroutines.flow.$name"
            name in KOTLINX_COROUTINES_TYPES -> "kotlinx.coroutines.$name"
            '.' in name && name.first().isLowerCase() -> name
            else -> {
                val firstSeg = name.substringBefore('.')
                val imported = owner.imports[firstSeg]
                when {
                    imported != null && '.' in name -> "$imported.${name.substringAfter('.')}"
                    imported != null -> imported
                    name == "Instant" -> if (useKotlinxDatetimeInstant) "kotlinx.datetime.Instant" else "kotlin.time.Instant"
                    name == "Duration" -> "kotlin.time.Duration"
                    name == "Uuid" -> "kotlin.uuid.Uuid"
                    name in KOTLINX_DATETIME_TYPES -> "kotlinx.datetime.$name"
                    else -> SuspendFunctionParser.resolveTypeFqName(
                        raw = name,
                        packageName = owner.packageName,
                        enclosingNames = if (owner.kind == SuspendOwnerKind.TOP_LEVEL) emptyList() else owner.enclosingNames + owner.simpleName,
                        imports = owner.imports,
                        wildcardImports = owner.wildcardImports,
                        knownTypeFqNames = scanResult.knownTypeFqNames,
                        knownTypesBySimple = scanResult.knownTypesBySimpleName,
                    )
                }
            }
        }
        val args = if (typeRef.typeArguments.isNotEmpty()) {
            typeRef.typeArguments.joinToString(", ", prefix = "<", postfix = ">") {
                resolveKotlinType(it, owner, scanResult, useKotlinxDatetimeInstant)
            }
        } else {
            ""
        }
        val nullable = if (typeRef.isNullable) "?" else ""
        return "$resolvedBase$args$nullable"
    }

    private fun resolveExtensionReceiverTarget(
        owner: SuspendFunctionOwner,
        scanResult: SuspendScanResult,
        hierarchies: List<SealedHierarchy>,
        hiddenSealedEnumMap: Map<String, String>,
        hiddenKotlinEnumMap: Map<String, String>,
        renamedTypeMap: Map<String, String>,
        ownerFoundation: FoundationConfig,
        useKotlinxDatetimeInstant: Boolean,
    ): ExtensionReceiverSwiftTarget? {
        val recType = owner.extensionReceiverType ?: return null
        val baseName = recType.name
        val isNullable = recType.isNullable

        // 1. Nullable hidden sealed enum receiver (`AppError?`, `LoadingState<*>?`).
        if (owner.extensionReceiverKind == SuspendOwnerKind.SEALED) {
            val hierarchy = hierarchies.firstOrNull { it.fqName == baseName } ?: return null
            if (!hierarchy.isSwiftEnumRepresentable || !SealedEnumGenerator.canConformToSealed(hierarchy)) return null
            val enumName = hiddenSealedEnumMap[hierarchy.fqName] ?: return null
            val header = if (!hierarchy.isGeneric) {
                "public extension Optional where Wrapped == $enumName"
            } else {
                val exported = KotlinObjCNaming.exportedTypeName(hierarchy.enclosingNames, hierarchy.simpleName)
                val hiddenKotlin = "__$exported"
                val sealedKotlinType = when (hierarchy.kind) {
                    SealedKind.INTERFACE -> "any $hiddenKotlin"
                    SealedKind.CLASS -> "$hiddenKotlin<${hierarchy.typeParameters.joinToString(", ") { "AnyObject" }}>"
                }
                "public extension Optional where Wrapped: Sealed, Wrapped.SealedType == $sealedKotlinType"
            }
            val kotlinType = if (hierarchy.isGeneric) {
                "${hierarchy.fqName}<${hierarchy.typeParameters.joinToString(", ") { "*" }}>?"
            } else {
                "${hierarchy.fqName}?"
            }
            return ExtensionReceiverSwiftTarget(
                markName = "$enumName?",
                extensionHeader = header,
                canonicalKey = enumName,
                isNullable = true,
                receiverSwiftExpr = "self?.sealedValue",
                receiverKotlinType = kotlinType,
            )
        }

        // 2. Nullable Kotlin `enum class` receiver (`TicketStatus?`).
        if (owner.extensionReceiverKind == SuspendOwnerKind.ENUM) {
            val hiddenEnumName = hiddenKotlinEnumMap[baseName]
            if (hiddenEnumName != null) {
                return ExtensionReceiverSwiftTarget(
                    markName = "$hiddenEnumName?",
                    extensionHeader = "public extension Optional where Wrapped == $hiddenEnumName",
                    canonicalKey = hiddenEnumName,
                    isNullable = true,
                    receiverSwiftExpr = "self?.kotlinValue",
                    receiverKotlinType = "$baseName?",
                )
            }
            val exported = KotlinObjCNaming.exportedTypeName(owner.enclosingNames, owner.simpleName.removeSuffix("Opt"))
            val swiftName = renamedTypeMap[baseName] ?: exported
            return ExtensionReceiverSwiftTarget(
                markName = "$swiftName?",
                extensionHeader = "public extension Optional where Wrapped == $swiftName",
                canonicalKey = swiftName,
                isNullable = true,
                receiverSwiftExpr = "self",
                receiverKotlinType = "$baseName?",
            )
        }

        // 3. Built-in primitive / `String` receiver (non-null and nullable).
        if (baseName == "String") {
            return ExtensionReceiverSwiftTarget(
                markName = if (isNullable) "String?" else "String",
                extensionHeader = if (isNullable) "public extension Optional where Wrapped == String" else "public extension String",
                canonicalKey = "String",
                isNullable = isNullable,
                receiverSwiftExpr = "self",
                receiverKotlinType = if (isNullable) "String?" else "String",
            )
        }
        if (baseName == "Char") {
            if (isNullable) return null
            return ExtensionReceiverSwiftTarget(
                markName = "unichar",
                extensionHeader = "public extension unichar",
                canonicalKey = "unichar",
                isNullable = false,
                receiverSwiftExpr = "self",
                receiverKotlinType = "Char",
            )
        }
        KotlinObjCNaming.primitiveSpec(baseName, bitSize)?.let { spec ->
            val wrapped = when {
                refinePrimitives -> spec.swiftType
                isNullable -> spec.boxedClass
                else -> spec.objcRawType
            }
            val rawExpr = SwiftValueBridge.swiftToKotlinExpr(
                expr = "self",
                typeRef = recType,
                bitSize = bitSize,
                refinePrimitives = refinePrimitives,
                hiddenEnumMap = emptyMap(),
                foundationConfig = ownerFoundation,
            )
            return ExtensionReceiverSwiftTarget(
                markName = if (isNullable) "$wrapped?" else wrapped,
                extensionHeader = if (isNullable) "public extension Optional where Wrapped == $wrapped" else "public extension $wrapped",
                canonicalKey = wrapped,
                isNullable = isNullable,
                receiverSwiftExpr = rawExpr,
                receiverKotlinType = "$baseName${if (isNullable) "?" else ""}",
            )
        }

        // 4. Foundation-bridged receiver (non-null and nullable).
        if (ownerFoundation.enabled) {
            FoundationBridge.specForName(baseName, ownerFoundation.bridgeByteArray)?.let { spec ->
                val rawExpr = SwiftValueBridge.swiftToKotlinExpr(
                    expr = "self",
                    typeRef = recType,
                    bitSize = bitSize,
                    refinePrimitives = refinePrimitives,
                    hiddenEnumMap = emptyMap(),
                    foundationConfig = ownerFoundation,
                )
                val canonical = if (spec.swiftType == "TimeInterval") "Double" else spec.swiftType
                val kotlinType = resolveKotlinType(recType, owner, scanResult, useKotlinxDatetimeInstant)
                return ExtensionReceiverSwiftTarget(
                    markName = if (isNullable) "${spec.swiftType}?" else spec.swiftType,
                    extensionHeader = if (isNullable) "public extension Optional where Wrapped == ${spec.swiftType}" else "public extension ${spec.swiftType}",
                    canonicalKey = canonical,
                    isNullable = isNullable,
                    receiverSwiftExpr = rawExpr,
                    receiverKotlinType = kotlinType,
                    foundationKind = spec.kind,
                )
            }
        }

        return null
    }

    private fun ownerFoundationConfig(owner: SuspendFunctionOwner): FoundationConfig =
        if (isExcluded(owner, foundationExcludes)) FoundationConfig.DISABLED else foundationConfig

    private fun isExcluded(owner: SuspendFunctionOwner, excludes: Set<String>): Boolean =
        owner.simpleName in excludes ||
            owner.relativeQualifiedName in excludes ||
            owner.fqName in excludes ||
            (owner.fileNameStem.isNotEmpty() && owner.fileNameStem in excludes)

    companion object {
        const val SWIFT_FILE_NAME = "KotlinSuspendFunctions.swift"
        const val KOTLIN_BRIDGE_FILE_NAME = "KotlinSwiftSuspendBridge.kt"

        private val KOTLIN_STDLIB_TYPES = setOf(
            "Boolean", "Byte", "Short", "Int", "Long", "Float", "Double", "Char",
            "UByte", "UShort", "UInt", "ULong",
            "String", "CharSequence", "Unit", "Any", "Nothing", "Throwable",
            "Exception", "RuntimeException", "Error",
            "List", "MutableList", "Set", "MutableSet", "Map", "MutableMap",
            "Collection", "MutableCollection", "Iterable", "MutableIterable",
            "Pair", "Triple",
            "ByteArray", "ShortArray", "IntArray", "LongArray", "FloatArray", "DoubleArray", "BooleanArray", "CharArray",
            "UByteArray", "UShortArray", "UIntArray", "ULongArray",
        )

        private val KOTLINX_COROUTINES_FLOW_TYPES = setOf(
            "Flow", "SharedFlow", "StateFlow", "MutableSharedFlow", "MutableStateFlow",
        )

        private val KOTLINX_COROUTINES_TYPES = setOf(
            "Job", "Deferred", "CoroutineScope",
        )

        private val KOTLINX_DATETIME_TYPES = setOf(
            "LocalDate", "LocalTime", "LocalDateTime", "TimeZone",
        )
    }
}
