package com.fathy.kotlinswiftsupport.parser

import com.fathy.kotlinswiftsupport.model.KotlinTypeRef
import com.fathy.kotlinswiftsupport.model.ObservableFunction
import com.fathy.kotlinswiftsupport.model.ObservableProperty
import com.fathy.kotlinswiftsupport.model.ObservableScanResult
import com.fathy.kotlinswiftsupport.model.ObservableTypeDecl
import com.fathy.kotlinswiftsupport.model.ObservableValidationError
import com.fathy.kotlinswiftsupport.model.Visibility
import com.fathy.kotlinswiftsupport.swift.KotlinObjCNaming
import com.fathy.kotlinswiftsupport.swift.ObservableGenerator

/**
 * Finds Kotlin classes annotated with `com.fathy.kotlinswiftsupport.annotations.Observable` (validated) or
 * inheriting from a configured base class (skipped when unsupported, as nobody asked for that class by name)
 * and collects the public members their generated `@MainActor @Observable` Swift class forwards.
 *
 * Flow members (tracked `StateFlow`s, passed-through `SharedFlow` / `Flow`) come from
 * `FlowMemberParser`; this parser records constructors, plain properties, and functions.
 */
internal class ObservableParser {

    fun parseSources(
        sources: List<ScannedSource>,
        exclude: Set<String> = emptySet(),
        traceInheritance: Boolean = false,
        baseClasses: Set<String> = emptySet(),
    ): ObservableScanResult {
        val allDecls = sources.flatMap { source ->
            KotlinDeclarationScanner(KotlinLexer(source.content).tokenize(), source.path).parseFile()
        }
        val byFqName = allDecls.associateBy { it.fqName }
        val bySimpleName = allDecls.groupBy { it.simpleName }

        val directValidDecls = mutableListOf<ScannedTypeDecl>()
        val annotatedFqNames = mutableSetOf<String>()
        val errors = mutableListOf<ObservableValidationError>()

        for (decl in allDecls) {
            val isAnnotated = decl.hasAnnotation(ObservableGenerator.ANNOTATION_FQN)
            if (!isAnnotated && !inheritsFromAny(baseClasses, decl, byFqName, bySimpleName)) continue
            if (decl.simpleName in exclude || decl.relativeQualifiedName in exclude || decl.fqName in exclude) continue
            if (isAnnotated) annotatedFqNames += decl.fqName

            val reason = when {
                decl.isAnnotation -> "annotation classes are not supported"
                decl.isInterface -> "must be a class (found interface)"
                decl.isObject -> "must be a class (found object); wrap the object's state in a class instead"
                decl.isEnum -> "must be a class (found enum class)"
                decl.isSealed -> "sealed classes are not supported"
                decl.isValueOrInline -> "value classes are not supported"
                "abstract" in decl.modifiers -> "abstract classes are not supported (annotate the concrete subclass)"
                decl.visibility != Visibility.PUBLIC -> "type must be public (found: ${decl.visibility.name.lowercase()})"
                decl.typeParameters.isNotEmpty() -> "generic classes are not supported"
                decl.enclosingAreNonGenericClasses.any { !it } -> "types nested in generic classes or interfaces are not supported"
                else -> null
            }
            if (reason != null) {
                if (isAnnotated) errors += ObservableValidationError(decl.sourcePath, decl.line, decl.relativeQualifiedName, reason)
                continue
            }
            directValidDecls += decl
        }

        val directValidFqNames = directValidDecls.map { it.fqName }.toSet()
        val tracedSuperDeclsByFq = linkedMapOf<String, ScannedTypeDecl>()
        val superclassLinks = linkedMapOf<String, Pair<String, List<KotlinTypeRef>>>()
        val invalidTracedRoots = mutableSetOf<String>()

        if (traceInheritance) {
            for (decl in directValidDecls) {
                var current = decl
                val visiting = mutableSetOf(decl.fqName)
                val pendingLinks = mutableListOf<Pair<String, Pair<String, List<KotlinTypeRef>>>>()
                val pendingSupers = mutableListOf<ScannedTypeDecl>()
                var chainValid = true

                while (true) {
                    val (superDecl, superRef) = findScannedSuperclass(current, byFqName, bySimpleName) ?: break
                    if (superDecl.simpleName in exclude ||
                        superDecl.relativeQualifiedName in exclude ||
                        superDecl.fqName in exclude
                    ) {
                        break
                    }
                    if (!visiting.add(superDecl.fqName)) break

                    val superReason = when {
                        superDecl.isSealed -> "cannot trace inheritance through sealed superclass '${superDecl.relativeQualifiedName}'"
                        superDecl.isAnnotation -> "cannot trace inheritance through annotation superclass '${superDecl.relativeQualifiedName}'"
                        superDecl.isObject -> "cannot trace inheritance through object superclass '${superDecl.relativeQualifiedName}'"
                        superDecl.isEnum -> "cannot trace inheritance through enum superclass '${superDecl.relativeQualifiedName}'"
                        superDecl.isValueOrInline -> "cannot trace inheritance through value superclass '${superDecl.relativeQualifiedName}'"
                        superDecl.visibility != Visibility.PUBLIC ->
                            "traced superclass '${superDecl.relativeQualifiedName}' must be public (found: ${superDecl.visibility.name.lowercase()})"
                        superDecl.enclosingAreNonGenericClasses.any { !it } ->
                            "traced superclass '${superDecl.relativeQualifiedName}' is nested in a generic class or interface"
                        else -> null
                    }
                    if (superReason != null) {
                        // Like an excluded superclass: its members are flattened into the subclass instead.
                        if (decl.fqName !in annotatedFqNames) break
                        errors += ObservableValidationError(decl.sourcePath, decl.line, decl.relativeQualifiedName, superReason)
                        invalidTracedRoots += decl.fqName
                        chainValid = false
                        break
                    }

                    pendingLinks += current.fqName to (superDecl.fqName to superRef.typeArguments)
                    if (superDecl.fqName !in directValidFqNames && superDecl.fqName !in tracedSuperDeclsByFq) {
                        pendingSupers += superDecl
                    }
                    current = superDecl
                }

                if (chainValid) {
                    for ((childFq, link) in pendingLinks) {
                        superclassLinks.putIfAbsent(childFq, link)
                    }
                    for (sup in pendingSupers) {
                        tracedSuperDeclsByFq.putIfAbsent(sup.fqName, sup)
                    }
                }
            }
        }

        val allObservableDecls = directValidDecls.filter { it.fqName !in invalidTracedRoots } + tracedSuperDeclsByFq.values
        val allObservableFqNames = allObservableDecls.map { it.fqName }.toSet()
        val hasSubclassesFqNames = superclassLinks.values.map { it.first }.toSet()
        val stopAtFqNames = if (traceInheritance) allObservableFqNames else emptySet()

        // Order superclasses before subclasses (depth ascending, then FQ name) so each subclass
        // sees every member (declared or inherited from non-traced interfaces) already on its ancestors.
        fun inheritanceDepth(fqName: String): Int {
            var depth = 0
            var cur = superclassLinks[fqName]?.first
            val seen = mutableSetOf(fqName)
            while (cur != null && seen.add(cur)) {
                depth++
                cur = superclassLinks[cur]?.first
            }
            return depth
        }

        val orderedDecls = allObservableDecls.sortedWith(
            compareBy<ScannedTypeDecl> { inheritanceDepth(it.fqName) }.thenBy { it.fqName },
        )
        val types = mutableListOf<ObservableTypeDecl>()
        val typesByFqName = linkedMapOf<String, ObservableTypeDecl>()

        for (decl in orderedDecls) {
            val isTraced = decl.fqName !in directValidFqNames
            val isAbstract = "abstract" in decl.modifiers
            val superLink = superclassLinks[decl.fqName]
            val superFq = superLink?.first
            val superTypeArgs = superLink?.second.orEmpty()
            val superDecl = superFq?.let { byFqName[it] }
            val superclassIsAutoCloseable = superDecl != null && isAutoCloseable(superDecl, byFqName, bySimpleName, mutableSetOf())
            val isAutoCloseable = isAutoCloseable(decl, byFqName, bySimpleName, mutableSetOf())
            val ownerTypeParamSet = decl.typeParameters.toSet()

            val ancestorPropNames = mutableSetOf<String>()
            val ancestorFunctionKeys = mutableSetOf<Pair<String, Int>>()
            if (superFq != null) {
                var ancFq: String? = superFq
                val seenAnc = mutableSetOf<String>()
                while (ancFq != null && seenAnc.add(ancFq)) {
                    val ancType = typesByFqName[ancFq]
                    if (ancType != null) {
                        for (p in ancType.properties) ancestorPropNames += p.name
                        for (f in ancType.functions) ancestorFunctionKeys += f.name to f.params.size
                    } else {
                        val ancDecl = byFqName[ancFq] ?: break
                        for (p in ancDecl.properties) {
                            if (effectivePropertyVisibility(ancDecl, p, byFqName, bySimpleName) == Visibility.PUBLIC) {
                                ancestorPropNames += p.name
                            }
                        }
                        for (f in ancDecl.functions) {
                            if (effectiveFunctionVisibility(ancDecl, f, byFqName, bySimpleName) == Visibility.PUBLIC) {
                                ancestorFunctionKeys += f.name to f.params.size
                            }
                        }
                    }
                    ancFq = superclassLinks[ancFq]?.first
                }
            }

            val publicCompanion = allDecls.firstOrNull {
                it.isCompanion &&
                    it.visibility == Visibility.PUBLIC &&
                    it.packageName == decl.packageName &&
                    it.enclosingNames == decl.enclosingNames + decl.simpleName
            }
            val hasPublicCompanion = publicCompanion != null
            val companionProperties = publicCompanion?.properties
                .orEmpty()
                .filter { it.visibility == Visibility.PUBLIC && it.type != null }
                .filter { !isFlowLike(it.type!!) && isSupported(it.type) }
                .map {
                    ObservableProperty(
                        name = it.name,
                        type = it.type!!,
                        isSettable = it.isMutable && !it.hasRestrictedSetter,
                        declaringOwnerFqName = publicCompanion!!.fqName,
                        needsRawObjCBridging = true,
                    )
                }
            val companionFunctions = publicCompanion?.functions
                .orEmpty()
                .asSequence()
                .filter { it.visibility == Visibility.PUBLIC }
                .filter { !it.isGeneric && !it.hasVararg && !it.hasInferredReturnType && "suspend" !in it.modifiers }
                .filter { fn -> fn.modifiers.none { it in UNSUPPORTED_FUNCTION_MODIFIERS } }
                .filter { fn -> fn.params.all { isSupported(it.type) } && (fn.returnType == null || isSupported(fn.returnType)) }
                .filter { fn -> fn.returnType == null || !isFlowLike(fn.returnType) }
                .map { fn ->
                    ObservableFunction(
                        name = fn.name,
                        params = fn.params,
                        returnType = fn.returnType?.takeUnless { it.name == "Unit" && !it.isNullable },
                        isSuspend = false,
                        declaringOwnerFqName = publicCompanion!!.fqName,
                        needsRawObjCBridging = true,
                    )
                }
                .toList()

            val declaredProperties = decl.properties
                .filter { prop ->
                    val effectiveVis = effectivePropertyVisibility(decl, prop, byFqName, bySimpleName)
                    effectiveVis == Visibility.PUBLIC && prop.type != null
                }
                .filterNot { it.isOverride && it.name in ancestorPropNames }
                .filter { !isFlowLike(it.type!!) && isSupported(it.type) }
                .map { prop ->
                    val propType = prop.type!!
                    val usesOwnTypeParam = ownerTypeParamSet.isNotEmpty() && KotlinObjCNaming.containsTypeParam(propType, ownerTypeParamSet)
                    ObservableProperty(
                        name = prop.name,
                        type = propType,
                        isSettable = prop.isMutable && !prop.hasRestrictedSetter,
                        needsRawObjCBridging = usesOwnTypeParam || prop.isOverride,
                        isErasedGeneric = propType.name in ownerTypeParamSet,
                    )
                }

            val declaredFunctions = decl.functions
                .asSequence()
                .filter { fn ->
                    effectiveFunctionVisibility(decl, fn, byFqName, bySimpleName) == Visibility.PUBLIC
                }
                .filterNot { fn -> "override" in fn.modifiers && (fn.name to fn.params.size) in ancestorFunctionKeys }
                .filter { !it.isGeneric && !it.hasVararg && !it.hasInferredReturnType }
                .filter { fn -> fn.modifiers.none { it in UNSUPPORTED_FUNCTION_MODIFIERS } }
                .filter { fn -> fn.params.all { isSupported(it.type) } && (fn.returnType == null || isSupported(fn.returnType)) }
                // `close()` is owned by the Swift class's lifecycle (`deinit`).
                .filterNot { isAutoCloseable && it.name == "close" && it.params.isEmpty() }
                .map { fn ->
                    val erasedParams = if (ownerTypeParamSet.isEmpty()) {
                        emptySet()
                    } else {
                        fn.params.mapIndexedNotNull { index, param ->
                            index.takeIf { param.type.name in ownerTypeParamSet }
                        }.toSet()
                    }
                    val returnErased = ownerTypeParamSet.isNotEmpty() && fn.returnType?.name in ownerTypeParamSet
                    val usesOwnTypeParam = ownerTypeParamSet.isNotEmpty() && (
                        fn.params.any { KotlinObjCNaming.containsTypeParam(it.type, ownerTypeParamSet) } ||
                            (fn.returnType != null && KotlinObjCNaming.containsTypeParam(fn.returnType, ownerTypeParamSet))
                        )
                    ObservableFunction(
                        name = fn.name,
                        params = fn.params,
                        returnType = fn.returnType?.takeUnless { it.name == "Unit" && !it.isNullable },
                        isSuspend = "suspend" in fn.modifiers,
                        needsRawObjCBridging = usesOwnTypeParam || "override" in fn.modifiers,
                        erasedGenericParamIndices = erasedParams,
                        returnIsErasedGeneric = returnErased,
                    )
                }
                .toList()

            val inheritedProperties = mutableListOf<ObservableProperty>()
            val inheritedFunctions = mutableListOf<ObservableFunction>()
            collectInheritedMembers(
                decl = decl,
                substitutions = emptyMap(),
                seenPropertyNames = (decl.properties.map { it.name } + ancestorPropNames).toMutableSet(),
                seenFunctionKeys = (decl.functions.map { it.name to it.params.size } + ancestorFunctionKeys).toMutableSet(),
                isAutoCloseable = isAutoCloseable,
                stopAtFqNames = stopAtFqNames,
                byFqName = byFqName,
                bySimpleName = bySimpleName,
                visiting = mutableSetOf(decl.fqName),
                outProperties = inheritedProperties,
                outFunctions = inheritedFunctions,
            )

            val properties = declaredProperties + inheritedProperties
            val functions = declaredFunctions + inheritedFunctions

            val constructorParams = when {
                isAbstract || decl.typeParameters.isNotEmpty() -> null
                decl.primaryConstructorParams == null -> if (decl.hasSecondaryConstructors) null else emptyList()
                decl.primaryConstructorVisibility != Visibility.PUBLIC || decl.primaryConstructorHasVararg -> null
                decl.primaryConstructorParams.any { !isSupported(it.type) } -> null
                else -> decl.primaryConstructorParams
            }

            val built = ObservableTypeDecl(
                simpleName = decl.simpleName,
                packageName = decl.packageName,
                enclosingNames = decl.enclosingNames,
                sourcePath = decl.sourcePath,
                line = decl.line,
                isAutoCloseable = isAutoCloseable,
                constructorParams = constructorParams,
                properties = properties,
                functions = functions,
                hasPublicCompanion = hasPublicCompanion,
                companionProperties = companionProperties,
                companionFunctions = companionFunctions,
                isAbstract = isAbstract,
                isOpenOrAbstract = decl.isOpenOrAbstract,
                hasObservableSubclasses = decl.fqName in hasSubclassesFqNames,
                typeParameters = decl.typeParameters,
                typeParameterBounds = decl.typeParameterBounds,
                observableSuperclassFqName = superFq,
                observableSuperclassTypeArguments = superTypeArgs,
                superclassIsAutoCloseable = superclassIsAutoCloseable,
                isTracedSuperclass = isTraced,
            )
            types += built
            typesByFqName[decl.fqName] = built
        }

        return ObservableScanResult(types = types, errors = errors)
    }

