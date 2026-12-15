package com.fathy.kotlinswiftsupport.parser

import com.fathy.kotlinswiftsupport.model.IdentifiableKind
import com.fathy.kotlinswiftsupport.model.IdentifiableParseResult
import com.fathy.kotlinswiftsupport.model.IdentifiableType
import com.fathy.kotlinswiftsupport.model.IdentifiableValidationError
import com.fathy.kotlinswiftsupport.model.KotlinTypeRef
import com.fathy.kotlinswiftsupport.model.Visibility

/**
 * Scans Kotlin sources for types annotated with `@Identifiable` (or a configured annotation name),
 * validates that every annotated type is exportable to Swift and has an eligible public,
 * non-nullable, Swift-`Hashable` `id` property, and returns both valid types and compile errors.
 */
internal class IdentifiableParser {

    fun parseSources(
        sources: List<ScannedSource>,
        annotationName: String = "Identifiable",
        exclude: Set<String> = emptySet(),
        hiddenSealedNames: Set<String> = emptySet(),
        requireResolvedSupertypes: Boolean = true,
    ): IdentifiableParseResult {
        val allDecls = mutableListOf<ScannedTypeDecl>()
        for (source in sources) {
            val tokens = KotlinLexer(source.content).tokenize()
            allDecls += KotlinDeclarationScanner(tokens, source.path).parseFile()
        }

        val byFqName = allDecls.associateBy { it.fqName }
        val bySimpleName = allDecls.groupBy { it.simpleName }
        val interfaceNames = buildSet {
            for (decl in allDecls) {
                if (decl.isInterface) {
                    add(decl.simpleName)
                    add(decl.relativeQualifiedName)
                    add(decl.fqName)
                    add((decl.enclosingNames + decl.simpleName).joinToString(""))
                }
            }
        }

        val validTypes = mutableListOf<IdentifiableType>()
        val errors = mutableListOf<IdentifiableValidationError>()

        for (decl in allDecls) {
            if (!decl.hasAnnotation(annotationName)) continue
            if (decl.simpleName in exclude || decl.relativeQualifiedName in exclude || decl.fqName in exclude) {
                continue
            }

            val validationError = validateDeclarationKind(decl, hiddenSealedNames)
            if (validationError != null) {
                errors += IdentifiableValidationError(
                    sourcePath = decl.sourcePath,
                    line = decl.line,
                    typeName = decl.relativeQualifiedName,
                    reason = validationError,
                )
                continue
            }

            val idLookup = resolveIdProperty(decl, byFqName, bySimpleName)
            when (idLookup) {
                is IdLookupResult.Missing -> {
                    val reason = if (decl.hasNonPropertyIdParam) {
                        "constructor parameter 'id' is not a property; declare it as 'val id' or 'var id'"
                    } else if (idLookup.unresolvedSupertypes.isNotEmpty()) {
                        "missing public 'id' property (supertype ${idLookup.unresolvedSupertypes.joinToString(", ") { "'$it'" }} not found in scanned sources)"
                    } else {
                        "missing public 'id' property"
                    }
                    errors += IdentifiableValidationError(
                        sourcePath = decl.sourcePath,
                        line = decl.line,
                        typeName = decl.relativeQualifiedName,
                        reason = reason,
                    )
                }

                is IdLookupResult.DeferredToExternalSupertype -> {
                    if (requireResolvedSupertypes) {
                        errors += IdentifiableValidationError(
                            sourcePath = decl.sourcePath,
                            line = decl.line,
                            typeName = decl.relativeQualifiedName,
                            reason = "missing public 'id' property (supertype ${idLookup.unresolvedSupertypes.joinToString(", ") { "'$it'" }} not found in sourceModules)",
                        )
                    } else {
                        validTypes += toIdentifiableType(decl, idPropertyType = null)
                    }
                }

                is IdLookupResult.Found -> {
                    val prop = idLookup.property
                    val propError = validateIdProperty(
                        decl = decl,
                        prop = prop,
                        interfaceNames = interfaceNames,
                        hiddenSealedNames = hiddenSealedNames,
                    )
                    if (propError != null) {
                        errors += IdentifiableValidationError(
                            sourcePath = decl.sourcePath,
                            line = decl.line,
                            typeName = decl.relativeQualifiedName,
                            reason = propError,
                        )
                    } else {
                        validTypes += toIdentifiableType(decl, idPropertyType = prop.type)
                    }
                }
            }
        }

        return IdentifiableParseResult(
            validTypes = validTypes.sortedBy { it.fqName },
            errors = errors,
        )
    }

