package com.fathy.kotlinswiftsupport.parser

import com.fathy.kotlinswiftsupport.PlatformBitSize
import com.fathy.kotlinswiftsupport.model.BridgedValueClassSpec
import com.fathy.kotlinswiftsupport.model.KotlinTypeRef
import com.fathy.kotlinswiftsupport.model.SwiftStructDecl
import com.fathy.kotlinswiftsupport.model.SwiftStructField
import com.fathy.kotlinswiftsupport.model.SwiftStructScanResult
import com.fathy.kotlinswiftsupport.model.SwiftStructValidationError
import com.fathy.kotlinswiftsupport.model.Visibility
import com.fathy.kotlinswiftsupport.swift.FoundationBridge
import com.fathy.kotlinswiftsupport.swift.FoundationConfig
import com.fathy.kotlinswiftsupport.swift.KotlinObjCNaming

/**
 * Finds and validates Kotlin `data class`es annotated with `@SwiftStruct` (configurable).
 *
 * [parseSources] checks the declaration shape (both `generateSwift` modes); [validateFieldTypes]
 * checks, once the bridged enum / value class / struct maps are known, that every field maps to a
 * Swift value type that is `Hashable`, `Sendable`, and `Codable`.
 */
internal class SwiftStructParser {

    fun parseSources(
        sources: List<ScannedSource>,
        annotationName: String = "SwiftStruct",
        identifiableAnnotationName: String = "Identifiable",
        exclude: Set<String> = emptySet(),
    ): SwiftStructScanResult {
        val allDecls = sources.flatMap { source ->
            KotlinDeclarationScanner(KotlinLexer(source.content).tokenize(), source.path).parseFile()
        }
        val types = mutableListOf<SwiftStructDecl>()
        val errors = mutableListOf<SwiftStructValidationError>()

        for (decl in allDecls) {
            if (!decl.hasAnnotation(annotationName)) continue
            if (decl.simpleName in exclude || decl.relativeQualifiedName in exclude || decl.fqName in exclude) continue

            val ctorParams = decl.primaryConstructorParams
            val publicProps = decl.properties.filter { it.visibility == Visibility.PUBLIC }.associateBy { it.name }
            val reason = when {
                decl.isInterface || decl.isObject || decl.isEnum || decl.isAnnotation || decl.isValueOrInline || decl.isSealed ->
                    "must be a data class"
                !decl.isData -> "must be a data class (add the `data` modifier)"
                decl.visibility != Visibility.PUBLIC -> "type must be public (found: ${decl.visibility.name.lowercase()})"
                decl.typeParameters.isNotEmpty() -> "generic data classes are not supported"
                decl.enclosingAreNonGenericClasses.any { !it } -> "types nested in generic classes or interfaces are not supported"
                ctorParams == null || decl.primaryConstructorVisibility != Visibility.PUBLIC ->
                    "the primary constructor must be public"
                decl.primaryConstructorHasVararg -> "vararg constructor parameters are not supported"
                else -> ctorParams.firstOrNull { it.name !in publicProps }?.let {
                    "constructor parameter '${it.name}' must be a public `val` / `var` property"
                }
            }
            val codable = parseCodableArgument(decl.annotationArgumentsOf(annotationName))
            val finalReason = reason ?: codable.exceptionOrNull()?.message
            if (finalReason != null) {
                errors += SwiftStructValidationError(decl.sourcePath, decl.line, decl.relativeQualifiedName, finalReason)
                continue
            }

            types += SwiftStructDecl(
                simpleName = decl.simpleName,
                packageName = decl.packageName,
                enclosingNames = decl.enclosingNames,
                sourcePath = decl.sourcePath,
                line = decl.line,
                fields = ctorParams!!.map { SwiftStructField(it.name, it.type, it.rawDefaultExpr) },
                isIdentifiable = decl.hasAnnotation(identifiableAnnotationName) &&
                    ctorParams.any { it.name == "id" },
                isCodable = codable.getOrThrow(),
            )
        }
        return SwiftStructScanResult(types = types.sortedBy { it.fqName }, errors = errors)
    }

    /**
     * Reads `codable` from the annotation's raw arguments: `@SwiftStruct` / `@SwiftStruct()` → `false`,
     * `@SwiftStruct(codable = true)` or `@SwiftStruct(true)` → `true`. Anything but a `true` / `false`
     * literal is rejected (the plugin reads source, so constants can't be resolved).
     */
    private fun parseCodableArgument(raw: String?): Result<Boolean> {
        val args = raw?.trim().orEmpty()
        if (args.isEmpty()) return Result.success(false)
        val value = Regex("""^(?:codable\s*=\s*)?(\S+)$""").find(args)?.groupValues?.get(1)
        return when (value) {
            "true" -> Result.success(true)
            "false" -> Result.success(false)
            else -> Result.failure(IllegalArgumentException("`codable` must be the literal `true` or `false` (found: `$args`)"))
        }
    }

