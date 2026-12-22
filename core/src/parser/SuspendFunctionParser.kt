package com.fathy.kotlinswiftsupport.parser

import com.fathy.kotlinswiftsupport.PlatformBitSize
import com.fathy.kotlinswiftsupport.model.KotlinTypeRef
import com.fathy.kotlinswiftsupport.model.ParsedSwiftFunctionName
import com.fathy.kotlinswiftsupport.model.SealedFunctionParam
import com.fathy.kotlinswiftsupport.model.SuspendFunctionDecl
import com.fathy.kotlinswiftsupport.model.SuspendFunctionOwner
import com.fathy.kotlinswiftsupport.model.SuspendOwnerKind
import com.fathy.kotlinswiftsupport.model.SuspendScanResult
import com.fathy.kotlinswiftsupport.model.Visibility
import com.fathy.kotlinswiftsupport.swift.FoundationBridge
import com.fathy.kotlinswiftsupport.swift.KotlinObjCNaming

/**
 * Scans public Kotlin classes, objects, interfaces, enums, sealed hierarchies, value classes, and
 * top-level files for `suspend` functions eligible for cancellable Swift `async throws` bridging.
 */
internal class SuspendFunctionParser {

    fun parseSources(
        sources: List<ScannedSource>,
        exclude: Set<String> = emptySet(),
        memberFunctionRenames: Map<Pair<String, String>, ParsedSwiftFunctionName> = emptyMap(),
        topLevelSuspendFunctionRenames: Map<Pair<String, String>, ParsedSwiftFunctionName> = emptyMap(),
        extensionSuspendFunctionRenames: Map<Pair<String, String>, ParsedSwiftFunctionName> = emptyMap(),
        tracedObservableFqNames: Set<String> = emptySet(),
        observableAncestorsByFqName: Map<String, Set<String>> = emptyMap(),
        canEmitSwiftWhereConstraints: (ownerFq: String, constraints: Map<String, List<KotlinTypeRef>>) -> Boolean = { _, _ -> false },
    ): SuspendScanResult {
        val allOwners = mutableListOf<SuspendFunctionOwner>()
        val knownTypeFqNames = linkedSetOf<String>()
        val knownTypesBySimple = linkedMapOf<String, MutableList<String>>()
        val rawSupertypes = mutableListOf<RawSupertypeRecord>()
        val rawTypes = mutableListOf<RawSuspendTypeRecord>()
        val rawExtensions = mutableListOf<RawSuspendExtensionRecord>()

        for (source in sources) {
            val tokens = KotlinLexer(source.content).tokenize()
            val fileResult = SingleFileSuspendScanner(
                tokens = tokens,
                sourcePath = source.path,
                exclude = exclude,
                memberFunctionRenames = memberFunctionRenames,
                topLevelSuspendFunctionRenames = topLevelSuspendFunctionRenames,
                extensionSuspendFunctionRenames = extensionSuspendFunctionRenames,
            ).parseFile()
            allOwners += fileResult.owners
            for (fq in fileResult.declaredTypeFqNames) {
                if (knownTypeFqNames.add(fq)) {
                    val simple = fq.substringAfterLast('.')
                    knownTypesBySimple.getOrPut(simple) { mutableListOf() } += fq
                }
            }
            rawSupertypes += fileResult.supertypeRecords
            rawTypes += fileResult.typeRecords
            rawExtensions += fileResult.extensionRecords
        }

        val supertypeMap = linkedMapOf<String, List<String>>()
        for (record in rawSupertypes) {
            if (record.rawSupertypes.isEmpty()) continue
            val resolved = record.rawSupertypes.map { raw ->
                resolveTypeFqName(
                    raw = raw,
                    packageName = record.packageName,
                    enclosingNames = record.enclosingNames,
                    imports = record.imports,
                    wildcardImports = record.wildcardImports,
                    knownTypeFqNames = knownTypeFqNames,
                    knownTypesBySimple = knownTypesBySimple,
                )
            }
            supertypeMap[record.fqName] = resolved
        }

        val extensionsByReceiverFq = linkedMapOf<String, MutableList<RawSuspendExtensionRecord>>()
        for (ext in rawExtensions) {
            val receiverFq = resolveTypeFqName(
                raw = ext.receiverType.name,
                packageName = ext.packageName,
                enclosingNames = emptyList(),
                imports = ext.imports,
                wildcardImports = ext.wildcardImports,
                knownTypeFqNames = knownTypeFqNames,
                knownTypesBySimple = knownTypesBySimple,
            )
            extensionsByReceiverFq.getOrPut(receiverFq) { mutableListOf() } += ext
        }

        // Specialize inherited `suspend` functions from generic supertypes and matching top-level
        // `suspend` extension functions (including constrained generic extensions like
        // `suspend fun <State : RefreshableViewState> BaseViewModel<State, *, *>.awaitStateUpdate(...)`)
        // onto concrete non-generic subclasses so `KotlinSwiftSuspendBridge` and `@Observable` wrappers bridge them.
        val rawTypesByFqName = rawTypes.associateBy { it.fqName }
        val ownersByFqName = allOwners
            .filter { it.kind != SuspendOwnerKind.TOP_LEVEL }
            .associateBy { it.fqName }
            .toMutableMap()
        val topLevelOwners = allOwners.filter { it.kind == SuspendOwnerKind.TOP_LEVEL }

        // Pass 1: Lift generic member `suspend` functions (and eligible inherited generic-interface members
        // and top-level `suspend` extensions) directly onto traced `@Observable` superclasses so each
        // method is bridged once on the superclass instead of repeated on every concrete subclass.
        val bridgedGenericOwners = mutableSetOf<String>()
        val liftedExtensions = mutableSetOf<Pair<String, RawSuspendExtensionRecord>>()
        if (tracedObservableFqNames.isNotEmpty()) {
            for (traced in rawTypes) {
                if (traced.fqName !in tracedObservableFqNames || traced.shouldSkipSelf) continue
                val ownerTpSet = traced.typeParameters.toSet()
                val ownerCanBridgeGeneric = traced.typeParameters.isEmpty() ||
                    canBridgeGenericOwnerBounds(traced.typeParameters, traced.typeParameterBounds)

                val existingOwner = ownersByFqName[traced.fqName]
                val liftedFunctions = mutableListOf<SuspendFunctionDecl>()
                val mergedImports = linkedMapOf<String, String>()
                val mergedWildcards = linkedSetOf<String>()

                if (ownerCanBridgeGeneric && traced.genericFunctions.isNotEmpty()) {
                    bridgedGenericOwners += traced.fqName
                    for (fn in traced.genericFunctions) {
                        liftedFunctions += fn.copy(usesOwnerTypeParams = true)
                    }
                }

                // Inherited generic-supertype `suspend` members from non-traced supertypes (e.g. generic interfaces).
                val seenKeys = mutableSetOf<Pair<String, Int>>()
                existingOwner?.functions?.forEach { seenKeys += it.name to it.params.size }
                traced.declaredSuspendKeys.forEach { seenKeys += it }
                fun collectNonTracedGenericSupertypes(
                    current: RawSuspendTypeRecord,
                    substitutions: Map<String, KotlinTypeRef>,
                    visiting: MutableSet<String>,
                ) {
                    for (superRef in current.supertypeRefs) {
                        val superFq = resolveTypeFqName(
                            raw = superRef.name,
                            packageName = current.packageName,
                            enclosingNames = current.enclosingNames,
                            imports = current.imports,
                            wildcardImports = current.wildcardImports,
                            knownTypeFqNames = knownTypeFqNames,
                            knownTypesBySimple = knownTypesBySimple,
                        )
                        if (superFq in tracedObservableFqNames) continue
                        if (!visiting.add(superFq)) continue
                        val superRecord = rawTypesByFqName[superFq] ?: continue
                        val substitutedArgs = superRef.typeArguments.map { substituteType(it, substitutions) }
                        val nextSubstitutions = buildMap {
                            superRecord.typeParameters.forEachIndexed { index, paramName ->
                                substitutedArgs.getOrNull(index)?.let { put(paramName, it) }
                            }
                        }
                        val unresolvedSuperParams = superRecord.typeParameters.toSet() - nextSubstitutions.keys
                        for (fn in superRecord.genericFunctions) {
                            val key = fn.name to fn.params.size
                            if (key in seenKeys) continue
                            val subParams = fn.params.map { it.copy(type = substituteType(it.type, nextSubstitutions)) }
                            val subReturn = fn.returnType?.let { substituteType(it, nextSubstitutions) }
                            if (subParams.any { KotlinObjCNaming.containsTypeParam(it.type, unresolvedSuperParams) }) continue
                            if (subReturn != null && KotlinObjCNaming.containsTypeParam(subReturn, unresolvedSuperParams)) continue
                            val usesOwnTp = ownerTpSet.isNotEmpty() && (
                                subParams.any { KotlinObjCNaming.containsTypeParam(it.type, ownerTpSet) } ||
                                    (subReturn != null && KotlinObjCNaming.containsTypeParam(subReturn, ownerTpSet))
                                )
                            if (usesOwnTp && !ownerCanBridgeGeneric) continue
                            seenKeys += key
                            val customSwiftName = memberFunctionRenames[traced.fqName to fn.name]
                                ?: fn.swiftName
                                ?: memberFunctionRenames[superRecord.fqName to fn.name]
                            liftedFunctions += fn.copy(
                                params = subParams,
                                returnType = subReturn,
                                swiftName = customSwiftName,
                                declaringOwnerFqName = fn.declaringOwnerFqName ?: superRecord.fqName,
                                declaringOwnerObjcSuffix = fn.declaringOwnerObjcSuffix
                                    ?: KotlinObjCNaming.exportedTypeName(superRecord.enclosingNames, superRecord.simpleName),
                                declaringOwnerIsInterface = if (fn.declaringOwnerFqName != null) {
                                    fn.declaringOwnerIsInterface
                                } else {
                                    superRecord.kind == SuspendOwnerKind.INTERFACE
                                },
                                usesOwnerTypeParams = usesOwnTp,
                            )
                            for ((k, v) in superRecord.imports) mergedImports.putIfAbsent(k, v)
                            mergedWildcards += superRecord.wildcardImports
                            if (superRecord.packageName.isNotEmpty()) mergedWildcards += superRecord.packageName
                        }
                        collectNonTracedGenericSupertypes(superRecord, nextSubstitutions, visiting)
                    }
                }
                collectNonTracedGenericSupertypes(traced, emptyMap(), mutableSetOf(traced.fqName))

                // Top-level `suspend` extensions whose receiver targets this traced superclass.
                for (ext in extensionsByReceiverFq[traced.fqName].orEmpty()) {
                    if (ext.receiverType.isNullable) continue
                    val key = ext.name to ext.params.size
                    if (key in seenKeys) continue
                    val patternArgs = ext.receiverType.typeArguments
                    if (patternArgs.size != traced.typeParameters.size) continue
                    if (traced.typeParameters.isNotEmpty() && !ownerCanBridgeGeneric) continue

                    val extParamSet = ext.typeParamNames.toSet()
                    val extToOwnerParam = linkedMapOf<String, String>()
                    var canLift = true
                    for (i in patternArgs.indices) {
                        val pattern = patternArgs[i]
                        if (pattern.isStarProjection) continue
                        if (pattern.name in extParamSet && !pattern.isNullable && pattern.typeArguments.isEmpty()) {
                            if (extToOwnerParam.containsKey(pattern.name)) {
                                canLift = false
                                break
                            }
                            extToOwnerParam[pattern.name] = traced.typeParameters[i]
                        } else {
                            canLift = false
                            break
                        }
                    }
                    if (!canLift) continue

                    val extraConstraints = linkedMapOf<String, List<KotlinTypeRef>>()
                    for ((extParam, extBounds) in ext.typeParamBounds) {
                        if (extBounds.isEmpty()) continue
                        val ownerParam = extToOwnerParam[extParam]
                        if (ownerParam == null) {
                            canLift = false
                            break
                        }
                        val ownerBounds = traced.typeParameterBounds[ownerParam].orEmpty()
                        val ownerBoundFqs = ownerBounds.filterNot { it.isNullable }.map { bound ->
                            resolveTypeFqName(
                                raw = bound.name,
                                packageName = traced.packageName,
                                enclosingNames = traced.enclosingNames,
                                imports = traced.imports,
                                wildcardImports = traced.wildcardImports,
                                knownTypeFqNames = knownTypeFqNames,
                                knownTypesBySimple = knownTypesBySimple,
                            )
                        }
                        val needed = mutableListOf<KotlinTypeRef>()
                        for (extBound in extBounds) {
                            if (extBound.name == "Any" || extBound.name == "kotlin.Any") {
                                if (!extBound.isNullable && ownerBoundFqs.isEmpty()) {
                                    needed += extBound
                                }
                                continue
                            }
                            val extBoundFq = resolveTypeFqName(
                                raw = extBound.name,
                                packageName = ext.packageName,
                                enclosingNames = emptyList(),
                                imports = ext.imports,
                                wildcardImports = ext.wildcardImports,
                                knownTypeFqNames = knownTypeFqNames,
                                knownTypesBySimple = knownTypesBySimple,
                            )
                            val alreadyImplied = !extBound.isNullable && ownerBoundFqs.any { ownerBoundFq ->
                                isSubtypeOf(ownerBoundFq, extBoundFq, supertypeMap)
                            }
                            if (!alreadyImplied) {
                                needed += extBound
                            }
                        }
                        if (needed.isNotEmpty()) {
                            extraConstraints[ownerParam] = needed
                        }
                    }
                    if (!canLift) continue

                    val extSubstitutions = extToOwnerParam.mapValues { (_, ownerParam) -> KotlinTypeRef(name = ownerParam) }
                    val unresolvedExtParams = extParamSet - extSubstitutions.keys
                    val subParams = ext.params.map { it.copy(type = substituteType(it.type, extSubstitutions)) }
                    val subReturn = ext.returnType?.let { substituteType(it, extSubstitutions) }
                    if (subParams.any { KotlinObjCNaming.containsTypeParam(it.type, unresolvedExtParams) }) continue
                    if (subReturn != null && KotlinObjCNaming.containsTypeParam(subReturn, unresolvedExtParams)) continue

                    if (extraConstraints.isNotEmpty()) {
                        val effectiveBounds = traced.typeParameterBounds + extraConstraints
                        if (!canBridgeGenericOwnerBounds(traced.typeParameters, effectiveBounds)) continue
                        if (!canEmitSwiftWhereConstraints(traced.fqName, extraConstraints)) continue
                    }

                    seenKeys += key
                    liftedExtensions += traced.fqName to ext
                    liftedFunctions += SuspendFunctionDecl(
                        name = ext.name,
                        params = subParams,
                        returnType = subReturn,
                        isOverride = false,
                        swiftName = ext.swiftName,
                        extensionPackageName = ext.packageName,
                        usesOwnerTypeParams = traced.typeParameters.isNotEmpty(),
                        receiverTypeParamConstraints = extraConstraints,
                    )
                    for ((k, v) in ext.imports) mergedImports.putIfAbsent(k, v)
                    mergedWildcards += ext.wildcardImports
                    if (ext.packageName.isNotEmpty()) mergedWildcards += ext.packageName
                }

                if (liftedFunctions.isNotEmpty()) {
                    val combinedImports = mergedImports + traced.imports
                    val combinedWildcards = (traced.wildcardImports + mergedWildcards).distinct()
                    ownersByFqName[traced.fqName] = if (existingOwner != null) {
                        existingOwner.copy(
                            imports = combinedImports,
                            wildcardImports = combinedWildcards,
                            functions = existingOwner.functions + liftedFunctions,
                        )
                    } else {
                        SuspendFunctionOwner(
                            simpleName = traced.simpleName,
                            packageName = traced.packageName,
                            enclosingNames = traced.enclosingNames,
                            kind = traced.kind,
                            isGeneric = traced.typeParameters.isNotEmpty(),
                            typeParameters = traced.typeParameters,
                            typeParameterBounds = traced.typeParameterBounds,
                            supertypeNames = traced.supertypeRefs.map { it.name },
                            imports = combinedImports,
                            wildcardImports = combinedWildcards,
                            functions = liftedFunctions,
                        )
                    }
                }
            }
        }

        for (sub in rawTypes) {
            if (sub.shouldSkipSelf || sub.typeParameters.isNotEmpty() || sub.isAbstract || sub.kind != SuspendOwnerKind.CLASS_OR_OBJECT) {
                continue
            }
            if (sub.supertypeRefs.isEmpty() && sub.fqName !in extensionsByReceiverFq) continue

            val subObservableAncestors = observableAncestorsByFqName[sub.fqName].orEmpty()
            val existingOwner = ownersByFqName[sub.fqName]
            val seenKeys = mutableSetOf<Pair<String, Int>>()
            existingOwner?.functions?.forEach { seenKeys += it.name to it.params.size }
            sub.declaredSuspendKeys.forEach { seenKeys += it }

            val inheritedFunctions = mutableListOf<SuspendFunctionDecl>()
            val mergedImports = linkedMapOf<String, String>()
            val mergedWildcards = linkedSetOf<String>()

            fun collectMatchingExtensions(
                targetFq: String,
                targetArgs: List<BoundTypeArg>,
                argOrigin: RawSuspendTypeRecord,
            ) {
                val candidates = extensionsByReceiverFq[targetFq] ?: return
                for (ext in candidates) {
                    if (ext.receiverType.isNullable) continue
                    if (targetFq in subObservableAncestors && (targetFq to ext) in liftedExtensions) continue
                    val key = ext.name to ext.params.size
                    if (key in seenKeys) continue
                    val patternArgs = ext.receiverType.typeArguments
                    if (patternArgs.size != targetArgs.size) continue

                    val extParamSet = ext.typeParamNames.toSet()
                    val extBindings = linkedMapOf<String, BoundTypeArg>()
                    var matched = true
                    for (i in patternArgs.indices) {
                        val pattern = patternArgs[i]
                        val actual = targetArgs[i]
                        if (pattern.isStarProjection) continue
                        if (pattern.name in extParamSet) {
                            if (pattern.isNullable && !actual.typeRef.isNullable) {
                                matched = false
                                break
                            }
                            val existing = extBindings[pattern.name]
                            if (existing != null && existing.fqName != actual.fqName) {
                                matched = false
                                break
                            }
                            extBindings[pattern.name] = actual
                        } else {
                            val patternFq = resolveTypeFqName(
                                raw = pattern.name,
                                packageName = ext.packageName,
                                enclosingNames = emptyList(),
                                imports = ext.imports,
                                wildcardImports = ext.wildcardImports,
                                knownTypeFqNames = knownTypeFqNames,
                                knownTypesBySimple = knownTypesBySimple,
                            )
                            if (patternFq != actual.fqName || pattern.isNullable != actual.typeRef.isNullable) {
                                matched = false
                                break
                            }
                        }
                    }
                    if (!matched) continue

                    for ((paramName, bounds) in ext.typeParamBounds) {
                        if (bounds.isEmpty()) continue
                        val boundArg = extBindings[paramName]
                        if (boundArg == null) {
                            matched = false
                            break
                        }
                        for (boundRef in bounds) {
                            if (!boundRef.isNullable && boundArg.typeRef.isNullable) {
                                matched = false
                                break
                            }
                            if (boundRef.name == "Any" || boundRef.name == "kotlin.Any") continue
                            val boundFq = resolveTypeFqName(
                                raw = boundRef.name,
                                packageName = ext.packageName,
                                enclosingNames = emptyList(),
                                imports = ext.imports,
                                wildcardImports = ext.wildcardImports,
                                knownTypeFqNames = knownTypeFqNames,
                                knownTypesBySimple = knownTypesBySimple,
                            )
                            if (!isSubtypeOf(boundArg.fqName, boundFq, supertypeMap)) {
                                matched = false
                                break
                            }
                        }
                        if (!matched) break
                    }
                    if (!matched) continue

                    val extSubstitutions = extBindings.mapValues { it.value.typeRef }
                    val unresolvedExtParams = extParamSet - extSubstitutions.keys
                    val substitutedParams = ext.params.map { it.copy(type = substituteType(it.type, extSubstitutions)) }
                    val substitutedReturn = ext.returnType?.let { substituteType(it, extSubstitutions) }
                    if (substitutedParams.any { KotlinObjCNaming.containsTypeParam(it.type, unresolvedExtParams) }) continue
                    if (substitutedReturn != null && KotlinObjCNaming.containsTypeParam(substitutedReturn, unresolvedExtParams)) continue

                    seenKeys += key
                    inheritedFunctions += SuspendFunctionDecl(
                        name = ext.name,
                        params = substitutedParams,
                        returnType = substitutedReturn,
                        isOverride = false,
                        swiftName = ext.swiftName,
                        extensionPackageName = ext.packageName,
                    )
                    for ((k, v) in ext.imports) mergedImports.putIfAbsent(k, v)
                    mergedWildcards += ext.wildcardImports
                    if (ext.packageName.isNotEmpty()) mergedWildcards += ext.packageName
                    for ((k, v) in argOrigin.imports) mergedImports.putIfAbsent(k, v)
                    mergedWildcards += argOrigin.wildcardImports
                    if (argOrigin.packageName.isNotEmpty()) mergedWildcards += argOrigin.packageName
                }
            }

            fun collectFromSupertypes(
                current: RawSuspendTypeRecord,
                substitutions: Map<String, BoundTypeArg>,
                visiting: MutableSet<String>,
            ) {
                val typeSubstitutions = substitutions.mapValues { it.value.typeRef }
                for (superRef in current.supertypeRefs) {
                    val superFq = resolveTypeFqName(
                        raw = superRef.name,
                        packageName = current.packageName,
                        enclosingNames = current.enclosingNames,
                        imports = current.imports,
                        wildcardImports = current.wildcardImports,
                        knownTypeFqNames = knownTypeFqNames,
                        knownTypesBySimple = knownTypesBySimple,
                    )
                    if (!visiting.add(superFq)) continue

                    val boundArgs = superRef.typeArguments.map { arg ->
                        val existing = substitutions[arg.name]
                        if (existing != null) {
                            BoundTypeArg(
                                typeRef = existing.typeRef.copy(isNullable = existing.typeRef.isNullable || arg.isNullable),
                                fqName = existing.fqName,
                            )
                        } else {
                            val substituted = substituteType(arg, typeSubstitutions)
                            val argFq = resolveTypeFqName(
                                raw = substituted.name,
                                packageName = current.packageName,
                                enclosingNames = current.enclosingNames,
                                imports = current.imports,
                                wildcardImports = current.wildcardImports,
                                knownTypeFqNames = knownTypeFqNames,
                                knownTypesBySimple = knownTypesBySimple,
                            )
                            BoundTypeArg(typeRef = substituted, fqName = argFq)
                        }
                    }

                    collectMatchingExtensions(superFq, boundArgs, current)

                    val superRecord = rawTypesByFqName[superFq] ?: continue

                    val nextSubstitutions = buildMap {
                        superRecord.typeParameters.forEachIndexed { index, paramName ->
                            boundArgs.getOrNull(index)?.let { put(paramName, it) }
                        }
                    }
                    val nextTypeSubstitutions = nextSubstitutions.mapValues { it.value.typeRef }
                    val unresolvedParams = superRecord.typeParameters.toSet() - nextSubstitutions.keys

                    val alreadyBridgedOnObservableAncestor =
                        superRecord.fqName in subObservableAncestors && superRecord.fqName in bridgedGenericOwners
                    if (!alreadyBridgedOnObservableAncestor) {
                        for (fn in superRecord.genericFunctions) {
                            val key = fn.name to fn.params.size
                            if (key in seenKeys) continue
                            val substitutedParams = fn.params.map { it.copy(type = substituteType(it.type, nextTypeSubstitutions)) }
                            val substitutedReturn = fn.returnType?.let { substituteType(it, nextTypeSubstitutions) }
                            if (substitutedParams.any { KotlinObjCNaming.containsTypeParam(it.type, unresolvedParams) }) continue
                            if (substitutedReturn != null && KotlinObjCNaming.containsTypeParam(substitutedReturn, unresolvedParams)) continue

                            seenKeys += key
                            val customSwiftName = memberFunctionRenames[sub.fqName to fn.name]
                                ?: fn.swiftName
                                ?: memberFunctionRenames[superRecord.fqName to fn.name]
                            inheritedFunctions += fn.copy(
                                params = substitutedParams,
                                returnType = substitutedReturn,
                                swiftName = customSwiftName,
                                declaringOwnerFqName = fn.declaringOwnerFqName ?: superRecord.fqName,
                                declaringOwnerObjcSuffix = fn.declaringOwnerObjcSuffix
                                    ?: KotlinObjCNaming.exportedTypeName(superRecord.enclosingNames, superRecord.simpleName),
                                declaringOwnerIsInterface = if (fn.declaringOwnerFqName != null) {
                                    fn.declaringOwnerIsInterface
                                } else {
                                    superRecord.kind == SuspendOwnerKind.INTERFACE
                                },
                            )
                            for ((k, v) in superRecord.imports) mergedImports.putIfAbsent(k, v)
                            mergedWildcards += superRecord.wildcardImports
                            if (superRecord.packageName.isNotEmpty()) mergedWildcards += superRecord.packageName
                        }
                    }

                    collectFromSupertypes(superRecord, nextSubstitutions, visiting)
                }
            }

            collectMatchingExtensions(sub.fqName, emptyList(), sub)
            collectFromSupertypes(sub, emptyMap(), mutableSetOf(sub.fqName))

            if (inheritedFunctions.isNotEmpty()) {
                val combinedImports = mergedImports + sub.imports
                val combinedWildcards = (sub.wildcardImports + mergedWildcards).distinct()
                ownersByFqName[sub.fqName] = if (existingOwner != null) {
                    existingOwner.copy(
                        imports = combinedImports,
                        wildcardImports = combinedWildcards,
                        functions = existingOwner.functions + inheritedFunctions,
                    )
                } else {
                    SuspendFunctionOwner(
                        simpleName = sub.simpleName,
                        packageName = sub.packageName,
                        enclosingNames = sub.enclosingNames,
                        kind = sub.kind,
                        isGeneric = false,
                        typeParameters = emptyList(),
                        supertypeNames = sub.supertypeRefs.map { it.name },
                        imports = combinedImports,
                        wildcardImports = combinedWildcards,
                        functions = inheritedFunctions,
                    )
                }
            }
        }

        // Pass 3: Attach top-level `suspend` extensions to `enum class`, `sealed interface`/`sealed class`,
        // primitive / `String`, and Foundation receivers (both non-null and nullable).
        val extensionReceiverOwners = linkedMapOf<String, SuspendFunctionOwner>()

        fun addExtensionReceiverFunction(
            groupKey: String,
            simpleName: String,
            packageName: String,
            enclosingNames: List<String>,
            isGeneric: Boolean,
            typeParameters: List<String>,
            receiverType: KotlinTypeRef,
            receiverKind: SuspendOwnerKind?,
            ext: RawSuspendExtensionRecord,
        ) {
            val decl = SuspendFunctionDecl(
                name = ext.name,
                params = ext.params,
                returnType = ext.returnType,
                isOverride = false,
                swiftName = ext.swiftName,
                extensionPackageName = ext.packageName,
            )
            val existing = extensionReceiverOwners[groupKey]
            val extWildcards = (ext.wildcardImports + listOfNotNull(ext.packageName.takeIf { it.isNotEmpty() })).distinct()
            if (existing != null) {
                if (existing.functions.any { it.name == decl.name && it.params.size == decl.params.size && it.params.map { p -> p.type } == decl.params.map { p -> p.type } }) {
                    return
                }
                extensionReceiverOwners[groupKey] = existing.copy(
                    imports = ext.imports + existing.imports,
                    wildcardImports = (existing.wildcardImports + extWildcards).distinct(),
                    functions = existing.functions + decl,
                )
            } else {
                extensionReceiverOwners[groupKey] = SuspendFunctionOwner(
                    simpleName = simpleName,
                    packageName = packageName,
                    enclosingNames = enclosingNames,
                    kind = SuspendOwnerKind.EXTENSION_RECEIVER,
                    isGeneric = isGeneric,
                    typeParameters = typeParameters,
                    imports = ext.imports,
                    wildcardImports = extWildcards,
                    extensionReceiverType = receiverType,
                    extensionReceiverKind = receiverKind,
                    functions = listOf(decl),
                )
            }
        }

        for (record in rawTypes) {
            if (record.shouldSkipSelf) continue
            if (record.kind != SuspendOwnerKind.ENUM && record.kind != SuspendOwnerKind.SEALED) continue
            val candidates = extensionsByReceiverFq[record.fqName] ?: continue
            val existingOwner = ownersByFqName[record.fqName]
            val seenKeys = mutableSetOf<Pair<String, Int>>()
            existingOwner?.functions?.forEach { seenKeys += it.name to it.params.size }
            record.declaredSuspendKeys.forEach { seenKeys += it }
            val nonNullExtensions = mutableListOf<SuspendFunctionDecl>()
            val mergedImports = linkedMapOf<String, String>()
            val mergedWildcards = linkedSetOf<String>()

            for (ext in candidates) {
                if (ext.typeParamBounds.values.any { it.isNotEmpty() }) continue
                val patternArgs = ext.receiverType.typeArguments
                if (patternArgs.size != record.typeParameters.size) continue
                val extParamSet = ext.typeParamNames.toSet()
                val appliesToAll = patternArgs.all { it.isStarProjection || (it.name in extParamSet && !it.isNullable) } &&
                    patternArgs.filterNot { it.isStarProjection }.let { args -> args.distinctBy { it.name }.size == args.size } &&
                    extParamSet.all { tp -> patternArgs.any { !it.isStarProjection && it.name == tp } }
                if (!appliesToAll) continue
                if (ext.params.any { KotlinObjCNaming.containsTypeParam(it.type, extParamSet) }) continue
                if (ext.returnType != null && KotlinObjCNaming.containsTypeParam(ext.returnType, extParamSet)) continue

                if (ext.receiverType.isNullable) {
                    val starArgs = record.typeParameters.map { KotlinTypeRef(name = "*", isStarProjection = true) }
                    addExtensionReceiverFunction(
                        groupKey = "${record.fqName}?",
                        simpleName = "${record.simpleName}Opt",
                        packageName = record.packageName,
                        enclosingNames = record.enclosingNames,
                        isGeneric = record.typeParameters.isNotEmpty(),
                        typeParameters = record.typeParameters,
                        receiverType = KotlinTypeRef(name = record.fqName, typeArguments = starArgs, isNullable = true),
                        receiverKind = record.kind,
                        ext = ext,
                    )
                } else {
                    val key = ext.name to ext.params.size
                    if (key in seenKeys) continue
                    seenKeys += key
                    nonNullExtensions += SuspendFunctionDecl(
                        name = ext.name,
                        params = ext.params,
                        returnType = ext.returnType,
                        isOverride = false,
                        swiftName = ext.swiftName,
                        extensionPackageName = ext.packageName,
                    )
                    for ((k, v) in ext.imports) mergedImports.putIfAbsent(k, v)
                    mergedWildcards += ext.wildcardImports
                    if (ext.packageName.isNotEmpty()) mergedWildcards += ext.packageName
                }
            }

            if (nonNullExtensions.isNotEmpty()) {
                val combinedImports = mergedImports + record.imports
                val combinedWildcards = (record.wildcardImports + mergedWildcards).distinct()
                ownersByFqName[record.fqName] = if (existingOwner != null) {
                    existingOwner.copy(
                        imports = combinedImports,
                        wildcardImports = combinedWildcards,
                        functions = existingOwner.functions + nonNullExtensions,
                    )
                } else {
                    SuspendFunctionOwner(
                        simpleName = record.simpleName,
                        packageName = record.packageName,
                        enclosingNames = record.enclosingNames,
                        kind = record.kind,
                        isGeneric = record.typeParameters.isNotEmpty(),
                        typeParameters = record.typeParameters,
                        typeParameterBounds = record.typeParameterBounds,
                        supertypeNames = record.supertypeRefs.map { it.name },
                        imports = combinedImports,
                        wildcardImports = combinedWildcards,
                        functions = nonNullExtensions,
                    )
                }
            }
        }

        // Built-in primitive / `String` and Foundation receivers (non-null and nullable).
        for (ext in rawExtensions) {
            if (ext.typeParamNames.isNotEmpty() || ext.receiverType.typeArguments.isNotEmpty()) continue
            val resolvedUserFq = resolveTypeFqName(
                raw = ext.receiverType.name,
                packageName = ext.packageName,
                enclosingNames = emptyList(),
                imports = ext.imports,
                wildcardImports = ext.wildcardImports,
                knownTypeFqNames = knownTypeFqNames,
                knownTypesBySimple = knownTypesBySimple,
            )
            if (resolvedUserFq in rawTypesByFqName) continue

            val raw = ext.receiverType.name
            val firstSeg = raw.substringBefore('.')
            val imported = ext.imports[firstSeg]?.let { imp ->
                if ('.' in raw) "$imp.${raw.substringAfter('.')}" else imp
            }
            val effectiveName = imported ?: raw
            val kotlinStdlibSimple = when {
                effectiveName.startsWith("kotlin.") && '.' !in effectiveName.removePrefix("kotlin.") ->
                    effectiveName.removePrefix("kotlin.")
                '.' !in effectiveName -> effectiveName
                else -> null
            }
            val canonicalBuiltin: String? = when {
                kotlinStdlibSimple == "String" -> "String"
                kotlinStdlibSimple == "Char" -> if (!ext.receiverType.isNullable) "Char" else null
                kotlinStdlibSimple != null && KotlinObjCNaming.primitiveSpec(kotlinStdlibSimple, PlatformBitSize.BITS_64) != null ->
                    kotlinStdlibSimple
                FoundationBridge.specForName(effectiveName, bridgeByteArray = true) != null ->
                    if (effectiveName == "kotlin.ByteArray") "ByteArray" else effectiveName
                else -> null
            }
            if (canonicalBuiltin == null) continue

            val isNullable = ext.receiverType.isNullable
            val stem = canonicalBuiltin.substringAfterLast('.') + if (isNullable) "Opt" else ""
            addExtensionReceiverFunction(
                groupKey = "$canonicalBuiltin${if (isNullable) "?" else ""}",
                simpleName = stem,
                packageName = "",
                enclosingNames = emptyList(),
                isGeneric = false,
                typeParameters = emptyList(),
                receiverType = KotlinTypeRef(name = canonicalBuiltin, isNullable = isNullable),
                receiverKind = null,
                ext = ext,
            )
        }

        val finalOwners = (ownersByFqName.values + extensionReceiverOwners.values + topLevelOwners)
            .sortedWith(compareBy<SuspendFunctionOwner> { it.kind == SuspendOwnerKind.TOP_LEVEL }.thenBy { it.fqName })

        return SuspendScanResult(
            owners = finalOwners,
            knownTypeFqNames = knownTypeFqNames,
            knownTypesBySimpleName = knownTypesBySimple,
            supertypeMap = supertypeMap,
        )
    }