    private fun validateDeclarationKind(decl: ScannedTypeDecl, hiddenSealedNames: Set<String>): String? = when {
        decl.visibility != Visibility.PUBLIC ->
            "type must be public to conform to Swift Identifiable (found: ${decl.visibility.name.lowercase()})"
        decl.isCompanion ->
            "companion objects cannot conform to Swift Identifiable"
        decl.isAnnotation ->
            "annotation classes cannot conform to Swift Identifiable"
        decl.isValueOrInline ->
            "value/inline classes are not exported as Objective-C classes and cannot conform to Swift Identifiable"
        decl.isInterface && !decl.isSealed ->
            "Kotlin interfaces bridge as Swift protocols and cannot conform to Swift Identifiable; annotate concrete classes or a @SwiftEnumRepresentable sealed interface instead"
        decl.isInterface && decl.isSealed &&
            decl.fqName !in hiddenSealedNames &&
            decl.relativeQualifiedName !in hiddenSealedNames &&
            decl.simpleName !in hiddenSealedNames ->
            "sealed interfaces require @SwiftEnumRepresentable to conform to Swift Identifiable"
        else -> null
    }

    private sealed interface IdLookupResult {
        data class Found(val property: ScannedProperty) : IdLookupResult
        data class DeferredToExternalSupertype(val unresolvedSupertypes: List<String>) : IdLookupResult
        data class Missing(val unresolvedSupertypes: List<String>) : IdLookupResult
    }

    private fun resolveIdProperty(
        decl: ScannedTypeDecl,
        byFqName: Map<String, ScannedTypeDecl>,
        bySimpleName: Map<String, List<ScannedTypeDecl>>,
    ): IdLookupResult {
        val direct = decl.properties.firstOrNull { it.name == "id" }
        if (direct != null) {
            // If `override val id = ...` omits its type, inherit the type from the supertype's `id`.
            if (direct.type == null && direct.isOverride) {
                val inherited = findInheritedId(decl, byFqName, bySimpleName)
                if (inherited is IdLookupResult.Found && inherited.property.type != null) {
                    return IdLookupResult.Found(direct.copy(type = inherited.property.type))
                }
            }
            return IdLookupResult.Found(direct)
        }
        return findInheritedId(decl, byFqName, bySimpleName)
    }

    private fun findInheritedId(
        start: ScannedTypeDecl,
        byFqName: Map<String, ScannedTypeDecl>,
        bySimpleName: Map<String, List<ScannedTypeDecl>>,
    ): IdLookupResult {
        val visited = mutableSetOf(start.fqName)
        val queue = ArrayDeque<Pair<ScannedTypeDecl, String>>()
        for (st in start.supertypeNames) {
            queue.addLast(start to st)
        }
        val unresolved = mutableListOf<String>()

        while (queue.isNotEmpty()) {
            val (owner, rawSuper) = queue.removeFirst()
            val resolved = resolveScannedType(owner, rawSuper, byFqName, bySimpleName)
            if (resolved == null) {
                if (rawSuper !in IGNORED_STDLIB_SUPERTYPES) {
                    unresolved += rawSuper
                }
                continue
            }
            if (!visited.add(resolved.fqName)) continue

            val prop = resolved.properties.firstOrNull { it.name == "id" }
            if (prop != null) {
                if (prop.type == null && prop.isOverride) {
                    for (st in resolved.supertypeNames) queue.addLast(resolved to st)
                } else {
                    return IdLookupResult.Found(prop)
                }
            } else {
                for (st in resolved.supertypeNames) {
                    queue.addLast(resolved to st)
                }
            }
        }

        return if (unresolved.isNotEmpty()) {
            IdLookupResult.DeferredToExternalSupertype(unresolved)
        } else {
            IdLookupResult.Missing(emptyList())
        }
    }

    private fun validateIdProperty(
        decl: ScannedTypeDecl,
        prop: ScannedProperty,
        interfaceNames: Set<String>,
        hiddenSealedNames: Set<String>,
    ): String? {
        if (prop.visibility != Visibility.PUBLIC) {
            return "property 'id' must be public (found: ${prop.visibility.name.lowercase()})"
        }
        if (prop.isNullLiteral) {
            return "property 'id' must be non-nullable"
        }
        val typeRef = prop.type
            ?: return "property 'id' must declare an explicit type (e.g. 'val id: Long' or 'val id: String')"

        return validateIdType(
            typeRef = typeRef,
            ownerTypeParams = decl.typeParameters.toSet(),
            interfaceNames = interfaceNames,
            hiddenSealedNames = hiddenSealedNames,
            isTopLevel = true,
        )
    }