    /** Whether [decl] inherits, directly or through scanned types, from a type named in [baseClasses]. */
    private fun inheritsFromAny(
        baseClasses: Set<String>,
        decl: ScannedTypeDecl,
        byFqName: Map<String, ScannedTypeDecl>,
        bySimpleName: Map<String, List<ScannedTypeDecl>>,
        visiting: MutableSet<String> = mutableSetOf(),
    ): Boolean {
        if (baseClasses.isEmpty() || !visiting.add(decl.fqName)) return false

        fun isBaseClass(fqName: String) = fqName in baseClasses || fqName.substringAfterLast('.') in baseClasses

        return decl.supertypes.any { ref ->
            val firstSegment = ref.name.substringBefore('.')
            val imported = decl.imports[firstSegment]?.let { it + ref.name.removePrefix(firstSegment) }
            val scanned = if (imported != null) {
                // An import is unambiguous: never fall back to a scanned type that merely shares the simple name.
                byFqName[imported]
            } else {
                resolveScannedType(decl, ref.name, byFqName, bySimpleName)?.takeIf { it.isVisibleWithoutImport(decl, ref.name) }
            }
            when {
                scanned != null -> isBaseClass(scanned.fqName) || inheritsFromAny(baseClasses, scanned, byFqName, bySimpleName, visiting)
                imported != null -> isBaseClass(imported)
                else -> isBaseClass(ref.name) ||
                    (listOf(decl.packageName) + decl.wildcardImports).any { isBaseClass("$it.${ref.name}") }
            }
        }
    }

