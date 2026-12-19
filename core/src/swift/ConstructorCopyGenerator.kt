package com.fathy.kotlinswiftsupport.swift

import com.fathy.kotlinswiftsupport.PlatformBitSize
import com.fathy.kotlinswiftsupport.model.BridgedValueClassSpec
import com.fathy.kotlinswiftsupport.model.KDocIndex
import com.fathy.kotlinswiftsupport.model.KotlinClassInitCopyDecl
import com.fathy.kotlinswiftsupport.model.KotlinClassInitParam
import com.fathy.kotlinswiftsupport.model.KotlinTypeRef
import com.fathy.kotlinswiftsupport.model.SealedHierarchy
import com.fathy.kotlinswiftsupport.model.Visibility
import com.fathy.kotlinswiftsupport.swift.DocCFormatter.appendDocComment

internal class ConstructorCopyGenerator(
    private val objcPrefix: String = "IosApp",
    private val bitSize: PlatformBitSize = PlatformBitSize.BITS_64,
    private val refinePrimitives: Boolean = true,
    private val generateDefaultArgs: Boolean = true,
    private val generateDataClassCopy: Boolean = true,
    private val primitiveExcludes: Set<String> = emptySet(),
    private val foundationConfig: FoundationConfig = FoundationConfig.DEFAULT,
    private val foundationExcludes: Set<String> = emptySet(),
) {

    fun generate(
        decls: List<KotlinClassInitCopyDecl>,
        hierarchies: List<SealedHierarchy>,
        interfaceNames: Set<String>,
        hiddenSealedEnumMap: Map<String, String>,
        hiddenKotlinEnumMap: Map<String, String>,
        subtypeHiddenSwiftNames: Map<String, String>,
        apiNotes: ApiNotesBuilder? = null,
        usedFoundationTypes: MutableSet<FoundationTypeKind>? = null,
        renamedTypeMap: Map<String, String> = emptyMap(),
        memberPropertyRenames: Map<Pair<String, String>, String> = emptyMap(),
        valueClassMap: Map<String, BridgedValueClassSpec> = emptyMap(),
        kdoc: KDocIndex = KDocIndex.EMPTY,
    ): GeneratedSwiftFile? {
        if (!generateDefaultArgs && !generateDataClassCopy) return null
        if (decls.isEmpty()) return null

        val eligible = decls.filter { decl ->
            !decl.isGeneric &&
                !decl.isAbstract &&
                decl.hasPublicPrimaryConstructor &&
                decl.params.isNotEmpty() &&
                decl.params.none { isUnsupportedType(it.type) }
        }
        if (eligible.isEmpty()) return null

        // Pass 1: find classes that are zero-argument constructible in Swift (either 0 Kotlin params,
        // or all Kotlin params have statically translatable defaults).
        val zeroArgTypes = buildSet {
            for (decl in decls) {
                if (decl.isGeneric || decl.isAbstract || !decl.hasPublicPrimaryConstructor) continue
                val swiftName = renamedTypeMap[decl.fqName] ?: exportedSwiftTypeName(decl)
                if (decl.params.isEmpty()) {
                    add(swiftName)
                } else if (generateDefaultArgs && decl.params.none { isUnsupportedType(it.type) }) {
                    val declFoundation = declFoundationConfig(decl)
                    val baseTranslator = SwiftDefaultValueTranslator(
                        bitSize = bitSize,
                        refinePrimitives = refinePrimitives,
                        hiddenSealedEnumMap = hiddenSealedEnumMap,
                        hiddenKotlinEnumMap = hiddenKotlinEnumMap,
                        hierarchies = hierarchies,
                        foundationConfig = declFoundation,
                        renamedTypeMap = renamedTypeMap,
                        valueClassMap = valueClassMap,
                    )
                    val allDefaulted = decl.params.all { param ->
                        baseTranslator.translate(
                            rawExpr = param.rawDefaultExpr,
                            typeRef = param.type,
                            ownerSwiftName = swiftName,
                            companionProperties = decl.companionProperties,
                        ) != null
                    }
                    if (allDefaulted) add(swiftName)
                }
            }
        }

        val hiddenAllNames = hiddenSealedEnumMap.keys + hiddenKotlinEnumMap.keys
        val sections = mutableListOf<Pair<String, String>>()

        for (decl in eligible) {
            val ownerSwiftName = renamedTypeMap[decl.fqName] ?: exportedSwiftTypeName(decl)
            val ownerObjcName = "$objcPrefix${KotlinObjCNaming.exportedTypeName(decl.enclosingNames, decl.simpleName)}"
            val allowPrimitiveRefinement = refinePrimitives &&
                decl.simpleName !in primitiveExcludes &&
                decl.relativeQualifiedName !in primitiveExcludes &&
                decl.fqName !in primitiveExcludes
            val declFoundation = declFoundationConfig(decl)
            val translator = SwiftDefaultValueTranslator(
                bitSize = bitSize,
                refinePrimitives = refinePrimitives,
                hiddenSealedEnumMap = hiddenSealedEnumMap,
                hiddenKotlinEnumMap = hiddenKotlinEnumMap,
                hierarchies = hierarchies,
                zeroArgConstructibleTypes = zeroArgTypes,
                foundationConfig = declFoundation,
                renamedTypeMap = renamedTypeMap,
                valueClassMap = valueClassMap,
            )

            val translatedDefaults = decl.params.map { param ->
                if (generateDefaultArgs) {
                    translator.translate(
                        rawExpr = param.rawDefaultExpr,
                        typeRef = param.type,
                        ownerSwiftName = ownerSwiftName,
                        companionProperties = decl.companionProperties,
                    )
                } else {
                    null
                }
            }

            val hasTranslatableDefault = translatedDefaults.any { it != null }
            val hasRefinedParam = decl.params.any { param ->
                referencesAny(param.type, hiddenAllNames) ||
                    SwiftValueBridge.needsValueClassRefinement(param.type, valueClassMap) ||
                    (allowPrimitiveRefinement && SwiftValueBridge.needsPrimitiveRefinement(param.type, bitSize)) ||
                    SwiftValueBridge.needsFoundationRefinement(param.type, declFoundation) ||
                    (decl.fqName to param.name) in memberPropertyRenames
            }
            val emitInit = generateDefaultArgs && (hasTranslatableDefault || hasRefinedParam)

            val emitCopy = generateDataClassCopy &&
                decl.isDataClass &&
                decl.params.all { it.isProperty && it.visibility == Visibility.PUBLIC }

            if (!emitInit && !emitCopy) continue

            if (usedFoundationTypes != null) {
                for (param in decl.params) {
                    FoundationBridge.collectUsedTypes(param.type, declFoundation, usedFoundationTypes)
                }
            }

            if (emitInit && apiNotes != null) {
                registerHiddenInit(decl, ownerObjcName, apiNotes)
            }
            if (emitCopy && apiNotes != null) {
                registerHiddenDoCopy(decl, ownerObjcName, apiNotes)
            }

            val paramRenameMap = decl.params.mapNotNull { param ->
                memberPropertyRenames[decl.fqName to param.name]?.let { param.name to it }
            }.toMap()
            val paramNames = decl.params.map { it.name }

            val body = buildString {
                appendLine("public extension $ownerSwiftName {")
                if (emitInit) {
                    appendDocComment(
                        doc = kdoc.constructorDoc(decl.fqName, paramNames),
                        indent = "    ",
                        includeParams = true,
                        includeReturns = false,
                        paramRenameMap = paramRenameMap,
                    )
                    appendConvenienceInit(
                        decl = decl,
                        translatedDefaults = translatedDefaults,
                        interfaceNames = interfaceNames,
                        hiddenSealedEnumMap = hiddenSealedEnumMap,
                        hiddenKotlinEnumMap = hiddenKotlinEnumMap,
                        subtypeHiddenSwiftNames = subtypeHiddenSwiftNames,
                        allowPrimitiveRefinement = allowPrimitiveRefinement,
                        declFoundationConfig = declFoundation,
                        renamedTypeMap = renamedTypeMap,
                        memberPropertyRenames = memberPropertyRenames,
                        valueClassMap = valueClassMap,
                    )
                }
                if (emitInit && emitCopy) {
                    appendLine()
                }
                if (emitCopy) {
                    appendDocComment(
                        doc = kdoc.copyDoc(decl.fqName, ownerSwiftName, paramNames),
                        indent = "    ",
                        includeParams = true,
                        includeReturns = false,
                        paramRenameMap = paramRenameMap,
                    )
                    appendCopyMethod(
                        decl = decl,
                        ownerSwiftName = ownerSwiftName,
                        interfaceNames = interfaceNames,
                        hiddenSealedEnumMap = hiddenSealedEnumMap,
                        hiddenKotlinEnumMap = hiddenKotlinEnumMap,
                        subtypeHiddenSwiftNames = subtypeHiddenSwiftNames,
                        hiddenAllNames = hiddenAllNames,
                        allowPrimitiveRefinement = allowPrimitiveRefinement,
                        declFoundationConfig = declFoundation,
                        renamedTypeMap = renamedTypeMap,
                        memberPropertyRenames = memberPropertyRenames,
                        valueClassMap = valueClassMap,
                    )
                }
                appendLine("}")
            }

            sections += ownerSwiftName to body
        }

        if (sections.isEmpty()) return null

        val content = buildString {
            appendLine("// Generated by kotlin-swift-support. Do not edit manually.")
            appendLine("import Foundation")

            for ((ownerName, body) in sections) {
                appendLine()
                appendLine("// MARK: - $ownerName")
                appendLine()
                append(body)
            }
        }

        return GeneratedSwiftFile(fileName = SWIFT_FILE_NAME, content = content)
    }

    private fun registerHiddenInit(
        decl: KotlinClassInitCopyDecl,
        ownerObjcName: String,
        apiNotes: ApiNotesBuilder,
    ) {
        val first = decl.params.first().name
        val firstCap = first.replaceFirstChar { it.uppercaseChar() }
        val restSel = decl.params.drop(1).joinToString("") { "${it.name}:" }
        val selector = "initWith$firstCap:$restSel"
        val swiftParams = "__$first:" + decl.params.drop(1).joinToString("") { "${it.name}:" }
        apiNotes.hideMethod(
            ownerObjcName = ownerObjcName,
            isProtocol = false,
            selector = selector,
            swiftName = "init($swiftParams)",
        )
    }

    private fun registerHiddenDoCopy(
        decl: KotlinClassInitCopyDecl,
        ownerObjcName: String,
        apiNotes: ApiNotesBuilder,
    ) {
        val first = decl.params.first().name
        val firstCap = first.replaceFirstChar { it.uppercaseChar() }
        val restSel = decl.params.drop(1).joinToString("") { "${it.name}:" }
        val selector = "doCopy$firstCap:$restSel"
        val swiftParams = decl.params.joinToString("") { "${it.name}:" }
        apiNotes.hideMethod(
            ownerObjcName = ownerObjcName,
            isProtocol = false,
            selector = selector,
            swiftName = "__doCopy($swiftParams)",
        )
    }

    private fun declFoundationConfig(decl: KotlinClassInitCopyDecl): FoundationConfig =
        if (
            decl.simpleName in foundationExcludes ||
            decl.relativeQualifiedName in foundationExcludes ||
            decl.fqName in foundationExcludes
        ) {
            FoundationConfig.DISABLED
        } else {
            foundationConfig
        }

    private fun StringBuilder.appendConvenienceInit(
        decl: KotlinClassInitCopyDecl,
        translatedDefaults: List<String?>,
        interfaceNames: Set<String>,
        hiddenSealedEnumMap: Map<String, String>,
        hiddenKotlinEnumMap: Map<String, String>,
        subtypeHiddenSwiftNames: Map<String, String>,
        allowPrimitiveRefinement: Boolean,
        declFoundationConfig: FoundationConfig,
        renamedTypeMap: Map<String, String>,
        memberPropertyRenames: Map<Pair<String, String>, String>,
        valueClassMap: Map<String, BridgedValueClassSpec>,
    ) {
        appendLine("    convenience init(")
        for ((index, param) in decl.params.withIndex()) {
            val swiftParamName = memberPropertyRenames[decl.fqName to param.name] ?: param.name
            val pName = KotlinObjCNaming.escapeSwiftIdentifier(swiftParamName)
            val pType = KotlinObjCNaming.mapTypeToSwift(
                typeRef = param.type,
                parentTypeParamNames = emptySet(),
                interfaceNames = interfaceNames,
                hiddenSealedEnumMap = hiddenSealedEnumMap,
                hiddenKotlinEnumMap = hiddenKotlinEnumMap,
                bitSize = bitSize,
                unboxPrimitives = allowPrimitiveRefinement,
                foundationConfig = declFoundationConfig,
                renamedTypeMap = renamedTypeMap,
                valueClassMap = valueClassMap,
            )
            val defaultSuffix = translatedDefaults[index]?.let { " = $it" } ?: ""
            val comma = if (index < decl.params.lastIndex) "," else ""
            appendLine("        $pName: $pType$defaultSuffix$comma")
        }
        appendLine("    ) {")
        appendLine("        self.init(")
        for ((index, param) in decl.params.withIndex()) {
            val swiftParamName = memberPropertyRenames[decl.fqName to param.name] ?: param.name
            val pName = KotlinObjCNaming.escapeSwiftIdentifier(swiftParamName)
            val label = if (index == 0) "__${param.name}" else KotlinObjCNaming.escapeSwiftIdentifier(param.name)
            val argExpr = SwiftValueBridge.swiftToKotlinExpr(
                expr = pName,
                typeRef = param.type,
                bitSize = bitSize,
                refinePrimitives = allowPrimitiveRefinement,
                hiddenEnumMap = hiddenSealedEnumMap,
                subtypeHiddenSwiftNames = subtypeHiddenSwiftNames,
                hiddenKotlinEnumMap = hiddenKotlinEnumMap,
                foundationConfig = declFoundationConfig,
                valueClassMap = valueClassMap,
            )
            val comma = if (index < decl.params.lastIndex) "," else ""
            appendLine("            $label: $argExpr$comma")
        }
        appendLine("        )")
        appendLine("    }")
    }

    private fun StringBuilder.appendCopyMethod(
        decl: KotlinClassInitCopyDecl,
        ownerSwiftName: String,
        interfaceNames: Set<String>,
        hiddenSealedEnumMap: Map<String, String>,
        hiddenKotlinEnumMap: Map<String, String>,
        subtypeHiddenSwiftNames: Map<String, String>,
        hiddenAllNames: Set<String>,
        allowPrimitiveRefinement: Boolean,
        declFoundationConfig: FoundationConfig,
        renamedTypeMap: Map<String, String>,
        memberPropertyRenames: Map<Pair<String, String>, String>,
        valueClassMap: Map<String, BridgedValueClassSpec>,
    ) {
        appendLine("    func copy(")
        for ((index, param) in decl.params.withIndex()) {
            val swiftParamName = memberPropertyRenames[decl.fqName to param.name] ?: param.name
            val pName = KotlinObjCNaming.escapeSwiftIdentifier(swiftParamName)
            val pType = KotlinObjCNaming.mapTypeToSwift(
                typeRef = param.type,
                parentTypeParamNames = emptySet(),
                interfaceNames = interfaceNames,
                hiddenSealedEnumMap = hiddenSealedEnumMap,
                hiddenKotlinEnumMap = hiddenKotlinEnumMap,
                bitSize = bitSize,
                unboxPrimitives = allowPrimitiveRefinement,
                foundationConfig = declFoundationConfig,
                renamedTypeMap = renamedTypeMap,
                valueClassMap = valueClassMap,
            )
            val paramDecl = if (param.type.isNullable) {
                "$pName: ${pType}? = .none"
            } else {
                val optType = if (pType.startsWith("any ")) "($pType)?" else "$pType?"
                "$pName: $optType = nil"
            }
            val comma = if (index < decl.params.lastIndex) "," else ""
            appendLine("        $paramDecl$comma")
        }
        appendLine("    ) -> $ownerSwiftName {")

        for (param in decl.params) {
            val customName = memberPropertyRenames[decl.fqName to param.name]
            val pName = KotlinObjCNaming.escapeSwiftIdentifier(customName ?: param.name)
            val isRefinedProp = customName != null ||
                referencesAny(param.type, hiddenAllNames) ||
                SwiftValueBridge.needsValueClassRefinement(param.type, valueClassMap) ||
                (allowPrimitiveRefinement && SwiftValueBridge.needsPrimitiveRefinement(param.type, bitSize)) ||
                SwiftValueBridge.needsFoundationRefinement(param.type, declFoundationConfig)
            val selfProp = if (isRefinedProp) {
                pName
            } else {
                KotlinObjCNaming.swiftPropertyAccess(param.name, decl.simpleName)
            }
            appendLine("        let _${param.name} = $pName ?? self.$selfProp")
        }

        appendLine("        return __doCopy(")
        for ((index, param) in decl.params.withIndex()) {
            val label = KotlinObjCNaming.escapeSwiftIdentifier(param.name)
            val argExpr = SwiftValueBridge.swiftToKotlinExpr(
                expr = "_${param.name}",
                typeRef = param.type,
                bitSize = bitSize,
                refinePrimitives = allowPrimitiveRefinement,
                hiddenEnumMap = hiddenSealedEnumMap,
                subtypeHiddenSwiftNames = subtypeHiddenSwiftNames,
                hiddenKotlinEnumMap = hiddenKotlinEnumMap,
                foundationConfig = declFoundationConfig,
                valueClassMap = valueClassMap,
            )
            val comma = if (index < decl.params.lastIndex) "," else ""
            appendLine("            $label: $argExpr$comma")
        }
        appendLine("        )")
        appendLine("    }")
    }

    private fun exportedSwiftTypeName(decl: KotlinClassInitCopyDecl): String {
        if (decl.enclosingNames.isEmpty()) return decl.simpleName
        val allNonGeneric = decl.enclosingAreNonGenericClasses.size == decl.enclosingNames.size &&
            decl.enclosingAreNonGenericClasses.all { it }
        return if (allNonGeneric) {
            (decl.enclosingNames + decl.simpleName).joinToString(".")
        } else {
            KotlinObjCNaming.exportedTypeName(decl.enclosingNames, decl.simpleName)
        }
    }

    private fun isUnsupportedType(typeRef: KotlinTypeRef): Boolean {
        if (typeRef.isStarProjection) return true
        val simple = typeRef.name.substringAfterLast('.')
        if (simple in UNSUPPORTED_PARAM_TYPES) return true
        return typeRef.typeArguments.any { isUnsupportedType(it) }
    }

    private fun referencesAny(typeRef: KotlinTypeRef, targetNames: Set<String>): Boolean {
        if (typeRef.name in targetNames || typeRef.name.substringAfterLast('.') in targetNames) return true
        return typeRef.typeArguments.any { referencesAny(it, targetNames) }
    }

    companion object {
        const val SWIFT_FILE_NAME = "KotlinDefaultsAndCopy.swift"

        private val UNSUPPORTED_PARAM_TYPES = setOf(
            "Flow",
            "StateFlow",
            "SharedFlow",
            "MutableStateFlow",
            "MutableSharedFlow",
            "Function",
        )
    }
}
