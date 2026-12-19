package com.fathy.kotlinswiftsupport.swift

import com.fathy.kotlinswiftsupport.PlatformBitSize
import com.fathy.kotlinswiftsupport.model.BridgedValueClassSpec
import com.fathy.kotlinswiftsupport.model.EitherTypeSpec
import com.fathy.kotlinswiftsupport.model.KDocIndex
import com.fathy.kotlinswiftsupport.model.KotlinTypeRef
import com.fathy.kotlinswiftsupport.model.ResultPropertyDecl
import com.fathy.kotlinswiftsupport.model.ResultThrowsFunctionDecl
import com.fathy.kotlinswiftsupport.model.ResultThrowsKind
import com.fathy.kotlinswiftsupport.model.ResultThrowsOwner
import com.fathy.kotlinswiftsupport.model.ResultThrowsScanResult
import com.fathy.kotlinswiftsupport.model.SealedHierarchy
import com.fathy.kotlinswiftsupport.model.SuspendEitherStyle
import com.fathy.kotlinswiftsupport.model.SuspendOwnerKind
import com.fathy.kotlinswiftsupport.parser.SuspendFunctionParser
import com.fathy.kotlinswiftsupport.swift.DocCFormatter.appendDocComment

internal data class GeneratedResultThrowsArtifacts(
    val swiftFile: GeneratedSwiftFile?,
    val kotlinBridgeFileName: String,
    val kotlinBridgeContent: String?,
)

/**
 * Declarations bridged by [ResultThrowsGenerator]. Other generators (refined members, enum / value-class
 * forwarding, top-level bridging) must skip them so a function is never wrapped twice.
 *
 * Owner keys are Kotlin FQ names; top-level declarations use their file facade (`com.foo.ParsersKt`).
 */
internal data class ResultThrowsClaims(
    val functions: Set<Triple<String, String, Int>> = emptySet(),
    val properties: Set<Pair<String, String>> = emptySet(),
) {
    fun claimsFunction(ownerKey: String, name: String, arity: Int): Boolean =
        Triple(ownerKey, name, arity) in functions

    fun claimsProperty(ownerKey: String, name: String): Boolean = (ownerKey to name) in properties

    companion object {
        val EMPTY = ResultThrowsClaims()
    }
}

private data class BridgedResultThrowsFuncEntry(
    val owner: ResultThrowsOwner,
    val fn: ResultThrowsFunctionDecl,
    val bridgeId: String,
    val ownerSwiftName: String,
    val receiverSwiftExpr: String?,
    val receiverKotlinType: String?,
    val valueClassSpec: BridgedValueClassSpec? = null,
    val eitherSpec: EitherTypeSpec? = null,
)

private data class BridgedResultPropEntry(
    val owner: ResultThrowsOwner,
    val prop: ResultPropertyDecl,
    val bridgeId: String,
    val ownerSwiftName: String,
    val receiverSwiftExpr: String?,
    val receiverKotlinType: String?,
    val valueClassSpec: BridgedValueClassSpec? = null,
)

