package com.fathy.kotlinswiftsupport.parser

import com.fathy.kotlinswiftsupport.model.CleanNamingScanResult
import com.fathy.kotlinswiftsupport.model.ExtensionFunctionDecl
import com.fathy.kotlinswiftsupport.model.ExtensionPropertyDecl
import com.fathy.kotlinswiftsupport.model.KotlinTypeRef
import com.fathy.kotlinswiftsupport.model.ParsedSwiftFunctionName
import com.fathy.kotlinswiftsupport.model.SealedFunctionParam
import com.fathy.kotlinswiftsupport.model.SwiftNameValidationError
import com.fathy.kotlinswiftsupport.model.SwiftTypeRename
import com.fathy.kotlinswiftsupport.model.TopLevelFileDecl
import com.fathy.kotlinswiftsupport.model.TopLevelFunctionDecl
import com.fathy.kotlinswiftsupport.model.TopLevelPropertyDecl
import com.fathy.kotlinswiftsupport.model.Visibility
import com.fathy.kotlinswiftsupport.swift.KotlinObjCNaming

/**
 * Scans Kotlin sources for:
 * 1. `@SwiftName("...")` annotations on types, properties, and functions (validating syntax and
 *    parameter label counts at compile time across both Android and iOS modules).
 * 2. Public top-level functions and explicitly typed top-level properties eligible for Swift
 *    module-level bridging (`KotlinTopLevel.swift`) and `*Kt` facade hiding.
 */
internal class CleanNamingParser {

    fun parseSources(
        sources: List<ScannedSource>,
        annotationName: String = "SwiftName",
        bridgeTopLevel: Boolean = true,
        exclude: Set<String> = emptySet(),
        allowSuspendSwiftName: Boolean = true,
        bridgeSuspendTopLevel: Boolean = false,
    ): CleanNamingScanResult {
        val typeRenames = mutableListOf<SwiftTypeRename>()
        val memberPropertyRenames = linkedMapOf<Pair<String, String>, String>()
        val memberFunctionRenames = linkedMapOf<Pair<String, String>, ParsedSwiftFunctionName>()
        val topLevelSuspendFunctionRenames = linkedMapOf<Pair<String, String>, ParsedSwiftFunctionName>()
        val extensionSuspendFunctionRenames = linkedMapOf<Pair<String, String>, ParsedSwiftFunctionName>()
        val topLevelFiles = mutableListOf<TopLevelFileDecl>()
        val knownTypeFqNames = linkedSetOf<String>()
        val errors = mutableListOf<SwiftNameValidationError>()
        var swiftNameCount = 0

        for (source in sources) {
            val tokens = KotlinLexer(source.content).tokenize()
            val fileScanner = SingleFileCleanNamingScanner(
                tokens = tokens,
                sourcePath = source.path,
                annotationName = annotationName,
                bridgeTopLevel = bridgeTopLevel,
                exclude = exclude,
                allowSuspendSwiftName = allowSuspendSwiftName,
                bridgeSuspendTopLevel = bridgeSuspendTopLevel,
            )
            val fileResult = fileScanner.parseFile()
            typeRenames += fileResult.typeRenames
            memberPropertyRenames.putAll(fileResult.memberPropertyRenames)
            memberFunctionRenames.putAll(fileResult.memberFunctionRenames)
            topLevelSuspendFunctionRenames.putAll(fileResult.topLevelSuspendFunctionRenames)
            extensionSuspendFunctionRenames.putAll(fileResult.extensionSuspendFunctionRenames)
            fileResult.topLevelFile?.let { topLevelFiles += it }
            knownTypeFqNames += fileResult.knownTypeFqNames
            swiftNameCount += fileResult.swiftNameCount
            errors += fileResult.errors
        }

        return CleanNamingScanResult(
            typeRenames = typeRenames.sortedBy { it.fqName },
            memberPropertyRenames = memberPropertyRenames,
            memberFunctionRenames = memberFunctionRenames,
            topLevelSuspendFunctionRenames = topLevelSuspendFunctionRenames,
            extensionSuspendFunctionRenames = extensionSuspendFunctionRenames,
            topLevelFiles = topLevelFiles.sortedBy { it.facadeClassName },
            knownTypeFqNames = knownTypeFqNames,
            swiftNameCount = swiftNameCount,
            errors = errors,
        )
    }

    internal companion object {
        private val SWIFT_IDENT_REGEX = Regex("^[A-Za-z_][A-Za-z0-9_]*$")
        private val SWIFT_LABEL_REGEX = Regex("^(_|[A-Za-z_][A-Za-z0-9_]*)$")

        fun validateSimpleIdentifier(raw: String): String? {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return "name must not be blank"
            if (!SWIFT_IDENT_REGEX.matches(trimmed)) {
                return "'$trimmed' is not a valid Swift identifier"
            }
            return null
        }

        fun parseAndValidateFunctionName(
            raw: String,
            kotlinParamCount: Int,
        ): Pair<ParsedSwiftFunctionName?, String?> {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return null to "name must not be blank"

            val openParen = trimmed.indexOf('(')
            if (openParen < 0) {
                if (')' in trimmed || ':' in trimmed) {
                    return null to "'$trimmed' is not a valid Swift function name (expected 'name' or 'name(label1:label2:)')"
                }
                if (!SWIFT_IDENT_REGEX.matches(trimmed)) {
                    return null to "'$trimmed' is not a valid Swift function identifier"
                }
                return ParsedSwiftFunctionName(baseName = trimmed, parameterLabels = null) to null
            }

            if (!trimmed.endsWith(')')) {
                return null to "'$trimmed' is missing a closing ')'"
            }
            val baseName = trimmed.substring(0, openParen)
            if (!SWIFT_IDENT_REGEX.matches(baseName)) {
                return null to "'$baseName' is not a valid Swift function identifier"
            }
            val inner = trimmed.substring(openParen + 1, trimmed.length - 1)
            val labels: List<String> = if (inner.isEmpty()) {
                emptyList()
            } else {
                if (!inner.endsWith(':')) {
                    return null to "'$trimmed' parameter list must end with ':' (e.g. 'foo(_:bar:)')"
                }
                val parts = inner.dropLast(1).split(':')
                for (label in parts) {
                    if (!SWIFT_LABEL_REGEX.matches(label)) {
                        return null to "'$label' in '$trimmed' is not a valid Swift parameter label (use an identifier or '_')"
                    }
                }
                parts
            }

            if (labels.size != kotlinParamCount) {
                return null to "'$trimmed' specifies ${labels.size} parameter label(s), but Kotlin function has $kotlinParamCount parameter(s)"
            }
            return ParsedSwiftFunctionName(baseName = baseName, parameterLabels = labels) to null
        }
    }
}

private data class ParsedAnnotation(
    val name: String,
    val stringArg: String?,
    val hasRawArg: Boolean,
    val line: Int,
)

private data class SingleFileCleanNamingResult(
    val typeRenames: List<SwiftTypeRename>,
    val memberPropertyRenames: Map<Pair<String, String>, String>,
    val memberFunctionRenames: Map<Pair<String, String>, ParsedSwiftFunctionName>,
    val topLevelSuspendFunctionRenames: Map<Pair<String, String>, ParsedSwiftFunctionName>,
    val extensionSuspendFunctionRenames: Map<Pair<String, String>, ParsedSwiftFunctionName>,
    val topLevelFile: TopLevelFileDecl?,
    val knownTypeFqNames: Set<String>,
    val swiftNameCount: Int,
    val errors: List<SwiftNameValidationError>,
)

