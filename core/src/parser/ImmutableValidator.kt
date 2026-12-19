package com.fathy.kotlinswiftsupport.parser

import com.fathy.kotlinswiftsupport.model.ImmutableKind
import com.fathy.kotlinswiftsupport.model.ImmutableParseResult
import com.fathy.kotlinswiftsupport.model.ImmutableType
import com.fathy.kotlinswiftsupport.model.ImmutableValidationError
import com.fathy.kotlinswiftsupport.model.KotlinTypeRef

/**
 * Validates that every `@Immutable`-annotated type (and every scanned type it references, transitively)
 * is deeply immutable, so it can honestly be marked `@unchecked Sendable` in Swift.
 *
 * A type is immutable when:
 * - it is final (or sealed, or an object/enum): an open/abstract class could gain mutable subclasses;
 * - none of its properties (any visibility, including inherited ones) is a `var`, `lateinit` or delegated
 *   to anything but `lazy`, and each declares its type;
 * - every property type is immutable: primitives, `String`, Foundation-bridged values (`Instant`,
 *   `Duration`, `Uuid`, kotlinx-datetime), read-only `List`/`Set`/`Map`/`Collection`, `Pair`/`Triple`,
 *   kotlinx immutable collections (with immutable type arguments), scanned types that are themselves
 *   immutable (sealed hierarchies: every subtype), or types listed in `assumeImmutable`.
 *
 * Arrays, `Mutable*` collections, function types, `Any`, Flows and other stateful types are rejected.
 * Generic type parameters are accepted inside a declaration and checked at each use site instead
 * (`LoadingState<Instant>` checks `Instant`).
 */
internal class ImmutableValidator {

    fun validate(
        sources: List<ScannedSource>,
        annotationName: String = "Immutable",
        assumeImmutable: Set<String> = emptySet(),
        exclude: Set<String> = emptySet(),
        requireResolvedTypes: Boolean = true,
    ): ImmutableParseResult {
        val allDecls = sources.flatMap { source ->
            KotlinDeclarationScanner(KotlinLexer(source.content).tokenize(), source.path).parseFile()
        }
        val checker = Checker(allDecls, assumeImmutable, requireResolvedTypes)

        val roots = allDecls.filter { decl ->
            !decl.isCompanion &&
                decl.hasAnnotation(annotationName) &&
                decl.simpleName !in exclude &&
                decl.relativeQualifiedName !in exclude &&
                decl.fqName !in exclude
        }

        val errors = mutableListOf<ImmutableValidationError>()
        for (root in roots) {
            val problem = checker.checkDecl(root) ?: continue
            errors += ImmutableValidationError(
                sourcePath = root.sourcePath,
                line = root.line,
                typeName = root.relativeQualifiedName,
                reason = problem,
            )
        }

        val rootNames = roots.map { it.fqName }.toSet()
        val verified = checker.verifiedDecls().map { decl ->
            ImmutableType(
                simpleName = decl.simpleName,
                packageName = decl.packageName,
                enclosingNames = decl.enclosingNames,
                enclosingAreNonGenericClasses = decl.enclosingAreNonGenericClasses,
                kind = kindOf(decl),
                visibility = decl.visibility,
                typeParameters = decl.typeParameters,
                isRoot = decl.fqName in rootNames,
                sealedParentFqName = checker.sealedParentOf(decl)?.fqName,
            )
        }.sortedBy { it.fqName }

        return ImmutableParseResult(
            verifiedTypes = verified,
            rootCount = roots.size,
            errors = errors,
        )
    }

    private fun kindOf(decl: ScannedTypeDecl): ImmutableKind = when {
        decl.isSealed && decl.isInterface -> ImmutableKind.SEALED_INTERFACE
        decl.isSealed -> ImmutableKind.SEALED_CLASS
        decl.isInterface -> ImmutableKind.INTERFACE
        decl.isEnum -> ImmutableKind.ENUM_CLASS
        decl.isObject -> ImmutableKind.OBJECT
        else -> ImmutableKind.CLASS
    }