    private fun ScannedTypeDecl.isVisibleWithoutImport(from: ScannedTypeDecl, writtenName: String): Boolean =
        fqName == writtenName || packageName == from.packageName || packageName in from.wildcardImports

    private fun findScannedSuperclass(
        decl: ScannedTypeDecl,
        byFqName: Map<String, ScannedTypeDecl>,
        bySimpleName: Map<String, List<ScannedTypeDecl>>,
    ): Pair<ScannedTypeDecl, KotlinTypeRef>? {
        for (superRef in decl.supertypes) {
            val resolved = resolveScannedType(decl, superRef.name, byFqName, bySimpleName) ?: continue
            if (!resolved.isInterface) {
                return resolved to superRef
            }
        }
        return null
    }

    private fun effectivePropertyVisibility(
        decl: ScannedTypeDecl,
        prop: ScannedProperty,
        byFqName: Map<String, ScannedTypeDecl>,
        bySimpleName: Map<String, List<ScannedTypeDecl>>,
    ): Visibility {
        if (!prop.isOverride || prop.visibility != Visibility.PUBLIC) return prop.visibility
        return findSuperPropertyVisibility(decl, prop.name, byFqName, bySimpleName, mutableSetOf())
            ?: prop.visibility
    }

    private fun findSuperPropertyVisibility(
        decl: ScannedTypeDecl,
        propName: String,
        byFqName: Map<String, ScannedTypeDecl>,
        bySimpleName: Map<String, List<ScannedTypeDecl>>,
        visiting: MutableSet<String>,
    ): Visibility? {
        if (!visiting.add(decl.fqName)) return null
        for (raw in decl.supertypeNames) {
            val superDecl = resolveScannedType(decl, raw, byFqName, bySimpleName) ?: continue
            val direct = superDecl.properties.firstOrNull { it.name == propName }
            if (direct != null) {
                return if (direct.isOverride && direct.visibility == Visibility.PUBLIC) {
                    findSuperPropertyVisibility(superDecl, propName, byFqName, bySimpleName, visiting) ?: direct.visibility
                } else {
                    direct.visibility
                }
            }
            findSuperPropertyVisibility(superDecl, propName, byFqName, bySimpleName, visiting)?.let { return it }
        }
        return null
    }