private class SingleFileCleanNamingScanner(
    private val tokens: List<Token>,
    private val sourcePath: String,
    private val annotationName: String,
    private val bridgeTopLevel: Boolean,
    private val exclude: Set<String>,
    private val allowSuspendSwiftName: Boolean,
    private val bridgeSuspendTopLevel: Boolean,
) {
    private val expectedSimple = annotationName.substringAfterLast('.')
    private val isFqnConfig = '.' in annotationName

    private var idx = 0
    private var packageName = ""
    private val imports = mutableMapOf<String, String>()
    private val wildcardImports = mutableSetOf<String>()

    private val typeRenames = mutableListOf<SwiftTypeRename>()
    private val memberPropertyRenames = linkedMapOf<Pair<String, String>, String>()
    private val memberFunctionRenames = linkedMapOf<Pair<String, String>, ParsedSwiftFunctionName>()
    private val topLevelSuspendFunctionRenames = linkedMapOf<Pair<String, String>, ParsedSwiftFunctionName>()
    private val extensionSuspendFunctionRenames = linkedMapOf<Pair<String, String>, ParsedSwiftFunctionName>()
    private val topLevelFunctions = mutableListOf<TopLevelFunctionDecl>()
    private val topLevelProperties = mutableListOf<TopLevelPropertyDecl>()
    private val extensionProperties = mutableListOf<ExtensionPropertyDecl>()
    private val extensionFunctions = mutableListOf<ExtensionFunctionDecl>()
    private val knownTypeFqNames = linkedSetOf<String>()
    private var hasUnbridgedPublicTopLevel = false
    private var swiftNameCount = 0
    private val errors = mutableListOf<SwiftNameValidationError>()

    private val fileNameStem: String = sourcePath
        .substringAfterLast('/')
        .substringAfterLast('\\')
        .removeSuffix(".kt")
    private val facadeClassName: String =
        if (fileNameStem.isEmpty()) "" else "${fileNameStem.replaceFirstChar { it.uppercaseChar() }}Kt"

    fun parseFile(): SingleFileCleanNamingResult {
        while (!isAtEnd()) {
            when {
                current().kind == TokenKind.AT &&
                    peek(1).kind == TokenKind.IDENTIFIER &&
                    peek(1).text == "file" &&
                    peek(2).kind == TokenKind.COLON -> {
                    readSingleAnnotation()
                }
                checkIdentifier("package") -> parsePackage()
                checkIdentifier("import") -> parseImport()
                else -> parseTopLevel()
            }
        }

        val topLevelFile = if (bridgeTopLevel &&
            fileNameStem.isNotEmpty() &&
            !isExcluded(fileNameStem, facadeClassName, if (packageName.isEmpty()) facadeClassName else "$packageName.$facadeClassName") &&
            (topLevelFunctions.isNotEmpty() || topLevelProperties.isNotEmpty() || extensionProperties.isNotEmpty() || extensionFunctions.isNotEmpty())
        ) {
            TopLevelFileDecl(
                sourcePath = sourcePath,
                fileNameStem = fileNameStem,
                packageName = packageName,
                functions = topLevelFunctions,
                properties = topLevelProperties,
                hasUnbridgedPublicMembers = hasUnbridgedPublicTopLevel,
                extensionProperties = extensionProperties,
                extensionFunctions = extensionFunctions,
                imports = imports.toMap(),
                wildcardImports = wildcardImports.toSet(),
            )
        } else {
            null
        }

        return SingleFileCleanNamingResult(
            typeRenames = typeRenames,
            memberPropertyRenames = memberPropertyRenames,
            memberFunctionRenames = memberFunctionRenames,
            topLevelSuspendFunctionRenames = topLevelSuspendFunctionRenames,
            extensionSuspendFunctionRenames = extensionSuspendFunctionRenames,
            topLevelFile = topLevelFile,
            knownTypeFqNames = knownTypeFqNames,
            swiftNameCount = swiftNameCount,
            errors = errors,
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
                current().kind == TokenKind.STAR -> { parts += "*"; advance() }
                current().kind == TokenKind.IDENTIFIER -> { parts += current().text; advance() }
                else -> advance()
            }
        }
        if (current().kind == TokenKind.SEMICOLON) advance()
        if (parts.isNotEmpty()) {
            if (parts.last() == "*") {
                wildcardImports += parts.dropLast(1).joinToString(".")
            } else {
                imports[alias ?: parts.last()] = parts.joinToString(".")
            }
        }
    }

    private fun parseTopLevel() {
        val (annotations, modifiers) = readAnnotationsAndModifiers()
        if (isAtEnd() || current().kind == TokenKind.RBRACE) return
        val swiftNameAnn = findSwiftNameAnnotation(annotations)

        when {
            checkIdentifier("class") -> parseTypeDecl(
                isInterface = false,
                isObject = false,
                modifiers = modifiers,
                swiftNameAnn = swiftNameAnn,
                enclosingNames = emptyList(),
            )
            checkIdentifier("interface") -> parseTypeDecl(
                isInterface = true,
                isObject = false,
                modifiers = modifiers,
                swiftNameAnn = swiftNameAnn,
                enclosingNames = emptyList(),
            )
            checkIdentifier("object") -> {
                if (peek(1).kind == TokenKind.COLON || peek(1).kind == TokenKind.LBRACE) {
                    advance()
                    skipUntilBodyAndSkipBody()
                } else {
                    parseTypeDecl(
                        isInterface = false,
                        isObject = true,
                        modifiers = modifiers,
                        swiftNameAnn = swiftNameAnn,
                        enclosingNames = emptyList(),
                    )
                }
            }
            checkIdentifier("fun") -> parseTopLevelFunction(modifiers, swiftNameAnn)
            checkIdentifier("val") || checkIdentifier("var") -> parseTopLevelProperty(modifiers, swiftNameAnn)
            checkIdentifier("typealias") -> skipRestOfProperty()
            else -> {
                if (current().kind == TokenKind.LBRACE) skipBalanced(TokenKind.LBRACE, TokenKind.RBRACE)
                else advance()
            }
        }
    }

    private fun parseTopLevelFunction(
        modifiers: Set<String>,
        swiftNameAnn: ParsedAnnotation?,
    ) {
        val startLine = swiftNameAnn?.line ?: current().line
        advance() // fun
        val isPublic = visibilityOf(modifiers) == Visibility.PUBLIC
        val isSuspend = "suspend" in modifiers
        val isInline = "inline" in modifiers
        val isExpect = "expect" in modifiers
        val isOperatorOrInfix = "operator" in modifiers || "infix" in modifiers
        val typeParamsStart = idx
        val isGenericFun = current().kind == TokenKind.LT
        if (isGenericFun) skipBalanced(TokenKind.LT, TokenKind.GT)
        val typeParamTokens = tokens.subList(typeParamsStart, idx)

        // Extension function (`fun Foo.bar(...)`, `fun Foo?.bar(...)`, or `fun <T> Foo<T>.bar(...)`)
        if (current().kind != TokenKind.IDENTIFIER ||
            peek(1).kind == TokenKind.DOT ||
            peek(1).kind == TokenKind.LT ||
            peek(1).kind == TokenKind.QUESTION
        ) {
            if (isPublic) hasUnbridgedPublicTopLevel = true
            val extHeader = parseExtensionReceiverAndName()
            if (extHeader == null || current().kind != TokenKind.LPAREN) {
                if (swiftNameAnn != null) {
                    swiftNameCount++
                    errors += SwiftNameValidationError(
                        sourcePath = sourcePath,
                        line = startLine,
                        targetName = "<extension function>",
                        reason = "@SwiftName could not parse extension function declaration",
                    )
                }
                skipRestOfFunction()
                return
            }
            val (receiverBaseName, receiverArgs, receiverIsNullable, extFunName) = extHeader
            val extParams = parseFunctionParams()
            val extReturnType = if (current().kind == TokenKind.COLON) {
                advance()
                parseTypeRef()
            } else {
                null
            }
            val hasWhereClause = checkIdentifier("where")
            val isExprBodyWithoutReturnType = extReturnType == null && current().kind == TokenKind.EQUALS
            skipRestOfFunction()

            var parsedCustomName: ParsedSwiftFunctionName? = null
            if (swiftNameAnn != null) {
                swiftNameCount++
                val unbridgeableReason = when {
                    !isPublic -> "function must be public (found: ${visibilityOf(modifiers).name.lowercase()})"
                    isSuspend && !allowSuspendSwiftName -> "@SwiftName is not supported on suspend functions"
                    isInline -> "@SwiftName is not supported on inline functions"
                    else -> null
                }
                if (unbridgeableReason != null) {
                    errors += SwiftNameValidationError(sourcePath, startLine, "$receiverBaseName.$extFunName", unbridgeableReason)
                    return
                }
                val raw = swiftNameAnn.stringArg
                if (raw == null) {
                    errors += SwiftNameValidationError(
                        sourcePath,
                        startLine,
                        "$receiverBaseName.$extFunName",
                        "@SwiftName requires a string literal argument",
                    )
                    return
                }
                val (parsed, err) = CleanNamingParser.parseAndValidateFunctionName(raw, extParams.size)
                if (err != null) {
                    errors += SwiftNameValidationError(sourcePath, startLine, "$receiverBaseName.$extFunName", err)
                    return
                }
                parsedCustomName = parsed
            }

            if (isSuspend) {
                if (parsedCustomName != null) {
                    val receiverKey = if (receiverIsNullable) "$receiverBaseName?" else receiverBaseName
                    extensionSuspendFunctionRenames["$fileNameStem:$receiverKey" to extFunName] = parsedCustomName
                }
                return
            }

            if (!isPublic || isInline || isExpect || isOperatorOrInfix || isExprBodyWithoutReturnType) return
            if (typeParamTokens.any { it.kind == TokenKind.COLON } || hasWhereClause) return
            val typeParams = typeParamTokens.filter { it.kind == TokenKind.IDENTIFIER }.map { it.text }.toSet()
            val appliesToAllReceivers = receiverArgs.all { it.isStarProjection || (it.name in typeParams && !it.isNullable) } &&
                receiverArgs.filterNot { it.isStarProjection }.let { args -> args.distinctBy { it.name }.size == args.size } &&
                typeParams.all { tp -> receiverArgs.any { !it.isStarProjection && it.name == tp } }
            if (!appliesToAllReceivers) return
            if (extReturnType != null && (isFlowOrFunction(extReturnType) || extReturnType.isStarProjection || KotlinObjCNaming.containsTypeParam(extReturnType, typeParams))) return
            if (extParams.any { isFlowOrFunction(it.type) || it.type.isStarProjection || KotlinObjCNaming.containsTypeParam(it.type, typeParams) }) return

            val fqExtFun = if (packageName.isEmpty()) extFunName else "$packageName.$extFunName"
            if (isExcluded(extFunName, "$receiverBaseName.$extFunName", fqExtFun)) return

            val receiverParts = receiverBaseName.split('.')
            extensionFunctions += ExtensionFunctionDecl(
                receiverName = receiverBaseName,
                importedReceiverFqName = imports[receiverParts.first()]?.let {
                    (listOf(it) + receiverParts.drop(1)).joinToString(".")
                },
                receiverIsNullable = receiverIsNullable,
                name = extFunName,
                params = extParams,
                returnType = extReturnType?.takeUnless { it.name == "Unit" && !it.isNullable },
                swiftName = parsedCustomName,
            )
            return
        }

        val funName = current().text
        advance()
        if (current().kind != TokenKind.LPAREN) {
            if (isPublic) hasUnbridgedPublicTopLevel = true
            skipRestOfFunction()
            return
        }

        val params = parseFunctionParams()
        val returnType = if (current().kind == TokenKind.COLON) {
            advance()
            parseTypeRef()
        } else {
            null
        }
        skipRestOfFunction()

        val fqFun = if (packageName.isEmpty()) funName else "$packageName.$funName"
        val excluded = isExcluded(funName, funName, fqFun) ||
            isExcluded(fileNameStem, facadeClassName, if (packageName.isEmpty()) facadeClassName else "$packageName.$facadeClassName")

        if (swiftNameAnn != null) {
            swiftNameCount++
            val unbridgeableReason = when {
                !isPublic -> "function must be public (found: ${visibilityOf(modifiers).name.lowercase()})"
                isSuspend && !allowSuspendSwiftName -> "@SwiftName is not supported on suspend functions"
                isGenericFun -> "@SwiftName is not supported on generic functions"
                isInline -> "@SwiftName is not supported on inline functions"
                else -> null
            }
            if (unbridgeableReason != null) {
                errors += SwiftNameValidationError(sourcePath, startLine, funName, unbridgeableReason)
                if (isPublic) hasUnbridgedPublicTopLevel = true
                return
            }
        }

        if (!isPublic) return

        val hasUnsupportedTypes = (returnType != null && (isFlowOrFunction(returnType) || returnType.isStarProjection)) ||
            params.any { isFlowOrFunction(it.type) || it.type.isStarProjection }

        if (isSuspend) {
            if (swiftNameAnn != null) {
                val raw = swiftNameAnn.stringArg
                if (raw == null) {
                    errors += SwiftNameValidationError(
                        sourcePath,
                        startLine,
                        funName,
                        "@SwiftName requires a string literal argument",
                    )
                } else {
                    val (parsed, err) = CleanNamingParser.parseAndValidateFunctionName(raw, params.size)
                    if (err != null) {
                        errors += SwiftNameValidationError(sourcePath, startLine, funName, err)
                    } else if (parsed != null) {
                        topLevelSuspendFunctionRenames[fileNameStem to funName] = parsed
                    }
                }
            }
            val suspendHasUnsupported = (returnType != null && (returnType.name == "Function" || returnType.isStarProjection)) ||
                params.any { it.type.name == "Function" || it.type.isStarProjection }
            if (!bridgeSuspendTopLevel || isGenericFun || isInline || isExpect || isOperatorOrInfix || suspendHasUnsupported || excluded) {
                hasUnbridgedPublicTopLevel = true
            }
            return
        }

        if (isGenericFun || isInline || isExpect || isOperatorOrInfix || hasUnsupportedTypes || excluded) {
            hasUnbridgedPublicTopLevel = true
            return
        }

        val parsedCustomName: ParsedSwiftFunctionName? = if (swiftNameAnn != null) {
            val raw = swiftNameAnn.stringArg
            if (raw == null) {
                errors += SwiftNameValidationError(
                    sourcePath,
                    startLine,
                    funName,
                    "@SwiftName requires a string literal argument",
                )
                return
            }
            val (parsed, err) = CleanNamingParser.parseAndValidateFunctionName(raw, params.size)
            if (err != null) {
                errors += SwiftNameValidationError(sourcePath, startLine, funName, err)
                return
            }
            parsed
        } else {
            null
        }

        topLevelFunctions += TopLevelFunctionDecl(
            name = funName,
            params = params,
            returnType = returnType?.takeUnless { it.name == "Unit" && !it.isNullable },
            swiftName = parsedCustomName,
        )
    }

    private fun parseTopLevelProperty(
        modifiers: Set<String>,
        swiftNameAnn: ParsedAnnotation?,
    ) {
        val startLine = swiftNameAnn?.line ?: current().line
        val isVar = checkIdentifier("var")
        advance() // val / var
        val isPublic = visibilityOf(modifiers) == Visibility.PUBLIC
        val isConst = "const" in modifiers
        val isExpect = "expect" in modifiers

        val typeParamsStart = idx
        if (current().kind == TokenKind.LT) skipBalanced(TokenKind.LT, TokenKind.GT)
        val typeParamTokens = tokens.subList(typeParamsStart, idx)
        // Extension property (`val Foo.bar: String`, `val Foo?.bar: String`)
        if (current().kind != TokenKind.IDENTIFIER ||
            peek(1).kind == TokenKind.DOT ||
            peek(1).kind == TokenKind.LT ||
            peek(1).kind == TokenKind.QUESTION
        ) {
            // The receiver's `*Kt` facade stays visible: extensions on types that aren't Swift enums are only there.
            if (isPublic) hasUnbridgedPublicTopLevel = true
            val property = parseExtensionProperty(typeParamTokens)
            skipRestOfProperty()
            var customPropName: String? = null
            if (swiftNameAnn != null) {
                swiftNameCount++
                val target = property?.let { "${it.receiverName}.${it.name}" } ?: "<extension property>"
                val raw = swiftNameAnn.stringArg
                when {
                    !isPublic -> errors += SwiftNameValidationError(
                        sourcePath,
                        startLine,
                        target,
                        "property must be public (found: ${visibilityOf(modifiers).name.lowercase()})",
                    )
                    raw == null -> errors += SwiftNameValidationError(
                        sourcePath,
                        startLine,
                        target,
                        "@SwiftName requires a string literal argument",
                    )
                    else -> {
                        val err = CleanNamingParser.validateSimpleIdentifier(raw)
                        if (err != null) {
                            errors += SwiftNameValidationError(sourcePath, startLine, target, err)
                        } else {
                            customPropName = raw.trim()
                        }
                    }
                }
            }
            if (property != null && isPublic && !isVar && !isExpect) {
                val fqProp = if (packageName.isEmpty()) property.name else "$packageName.${property.name}"
                if (!isExcluded(property.name, "${property.receiverName}.${property.name}", fqProp)) {
                    extensionProperties += if (customPropName != null) property.copy(swiftName = customPropName) else property
                }
            }
            return
        }

        val propName = current().text
        advance()
        val typeRef = if (current().kind == TokenKind.COLON) {
            advance()
            parseTypeRef()
        } else {
            null
        }
        val hasRestrictedSetter = skipRestOfProperty()

        val fqProp = if (packageName.isEmpty()) propName else "$packageName.$propName"
        val excluded = isExcluded(propName, propName, fqProp) ||
            isExcluded(fileNameStem, facadeClassName, if (packageName.isEmpty()) facadeClassName else "$packageName.$facadeClassName")

        if (swiftNameAnn != null) {
            swiftNameCount++
            if (!isPublic) {
                errors += SwiftNameValidationError(
                    sourcePath,
                    startLine,
                    propName,
                    "property must be public (found: ${visibilityOf(modifiers).name.lowercase()})",
                )
                return
            }
            if (typeRef == null) {
                errors += SwiftNameValidationError(
                    sourcePath,
                    startLine,
                    propName,
                    "top-level property with @SwiftName must declare an explicit type",
                )
                hasUnbridgedPublicTopLevel = true
                return
            }
            val raw = swiftNameAnn.stringArg
            if (raw == null) {
                errors += SwiftNameValidationError(
                    sourcePath,
                    startLine,
                    propName,
                    "@SwiftName requires a string literal argument",
                )
                return
            }
            CleanNamingParser.validateSimpleIdentifier(raw)?.let { err ->
                errors += SwiftNameValidationError(sourcePath, startLine, propName, err)
                return
            }
        }

        if (!isPublic) return

        // Top-level properties without an explicit type (e.g. `val presentationModule = module { ... }`)
        // or with Flow/Function types are left untouched on their *Kt facade.
        if (typeRef == null || isExpect || isFlowOrFunction(typeRef) || typeRef.isStarProjection || excluded) {
            hasUnbridgedPublicTopLevel = true
            return
        }

        topLevelProperties += TopLevelPropertyDecl(
            name = propName,
            type = typeRef,
            isMutable = isVar && !isConst && !hasRestrictedSetter,
            swiftName = swiftNameAnn?.stringArg?.trim(),
        )
    }

    /**
     * Reads `Receiver<*>.name: Type` or `Receiver?.name: Type`. Returns `null` unless it applies to every
     * instantiation of the receiver and has an explicit type that doesn't depend on the receiver's type arguments.
     */
    private fun parseExtensionProperty(typeParamTokens: List<Token>): ExtensionPropertyDecl? {
        // A bounded type parameter (`<T : Foo>`) restricts the receiver.
        if (typeParamTokens.any { it.kind == TokenKind.COLON }) return null
        val typeParams = typeParamTokens.filter { it.kind == TokenKind.IDENTIFIER }.map { it.text }.toSet()

        val parts = mutableListOf<String>()
        var receiverArgs = emptyList<KotlinTypeRef>()
        var receiverIsNullable = false
        while (current().kind == TokenKind.IDENTIFIER) {
            parts += current().text
            advance()
            if (current().kind == TokenKind.LT) {
                if (receiverArgs.isNotEmpty()) return null
                advance()
                val args = mutableListOf<KotlinTypeRef>()
                while (!isAtEnd() && current().kind != TokenKind.GT) {
                    args += parseTypeRef() ?: return null
                    if (current().kind == TokenKind.COMMA) advance()
                }
                if (current().kind == TokenKind.GT) advance()
                receiverArgs = args
            }
            if (current().kind == TokenKind.QUESTION) {
                while (current().kind == TokenKind.QUESTION) {
                    receiverIsNullable = true
                    advance()
                }
            }
            if (current().kind != TokenKind.DOT) break
            advance()
        }
        if (parts.size < 2 || current().kind != TokenKind.COLON) return null
        advance()
        val type = parseTypeRef() ?: return null
        // A `where` clause constrains the receiver's type parameters just like inline `<T : Foo>`.
        if (typeParams.isNotEmpty() && checkIdentifier("where")) return null

        val appliesToAllReceivers = receiverArgs.all { it.isStarProjection || (it.name in typeParams && !it.isNullable) } &&
            receiverArgs.filterNot { it.isStarProjection }.let { args -> args.distinctBy { it.name }.size == args.size }
        if (!appliesToAllReceivers || isFlowOrFunction(type) || KotlinObjCNaming.containsTypeParam(type, typeParams)) return null

        val receiver = parts.dropLast(1)
        return ExtensionPropertyDecl(
            receiverName = receiver.joinToString("."),
            importedReceiverFqName = imports[receiver.first()]?.let { (listOf(it) + receiver.drop(1)).joinToString(".") },
            receiverIsNullable = receiverIsNullable,
            name = parts.last(),
            type = type,
        )
    }

    private fun parseTypeDecl(
        isInterface: Boolean,
        isObject: Boolean,
        modifiers: Set<String>,
        swiftNameAnn: ParsedAnnotation?,
        enclosingNames: List<String>,
    ) {
        val declLine = swiftNameAnn?.line ?: current().line
        advance() // class / interface / object
        val isCompanion = "companion" in modifiers
        val name = if (current().kind == TokenKind.IDENTIFIER) {
            current().text.also { advance() }
        } else if (isCompanion) {
            "Companion"
        } else {
            return
        }

        if (current().kind == TokenKind.LT) {
            skipBalanced(TokenKind.LT, TokenKind.GT)
        }

        val relativeQualified = (enclosingNames + name).joinToString(".")
        val fqName = if (packageName.isEmpty()) relativeQualified else "$packageName.$relativeQualified"
        if (!isCompanion) knownTypeFqNames += fqName
        val visibility = visibilityOf(modifiers)
        val isSealed = "sealed" in modifiers
        val isEnum = "enum" in modifiers
        val isAnnotation = "annotation" in modifiers
        val excluded = isExcluded(name, relativeQualified, fqName)

        if (swiftNameAnn != null && !excluded) {
            swiftNameCount++
            val kindError = when {
                visibility != Visibility.PUBLIC ->
                    "type must be public (found: ${visibility.name.lowercase()})"
                isCompanion ->
                    "@SwiftName is not supported on companion objects"
                isAnnotation ->
                    "@SwiftName is not supported on annotation classes"
                else -> null
            }
            if (kindError != null) {
                errors += SwiftNameValidationError(sourcePath, declLine, relativeQualified, kindError)
            } else {
                val raw = swiftNameAnn.stringArg
                if (raw == null) {
                    errors += SwiftNameValidationError(
                        sourcePath,
                        declLine,
                        relativeQualified,
                        "@SwiftName requires a string literal argument",
                    )
                } else {
                    val err = CleanNamingParser.validateSimpleIdentifier(raw)
                    if (err != null) {
                        errors += SwiftNameValidationError(sourcePath, declLine, relativeQualified, err)
                    } else {
                        typeRenames += SwiftTypeRename(
                            simpleName = name,
                            packageName = packageName,
                            enclosingNames = enclosingNames,
                            swiftName = raw.trim(),
                            isInterface = isInterface,
                            isSealed = isSealed,
                            isEnum = isEnum,
                        )
                    }
                }
            }
        }

        if (!isInterface && !isObject) {
            parsePrimaryConstructorMemberRenames(fqName, relativeQualified, excluded)
        }

        if (current().kind == TokenKind.COLON) {
            advance()
            skipSupertypeList()
        }

        if (checkIdentifier("where")) {
            advance()
            while (!isAtEnd() && current().kind != TokenKind.LBRACE && current().kind != TokenKind.RBRACE) {
                if (isDeclarationStart()) break
                advance()
            }
        }

        if (current().kind == TokenKind.LBRACE) {
            advance() // {
            if (isEnum) {
                skipEnumEntriesUntilSemicolon()
            }
            val nestedScope = enclosingNames + name
            while (!isAtEnd() && current().kind != TokenKind.RBRACE) {
                val (memberAnns, memberMods) = readAnnotationsAndModifiers()
                if (isAtEnd() || current().kind == TokenKind.RBRACE) break
                val memberSwiftName = findSwiftNameAnnotation(memberAnns)

                when {
                    checkIdentifier("class") -> parseTypeDecl(
                        isInterface = false,
                        isObject = false,
                        modifiers = memberMods,
                        swiftNameAnn = memberSwiftName,
                        enclosingNames = nestedScope,
                    )
                    checkIdentifier("interface") -> parseTypeDecl(
                        isInterface = true,
                        isObject = false,
                        modifiers = memberMods,
                        swiftNameAnn = memberSwiftName,
                        enclosingNames = nestedScope,
                    )
                    checkIdentifier("object") -> {
                        if (peek(1).kind == TokenKind.COLON || peek(1).kind == TokenKind.LBRACE) {
                            advance()
                            skipUntilBodyAndSkipBody()
                        } else {
                            parseTypeDecl(
                                isInterface = false,
                                isObject = true,
                                modifiers = memberMods,
                                swiftNameAnn = memberSwiftName,
                                enclosingNames = nestedScope,
                            )
                        }
                    }
                    checkIdentifier("val") || checkIdentifier("var") -> {
                        parseMemberPropertyRename(fqName, relativeQualified, memberMods, memberSwiftName, excluded || isCompanion)
                    }
                    checkIdentifier("fun") -> {
                        parseMemberFunctionRename(fqName, relativeQualified, memberMods, memberSwiftName, excluded || isCompanion)
                    }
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

    private fun parsePrimaryConstructorMemberRenames(
        ownerFqName: String,
        ownerDisplayName: String,
        ownerExcluded: Boolean,
    ) {
        val savedIdx = idx
        skipAnnotationsOnly()
        while (current().kind == TokenKind.IDENTIFIER && current().text in VISIBILITY_MODIFIERS) advance()
        if (checkIdentifier("constructor")) advance()
        if (current().kind != TokenKind.LPAREN) {
            idx = savedIdx
            return
        }

        advance() // (
        while (!isAtEnd() && current().kind != TokenKind.RPAREN) {
            val anns = readAnnotations()
            val swiftNameAnn = findSwiftNameAnnotation(anns)
            val mods = mutableSetOf<String>()
            while (current().kind == TokenKind.IDENTIFIER && current().text in PARAM_MODIFIERS) {
                mods += current().text
                advance()
            }
            val isProp = if (checkIdentifier("val") || checkIdentifier("var")) {
                advance()
                true
            } else {
                false
            }
            if (current().kind != TokenKind.IDENTIFIER) {
                skipToNextParamOrEnd()
                continue
            }
            val propName = current().text
            advance()
            if (current().kind == TokenKind.COLON) {
                advance()
                parseTypeRef()
            }
            if (current().kind == TokenKind.EQUALS) {
                advance()
                skipToNextParamOrEnd()
            }

            if (swiftNameAnn != null && !ownerExcluded) {
                swiftNameCount++
                val target = "$ownerDisplayName.$propName"
                if (!isProp) {
                    errors += SwiftNameValidationError(
                        sourcePath,
                        swiftNameAnn.line,
                        target,
                        "@SwiftName can only be applied to properties ('val'/'var'), not plain constructor parameters",
                    )
                } else if (visibilityOf(mods) != Visibility.PUBLIC) {
                    errors += SwiftNameValidationError(
                        sourcePath,
                        swiftNameAnn.line,
                        target,
                        "property must be public (found: ${visibilityOf(mods).name.lowercase()})",
                    )
                } else {
                    val raw = swiftNameAnn.stringArg
                    if (raw == null) {
                        errors += SwiftNameValidationError(
                            sourcePath,
                            swiftNameAnn.line,
                            target,
                            "@SwiftName requires a string literal argument",
                        )
                    } else {
                        val err = CleanNamingParser.validateSimpleIdentifier(raw)
                        if (err != null) {
                            errors += SwiftNameValidationError(sourcePath, swiftNameAnn.line, target, err)
                        } else {
                            memberPropertyRenames[ownerFqName to propName] = raw.trim()
                        }
                    }
                }
            }
            if (current().kind == TokenKind.COMMA) advance()
        }
        if (current().kind == TokenKind.RPAREN) advance()
    }

    private fun parseMemberPropertyRename(
        ownerFqName: String,
        ownerDisplayName: String,
        modifiers: Set<String>,
        swiftNameAnn: ParsedAnnotation?,
        ownerExcluded: Boolean,
    ) {
        advance() // val / var
        if (current().kind == TokenKind.LT) skipBalanced(TokenKind.LT, TokenKind.GT)
        if (current().kind != TokenKind.IDENTIFIER || peek(1).kind == TokenKind.DOT || peek(1).kind == TokenKind.LT) {
            if (swiftNameAnn != null && !ownerExcluded) {
                swiftNameCount++
                errors += SwiftNameValidationError(
                    sourcePath,
                    swiftNameAnn.line,
                    ownerDisplayName,
                    "@SwiftName is not supported on member extension properties",
                )
            }
            skipRestOfProperty()
            return
        }
        val propName = current().text
        advance()
        if (current().kind == TokenKind.COLON) {
            advance()
            parseTypeRef()
        }
        skipRestOfProperty()

        if (swiftNameAnn != null && !ownerExcluded) {
            swiftNameCount++
            val target = "$ownerDisplayName.$propName"
            if (visibilityOf(modifiers) != Visibility.PUBLIC) {
                errors += SwiftNameValidationError(
                    sourcePath,
                    swiftNameAnn.line,
                    target,
                    "property must be public (found: ${visibilityOf(modifiers).name.lowercase()})",
                )
                return
            }
            val raw = swiftNameAnn.stringArg
            if (raw == null) {
                errors += SwiftNameValidationError(
                    sourcePath,
                    swiftNameAnn.line,
                    target,
                    "@SwiftName requires a string literal argument",
                )
                return
            }
            val err = CleanNamingParser.validateSimpleIdentifier(raw)
            if (err != null) {
                errors += SwiftNameValidationError(sourcePath, swiftNameAnn.line, target, err)
                return
            }
            memberPropertyRenames[ownerFqName to propName] = raw.trim()
        }
    }

    private fun parseMemberFunctionRename(
        ownerFqName: String,
        ownerDisplayName: String,
        modifiers: Set<String>,
        swiftNameAnn: ParsedAnnotation?,
        ownerExcluded: Boolean,
    ) {
        advance() // fun
        val isGenericFun = current().kind == TokenKind.LT
        if (isGenericFun) skipBalanced(TokenKind.LT, TokenKind.GT)
        if (current().kind != TokenKind.IDENTIFIER || peek(1).kind == TokenKind.DOT || peek(1).kind == TokenKind.LT) {
            if (swiftNameAnn != null && !ownerExcluded) {
                swiftNameCount++
                errors += SwiftNameValidationError(
                    sourcePath,
                    swiftNameAnn.line,
                    ownerDisplayName,
                    "@SwiftName is not supported on member extension functions",
                )
            }
            skipRestOfFunction()
            return
        }
        val funName = current().text
        advance()
        if (current().kind != TokenKind.LPAREN) {
            skipRestOfFunction()
            return
        }
        val params = parseFunctionParams()
        if (current().kind == TokenKind.COLON) {
            advance()
            parseTypeRef()
        }
        skipRestOfFunction()

        if (swiftNameAnn != null && !ownerExcluded) {
            swiftNameCount++
            val target = "$ownerDisplayName.$funName"
            val modError = when {
                visibilityOf(modifiers) != Visibility.PUBLIC ->
                    "function must be public (found: ${visibilityOf(modifiers).name.lowercase()})"
                "suspend" in modifiers && !allowSuspendSwiftName ->
                    "@SwiftName is not supported on suspend functions"
                isGenericFun ->
                    "@SwiftName is not supported on generic functions"
                "override" in modifiers ->
                    "@SwiftName is not supported on override functions (annotate the base declaration instead)"
                else -> null
            }
            if (modError != null) {
                errors += SwiftNameValidationError(sourcePath, swiftNameAnn.line, target, modError)
                return
            }
            val raw = swiftNameAnn.stringArg
            if (raw == null) {
                errors += SwiftNameValidationError(
                    sourcePath,
                    swiftNameAnn.line,
                    target,
                    "@SwiftName requires a string literal argument",
                )
                return
            }
            val (parsed, err) = CleanNamingParser.parseAndValidateFunctionName(raw, params.size)
            if (err != null) {
                errors += SwiftNameValidationError(sourcePath, swiftNameAnn.line, target, err)
                return
            }
            if (parsed != null) {
                memberFunctionRenames[ownerFqName to funName] = parsed
            }
        }
    }

    private fun findSwiftNameAnnotation(annotations: List<ParsedAnnotation>): ParsedAnnotation? =
        annotations.firstOrNull { ann ->
            if (ann.name == annotationName) return@firstOrNull true
            val simple = ann.name.substringAfterLast('.')
            if (!isFqnConfig) {
                if (simple == expectedSimple) return@firstOrNull true
                val resolved = imports[ann.name]
                resolved != null && resolved.substringAfterLast('.') == expectedSimple
            } else {
                val resolved = imports[ann.name]
                resolved == annotationName ||
                    (packageName.isNotEmpty() && "$packageName.${ann.name}" == annotationName)
            }
        }

    private fun isExcluded(simple: String, relativeQualified: String, fqName: String): Boolean =
        simple in exclude || relativeQualified in exclude || fqName in exclude

    private fun isFlowOrFunction(typeRef: KotlinTypeRef): Boolean {
        val simple = typeRef.name.substringAfterLast('.')
        return simple in UNSUPPORTED_TOP_LEVEL_TYPES
    }

    private fun readAnnotationsAndModifiers(): Pair<List<ParsedAnnotation>, Set<String>> {
        val anns = mutableListOf<ParsedAnnotation>()
        val mods = mutableSetOf<String>()
        while (!isAtEnd()) {
            if (current().kind == TokenKind.AT) {
                anns += readSingleAnnotation()
                continue
            }
            if (current().kind == TokenKind.IDENTIFIER && current().text in ALL_MODIFIERS) {
                if (current().text == "fun" && peek(1).text != "interface") break
                mods += current().text
                advance()
            } else {
                break
            }
        }
        return anns to mods
    }

    private fun readAnnotations(): List<ParsedAnnotation> {
        val anns = mutableListOf<ParsedAnnotation>()
        while (!isAtEnd() && current().kind == TokenKind.AT) {
            anns += readSingleAnnotation()
        }
        return anns
    }

    private fun readSingleAnnotation(): ParsedAnnotation {
        val line = current().line
        advance() // @
        if (current().kind == TokenKind.IDENTIFIER && peek(1).kind == TokenKind.COLON) {
            advance() // use-site target (e.g. get, field, file)
            advance() // :
        }
        if (current().kind == TokenKind.LBRACKET) {
            skipBalanced(TokenKind.LBRACKET, TokenKind.RBRACKET)
            return ParsedAnnotation("", null, false, line)
        }
        val parts = mutableListOf<String>()
        if (current().kind == TokenKind.IDENTIFIER) {
            parts += current().text
            advance()
            while (current().kind == TokenKind.DOT && peek(1).kind == TokenKind.IDENTIFIER) {
                advance()
                parts += current().text
                advance()
            }
        }
        if (current().kind == TokenKind.LT) skipBalanced(TokenKind.LT, TokenKind.GT)

        var stringArg: String? = null
        var hasRawArg = false
        if (current().kind == TokenKind.LPAREN) {
            advance() // (
            var depth = 1
            val argTokens = mutableListOf<Token>()
            while (!isAtEnd() && depth > 0) {
                when (current().kind) {
                    TokenKind.LPAREN -> { depth++; argTokens += current(); advance() }
                    TokenKind.RPAREN -> {
                        depth--
                        if (depth > 0) argTokens += current()
                        advance()
                    }
                    else -> { argTokens += current(); advance() }
                }
            }
            hasRawArg = argTokens.isNotEmpty()
            stringArg = extractSingleStringArg(argTokens)
        }
        return ParsedAnnotation(parts.joinToString("."), stringArg, hasRawArg, line)
    }

    private fun extractSingleStringArg(argTokens: List<Token>): String? {
        val trimmed = if (argTokens.size == 3 &&
            argTokens[0].kind == TokenKind.IDENTIFIER &&
            argTokens[0].text == "value" &&
            argTokens[1].kind == TokenKind.EQUALS
        ) {
            listOf(argTokens[2])
        } else {
            argTokens
        }
        if (trimmed.size != 1 || trimmed[0].kind != TokenKind.STRING) return null
        val lit = trimmed[0].text
        if (lit.startsWith("\"\"\"") && lit.endsWith("\"\"\"") && lit.length >= 6) {
            return lit.substring(3, lit.length - 3)
        }
        if (lit.length >= 2 && lit.startsWith('"') && lit.endsWith('"')) {
            return lit.substring(1, lit.length - 1)
                .replace("\\\"", "\"")
                .replace("\\\\", "\\")
        }
        return null
    }

    private fun skipAnnotationsOnly() {
        while (!isAtEnd() && current().kind == TokenKind.AT) {
            readSingleAnnotation()
        }
    }

    private data class ParsedExtensionFunHeader(
        val receiverName: String,
        val receiverArgs: List<KotlinTypeRef>,
        val receiverIsNullable: Boolean,
        val funName: String,
    )

    private fun parseExtensionReceiverAndName(): ParsedExtensionFunHeader? {
        if (current().kind != TokenKind.IDENTIFIER) return null
        val nameParts = mutableListOf<String>()
        val typeArgs = mutableListOf<KotlinTypeRef>()
        var isNullable = false
        while (!isAtEnd() && current().kind == TokenKind.IDENTIFIER) {
            if (nameParts.isNotEmpty() && peek(1).kind == TokenKind.LPAREN) {
                val funName = current().text
                advance()
                return ParsedExtensionFunHeader(nameParts.joinToString("."), typeArgs, isNullable, funName)
            }
            nameParts += current().text
            advance()
            if (current().kind == TokenKind.LT) {
                advance() // <
                while (!isAtEnd() && current().kind != TokenKind.GT) {
                    typeArgs += parseTypeRef() ?: return null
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
                return ParsedExtensionFunHeader(nameParts.joinToString("."), typeArgs, isNullable, funName)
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
                return ParsedExtensionFunHeader(nameParts.joinToString("."), typeArgs, isNullable, funName)
            }
            if (current().kind == TokenKind.DOT) {
                advance()
            } else {
                return null
            }
        }
        return null
    }

    private fun parseFunctionParams(): List<SealedFunctionParam> {
        advance() // (
        val params = mutableListOf<SealedFunctionParam>()
        while (!isAtEnd() && current().kind != TokenKind.RPAREN) {
            skipAnnotationsOnly()
            while (current().kind == TokenKind.IDENTIFIER && current().text in PARAM_MODIFIERS) advance()
            if (current().kind != TokenKind.IDENTIFIER) {
                skipToNextParamOrEnd()
                continue
            }
            val pName = current().text
            advance()
            val pType = if (current().kind == TokenKind.COLON) { advance(); parseTypeRef() } else null
            val defaultExpr = if (current().kind == TokenKind.EQUALS) {
                advance()
                captureDefaultExprUntilParamEnd()
            } else {
                null
            }
            if (pType != null) {
                params += SealedFunctionParam(name = pName, type = pType, rawDefaultExpr = defaultExpr)
            }
            if (current().kind == TokenKind.COMMA) advance()
        }
        if (current().kind == TokenKind.RPAREN) advance()
        return params
    }

    private fun captureDefaultExprUntilParamEnd(): String {
        val parts = mutableListOf<Token>()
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
                else -> Unit
            }
            parts += tok
            advance()
        }
        return buildString {
            for ((i, tok) in parts.withIndex()) {
                if (i > 0) {
                    val prev = parts[i - 1]
                    val noSpace = prev.kind == TokenKind.DOT || tok.kind == TokenKind.DOT ||
                        prev.kind == TokenKind.LPAREN || tok.kind == TokenKind.RPAREN ||
                        prev.kind == TokenKind.LBRACKET || tok.kind == TokenKind.RBRACKET ||
                        (tok.kind == TokenKind.LPAREN && prev.kind == TokenKind.IDENTIFIER) ||
                        tok.kind == TokenKind.COMMA || tok.kind == TokenKind.COLON ||
                        (prev.kind == TokenKind.SYMBOL && (prev.text == "-" || prev.text == "+") && tok.kind == TokenKind.LITERAL)
                    if (!noSpace) append(' ')
                }
                append(tok.text)
            }
        }.trim()
    }

    private fun parseTypeRef(): KotlinTypeRef? {
        skipAnnotationsOnly()
        if (current().kind == TokenKind.STAR) {
            advance()
            return KotlinTypeRef("*", isStarProjection = true)
        }
        if (current().kind == TokenKind.IDENTIFIER && (current().text == "out" || current().text == "in")) advance()
        if (checkIdentifier("suspend")) advance()
        if (current().kind == TokenKind.LPAREN) {
            skipBalanced(TokenKind.LPAREN, TokenKind.RPAREN)
            if (current().kind == TokenKind.ARROW) { advance(); parseTypeRef() }
            val nullable = if (current().kind == TokenKind.QUESTION) { advance(); true } else false
            return KotlinTypeRef("Function", isNullable = nullable)
        }
        if (current().kind != TokenKind.IDENTIFIER) return null

        val parts = mutableListOf(current().text)
        advance()
        while (current().kind == TokenKind.DOT && peek(1).kind == TokenKind.IDENTIFIER) {
            advance()
            parts += current().text
            advance()
        }
        val args = if (current().kind == TokenKind.LT) {
            advance()
            val list = mutableListOf<KotlinTypeRef>()
            while (!isAtEnd() && current().kind != TokenKind.GT) {
                val arg = parseTypeRef()
                if (arg != null) list += arg else advance()
                if (current().kind == TokenKind.COMMA) advance()
            }
            if (current().kind == TokenKind.GT) advance()
            list
        } else emptyList()

        val nullable = if (current().kind == TokenKind.QUESTION) { advance(); true } else false
        if (current().kind == TokenKind.DOT && peek(1).kind == TokenKind.LPAREN) {
            advance()
            skipBalanced(TokenKind.LPAREN, TokenKind.RPAREN)
            if (current().kind == TokenKind.ARROW) { advance(); parseTypeRef() }
            return KotlinTypeRef("Function", isNullable = nullable)
        }
        return KotlinTypeRef(parts.joinToString("."), args, nullable)
    }

    private fun skipEnumEntriesUntilSemicolon() {
        while (!isAtEnd() && current().kind != TokenKind.RBRACE) {
            when (current().kind) {
                TokenKind.SEMICOLON -> { advance(); return }
                TokenKind.LPAREN -> skipBalanced(TokenKind.LPAREN, TokenKind.RPAREN)
                TokenKind.LBRACE -> skipBalanced(TokenKind.LBRACE, TokenKind.RBRACE)
                TokenKind.LBRACKET -> skipBalanced(TokenKind.LBRACKET, TokenKind.RBRACKET)
                else -> advance()
            }
        }
    }

    private fun skipSupertypeList() {
        while (!isAtEnd()) {
            if (current().kind == TokenKind.LBRACE || current().kind == TokenKind.RBRACE || checkIdentifier("where")) break
            skipAnnotationsOnly()
            parseTypeRef() ?: break
            if (current().kind == TokenKind.LPAREN) skipBalanced(TokenKind.LPAREN, TokenKind.RPAREN)
            if (checkIdentifier("by")) {
                advance()
                while (!isAtEnd() && current().kind != TokenKind.COMMA &&
                    current().kind != TokenKind.LBRACE && current().kind != TokenKind.RBRACE && !checkIdentifier("where")
                ) {
                    if (current().kind == TokenKind.LPAREN) skipBalanced(TokenKind.LPAREN, TokenKind.RPAREN)
                    else advance()
                }
            }
            if (current().kind == TokenKind.COMMA) advance() else break
        }
    }

    private fun skipRestOfProperty(): Boolean {
        var hasRestrictedSetter = false
        while (!isAtEnd() && current().kind != TokenKind.RBRACE) {
            if (current().kind == TokenKind.EQUALS) {
                advance()
                skipExprUntilNextDecl()
                continue
            }
            if (current().kind == TokenKind.LBRACE) {
                skipBalanced(TokenKind.LBRACE, TokenKind.RBRACE)
                return hasRestrictedSetter
            }
            if (current().kind == TokenKind.IDENTIFIER &&
                current().text in setOf("private", "internal", "protected") &&
                peek(1).kind == TokenKind.IDENTIFIER && peek(1).text == "set"
            ) {
                hasRestrictedSetter = true
                advance()
                advance()
                if (current().kind == TokenKind.LPAREN) skipBalanced(TokenKind.LPAREN, TokenKind.RPAREN)
                if (current().kind == TokenKind.EQUALS) { advance(); skipExprUntilNextDecl() }
                else if (current().kind == TokenKind.LBRACE) skipBalanced(TokenKind.LBRACE, TokenKind.RBRACE)
                continue
            }
            if ((checkIdentifier("get") || checkIdentifier("set")) &&
                (peek(1).kind == TokenKind.LPAREN || peek(1).kind == TokenKind.SEMICOLON || peek(1).line > current().line)
            ) {
                advance()
                if (current().kind == TokenKind.LPAREN) skipBalanced(TokenKind.LPAREN, TokenKind.RPAREN)
                if (current().kind == TokenKind.EQUALS) { advance(); skipExprUntilNextDecl() }
                else if (current().kind == TokenKind.LBRACE) skipBalanced(TokenKind.LBRACE, TokenKind.RBRACE)
                continue
            }
            if (isDeclarationStart()) return hasRestrictedSetter
            advance()
        }
        return hasRestrictedSetter
    }

    private fun skipRestOfFunction() {
        var line = if (!isAtEnd()) current().line else -1
        while (!isAtEnd() && current().kind != TokenKind.RBRACE) {
            when (current().kind) {
                TokenKind.LBRACE -> { skipBalanced(TokenKind.LBRACE, TokenKind.RBRACE); return }
                TokenKind.EQUALS -> { advance(); skipExprUntilNextDecl(); return }
                TokenKind.LPAREN -> { skipBalanced(TokenKind.LPAREN, TokenKind.RPAREN); line = tokens[idx - 1].line }
                else -> {
                    if (current().line > line && isDeclarationStart()) return
                    line = current().line
                    advance()
                }
            }
        }
    }

    private fun skipExprUntilNextDecl() {
        var line = if (!isAtEnd()) current().line else -1
        while (!isAtEnd() && current().kind != TokenKind.RBRACE) {
            if (current().kind == TokenKind.SEMICOLON) { advance(); return }
            if (current().line > line && isDeclarationStart()) return
            when (current().kind) {
                TokenKind.LBRACE -> { skipBalanced(TokenKind.LBRACE, TokenKind.RBRACE); line = tokens[idx - 1].line }
                TokenKind.LPAREN -> { skipBalanced(TokenKind.LPAREN, TokenKind.RPAREN); line = tokens[idx - 1].line }
                TokenKind.LBRACKET -> { skipBalanced(TokenKind.LBRACKET, TokenKind.RBRACKET); line = tokens[idx - 1].line }
                else -> { line = current().line; advance() }
            }
        }
    }

    private fun skipNonTypeDeclaration() {
        val kw = current().text
        advance()
        when (kw) {
            "init" -> if (current().kind == TokenKind.LBRACE) skipBalanced(TokenKind.LBRACE, TokenKind.RBRACE)
            "constructor" -> {
                if (current().kind == TokenKind.LPAREN) skipBalanced(TokenKind.LPAREN, TokenKind.RPAREN)
                if (current().kind == TokenKind.COLON) {
                    advance()
                    if (current().kind == TokenKind.IDENTIFIER) advance()
                    if (current().kind == TokenKind.LPAREN) skipBalanced(TokenKind.LPAREN, TokenKind.RPAREN)
                }
                if (current().kind == TokenKind.LBRACE) skipBalanced(TokenKind.LBRACE, TokenKind.RBRACE)
            }
            "fun" -> skipRestOfFunction()
            else -> skipRestOfProperty()
        }
    }

    private fun skipUntilBodyAndSkipBody() {
        while (!isAtEnd() && current().kind != TokenKind.LBRACE && current().kind != TokenKind.RBRACE) {
            if (current().kind == TokenKind.LPAREN) skipBalanced(TokenKind.LPAREN, TokenKind.RPAREN)
            else advance()
        }
        if (current().kind == TokenKind.LBRACE) skipBalanced(TokenKind.LBRACE, TokenKind.RBRACE)
    }

    private fun skipToNextParamOrEnd() {
        while (!isAtEnd() && current().kind != TokenKind.COMMA && current().kind != TokenKind.RPAREN) {
            when (current().kind) {
                TokenKind.LPAREN -> skipBalanced(TokenKind.LPAREN, TokenKind.RPAREN)
                TokenKind.LBRACE -> skipBalanced(TokenKind.LBRACE, TokenKind.RBRACE)
                TokenKind.LBRACKET -> skipBalanced(TokenKind.LBRACKET, TokenKind.RBRACKET)
                else -> advance()
            }
        }
    }

    private fun skipBalanced(open: TokenKind, close: TokenKind) {
        if (current().kind != open) return
        advance()
        var depth = 1
        while (!isAtEnd() && depth > 0) {
            when (current().kind) {
                open -> { depth++; advance() }
                close -> { depth--; advance() }
                else -> advance()
            }
        }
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
        return tok.kind == TokenKind.IDENTIFIER && tok.text in DECL_START_KEYWORDS
    }

    private fun checkIdentifier(text: String): Boolean =
        current().kind == TokenKind.IDENTIFIER && current().text == text

    private fun current(): Token = tokens[idx]
    private fun peek(offset: Int): Token = tokens.getOrElse(idx + offset) { tokens.last() }
    private fun advance() { if (idx < tokens.size - 1) idx++ }
    private fun isAtEnd(): Boolean = current().kind == TokenKind.EOF

    private companion object {
        val UNSUPPORTED_TOP_LEVEL_TYPES = setOf(
            "Flow", "StateFlow", "SharedFlow", "MutableStateFlow", "MutableSharedFlow", "Function",
        )
        val VISIBILITY_MODIFIERS = setOf("public", "internal", "private", "protected")
        val ALL_MODIFIERS = setOf(
            "public", "internal", "private", "protected",
            "sealed", "data", "enum", "value", "inline", "inner",
            "open", "abstract", "final", "expect", "actual",
            "annotation", "fun", "external", "companion", "override",
            "suspend", "operator", "infix", "tailrec", "const", "lateinit",
        )
        val PARAM_MODIFIERS = setOf(
            "public", "internal", "private", "protected",
            "override", "vararg", "crossinline", "noinline",
            "open", "final", "abstract", "actual",
        )
        val DECL_START_KEYWORDS = ALL_MODIFIERS + setOf(
            "class", "interface", "object", "val", "var",
            "init", "constructor", "typealias", "package", "import",
        )
    }
}