    private class Checker(
        private val allDecls: List<ScannedTypeDecl>,
        private val assumeImmutable: Set<String>,
        private val requireResolvedTypes: Boolean,
    ) {
        private val byFqName = allDecls.associateBy { it.fqName }
        private val bySimpleName = allDecls.groupBy { it.simpleName }

        /** Sealed parent fqName -> its direct subtypes. */
        private val sealedSubtypes: Map<String, List<ScannedTypeDecl>>
        private val sealedParents = mutableMapOf<String, ScannedTypeDecl>()

        /** Declaration fqName -> problem (null = immutable). Present once a declaration has been checked. */
        private val declVerdicts = linkedMapOf<String, String?>()
        private val stateVerdicts = mutableMapOf<String, String?>()
        private val inProgress = mutableSetOf<String>()

        init {
            val subtypes = mutableMapOf<String, MutableList<ScannedTypeDecl>>()
            for (decl in allDecls) {
                for (superName in decl.supertypeNames) {
                    val parent = resolve(decl, superName) ?: continue
                    if (parent.isSealed) {
                        subtypes.getOrPut(parent.fqName) { mutableListOf() } += decl
                        sealedParents[decl.fqName] = parent
                    }
                }
            }
            sealedSubtypes = subtypes
        }

        fun sealedParentOf(decl: ScannedTypeDecl): ScannedTypeDecl? = sealedParents[decl.fqName]

        fun verifiedDecls(): List<ScannedTypeDecl> =
            declVerdicts.filterValues { it == null }.keys.mapNotNull { byFqName[it] }

        /** Is [decl], used as a value type, deeply immutable? Returns the reason it isn't, or null. */
        fun checkDecl(decl: ScannedTypeDecl): String? {
            if (decl.fqName in declVerdicts) return declVerdicts.getValue(decl.fqName)
            // A cycle (`Node(val children: List<Node>)`) is immutable unless something else on it isn't.
            if (!inProgress.add(decl.fqName)) return null
            val problem = computeDeclProblem(decl)
            inProgress.remove(decl.fqName)
            declVerdicts[decl.fqName] = problem
            return problem
        }

        private fun computeDeclProblem(decl: ScannedTypeDecl): String? {
            when {
                decl.isAnnotation -> return "annotation classes aren't values"
                decl.isInterface && !decl.isSealed ->
                    return "'${decl.relativeQualifiedName}' is a non-sealed interface, so its implementations can't be " +
                        "verified (make it sealed, or list it in immutable.assumeImmutable)"
                !decl.isInterface && !decl.isObject && !decl.isEnum && !decl.isSealed && decl.isOpenOrAbstract ->
                    return "'${decl.relativeQualifiedName}' is open/abstract, so subclasses could add mutable state " +
                        "(make it final or sealed)"
            }

            checkState(decl)?.let { return it }

            if (decl.isSealed) {
                for (subtype in sealedSubtypes[decl.fqName].orEmpty()) {
                    checkDecl(subtype)?.let { return "sealed subtype ${describe(subtype)} → $it" }
                }
            }
            return null
        }

        /** Checks [decl]'s own and inherited stored state (properties), regardless of its own openness. */
        private fun checkState(decl: ScannedTypeDecl): String? {
            if (decl.fqName in stateVerdicts) return stateVerdicts.getValue(decl.fqName)
            stateVerdicts[decl.fqName] = null // cycle guard
            val problem = computeStateProblem(decl)
            stateVerdicts[decl.fqName] = problem
            return problem
        }

        private fun computeStateProblem(decl: ScannedTypeDecl): String? {
            val typeParams = decl.typeParameters.toSet()
            for (prop in decl.properties) {
                propertyProblem(decl, prop, typeParams)?.let { return it }
            }
            for (superName in decl.supertypeNames) {
                val superDecl = resolve(decl, superName)
                if (superDecl == null) {
                    val isClass = superName in decl.supertypesWithConstructorCall
                    if (isClass && superName !in IGNORED_SUPERCLASSES && !isTrusted(decl, superName) && requireResolvedTypes) {
                        return "superclass '$superName' isn't in the scanned sources, so its state can't be verified " +
                            "(add its module to sourceModules, or list it in immutable.assumeImmutable)"
                    }
                    continue
                }
                if (superDecl.isInterface) {
                    // Interface properties have no storage; only an abstract `var` forces a mutable override.
                    superDecl.properties.firstOrNull { it.isMutable }?.let {
                        return "interface ${describe(superDecl)} declares 'var ${it.name}'"
                    }
                    continue
                }
                checkState(superDecl)?.let { return "superclass ${describe(superDecl)} → $it" }
            }
            return null
        }

        private fun propertyProblem(owner: ScannedTypeDecl, prop: ScannedProperty, typeParams: Set<String>): String? {
            if (prop.isMutable) {
                val kind = if (prop.isLateinit) "a 'lateinit var'" else "a 'var'"
                return "property '${prop.name}' is $kind (make it 'val')"
            }
            if (prop.delegate != null && prop.delegate != "lazy") {
                return "property '${prop.name}' is delegated to '${prop.delegate}', which can't be verified immutable"
            }
            val type = prop.type
                ?: return "property '${prop.name}' must declare its type explicitly to be verified immutable"
            return typeProblem(owner, type, typeParams)?.let { "property '${prop.name}': $it" }
        }

        private fun typeProblem(owner: ScannedTypeDecl, type: KotlinTypeRef, typeParams: Set<String>): String? {
            if (type.isStarProjection) return "star projection '*' can't be verified immutable"
            val name = type.name
            val simple = name.substringAfterLast('.')

            if (name in typeParams) return null
            if (name == "Function") return "function types can capture mutable state"
            MUTABLE_TYPES[simple]?.let { reason -> return "'${render(type)}' $reason" }

            val scanned = resolve(owner, name)
            if (scanned != null) {
                checkDecl(scanned)?.let { return "${describe(scanned)} → $it" }
                return argumentsProblem(owner, type, typeParams)
            }

            if (simple in IMMUTABLE_VALUE_TYPES || simple in IMMUTABLE_CONTAINERS || isTrusted(owner, name)) {
                return argumentsProblem(owner, type, typeParams)
            }

            return if (requireResolvedTypes) {
                "type '${render(type)}' isn't in the scanned sources, so it can't be verified immutable " +
                    "(add its module to sourceModules, or list it in immutable.assumeImmutable)"
            } else {
                // Validation-only module: the iOS module re-checks with every source module scanned.
                argumentsProblem(owner, type, typeParams)
            }
        }

        private fun argumentsProblem(owner: ScannedTypeDecl, type: KotlinTypeRef, typeParams: Set<String>): String? =
            type.typeArguments.firstNotNullOfOrNull { typeProblem(owner, it, typeParams) }

        private fun isTrusted(owner: ScannedTypeDecl, name: String): Boolean {
            if (name in assumeImmutable || name.substringAfterLast('.') in assumeImmutable) return true
            val imported = owner.imports[name] ?: return false
            return imported in assumeImmutable
        }

        private fun resolve(owner: ScannedTypeDecl, name: String): ScannedTypeDecl? {
            // Only trust a simple-name fallback match when nothing imports that name from elsewhere.
            val imported = owner.imports[name.substringBefore('.')]
            if (imported != null && byFqName[imported] == null && '.' !in name) return null
            return resolveScannedType(owner, name, byFqName, bySimpleName)?.takeUnless { it.isCompanion }
        }

        private fun describe(decl: ScannedTypeDecl): String {
            val file = decl.sourcePath.substringAfterLast('/')
            val location = if (file.isNotEmpty() && decl.line > 0) " ($file:${decl.line})" else ""
            return "'${decl.relativeQualifiedName}'$location"
        }

        private fun render(type: KotlinTypeRef): String {
            if (type.isStarProjection) return "*"
            val args = if (type.typeArguments.isNotEmpty()) {
                type.typeArguments.joinToString(", ", prefix = "<", postfix = ">") { render(it) }
            } else {
                ""
            }
            return "${type.name}$args${if (type.isNullable) "?" else ""}"
        }
    }