    private fun validateIdType(
        typeRef: KotlinTypeRef,
        ownerTypeParams: Set<String>,
        interfaceNames: Set<String>,
        hiddenSealedNames: Set<String>,
        isTopLevel: Boolean,
    ): String? {
        if (isTopLevel && typeRef.isNullable) {
            return "property 'id' must be non-nullable (found: '${renderType(typeRef)}')"
        }
        if (typeRef.isStarProjection) {
            return "property 'id' cannot use star projection '*' (not Swift Hashable)"
        }

        val baseName = typeRef.name
        val simpleName = baseName.substringAfterLast('.')

        if (baseName in ownerTypeParams) {
            return "property 'id' cannot use generic type parameter '$baseName' (Swift Identifiable requires ID: Hashable)"
        }

        if (simpleName in DISALLOWED_ID_TYPES) {
            return "property 'id' type '${renderType(typeRef)}' does not conform to Swift Hashable"
        }

        if (simpleName in COLLECTION_LIST_OR_SET) {
            val elem = typeRef.typeArguments.firstOrNull()
                ?: return "property 'id' type '${renderType(typeRef)}' requires a Hashable element type"
            return validateIdType(elem, ownerTypeParams, interfaceNames, hiddenSealedNames, isTopLevel = false)
        }

        if (simpleName in COLLECTION_MAP) {
            val key = typeRef.typeArguments.getOrNull(0)
                ?: return "property 'id' type '${renderType(typeRef)}' requires Hashable key and value types"
            val value = typeRef.typeArguments.getOrNull(1)
                ?: return "property 'id' type '${renderType(typeRef)}' requires Hashable key and value types"
            validateIdType(key, ownerTypeParams, interfaceNames, hiddenSealedNames, isTopLevel = false)?.let { return it }
            return validateIdType(value, ownerTypeParams, interfaceNames, hiddenSealedNames, isTopLevel = false)
        }

        val isHiddenSealed = baseName in hiddenSealedNames || simpleName in hiddenSealedNames
        if (isHiddenSealed) {
            for (arg in typeRef.typeArguments) {
                validateIdType(arg, ownerTypeParams, interfaceNames, hiddenSealedNames, isTopLevel = false)?.let { return it }
            }
            return null
        }

        val exportedName = baseName.replace(".", "")
        val isInterface = baseName in interfaceNames ||
            simpleName in interfaceNames ||
            exportedName in interfaceNames
        if (isInterface) {
            return "property 'id' type '${renderType(typeRef)}' is a Kotlin interface, which bridges as a Swift protocol existential and does not conform to Hashable"
        }

        return null
    }

    private fun toIdentifiableType(
        decl: ScannedTypeDecl,
        idPropertyType: KotlinTypeRef?,
    ): IdentifiableType {
        val kind = when {
            decl.isSealed && decl.isInterface -> IdentifiableKind.SEALED_INTERFACE
            decl.isSealed -> IdentifiableKind.SEALED_CLASS
            decl.isEnum -> IdentifiableKind.ENUM_CLASS
            decl.isObject -> IdentifiableKind.OBJECT
            else -> IdentifiableKind.CLASS
        }
        return IdentifiableType(
            simpleName = decl.simpleName,
            packageName = decl.packageName,
            enclosingNames = decl.enclosingNames,
            kind = kind,
            idPropertyType = idPropertyType,
            enclosingAreNonGenericClasses = decl.enclosingAreNonGenericClasses,
            typeParameters = decl.typeParameters,
            sourcePath = decl.sourcePath,
            line = decl.line,
        )
    }

    private fun renderType(typeRef: KotlinTypeRef): String {
        if (typeRef.isStarProjection) return "*"
        val args = if (typeRef.typeArguments.isNotEmpty()) {
            typeRef.typeArguments.joinToString(", ", prefix = "<", postfix = ">") { renderType(it) }
        } else {
            ""
        }
        val q = if (typeRef.isNullable) "?" else ""
        return "${typeRef.name}$args$q"
    }

    private companion object {
        val IGNORED_STDLIB_SUPERTYPES = setOf("Any", "kotlin.Any", "Comparable", "Serializable")
        val COLLECTION_LIST_OR_SET = setOf("List", "MutableList", "Set", "MutableSet")
        val COLLECTION_MAP = setOf("Map", "MutableMap")
        val DISALLOWED_ID_TYPES = setOf(
            "Any",
            "Unit",
            "Nothing",
            "Function",
            "Flow",
            "StateFlow",
            "SharedFlow",
            "MutableStateFlow",
            "MutableSharedFlow",
            "Array",
            "ByteArray",
            "ShortArray",
            "IntArray",
            "LongArray",
            "FloatArray",
            "DoubleArray",
            "BooleanArray",
            "CharArray",
            "UByteArray",
            "UShortArray",
            "UIntArray",
            "ULongArray",
        )
    }
}
