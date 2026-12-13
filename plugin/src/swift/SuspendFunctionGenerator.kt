package com.fathy.kotlinswiftsupport.swift

import com.fathy.kotlinswiftsupport.PlatformBitSize
import com.fathy.kotlinswiftsupport.model.BridgedValueClassSpec
import com.fathy.kotlinswiftsupport.model.FlowKind
import com.fathy.kotlinswiftsupport.model.KDocIndex
import com.fathy.kotlinswiftsupport.model.KotlinTypeRef
import com.fathy.kotlinswiftsupport.model.SealedHierarchy
import com.fathy.kotlinswiftsupport.model.SuspendFunctionDecl
import com.fathy.kotlinswiftsupport.model.SuspendFunctionOwner
import com.fathy.kotlinswiftsupport.model.SuspendOwnerKind
import com.fathy.kotlinswiftsupport.model.SuspendScanResult
import com.fathy.kotlinswiftsupport.parser.SuspendFunctionParser
import com.fathy.kotlinswiftsupport.swift.DocCFormatter.appendDocComment

internal data class GeneratedSuspendArtifacts(
    val swiftFile: GeneratedSwiftFile?,
    val kotlinBridgeFileName: String,
    val kotlinBridgeContent: String?,
)

private data class BridgedSuspendEntry(
    val owner: SuspendFunctionOwner,
    val fn: SuspendFunctionDecl,
    val bridgeId: String,
    val ownerSwiftName: String,
    val receiverSwiftExpr: String?,
    val receiverKotlinType: String?,
    val valueClassSpec: BridgedValueClassSpec? = null,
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
        for (owner in owners) {
            if (owner.kind == SuspendOwnerKind.TOP_LEVEL || owner.isGeneric) continue
            val set = declaredByNonGenericOwner.getOrPut(owner.fqName) { mutableSetOf() }
            for (fn in owner.functions) {
                if (!fn.isOverride) {
                    set += fn.name to fn.params.size
                }
            }
        }

        val bridgeIdCounts = mutableMapOf<String, Int>()
        val bridgedByOwner = linkedMapOf<SuspendFunctionOwner, MutableList<BridgedSuspendEntry>>()
        val allBridgedEntries = mutableListOf<BridgedSuspendEntry>()

        for (owner in owners) {
            val isHiddenSealed = owner.kind == SuspendOwnerKind.SEALED && owner.fqName in hiddenSealedEnumMap
            val isHiddenEnum = owner.kind == SuspendOwnerKind.ENUM && owner.fqName in hiddenKotlinEnumMap
            val vcSpec = if (owner.kind == SuspendOwnerKind.VALUE_CLASS) valueClassMap[owner.fqName] else null

            val ownerObjc = when (owner.kind) {
                SuspendOwnerKind.TOP_LEVEL -> "$objcPrefix${owner.facadeClassName}"
                else -> "$objcPrefix${KotlinObjCNaming.exportedTypeName(owner.enclosingNames, owner.simpleName)}"
            }
            val ownerSwiftName = when {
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
                // Always hide the raw Kotlin/Native Obj-C completionHandler method on visible types
                // (including override subclasses so the unhidden Obj-C overload doesn't leak).
                if (apiNotes != null && !isHiddenSealed && !isHiddenEnum && vcSpec == null && !hideWholeTopLevelFacade) {
                    val (selector, completionLabel) = KotlinObjCNaming.suspendObjcSelector(fn.name, fn.params.map { it.name })
                    val swiftParams = (fn.params.map { it.name } + completionLabel).joinToString("") { "$it:" }
                    apiNotes.hideMethod(
                        ownerObjcName = ownerObjc,
                        isProtocol = owner.isInterface,
                        selector = selector,
                        swiftName = "__${fn.name}($swiftParams)",
                        methodKind = if (owner.kind == SuspendOwnerKind.TOP_LEVEL) "Class" else "Instance",
                    )
                }

                // Skip emitting a duplicate Swift extension for overrides already emitted on a scanned
                // non-generic base class or interface.
                if (fn.isOverride && hasNonGenericAncestorDeclaring(owner.fqName, fn.name, fn.params.size, scanResult.supertypeMap, declaredByNonGenericOwner)) {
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

                val entry = BridgedSuspendEntry(
                    owner = owner,
                    fn = fn,
                    bridgeId = bridgeId,
                    ownerSwiftName = ownerSwiftName,
                    receiverSwiftExpr = receiverSwiftExpr,
                    receiverKotlinType = receiverKotlinType,
                    valueClassSpec = vcSpec,
                )
                bridgedByOwner.getOrPut(owner) { mutableListOf() } += entry
                allBridgedEntries += entry
            }
        }

        if (allBridgedEntries.isEmpty()) {
            return GeneratedSuspendArtifacts(
                swiftFile = null,
                kotlinBridgeFileName = KOTLIN_BRIDGE_FILE_NAME,
                kotlinBridgeContent = null,
            )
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
        )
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
        kdoc: KDocIndex,
    ): String = buildString {
        appendLine("// Generated by kotlin-swift-support. Do not edit manually.")
        appendLine("import Foundation")
        appendLine()
        append(renderSuspendRuntime())

        for ((owner, entries) in bridgedByOwner) {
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
                owner.isGeneric && !owner.isInterface && owner.kind != SuspendOwnerKind.SEALED -> {
                    val protocolName = "_${ownerSwiftName}SuspendRefined"
                    appendLine("public protocol $protocolName {}")
                    appendLine("extension $ownerSwiftName: $protocolName {}")
                    appendLine("public extension $protocolName {")
                    for ((index, entry) in entries.withIndex()) {
                        if (index > 0) appendLine()
                        appendDocComment(kdoc.functionDoc(owner.fqName, entry.fn.name, entry.fn.params.size), indent = "    ")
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
                        appendDocComment(kdoc.functionDoc(owner.fqName, entry.fn.name, entry.fn.params.size), indent = "    ")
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

    private fun renderSuspendRuntime(): String = """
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
        private func _kotlinSwiftAwait<Value>(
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
                            state.resolve(.failure(error.asError()))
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
    """.trimIndent() + "\n"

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
    ) {
        val fn = entry.fn
        if (usedFoundationTypes != null) {
            for (p in fn.params) {
                FoundationBridge.collectUsedTypes(p.type, ownerFoundation, usedFoundationTypes)
            }
            fn.returnType?.let { rt ->
                val flowInfo = detectFlowReturn(rt)
                if (flowInfo != null) {
                    FoundationBridge.collectUsedTypes(flowInfo.second, ownerFoundation, usedFoundationTypes)
                } else {
                    FoundationBridge.collectUsedTypes(rt, ownerFoundation, usedFoundationTypes)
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
                    parentTypeParamNames = emptySet(),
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

        val flowReturn = fn.returnType?.let { detectFlowReturn(it) }
        val returnSig = when {
            fn.returnType == null -> ""
            flowReturn != null -> {
                val (flowKind, elemType) = flowReturn
                val swiftElem = KotlinObjCNaming.mapTypeToSwift(
                    typeRef = elemType,
                    parentTypeParamNames = emptySet(),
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
                    parentTypeParamNames = emptySet(),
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
            )
            bridgeArgs += "$pName: $argExpr"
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
                )
                "{ _kssRaw in _kssSuccess($converted) }"
            }
        }
        bridgeArgs += "kssOnSuccess_: $onSuccessClosure"
        bridgeArgs += "kssOnFailure_: _kssFailure"
        bridgeArgs += "kssOnCancelled_: _kssCancelled"

        val isolationParamName = if (fn.params.any { it.name == "isolation" }) "_kssIsolation" else "isolation"
        val isolationParamDecl = "$isolationParamName: isolated (any Actor)? = #isolation"
        val fullParamsSig = if (paramsSig.isEmpty()) isolationParamDecl else "$paramsSig, $isolationParamDecl"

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
    ): String {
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
        appendLine("@file:Suppress(\"OPT_IN_USAGE\", \"DEPRECATION\", \"REDUNDANT_OPT_IN\")")
        appendLine("package com.fathy.kotlinswiftsupport.runtime")
        appendLine()
        appendLine("import kotlinx.coroutines.CancellationException")
        appendLine("import kotlinx.coroutines.CoroutineScope")
        appendLine("import kotlinx.coroutines.Dispatchers")
        appendLine("import kotlinx.coroutines.Job")
        appendLine("import kotlinx.coroutines.SupervisorJob")
        appendLine("import kotlinx.coroutines.launch")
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
            val params = mutableListOf<String>()
            if (entry.receiverKotlinType != null) {
                params += "kssReceiver_: ${entry.receiverKotlinType}"
            }
            for (p in fn.params) {
                val pType = resolveKotlinType(p.type, owner, scanResult, useKotlinxDatetimeInstant)
                params += "${p.name}: $pType"
            }
            val retKotlinType = fn.returnType?.let {
                resolveKotlinType(it, owner, scanResult, useKotlinxDatetimeInstant)
            }
            if (retKotlinType != null) {
                params += "kssOnSuccess_: ($retKotlinType) -> Unit"
            } else {
                params += "kssOnSuccess_: () -> Unit"
            }
            params += "kssOnFailure_: (Throwable) -> Unit"
            params += "kssOnCancelled_: () -> Unit"

            val callArgs = fn.params.joinToString(", ") { it.name }
            val callExpr = when {
                owner.kind == SuspendOwnerKind.TOP_LEVEL -> {
                    val target = if (owner.packageName.isNotEmpty()) "${owner.packageName}.${fn.name}" else fn.name
                    "$target($callArgs)"
                }
                entry.valueClassSpec != null -> "${owner.fqName}(kssReceiver_).${fn.name}($callArgs)"
                else -> "kssReceiver_.${fn.name}($callArgs)"
            }

            appendLine()
            appendLine("    fun ${entry.bridgeId}(")
            for (param in params) {
                appendLine("        $param,")
            }
            if (retKotlinType != null) {
                appendLine("    ): KotlinSwiftSuspendHandle = launchSuspend(kssOnSuccess_, kssOnFailure_, kssOnCancelled_) {")
            } else {
                appendLine("    ): KotlinSwiftSuspendHandle = launchSuspend({ _ -> kssOnSuccess_() }, kssOnFailure_, kssOnCancelled_) {")
            }
            appendLine("        $callExpr")
            appendLine("    }")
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