    private companion object {
        val IGNORED_SUPERCLASSES = setOf("Any", "kotlin.Any")

        /** Value types that hold no mutable state. */
        val IMMUTABLE_VALUE_TYPES = setOf(
            "String", "Char", "Boolean", "Byte", "Short", "Int", "Long", "Float", "Double",
            "UByte", "UShort", "UInt", "ULong", "Unit", "Nothing",
            "IntRange", "LongRange", "CharRange", "UIntRange", "ULongRange", "Regex",
            // kotlin.time / kotlin.uuid
            "Instant", "Duration", "Uuid",
            // kotlinx-datetime
            "LocalDate", "LocalTime", "LocalDateTime", "TimeZone", "FixedOffsetTimeZone", "UtcOffset",
            "DatePeriod", "DateTimePeriod", "DateTimeUnit", "Month", "DayOfWeek",
        )

        /** Read-only containers: immutable when every type argument is. */
        val IMMUTABLE_CONTAINERS = setOf(
            "List", "Set", "Map", "Collection", "Pair", "Triple",
            "ImmutableList", "ImmutableSet", "ImmutableMap", "ImmutableCollection",
            "PersistentList", "PersistentSet", "PersistentMap", "PersistentCollection",
        )

        private const val ARRAY = "is a mutable array (use a read-only List, or a String for text payloads)"
        private const val MUTABLE_COLLECTION = "is a mutable collection (use a read-only List/Set/Map)"
        private const val STREAM = "is a stateful stream or async handle, not a value"
        private const val CELL = "is a mutable container"

        val MUTABLE_TYPES: Map<String, String> = buildMap {
            for (array in listOf(
                "Array", "ByteArray", "ShortArray", "IntArray", "LongArray", "FloatArray", "DoubleArray",
                "BooleanArray", "CharArray", "UByteArray", "UShortArray", "UIntArray", "ULongArray",
            )) {
                put(array, ARRAY)
            }
            for (collection in listOf(
                "MutableList", "MutableSet", "MutableMap", "MutableCollection", "MutableIterable",
                "ArrayList", "HashMap", "HashSet", "LinkedHashMap", "LinkedHashSet", "ArrayDeque",
            )) {
                put(collection, MUTABLE_COLLECTION)
            }
            for (stream in listOf(
                "Flow", "StateFlow", "SharedFlow", "MutableStateFlow", "MutableSharedFlow",
                "Channel", "SendChannel", "ReceiveChannel", "Job", "Deferred", "CompletableDeferred",
            )) {
                put(stream, STREAM)
            }
            for (cell in listOf(
                "StringBuilder", "MutableState", "AtomicInt", "AtomicLong", "AtomicBoolean", "AtomicReference",
                "AtomicArray", "AtomicIntArray", "AtomicLongArray",
            )) {
                put(cell, CELL)
            }
            put("Iterable", "may be backed by a mutable collection (use a read-only List/Set)")
            put("Iterator", "is a stateful cursor, not a value")
            put("Sequence", "is lazy and may be backed by mutable state (use a List)")
            put("Any", "can hold any (possibly mutable) object")
        }
    }
}
