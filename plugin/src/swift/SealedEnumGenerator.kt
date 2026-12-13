package com.fathy.kotlinswiftsupport.swift

import com.fathy.kotlinswiftsupport.PlatformBitSize
import com.fathy.kotlinswiftsupport.model.BridgedValueClassSpec
import com.fathy.kotlinswiftsupport.model.KDocIndex
import com.fathy.kotlinswiftsupport.model.KotlinConstructorParam
import com.fathy.kotlinswiftsupport.model.KotlinProperty
import com.fathy.kotlinswiftsupport.model.KotlinTypeRef
import com.fathy.kotlinswiftsupport.model.SealedHierarchy
import com.fathy.kotlinswiftsupport.model.SealedKind
import com.fathy.kotlinswiftsupport.model.SealedMemberFunction
import com.fathy.kotlinswiftsupport.model.SealedMemberOwner
import com.fathy.kotlinswiftsupport.model.SealedMemberProperty
import com.fathy.kotlinswiftsupport.model.SealedSubtype
import com.fathy.kotlinswiftsupport.model.SubtypeKind
import com.fathy.kotlinswiftsupport.model.Visibility
import com.fathy.kotlinswiftsupport.swift.DocCFormatter.appendDocComment

data class GeneratedSwiftFile(
    val fileName: String,
    val content: String,
)