    private fun isSubtypeOf(
        candidateFq: String,
        boundFq: String,
        supertypeMap: Map<String, List<String>>,
    ): Boolean {
        if (candidateFq == boundFq) return true
        val visited = mutableSetOf(candidateFq)
        val queue = ArrayDeque<String>()
        supertypeMap[candidateFq]?.forEach { queue.addLast(it) }
        while (queue.isNotEmpty()) {
            val current = queue.removeFirst()
            if (!visited.add(current)) continue
            if (current == boundFq) return true
            supertypeMap[current]?.forEach { queue.addLast(it) }
        }
        return false
    }

    private fun substituteType(
        typeRef: KotlinTypeRef,
        substitutions: Map<String, KotlinTypeRef>,
    ): KotlinTypeRef {
        if (substitutions.isEmpty()) return typeRef
        substitutions[typeRef.name]?.let { replacement ->
            return replacement.copy(isNullable = replacement.isNullable || typeRef.isNullable)
        }
        return typeRef.copy(typeArguments = typeRef.typeArguments.map { substituteType(it, substitutions) })
    }

    internal companion object {
        /**
         * Whether [typeParameters]'s upper [bounds] can be represented as concrete erased type arguments
         * on a Kotlin superclass cast (`kssReceiver_ as Base<Bound1, Bound2, ...>`): each type parameter
         * must have at most one upper bound and no cyclic/self-referential bound (e.g. `T : Comparable<T>`).
         */
        fun canBridgeGenericOwnerBounds(
            typeParameters: List<String>,
            bounds: Map<String, List<KotlinTypeRef>>,
        ): Boolean = resolveErasedTypeParamBounds(typeParameters, bounds) != null

        /**
         * Resolves each type parameter in [typeParameters] to a single concrete upper-bound [KotlinTypeRef]
         * (`Any?` when unbounded), iteratively substituting any references to other type parameters.
         * Returns `null` if any parameter has multiple bounds or a cyclic/self-referential bound.
         */
        fun resolveErasedTypeParamBounds(
            typeParameters: List<String>,
            bounds: Map<String, List<KotlinTypeRef>>,
        ): Map<String, KotlinTypeRef>? {
            val tpSet = typeParameters.toSet()
            val current = linkedMapOf<String, KotlinTypeRef>()
            for (tp in typeParameters) {
                val list = bounds[tp].orEmpty()
                if (list.size > 1) return null
                current[tp] = list.firstOrNull() ?: KotlinTypeRef(name = "Any", isNullable = true)
            }
            fun sub(ref: KotlinTypeRef, map: Map<String, KotlinTypeRef>): KotlinTypeRef {
                map[ref.name]?.let { rep ->
                    return rep.copy(isNullable = rep.isNullable || ref.isNullable)
                }
                return ref.copy(typeArguments = ref.typeArguments.map { sub(it, map) })
            }
            repeat(typeParameters.size) {
                var changed = false
                for (tp in typeParameters) {
                    val ref = current.getValue(tp)
                    if (KotlinObjCNaming.containsTypeParam(ref, tpSet)) {
                        val next = sub(ref, current)
                        if (next != ref) {
                            current[tp] = next
                            changed = true
                        }
                    }
                }
                if (!changed) return@repeat
            }
            if (current.values.any { KotlinObjCNaming.containsTypeParam(it, tpSet) }) return null
            return current
        }
        fun resolveTypeFqName(
            raw: String,
            packageName: String,
            enclosingNames: List<String>,
            imports: Map<String, String>,
            wildcardImports: List<String>,
            knownTypeFqNames: Set<String>,
            knownTypesBySimple: Map<String, List<String>>,
        ): String {
            if ('.' in raw && raw.first().isLowerCase()) return raw

            val firstSeg = raw.substringBefore('.')
            imports[firstSeg]?.let { imported ->
                return if ('.' in raw) "$imported.${raw.substringAfter('.')}" else imported
            }

            // Check enclosing scopes from innermost to outermost.
            for (depth in enclosingNames.size downTo 1) {
                val prefix = enclosingNames.take(depth).joinToString(".")
                val candidate = if (packageName.isEmpty()) "$prefix.$raw" else "$packageName.$prefix.$raw"
                if (candidate in knownTypeFqNames) return candidate
            }

            // Same package.
            if (packageName.isNotEmpty()) {
                val samePkg = "$packageName.$raw"
                if (samePkg in knownTypeFqNames) return samePkg
            } else if (raw in knownTypeFqNames) {
                return raw
            }

            // Wildcard imports (`import com.foo.*`).
            for (pkg in wildcardImports) {
                val candidate = "$pkg.$raw"
                if (candidate in knownTypeFqNames) return candidate
            }

            // Unambiguous simple name match.
            val simple = raw.substringAfterLast('.')
            val matches = knownTypesBySimple[simple].orEmpty()
            matches.singleOrNull()?.let { return it }
            matches.firstOrNull { it.startsWith("$packageName.") }?.let { return it }

            return if (packageName.isNotEmpty()) "$packageName.$raw" else raw
        }
    }
}