    private fun effectiveFunctionVisibility(
        decl: ScannedTypeDecl,
        fn: ScannedFunction,
        byFqName: Map<String, ScannedTypeDecl>,
        bySimpleName: Map<String, List<ScannedTypeDecl>>,
    ): Visibility {
        if ("override" !in fn.modifiers || "public" in fn.modifiers || fn.visibility != Visibility.PUBLIC) {
            return fn.visibility
        }
        return findSuperFunctionVisibility(decl, fn.name, fn.params.size, byFqName, bySimpleName, mutableSetOf())
            ?: fn.visibility
    }

    private fun findSuperFunctionVisibility(
        decl: ScannedTypeDecl,
        name: String,
        arity: Int,
        byFqName: Map<String, ScannedTypeDecl>,
        bySimpleName: Map<String, List<ScannedTypeDecl>>,
        visiting: MutableSet<String>,
    ): Visibility? {
        if (!visiting.add(decl.fqName)) return null
        for (raw in decl.supertypeNames) {
            val superDecl = resolveScannedType(decl, raw, byFqName, bySimpleName) ?: continue
            val direct = superDecl.functions.firstOrNull { it.name == name && it.params.size == arity }
            if (direct != null) {
                return if ("override" in direct.modifiers && "public" !in direct.modifiers && direct.visibility == Visibility.PUBLIC) {
                    findSuperFunctionVisibility(superDecl, name, arity, byFqName, bySimpleName, visiting) ?: direct.visibility
                } else {
                    direct.visibility
                }
            }
            findSuperFunctionVisibility(superDecl, name, arity, byFqName, bySimpleName, visiting)?.let { return it }
        }
        return null
    }