    /**
     * Every field must map to a Swift value type that is `Hashable`, `Sendable`, and `Codable`: Kotlin
     * primitives and `String`, Foundation-bridged types, bridged Kotlin enums and value classes, other
     * `@SwiftStruct` types (never directly recursive), and `List` / `Set` / `Map` / nullables of these.
     */
    fun validateFieldTypes(
        types: List<SwiftStructDecl>,
        kotlinEnumMap: Map<String, String>,
        valueClassMap: Map<String, BridgedValueClassSpec>,
        foundationConfig: FoundationConfig,
        bitSize: PlatformBitSize,
    ): List<SwiftStructValidationError> {
        val structsByName = buildMap {
            val simpleCounts = types.groupingBy { it.simpleName }.eachCount()
            for (t in types) {
                put(t.fqName, t)
                put(t.relativeQualifiedName, t)
                if (simpleCounts[t.simpleName] == 1) put(t.simpleName, t)
            }
        }

        fun lookup(map: Map<String, *>, type: KotlinTypeRef): Boolean =
            map.containsKey(type.name) || map.containsKey(type.name.substringAfterLast('.'))

        fun unsupported(type: KotlinTypeRef, visitingValueClasses: Set<String> = emptySet()): String? {
            if (type.isStarProjection) return "star projections are not supported"
            val simple = type.name.substringAfterLast('.')
            when (simple) {
                "List", "MutableList", "Set", "MutableSet", "Collection" -> {
                    val elem = type.typeArguments.firstOrNull() ?: return "'$simple' needs a type argument"
                    return unsupported(elem, visitingValueClasses)
                }
                "Map", "MutableMap" -> {
                    if (type.typeArguments.size != 2) return "'$simple' needs two type arguments"
                    return type.typeArguments.firstNotNullOfOrNull { unsupported(it, visitingValueClasses) }
                }
            }
            if (simple == "Char") return "'Char' has no Codable Swift mirror (use String)"
            if (KotlinObjCNaming.primitiveSpec(simple, bitSize) != null || simple == "String") return null
            if (FoundationBridge.specFor(type, foundationConfig) != null) return null
            if (lookup(kotlinEnumMap, type)) return null
            if (lookup(structsByName, type)) return null
            (valueClassMap[type.name] ?: valueClassMap[simple])?.let { spec ->
                if (spec.fqName in visitingValueClasses) return null
                return unsupported(spec.underlyingType, visitingValueClasses + spec.fqName)
                    ?.let { "value class '${spec.decl.simpleName}' wraps an unsupported type: $it" }
            }
            return "'${type.name}' is not a Swift value type (allowed: primitives, String, Foundation-bridged types, " +
                "bridged Kotlin enums and value classes, other @SwiftStruct types, and List / Set / Map of these)"
        }

        val errors = mutableListOf<SwiftStructValidationError>()
        for (t in types) {
            for (field in t.fields) {
                unsupported(field.type)?.let { reason ->
                    errors += SwiftStructValidationError(t.sourcePath, t.line, t.relativeQualifiedName, "field '${field.name}': $reason")
                }
                // A Codable struct can only synthesize Codable when nested structs are Codable too.
                if (t.isCodable) {
                    nestedStructs(field.type, structsByName).firstOrNull { !it.isCodable }?.let { nested ->
                        errors += SwiftStructValidationError(
                            t.sourcePath, t.line, t.relativeQualifiedName,
                            "field '${field.name}': '${nested.simpleName}' must also be @SwiftStruct(codable = true)",
                        )
                    }
                }
            }
            // Swift structs can't contain themselves outside a collection (infinite size).
            directStructCycle(t, structsByName)?.let { path ->
                errors += SwiftStructValidationError(
                    t.sourcePath, t.line, t.relativeQualifiedName,
                    "recursive non-collection fields ($path) would give the Swift struct infinite size; use a List instead",
                )
            }
        }
        return errors
    }

    private fun nestedStructs(type: KotlinTypeRef, structsByName: Map<String, SwiftStructDecl>): List<SwiftStructDecl> {
        if (type.isStarProjection) return emptyList()
        val self = structsByName[type.name] ?: structsByName[type.name.substringAfterLast('.')]
        return listOfNotNull(self) + type.typeArguments.flatMap { nestedStructs(it, structsByName) }
    }

    private fun directStructCycle(root: SwiftStructDecl, structsByName: Map<String, SwiftStructDecl>): String? {
        fun visit(current: SwiftStructDecl, path: List<String>): String? {
            for (field in current.fields) {
                val target = structsByName[field.type.name] ?: structsByName[field.type.name.substringAfterLast('.')] ?: continue
                val nextPath = path + "${current.simpleName}.${field.name}"
                if (target.fqName == root.fqName) return nextPath.joinToString(" -> ")
                if (nextPath.size > structsByName.size) continue
                visit(target, nextPath)?.let { return it }
            }
            return null
        }
        return visit(root, emptyList())
    }
}