class SealedEnumGenerator(
    private val objcPrefix: String = "IosApp",
    private val hideKotlinTypes: Boolean = true,
    enumSuffix: String = "",
    private val bitSize: PlatformBitSize = PlatformBitSize.BITS_64,
    private val refinePrimitives: Boolean = true,
    private val generateDefaultArgs: Boolean = false,
    private val foundationConfig: FoundationConfig = FoundationConfig.DEFAULT,
    private val foundationExcludes: Set<String> = emptySet(),
) {
    private val effectiveSuffix: String = when {
        enumSuffix.isNotEmpty() -> enumSuffix
        hideKotlinTypes -> ""
        else -> "Enum"
    }

    /**
     * Builds the map of Kotlin sealed type names (and subtype names) -> generated Swift enum names
     * when [hideKotlinTypes] is enabled.
     */
    fun buildHiddenSealedEnumMap(
        hierarchies: List<SealedHierarchy>,
        customTypeNames: Map<String, String> = emptyMap(),
    ): Map<String, String> {
        if (!hideKotlinTypes) return emptyMap()
        val map = mutableMapOf<String, String>()
        for (h in hierarchies) {
            val exportedParent = KotlinObjCNaming.exportedTypeName(h.enclosingNames, h.simpleName)
            val enumName = customTypeNames[h.fqName] ?: "$exportedParent$effectiveSuffix"
            map[h.simpleName] = enumName
            map[h.relativeQualifiedName] = enumName
            map[h.fqName] = enumName
            map[exportedParent] = enumName
            for (sub in h.subtypes) {
                val exportedSub = KotlinObjCNaming.exportedTypeName(sub.enclosingNames, sub.simpleName)
                map[sub.simpleName] = enumName
                map[sub.relativeQualifiedName] = enumName
                map[sub.fqName] = enumName
                map[exportedSub] = enumName
            }
        }
        return map
    }

    internal fun generate(
        hierarchies: List<SealedHierarchy>,
        interfaceNames: Set<String>,
        memberOwners: List<SealedMemberOwner> = emptyList(),
        apiNotes: ApiNotesBuilder? = null,
        hiddenKotlinEnumMap: Map<String, String> = emptyMap(),
        usedFoundationTypes: MutableSet<FoundationTypeKind>? = null,
        customTypeNames: Map<String, String> = emptyMap(),
        renamedTypeMap: Map<String, String> = emptyMap(),
        valueClassMap: Map<String, BridgedValueClassSpec> = emptyMap(),
        kdoc: KDocIndex = KDocIndex.EMPTY,
    ): List<GeneratedSwiftFile> {
        if (hierarchies.isEmpty() && memberOwners.isEmpty()) return emptyList()

        val hiddenEnumMap = buildHiddenSealedEnumMap(hierarchies, customTypeNames)
        val subtypeHiddenSwiftNames = buildSubtypeHiddenSwiftNames(hierarchies)

        if (apiNotes != null) {
            registerApiNotes(hierarchies, memberOwners, apiNotes)
        }

        val sections = hierarchies.map { hierarchy ->
            val parentExportedName = KotlinObjCNaming.exportedTypeName(
                hierarchy.enclosingNames,
                hierarchy.simpleName,
            )
            val customEnumName = customTypeNames[hierarchy.fqName]
            (customEnumName ?: parentExportedName) to renderHierarchyBody(
                hierarchy = hierarchy,
                parentExportedName = parentExportedName,
                customEnumName = customEnumName,
                interfaceNames = interfaceNames,
                hiddenEnumMap = hiddenEnumMap,
                hiddenKotlinEnumMap = hiddenKotlinEnumMap,
                usedFoundationTypes = usedFoundationTypes,
                renamedTypeMap = renamedTypeMap,
                valueClassMap = valueClassMap,
                kdoc = kdoc,
            )
        }

        val memberSections = memberOwners.map { owner ->
            val ownerName = renamedTypeMap[owner.fqName]
                ?: KotlinObjCNaming.exportedTypeName(owner.enclosingNames, owner.simpleName)
            val ownerFoundationConfig = if (isFoundationExcluded(owner.simpleName, owner.relativeQualifiedName, owner.fqName)) {
                FoundationConfig.DISABLED
            } else {
                foundationConfig
            }
            val defaultTranslator = SwiftDefaultValueTranslator(
                bitSize = bitSize,
                refinePrimitives = refinePrimitives,
                hiddenSealedEnumMap = hiddenEnumMap,
                hiddenKotlinEnumMap = hiddenKotlinEnumMap,
                hierarchies = hierarchies,
                foundationConfig = ownerFoundationConfig,
                renamedTypeMap = renamedTypeMap,
                valueClassMap = valueClassMap,
            )
            ownerName to renderMemberOwnerRefinements(
                owner = owner,
                ownerSwiftName = ownerName,
                interfaceNames = interfaceNames,
                hiddenEnumMap = hiddenEnumMap,
                hiddenKotlinEnumMap = hiddenKotlinEnumMap,
                subtypeHiddenSwiftNames = subtypeHiddenSwiftNames,
                defaultTranslator = defaultTranslator,
                ownerFoundationConfig = ownerFoundationConfig,
                usedFoundationTypes = usedFoundationTypes,
                renamedTypeMap = renamedTypeMap,
                valueClassMap = valueClassMap,
                kdoc = kdoc,
            )
        }

        val content = buildString {
            appendLine("// Generated by kotlin-swift-support. Do not edit manually.")
            if (refinePrimitives || foundationConfig.enabled) {
                appendLine("import Foundation")
            }

            for ((parentExportedName, body) in sections) {
                appendLine()
                appendLine("// MARK: - $parentExportedName")
                appendLine()
                append(body)
            }

            for ((ownerName, body) in memberSections) {
                appendLine()
                appendLine("// MARK: - $ownerName (Refinements)")
                appendLine()
                append(body)
            }
        }

        val fileName = if (hierarchies.isNotEmpty()) "SealedEnums.swift" else "KotlinMemberRefinements.swift"
        return listOf(GeneratedSwiftFile(fileName = fileName, content = content))
    }

    internal fun buildSubtypeHiddenSwiftNames(hierarchies: List<SealedHierarchy>): Map<String, String> {
        if (!hideKotlinTypes) return emptyMap()
        val map = mutableMapOf<String, String>()
        for (h in hierarchies) {
            for (sub in h.subtypes) {
                val flat = KotlinObjCNaming.exportedTypeName(sub.enclosingNames, sub.simpleName)
                val hidden = "__$flat"
                map[sub.simpleName] = hidden
                map[sub.relativeQualifiedName] = hidden
                map[sub.fqName] = hidden
                map[flat] = hidden
            }
        }
        return map
    }

    private fun registerApiNotes(
        hierarchies: List<SealedHierarchy>,
        memberOwners: List<SealedMemberOwner>,
        apiNotes: ApiNotesBuilder,
    ) {
        if (hideKotlinTypes) {
            for (h in hierarchies) {
                val parentFlat = KotlinObjCNaming.exportedTypeName(h.enclosingNames, h.simpleName)
                apiNotes.hideType(
                    objcName = "$objcPrefix$parentFlat",
                    swiftName = "__$parentFlat",
                    isProtocol = h.kind == SealedKind.INTERFACE,
                )
                for (sub in h.subtypes) {
                    val subFlat = KotlinObjCNaming.exportedTypeName(sub.enclosingNames, sub.simpleName)
                    apiNotes.hideType(
                        objcName = "$objcPrefix$subFlat",
                        swiftName = "__$subFlat",
                        isProtocol = sub.kind == SubtypeKind.SEALED_INTERFACE,
                    )
                }
            }
        }

        for (owner in memberOwners) {
            val ownerFlat = KotlinObjCNaming.exportedTypeName(owner.enclosingNames, owner.simpleName)
            val ownerObjc = "$objcPrefix$ownerFlat"
            for (prop in owner.properties) {
                val objcProp = KotlinObjCNaming.objcPropertyName(prop.name).removeSurrounding("`")
                apiNotes.hideProperty(
                    ownerObjcName = ownerObjc,
                    isProtocol = owner.isInterface,
                    objcPropName = objcProp,
                    swiftName = "__${prop.name}",
                )
            }
            for (fn in owner.functions) {
                val selector = objcSelector(fn)
                val swiftParams = fn.params.joinToString("") { "${it.name}:" }
                apiNotes.hideMethod(
                    ownerObjcName = ownerObjc,
                    isProtocol = owner.isInterface,
                    selector = selector,
                    swiftName = "__${fn.name}($swiftParams)",
                )
            }
        }
    }

    private fun isFoundationExcluded(simpleName: String, relativeQualifiedName: String, fqName: String): Boolean =
        simpleName in foundationExcludes ||
            relativeQualifiedName in foundationExcludes ||
            fqName in foundationExcludes

    private fun renderHierarchyBody(
        hierarchy: SealedHierarchy,
        parentExportedName: String,
        customEnumName: String?,
        interfaceNames: Set<String>,
        hiddenEnumMap: Map<String, String>,
        hiddenKotlinEnumMap: Map<String, String>,
        usedFoundationTypes: MutableSet<FoundationTypeKind>?,
        renamedTypeMap: Map<String, String>,
        valueClassMap: Map<String, BridgedValueClassSpec>,
        kdoc: KDocIndex,
    ): String = buildString {
        val hierarchyFoundationConfig = if (isFoundationExcluded(hierarchy.simpleName, hierarchy.relativeQualifiedName, hierarchy.fqName)) {
            FoundationConfig.DISABLED
        } else {
            foundationConfig
        }
        val enumName = customEnumName ?: "$parentExportedName$effectiveSuffix"
        val kotlinParentSwiftName = if (hideKotlinTypes) "__$parentExportedName" else parentExportedName
        val parentTypeParamNames = hierarchy.typeParameters.map { it.name }.toSet()
        val parentIsNonGenericClass = hierarchy.kind == SealedKind.CLASS && !hierarchy.isGeneric
        val genericClause = if (hierarchy.isGeneric) {
            "<${hierarchy.typeParameters.joinToString(", ") { it.name }}>"
        } else {
            ""
        }

        val subtypeFieldMap = hierarchy.subtypes.associateWith { subtype ->
            val typeSubstitutions = buildTypeParamSubstitutions(hierarchy, subtype)
            destructuredFields(
                hierarchy = hierarchy,
                subtype = subtype,
                typeSubstitutions = typeSubstitutions,
                parentTypeParamNames = parentTypeParamNames,
                interfaceNames = interfaceNames,
                hiddenEnumMap = hiddenEnumMap,
                hiddenKotlinEnumMap = hiddenKotlinEnumMap,
                hierarchyFoundationConfig = hierarchyFoundationConfig,
                usedFoundationTypes = usedFoundationTypes,
                renamedTypeMap = renamedTypeMap,
                valueClassMap = valueClassMap,
            )
        }

        val conformsToSealed = canConformToSealed(hierarchy)
        val concreteAssociatedTypesHashable = subtypeFieldMap.values.flatten().all { field ->
            isHashableSwiftType(field.swiftType, parentTypeParamNames)
        }

        val conformances = mutableListOf<String>()
        if (conformsToSealed) conformances += "Sealed"
        if (!hierarchy.isGeneric && concreteAssociatedTypesHashable) conformances += "Hashable"
        val conformanceClause = if (conformances.isEmpty()) "" else ": ${conformances.joinToString(", ")}"

        val sealedKotlinType = when {
            hierarchy.kind == SealedKind.INTERFACE -> "any $kotlinParentSwiftName"
            hierarchy.isGeneric -> {
                val erasedArgs = hierarchy.typeParameters.joinToString(", ") { "AnyObject" }
                "$kotlinParentSwiftName<$erasedArgs>"
            }
            else -> kotlinParentSwiftName
        }

        // 1. Enum declaration
        appendDocComment(kdoc.typeDoc(hierarchy.fqName), includeParams = false, includeReturns = false)
        appendLine("public enum $enumName$genericClause$conformanceClause {")
        for (subtype in hierarchy.subtypes) {
            val caseName = KotlinObjCNaming.toSwiftCaseName(subtype.simpleName)
            val fields = subtypeFieldMap.getValue(subtype)

            appendDocComment(kdoc.typeDoc(subtype.fqName), indent = "    ", includeParams = false, includeReturns = false)
            if (fields.isEmpty()) {
                appendLine("    case $caseName")
            } else {
                val associated = fields.joinToString(", ") { "${it.label}: ${it.swiftType}" }
                appendLine("    case $caseName($associated)")
            }
        }

        if (conformsToSealed) {
            if (hierarchy.subtypes.isNotEmpty()) appendLine()
            appendLine("    public var sealedValue: $sealedKotlinType {")
            if (hierarchy.subtypes.isEmpty()) {
                appendLine("        switch self {}")
            } else {
                appendLine("        switch self {")
                for (subtype in hierarchy.subtypes) {
                    val caseName = KotlinObjCNaming.toSwiftCaseName(subtype.simpleName)
                    val subtypeSwiftName = subtypeKotlinSwiftName(hierarchy, subtype, parentIsNonGenericClass)
                    val typeSubstitutions = buildTypeParamSubstitutions(hierarchy, subtype)
                    val fields = subtypeFieldMap.getValue(subtype)

                    // Objective-C generic classes are invariant in Swift: `__EitherLeft<L>` subclasses
                    // `__Either<L, KotlinNothing>`, which does not convert to the erased
                    // `__Either<AnyObject, AnyObject>`. Lightweight generics are erased at runtime, so
                    // re-typing the same reference is safe.
                    val subtypeParamNames = subtype.typeParameters.map { it.name }.toSet()
                    val needsErasedCast = hierarchy.kind == SealedKind.CLASS && hierarchy.isGeneric &&
                        subtype.supertypeTypeArguments.any { it.name !in subtypeParamNames }
                    fun erased(expr: String): String =
                        if (needsErasedCast) "unsafeBitCast($expr, to: $sealedKotlinType.self)" else expr

                    when (subtype.kind) {
                        SubtypeKind.OBJECT, SubtypeKind.DATA_OBJECT -> {
                            appendLine("        case .$caseName:")
                            appendLine("            return ${erased("$subtypeSwiftName.shared")}")
                        }
                        SubtypeKind.SEALED_CLASS, SubtypeKind.SEALED_INTERFACE -> {
                            appendLine("        case .$caseName(let value):")
                            val expr = if (hideKotlinTypes) "value.sealedValue" else "value"
                            appendLine("            return ${erased(expr)}")
                        }
                        SubtypeKind.CLASS, SubtypeKind.DATA_CLASS -> {
                            if (fields.isEmpty()) {
                                appendLine("        case .$caseName:")
                            } else {
                                val bindings = fields.joinToString(", ") { "let ${it.label}" }
                                appendLine("        case .$caseName($bindings):")
                            }
                            val ctorType = if (subtype.typeParameters.isNotEmpty()) {
                                val erasedArgs = subtype.typeParameters.joinToString(", ") { "AnyObject" }
                                "$subtypeSwiftName<$erasedArgs>"
                            } else {
                                subtypeSwiftName
                            }
                            val ctorArgs = subtype.constructorParams.joinToString(", ") { param ->
                                renderConstructorArg(
                                    param = param,
                                    typeSubstitutions = typeSubstitutions,
                                    subtypeIsGeneric = subtype.typeParameters.isNotEmpty(),
                                    parentTypeParamNames = parentTypeParamNames,
                                    hiddenEnumMap = hiddenEnumMap,
                                    hiddenKotlinEnumMap = hiddenKotlinEnumMap,
                                    hierarchyFoundationConfig = hierarchyFoundationConfig,
                                    usedFoundationTypes = usedFoundationTypes,
                                    valueClassMap = valueClassMap,
                                )
                            }
                            appendLine("            return ${erased("$ctorType($ctorArgs)")}")
                        }
                    }
                }
                appendLine("        }")
            }
            appendLine("    }")

            // `_fromSealed` converts the underlying Kotlin sealed instance into the Swift enum.
            appendLine()
            appendLine("    public static func _fromSealed(_ value: $sealedKotlinType) -> $enumName$genericClause {")
            if (hierarchy.subtypes.isEmpty()) {
                appendLine("        fatalError(\"Unhandled $kotlinParentSwiftName subtype: \\(type(of: value))\")")
            } else {
                val switchExpr = if (hierarchy.isGeneric && hierarchy.kind == SealedKind.CLASS) {
                    "value as AnyObject"
                } else {
                    "value"
                }
                appendLine("        switch $switchExpr {")
                for (subtype in hierarchy.subtypes) {
                    val caseName = KotlinObjCNaming.toSwiftCaseName(subtype.simpleName)
                    val subtypeSwiftName = subtypeKotlinSwiftName(hierarchy, subtype, parentIsNonGenericClass)
                    val matchType = if (subtype.typeParameters.isNotEmpty() && subtype.kind != SubtypeKind.SEALED_INTERFACE) {
                        val erasedArgs = subtype.typeParameters.joinToString(", ") { "AnyObject" }
                        "$subtypeSwiftName<$erasedArgs>"
                    } else {
                        subtypeSwiftName
                    }
                    val fields = subtypeFieldMap.getValue(subtype)

                    if (fields.isEmpty()) {
                        appendLine("        case _ as $matchType:")
                        appendLine("            return .$caseName")
                    } else {
                        appendLine("        case let item as $matchType:")
                        val args = fields.joinToString(", ") { "${it.label}: ${it.extractionExpr}" }
                        appendLine("            return .$caseName($args)")
                    }
                }
                appendLine("        default:")
                appendLine("            fatalError(\"Unhandled $kotlinParentSwiftName subtype: \\(type(of: value))\")")
                appendLine("        }")
            }
            appendLine("    }")
        }

        appendLine("}")

        // Conditional Equatable / Hashable for generic enums (e.g. LoadingState<T>).
        if (hierarchy.isGeneric && concreteAssociatedTypesHashable) {
            val eqWhere = hierarchy.typeParameters.joinToString(", ") { "${it.name}: Equatable" }
            val hashWhere = hierarchy.typeParameters.joinToString(", ") { "${it.name}: Hashable" }
            appendLine()
            appendLine("extension $enumName: Equatable where $eqWhere {}")
            appendLine("extension $enumName: Hashable where $hashWhere {}")
        }

        // When NOT hiding Kotlin types, also emit `extension Foo { var `enum` / func `enum` }`.
        if (!hideKotlinTypes) {
            appendLine()
            appendLine("public extension $kotlinParentSwiftName {")
            when {
                hierarchy.isGeneric && hierarchy.kind == SealedKind.INTERFACE -> {
                    val typeParams = hierarchy.typeParameters.joinToString(", ") { it.name }
                    val typeArgs = if (hierarchy.typeParameters.size == 1) {
                        val name = hierarchy.typeParameters[0].name
                        "as _: $name.Type = $name.self"
                    } else {
                        hierarchy.typeParameters.joinToString(", ") { p ->
                            val label = p.name.lowercase()
                            "$label _: ${p.name}.Type = ${p.name}.self"
                        }
                    }
                    appendLine("    func `enum`<$typeParams>($typeArgs) -> $enumName$genericClause {")
                }
                else -> {
                    appendLine("    var `enum`: $enumName$genericClause {")
                }
            }
            if (conformsToSealed) {
                val argExpr = if (hierarchy.isGeneric && hierarchy.kind == SealedKind.CLASS) {
                    "self as! $sealedKotlinType"
                } else {
                    "self"
                }
                appendLine("        $enumName._fromSealed($argExpr)")
            } else {
                val switchExpr = if (hierarchy.isGeneric && hierarchy.kind == SealedKind.CLASS) {
                    "self as AnyObject"
                } else {
                    "self"
                }
                appendLine("        switch $switchExpr {")
                for (subtype in hierarchy.subtypes) {
                    val caseName = KotlinObjCNaming.toSwiftCaseName(subtype.simpleName)
                    val subtypeSwiftName = subtypeKotlinSwiftName(hierarchy, subtype, parentIsNonGenericClass)
                    val matchType = if (subtype.typeParameters.isNotEmpty() && subtype.kind != SubtypeKind.SEALED_INTERFACE) {
                        val erasedArgs = subtype.typeParameters.joinToString(", ") { "AnyObject" }
                        "$subtypeSwiftName<$erasedArgs>"
                    } else {
                        subtypeSwiftName
                    }
                    val fields = subtypeFieldMap.getValue(subtype)
                    if (fields.isEmpty()) {
                        appendLine("        case _ as $matchType:")
                        appendLine("            return .$caseName")
                    } else {
                        appendLine("        case let item as $matchType:")
                        val args = fields.joinToString(", ") { "${it.label}: ${it.extractionExpr}" }
                        appendLine("            return .$caseName($args)")
                    }
                }
                appendLine("        default:")
                appendLine("            fatalError(\"Unhandled $kotlinParentSwiftName subtype: \\(type(of: self))\")")
                appendLine("        }")
            }
            appendLine("    }")
            appendLine("}")
        }
    }

    private fun renderMemberOwnerRefinements(
        owner: SealedMemberOwner,
        ownerSwiftName: String,
        interfaceNames: Set<String>,
        hiddenEnumMap: Map<String, String>,
        hiddenKotlinEnumMap: Map<String, String>,
        subtypeHiddenSwiftNames: Map<String, String>,
        defaultTranslator: SwiftDefaultValueTranslator,
        ownerFoundationConfig: FoundationConfig,
        usedFoundationTypes: MutableSet<FoundationTypeKind>?,
        renamedTypeMap: Map<String, String>,
        valueClassMap: Map<String, BridgedValueClassSpec>,
        kdoc: KDocIndex,
    ): String = buildString {
        if (owner.isGeneric && !owner.isInterface) {
            val protocolName = "_${ownerSwiftName}MemberRefined"
            val erasedClass = "$ownerSwiftName<${owner.typeParameters.joinToString(", ") { "AnyObject" }}>"
            val receiverPrefix = "(self as! $erasedClass)."
            appendLine("public protocol $protocolName {}")
            appendLine("extension $ownerSwiftName: $protocolName {}")
            appendLine("public extension $protocolName {")
            for (prop in owner.properties) {
                appendDocComment(kdoc.propertyDoc(owner.fqName, prop.name), indent = "    ", includeParams = false, includeReturns = false)
                renderRefinedProperty(prop, isProtocol = true, receiverPrefix, interfaceNames, hiddenEnumMap, hiddenKotlinEnumMap, subtypeHiddenSwiftNames, ownerFoundationConfig, usedFoundationTypes, renamedTypeMap, valueClassMap)
            }
            for (fn in owner.functions) {
                appendDocComment(kdoc.functionDoc(owner.fqName, fn.name, fn.params.size), indent = "    ")
                renderRefinedFunction(fn, receiverPrefix, interfaceNames, hiddenEnumMap, hiddenKotlinEnumMap, subtypeHiddenSwiftNames, defaultTranslator, ownerFoundationConfig, usedFoundationTypes, renamedTypeMap, valueClassMap)
            }
            appendLine("}")
            return@buildString
        }

        appendLine("public extension $ownerSwiftName {")
        for (prop in owner.properties) {
            appendDocComment(kdoc.propertyDoc(owner.fqName, prop.name), indent = "    ", includeParams = false, includeReturns = false)
            renderRefinedProperty(prop, isProtocol = owner.isInterface, "", interfaceNames, hiddenEnumMap, hiddenKotlinEnumMap, subtypeHiddenSwiftNames, ownerFoundationConfig, usedFoundationTypes, renamedTypeMap, valueClassMap)
        }
        for (fn in owner.functions) {
            appendDocComment(kdoc.functionDoc(owner.fqName, fn.name, fn.params.size), indent = "    ")
            renderRefinedFunction(fn, "", interfaceNames, hiddenEnumMap, hiddenKotlinEnumMap, subtypeHiddenSwiftNames, defaultTranslator, ownerFoundationConfig, usedFoundationTypes, renamedTypeMap, valueClassMap)
        }
        appendLine("}")
    }

    private fun StringBuilder.renderRefinedProperty(
        prop: SealedMemberProperty,
        isProtocol: Boolean,
        receiverPrefix: String,
        interfaceNames: Set<String>,
        hiddenEnumMap: Map<String, String>,
        hiddenKotlinEnumMap: Map<String, String>,
        subtypeHiddenSwiftNames: Map<String, String>,
        ownerFoundationConfig: FoundationConfig,
        usedFoundationTypes: MutableSet<FoundationTypeKind>?,
        renamedTypeMap: Map<String, String>,
        valueClassMap: Map<String, BridgedValueClassSpec>,
    ) {
        if (usedFoundationTypes != null) {
            FoundationBridge.collectUsedTypes(prop.type, ownerFoundationConfig, usedFoundationTypes)
        }
        val swiftType = KotlinObjCNaming.mapTypeToSwift(
            typeRef = prop.type,
            parentTypeParamNames = emptySet(),
            interfaceNames = interfaceNames,
            hiddenSealedEnumMap = hiddenEnumMap,
            hiddenKotlinEnumMap = hiddenKotlinEnumMap,
            bitSize = bitSize,
            unboxPrimitives = refinePrimitives,
            foundationConfig = ownerFoundationConfig,
            renamedTypeMap = renamedTypeMap,
            valueClassMap = valueClassMap,
        )
        val swiftName = KotlinObjCNaming.escapeSwiftIdentifier(prop.swiftName ?: prop.name)
        val rawAccess = "${receiverPrefix}__${prop.name}"
        val getExpr = SwiftValueBridge.kotlinToSwiftExpr(
            expr = rawAccess,
            typeRef = prop.type,
            bitSize = bitSize,
            refinePrimitives = refinePrimitives,
            hiddenEnumMap = hiddenEnumMap,
            hiddenKotlinEnumMap = hiddenKotlinEnumMap,
            foundationConfig = ownerFoundationConfig,
            valueClassMap = valueClassMap,
        )
        appendLine("    var $swiftName: $swiftType {")
        if (prop.isMutable) {
            val setExpr = SwiftValueBridge.swiftToKotlinExpr(
                expr = "newValue",
                typeRef = prop.type,
                bitSize = bitSize,
                refinePrimitives = refinePrimitives,
                hiddenEnumMap = hiddenEnumMap,
                subtypeHiddenSwiftNames = subtypeHiddenSwiftNames,
                hiddenKotlinEnumMap = hiddenKotlinEnumMap,
                foundationConfig = ownerFoundationConfig,
                valueClassMap = valueClassMap,
            )
            val setModifier = if (isProtocol) "nonmutating set" else "set"
            appendLine("        get { $getExpr }")
            appendLine("        $setModifier { $rawAccess = $setExpr }")
        } else {
            appendLine("        $getExpr")
        }
        appendLine("    }")
    }

    private fun StringBuilder.renderRefinedFunction(
        fn: SealedMemberFunction,
        receiverPrefix: String,
        interfaceNames: Set<String>,
        hiddenEnumMap: Map<String, String>,
        hiddenKotlinEnumMap: Map<String, String>,
        subtypeHiddenSwiftNames: Map<String, String>,
        defaultTranslator: SwiftDefaultValueTranslator,
        ownerFoundationConfig: FoundationConfig,
        usedFoundationTypes: MutableSet<FoundationTypeKind>?,
        renamedTypeMap: Map<String, String>,
        valueClassMap: Map<String, BridgedValueClassSpec>,
    ) {
        if (usedFoundationTypes != null) {
            for (p in fn.params) {
                FoundationBridge.collectUsedTypes(p.type, ownerFoundationConfig, usedFoundationTypes)
            }
            fn.returnType?.let { FoundationBridge.collectUsedTypes(it, ownerFoundationConfig, usedFoundationTypes) }
        }
        val swiftName = KotlinObjCNaming.escapeSwiftIdentifier(fn.swiftName?.baseName ?: fn.name)
        val paramsSig = TopLevelGenerator.formatSwiftFunctionParams(
            params = fn.params,
            customName = fn.swiftName,
            mapType = { typeRef ->
                KotlinObjCNaming.mapTypeToSwift(
                    typeRef = typeRef,
                    parentTypeParamNames = emptySet(),
                    interfaceNames = interfaceNames,
                    hiddenSealedEnumMap = hiddenEnumMap,
                    hiddenKotlinEnumMap = hiddenKotlinEnumMap,
                    bitSize = bitSize,
                    unboxPrimitives = refinePrimitives,
                    foundationConfig = ownerFoundationConfig,
                    renamedTypeMap = renamedTypeMap,
                    valueClassMap = valueClassMap,
                )
            },
            translateDefault = { p ->
                if (generateDefaultArgs) defaultTranslator.translate(p.rawDefaultExpr, p.type) else null
            },
        )
        val returnSig = fn.returnType?.let { rt ->
            val rType = KotlinObjCNaming.mapTypeToSwift(
                typeRef = rt,
                parentTypeParamNames = emptySet(),
                interfaceNames = interfaceNames,
                hiddenSealedEnumMap = hiddenEnumMap,
                hiddenKotlinEnumMap = hiddenKotlinEnumMap,
                bitSize = bitSize,
                unboxPrimitives = refinePrimitives,
                foundationConfig = ownerFoundationConfig,
                renamedTypeMap = renamedTypeMap,
                valueClassMap = valueClassMap,
            )
            " -> $rType"
        } ?: ""

        val callArgs = fn.params.joinToString(", ") { p ->
            val pName = KotlinObjCNaming.escapeSwiftIdentifier(p.name)
            val argExpr = SwiftValueBridge.swiftToKotlinExpr(
                expr = pName,
                typeRef = p.type,
                bitSize = bitSize,
                refinePrimitives = refinePrimitives,
                hiddenEnumMap = hiddenEnumMap,
                subtypeHiddenSwiftNames = subtypeHiddenSwiftNames,
                hiddenKotlinEnumMap = hiddenKotlinEnumMap,
                foundationConfig = ownerFoundationConfig,
                valueClassMap = valueClassMap,
            )
            "$pName: $argExpr"
        }

        val rawCall = "${receiverPrefix}__${fn.name}($callArgs)"
        val bodyExpr = if (fn.returnType != null) {
            SwiftValueBridge.kotlinToSwiftExpr(
                expr = rawCall,
                typeRef = fn.returnType,
                bitSize = bitSize,
                refinePrimitives = refinePrimitives,
                hiddenEnumMap = hiddenEnumMap,
                hiddenKotlinEnumMap = hiddenKotlinEnumMap,
                foundationConfig = ownerFoundationConfig,
                valueClassMap = valueClassMap,
            )
        } else {
            rawCall
        }

        appendLine("    func $swiftName($paramsSig)$returnSig {")
        appendLine("        $bodyExpr")
        appendLine("    }")
    }

    private fun subtypeKotlinSwiftName(
        hierarchy: SealedHierarchy,
        subtype: SealedSubtype,
        parentIsNonGenericClass: Boolean,
    ): String {
        if (hideKotlinTypes) {
            val flat = KotlinObjCNaming.exportedTypeName(subtype.enclosingNames, subtype.simpleName)
            return "__$flat"
        }
        return KotlinObjCNaming.exportedSubtypeName(
            parentEnclosingNames = hierarchy.enclosingNames,
            parentSimpleName = hierarchy.simpleName,
            parentIsNonGenericClass = parentIsNonGenericClass,
            subtypeEnclosingNames = subtype.enclosingNames,
            subtypeSimpleName = subtype.simpleName,
        )
    }

    private fun canConformToSealed(hierarchy: SealedHierarchy): Boolean =
        hierarchy.subtypes.all { subtype ->
            when (subtype.kind) {
                SubtypeKind.OBJECT,
                SubtypeKind.DATA_OBJECT,
                SubtypeKind.SEALED_CLASS,
                SubtypeKind.SEALED_INTERFACE,
                -> true

                SubtypeKind.CLASS,
                SubtypeKind.DATA_CLASS,
                -> subtype.constructorVisibility == Visibility.PUBLIC &&
                    subtype.constructorParams.all { param ->
                        (param.isProperty && param.visibility == Visibility.PUBLIC) ||
                            param.swiftDefaultLiteral != null
                    }
            }
        }

    private fun isHashableSwiftType(swiftType: String, genericParamNames: Set<String>): Boolean {
        val trimmed = swiftType.removeSuffix("?")
        if (trimmed in genericParamNames) return true
        if (trimmed == "Any" || trimmed == "Void" || trimmed.startsWith("any ") || trimmed.startsWith("(any ")) {
            return false
        }
        return true
    }

    private fun renderConstructorArg(
        param: KotlinConstructorParam,
        typeSubstitutions: Map<String, String>,
        subtypeIsGeneric: Boolean,
        parentTypeParamNames: Set<String>,
        hiddenEnumMap: Map<String, String>,
        hiddenKotlinEnumMap: Map<String, String>,
        hierarchyFoundationConfig: FoundationConfig,
        usedFoundationTypes: MutableSet<FoundationTypeKind>?,
        valueClassMap: Map<String, BridgedValueClassSpec>,
    ): String {
        val label = KotlinObjCNaming.escapeSwiftIdentifier(param.name)
        if (!param.isProperty || param.visibility != Visibility.PUBLIC) {
            return "$label: ${param.swiftDefaultLiteral}"
        }

        val binding = label
        val substitutedType = substituteTypeParams(param.type, typeSubstitutions)
        if (usedFoundationTypes != null) {
            FoundationBridge.collectUsedTypes(substitutedType, hierarchyFoundationConfig, usedFoundationTypes)
        }
        val usesGenericParam = subtypeIsGeneric &&
            KotlinObjCNaming.containsTypeParam(substitutedType, parentTypeParamNames)

        val valueExpr = if (usesGenericParam) {
            val simpleName = substitutedType.name.substringAfterLast('.')
            when {
                substitutedType.name in parentTypeParamNames -> "_kotlinSwiftToKotlin($binding)"
                simpleName == "List" || simpleName == "MutableList" -> {
                    if (substitutedType.isNullable) {
                        "$binding?.map { _kotlinSwiftToKotlin($0) as Any }"
                    } else {
                        "$binding.map { _kotlinSwiftToKotlin($0) as Any }"
                    }
                }
                else -> "_kotlinSwiftToKotlin($binding)"
            }
        } else {
            SwiftValueBridge.swiftToKotlinExpr(
                expr = binding,
                typeRef = substitutedType,
                bitSize = bitSize,
                refinePrimitives = refinePrimitives,
                hiddenEnumMap = hiddenEnumMap,
                hiddenKotlinEnumMap = hiddenKotlinEnumMap,
                foundationConfig = hierarchyFoundationConfig,
                valueClassMap = valueClassMap,
            )
        }
        return "$label: $valueExpr"
    }

    private fun objcSelector(fn: SealedMemberFunction): String =
        KotlinObjCNaming.objcSelector(fn.name, fn.params.map { it.name })

    private data class DestructuredField(
        val label: String,
        val swiftType: String,
        val extractionExpr: String,
    )

    private fun destructuredFields(
        hierarchy: SealedHierarchy,
        subtype: SealedSubtype,
        typeSubstitutions: Map<String, String>,
        parentTypeParamNames: Set<String>,
        interfaceNames: Set<String>,
        hiddenEnumMap: Map<String, String>,
        hiddenKotlinEnumMap: Map<String, String>,
        hierarchyFoundationConfig: FoundationConfig,
        usedFoundationTypes: MutableSet<FoundationTypeKind>?,
        renamedTypeMap: Map<String, String>,
        valueClassMap: Map<String, BridgedValueClassSpec>,
    ): List<DestructuredField> {
        if (subtype.kind == SubtypeKind.SEALED_CLASS || subtype.kind == SubtypeKind.SEALED_INTERFACE) {
            val exported = KotlinObjCNaming.exportedTypeName(subtype.enclosingNames, subtype.simpleName)
            val subEnumName = hiddenEnumMap[subtype.fqName] ?: "$exported$effectiveSuffix"
            val swiftType = if (hideKotlinTypes) {
                val args = if (subtype.typeParameters.isNotEmpty()) {
                    "<${subtype.typeParameters.joinToString(", ") { typeSubstitutions[it.name] ?: it.name }}>"
                } else ""
                "$subEnumName$args"
            } else if (subtype.kind == SubtypeKind.SEALED_INTERFACE) {
                "any $exported"
            } else if (subtype.typeParameters.isNotEmpty()) {
                val args = subtype.typeParameters.joinToString(", ") { typeSubstitutions[it.name] ?: it.name }
                "$exported<$args>"
            } else {
                exported
            }
            val extraction = if (hideKotlinTypes) "$subEnumName._fromSealed(item)" else "item"
            return listOf(
                DestructuredField(
                    label = "value",
                    swiftType = swiftType,
                    extractionExpr = extraction,
                ),
            )
        }

        return subtype.properties.map { prop ->
            val substitutedType = substituteTypeParams(prop.type, typeSubstitutions)
            if (usedFoundationTypes != null) {
                FoundationBridge.collectUsedTypes(substitutedType, hierarchyFoundationConfig, usedFoundationTypes)
            }
            val swiftType = KotlinObjCNaming.mapTypeToSwift(
                typeRef = substitutedType,
                parentTypeParamNames = parentTypeParamNames,
                interfaceNames = interfaceNames,
                hiddenSealedEnumMap = hiddenEnumMap,
                hiddenKotlinEnumMap = hiddenKotlinEnumMap,
                bitSize = bitSize,
                unboxPrimitives = refinePrimitives,
                foundationConfig = hierarchyFoundationConfig,
                renamedTypeMap = renamedTypeMap,
                valueClassMap = valueClassMap,
            )
            val label = KotlinObjCNaming.escapeSwiftIdentifier(prop.name)
            val access = "item.${KotlinObjCNaming.swiftPropertyAccess(prop.name, subtype.simpleName)}"
            val extractionExpr = buildExtractionExpr(
                access = access,
                prop = prop,
                substitutedType = substitutedType,
                subtypeIsGeneric = subtype.typeParameters.isNotEmpty(),
                parentTypeParamNames = parentTypeParamNames,
                hiddenEnumMap = hiddenEnumMap,
                hiddenKotlinEnumMap = hiddenKotlinEnumMap,
                hierarchyFoundationConfig = hierarchyFoundationConfig,
                valueClassMap = valueClassMap,
            )
            DestructuredField(
                label = label,
                swiftType = swiftType,
                extractionExpr = extractionExpr,
            )
        }
    }

    private fun buildExtractionExpr(
        access: String,
        prop: KotlinProperty,
        substitutedType: KotlinTypeRef,
        subtypeIsGeneric: Boolean,
        parentTypeParamNames: Set<String>,
        hiddenEnumMap: Map<String, String>,
        hiddenKotlinEnumMap: Map<String, String>,
        hierarchyFoundationConfig: FoundationConfig,
        valueClassMap: Map<String, BridgedValueClassSpec>,
    ): String {
        val usesGenericParam = KotlinObjCNaming.containsTypeParam(substitutedType, parentTypeParamNames)
        if (subtypeIsGeneric && usesGenericParam) {
            return if (prop.type.isNullable) {
                "_kotlinSwiftOptionalCast($access)"
            } else {
                "_kotlinSwiftCast($access)"
            }
        }
        return SwiftValueBridge.kotlinToSwiftExpr(
            expr = access,
            typeRef = substitutedType,
            bitSize = bitSize,
            refinePrimitives = refinePrimitives,
            hiddenEnumMap = hiddenEnumMap,
            hiddenKotlinEnumMap = hiddenKotlinEnumMap,
            foundationConfig = hierarchyFoundationConfig,
            valueClassMap = valueClassMap,
        )
    }

    private fun buildTypeParamSubstitutions(
        parent: SealedHierarchy,
        subtype: SealedSubtype,
    ): Map<String, String> {
        if (!parent.isGeneric || subtype.typeParameters.isEmpty()) return emptyMap()
        val subtypeParamNames = subtype.typeParameters.map { it.name }.toSet()
        val mapping = mutableMapOf<String, String>()
        subtype.supertypeTypeArguments.forEachIndexed { index, arg ->
            val parentParam = parent.typeParameters.getOrNull(index) ?: return@forEachIndexed
            if (arg.name in subtypeParamNames) {
                mapping[arg.name] = parentParam.name
            }
        }
        return mapping
    }

    private fun substituteTypeParams(
        typeRef: KotlinTypeRef,
        substitutions: Map<String, String>,
    ): KotlinTypeRef {
        if (substitutions.isEmpty()) return typeRef
        val mappedName = substitutions[typeRef.name] ?: typeRef.name
        val mappedArgs = typeRef.typeArguments.map { substituteTypeParams(it, substitutions) }
        return typeRef.copy(name = mappedName, typeArguments = mappedArgs)
    }
}