    private fun collectInheritedMembers(
        decl: ScannedTypeDecl,
        substitutions: Map<String, KotlinTypeRef>,
        seenPropertyNames: MutableSet<String>,
        seenFunctionKeys: MutableSet<Pair<String, Int>>,
        isAutoCloseable: Boolean,
        stopAtFqNames: Set<String>,
        byFqName: Map<String, ScannedTypeDecl>,
        bySimpleName: Map<String, List<ScannedTypeDecl>>,
        visiting: MutableSet<String>,
        outProperties: MutableList<ObservableProperty>,
        outFunctions: MutableList<ObservableFunction>,
    ) {
        for (superRef in decl.supertypes) {
            val superDecl = resolveScannedType(decl, superRef.name, byFqName, bySimpleName) ?: continue
            if (superDecl.fqName in stopAtFqNames) continue
            if (!visiting.add(superDecl.fqName)) continue

            val substitutedArgs = superRef.typeArguments.map { substituteType(it, substitutions) }
            val nextSubstitutions = buildMap {
                superDecl.typeParameters.forEachIndexed { index, paramName ->
                    substitutedArgs.getOrNull(index)?.let { put(paramName, it) }
                }
            }
            val superTypeParamSet = superDecl.typeParameters.toSet()
            val unresolvedTypeParams = superTypeParamSet - nextSubstitutions.keys

            for (prop in superDecl.properties) {
                if (prop.name in seenPropertyNames) continue
                val rawType = prop.type ?: continue
                if (isFlowLike(rawType)) continue
                val effectiveVis = effectivePropertyVisibility(superDecl, prop, byFqName, bySimpleName)
                if (effectiveVis != Visibility.PUBLIC) continue
                val substitutedType = substituteType(rawType, nextSubstitutions)
                if (!isSupported(substitutedType) || KotlinObjCNaming.containsTypeParam(substitutedType, unresolvedTypeParams)) {
                    continue
                }
                seenPropertyNames += prop.name
                val usedSuperTypeParam = KotlinObjCNaming.containsTypeParam(rawType, superTypeParamSet)
                outProperties += ObservableProperty(
                    name = prop.name,
                    type = substitutedType,
                    isSettable = prop.isMutable && !prop.hasRestrictedSetter,
                    declaringOwnerFqName = superDecl.fqName,
                    needsRawObjCBridging = usedSuperTypeParam || prop.isOverride,
                    isErasedGeneric = rawType.name in superTypeParamSet,
                )
            }

            for (fn in superDecl.functions) {
                val key = fn.name to fn.params.size
                if (key in seenFunctionKeys) continue
                val effectiveVis = effectiveFunctionVisibility(superDecl, fn, byFqName, bySimpleName)
                if (effectiveVis != Visibility.PUBLIC) continue
                if (fn.isGeneric || fn.hasVararg || fn.hasInferredReturnType) continue
                if (fn.modifiers.any { it in UNSUPPORTED_FUNCTION_MODIFIERS }) continue
                if (isAutoCloseable && fn.name == "close" && fn.params.isEmpty()) continue

                val substitutedParams = fn.params.map { it.copy(type = substituteType(it.type, nextSubstitutions)) }
                val substitutedReturn = fn.returnType?.let { substituteType(it, nextSubstitutions) }
                if (substitutedParams.any { !isSupported(it.type) || KotlinObjCNaming.containsTypeParam(it.type, unresolvedTypeParams) }) {
                    continue
                }
                if (substitutedReturn != null && (!isSupported(substitutedReturn) || KotlinObjCNaming.containsTypeParam(substitutedReturn, unresolvedTypeParams))) {
                    continue
                }
                seenFunctionKeys += key

                val erasedParams = fn.params.mapIndexedNotNull { index, param ->
                    index.takeIf { param.type.name in superTypeParamSet }
                }.toSet()
                val returnErased = fn.returnType?.name in superTypeParamSet
                val usedSuperTypeParam = fn.params.any { KotlinObjCNaming.containsTypeParam(it.type, superTypeParamSet) } ||
                    (fn.returnType != null && KotlinObjCNaming.containsTypeParam(fn.returnType, superTypeParamSet))

                outFunctions += ObservableFunction(
                    name = fn.name,
                    params = substitutedParams,
                    returnType = substitutedReturn?.takeUnless { it.name == "Unit" && !it.isNullable },
                    isSuspend = "suspend" in fn.modifiers,
                    declaringOwnerFqName = superDecl.fqName,
                    needsRawObjCBridging = usedSuperTypeParam || "override" in fn.modifiers,
                    erasedGenericParamIndices = erasedParams,
                    returnIsErasedGeneric = returnErased,
                )
            }

            collectInheritedMembers(
                decl = superDecl,
                substitutions = nextSubstitutions,
                seenPropertyNames = seenPropertyNames,
                seenFunctionKeys = seenFunctionKeys,
                isAutoCloseable = isAutoCloseable,
                stopAtFqNames = stopAtFqNames,
                byFqName = byFqName,
                bySimpleName = bySimpleName,
                visiting = visiting,
                outProperties = outProperties,
                outFunctions = outFunctions,
            )
        }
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

    private fun isAutoCloseable(
        decl: ScannedTypeDecl,
        byFqName: Map<String, ScannedTypeDecl>,
        bySimpleName: Map<String, List<ScannedTypeDecl>>,
        visiting: MutableSet<String>,
    ): Boolean {
        if (!visiting.add(decl.fqName)) return false
        return decl.supertypeNames.any { raw ->
            val resolved = resolveScannedType(decl, raw, byFqName, bySimpleName)
            if (resolved != null) {
                isAutoCloseable(resolved, byFqName, bySimpleName, visiting)
            } else {
                raw.substringAfterLast('.') in CLOSEABLE_TYPES
            }
        }
    }

    private fun isFlowLike(type: KotlinTypeRef): Boolean = type.name.substringAfterLast('.') in FLOW_LIKE_TYPES

    private fun isSupported(type: KotlinTypeRef): Boolean =
        !type.isStarProjection &&
            (!type.isFunctionType || type.isTypedFunctionType) &&
            type.typeArguments.all { isSupported(it) }

    private companion object {
        val CLOSEABLE_TYPES = setOf("AutoCloseable", "Closeable")
        val FLOW_LIKE_TYPES = setOf(
            "Flow", "StateFlow", "SharedFlow", "MutableStateFlow", "MutableSharedFlow", "Channel",
        )
        val UNSUPPORTED_FUNCTION_MODIFIERS = setOf("operator", "infix", "inline", "expect")
    }
}