private data class RawSupertypeRecord(
    val fqName: String,
    val packageName: String,
    val enclosingNames: List<String>,
    val imports: Map<String, String>,
    val wildcardImports: List<String>,
    val rawSupertypes: List<String>,
)

private data class RawSuspendTypeRecord(
    val simpleName: String,
    val packageName: String,
    val enclosingNames: List<String>,
    val kind: SuspendOwnerKind,
    val isAbstract: Boolean,
    val shouldSkipSelf: Boolean,
    val typeParameters: List<String>,
    val typeParameterBounds: Map<String, List<KotlinTypeRef>>,
    val supertypeRefs: List<KotlinTypeRef>,
    val imports: Map<String, String>,
    val wildcardImports: List<String>,
    val declaredSuspendKeys: Set<Pair<String, Int>>,
    /** Public `suspend` functions declared on this generic type whose signature uses [typeParameters]. */
    val genericFunctions: List<SuspendFunctionDecl>,
) {
    val relativeQualifiedName: String
        get() = (enclosingNames + simpleName).joinToString(".")

    val fqName: String
        get() = if (packageName.isEmpty()) relativeQualifiedName else "$packageName.$relativeQualifiedName"
}

private data class BoundTypeArg(
    val typeRef: KotlinTypeRef,
    val fqName: String,
)

