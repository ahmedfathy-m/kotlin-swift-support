package com.fathy.kotlinswiftsupport.parser

import com.fathy.kotlinswiftsupport.model.InterfaceDefaultFunction
import com.fathy.kotlinswiftsupport.model.InterfaceDefaultProperty
import com.fathy.kotlinswiftsupport.model.InterfaceDefaultsDecl
import com.fathy.kotlinswiftsupport.model.InterfaceDefaultsScanResult
import com.fathy.kotlinswiftsupport.model.KotlinTypeRef
import com.fathy.kotlinswiftsupport.model.Visibility

/**
 * Finds public non-generic, non-sealed Kotlin `interface`s that declare (or inherit from scanned
 * superinterfaces) at least one default method or default property accessor and whose full public API
 * can be mirrored cleanly in Swift (Option A: Swift mirror protocol).
 *
 * Interfaces with unsupported shapes (external/generic superinterfaces, `suspend` / `Flow` / generic /
 * `vararg` / inferred-return members, or `NSObject`-colliding member names) are skipped cleanly.
 */
internal class InterfaceDefaultsParser {

    fun parseSources(
        sources: List<ScannedSource>,
        exclude: Set<String> = emptySet(),
        eitherTypeNames: Set<String> = emptySet(),
    ): InterfaceDefaultsScanResult {
        val allDecls = sources.flatMap { source ->
            KotlinDeclarationScanner(KotlinLexer(source.content).tokenize(), source.path).parseFile()
        }
        val byFqName = allDecls.associateBy { it.fqName }
        val bySimpleName = allDecls.groupBy { it.simpleName }
        val knownTypeFqNames = allDecls.map { it.fqName }.toSet()
        val knownTypesBySimpleName = allDecls.groupBy({ it.simpleName }, { it.fqName })

        val eitherSimpleNames = eitherTypeNames.map { it.substringAfterLast('.') }.toSet()

        fun isUnsupportedType(type: KotlinTypeRef): Boolean {
            if (type.isStarProjection) return true
            if (type.isFunctionType && !type.isTypedFunctionType) return true
            if (type.isTypedFunctionType) {
                return type.functionParamTypes.any(::isUnsupportedType) ||
                    (type.functionReturnType?.let(::isUnsupportedType) == true)
            }
            val simple = type.name.substringAfterLast('.')
            if (simple in FLOW_LIKE_TYPES || simple == "Result" || type.name in eitherTypeNames || simple in eitherSimpleNames) {
                return true
            }
            // Reject generic user types other than bridged Kotlin collections.
            if (type.typeArguments.isNotEmpty() && simple !in COLLECTION_TYPES) {
                return true
            }
            return type.typeArguments.any(::isUnsupportedType)
        }

        fun isBridgeableOwnShape(decl: ScannedTypeDecl): Boolean {
            if (!decl.isInterface || decl.isSealed || decl.isAnnotation || decl.visibility != Visibility.PUBLIC) return false
            if ("expect" in decl.modifiers || decl.typeParameters.isNotEmpty()) return false
            if (decl.enclosingAreNonGenericClasses.any { !it }) return false
            return true
        }

        fun hasSupportedPublicMembers(decl: ScannedTypeDecl): Boolean {
            for (prop in decl.properties) {
                if (prop.visibility != Visibility.PUBLIC) continue
                val propType = prop.type ?: return false
                if (prop.name in UNSUPPORTED_PROPERTY_NAMES) return false
                if (isUnsupportedType(propType)) return false
            }
            for (fn in decl.functions) {
                if (fn.visibility != Visibility.PUBLIC) continue
                if (fn.isGeneric || fn.hasVararg || fn.hasInferredReturnType) return false
                if (fn.modifiers.any { it in UNSUPPORTED_FUNCTION_MODIFIERS }) return false
                if (fn.name in UNSUPPORTED_FUNCTION_NAMES) return false
                if (fn.annotations.any { it.substringAfterLast('.') == "Throws" }) return false
                if (fn.params.any { isUnsupportedType(it.type) }) return false
                if (fn.returnType != null && isUnsupportedType(fn.returnType)) return false
            }
            return true
        }

        // Collect all scanned superinterfaces transitively; returns null if any superinterface is unresolved/unsupported.
        fun collectAncestors(decl: ScannedTypeDecl, visiting: MutableSet<String>): List<ScannedTypeDecl>? {
            val result = mutableListOf<ScannedTypeDecl>()
            for (superRef in decl.supertypes) {
                if (superRef.typeArguments.isNotEmpty()) return null
                val resolved = resolveScannedType(decl, superRef.name, byFqName, bySimpleName) ?: return null
                if (!isBridgeableOwnShape(resolved) || !hasSupportedPublicMembers(resolved)) return null
                if (!visiting.add(resolved.fqName)) continue
                result += resolved
                val transitive = collectAncestors(resolved, visiting) ?: return null
                result += transitive
            }
            return result
        }

        fun hasAnyDefault(decl: ScannedTypeDecl): Boolean =
            decl.functions.any { it.visibility == Visibility.PUBLIC && it.hasBody } ||
                decl.properties.any {
                    it.visibility == Visibility.PUBLIC &&
                        if (it.isMutable) it.hasDefaultGetter && it.hasDefaultSetter else it.hasDefaultGetter
                }

        // First pass: determine which interfaces qualify to be mirrored.
        val eligibleByFq = linkedMapOf<String, ScannedTypeDecl>()
        val ancestorsByFq = mutableMapOf<String, List<ScannedTypeDecl>>()

        for (decl in allDecls) {
            if (!isBridgeableOwnShape(decl)) continue
            if (decl.simpleName in exclude || decl.relativeQualifiedName in exclude || decl.fqName in exclude) continue
            if (!hasSupportedPublicMembers(decl)) continue
            val ancestors = collectAncestors(decl, mutableSetOf(decl.fqName)) ?: continue
            val allInHierarchy = listOf(decl) + ancestors
            if (allInHierarchy.none(::hasAnyDefault)) continue
            eligibleByFq[decl.fqName] = decl
            ancestorsByFq[decl.fqName] = ancestors
        }

        if (eligibleByFq.isEmpty()) {
            return InterfaceDefaultsScanResult(
                interfaces = emptyList(),
                knownTypeFqNames = knownTypeFqNames,
                knownTypesBySimpleName = knownTypesBySimpleName,
            )
        }

        val eligibleFqNames = eligibleByFq.keys

        // Second pass: assemble flattened + mirrored-superinterface member lists.
        val results = mutableListOf<InterfaceDefaultsDecl>()
        for ((fq, decl) in eligibleByFq) {
            val directMirroredSupers = decl.supertypes.mapNotNull { ref ->
                resolveScannedType(decl, ref.name, byFqName, bySimpleName)?.fqName?.takeIf { it in eligibleFqNames }
            }.distinct()

            val mirroredAncestorFqs = ancestorsByFq.getValue(fq)
                .map { it.fqName }
                .filter { it in eligibleFqNames }
                .toSet()

            // Properties declared on mirrored ancestors (already part of Swift super-protocols).
            val mirroredAncestorPropNames = mutableSetOf<String>()
            val mirroredAncestorPropDefaults = mutableSetOf<String>()
            val mirroredAncestorFnKeys = mutableSetOf<Pair<String, Int>>()
            val mirroredAncestorFnDefaults = mutableSetOf<Pair<String, Int>>()

            for (anc in ancestorsByFq.getValue(fq)) {
                if (anc.fqName !in mirroredAncestorFqs) continue
                // A mirrored ancestor already declares its own members plus any flattened non-mirrored supertypes.
                val coveredByMirroredAnc = listOf(anc) + ancestorsByFq[anc.fqName].orEmpty()
                for (covered in coveredByMirroredAnc) {
                    for (p in covered.properties.filter { it.visibility == Visibility.PUBLIC }) {
                        mirroredAncestorPropNames += p.name
                        if (if (p.isMutable) p.hasDefaultGetter && p.hasDefaultSetter else p.hasDefaultGetter) {
                            mirroredAncestorPropDefaults += p.name
                        }
                    }
                    for (f in covered.functions.filter { it.visibility == Visibility.PUBLIC }) {
                        val key = f.name to f.params.size
                        mirroredAncestorFnKeys += key
                        if (f.hasBody) mirroredAncestorFnDefaults += key
                    }
                }
            }

            // Build complete property list (own declarations override ancestors).
            val propsByName = linkedMapOf<String, InterfaceDefaultProperty>()
            for (p in decl.properties.filter { it.visibility == Visibility.PUBLIC }) {
                val hasComplete = if (p.isMutable) p.hasDefaultGetter && p.hasDefaultSetter else p.hasDefaultGetter
                propsByName[p.name] = InterfaceDefaultProperty(
                    name = p.name,
                    type = p.type!!,
                    isMutable = p.isMutable && !p.hasRestrictedSetter,
                    hasDefaultGetter = p.hasDefaultGetter,
                    hasDefaultSetter = p.hasDefaultSetter,
                    declaringOwnerFqName = null,
                    inheritedFromMirroredSuper = p.name in mirroredAncestorPropNames,
                    emitDefaultOnSelf = hasComplete,
                )
            }
            for (anc in ancestorsByFq.getValue(fq)) {
                val fromMirrored = anc.fqName in mirroredAncestorFqs
                for (p in anc.properties.filter { it.visibility == Visibility.PUBLIC }) {
                    if (p.name in propsByName) continue
                    val hasComplete = if (p.isMutable) p.hasDefaultGetter && p.hasDefaultSetter else p.hasDefaultGetter
                    propsByName[p.name] = InterfaceDefaultProperty(
                        name = p.name,
                        type = p.type!!,
                        isMutable = p.isMutable && !p.hasRestrictedSetter,
                        hasDefaultGetter = p.hasDefaultGetter,
                        hasDefaultSetter = p.hasDefaultSetter,
                        declaringOwnerFqName = anc.fqName,
                        inheritedFromMirroredSuper = fromMirrored || p.name in mirroredAncestorPropNames,
                        emitDefaultOnSelf = hasComplete && !fromMirrored && p.name !in mirroredAncestorPropDefaults,
                    )
                }
            }

            // Build complete function list (own declarations override ancestors).
            val fnsByKey = linkedMapOf<Pair<String, List<String>>, InterfaceDefaultFunction>()
            fun fnKey(fn: ScannedFunction): Pair<String, List<String>> =
                fn.name to fn.params.map { it.type.name + if (it.type.isNullable) "?" else "" }

            for (fn in decl.functions.filter { it.visibility == Visibility.PUBLIC }) {
                val key = fnKey(fn)
                val arityKey = fn.name to fn.params.size
                fnsByKey[key] = InterfaceDefaultFunction(
                    name = fn.name,
                    params = fn.params,
                    returnType = fn.returnType?.takeUnless { it.name == "Unit" && !it.isNullable },
                    hasDefaultBody = fn.hasBody,
                    declaringOwnerFqName = null,
                    inheritedFromMirroredSuper = arityKey in mirroredAncestorFnKeys,
                    emitDefaultOnSelf = fn.hasBody,
                )
            }
            for (anc in ancestorsByFq.getValue(fq)) {
                val fromMirrored = anc.fqName in mirroredAncestorFqs
                for (fn in anc.functions.filter { it.visibility == Visibility.PUBLIC }) {
                    val key = fnKey(fn)
                    if (key in fnsByKey) continue
                    val arityKey = fn.name to fn.params.size
                    fnsByKey[key] = InterfaceDefaultFunction(
                        name = fn.name,
                        params = fn.params,
                        returnType = fn.returnType?.takeUnless { it.name == "Unit" && !it.isNullable },
                        hasDefaultBody = fn.hasBody,
                        declaringOwnerFqName = anc.fqName,
                        inheritedFromMirroredSuper = fromMirrored || arityKey in mirroredAncestorFnKeys,
                        emitDefaultOnSelf = fn.hasBody && !fromMirrored && arityKey !in mirroredAncestorFnDefaults,
                    )
                }
            }

            results += InterfaceDefaultsDecl(
                simpleName = decl.simpleName,
                packageName = decl.packageName,
                enclosingNames = decl.enclosingNames,
                sourcePath = decl.sourcePath,
                line = decl.line,
                mirroredSuperinterfaceFqNames = directMirroredSupers,
                properties = propsByName.values.toList(),
                functions = fnsByKey.values.toList(),
                imports = decl.imports,
                wildcardImports = decl.wildcardImports,
            )
        }

        // Order superinterfaces before subinterfaces (depth ascending, then FQ name).
        val byFqResult = results.associateBy { it.fqName }
        fun depth(fqName: String, seen: MutableSet<String> = mutableSetOf()): Int {
            if (!seen.add(fqName)) return 0
            val supers = byFqResult[fqName]?.mirroredSuperinterfaceFqNames.orEmpty()
            return if (supers.isEmpty()) 0 else 1 + supers.maxOf { depth(it, seen.toMutableSet()) }
        }
        val sorted = results.sortedWith(compareBy<InterfaceDefaultsDecl> { depth(it.fqName) }.thenBy { it.fqName })

        return InterfaceDefaultsScanResult(
            interfaces = sorted,
            knownTypeFqNames = knownTypeFqNames,
            knownTypesBySimpleName = knownTypesBySimpleName,
        )
    }

    private companion object {
        val COLLECTION_TYPES = setOf("List", "MutableList", "Set", "MutableSet", "Map", "MutableMap")
        val FLOW_LIKE_TYPES = setOf(
            "Flow", "StateFlow", "SharedFlow", "MutableStateFlow", "MutableSharedFlow", "Channel",
        )
        val UNSUPPORTED_FUNCTION_MODIFIERS = setOf("suspend", "operator", "infix", "inline", "expect")
        val UNSUPPORTED_FUNCTION_NAMES = setOf("equals", "hashCode", "toString")
        val UNSUPPORTED_PROPERTY_NAMES = setOf(
            "self", "retain", "release", "autorelease", "init", "copy", "mutableCopy", "dealloc",
            "zone", "retainCount", "isProxy", "hash", "superclass",
        )
    }
}
