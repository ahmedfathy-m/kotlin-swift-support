package com.fathy.kotlinswiftsupport.parser

import com.fathy.kotlinswiftsupport.model.KotlinTypeRef
import com.fathy.kotlinswiftsupport.model.ObservableFunction
import com.fathy.kotlinswiftsupport.model.ObservableProperty
import com.fathy.kotlinswiftsupport.model.ObservableScanResult
import com.fathy.kotlinswiftsupport.model.ObservableTypeDecl
import com.fathy.kotlinswiftsupport.model.ObservableValidationError
import com.fathy.kotlinswiftsupport.model.Visibility

/**
 * Finds and validates Kotlin classes annotated with `@Observable` (configurable) and collects the
 * public members their generated `@MainActor @Observable` Swift class forwards.
 *
 * Flow members (tracked `StateFlow`s, passed-through `SharedFlow` / `Flow`) come from
 * `FlowMemberParser`; this parser records constructors, plain properties, and functions.
 */
internal class ObservableParser {

    fun parseSources(
        sources: List<ScannedSource>,
        annotationName: String = "Observable",
        exclude: Set<String> = emptySet(),
    ): ObservableScanResult {
        val allDecls = sources.flatMap { source ->
            KotlinDeclarationScanner(KotlinLexer(source.content).tokenize(), source.path).parseFile()
        }
        val byFqName = allDecls.associateBy { it.fqName }
        val bySimpleName = allDecls.groupBy { it.simpleName }

        val types = mutableListOf<ObservableTypeDecl>()
        val errors = mutableListOf<ObservableValidationError>()

        for (decl in allDecls) {
            if (!decl.hasAnnotation(annotationName)) continue
            if (decl.simpleName in exclude || decl.relativeQualifiedName in exclude || decl.fqName in exclude) continue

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
                errors += ObservableValidationError(decl.sourcePath, decl.line, decl.relativeQualifiedName, reason)
                continue
            }

            val isAutoCloseable = isAutoCloseable(decl, byFqName, bySimpleName, mutableSetOf())

            val properties = decl.properties
                .filter { it.visibility == Visibility.PUBLIC && it.type != null }
                .filter { !isFlowLike(it.type!!) && isSupported(it.type) }
                .map { ObservableProperty(name = it.name, type = it.type!!, isSettable = it.isMutable && !it.hasRestrictedSetter) }

            val functions = decl.functions
                .asSequence()
                .filter { it.visibility == Visibility.PUBLIC }
                .filter { !it.isGeneric && !it.hasVararg && !it.hasInferredReturnType }
                .filter { fn -> fn.modifiers.none { it in UNSUPPORTED_FUNCTION_MODIFIERS } }
                .filter { fn -> fn.params.all { isSupported(it.type) } && (fn.returnType == null || isSupported(fn.returnType)) }
                // `close()` is owned by the Swift class's lifecycle (`deinit`).
                .filterNot { isAutoCloseable && it.name == "close" && it.params.isEmpty() }
                .map { fn ->
                    ObservableFunction(
                        name = fn.name,
                        params = fn.params,
                        returnType = fn.returnType?.takeUnless { it.name == "Unit" && !it.isNullable },
                        isSuspend = "suspend" in fn.modifiers,
                    )
                }
                .toList()

            val constructorParams = when {
                decl.primaryConstructorParams == null -> if (decl.hasSecondaryConstructors) null else emptyList()
                decl.primaryConstructorVisibility != Visibility.PUBLIC || decl.primaryConstructorHasVararg -> null
                decl.primaryConstructorParams.any { !isSupported(it.type) } -> null
                else -> decl.primaryConstructorParams
            }

            types += ObservableTypeDecl(
                simpleName = decl.simpleName,
                packageName = decl.packageName,
                enclosingNames = decl.enclosingNames,
                sourcePath = decl.sourcePath,
                line = decl.line,
                isAutoCloseable = isAutoCloseable,
                constructorParams = constructorParams,
                properties = properties,
                functions = functions,
            )
        }

        return ObservableScanResult(types = types.sortedBy { it.fqName }, errors = errors)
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
        !type.isStarProjection && type.name != "Function" && type.typeArguments.all { isSupported(it) }

    private companion object {
        val CLOSEABLE_TYPES = setOf("AutoCloseable", "Closeable")
        val FLOW_LIKE_TYPES = setOf(
            "Flow", "StateFlow", "SharedFlow", "MutableStateFlow", "MutableSharedFlow", "Channel",
        )
        val UNSUPPORTED_FUNCTION_MODIFIERS = setOf("operator", "infix", "inline", "expect")
    }
}