private data class RawSuspendExtensionRecord(
    val name: String,
    val packageName: String,
    val fileNameStem: String,
    val receiverType: KotlinTypeRef,
    val typeParamNames: List<String>,
    val typeParamBounds: Map<String, List<KotlinTypeRef>>,
    val params: List<SealedFunctionParam>,
    val returnType: KotlinTypeRef?,
    val swiftName: ParsedSwiftFunctionName?,
    val imports: Map<String, String>,
    val wildcardImports: List<String>,
)

private data class SingleFileSuspendResult(
    val owners: List<SuspendFunctionOwner>,
    val declaredTypeFqNames: List<String>,
    val supertypeRecords: List<RawSupertypeRecord>,
    val typeRecords: List<RawSuspendTypeRecord>,
    val extensionRecords: List<RawSuspendExtensionRecord>,
)

private class SingleFileSuspendScanner(
    private val tokens: List<Token>,
    private val sourcePath: String,
    private val exclude: Set<String>,
    private val memberFunctionRenames: Map<Pair<String, String>, ParsedSwiftFunctionName>,
    private val topLevelSuspendFunctionRenames: Map<Pair<String, String>, ParsedSwiftFunctionName>,
    private val extensionSuspendFunctionRenames: Map<Pair<String, String>, ParsedSwiftFunctionName>,
) {
    private var idx = 0
    private var packageName = ""
    private val imports = linkedMapOf<String, String>()
    private val wildcardImports = mutableListOf<String>()

    private val owners = mutableListOf<SuspendFunctionOwner>()
    private val declaredTypeFqNames = mutableListOf<String>()
    private val supertypeRecords = mutableListOf<RawSupertypeRecord>()
    private val typeRecords = mutableListOf<RawSuspendTypeRecord>()
    private val extensionRecords = mutableListOf<RawSuspendExtensionRecord>()
    private val topLevelFunctions = mutableListOf<SuspendFunctionDecl>()
    private var hasOtherPublicTopLevel = false

    private val fileNameStem: String = sourcePath
        .substringAfterLast('/')
        .substringAfterLast('\\')
        .removeSuffix(".kt")
    private val facadeClassName: String =
        if (fileNameStem.isEmpty()) "" else "${fileNameStem.replaceFirstChar { it.uppercaseChar() }}Kt"

    fun parseFile(): SingleFileSuspendResult {
        while (!isAtEnd()) {
            if (current().kind == TokenKind.AT &&
                peek(1).kind == TokenKind.IDENTIFIER &&
                peek(1).text == "file" &&
                peek(2).kind == TokenKind.COLON
            ) {
                skipSingleAnnotation()
                continue
            }
            when {
                checkIdentifier("package") -> parsePackage()
                checkIdentifier("import") -> parseImport()
                else -> parseTopLevel()
            }
        }

        if (topLevelFunctions.isNotEmpty() && fileNameStem.isNotEmpty()) {
            val fqFacade = if (packageName.isEmpty()) facadeClassName else "$packageName.$facadeClassName"
            if (!isExcluded(fileNameStem, facadeClassName, fqFacade)) {
                owners += SuspendFunctionOwner(
                    simpleName = facadeClassName,
                    packageName = packageName,
                    enclosingNames = emptyList(),
                    kind = SuspendOwnerKind.TOP_LEVEL,
                    imports = imports.toMap(),
                    wildcardImports = wildcardImports.toList(),
                    fileNameStem = fileNameStem,
                    hasOtherPublicTopLevel = hasOtherPublicTopLevel,
                    functions = topLevelFunctions.toList(),
                )
            }
        }

        return SingleFileSuspendResult(
            owners = owners,
            declaredTypeFqNames = declaredTypeFqNames,
            supertypeRecords = supertypeRecords,
            typeRecords = typeRecords,
            extensionRecords = extensionRecords,
        )
    }

    private fun parsePackage() {
        val line = current().line
        advance()
        val parts = mutableListOf<String>()
        while (!isAtEnd() && current().line == line && current().kind != TokenKind.SEMICOLON) {
            if (current().kind == TokenKind.IDENTIFIER) parts += current().text
            advance()
        }
        if (current().kind == TokenKind.SEMICOLON) advance()
        packageName = parts.joinToString(".")
    }

    private fun parseImport() {
        val line = current().line
        advance()
        val parts = mutableListOf<String>()
        var alias: String? = null
        while (!isAtEnd() && current().line == line && current().kind != TokenKind.SEMICOLON) {
            when {
                checkIdentifier("as") -> {
                    advance()
                    if (current().kind == TokenKind.IDENTIFIER) {
                        alias = current().text
                        advance()
                    }
                }
                current().kind == TokenKind.STAR -> {
                    parts += "*"
                    advance()
                }
                current().kind == TokenKind.IDENTIFIER -> {
                    parts += current().text
                    advance()
                }
                else -> advance()
            }
        }
        if (current().kind == TokenKind.SEMICOLON) advance()
        if (parts.isEmpty()) return
        if (parts.last() == "*") {
            val pkg = parts.dropLast(1).joinToString(".")
            if (pkg.isNotEmpty()) wildcardImports += pkg
        } else {
            val fq = parts.joinToString(".")
            imports[alias ?: parts.last()] = fq
        }
    }

    private fun parseTopLevel() {
        skipAnnotations()
        if (isAtEnd() || current().kind == TokenKind.RBRACE) return

        val modifiers = readModifiers()
        when {
            checkIdentifier("class") -> parseTypeDecl(isInterface = false, isObject = false, modifiers = modifiers, enclosingNames = emptyList())
            checkIdentifier("interface") -> parseTypeDecl(isInterface = true, isObject = false, modifiers = modifiers, enclosingNames = emptyList())
            checkIdentifier("object") -> {
                if (peek(1).kind == TokenKind.COLON || peek(1).kind == TokenKind.LBRACE) {
                    advance()
                    skipUntilBodyAndSkipBody()
                } else {
                    parseTypeDecl(isInterface = false, isObject = true, modifiers = modifiers, enclosingNames = emptyList())
                }
            }
            checkIdentifier("fun") -> parseTopLevelFunction(modifiers)
            checkIdentifier("val") || checkIdentifier("var") -> {
                if (visibilityOf(modifiers) == Visibility.PUBLIC) {
                    hasOtherPublicTopLevel = true
                }
                skipNonTypeDeclaration()
            }
            checkIdentifier("typealias") -> skipNonTypeDeclaration()
            else -> {
                if (current().kind == TokenKind.LBRACE) skipBalanced(TokenKind.LBRACE, TokenKind.RBRACE)
                else advance()
            }
        }
    }

    private fun parseTopLevelFunction(modifiers: Set<String>) {
        advance() // fun
        val isPublic = visibilityOf(modifiers) == Visibility.PUBLIC
        val isSuspend = "suspend" in modifiers
        val isInline = "inline" in modifiers
        val isExpect = "expect" in modifiers
        val isOperatorOrInfix = "operator" in modifiers || "infix" in modifiers
        val isGenericFun = current().kind == TokenKind.LT
        val typeParamBounds = if (isGenericFun) parseTypeParametersWithBounds() else linkedMapOf()

        // Extension function (`fun Foo.bar(...)` or `fun <T : Bound> Foo<T>.bar(...)`)
        if (current().kind != TokenKind.IDENTIFIER ||
            peek(1).kind == TokenKind.DOT ||
            peek(1).kind == TokenKind.LT ||
            peek(1).kind == TokenKind.QUESTION
        ) {
            if (isPublic) hasOtherPublicTopLevel = true
            val extHeader = parseExtensionReceiverAndName()
            if (extHeader == null || current().kind != TokenKind.LPAREN) {
                skipRestOfFunction()
                return
            }
            val (receiverType, extFunName) = extHeader
            val (params, hasVararg) = parseFunctionParams()
            val returnType = if (current().kind == TokenKind.COLON) {
                advance()
                parseTypeRef()
            } else {
                null
            }
            if (checkIdentifier("where")) {
                parseWhereBoundsInto(typeParamBounds)
            }
            val isExprBodyWithoutReturnType = returnType == null && current().kind == TokenKind.EQUALS
            skipRestOfFunction()

            if (!isPublic || !isSuspend || isInline || isExpect || isOperatorOrInfix) return
            if (receiverType.name in typeParamBounds.keys || receiverType.name == "Any") return
            val fqFun = if (packageName.isEmpty()) extFunName else "$packageName.$extFunName"
            val fqFacade = if (packageName.isEmpty()) facadeClassName else "$packageName.$facadeClassName"
            val excluded = isExcluded(extFunName, extFunName, fqFun) ||
                (fileNameStem.isNotEmpty() && isExcluded(fileNameStem, facadeClassName, fqFacade))
            val hasUnsupportedTypes = hasVararg ||
                isExprBodyWithoutReturnType ||
                (returnType != null && containsUnsupportedType(returnType)) ||
                params.any { containsUnsupportedType(it.type) }
            if (hasUnsupportedTypes || excluded) return

            val receiverKey = if (receiverType.isNullable) "${receiverType.name}?" else receiverType.name
            val customSwiftName = extensionSuspendFunctionRenames["$fileNameStem:$receiverKey" to extFunName]
                ?: extensionSuspendFunctionRenames["$fileNameStem:${receiverType.name}" to extFunName]
            extensionRecords += RawSuspendExtensionRecord(
                name = extFunName,
                packageName = packageName,
                fileNameStem = fileNameStem,
                receiverType = receiverType,
                typeParamNames = typeParamBounds.keys.toList(),
                typeParamBounds = typeParamBounds.mapValues { it.value.toList() },
                params = params,
                returnType = returnType?.takeUnless { it.name == "Unit" && !it.isNullable },
                swiftName = customSwiftName,
                imports = imports.toMap(),
                wildcardImports = wildcardImports.toList(),
            )
            return
        }

        val funName = current().text
        advance()
        if (current().kind != TokenKind.LPAREN) {
            if (isPublic) hasOtherPublicTopLevel = true
            skipRestOfFunction()
            return
        }

        val (params, hasVararg) = parseFunctionParams()
        val returnType = if (current().kind == TokenKind.COLON) {
            advance()
            parseTypeRef()
        } else {
            null
        }
        val isExprBodyWithoutReturnType = returnType == null && current().kind == TokenKind.EQUALS
        skipRestOfFunction()

        if (!isPublic) return
        if (!isSuspend) {
            hasOtherPublicTopLevel = true
            return
        }

        val fqFun = if (packageName.isEmpty()) funName else "$packageName.$funName"
        val excluded = isExcluded(funName, funName, fqFun)
        val hasUnsupportedTypes = hasVararg ||
            isExprBodyWithoutReturnType ||
            (returnType != null && containsUnsupportedType(returnType)) ||
            params.any { containsUnsupportedType(it.type) }

        if (isGenericFun || isInline || isExpect || isOperatorOrInfix || hasUnsupportedTypes || excluded) {
            hasOtherPublicTopLevel = true
            return
        }

        val customSwiftName = topLevelSuspendFunctionRenames[fileNameStem to funName]
        topLevelFunctions += SuspendFunctionDecl(
            name = funName,
            params = params,
            returnType = returnType?.takeUnless { it.name == "Unit" && !it.isNullable },
            isOverride = false,
            swiftName = customSwiftName,
        )
    }

    private fun parseTypeDecl(
        isInterface: Boolean,
        isObject: Boolean,
        modifiers: Set<String>,
        enclosingNames: List<String>,
    ) {
        advance() // class / interface / object
        val isCompanion = "companion" in modifiers
        val name = if (current().kind == TokenKind.IDENTIFIER) {
            current().text.also { advance() }
        } else if (isCompanion) {
            "Companion"
        } else {
            return
        }

        val typeParamBounds = if (current().kind == TokenKind.LT) {
            parseTypeParametersWithBounds()
        } else {
            linkedMapOf()
        }
        val typeParameters = typeParamBounds.keys.toList()
        val ownerTypeParamSet = typeParameters.toSet()

        val relativeQualified = (enclosingNames + name).joinToString(".")
        val fqName = if (packageName.isEmpty()) relativeQualified else "$packageName.$relativeQualified"
        if (!isCompanion) {
            declaredTypeFqNames += fqName
        }

        if (!isInterface && !isObject) {
            skipPrimaryConstructor()
        }

        val supertypeRefs = if (current().kind == TokenKind.COLON) {
            advance()
            parseSupertypeRefs()
        } else {
            emptyList()
        }
        val rawSupertypes = supertypeRefs.map { it.name }
        if (!isCompanion && rawSupertypes.isNotEmpty()) {
            supertypeRecords += RawSupertypeRecord(
                fqName = fqName,
                packageName = packageName,
                enclosingNames = enclosingNames,
                imports = imports.toMap(),
                wildcardImports = wildcardImports.toList(),
                rawSupertypes = rawSupertypes,
            )
        }

        if (checkIdentifier("where")) {
            parseWhereBoundsInto(typeParamBounds)
            while (!isAtEnd() && current().kind != TokenKind.LBRACE && current().kind != TokenKind.RBRACE) {
                if (isDeclarationStart()) break
                advance()
            }
        }
        val finalTypeParamBounds = typeParamBounds.mapValues { it.value.toList() }

        val visibility = visibilityOf(modifiers)
        val isEnum = "enum" in modifiers
        val isSealed = "sealed" in modifiers
        val isValue = "value" in modifiers || "inline" in modifiers
        val isAnnotation = "annotation" in modifiers
        val isAbstract = "abstract" in modifiers
        val ownerExcluded = isExcluded(name, relativeQualified, fqName)
        val shouldSkipSelf = visibility != Visibility.PUBLIC || isCompanion || isAnnotation || ownerExcluded

        val ownerKind = when {
            isValue -> SuspendOwnerKind.VALUE_CLASS
            isEnum -> SuspendOwnerKind.ENUM
            isSealed -> SuspendOwnerKind.SEALED
            isInterface -> SuspendOwnerKind.INTERFACE
            else -> SuspendOwnerKind.CLASS_OR_OBJECT
        }

        val functions = mutableListOf<SuspendFunctionDecl>()
        val genericFunctions = mutableListOf<SuspendFunctionDecl>()
        val declaredSuspendKeys = mutableSetOf<Pair<String, Int>>()
        if (current().kind == TokenKind.LBRACE) {
            if (isCompanion || isAnnotation || visibility != Visibility.PUBLIC) {
                skipBalanced(TokenKind.LBRACE, TokenKind.RBRACE)
            } else {
                advance() // {
                if (isEnum) {
                    skipEnumEntries()
                }
                val nestedScope = enclosingNames + name
                while (!isAtEnd() && current().kind != TokenKind.RBRACE) {
                    skipAnnotations()
                    if (isAtEnd() || current().kind == TokenKind.RBRACE) break

                    val memberMods = readModifiers()
                    when {
                        checkIdentifier("class") -> parseTypeDecl(false, false, memberMods, nestedScope)
                        checkIdentifier("interface") -> parseTypeDecl(true, false, memberMods, nestedScope)
                        checkIdentifier("object") -> {
                            if (peek(1).kind == TokenKind.COLON || peek(1).kind == TokenKind.LBRACE) {
                                advance()
                                skipUntilBodyAndSkipBody()
                            } else {
                                parseTypeDecl(false, true, memberMods, nestedScope)
                            }
                        }
                        checkIdentifier("fun") -> {
                            parseMemberFunction(
                                ownerFqName = fqName,
                                modifiers = memberMods,
                                ownerTypeParams = ownerTypeParamSet,
                                functions = functions,
                                genericFunctions = genericFunctions,
                                declaredSuspendKeys = declaredSuspendKeys,
                            )
                        }
                        checkIdentifier("val") || checkIdentifier("var") ||
                            checkIdentifier("init") || checkIdentifier("constructor") || checkIdentifier("typealias") -> {
                            skipNonTypeDeclaration()
                        }
                        else -> {
                            if (current().kind == TokenKind.LBRACE) skipBalanced(TokenKind.LBRACE, TokenKind.RBRACE)
                            else advance()
                        }
                    }
                }
                if (current().kind == TokenKind.RBRACE) advance()
            }
        }

        if (!isCompanion && !isAnnotation && visibility == Visibility.PUBLIC) {
            typeRecords += RawSuspendTypeRecord(
                simpleName = name,
                packageName = packageName,
                enclosingNames = enclosingNames,
                kind = ownerKind,
                isAbstract = isAbstract,
                shouldSkipSelf = shouldSkipSelf,
                typeParameters = typeParameters,
                typeParameterBounds = finalTypeParamBounds,
                supertypeRefs = supertypeRefs,
                imports = imports.toMap(),
                wildcardImports = wildcardImports.toList(),
                declaredSuspendKeys = declaredSuspendKeys,
                genericFunctions = genericFunctions,
            )
        }

        if (!shouldSkipSelf && functions.isNotEmpty()) {
            owners += SuspendFunctionOwner(
                simpleName = name,
                packageName = packageName,
                enclosingNames = enclosingNames,
                kind = ownerKind,
                isGeneric = typeParameters.isNotEmpty(),
                typeParameters = typeParameters,
                typeParameterBounds = finalTypeParamBounds,
                supertypeNames = rawSupertypes,
                imports = imports.toMap(),
                wildcardImports = wildcardImports.toList(),
                functions = functions,
            )
        }
    }

    private fun parseMemberFunction(
        ownerFqName: String,
        modifiers: Set<String>,
        ownerTypeParams: Set<String>,
        functions: MutableList<SuspendFunctionDecl>,
        genericFunctions: MutableList<SuspendFunctionDecl>,
        declaredSuspendKeys: MutableSet<Pair<String, Int>>,
    ) {
        advance() // fun
        val isPublic = visibilityOf(modifiers) == Visibility.PUBLIC
        val isSuspend = "suspend" in modifiers
        val isOverride = "override" in modifiers
        val isInline = "inline" in modifiers
        val isExpect = "expect" in modifiers
        val isOperatorOrInfix = "operator" in modifiers || "infix" in modifiers
        val isGenericFun = current().kind == TokenKind.LT
        if (isGenericFun) skipBalanced(TokenKind.LT, TokenKind.GT)

        // Extension function (`fun Foo.bar(...)`)
        if (current().kind != TokenKind.IDENTIFIER || peek(1).kind == TokenKind.DOT || peek(1).kind == TokenKind.LT) {
            skipRestOfFunction()
            return
        }

        val funName = current().text
        advance()
        if (current().kind != TokenKind.LPAREN) {
            skipRestOfFunction()
            return
        }

        val (params, hasVararg) = parseFunctionParams()
        val returnType = if (current().kind == TokenKind.COLON) {
            advance()
            parseTypeRef()
        } else {
            null
        }
        val isExprBodyWithoutReturnType = returnType == null && current().kind == TokenKind.EQUALS
        skipRestOfFunction()

        if (isSuspend) declaredSuspendKeys += funName to params.size
        if (!isPublic || !isSuspend || isGenericFun || isInline || isExpect || isOperatorOrInfix) return
        if (hasVararg || isExprBodyWithoutReturnType) return
        if (returnType != null && containsUnsupportedType(returnType)) return
        if (params.any { containsUnsupportedType(it.type) }) return

        val usesOwnerTypeParam = params.any { KotlinObjCNaming.containsTypeParam(it.type, ownerTypeParams) } ||
            (returnType != null && KotlinObjCNaming.containsTypeParam(returnType, ownerTypeParams))

        val customSwiftName = memberFunctionRenames[ownerFqName to funName]
        val decl = SuspendFunctionDecl(
            name = funName,
            params = params,
            returnType = returnType?.takeUnless { it.name == "Unit" && !it.isNullable },
            isOverride = isOverride,
            swiftName = customSwiftName,
        )
        if (usesOwnerTypeParam) {
            genericFunctions += decl
        } else {
            functions += decl
        }
    }

    private fun containsUnsupportedType(typeRef: KotlinTypeRef): Boolean {
        if (typeRef.isStarProjection || (typeRef.isFunctionType && !typeRef.isTypedFunctionType)) return true
        return typeRef.typeArguments.any { containsUnsupportedType(it) }
    }

    private fun skipEnumEntries() {
        while (!isAtEnd() && current().kind != TokenKind.RBRACE && current().kind != TokenKind.SEMICOLON) {
            skipAnnotations()
            if (isAtEnd() || current().kind == TokenKind.RBRACE || current().kind == TokenKind.SEMICOLON) break
            if (current().kind != TokenKind.IDENTIFIER) {
                advance()
                continue
            }
            advance() // entry name
            if (current().kind == TokenKind.LPAREN) skipBalanced(TokenKind.LPAREN, TokenKind.RPAREN)
            if (current().kind == TokenKind.LBRACE) skipBalanced(TokenKind.LBRACE, TokenKind.RBRACE)
            if (current().kind == TokenKind.COMMA) advance()
        }
        if (current().kind == TokenKind.SEMICOLON) advance()
    }

    private fun skipPrimaryConstructor() {
        val savedIdx = idx
        skipAnnotations()
        while (current().kind == TokenKind.IDENTIFIER && current().text in VISIBILITY_MODIFIERS) advance()
        if (checkIdentifier("constructor")) advance()
        if (current().kind == TokenKind.LPAREN) {
            skipBalanced(TokenKind.LPAREN, TokenKind.RPAREN)
        } else {
            idx = savedIdx
        }
    }

    private fun parseSupertypeRefs(): List<KotlinTypeRef> {
        val refs = mutableListOf<KotlinTypeRef>()
        while (!isAtEnd()) {
            if (current().kind == TokenKind.LBRACE || current().kind == TokenKind.RBRACE || checkIdentifier("where")) break
            if (isDeclarationStart()) break
            skipAnnotations()
            val ref = parseTypeRef()
            if (ref.name.isNotEmpty() && !ref.isFunctionType) {
                refs += ref
            }
            if (current().kind == TokenKind.LPAREN) skipBalanced(TokenKind.LPAREN, TokenKind.RPAREN)
            if (checkIdentifier("by")) {
                advance()
                while (!isAtEnd() && current().kind != TokenKind.COMMA && current().kind != TokenKind.LBRACE && !checkIdentifier("where")) {
                    when (current().kind) {
                        TokenKind.LPAREN -> skipBalanced(TokenKind.LPAREN, TokenKind.RPAREN)
                        TokenKind.LT -> skipBalanced(TokenKind.LT, TokenKind.GT)
                        TokenKind.LBRACKET -> skipBalanced(TokenKind.LBRACKET, TokenKind.RBRACKET)
                        else -> advance()
                    }
                }
            }
            if (current().kind == TokenKind.COMMA) {
                advance()
            } else {
                break
            }
        }
        return refs
    }

    private fun parseTypeParametersWithBounds(): LinkedHashMap<String, MutableList<KotlinTypeRef>> {
        advance() // <
        val bounds = linkedMapOf<String, MutableList<KotlinTypeRef>>()
        while (!isAtEnd() && current().kind != TokenKind.GT) {
            skipAnnotations()
            while (current().kind == TokenKind.IDENTIFIER && current().text in setOf("in", "out", "reified")) {
                advance()
            }
            if (current().kind != TokenKind.IDENTIFIER) {
                advance()
                continue
            }
            val paramName = current().text
            advance()
            val paramBounds = bounds.getOrPut(paramName) { mutableListOf() }
            if (current().kind == TokenKind.COLON) {
                advance()
                paramBounds += parseTypeRef()
            }
            if (current().kind == TokenKind.COMMA) advance() else break
        }
        if (current().kind == TokenKind.GT) advance()
        return bounds
    }

    private fun parseWhereBoundsInto(bounds: LinkedHashMap<String, MutableList<KotlinTypeRef>>) {
        advance() // where
        while (!isAtEnd() && current().kind == TokenKind.IDENTIFIER && peek(1).kind == TokenKind.COLON) {
            val paramName = current().text
            advance()
            advance() // :
            bounds.getOrPut(paramName) { mutableListOf() } += parseTypeRef()
            if (current().kind == TokenKind.COMMA) advance() else break
        }
    }

    private fun parseExtensionReceiverAndName(): Pair<KotlinTypeRef, String>? {
        if (current().kind != TokenKind.IDENTIFIER) return null
        val nameParts = mutableListOf<String>()
        val typeArgs = mutableListOf<KotlinTypeRef>()
        var isNullable = false
        while (!isAtEnd() && current().kind == TokenKind.IDENTIFIER) {
            if (nameParts.isNotEmpty() && peek(1).kind == TokenKind.LPAREN) {
                val funName = current().text
                advance()
                return KotlinTypeRef(name = nameParts.joinToString("."), typeArguments = typeArgs, isNullable = isNullable) to funName
            }
            nameParts += current().text
            advance()
            if (current().kind == TokenKind.LT) {
                advance() // <
                while (!isAtEnd() && current().kind != TokenKind.GT) {
                    typeArgs += parseTypeRef()
                    if (current().kind == TokenKind.COMMA) advance() else break
                }
                if (current().kind == TokenKind.GT) advance()
                while (current().kind == TokenKind.QUESTION) {
                    isNullable = true
                    advance()
                }
                if (current().kind != TokenKind.DOT) return null
                advance()
                if (current().kind != TokenKind.IDENTIFIER) return null
                val funName = current().text
                advance()
                return KotlinTypeRef(name = nameParts.joinToString("."), typeArguments = typeArgs, isNullable = isNullable) to funName
            }
            if (current().kind == TokenKind.QUESTION) {
                while (current().kind == TokenKind.QUESTION) {
                    isNullable = true
                    advance()
                }
                if (current().kind != TokenKind.DOT) return null
                advance()
                if (current().kind != TokenKind.IDENTIFIER) return null
                val funName = current().text
                advance()
                return KotlinTypeRef(name = nameParts.joinToString("."), typeArguments = typeArgs, isNullable = isNullable) to funName
            }
            if (current().kind == TokenKind.DOT) {
                advance()
            } else {
                return null
            }
        }
        return null
    }

    private fun parseTypeParameterNames(): List<String> {
        advance() // <
        val names = mutableListOf<String>()
        var depth = 1
        var expectName = true
        while (!isAtEnd() && depth > 0) {
            when (current().kind) {
                TokenKind.LT -> { depth++; advance() }
                TokenKind.GT -> { depth--; advance() }
                TokenKind.COMMA -> {
                    if (depth == 1) expectName = true
                    advance()
                }
                TokenKind.COLON -> {
                    if (depth == 1) expectName = false
                    advance()
                }
                TokenKind.IDENTIFIER -> {
                    if (depth == 1 && expectName && current().text !in setOf("in", "out", "reified")) {
                        names += current().text
                        expectName = false
                    }
                    advance()
                }
                else -> advance()
            }
        }
        return names
    }

    private fun parseFunctionParams(): Pair<List<SealedFunctionParam>, Boolean> {
        advance() // (
        val params = mutableListOf<SealedFunctionParam>()
        var hasVararg = false
        while (!isAtEnd() && current().kind != TokenKind.RPAREN) {
            skipAnnotations()
            while (current().kind == TokenKind.IDENTIFIER && current().text in PARAM_MODIFIERS) {
                if (current().text == "vararg") hasVararg = true
                advance()
            }
            if (current().kind != TokenKind.IDENTIFIER) {
                advance()
                continue
            }
            val paramName = current().text
            advance()
            if (current().kind == TokenKind.COLON) {
                advance()
                val paramType = parseTypeRef()
                var defaultExpr: String? = null
                if (current().kind == TokenKind.EQUALS) {
                    advance()
                    defaultExpr = readDefaultValueExpression()
                }
                params += SealedFunctionParam(name = paramName, type = paramType, rawDefaultExpr = defaultExpr)
            }
            if (current().kind == TokenKind.COMMA) {
                advance()
            } else {
                while (!isAtEnd() && current().kind != TokenKind.COMMA && current().kind != TokenKind.RPAREN) {
                    when (current().kind) {
                        TokenKind.LPAREN -> skipBalanced(TokenKind.LPAREN, TokenKind.RPAREN)
                        TokenKind.LBRACE -> skipBalanced(TokenKind.LBRACE, TokenKind.RBRACE)
                        TokenKind.LBRACKET -> skipBalanced(TokenKind.LBRACKET, TokenKind.RBRACKET)
                        else -> advance()
                    }
                }
                if (current().kind == TokenKind.COMMA) advance()
            }
        }
        if (current().kind == TokenKind.RPAREN) advance()
        return params to hasVararg
    }

    private fun readDefaultValueExpression(): String {
        val parts = mutableListOf<String>()
        var paren = 0
        var bracket = 0
        var brace = 0
        while (!isAtEnd()) {
            val tok = current()
            if (paren == 0 && bracket == 0 && brace == 0 &&
                (tok.kind == TokenKind.COMMA || tok.kind == TokenKind.RPAREN)
            ) {
                break
            }
            when (tok.kind) {
                TokenKind.LPAREN -> paren++
                TokenKind.RPAREN -> paren--
                TokenKind.LBRACKET -> bracket++
                TokenKind.RBRACKET -> bracket--
                TokenKind.LBRACE -> brace++
                TokenKind.RBRACE -> brace--
                else -> {}
            }
            parts += tok.text
            advance()
        }
        return joinTokensForExpression(parts)
    }

    private fun joinTokensForExpression(tokens: List<String>): String = buildString {
        for ((i, tok) in tokens.withIndex()) {
            if (i > 0) {
                val prev = tokens[i - 1]
                val noSpaceBefore = tok in setOf(".", "(", ")", "[", "]", ",", "::", "?")
                val noSpaceAfter = prev in setOf(".", "(", "[", "::", "-", "!")
                if (!noSpaceBefore && !noSpaceAfter) append(' ')
            }
            append(tok)
        }
    }.trim()

    private fun parseTypeRef(): KotlinTypeRef {
        skipAnnotations()
        if (current().kind == TokenKind.STAR) {
            advance()
            return KotlinTypeRef(name = "*", isStarProjection = true)
        }
        if (checkIdentifier("in") || checkIdentifier("out")) advance()
        val isSuspendFn = if (checkIdentifier("suspend")) { advance(); true } else false

        if (current().kind == TokenKind.LPAREN) {
            return parseFunctionOrParenthesizedTypeRef(isSuspendFn)
        }

        val nameParts = mutableListOf<String>()
        while (current().kind == TokenKind.IDENTIFIER) {
            nameParts += current().text
            advance()
            if (current().kind == TokenKind.DOT) advance() else break
        }
        val baseName = nameParts.joinToString(".").ifEmpty { "Any" }

        val typeArgs = mutableListOf<KotlinTypeRef>()
        if (current().kind == TokenKind.LT) {
            advance()
            while (!isAtEnd() && current().kind != TokenKind.GT) {
                typeArgs += parseTypeRef()
                if (current().kind == TokenKind.COMMA) advance() else break
            }
            if (current().kind == TokenKind.GT) advance()
        }

        var isNullable = false
        while (current().kind == TokenKind.QUESTION) {
            isNullable = true
            advance()
        }

        // Receiver function type (`Foo.() -> Unit`)
        if (current().kind == TokenKind.DOT && peek(1).kind == TokenKind.LPAREN) {
            advance()
            skipBalanced(TokenKind.LPAREN, TokenKind.RPAREN)
            if (current().kind == TokenKind.ARROW) {
                advance()
                parseTypeRef()
            }
            return KotlinTypeRef(name = "Function", isNullable = isNullable)
        }

        return KotlinTypeRef(name = baseName, typeArguments = typeArgs, isNullable = isNullable)
    }

    private fun parseFunctionOrParenthesizedTypeRef(isSuspendFn: Boolean): KotlinTypeRef {
        advance() // (
        val paramTypes = mutableListOf<KotlinTypeRef>()
        var allParsed = true
        while (!isAtEnd() && current().kind != TokenKind.RPAREN) {
            skipAnnotations()
            if (current().kind == TokenKind.IDENTIFIER && peek(1).kind == TokenKind.COLON) {
                advance()
                advance()
            }
            val startIdx = idx
            val paramType = parseTypeRef()
            if (idx == startIdx) {
                allParsed = false
                advance()
            } else {
                paramTypes += paramType
            }
            if (current().kind == TokenKind.COMMA) advance()
        }
        if (current().kind == TokenKind.RPAREN) advance()

        if (current().kind == TokenKind.ARROW) {
            advance() // ->
            val returnType = parseTypeRef()
            if (!isSuspendFn && allParsed) {
                return KotlinTypeRef(name = "Function", typeArguments = paramTypes + returnType, isNullable = false)
            }
            return KotlinTypeRef(name = "Function", isNullable = false)
        }

        val nullable = if (current().kind == TokenKind.QUESTION) {
            advance()
            true
        } else {
            false
        }
        if (paramTypes.size == 1 && paramTypes[0].isTypedFunctionType && !isSuspendFn) {
            return paramTypes[0].copy(isNullable = paramTypes[0].isNullable || nullable)
        }
        if (paramTypes.size == 1 && !paramTypes[0].isFunctionType) {
            return paramTypes[0].copy(isNullable = paramTypes[0].isNullable || nullable)
        }
        return KotlinTypeRef(name = "Function", isNullable = nullable)
    }

    private fun skipRestOfFunction() {
        while (!isAtEnd()) {
            when (current().kind) {
                TokenKind.LBRACE -> {
                    skipBalanced(TokenKind.LBRACE, TokenKind.RBRACE)
                    return
                }
                TokenKind.EQUALS -> {
                    advance()
                    skipExpressionUntilDeclarationBoundary()
                    return
                }
                TokenKind.RBRACE -> return
                TokenKind.SEMICOLON -> {
                    advance()
                    return
                }
                else -> {
                    if (isDeclarationStart()) return
                    advance()
                }
            }
        }
    }

    private fun skipNonTypeDeclaration() {
        advance()
        while (!isAtEnd()) {
            when (current().kind) {
                TokenKind.LBRACE -> {
                    skipBalanced(TokenKind.LBRACE, TokenKind.RBRACE)
                    return
                }
                TokenKind.EQUALS -> {
                    advance()
                    skipExpressionUntilDeclarationBoundary()
                    return
                }
                TokenKind.LPAREN -> skipBalanced(TokenKind.LPAREN, TokenKind.RPAREN)
                TokenKind.RBRACE -> return
                TokenKind.SEMICOLON -> {
                    advance()
                    return
                }
                else -> {
                    if (isDeclarationStart()) return
                    advance()
                }
            }
        }
    }

    private fun skipExpressionUntilDeclarationBoundary() {
        var paren = 0
        var bracket = 0
        var brace = 0
        var lastLine = current().line
        while (!isAtEnd()) {
            val tok = current()
            if (paren == 0 && bracket == 0 && brace == 0) {
                if (tok.kind == TokenKind.RBRACE) return
                if (tok.kind == TokenKind.SEMICOLON) {
                    advance()
                    return
                }
                if (tok.line > lastLine && isDeclarationStart()) return
            }
            lastLine = tok.line
            when (tok.kind) {
                TokenKind.LPAREN -> paren++
                TokenKind.RPAREN -> if (paren > 0) paren--
                TokenKind.LBRACKET -> bracket++
                TokenKind.RBRACKET -> if (bracket > 0) bracket--
                TokenKind.LBRACE -> brace++
                TokenKind.RBRACE -> if (brace > 0) brace--
                else -> {}
            }
            advance()
        }
    }

    private fun skipUntilBodyAndSkipBody() {
        while (!isAtEnd() && current().kind != TokenKind.LBRACE && current().kind != TokenKind.RBRACE) {
            if (current().kind == TokenKind.LPAREN) skipBalanced(TokenKind.LPAREN, TokenKind.RPAREN)
            else advance()
        }
        if (current().kind == TokenKind.LBRACE) skipBalanced(TokenKind.LBRACE, TokenKind.RBRACE)
    }

    private fun skipAnnotations() {
        while (!isAtEnd() && current().kind == TokenKind.AT) {
            skipSingleAnnotation()
        }
    }

    private fun skipSingleAnnotation() {
        advance() // @
        if (current().kind == TokenKind.IDENTIFIER && peek(1).kind == TokenKind.COLON) {
            advance()
            advance()
        }
        while (current().kind == TokenKind.IDENTIFIER) {
            advance()
            if (current().kind == TokenKind.DOT) advance() else break
        }
        if (current().kind == TokenKind.LT) skipBalanced(TokenKind.LT, TokenKind.GT)
        if (current().kind == TokenKind.LPAREN) skipBalanced(TokenKind.LPAREN, TokenKind.RPAREN)
    }

    private fun readModifiers(): Set<String> {
        val mods = mutableSetOf<String>()
        while (!isAtEnd()) {
            skipAnnotations()
            if (current().kind == TokenKind.IDENTIFIER && current().text in MODIFIERS) {
                mods += current().text
                advance()
            } else {
                break
            }
        }
        return mods
    }

    private fun visibilityOf(modifiers: Set<String>): Visibility = when {
        "private" in modifiers -> Visibility.PRIVATE
        "internal" in modifiers -> Visibility.INTERNAL
        "protected" in modifiers -> Visibility.PROTECTED
        else -> Visibility.PUBLIC
    }

    private fun isDeclarationStart(): Boolean {
        val tok = current()
        if (tok.kind == TokenKind.AT) return true
        if (tok.kind != TokenKind.IDENTIFIER) return false
        return tok.text in DECLARATION_START_KEYWORDS
    }

    private fun skipBalanced(open: TokenKind, close: TokenKind) {
        if (current().kind != open) return
        var depth = 0
        while (!isAtEnd()) {
            when (current().kind) {
                open -> depth++
                close -> {
                    depth--
                    advance()
                    if (depth == 0) return
                    continue
                }
                else -> {}
            }
            advance()
        }
    }

    private fun isExcluded(simpleName: String, relativeQualified: String, fqName: String): Boolean =
        simpleName in exclude || relativeQualified in exclude || fqName in exclude

    private fun checkIdentifier(name: String): Boolean =
        current().kind == TokenKind.IDENTIFIER && current().text == name

    private fun current(): Token = tokens[idx]
    private fun peek(offset: Int): Token = tokens.getOrElse(idx + offset) { tokens.last() }
    private fun isAtEnd(): Boolean = current().kind == TokenKind.EOF
    private fun advance() {
        if (!isAtEnd()) idx++
    }

    private companion object {
        val VISIBILITY_MODIFIERS = setOf("public", "private", "internal", "protected")

        val PARAM_MODIFIERS = setOf("vararg", "noinline", "crossinline")

        val MODIFIERS = setOf(
            "public", "private", "internal", "protected",
            "sealed", "data", "value", "inline", "enum", "inner", "open", "abstract", "final",
            "annotation", "external", "companion", "override", "suspend",
            "operator", "infix", "tailrec", "const", "lateinit", "expect", "actual", "fun",
        ) - setOf("fun")

        val DECLARATION_START_KEYWORDS = setOf(
            "public", "private", "internal", "protected",
            "sealed", "data", "value", "inline", "enum", "inner", "open", "abstract", "final",
            "annotation", "companion", "override", "suspend", "operator", "infix", "tailrec",
            "const", "lateinit", "expect", "actual",
            "class", "interface", "object", "fun", "val", "var", "init", "constructor", "typealias",
        )
    }
}