internal class ResultThrowsGenerator(
    private val objcPrefix: String = "IosApp",
    private val bitSize: PlatformBitSize = PlatformBitSize.BITS_64,
    private val refinePrimitives: Boolean = true,
    private val generateDefaultArgs: Boolean = true,
    private val foundationConfig: FoundationConfig = FoundationConfig.DEFAULT,
    private val foundationExcludes: Set<String> = emptySet(),
    private val stripDoPrefix: Boolean = true,
    private val cleanNamingExcludes: Set<String> = emptySet(),
    private val bridgeTopLevelFacadeHide: Boolean = true,
) {

    fun generate(
        scanResult: ResultThrowsScanResult,
        eitherTypeMap: Map<String, EitherTypeSpec>,
        hierarchies: List<SealedHierarchy> = emptyList(),
        interfaceNames: Set<String> = emptySet(),
        hiddenSealedEnumMap: Map<String, String> = emptyMap(),
        hiddenSealedSubtypeFqNames: Set<String> = emptySet(),
        hiddenKotlinEnumMap: Map<String, String> = emptyMap(),
        subtypeHiddenSwiftNames: Map<String, String> = emptyMap(),
        renamedTypeMap: Map<String, String> = emptyMap(),
        valueClassMap: Map<String, BridgedValueClassSpec> = emptyMap(),
        alreadySendableSwiftNames: Set<String> = emptySet(),
        extraErrorSwiftTypes: Set<String> = emptySet(),
        includeThrowableErrorConformance: Boolean = false,
        includeKotlinSuspendError: Boolean = false,
        apiNotes: ApiNotesBuilder? = null,
        usedFoundationTypes: MutableSet<FoundationTypeKind>? = null,
        useKotlinxDatetimeInstant: Boolean = false,
        kdoc: KDocIndex = KDocIndex.EMPTY,
    ): GeneratedResultThrowsArtifacts {
        val owners = eligibleOwners(scanResult, valueClassMap, hiddenSealedSubtypeFqNames)

        val declaredFuncsByNonGenericOwner = mutableMapOf<String, MutableSet<Pair<String, Int>>>()
        val declaredPropsByNonGenericOwner = mutableMapOf<String, MutableSet<String>>()
        for (owner in owners) {
            if (owner.kind == SuspendOwnerKind.TOP_LEVEL || owner.isGeneric) continue
            val fnSet = declaredFuncsByNonGenericOwner.getOrPut(owner.fqName) { mutableSetOf() }
            for (fn in owner.functions) {
                if (!fn.isOverride) fnSet += fn.name to fn.params.size
            }
            val propSet = declaredPropsByNonGenericOwner.getOrPut(owner.fqName) { mutableSetOf() }
            for (prop in owner.properties) {
                if (!prop.isOverride) propSet += prop.name
            }
        }

        val bridgeIdCounts = mutableMapOf<String, Int>()
        val funcsByOwner = linkedMapOf<ResultThrowsOwner, MutableList<BridgedResultThrowsFuncEntry>>()
        val propsByOwner = linkedMapOf<ResultThrowsOwner, MutableList<BridgedResultPropEntry>>()
        val allFuncEntries = mutableListOf<BridgedResultThrowsFuncEntry>()
        val allPropEntries = mutableListOf<BridgedResultPropEntry>()
        val errorConformanceSwiftTypes = linkedSetOf<String>()
        errorConformanceSwiftTypes += extraErrorSwiftTypes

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

            val ownerIdPart = when (owner.kind) {
                SuspendOwnerKind.TOP_LEVEL -> owner.fileNameStem.replaceFirstChar { it.uppercaseChar() }
                else -> KotlinObjCNaming.exportedTypeName(owner.enclosingNames, owner.simpleName)
            }.replace(Regex("[^A-Za-z0-9_]"), "_")

            for (prop in owner.properties) {
                if (apiNotes != null && !isHiddenSealed && !isHiddenEnum && vcSpec == null && !hideWholeTopLevelFacade) {
                    val objcProp = KotlinObjCNaming.objcPropertyName(prop.name).removeSurrounding("`")
                    apiNotes.hideProperty(
                        ownerObjcName = ownerObjc,
                        isProtocol = owner.isInterface,
                        objcPropName = objcProp,
                        swiftName = "__${prop.name}",
                    )
                }

                if (prop.isOverride && hasNonGenericAncestorProperty(owner.fqName, prop.name, scanResult.supertypeMap, declaredPropsByNonGenericOwner)) {
                    continue
                }

                val baseId = "rp_${ownerIdPart}_${prop.name.replace(Regex("[^A-Za-z0-9_]"), "_")}"
                val count = bridgeIdCounts.merge(baseId, 1, Int::plus)!!
                val bridgeId = if (count == 1) baseId else "${baseId}_$count"

                val entry = BridgedResultPropEntry(
                    owner = owner,
                    prop = prop,
                    bridgeId = bridgeId,
                    ownerSwiftName = ownerSwiftName,
                    receiverSwiftExpr = receiverSwiftExpr,
                    receiverKotlinType = receiverKotlinType,
                    valueClassSpec = vcSpec,
                )
                propsByOwner.getOrPut(owner) { mutableListOf() } += entry
                allPropEntries += entry
            }

            for (fn in owner.functions) {
                val eitherSpec = resolveEitherSpec(owner, fn, scanResult, eitherTypeMap)
                if (!isFunctionBridgeable(
                        owner = owner,
                        fn = fn,
                        eitherSpec = eitherSpec,
                        interfaceNames = interfaceNames,
                        hiddenSealedEnumMap = hiddenSealedEnumMap,
                        hiddenKotlinEnumMap = hiddenKotlinEnumMap,
                        renamedTypeMap = renamedTypeMap,
                        valueClassMap = valueClassMap,
                    )
                ) {
                    continue
                }

                if (apiNotes != null && !isHiddenSealed && !isHiddenEnum && vcSpec == null && !hideWholeTopLevelFacade) {
                    val selector = when (fn.kind) {
                        ResultThrowsKind.THROWS_SINGLE, ResultThrowsKind.THROWS_MULTI ->
                            KotlinObjCNaming.throwsObjcSelector(fn.name, fn.params.map { it.name })
                        ResultThrowsKind.KOTLIN_RESULT, ResultThrowsKind.EITHER ->
                            KotlinObjCNaming.objcSelector(fn.name, fn.params.map { it.name })
                    }
                    val swiftParams = fn.params.joinToString("") { "${it.name}:" }
                    apiNotes.hideMethod(
                        ownerObjcName = ownerObjc,
                        isProtocol = owner.isInterface,
                        selector = selector,
                        swiftName = "__${fn.name}($swiftParams)",
                        methodKind = if (owner.kind == SuspendOwnerKind.TOP_LEVEL) "Class" else "Instance",
                    )
                }

                if (fn.isOverride && hasNonGenericAncestorFunction(owner.fqName, fn.name, fn.params.size, scanResult.supertypeMap, declaredFuncsByNonGenericOwner)) {
                    continue
                }

                if (fn.kind == ResultThrowsKind.EITHER && fn.failureType != null) {
                    val failureSwift = KotlinObjCNaming.mapTypeToSwift(
                        typeRef = fn.failureType,
                        parentTypeParamNames = emptySet(),
                        interfaceNames = interfaceNames,
                        hiddenSealedEnumMap = hiddenSealedEnumMap,
                        hiddenKotlinEnumMap = hiddenKotlinEnumMap,
                        bitSize = bitSize,
                        unboxPrimitives = refinePrimitives,
                        foundationConfig = ownerFoundationConfig(owner),
                        renamedTypeMap = renamedTypeMap,
                        valueClassMap = valueClassMap,
                    )
                    if (canConformToSwiftError(failureSwift)) {
                        errorConformanceSwiftTypes += failureSwift
                    }
                }

                val prefix = when (fn.kind) {
                    ResultThrowsKind.KOTLIN_RESULT -> "r"
                    ResultThrowsKind.EITHER -> "e"
                    ResultThrowsKind.THROWS_SINGLE, ResultThrowsKind.THROWS_MULTI -> "t"
                }
                val baseId = "${prefix}_${ownerIdPart}_${fn.name.replace(Regex("[^A-Za-z0-9_]"), "_")}"
                val count = bridgeIdCounts.merge(baseId, 1, Int::plus)!!
                val bridgeId = if (count == 1) baseId else "${baseId}_$count"

                val entry = BridgedResultThrowsFuncEntry(
                    owner = owner,
                    fn = fn,
                    bridgeId = bridgeId,
                    ownerSwiftName = ownerSwiftName,
                    receiverSwiftExpr = receiverSwiftExpr,
                    receiverKotlinType = receiverKotlinType,
                    valueClassSpec = vcSpec,
                    eitherSpec = eitherSpec,
                )
                funcsByOwner.getOrPut(owner) { mutableListOf() } += entry
                allFuncEntries += entry
            }
        }

        val hasSyncBridges = allFuncEntries.isNotEmpty() || allPropEntries.isNotEmpty()
        val emitThrowableError = hasSyncBridges || includeThrowableErrorConformance || errorConformanceSwiftTypes.isNotEmpty() || includeKotlinSuspendError
        if (!emitThrowableError) {
            return GeneratedResultThrowsArtifacts(
                swiftFile = null,
                kotlinBridgeFileName = KOTLIN_BRIDGE_FILE_NAME,
                kotlinBridgeContent = null,
            )
        }

        val allOrderedOwners = (propsByOwner.keys + funcsByOwner.keys).distinct()
        val swiftContent = renderSwiftFile(
            orderedOwners = allOrderedOwners,
            propsByOwner = propsByOwner,
            funcsByOwner = funcsByOwner,
            scanResult = scanResult,
            hierarchies = hierarchies,
            interfaceNames = interfaceNames,
            hiddenSealedEnumMap = hiddenSealedEnumMap,
            hiddenKotlinEnumMap = hiddenKotlinEnumMap,
            subtypeHiddenSwiftNames = subtypeHiddenSwiftNames,
            renamedTypeMap = renamedTypeMap,
            valueClassMap = valueClassMap,
            alreadySendableSwiftNames = alreadySendableSwiftNames,
            errorConformanceSwiftTypes = errorConformanceSwiftTypes,
            throwableSwiftNames = throwableSubclassSwiftNames(
                scanResult = scanResult,
                interfaceNames = interfaceNames,
                renamedTypeMap = renamedTypeMap,
            ),
            hasSyncBridges = hasSyncBridges,
            includeKotlinSuspendError = includeKotlinSuspendError,
            usedFoundationTypes = usedFoundationTypes,
            kdoc = kdoc,
        )

        val kotlinBridgeContent = if (hasSyncBridges) {
            renderKotlinBridge(
                propEntries = allPropEntries,
                funcEntries = allFuncEntries,
                scanResult = scanResult,
                useKotlinxDatetimeInstant = useKotlinxDatetimeInstant,
            )
        } else {
            null
        }

        return GeneratedResultThrowsArtifacts(
            swiftFile = GeneratedSwiftFile(fileName = SWIFT_FILE_NAME, content = swiftContent),
            kotlinBridgeFileName = KOTLIN_BRIDGE_FILE_NAME,
            kotlinBridgeContent = kotlinBridgeContent,
        )
    }

    /**
     * Returns every declaration [generate] will bridge (and hide from Objective-C) for the same inputs,
     * so the pipeline can exclude them from the other member/top-level generators.
     */
    fun claims(
        scanResult: ResultThrowsScanResult,
        eitherTypeMap: Map<String, EitherTypeSpec>,
        interfaceNames: Set<String> = emptySet(),
        hiddenSealedEnumMap: Map<String, String> = emptyMap(),
        hiddenSealedSubtypeFqNames: Set<String> = emptySet(),
        hiddenKotlinEnumMap: Map<String, String> = emptyMap(),
        renamedTypeMap: Map<String, String> = emptyMap(),
        valueClassMap: Map<String, BridgedValueClassSpec> = emptyMap(),
    ): ResultThrowsClaims {
        val functions = linkedSetOf<Triple<String, String, Int>>()
        val properties = linkedSetOf<Pair<String, String>>()
        for (owner in eligibleOwners(scanResult, valueClassMap, hiddenSealedSubtypeFqNames)) {
            for (prop in owner.properties) {
                properties += owner.fqName to prop.name
            }
            for (fn in owner.functions) {
                val eitherSpec = resolveEitherSpec(owner, fn, scanResult, eitherTypeMap)
                if (isFunctionBridgeable(
                        owner = owner,
                        fn = fn,
                        eitherSpec = eitherSpec,
                        interfaceNames = interfaceNames,
                        hiddenSealedEnumMap = hiddenSealedEnumMap,
                        hiddenKotlinEnumMap = hiddenKotlinEnumMap,
                        renamedTypeMap = renamedTypeMap,
                        valueClassMap = valueClassMap,
                    )
                ) {
                    functions += Triple(owner.fqName, fn.name, fn.params.size)
                }
            }
        }
        return ResultThrowsClaims(functions = functions, properties = properties)
    }

    /** Swift base name of the wrapper [generate] emits for [fn] (`@SwiftName`, ARC `do*` cleanup). */
    internal fun swiftFunctionName(fn: ResultThrowsFunctionDecl, owner: ResultThrowsOwner): String {
        val allowStripDoPrefix = stripDoPrefix && !isExcluded(owner, cleanNamingExcludes)
        val raw = when {
            fn.swiftName != null -> fn.swiftName.baseName
            allowStripDoPrefix && fn.name != "init" -> fn.name
            else -> KotlinObjCNaming.objcMethodName(fn.name)
        }
        return KotlinObjCNaming.escapeSwiftIdentifier(raw)
    }

    /**
     * The effects and return clause of the wrapper [generate] emits for [fn], e.g.
     * `-> Result<Int, any Error>`, `throws(CheckoutError) -> Int`, or `throws`.
     */
    internal fun swiftEffectsAndReturn(
        fn: ResultThrowsFunctionDecl,
        owner: ResultThrowsOwner,
        scanResult: ResultThrowsScanResult,
        interfaceNames: Set<String>,
        hiddenSealedEnumMap: Map<String, String>,
        hiddenKotlinEnumMap: Map<String, String>,
        renamedTypeMap: Map<String, String>,
        valueClassMap: Map<String, BridgedValueClassSpec>,
    ): String {
        fun map(t: KotlinTypeRef, generic: Boolean) = KotlinObjCNaming.mapTypeToSwift(
            typeRef = t,
            parentTypeParamNames = emptySet(),
            interfaceNames = interfaceNames,
            hiddenSealedEnumMap = hiddenSealedEnumMap,
            hiddenKotlinEnumMap = hiddenKotlinEnumMap,
            insideSwiftGeneric = generic,
            bitSize = bitSize,
            unboxPrimitives = refinePrimitives,
            foundationConfig = ownerFoundationConfig(owner),
            renamedTypeMap = renamedTypeMap,
            valueClassMap = valueClassMap,
        )
        val ret = fn.successType?.let { " -> ${map(it, false)}" } ?: ""
        return when (fn.kind) {
            ResultThrowsKind.KOTLIN_RESULT -> "-> Result<${fn.successType?.let { map(it, true) } ?: "Void"}, any Error>"
            ResultThrowsKind.EITHER -> "throws(${map(fn.failureType!!, false)})$ret"
            ResultThrowsKind.THROWS_SINGLE -> {
                val ex = resolveSingleThrowsSwiftType(
                    rawEx = fn.throwsTypes.single(),
                    owner = owner,
                    scanResult = scanResult,
                    interfaceNames = interfaceNames,
                    hiddenSealedEnumMap = hiddenSealedEnumMap,
                    hiddenKotlinEnumMap = hiddenKotlinEnumMap,
                    renamedTypeMap = renamedTypeMap,
                    valueClassMap = valueClassMap,
                )
                "throws($ex)$ret"
            }
            ResultThrowsKind.THROWS_MULTI -> "throws$ret"
        }.trim()
    }

    /** Swift type of the `Result` property [generate] emits for [prop]. */
    internal fun swiftPropertyType(
        prop: ResultPropertyDecl,
        owner: ResultThrowsOwner,
        interfaceNames: Set<String>,
        hiddenSealedEnumMap: Map<String, String>,
        hiddenKotlinEnumMap: Map<String, String>,
        renamedTypeMap: Map<String, String>,
        valueClassMap: Map<String, BridgedValueClassSpec>,
    ): String {
        val value = prop.successType?.let {
            KotlinObjCNaming.mapTypeToSwift(
                typeRef = it,
                parentTypeParamNames = emptySet(),
                interfaceNames = interfaceNames,
                hiddenSealedEnumMap = hiddenSealedEnumMap,
                hiddenKotlinEnumMap = hiddenKotlinEnumMap,
                insideSwiftGeneric = true,
                bitSize = bitSize,
                unboxPrimitives = refinePrimitives,
                foundationConfig = ownerFoundationConfig(owner),
                renamedTypeMap = renamedTypeMap,
                valueClassMap = valueClassMap,
            )
        } ?: "Void"
        return "Result<$value, any Error>"
    }

    private fun eligibleOwners(
        scanResult: ResultThrowsScanResult,
        valueClassMap: Map<String, BridgedValueClassSpec>,
        hiddenSealedSubtypeFqNames: Set<String>,
    ): List<ResultThrowsOwner> = scanResult.owners.filter { owner ->
        when (owner.kind) {
            SuspendOwnerKind.VALUE_CLASS -> valueClassMap.containsKey(owner.fqName)
            SuspendOwnerKind.CLASS_OR_OBJECT,
            SuspendOwnerKind.INTERFACE,
            -> owner.fqName !in hiddenSealedSubtypeFqNames
            else -> true
        }
    }

    private fun resolveEitherSpec(
        owner: ResultThrowsOwner,
        fn: ResultThrowsFunctionDecl,
        scanResult: ResultThrowsScanResult,
        eitherTypeMap: Map<String, EitherTypeSpec>,
    ): EitherTypeSpec? {
        if (fn.kind != ResultThrowsKind.EITHER) return null
        val rawEither = fn.eitherTypeName ?: return null
        val resolvedEither = SuspendFunctionParser.resolveTypeFqName(
            raw = rawEither,
            packageName = owner.packageName,
            enclosingNames = owner.enclosingNames,
            imports = owner.imports,
            wildcardImports = owner.wildcardImports,
            knownTypeFqNames = scanResult.knownTypeFqNames,
            knownTypesBySimple = scanResult.knownTypesBySimpleName,
        )
        return eitherTypeMap[resolvedEither]
            ?: eitherTypeMap[rawEither]
            ?: eitherTypeMap[rawEither.substringAfterLast('.')]
    }

    /**
     * `Either<E, T>` functions are only bridged when the destructuring spec is known and `E` maps to a
     * Swift type that can conform to `Error` (required by `throws(E)`); otherwise they keep their
     * standard (refined) export.
     */
    private fun isFunctionBridgeable(
        owner: ResultThrowsOwner,
        fn: ResultThrowsFunctionDecl,
        eitherSpec: EitherTypeSpec?,
        interfaceNames: Set<String>,
        hiddenSealedEnumMap: Map<String, String>,
        hiddenKotlinEnumMap: Map<String, String>,
        renamedTypeMap: Map<String, String>,
        valueClassMap: Map<String, BridgedValueClassSpec>,
    ): Boolean {
        if (fn.kind != ResultThrowsKind.EITHER) return true
        if (eitherSpec == null || fn.failureType == null) return false
        val failureSwift = KotlinObjCNaming.mapTypeToSwift(
            typeRef = fn.failureType,
            parentTypeParamNames = emptySet(),
            interfaceNames = interfaceNames,
            hiddenSealedEnumMap = hiddenSealedEnumMap,
            hiddenKotlinEnumMap = hiddenKotlinEnumMap,
            bitSize = bitSize,
            unboxPrimitives = refinePrimitives,
            foundationConfig = ownerFoundationConfig(owner),
            renamedTypeMap = renamedTypeMap,
            valueClassMap = valueClassMap,
        )
        return canConformToSwiftError(failureSwift)
    }

    /**
     * Swift names of scanned Kotlin classes that (transitively) extend an external exception type
     * (`Throwable`, `Exception`, `IllegalStateException`, `IOException`, ...). These already conform to
     * `Error` through `KotlinThrowable` and must not get a redundant conformance.
     */
    private fun throwableSubclassSwiftNames(
        scanResult: ResultThrowsScanResult,
        interfaceNames: Set<String>,
        renamedTypeMap: Map<String, String>,
    ): Set<String> {
        val memo = mutableMapOf<String, Boolean>()
        fun isThrowable(fq: String, visiting: MutableSet<String>): Boolean {
            memo[fq]?.let { return it }
            if (!visiting.add(fq)) return false
            val result = scanResult.supertypeMap[fq].orEmpty().any { sup ->
                if (sup in scanResult.knownTypeFqNames) {
                    isThrowable(sup, visiting)
                } else {
                    val simple = sup.substringAfterLast('.')
                    simple == "Throwable" || simple.endsWith("Exception") || simple.endsWith("Error")
                }
            }
            memo[fq] = result
            return result
        }
        return scanResult.supertypeMap.keys
            .filter { isThrowable(it, mutableSetOf()) }
            .map { fq ->
                KotlinObjCNaming.mapTypeToSwift(
                    typeRef = KotlinTypeRef(name = fq),
                    parentTypeParamNames = emptySet(),
                    interfaceNames = interfaceNames,
                    bitSize = bitSize,
                    unboxPrimitives = refinePrimitives,
                    foundationConfig = FoundationConfig.DISABLED,
                    renamedTypeMap = renamedTypeMap,
                )
            }
            .toSet()
    }

    private fun hasNonGenericAncestorFunction(
        ownerFqName: String,
        funName: String,
        arity: Int,
        supertypeMap: Map<String, List<String>>,
        declaredByOwner: Map<String, Set<Pair<String, Int>>>,
    ): Boolean {
        val visited = mutableSetOf(ownerFqName)
        val queue = ArrayDeque<String>()
        supertypeMap[ownerFqName]?.forEach { queue.addLast(it) }
        while (queue.isNotEmpty()) {
            val current = queue.removeFirst()
            if (!visited.add(current)) continue
            if (declaredByOwner[current]?.contains(funName to arity) == true) return true
            supertypeMap[current]?.forEach { queue.addLast(it) }
        }
        return false
    }

    private fun hasNonGenericAncestorProperty(
        ownerFqName: String,
        propName: String,
        supertypeMap: Map<String, List<String>>,
        declaredByOwner: Map<String, Set<String>>,
    ): Boolean {
        val visited = mutableSetOf(ownerFqName)
        val queue = ArrayDeque<String>()
        supertypeMap[ownerFqName]?.forEach { queue.addLast(it) }
        while (queue.isNotEmpty()) {
            val current = queue.removeFirst()
            if (!visited.add(current)) continue
            if (declaredByOwner[current]?.contains(propName) == true) return true
            supertypeMap[current]?.forEach { queue.addLast(it) }
        }
        return false
    }

    private fun renderSwiftFile(
        orderedOwners: List<ResultThrowsOwner>,
        propsByOwner: Map<ResultThrowsOwner, List<BridgedResultPropEntry>>,
        funcsByOwner: Map<ResultThrowsOwner, List<BridgedResultThrowsFuncEntry>>,
        scanResult: ResultThrowsScanResult,
        hierarchies: List<SealedHierarchy>,
        interfaceNames: Set<String>,
        hiddenSealedEnumMap: Map<String, String>,
        hiddenKotlinEnumMap: Map<String, String>,
        subtypeHiddenSwiftNames: Map<String, String>,
        renamedTypeMap: Map<String, String>,
        valueClassMap: Map<String, BridgedValueClassSpec>,
        alreadySendableSwiftNames: Set<String>,
        errorConformanceSwiftTypes: Set<String>,
        throwableSwiftNames: Set<String>,
        hasSyncBridges: Boolean,
        includeKotlinSuspendError: Boolean,
        usedFoundationTypes: MutableSet<FoundationTypeKind>?,
        kdoc: KDocIndex,
    ): String = buildString {
        appendLine("// Generated by kotlin-swift-support. Do not edit manually.")
        appendLine("import Foundation")
        appendLine()
        appendLine("// MARK: - Kotlin Error Conformances")
        appendLine()
        appendLine("extension KotlinThrowable: @unchecked Sendable {}")
        appendLine("extension KotlinThrowable: Error, LocalizedError {")
        appendLine("    public var errorDescription: String? {")
        appendLine("        message")
        appendLine("    }")
        appendLine("}")

        val knownSendableNames = alreadySendableSwiftNames +
            hiddenKotlinEnumMap.values +
            valueClassMap.values.map { it.swiftName }

        for (swiftErrType in errorConformanceSwiftTypes.sorted()) {
            // Kotlin exception subclasses already inherit `Error` from `KotlinThrowable`.
            if (swiftErrType == "KotlinThrowable" || swiftErrType in throwableSwiftNames) continue
            appendLine()
            if (swiftErrType !in knownSendableNames) {
                appendLine("extension $swiftErrType: @unchecked Sendable {}")
            }
            appendLine("extension $swiftErrType: Error {}")
        }

        if (includeKotlinSuspendError) {
            appendLine()
            appendLine("/// Typed error envelope for cancellable Kotlin `suspend` functions returning a typed failure.")
            appendLine("public enum KotlinSuspendError<Failure: Error>: Error {")
            appendLine("    case failure(Failure)")
            appendLine("    case cancelled")
            appendLine("    case unexpected(any Error)")
            appendLine("}")
            appendLine()
            appendLine("extension KotlinSuspendError: Sendable where Failure: Sendable {}")
        }

        if (hasSyncBridges) {
            appendLine()
            append(renderSyncHelpers())
        }

        for (owner in orderedOwners) {
            val props = propsByOwner[owner].orEmpty()
            val funcs = funcsByOwner[owner].orEmpty()
            if (props.isEmpty() && funcs.isEmpty()) continue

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

            val ownerSwiftName = props.firstOrNull()?.ownerSwiftName ?: funcs.first().ownerSwiftName
            appendLine()
            appendLine("// MARK: - $ownerSwiftName")
            appendLine()

            when {
                owner.kind == SuspendOwnerKind.TOP_LEVEL -> {
                    var emitted = 0
                    for (entry in props) {
                        if (emitted++ > 0) appendLine()
                        appendDocComment(kdoc.topLevelPropertyDoc(owner.fileNameStem, entry.prop.name), includeParams = false, includeReturns = false)
                        appendSwiftResultProperty(
                            entry = entry,
                            indent = "",
                            visibilityPrefix = "public ",
                            interfaceNames = interfaceNames,
                            hiddenSealedEnumMap = hiddenSealedEnumMap,
                            hiddenKotlinEnumMap = hiddenKotlinEnumMap,
                            renamedTypeMap = renamedTypeMap,
                            valueClassMap = valueClassMap,
                            ownerFoundation = ownerFoundation,
                            usedFoundationTypes = usedFoundationTypes,
                        )
                    }
                    for (entry in funcs) {
                        if (emitted++ > 0) appendLine()
                        appendDocComment(kdoc.topLevelFunctionDoc(owner.fileNameStem, entry.fn.name, entry.fn.params.size))
                        appendSwiftFunction(
                            entry = entry,
                            indent = "",
                            visibilityPrefix = "public ",
                            allowStripDoPrefix = allowStripDoPrefix,
                            scanResult = scanResult,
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
                    val protocolName = "_${ownerSwiftName}ResultThrowsRefined"
                    appendLine("public protocol $protocolName {}")
                    appendLine("extension $ownerSwiftName: $protocolName {}")
                    appendLine("public extension $protocolName {")
                    var emitted = 0
                    for (entry in props) {
                        if (emitted++ > 0) appendLine()
                        appendDocComment(kdoc.propertyDoc(owner.fqName, entry.prop.name), indent = "    ", includeParams = false, includeReturns = false)
                        appendSwiftResultProperty(
                            entry = entry,
                            indent = "    ",
                            visibilityPrefix = "",
                            interfaceNames = interfaceNames,
                            hiddenSealedEnumMap = hiddenSealedEnumMap,
                            hiddenKotlinEnumMap = hiddenKotlinEnumMap,
                            renamedTypeMap = renamedTypeMap,
                            valueClassMap = valueClassMap,
                            ownerFoundation = ownerFoundation,
                            usedFoundationTypes = usedFoundationTypes,
                        )
                    }
                    for (entry in funcs) {
                        if (emitted++ > 0) appendLine()
                        appendDocComment(kdoc.functionDoc(owner.fqName, entry.fn.name, entry.fn.params.size), indent = "    ")
                        appendSwiftFunction(
                            entry = entry,
                            indent = "    ",
                            visibilityPrefix = "",
                            allowStripDoPrefix = allowStripDoPrefix,
                            scanResult = scanResult,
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
                    var emitted = 0
                    for (entry in props) {
                        if (emitted++ > 0) appendLine()
                        appendDocComment(kdoc.propertyDoc(owner.fqName, entry.prop.name), indent = "    ", includeParams = false, includeReturns = false)
                        appendSwiftResultProperty(
                            entry = entry,
                            indent = "    ",
                            visibilityPrefix = "",
                            interfaceNames = interfaceNames,
                            hiddenSealedEnumMap = hiddenSealedEnumMap,
                            hiddenKotlinEnumMap = hiddenKotlinEnumMap,
                            renamedTypeMap = renamedTypeMap,
                            valueClassMap = valueClassMap,
                            ownerFoundation = ownerFoundation,
                            usedFoundationTypes = usedFoundationTypes,
                        )
                    }
                    for (entry in funcs) {
                        if (emitted++ > 0) appendLine()
                        appendDocComment(kdoc.functionDoc(owner.fqName, entry.fn.name, entry.fn.params.size), indent = "    ")
                        appendSwiftFunction(
                            entry = entry,
                            indent = "    ",
                            visibilityPrefix = "",
                            allowStripDoPrefix = allowStripDoPrefix,
                            scanResult = scanResult,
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

    private fun renderSyncHelpers(): String = """
        // MARK: - Synchronous Result & Typed Throws Helpers

        // Kotlin lambdas import as `@escaping` blocks; the bridge invokes them synchronously.
        @inline(__always)
        private func _kotlinSwiftSyncResult<Value, Failure: Error>(
            _ run: (
                _ onSuccess: @escaping (Value) -> Void,
                _ onFailure: @escaping (Failure) -> Void
            ) -> Void
        ) -> Result<Value, Failure> {
            var outcome: Result<Value, Failure>!
            run(
                { outcome = .success(${'$'}0) },
                { outcome = .failure(${'$'}0) }
            )
            return outcome
        }

        @inline(__always)
        private func _kotlinSwiftSyncThrows<Value, Failure: Error>(
            _ run: (
                _ onSuccess: @escaping (Value) -> Void,
                _ onFailure: @escaping (Failure) -> Void
            ) -> Void
        ) throws(Failure) -> Value {
            var outcome: Result<Value, Failure>!
            run(
                { outcome = .success(${'$'}0) },
                { outcome = .failure(${'$'}0) }
            )
            return try outcome.get()
        }
    """.trimIndent() + "\n"

    private fun StringBuilder.appendSwiftResultProperty(
        entry: BridgedResultPropEntry,
        indent: String,
        visibilityPrefix: String,
        interfaceNames: Set<String>,
        hiddenSealedEnumMap: Map<String, String>,
        hiddenKotlinEnumMap: Map<String, String>,
        renamedTypeMap: Map<String, String>,
        valueClassMap: Map<String, BridgedValueClassSpec>,
        ownerFoundation: FoundationConfig,
        usedFoundationTypes: MutableSet<FoundationTypeKind>?,
    ) {
        val prop = entry.prop
        if (usedFoundationTypes != null) {
            prop.successType?.let { FoundationBridge.collectUsedTypes(it, ownerFoundation, usedFoundationTypes) }
        }
        val swiftPropName = KotlinObjCNaming.escapeSwiftIdentifier(prop.swiftName ?: prop.name)
        val swiftValueType = prop.successType?.let {
            KotlinObjCNaming.mapTypeToSwift(
                typeRef = it,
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
        } ?: "Void"

        val bridgeArgs = mutableListOf<String>()
        if (entry.receiverSwiftExpr != null) {
            bridgeArgs += "kssReceiver_: ${entry.receiverSwiftExpr}"
        }
        val onSuccess = if (prop.successType == null) {
            "{ _kssSuccess(()) }"
        } else {
            val converted = convertCallbackValue(
                expr = "_kssRaw",
                typeRef = prop.successType,
                hiddenSealedEnumMap = hiddenSealedEnumMap,
                hiddenKotlinEnumMap = hiddenKotlinEnumMap,
                ownerFoundation = ownerFoundation,
                valueClassMap = valueClassMap,
            )
            "{ _kssRaw in _kssSuccess($converted) }"
        }
        bridgeArgs += "kssOnSuccess_: $onSuccess"
        bridgeArgs += "kssOnFailure_: { _kssErr in _kssFailure(_kssErr) }"

        appendLine("${indent}${visibilityPrefix}var $swiftPropName: Result<$swiftValueType, any Error> {")
        appendLine("$indent    _kotlinSwiftSyncResult { (_kssSuccess: @escaping (${callbackParamType(swiftValueType)}) -> Void, _kssFailure: @escaping (any Error) -> Void) in")
        appendLine("$indent        KotlinSwiftResultBridge.shared.${entry.bridgeId}(")
        for ((i, arg) in bridgeArgs.withIndex()) {
            val comma = if (i < bridgeArgs.lastIndex) "," else ""
            appendLine("$indent            $arg$comma")
        }
        appendLine("$indent        )")
        appendLine("$indent    }")
        appendLine("$indent}")
    }

    private fun StringBuilder.appendSwiftFunction(
        entry: BridgedResultThrowsFuncEntry,
        indent: String,
        visibilityPrefix: String,
        allowStripDoPrefix: Boolean,
        scanResult: ResultThrowsScanResult,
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
            fn.successType?.let { FoundationBridge.collectUsedTypes(it, ownerFoundation, usedFoundationTypes) }
            fn.failureType?.let { FoundationBridge.collectUsedTypes(it, ownerFoundation, usedFoundationTypes) }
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

        val swiftValueType = fn.successType?.let {
            KotlinObjCNaming.mapTypeToSwift(
                typeRef = it,
                parentTypeParamNames = emptySet(),
                interfaceNames = interfaceNames,
                hiddenSealedEnumMap = hiddenSealedEnumMap,
                hiddenKotlinEnumMap = hiddenKotlinEnumMap,
                insideSwiftGeneric = fn.kind == ResultThrowsKind.KOTLIN_RESULT,
                bitSize = bitSize,
                unboxPrimitives = refinePrimitives,
                foundationConfig = ownerFoundation,
                renamedTypeMap = renamedTypeMap,
                valueClassMap = valueClassMap,
            )
        } ?: "Void"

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

        val onSuccessClosure = if (fn.successType == null) {
            "{ _kssSuccess(()) }"
        } else {
            val converted = convertCallbackValue(
                expr = "_kssRaw",
                typeRef = fn.successType,
                hiddenSealedEnumMap = hiddenSealedEnumMap,
                hiddenKotlinEnumMap = hiddenKotlinEnumMap,
                ownerFoundation = ownerFoundation,
                valueClassMap = valueClassMap,
            )
            "{ _kssRaw in _kssSuccess($converted) }"
        }

        when (fn.kind) {
            ResultThrowsKind.KOTLIN_RESULT -> {
                bridgeArgs += "kssOnSuccess_: $onSuccessClosure"
                bridgeArgs += "kssOnFailure_: { _kssErr in _kssFailure(_kssErr) }"
                appendLine("${indent}${visibilityPrefix}func $swiftFunName($paramsSig) -> Result<$swiftValueType, any Error> {")
                appendLine("$indent    _kotlinSwiftSyncResult { (_kssSuccess: @escaping (${callbackParamType(swiftValueType)}) -> Void, _kssFailure: @escaping (any Error) -> Void) in")
                appendLine("$indent        KotlinSwiftResultBridge.shared.${entry.bridgeId}(")
                for ((i, arg) in bridgeArgs.withIndex()) {
                    val comma = if (i < bridgeArgs.lastIndex) "," else ""
                    appendLine("$indent            $arg$comma")
                }
                appendLine("$indent        )")
                appendLine("$indent    }")
                appendLine("$indent}")
            }
            ResultThrowsKind.EITHER -> {
                val failureType = fn.failureType!!
                val swiftFailureType = KotlinObjCNaming.mapTypeToSwift(
                    typeRef = failureType,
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
                val errConverted = convertCallbackValue(
                    expr = "_kssErr",
                    typeRef = failureType,
                    hiddenSealedEnumMap = hiddenSealedEnumMap,
                    hiddenKotlinEnumMap = hiddenKotlinEnumMap,
                    ownerFoundation = ownerFoundation,
                    valueClassMap = valueClassMap,
                )
                bridgeArgs += "kssOnSuccess_: $onSuccessClosure"
                bridgeArgs += "kssOnFailure_: { _kssErr in _kssFailure($errConverted) }"
                val retSig = if (fn.successType == null) "" else " -> $swiftValueType"
                appendLine("${indent}${visibilityPrefix}func $swiftFunName($paramsSig) throws($swiftFailureType)$retSig {")
                appendLine("$indent    try _kotlinSwiftSyncThrows { (_kssSuccess: @escaping (${callbackParamType(swiftValueType)}) -> Void, _kssFailure: @escaping ($swiftFailureType) -> Void) in")
                appendLine("$indent        KotlinSwiftResultBridge.shared.${entry.bridgeId}(")
                for ((i, arg) in bridgeArgs.withIndex()) {
                    val comma = if (i < bridgeArgs.lastIndex) "," else ""
                    appendLine("$indent            $arg$comma")
                }
                appendLine("$indent        )")
                appendLine("$indent    }")
                appendLine("$indent}")
            }
            ResultThrowsKind.THROWS_SINGLE -> {
                val exSwiftType = resolveSingleThrowsSwiftType(
                    rawEx = fn.throwsTypes.single(),
                    owner = entry.owner,
                    scanResult = scanResult,
                    interfaceNames = interfaceNames,
                    hiddenSealedEnumMap = hiddenSealedEnumMap,
                    hiddenKotlinEnumMap = hiddenKotlinEnumMap,
                    renamedTypeMap = renamedTypeMap,
                    valueClassMap = valueClassMap,
                )
                bridgeArgs += "kssOnSuccess_: $onSuccessClosure"
                bridgeArgs += "kssOnFailure_: { _kssErr in _kssFailure(_kssErr) }"
                val retSig = if (fn.successType == null) "" else " -> $swiftValueType"
                appendLine("${indent}${visibilityPrefix}func $swiftFunName($paramsSig) throws($exSwiftType)$retSig {")
                appendLine("$indent    try _kotlinSwiftSyncThrows { (_kssSuccess: @escaping (${callbackParamType(swiftValueType)}) -> Void, _kssFailure: @escaping ($exSwiftType) -> Void) in")
                appendLine("$indent        KotlinSwiftResultBridge.shared.${entry.bridgeId}(")
                for ((i, arg) in bridgeArgs.withIndex()) {
                    val comma = if (i < bridgeArgs.lastIndex) "," else ""
                    appendLine("$indent            $arg$comma")
                }
                appendLine("$indent        )")
                appendLine("$indent    }")
                appendLine("$indent}")
            }
            ResultThrowsKind.THROWS_MULTI -> {
                bridgeArgs += "kssOnSuccess_: $onSuccessClosure"
                bridgeArgs += "kssOnFailure_: { _kssErr in _kssFailure(_kssErr) }"
                val retSig = if (fn.successType == null) "" else " -> $swiftValueType"
                appendLine("${indent}${visibilityPrefix}func $swiftFunName($paramsSig) throws$retSig {")
                appendLine("$indent    try _kotlinSwiftSyncThrows { (_kssSuccess: @escaping (${callbackParamType(swiftValueType)}) -> Void, _kssFailure: @escaping (any Error) -> Void) in")
                appendLine("$indent        KotlinSwiftResultBridge.shared.${entry.bridgeId}(")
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

    /** `(Void) -> Void` warns in Swift: a single `Void` parameter is spelled `(()) -> Void`. */
    private fun callbackParamType(swiftValueType: String): String =
        if (swiftValueType == "Void") "()" else swiftValueType

    private fun resolveSingleThrowsSwiftType(
        rawEx: String,
        owner: ResultThrowsOwner,
        scanResult: ResultThrowsScanResult,
        interfaceNames: Set<String>,
        hiddenSealedEnumMap: Map<String, String>,
        hiddenKotlinEnumMap: Map<String, String>,
        renamedTypeMap: Map<String, String>,
        valueClassMap: Map<String, BridgedValueClassSpec>,
    ): String {
        val resolvedFq = resolveExceptionKotlinType(rawEx, owner, scanResult)
        if (resolvedFq in scanResult.knownTypeFqNames) {
            return KotlinObjCNaming.mapTypeToSwift(
                typeRef = KotlinTypeRef(name = resolvedFq),
                parentTypeParamNames = emptySet(),
                interfaceNames = interfaceNames,
                hiddenSealedEnumMap = hiddenSealedEnumMap,
                hiddenKotlinEnumMap = hiddenKotlinEnumMap,
                bitSize = bitSize,
                unboxPrimitives = refinePrimitives,
                foundationConfig = FoundationConfig.DISABLED,
                renamedTypeMap = renamedTypeMap,
                valueClassMap = valueClassMap,
            )
        }
        return "KotlinThrowable"
    }

    private fun renderKotlinBridge(
        propEntries: List<BridgedResultPropEntry>,
        funcEntries: List<BridgedResultThrowsFuncEntry>,
        scanResult: ResultThrowsScanResult,
        useKotlinxDatetimeInstant: Boolean,
    ): String = buildString {
        appendLine("// Generated by kotlin-swift-support. Do not edit manually.")
        appendLine("@file:Suppress(\"OPT_IN_USAGE\", \"DEPRECATION\", \"REDUNDANT_OPT_IN\", \"UNCHECKED_CAST\")")
        appendLine("package com.fathy.kotlinswiftsupport.runtime")
        appendLine()
        appendLine("/**")
        appendLine(" * Synchronous bridge for `kotlin.Result<T>`, `Either<E, T>`, and `@Throws` functions.")
        appendLine(" */")
        appendLine("object KotlinSwiftResultBridge {")

        var emitted = 0
        for (entry in propEntries) {
            if (emitted++ > 0) appendLine()
            val owner = entry.owner
            val prop = entry.prop
            val params = mutableListOf<String>()
            if (entry.receiverKotlinType != null) {
                params += "kssReceiver_: ${entry.receiverKotlinType}"
            }
            val retKotlinType = prop.successType?.let {
                resolveKotlinType(it, owner, scanResult, useKotlinxDatetimeInstant)
            }
            params += if (retKotlinType != null) "kssOnSuccess_: ($retKotlinType) -> Unit" else "kssOnSuccess_: () -> Unit"
            params += "kssOnFailure_: (Throwable) -> Unit"

            val accessExpr = when {
                owner.kind == SuspendOwnerKind.TOP_LEVEL -> {
                    if (owner.packageName.isNotEmpty()) "${owner.packageName}.${prop.name}" else prop.name
                }
                entry.valueClassSpec != null -> "${owner.fqName}(kssReceiver_).${prop.name}"
                else -> "kssReceiver_.${prop.name}"
            }

            appendLine("    fun ${entry.bridgeId}(")
            for (p in params) appendLine("        $p,")
            appendLine("    ) {")
            appendLine("        val res = $accessExpr")
            appendLine("        if (res.isSuccess) {")
            if (retKotlinType != null) {
                appendLine("            kssOnSuccess_(res.getOrNull() as $retKotlinType)")
            } else {
                appendLine("            kssOnSuccess_()")
            }
            appendLine("        } else {")
            appendLine("            kssOnFailure_(res.exceptionOrNull()!!)")
            appendLine("        }")
            appendLine("    }")
        }

        for (entry in funcEntries) {
            if (emitted++ > 0) appendLine()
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
            val retKotlinType = fn.successType?.let {
                resolveKotlinType(it, owner, scanResult, useKotlinxDatetimeInstant)
            }
            params += if (retKotlinType != null) "kssOnSuccess_: ($retKotlinType) -> Unit" else "kssOnSuccess_: () -> Unit"

            val callArgs = fn.params.joinToString(", ") { it.name }
            val callExpr = when {
                owner.kind == SuspendOwnerKind.TOP_LEVEL -> {
                    val target = if (owner.packageName.isNotEmpty()) "${owner.packageName}.${fn.name}" else fn.name
                    "$target($callArgs)"
                }
                entry.valueClassSpec != null -> "${owner.fqName}(kssReceiver_).${fn.name}($callArgs)"
                else -> "kssReceiver_.${fn.name}($callArgs)"
            }

            when (fn.kind) {
                ResultThrowsKind.KOTLIN_RESULT -> {
                    params += "kssOnFailure_: (Throwable) -> Unit"
                    appendLine("    fun ${entry.bridgeId}(")
                    for (p in params) appendLine("        $p,")
                    appendLine("    ) {")
                    appendLine("        val res = $callExpr")
                    appendLine("        if (res.isSuccess) {")
                    if (retKotlinType != null) {
                        appendLine("            kssOnSuccess_(res.getOrNull() as $retKotlinType)")
                    } else {
                        appendLine("            kssOnSuccess_()")
                    }
                    appendLine("        } else {")
                    appendLine("            kssOnFailure_(res.exceptionOrNull()!!)")
                    appendLine("        }")
                    appendLine("    }")
                }
                ResultThrowsKind.EITHER -> {
                    val eitherSpec = entry.eitherSpec!!
                    val failKotlinType = resolveKotlinType(fn.failureType!!, owner, scanResult, useKotlinxDatetimeInstant)
                    params += "kssOnFailure_: ($failKotlinType) -> Unit"
                    appendLine("    fun ${entry.bridgeId}(")
                    for (p in params) appendLine("        $p,")
                    appendLine("    ) {")
                    appendLine("        when (val res = $callExpr) {")
                    if (retKotlinType != null) {
                        appendLine("            is ${eitherSpec.rightSubtypeFqName} -> kssOnSuccess_(res.${eitherSpec.rightPropertyName} as $retKotlinType)")
                    } else {
                        appendLine("            is ${eitherSpec.rightSubtypeFqName} -> kssOnSuccess_()")
                    }
                    appendLine("            is ${eitherSpec.leftSubtypeFqName} -> kssOnFailure_(res.${eitherSpec.leftPropertyName} as $failKotlinType)")
                    appendLine("        }")
                    appendLine("    }")
                }
                ResultThrowsKind.THROWS_SINGLE -> {
                    val exFq = resolveExceptionKotlinType(fn.throwsTypes.single(), owner, scanResult)
                    val callbackExType = if (exFq in scanResult.knownTypeFqNames) exFq else "Throwable"
                    params += "kssOnFailure_: ($callbackExType) -> Unit"
                    appendLine("    fun ${entry.bridgeId}(")
                    for (p in params) appendLine("        $p,")
                    appendLine("    ) {")
                    appendLine("        try {")
                    if (retKotlinType != null) {
                        appendLine("            kssOnSuccess_($callExpr)")
                    } else {
                        appendLine("            $callExpr")
                        appendLine("            kssOnSuccess_()")
                    }
                    appendLine("        } catch (e: $exFq) {")
                    appendLine("            kssOnFailure_(e)")
                    appendLine("        }")
                    appendLine("    }")
                }
                ResultThrowsKind.THROWS_MULTI -> {
                    params += "kssOnFailure_: (Throwable) -> Unit"
                    appendLine("    fun ${entry.bridgeId}(")
                    for (p in params) appendLine("        $p,")
                    appendLine("    ) {")
                    appendLine("        try {")
                    if (retKotlinType != null) {
                        appendLine("            kssOnSuccess_($callExpr)")
                    } else {
                        appendLine("            $callExpr")
                        appendLine("            kssOnSuccess_()")
                    }
                    for (rawEx in fn.throwsTypes) {
                        val exFq = resolveExceptionKotlinType(rawEx, owner, scanResult)
                        appendLine("        } catch (e: $exFq) {")
                        appendLine("            kssOnFailure_(e)")
                    }
                    appendLine("        }")
                    appendLine("    }")
                }
            }
        }

        appendLine("}")
    }

    private fun convertCallbackValue(
        expr: String,
        typeRef: KotlinTypeRef,
        hiddenSealedEnumMap: Map<String, String>,
        hiddenKotlinEnumMap: Map<String, String>,
        ownerFoundation: FoundationConfig,
        valueClassMap: Map<String, BridgedValueClassSpec>,
    ): String {
        val simple = typeRef.name.substringAfterLast('.')
        KotlinObjCNaming.primitiveSpec(simple, bitSize)?.let { spec ->
            return when {
                typeRef.isNullable && refinePrimitives -> {
                    if (spec.needsWidthCast) "$expr.map { ${spec.swiftType}(\$0.${spec.unboxAccessor}) }"
                    else "$expr?.${spec.unboxAccessor}"
                }
                typeRef.isNullable && !refinePrimitives -> expr
                refinePrimitives && spec.needsWidthCast -> "${spec.swiftType}($expr.${spec.unboxAccessor})"
                else -> "$expr.${spec.unboxAccessor}"
            }
        }
        if (simple == "Char" && !typeRef.isNullable) return "$expr.uint16Value"
        FoundationBridge.specFor(typeRef, ownerFoundation)?.let { spec ->
            return FoundationBridge.kotlinToSwiftExpr(
                expr = expr,
                typeRef = typeRef,
                spec = spec,
                insideCollection = spec.isValueClass,
            )
        }
        if (valueClassMap.containsKey(typeRef.name) || valueClassMap.containsKey(simple)) {
            return SwiftValueBridge.kotlinToSwiftExpr(
                expr = expr,
                typeRef = typeRef,
                bitSize = bitSize,
                refinePrimitives = refinePrimitives,
                hiddenEnumMap = hiddenSealedEnumMap,
                hiddenKotlinEnumMap = hiddenKotlinEnumMap,
                insideCollection = true,
                foundationConfig = ownerFoundation,
                valueClassMap = valueClassMap,
            )
        }
        return SwiftValueBridge.kotlinToSwiftExpr(
            expr = expr,
            typeRef = typeRef,
            bitSize = bitSize,
            refinePrimitives = refinePrimitives,
            hiddenEnumMap = hiddenSealedEnumMap,
            hiddenKotlinEnumMap = hiddenKotlinEnumMap,
            insideCollection = false,
            foundationConfig = ownerFoundation,
            valueClassMap = valueClassMap,
        )
    }

    private fun resolveExceptionKotlinType(
        rawEx: String,
        owner: ResultThrowsOwner,
        scanResult: ResultThrowsScanResult,
    ): String {
        if (rawEx in STDLIB_EXCEPTION_TYPES) return rawEx
        if (rawEx == "CancellationException") return "kotlinx.coroutines.CancellationException"
        if ('.' in rawEx && rawEx.first().isLowerCase()) return rawEx
        val firstSeg = rawEx.substringBefore('.')
        owner.imports[firstSeg]?.let { imported ->
            return if ('.' in rawEx) "$imported.${rawEx.substringAfter('.')}" else imported
        }
        return SuspendFunctionParser.resolveTypeFqName(
            raw = rawEx,
            packageName = owner.packageName,
            enclosingNames = if (owner.kind == SuspendOwnerKind.TOP_LEVEL) emptyList() else owner.enclosingNames + owner.simpleName,
            imports = owner.imports,
            wildcardImports = owner.wildcardImports,
            knownTypeFqNames = scanResult.knownTypeFqNames,
            knownTypesBySimple = scanResult.knownTypesBySimpleName,
        )
    }

    private fun resolveKotlinType(
        typeRef: KotlinTypeRef,
        owner: ResultThrowsOwner,
        scanResult: ResultThrowsScanResult,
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

    private fun ownerFoundationConfig(owner: ResultThrowsOwner): FoundationConfig =
        if (isExcluded(owner, foundationExcludes)) FoundationConfig.DISABLED else foundationConfig

    private fun isExcluded(owner: ResultThrowsOwner, excludes: Set<String>): Boolean =
        owner.simpleName in excludes ||
            owner.relativeQualifiedName in excludes ||
            owner.fqName in excludes ||
            (owner.fileNameStem.isNotEmpty() && owner.fileNameStem in excludes)

    companion object {
        const val SWIFT_FILE_NAME = "KotlinResultsAndThrows.swift"
        const val KOTLIN_BRIDGE_FILE_NAME = "KotlinSwiftResultBridge.kt"

        internal fun canConformToSwiftError(swiftType: String): Boolean {
            if (swiftType.endsWith("?")) return false
            if (swiftType.startsWith("any ") || swiftType.startsWith("(") || swiftType.startsWith("[")) return false
            if ('<' in swiftType) return false
            if (swiftType in NON_ERROR_SWIFT_TYPES) return false
            return true
        }

        private val NON_ERROR_SWIFT_TYPES = setOf(
            "Any", "Void", "String", "Bool",
            "Int", "Int8", "Int16", "Int32", "Int64",
            "UInt", "UInt8", "UInt16", "UInt32", "UInt64",
            "Float", "Double", "Date", "UUID", "Data", "DateComponents", "TimeZone",
        )

        private val STDLIB_EXCEPTION_TYPES = setOf(
            "Throwable", "Exception", "RuntimeException", "Error",
            "IllegalArgumentException", "IllegalStateException", "IndexOutOfBoundsException",
            "NoSuchElementException", "UnsupportedOperationException", "NullPointerException",
            "NumberFormatException", "ArithmeticException", "ClassCastException",
            "ConcurrentModificationException", "AssertionError",
        )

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
