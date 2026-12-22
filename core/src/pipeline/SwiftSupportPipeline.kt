package com.fathy.kotlinswiftsupport.pipeline

import com.fathy.kotlinswiftsupport.PlatformBitSize
import com.fathy.kotlinswiftsupport.Settings
import com.fathy.kotlinswiftsupport.model.CleanNamingScanResult
import com.fathy.kotlinswiftsupport.model.IdentifiableValidationException
import com.fathy.kotlinswiftsupport.model.ImmutableValidationException
import com.fathy.kotlinswiftsupport.model.InterfaceDefaultsScanResult
import com.fathy.kotlinswiftsupport.model.KDocIndex
import com.fathy.kotlinswiftsupport.model.BridgedValueClassSpec
import com.fathy.kotlinswiftsupport.model.FlowOwner
import com.fathy.kotlinswiftsupport.model.KotlinEnumDecl
import com.fathy.kotlinswiftsupport.model.KotlinTypeRef
import com.fathy.kotlinswiftsupport.model.BridgedKotlinTypeMap
import com.fathy.kotlinswiftsupport.model.ObservableScanResult
import com.fathy.kotlinswiftsupport.model.ObservableType
import com.fathy.kotlinswiftsupport.model.SwiftStructScanResult
import com.fathy.kotlinswiftsupport.model.SwiftStructValidationException
import com.fathy.kotlinswiftsupport.model.ObservableValidationException
import com.fathy.kotlinswiftsupport.model.SealedEnumValidationException
import com.fathy.kotlinswiftsupport.model.SealedHierarchy
import com.fathy.kotlinswiftsupport.model.SealedMemberOwner
import com.fathy.kotlinswiftsupport.model.SuspendEitherStyle
import com.fathy.kotlinswiftsupport.model.TopLevelFileDecl
import com.fathy.kotlinswiftsupport.model.SwiftNameValidationException
import com.fathy.kotlinswiftsupport.parser.CleanNamingParser
import com.fathy.kotlinswiftsupport.parser.ConstructorCopyParser
import com.fathy.kotlinswiftsupport.parser.FlowMemberParser
import com.fathy.kotlinswiftsupport.parser.IdentifiableParser
import com.fathy.kotlinswiftsupport.parser.ImmutableValidator
import com.fathy.kotlinswiftsupport.parser.InterfaceDefaultsParser
import com.fathy.kotlinswiftsupport.parser.KDocParser
import com.fathy.kotlinswiftsupport.parser.KotlinEnumParser
import com.fathy.kotlinswiftsupport.parser.ObservableParser
import com.fathy.kotlinswiftsupport.parser.SwiftStructParser
import com.fathy.kotlinswiftsupport.parser.ResultThrowsParser
import com.fathy.kotlinswiftsupport.parser.ScannedSource
import com.fathy.kotlinswiftsupport.parser.SealedMemberParser
import com.fathy.kotlinswiftsupport.parser.SealedTypeParser
import com.fathy.kotlinswiftsupport.parser.SuspendFunctionParser
import com.fathy.kotlinswiftsupport.parser.ValueClassParser
import com.fathy.kotlinswiftsupport.swift.ApiNotesBuilder
import com.fathy.kotlinswiftsupport.swift.ConstructorCopyGenerator
import com.fathy.kotlinswiftsupport.swift.FlowGenerator
import com.fathy.kotlinswiftsupport.swift.FoundationBridge
import com.fathy.kotlinswiftsupport.swift.FoundationConfig
import com.fathy.kotlinswiftsupport.swift.FoundationTypeKind
import com.fathy.kotlinswiftsupport.swift.GeneratedSwiftFile
import com.fathy.kotlinswiftsupport.swift.IdentifiableGenerator
import com.fathy.kotlinswiftsupport.swift.InterfaceDefaultsGenerator
import com.fathy.kotlinswiftsupport.swift.KotlinEnumGenerator
import com.fathy.kotlinswiftsupport.swift.CombineGenerator
import com.fathy.kotlinswiftsupport.swift.KotlinObjCNaming
import com.fathy.kotlinswiftsupport.swift.ObservableGenerator
import com.fathy.kotlinswiftsupport.swift.SwiftStructGenerator
import com.fathy.kotlinswiftsupport.swift.ObservableResultThrowsContext
import com.fathy.kotlinswiftsupport.swift.ObservableSuspendContext
import com.fathy.kotlinswiftsupport.swift.ResultThrowsClaims
import com.fathy.kotlinswiftsupport.swift.ResultThrowsGenerator
import com.fathy.kotlinswiftsupport.swift.SealedEnumGenerator
import com.fathy.kotlinswiftsupport.swift.SendableGenerator
import com.fathy.kotlinswiftsupport.swift.SuspendFunctionGenerator
import com.fathy.kotlinswiftsupport.swift.SwiftSupportRuntimeGenerator
import com.fathy.kotlinswiftsupport.swift.TopLevelGenerator
import com.fathy.kotlinswiftsupport.swift.ValueClassGenerator
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.createParentDirectories
import kotlin.io.path.deleteIfExists
import kotlin.io.path.exists
import kotlin.io.path.isDirectory
import kotlin.io.path.isRegularFile
import kotlin.io.path.name
import kotlin.io.path.readText
import kotlin.io.path.writeText

data class GenerationReport(
    val scannedFiles: Int,
    val generatedFiles: Int,
    val writtenFiles: Int,
    val deletedFiles: Int,
    val identifiableCount: Int = 0,
    val immutableCount: Int = 0,
    val swiftNameCount: Int = 0,
) {
    /** One-line build log message, or null when a validation-only run had nothing to validate. */
    fun summary(generateSwift: Boolean): String? = when {
        generateSwift ->
            "kotlin-swift-support: scanned $scannedFiles Kotlin files, " +
                "validated $identifiableCount @Identifiable types, " +
                "$immutableCount @Immutable types, " +
                "$swiftNameCount @SwiftName annotations, " +
                "generated $generatedFiles Swift files ($writtenFiles written, $deletedFiles deleted)."
        identifiableCount > 0 || immutableCount > 0 || swiftNameCount > 0 ->
            "kotlin-swift-support: validated $identifiableCount @Identifiable types, " +
                "$immutableCount @Immutable types, and " +
                "$swiftNameCount @SwiftName annotations across $scannedFiles Kotlin files."
        else -> null
    }
}

class SwiftSupportPipeline(
    private val settings: Settings,
) {
    private val sealedParser = SealedTypeParser()
    private val sealedMemberParser = SealedMemberParser()
    private val kotlinEnumParser = KotlinEnumParser()
    private val valueClassParser = ValueClassParser()
    private val constructorCopyParser = ConstructorCopyParser()
    private val flowParser = FlowMemberParser()
    private val identifiableParser = IdentifiableParser()
    private val immutableValidator = ImmutableValidator()
    private val cleanNamingParser = CleanNamingParser()
    private val kdocParser = KDocParser()
    private val suspendParser = SuspendFunctionParser()
    private val resultThrowsParser = ResultThrowsParser()
    private val observableParser = ObservableParser()
    private val swiftStructParser = SwiftStructParser()
    private val interfaceDefaultsParser = InterfaceDefaultsParser()

    /**
     * @param moduleRootDir consumer module directory that relative paths in [Settings] resolve against.
     * @param kotlinGeneratedDir receives the generated Kotlin bridge sources.
     * @param annotationsDir receives the marker annotations ([MarkerAnnotations]). Build tools whose bridges are
     *   only compiled for iOS pass null and emit the annotations into common sources themselves.
     * @param sourceRoots directories scanned for Kotlin sources. When null, they are discovered from
     *   [Settings.sourceModules] using the Kotlin Toolchain layout (`src`, `src@ios`, ...).
     */
    fun run(
        moduleRootDir: Path,
        kotlinGeneratedDir: Path? = null,
        annotationsDir: Path? = kotlinGeneratedDir,
        sourceRoots: List<Path>? = null,
    ): GenerationReport {
        val kotlinFiles = collectKotlinSourceFiles(sourceRoots ?: toolchainSourceRoots(moduleRootDir))
        val scannedSources = kotlinFiles.map { file ->
            ScannedSource(
                path = file.toString(),
                content = file.readText(),
            )
        }
        val sources = scannedSources.map { it.content }

        val cleanNamingEnabled = settings.cleanNaming.enabled
        val cleanNamingExcludes = settings.cleanNaming.exclude.toSet()
        val cleanNamingResult = if (cleanNamingEnabled) {
            cleanNamingParser.parseSources(
                sources = scannedSources,
                annotationName = settings.cleanNaming.annotationName,
                bridgeTopLevel = settings.cleanNaming.bridgeTopLevel && settings.generateSwift,
                exclude = cleanNamingExcludes,
                allowSuspendSwiftName = settings.suspendFunctions.enabled,
                bridgeSuspendTopLevel = settings.suspendFunctions.enabled && settings.generateSwift,
            ).also { result ->
                if (result.errors.isNotEmpty()) throw SwiftNameValidationException(result.errors)
            }
        } else {
            CleanNamingScanResult.EMPTY
        }
        val customTypeNames = cleanNamingResult.customTypeNameByFqName()

        val bitSize = PlatformBitSize.fromBits(settings.platformBitSize)
        val refinePrimitives = settings.primitives.enabled
        val foundationConfig = FoundationConfig(
            enabled = settings.foundation.enabled,
            bridgeByteArray = settings.foundation.bridgeByteArray,
        )
        val foundationExcludes = settings.foundation.exclude.toSet()
        val usedFoundationTypes = mutableSetOf<FoundationTypeKind>()

        if (annotationsDir != null) MarkerAnnotations.sync(settings, annotationsDir)
        val parsedSealed = sealedParser.parseSources(scannedSources)
        if (settings.sealedEnums.enabled && parsedSealed.errors.isNotEmpty()) {
            throw SealedEnumValidationException(parsedSealed.errors)
        }

        val filteredHierarchies: List<SealedHierarchy> = if (settings.sealedEnums.enabled) {
            val excludes = settings.sealedEnums.exclude.toSet()
            parsedSealed.hierarchies.filter { hierarchy ->
                hierarchy.simpleName !in excludes &&
                    hierarchy.relativeQualifiedName !in excludes &&
                    hierarchy.fqName !in excludes
            }
        } else {
            emptyList()
        }
        val hiddenHierarchies = filteredHierarchies.filter { it.isSwiftEnumRepresentable }

        val objcPrefix = settings.objcPrefix.ifBlank {
            moduleRootDir.name.replaceFirstChar { it.uppercaseChar() }
        }
        val sealedGenerator = SealedEnumGenerator(
            objcPrefix = objcPrefix,
            bitSize = bitSize,
            refinePrimitives = refinePrimitives,
            generateDefaultArgs = settings.defaultsAndCopy.defaultArguments,
            foundationConfig = foundationConfig,
            foundationExcludes = foundationExcludes,
        )
        val hiddenSealedEnumMap = if (settings.sealedEnums.enabled) {
            sealedGenerator.buildHiddenSealedEnumMap(hiddenHierarchies, customTypeNames)
        } else {
            emptyMap()
        }

        val hideEnums = settings.enums.enabled && settings.enums.hideKotlinTypes
        val filteredEnums = if (settings.enums.enabled && settings.generateSwift) {
            val excludes = settings.enums.exclude.toSet()
            kotlinEnumParser.parseFiles(sources).filter { decl ->
                decl.simpleName !in excludes &&
                    decl.relativeQualifiedName !in excludes &&
                    decl.fqName !in excludes
            }
        } else {
            emptyList()
        }
        val kotlinEnumGenerator = KotlinEnumGenerator(
            objcPrefix = objcPrefix,
            hideKotlinTypes = hideEnums,
            enumSuffix = settings.enums.enumSuffix,
            bitSize = bitSize,
            refinePrimitives = refinePrimitives,
            generateDefaultArgs = settings.defaultsAndCopy.defaultArguments,
            foundationConfig = foundationConfig,
            foundationExcludes = foundationExcludes,
        )
        val kotlinEnumOnlyMap = kotlinEnumGenerator.buildHiddenKotlinEnumMap(filteredEnums, customTypeNames)

        val filteredValueClasses = if (settings.valueClasses.enabled && settings.generateSwift) {
            val excludes = settings.valueClasses.exclude.toSet()
            valueClassParser.parseFiles(sources).filter { decl ->
                decl.simpleName !in excludes &&
                    decl.relativeQualifiedName !in excludes &&
                    decl.fqName !in excludes
            }
        } else {
            emptyList()
        }
        val valueClassGenerator = ValueClassGenerator(
            bitSize = bitSize,
            refinePrimitives = refinePrimitives,
            generateDefaultArgs = settings.defaultsAndCopy.defaultArguments,
            foundationConfig = foundationConfig,
        )
        val valueClassMap = valueClassGenerator.buildValueClassMap(filteredValueClasses, customTypeNames)
        val valueClassSpecs = filteredValueClasses.mapNotNull { valueClassMap[it.fqName] }
        val valueClassFqNames = filteredValueClasses.map { it.fqName }.toSet()

        // `@SwiftStruct` data classes: shape validated in both modes, field types once the bridged
        // enum / value class maps are known. Each becomes a same-named Swift struct; the Kotlin class is
        // renamed `__Name` and bridged through `_fromKotlin` / `kotlinValue` like a hidden Kotlin enum.
        val swiftStructScan = if (settings.swiftStructs.enabled) {
            swiftStructParser.parseSources(
                sources = scannedSources,
                annotationName = settings.swiftStructs.annotationName,
                identifiableAnnotationName = settings.identifiable.annotationName,
                exclude = settings.swiftStructs.exclude.toSet(),
            ).also { result ->
                if (result.errors.isNotEmpty()) throw SwiftStructValidationException(result.errors)
            }
        } else {
            SwiftStructScanResult.EMPTY
        }
        if (settings.generateSwift && swiftStructScan.types.isNotEmpty()) {
            val fieldErrors = swiftStructParser.validateFieldTypes(
                types = swiftStructScan.types,
                kotlinEnumMap = kotlinEnumOnlyMap,
                valueClassMap = valueClassMap,
                foundationConfig = foundationConfig,
                bitSize = bitSize,
            )
            if (fieldErrors.isNotEmpty()) throw SwiftStructValidationException(fieldErrors)
        }
        val swiftStructFqNames = swiftStructScan.types.map { it.fqName }.toSet()
        val swiftStructSwiftNames = swiftStructScan.types.associate { type ->
            type.fqName to (customTypeNames[type.fqName] ?: KotlinObjCNaming.exportedTypeName(type.enclosingNames, type.simpleName))
        }
        val swiftStructGenerator = SwiftStructGenerator(
            objcPrefix = objcPrefix,
            bitSize = bitSize,
            refinePrimitives = refinePrimitives,
            foundationConfig = foundationConfig,
            foundationExcludes = foundationExcludes,
            generateDefaultArgs = settings.defaultsAndCopy.defaultArguments,
        )
        val swiftStructMap = if (settings.generateSwift) {
            swiftStructGenerator.buildStructMap(swiftStructScan.types, swiftStructSwiftNames)
        } else {
            emptyMap()
        }

        // `@Observable` classes and subclasses of `baseClasses`: validated in both modes. The generated Swift
        // class takes the Kotlin class's name, so the Kotlin class is renamed `__Name` everywhere (API Notes +
        // every generator) and bridged through `_fromKotlin` / `kotlinValue` like a `@SwiftStruct`.
        val observableType = if (settings.observables.enabled) {
            ObservableType.parse(settings.observables.type)
        } else {
            ObservableType.SWIFT_OBSERVATION
        }
        val observableScan = if (settings.observables.enabled) {
            observableParser.parseSources(
                sources = scannedSources,
                exclude = settings.observables.exclude.toSet(),
                traceInheritance = settings.observables.traceInheritance,
                baseClasses = settings.observables.baseClasses.toSet(),
            ).also { result ->
                if (result.errors.isNotEmpty()) throw ObservableValidationException(result.errors)
            }
        } else {
            ObservableScanResult.EMPTY
        }
        if (settings.generateSwift && observableScan.types.isNotEmpty() && !settings.flows.enabled) {
            throw IllegalStateException(
                "kotlin-swift-support: observables requires flows.enabled (found observable classes " +
                    "${observableScan.types.joinToString { it.relativeQualifiedName }})",
            )
        }
        if (settings.generateSwift && settings.combine.enabled && !settings.flows.enabled) {
            throw IllegalStateException("kotlin-swift-support: combine requires flows.enabled")
        }
        val observableSwiftNames = observableScan.types.associate { type ->
            type.fqName to (customTypeNames[type.fqName] ?: KotlinObjCNaming.exportedTypeName(type.enclosingNames, type.simpleName))
        }
        val observableBridgedMap = if (settings.generateSwift) {
            ObservableGenerator.buildObservableMap(observableScan.types, observableSwiftNames)
        } else {
            emptyMap()
        }
        val observableDowncastHiddenTypes = if (settings.generateSwift) {
            ObservableGenerator.buildDowncastHiddenTypes(observableScan.types, observableSwiftNames)
        } else {
            emptyMap()
        }
        val interfaceDefaultsScan = if (settings.interfaceDefaults.enabled && settings.generateSwift) {
            interfaceDefaultsParser.parseSources(
                sources = scannedSources,
                exclude = settings.interfaceDefaults.exclude.toSet(),
                eitherTypeNames = settings.resultsAndThrows.eitherTypes.toSet(),
            )
        } else {
            InterfaceDefaultsScanResult.EMPTY
        }
        val interfaceDefaultsSwiftNames = interfaceDefaultsScan.interfaces.associate { iface ->
            iface.fqName to (customTypeNames[iface.fqName] ?: KotlinObjCNaming.exportedTypeName(iface.enclosingNames, iface.simpleName))
        }
        val interfaceDefaultsFqNames = interfaceDefaultsScan.interfaces.map { it.fqName }.toSet()
        val interfaceDefaultsMap = if (settings.generateSwift) {
            InterfaceDefaultsGenerator.buildInterfaceMirrorMap(interfaceDefaultsScan.interfaces, interfaceDefaultsSwiftNames)
        } else {
            emptyMap()
        }

        val nonEnumBridgedKeys = swiftStructMap.keys + observableBridgedMap.keys + interfaceDefaultsMap.keys
        val hiddenKotlinEnumMap: Map<String, String> = if (nonEnumBridgedKeys.isEmpty()) {
            kotlinEnumOnlyMap
        } else {
            BridgedKotlinTypeMap(
                entries = kotlinEnumOnlyMap + swiftStructMap + observableBridgedMap + interfaceDefaultsMap,
                structKeys = nonEnumBridgedKeys,
                observableDowncastHiddenTypes = observableDowncastHiddenTypes,
                interfaceMirrorKeys = interfaceDefaultsMap.keys,
            )
        }

        val hiddenTypeFqNames = buildSet {
            addAll(observableSwiftNames.keys)
            addAll(swiftStructFqNames)
            addAll(interfaceDefaultsFqNames)
            for (h in hiddenHierarchies) {
                add(h.fqName)
                for (sub in h.subtypes) add(sub.fqName)
            }
            if (hideEnums) {
                for (e in filteredEnums) add(e.fqName)
            }
            addAll(valueClassFqNames)
        }
        val renamedTypeMap = cleanNamingResult.buildNonHiddenTypeRenameMap(hiddenTypeFqNames) +
            observableRenameMap(observableScan, observableSwiftNames) +
            swiftStructMap.mapValues { (_, swiftName) -> SwiftStructGenerator.hiddenSwiftName(swiftName) } +
            interfaceDefaultsMap.mapValues { (_, swiftName) -> InterfaceDefaultsGenerator.hiddenSwiftName(swiftName) }

        // `kotlin.Result<T>`, `Either<E, T>`, and `@Throws` bridging. Scanned up front so the declarations
        // it bridges can be excluded from every other member / top-level generator (no double wrapping).
        val resultsAndThrowsEnabled = settings.resultsAndThrows.enabled && settings.generateSwift
        val eitherTypeNames = settings.resultsAndThrows.eitherTypes.toSet()
        val eitherTypeMap = if (resultsAndThrowsEnabled) {
            ResultThrowsParser.buildEitherTypeMap(parsedSealed.hierarchies, eitherTypeNames)
        } else {
            emptyMap()
        }
        val hiddenSealedSubtypeFqNames = hiddenHierarchies
            .flatMap { h -> h.subtypes.map { it.fqName } }
            .toSet()
        val resultThrowsScan = if (resultsAndThrowsEnabled) {
            resultThrowsParser.parseSources(
                sources = scannedSources,
                eitherTypeNames = eitherTypeNames,
                exclude = settings.resultsAndThrows.exclude.toSet(),
                memberPropertyRenames = cleanNamingResult.memberPropertyRenames,
                memberFunctionRenames = cleanNamingResult.memberFunctionRenames,
                topLevelResultThrowsRenames = cleanNamingResult.topLevelFiles
                    .flatMap { file -> file.functions.mapNotNull { fn -> fn.swiftName?.let { (file.fileNameStem to fn.name) to it } } }
                    .toMap(),
            )
        } else {
            null
        }
        val resultThrowsGenerator = ResultThrowsGenerator(
            objcPrefix = objcPrefix,
            bitSize = bitSize,
            refinePrimitives = refinePrimitives,
            generateDefaultArgs = settings.defaultsAndCopy.defaultArguments,
            foundationConfig = foundationConfig,
            foundationExcludes = foundationExcludes,
            stripDoPrefix = cleanNamingEnabled && settings.cleanNaming.stripDoPrefix,
            cleanNamingExcludes = cleanNamingExcludes,
            bridgeTopLevelFacadeHide = cleanNamingEnabled && settings.cleanNaming.bridgeTopLevel,
        )
        val resultThrowsClaims = if (resultThrowsScan != null) {
            resultThrowsGenerator.claims(
                scanResult = resultThrowsScan,
                eitherTypeMap = eitherTypeMap,
                interfaceNames = parsedSealed.interfaceNames,
                hiddenSealedEnumMap = hiddenSealedEnumMap,
                hiddenSealedSubtypeFqNames = hiddenSealedSubtypeFqNames,
                hiddenKotlinEnumMap = hiddenKotlinEnumMap,
                renamedTypeMap = renamedTypeMap,
                valueClassMap = valueClassMap,
            )
        } else {
            ResultThrowsClaims.EMPTY
        }

        // 1. Validate `@Identifiable` annotations (runs in BOTH full and validation-only modes).
        var identifiableTypesCount = 0
        val identifiableSwiftFile: GeneratedSwiftFile? = if (settings.identifiable.enabled) {
            val parsedIdentifiable = identifiableParser.parseSources(
                sources = scannedSources,
                annotationName = settings.identifiable.annotationName,
                exclude = settings.identifiable.exclude.toSet(),
                hiddenSealedNames = hiddenSealedEnumMap.keys,
                requireResolvedSupertypes = settings.generateSwift,
            )
            if (parsedIdentifiable.errors.isNotEmpty()) {
                throw IdentifiableValidationException(parsedIdentifiable.errors)
            }
            identifiableTypesCount = parsedIdentifiable.validTypes.size

            val identifiableArtifacts = IdentifiableGenerator(
                bitSize = bitSize,
                refinePrimitives = refinePrimitives,
                primitiveExcludes = settings.primitives.exclude.toSet(),
                foundationConfig = foundationConfig,
                foundationExcludes = foundationExcludes,
            ).generate(
                // `@SwiftStruct` mirrors declare `Identifiable` on the struct itself.
                identifiableTypes = parsedIdentifiable.validTypes.filter { it.fqName !in swiftStructFqNames },
                hierarchies = filteredHierarchies,
                interfaceNames = parsedSealed.interfaceNames,
                hiddenSealedEnumMap = hiddenSealedEnumMap,
                hiddenKotlinEnumMap = hiddenKotlinEnumMap,
                moduleName = moduleRootDir.name,
                generateSwift = settings.generateSwift,
                usedFoundationTypes = usedFoundationTypes,
                renamedTypeMap = renamedTypeMap,
                valueClassMap = valueClassMap,
            )

            if (kotlinGeneratedDir != null) {
                val checkPath = kotlinGeneratedDir.resolve(identifiableArtifacts.kotlinCheckFileName)
                if (identifiableArtifacts.kotlinCheckContent != null) {
                    kotlinGeneratedDir.createDirectories()
                    writeIfChanged(checkPath, identifiableArtifacts.kotlinCheckContent)
                } else {
                    checkPath.deleteIfExists()
                }
            }

            identifiableArtifacts.swiftFile
        } else {
            if (kotlinGeneratedDir != null && kotlinGeneratedDir.exists()) {
                deleteStaleIdentifiableChecks(kotlinGeneratedDir)
            }
            null
        }

        // 1b. Validate `@Immutable` types are deeply immutable (both modes). Validation-only modules skip types
        // outside their own sources; the iOS module scans every source module and resolves them all.
        val immutableResult = if (settings.immutable.enabled) {
            immutableValidator.validate(
                sources = scannedSources,
                annotationName = settings.immutable.annotationName,
                assumeImmutable = settings.immutable.assumeImmutable.toSet(),
                exclude = settings.immutable.exclude.toSet(),
                requireResolvedTypes = settings.generateSwift,
            ).also { result ->
                if (result.errors.isNotEmpty()) throw ImmutableValidationException(result.errors)
            }
        } else {
            null
        }
        val immutableCount = immutableResult?.rootCount ?: 0

        // Validation-only mode (KMP/Android modules): skip Swift overlay, API Notes, and Flow bridge generation.
        if (!settings.generateSwift) {
            return GenerationReport(
                scannedFiles = kotlinFiles.size,
                generatedFiles = 0,
                writtenFiles = 0,
                deletedFiles = 0,
                identifiableCount = identifiableTypesCount,
                immutableCount = immutableCount,
                swiftNameCount = cleanNamingResult.swiftNameCount,
            )
        }

        // 2. Full Swift interop generation (iOS app module).
        val outputDir = moduleRootDir.resolve(settings.outputDir).normalize()
        val apiNotes = ApiNotesBuilder(settings.kotlinFrameworkName)
        val generated = mutableListOf<GeneratedSwiftFile>()
        var includeSealedProtocol = false
        var includeEnumProtocol = false
        var includeStructProtocol = false
        var includeCastHelpers = false

        // Register @SwiftName renames for non-hidden classes, objects, and interfaces in API Notes.
        for (rename in cleanNamingResult.typeRenames) {
            if (rename.fqName !in hiddenTypeFqNames) {
                val flat = KotlinObjCNaming.exportedTypeName(rename.enclosingNames, rename.simpleName)
                apiNotes.renameType(
                    objcName = "$objcPrefix$flat",
                    swiftName = rename.swiftName,
                    isProtocol = rename.isInterface,
                )
            }
        }

        val useKotlinxDatetimeInstant = FoundationBridge.detectKotlinxDatetimeInstant(sources)
        val subtypeHiddenSwiftNames = sealedGenerator.buildSubtypeHiddenSwiftNames(filteredHierarchies)
        val kdocIndex = if (settings.kdoc.enabled) {
            kdocParser.parseSources(scannedSources)
        } else {
            KDocIndex.EMPTY
        }

        if (valueClassSpecs.isNotEmpty()) {
            val vcArtifacts = valueClassGenerator.generate(
                specs = valueClassSpecs.map { spec -> spec.withoutClaimedMembers(resultThrowsClaims) },
                hierarchies = filteredHierarchies,
                interfaceNames = parsedSealed.interfaceNames,
                hiddenSealedEnumMap = hiddenSealedEnumMap,
                hiddenKotlinEnumMap = hiddenKotlinEnumMap,
                valueClassMap = valueClassMap,
                subtypeHiddenSwiftNames = subtypeHiddenSwiftNames,
                renamedTypeMap = renamedTypeMap,
                memberPropertyRenames = cleanNamingResult.memberPropertyRenames,
                memberFunctionRenames = cleanNamingResult.memberFunctionRenames,
                usedFoundationTypes = usedFoundationTypes,
                useKotlinxDatetimeInstant = useKotlinxDatetimeInstant,
                kdoc = kdocIndex,
            )
            vcArtifacts.swiftFile?.let { generated += it }
            if (kotlinGeneratedDir != null && vcArtifacts.kotlinBridgeContent != null) {
                kotlinGeneratedDir.createDirectories()
                writeIfChanged(
                    kotlinGeneratedDir.resolve(vcArtifacts.kotlinBridgeFileName),
                    vcArtifacts.kotlinBridgeContent,
                )
            }
        } else if (kotlinGeneratedDir != null && kotlinGeneratedDir.exists()) {
            kotlinGeneratedDir.resolve(ValueClassGenerator.KOTLIN_BRIDGE_FILE_NAME).deleteIfExists()
        }

        if (filteredEnums.isNotEmpty()) {
            val enumFile = kotlinEnumGenerator.generate(
                enums = filteredEnums.map { it.withoutClaimedMembers(resultThrowsClaims) },
                interfaceNames = parsedSealed.interfaceNames,
                hiddenSealedEnumMap = hiddenSealedEnumMap,
                hiddenKotlinEnumMap = hiddenKotlinEnumMap,
                hierarchies = filteredHierarchies,
                apiNotes = apiNotes,
                usedFoundationTypes = usedFoundationTypes,
                customTypeNames = customTypeNames,
                renamedTypeMap = renamedTypeMap,
                memberPropertyRenames = cleanNamingResult.memberPropertyRenames,
                memberFunctionRenames = cleanNamingResult.memberFunctionRenames,
                valueClassMap = valueClassMap,
                kdoc = kdocIndex,
            )
            if (enumFile != null) {
                includeEnumProtocol = true
                generated += enumFile
            }
        }

        swiftStructGenerator.generate(
            types = swiftStructScan.types,
            swiftNames = swiftStructSwiftNames,
            kotlinEnums = filteredEnums,
            bridgedTypeMap = hiddenKotlinEnumMap,
            hierarchies = filteredHierarchies,
            interfaceNames = parsedSealed.interfaceNames,
            hiddenSealedEnumMap = hiddenSealedEnumMap,
            valueClassMap = valueClassMap,
            apiNotes = apiNotes,
            usedFoundationTypes = usedFoundationTypes,
            kdoc = kdocIndex,
        )?.let { file ->
            includeStructProtocol = true
            includeCastHelpers = true
            generated += file
        }

        val generateDefaultArgs = settings.defaultsAndCopy.defaultArguments
        val generateDataClassCopy = settings.defaultsAndCopy.dataClassCopy
        val defaultsExcludes = settings.defaultsAndCopy.exclude.toSet()
        val stripDoPrefix = cleanNamingEnabled && settings.cleanNaming.stripDoPrefix
        val hasMemberRenames = cleanNamingResult.memberPropertyRenames.isNotEmpty() ||
            cleanNamingResult.memberFunctionRenames.isNotEmpty()

        if (settings.sealedEnums.enabled || refinePrimitives || hiddenKotlinEnumMap.isNotEmpty() || valueClassMap.isNotEmpty() || generateDefaultArgs || foundationConfig.enabled || stripDoPrefix || hasMemberRenames) {
            val memberOwners = if (hiddenHierarchies.isNotEmpty() || refinePrimitives || hiddenKotlinEnumMap.isNotEmpty() || valueClassMap.isNotEmpty() || generateDefaultArgs || foundationConfig.enabled || stripDoPrefix || hasMemberRenames) {
                sealedMemberParser.parseFiles(
                    sources = sources,
                    hierarchies = hiddenHierarchies,
                    hiddenKotlinEnumNames = hiddenKotlinEnumMap.keys,
                    bitSize = bitSize,
                    refinePrimitives = refinePrimitives,
                    primitiveExcludes = settings.primitives.exclude.toSet(),
                    refineDefaultArgs = generateDefaultArgs,
                    defaultArgExcludes = defaultsExcludes,
                    foundationConfig = foundationConfig,
                    foundationExcludes = foundationExcludes,
                    stripDoPrefix = stripDoPrefix,
                    cleanNamingExcludes = cleanNamingExcludes,
                    memberPropertyRenames = cleanNamingResult.memberPropertyRenames,
                    memberFunctionRenames = cleanNamingResult.memberFunctionRenames,
                    valueClassMap = valueClassMap,
                ).filter { it.fqName !in swiftStructFqNames && it.fqName !in interfaceDefaultsFqNames }
                    .map { it.withoutClaimedMembers(resultThrowsClaims) }
            } else {
                emptyList()
            }
            val sealedFiles = sealedGenerator.generate(
                hierarchies = filteredHierarchies,
                interfaceNames = parsedSealed.interfaceNames,
                memberOwners = memberOwners,
                hiddenKotlinEnumMap = hiddenKotlinEnumMap,
                apiNotes = apiNotes,
                usedFoundationTypes = usedFoundationTypes,
                customTypeNames = customTypeNames,
                renamedTypeMap = renamedTypeMap,
                valueClassMap = valueClassMap,
                kdoc = kdocIndex,
            )
            if (sealedFiles.isNotEmpty()) {
                if (hiddenHierarchies.isNotEmpty()) {
                    includeSealedProtocol = true
                }
                if (sealedFiles.any {
                        it.content.contains("_kotlinSwiftCast(") ||
                            it.content.contains("_kotlinSwiftOptionalCast(") ||
                            it.content.contains("_kotlinSwiftToKotlin(")
                    }
                ) {
                    includeCastHelpers = true
                }
                generated += sealedFiles
            }
        }

        if (generateDefaultArgs || generateDataClassCopy) {
            val sealedSkipFqNames = hiddenHierarchies.map { it.fqName }.toSet() +
                hiddenHierarchies.flatMap { h -> h.subtypes.map { it.fqName } }.toSet()
            val classDecls = constructorCopyParser.parseFiles(
                sources = sources,
                skipFqNames = sealedSkipFqNames + swiftStructFqNames,
            ).filter { decl ->
                decl.simpleName !in defaultsExcludes &&
                    decl.relativeQualifiedName !in defaultsExcludes &&
                    decl.fqName !in defaultsExcludes
            }
            val defaultsAndCopyFile = ConstructorCopyGenerator(
                objcPrefix = objcPrefix,
                bitSize = bitSize,
                refinePrimitives = refinePrimitives,
                generateDefaultArgs = generateDefaultArgs,
                generateDataClassCopy = generateDataClassCopy,
                primitiveExcludes = settings.primitives.exclude.toSet(),
                foundationConfig = foundationConfig,
                foundationExcludes = foundationExcludes,
            ).generate(
                decls = classDecls,
                hierarchies = filteredHierarchies,
                interfaceNames = parsedSealed.interfaceNames,
                hiddenSealedEnumMap = hiddenSealedEnumMap,
                hiddenKotlinEnumMap = hiddenKotlinEnumMap,
                subtypeHiddenSwiftNames = subtypeHiddenSwiftNames,
                apiNotes = apiNotes,
                usedFoundationTypes = usedFoundationTypes,
                renamedTypeMap = renamedTypeMap,
                memberPropertyRenames = cleanNamingResult.memberPropertyRenames,
                valueClassMap = valueClassMap,
                kdoc = kdocIndex,
            )
            if (defaultsAndCopyFile != null) {
                generated += defaultsAndCopyFile
            }
        }

        if (cleanNamingEnabled && settings.cleanNaming.bridgeTopLevel && cleanNamingResult.topLevelFiles.isNotEmpty()) {
            val kotlinEnumSwiftNames = filteredEnums.associate { decl ->
                val exported = KotlinObjCNaming.exportedTypeName(decl.enclosingNames, decl.simpleName)
                val suffix = when {
                    settings.enums.enumSuffix.isNotEmpty() -> settings.enums.enumSuffix
                    hideEnums -> ""
                    else -> "Enum"
                }
                decl.fqName to (customTypeNames[decl.fqName] ?: "$exported$suffix")
            }
            val topLevelArtifacts = TopLevelGenerator(
                objcPrefix = objcPrefix,
                bitSize = bitSize,
                refinePrimitives = refinePrimitives,
                generateDefaultArgs = generateDefaultArgs,
                foundationConfig = foundationConfig,
                foundationExcludes = foundationExcludes,
            ).generate(
                files = cleanNamingResult.topLevelFiles
                    .map { it.withoutClaimedMembers(resultThrowsClaims) }
                    .filter {
                        it.functions.isNotEmpty() ||
                            it.properties.isNotEmpty() ||
                            it.extensionProperties.isNotEmpty() ||
                            it.extensionFunctions.isNotEmpty()
                    },
                hierarchies = filteredHierarchies,
                interfaceNames = parsedSealed.interfaceNames,
                hiddenSealedEnumMap = hiddenSealedEnumMap,
                hiddenKotlinEnumMap = hiddenKotlinEnumMap,
                subtypeHiddenSwiftNames = subtypeHiddenSwiftNames,
                renamedTypeMap = renamedTypeMap,
                apiNotes = apiNotes,
                usedFoundationTypes = usedFoundationTypes,
                valueClassMap = valueClassMap,
                kdoc = kdocIndex,
                kotlinEnums = filteredEnums,
                kotlinEnumSwiftNames = kotlinEnumSwiftNames,
                useKotlinxDatetimeInstant = useKotlinxDatetimeInstant,
                knownTypeFqNames = cleanNamingResult.knownTypeFqNames,
            )
            if (topLevelArtifacts != null) {
                generated += topLevelArtifacts.swiftFile
            }
            if (kotlinGeneratedDir != null) {
                val bridgePath = kotlinGeneratedDir.resolve(TopLevelGenerator.KOTLIN_BRIDGE_FILE_NAME)
                if (topLevelArtifacts?.kotlinBridgeContent != null) {
                    kotlinGeneratedDir.createDirectories()
                    writeIfChanged(bridgePath, topLevelArtifacts.kotlinBridgeContent)
                } else {
                    bridgePath.deleteIfExists()
                }
            }
        } else if (kotlinGeneratedDir != null && kotlinGeneratedDir.exists()) {
            kotlinGeneratedDir.resolve(TopLevelGenerator.KOTLIN_BRIDGE_FILE_NAME).deleteIfExists()
        }

        if (identifiableSwiftFile != null) {
            generated += identifiableSwiftFile
        }

        var flowOwnersByFqName: Map<String, FlowOwner> = emptyMap()
        if (settings.flows.enabled) {
            val excludes = settings.flows.exclude.toSet()
            val owners = flowParser.parseFiles(sources).filter { owner ->
                owner.simpleName !in excludes &&
                    owner.relativeQualifiedName !in excludes &&
                    owner.fqName !in excludes
            }
            flowOwnersByFqName = owners.associateBy { it.fqName }
            val flowArtifacts = FlowGenerator(
                objcPrefix = objcPrefix,
                bitSize = bitSize,
                refinePrimitives = refinePrimitives,
                foundationConfig = foundationConfig,
                foundationExcludes = foundationExcludes,
            ).generate(
                owners = owners,
                interfaceNames = parsedSealed.interfaceNames,
                hiddenSealedEnumMap = hiddenSealedEnumMap,
                hiddenKotlinEnumMap = hiddenKotlinEnumMap,
                apiNotes = apiNotes,
                usedFoundationTypes = usedFoundationTypes,
                renamedTypeMap = renamedTypeMap,
                valueClassMap = valueClassMap,
                kdoc = kdocIndex,
            )

            includeCastHelpers = true
            generated += flowArtifacts.swiftFile
            if (settings.combine.enabled) {
                generated += CombineGenerator.generate()
            }

            if (kotlinGeneratedDir != null) {
                kotlinGeneratedDir.createDirectories()
                writeIfChanged(
                    kotlinGeneratedDir.resolve(flowArtifacts.kotlinBridgeFileName),
                    flowArtifacts.kotlinBridgeContent,
                )
            }
        } else if (kotlinGeneratedDir != null && kotlinGeneratedDir.exists()) {
            kotlinGeneratedDir.resolve("KotlinSwiftFlowBridge.kt").deleteIfExists()
        }

        var suspendSwiftEmitted = false
        var suspendErrorSwiftTypes: Set<String> = emptySet()
        var suspendUsesTypedError = false
        var observableSuspendContext: ObservableSuspendContext? = null
        if (settings.suspendFunctions.enabled) {
            val observableTypesByFqName = observableScan.types.associateBy { it.fqName }
            val tracedObservableFqNames = if (settings.observables.enabled && settings.observables.traceInheritance) {
                observableScan.types.filter { it.hasObservableSubclasses }.map { it.fqName }.toSet()
            } else {
                emptySet()
            }
            val observableAncestorsByFqName = if (tracedObservableFqNames.isNotEmpty()) {
                observableScan.types.associate { type ->
                    val ancestors = buildSet {
                        var cur = type.observableSuperclassFqName
                        while (cur != null && add(cur)) {
                            cur = observableTypesByFqName[cur]?.observableSuperclassFqName
                        }
                    }
                    type.fqName to ancestors
                }
            } else {
                emptyMap()
            }

            fun canEmitSwiftWhereConstraints(
                ownerFq: String,
                constraints: Map<String, List<KotlinTypeRef>>,
            ): Boolean {
                val ownerType = observableTypesByFqName[ownerFq] ?: return false
                val ownerFoundation = if (
                    ownerType.simpleName in foundationExcludes ||
                    ownerType.relativeQualifiedName in foundationExcludes ||
                    ownerFq in foundationExcludes
                ) {
                    FoundationConfig.DISABLED
                } else {
                    foundationConfig
                }
                for ((_, bounds) in constraints) {
                    for (bound in bounds) {
                        if (bound.name == "Any" || bound.name == "kotlin.Any") return false
                        if (bound.isNullable || bound.typeArguments.isNotEmpty()) return false
                        if (ObservableGenerator.isNonObjCSwiftType(
                                ref = bound,
                                bitSize = bitSize,
                                ownerFoundation = ownerFoundation,
                                hiddenSealedEnumMap = hiddenSealedEnumMap,
                                hiddenKotlinEnumMap = hiddenKotlinEnumMap,
                                valueClassMap = valueClassMap,
                            )
                        ) {
                            return false
                        }
                    }
                }
                fun substitute(ref: KotlinTypeRef, map: Map<String, KotlinTypeRef>): KotlinTypeRef {
                    map[ref.name]?.let { rep -> return rep.copy(isNullable = rep.isNullable || ref.isNullable) }
                    return ref.copy(typeArguments = ref.typeArguments.map { substitute(it, map) })
                }
                for (candidate in observableScan.types) {
                    if (candidate.typeParameters.isNotEmpty()) continue
                    var cur = candidate
                    var subs = emptyMap<String, KotlinTypeRef>()
                    val seen = mutableSetOf(cur.fqName)
                    while (true) {
                        val supFq = cur.observableSuperclassFqName ?: break
                        val sup = observableTypesByFqName[supFq] ?: break
                        if (!seen.add(supFq)) break
                        val resolvedArgs = cur.observableSuperclassTypeArguments.map { substitute(it, subs) }
                        if (supFq == ownerFq) {
                            ownerType.typeParameters.forEachIndexed { idx, paramName ->
                                if (paramName !in constraints) return@forEachIndexed
                                val arg = resolvedArgs.getOrNull(idx) ?: return@forEachIndexed
                                if (arg.isNullable || ObservableGenerator.isNonObjCSwiftType(
                                        ref = arg,
                                        bitSize = bitSize,
                                        ownerFoundation = ownerFoundation,
                                        hiddenSealedEnumMap = hiddenSealedEnumMap,
                                        hiddenKotlinEnumMap = hiddenKotlinEnumMap,
                                        valueClassMap = valueClassMap,
                                    )
                                ) {
                                    return false
                                }
                            }
                            break
                        }
                        subs = buildMap {
                            sup.typeParameters.forEachIndexed { idx, paramName ->
                                resolvedArgs.getOrNull(idx)?.let { put(paramName, it) }
                            }
                        }
                        cur = sup
                    }
                }
                return true
            }

            val suspendScan = suspendParser.parseSources(
                sources = scannedSources,
                exclude = settings.suspendFunctions.exclude.toSet(),
                memberFunctionRenames = cleanNamingResult.memberFunctionRenames,
                topLevelSuspendFunctionRenames = cleanNamingResult.topLevelSuspendFunctionRenames,
                extensionSuspendFunctionRenames = cleanNamingResult.extensionSuspendFunctionRenames,
                tracedObservableFqNames = tracedObservableFqNames,
                observableAncestorsByFqName = observableAncestorsByFqName,
                canEmitSwiftWhereConstraints = ::canEmitSwiftWhereConstraints,
            )
            val suspendGenerator = SuspendFunctionGenerator(
                objcPrefix = objcPrefix,
                bitSize = bitSize,
                refinePrimitives = refinePrimitives,
                generateDefaultArgs = generateDefaultArgs,
                flowsEnabled = settings.flows.enabled,
                foundationConfig = foundationConfig,
                foundationExcludes = foundationExcludes,
                stripDoPrefix = stripDoPrefix,
                cleanNamingExcludes = cleanNamingExcludes,
                bridgeTopLevelFacadeHide = cleanNamingEnabled && settings.cleanNaming.bridgeTopLevel,
                resultsAndThrowsEnabled = resultsAndThrowsEnabled,
                eitherTypeNames = eitherTypeNames,
                eitherTypeMap = eitherTypeMap,
                suspendEitherStyle = SuspendEitherStyle.parse(settings.resultsAndThrows.suspendEitherStyle),
            )
            val suspendArtifacts = suspendGenerator.generate(
                scanResult = suspendScan,
                hierarchies = filteredHierarchies,
                interfaceNames = parsedSealed.interfaceNames,
                hiddenSealedEnumMap = hiddenSealedEnumMap,
                hiddenSealedSubtypeFqNames = hiddenSealedSubtypeFqNames,
                hiddenKotlinEnumMap = hiddenKotlinEnumMap,
                subtypeHiddenSwiftNames = subtypeHiddenSwiftNames,
                renamedTypeMap = renamedTypeMap,
                valueClassMap = valueClassMap,
                apiNotes = apiNotes,
                usedFoundationTypes = usedFoundationTypes,
                useKotlinxDatetimeInstant = useKotlinxDatetimeInstant,
                kdoc = kdocIndex,
                observableAncestorsByFqName = observableAncestorsByFqName,
            )
            observableSuspendContext = ObservableSuspendContext(
                generator = suspendGenerator,
                scan = suspendScan,
                genericBridgeIds = suspendArtifacts.genericBridgeIds,
            )
            suspendArtifacts.swiftFile?.let { generated += it }
            if (kotlinGeneratedDir != null) {
                val suspendBridgePath = kotlinGeneratedDir.resolve(suspendArtifacts.kotlinBridgeFileName)
                if (suspendArtifacts.kotlinBridgeContent != null) {
                    kotlinGeneratedDir.createDirectories()
                    writeIfChanged(suspendBridgePath, suspendArtifacts.kotlinBridgeContent)
                } else {
                    suspendBridgePath.deleteIfExists()
                }
            }
            suspendSwiftEmitted = suspendArtifacts.swiftFile != null
            suspendErrorSwiftTypes = suspendArtifacts.collectedErrorSwiftTypes
            suspendUsesTypedError = suspendArtifacts.usedKotlinSuspendError
        } else if (kotlinGeneratedDir != null && kotlinGeneratedDir.exists()) {
            kotlinGeneratedDir.resolve(SuspendFunctionGenerator.KOTLIN_BRIDGE_FILE_NAME).deleteIfExists()
        }

        // Runs after the suspend bridge: its runtime passes `KotlinThrowable` straight through as `Error`
        // and its `Either` failure types need the `Error` conformances emitted here.
        if (resultThrowsScan != null) {
            val alreadySendableSwiftNames = if (immutableResult != null) {
                SendableGenerator().conformedSwiftNames(
                    types = immutableResult.verifiedTypes,
                    hierarchyFqNames = filteredHierarchies.map { it.fqName }.toSet(),
                    hiddenSealedEnumMap = hiddenSealedEnumMap,
                    hiddenKotlinEnumMap = hiddenKotlinEnumMap,
                    renamedTypeMap = renamedTypeMap,
                    valueClassFqNames = valueClassFqNames,
                    swiftStructFqNames = swiftStructFqNames,
                )
            } else {
                emptySet()
            }
            val rtArtifacts = resultThrowsGenerator.generate(
                scanResult = resultThrowsScan,
                eitherTypeMap = eitherTypeMap,
                hierarchies = filteredHierarchies,
                interfaceNames = parsedSealed.interfaceNames,
                hiddenSealedEnumMap = hiddenSealedEnumMap,
                hiddenSealedSubtypeFqNames = hiddenSealedSubtypeFqNames,
                hiddenKotlinEnumMap = hiddenKotlinEnumMap,
                subtypeHiddenSwiftNames = subtypeHiddenSwiftNames,
                renamedTypeMap = renamedTypeMap,
                valueClassMap = valueClassMap,
                alreadySendableSwiftNames = alreadySendableSwiftNames,
                extraErrorSwiftTypes = suspendErrorSwiftTypes,
                includeThrowableErrorConformance = suspendSwiftEmitted,
                includeKotlinSuspendError = suspendUsesTypedError,
                apiNotes = apiNotes,
                usedFoundationTypes = usedFoundationTypes,
                useKotlinxDatetimeInstant = useKotlinxDatetimeInstant,
                kdoc = kdocIndex,
            )
            rtArtifacts.swiftFile?.let { generated += it }
            if (kotlinGeneratedDir != null) {
                val rtBridgePath = kotlinGeneratedDir.resolve(rtArtifacts.kotlinBridgeFileName)
                if (rtArtifacts.kotlinBridgeContent != null) {
                    kotlinGeneratedDir.createDirectories()
                    writeIfChanged(rtBridgePath, rtArtifacts.kotlinBridgeContent)
                } else {
                    rtBridgePath.deleteIfExists()
                }
            }
        } else if (kotlinGeneratedDir != null && kotlinGeneratedDir.exists()) {
            kotlinGeneratedDir.resolve(ResultThrowsGenerator.KOTLIN_BRIDGE_FILE_NAME).deleteIfExists()
        }

        var includeObservableProtocol = false
        ObservableGenerator(
            objcPrefix = objcPrefix,
            bitSize = bitSize,
            refinePrimitives = refinePrimitives,
            generateDefaultArgs = generateDefaultArgs,
            foundationConfig = foundationConfig,
            foundationExcludes = foundationExcludes,
            stripDoPrefix = stripDoPrefix,
            cleanNamingExcludes = cleanNamingExcludes,
            observableType = observableType,
        ).generate(
            types = observableScan.types,
            swiftNames = observableSwiftNames,
            flowOwners = flowOwnersByFqName,
            suspend = observableSuspendContext,
            resultThrows = resultThrowsScan?.let { ObservableResultThrowsContext(resultThrowsGenerator, it, resultThrowsClaims) },
            memberPropertyRenames = cleanNamingResult.memberPropertyRenames,
            memberFunctionRenames = cleanNamingResult.memberFunctionRenames,
            hierarchies = filteredHierarchies,
            interfaceNames = parsedSealed.interfaceNames,
            hiddenSealedEnumMap = hiddenSealedEnumMap,
            hiddenKotlinEnumMap = hiddenKotlinEnumMap,
            subtypeHiddenSwiftNames = subtypeHiddenSwiftNames,
            renamedTypeMap = renamedTypeMap,
            valueClassMap = valueClassMap,
            apiNotes = apiNotes,
            usedFoundationTypes = usedFoundationTypes,
            kdoc = kdocIndex,
        )?.let {
            includeObservableProtocol = true
            includeCastHelpers = true
            generated += it
        }

        val mirroredInterfacesForRuntime = interfaceDefaultsScan.interfaces.map { iface ->
            val swiftName = interfaceDefaultsSwiftNames.getValue(iface.fqName)
            swiftName to InterfaceDefaultsGenerator.hiddenSwiftName(swiftName)
        }
        if (interfaceDefaultsScan.interfaces.isNotEmpty()) {
            val ifaceArtifacts = InterfaceDefaultsGenerator(
                objcPrefix = objcPrefix,
                bitSize = bitSize,
                refinePrimitives = refinePrimitives,
                foundationConfig = foundationConfig,
                foundationExcludes = foundationExcludes,
                stripDoPrefix = stripDoPrefix,
                cleanNamingExcludes = cleanNamingExcludes,
            ).generate(
                scanResult = interfaceDefaultsScan,
                swiftNames = interfaceDefaultsSwiftNames,
                hierarchies = filteredHierarchies,
                interfaceNames = parsedSealed.interfaceNames,
                hiddenSealedEnumMap = hiddenSealedEnumMap,
                subtypeHiddenSwiftNames = subtypeHiddenSwiftNames,
                hiddenKotlinEnumMap = hiddenKotlinEnumMap,
                renamedTypeMap = renamedTypeMap,
                memberPropertyRenames = cleanNamingResult.memberPropertyRenames,
                memberFunctionRenames = cleanNamingResult.memberFunctionRenames,
                valueClassMap = valueClassMap,
                apiNotes = apiNotes,
                usedFoundationTypes = usedFoundationTypes,
                useKotlinxDatetimeInstant = useKotlinxDatetimeInstant,
                kdoc = kdocIndex,
            )
            ifaceArtifacts.swiftFile?.let {
                includeCastHelpers = true
                generated += it
            }
            if (kotlinGeneratedDir != null) {
                val ifaceBridgePath = kotlinGeneratedDir.resolve(ifaceArtifacts.kotlinBridgeFileName)
                if (ifaceArtifacts.kotlinBridgeContent != null) {
                    kotlinGeneratedDir.createDirectories()
                    writeIfChanged(ifaceBridgePath, ifaceArtifacts.kotlinBridgeContent)
                } else {
                    ifaceBridgePath.deleteIfExists()
                }
            }
        } else if (kotlinGeneratedDir != null && kotlinGeneratedDir.exists()) {
            kotlinGeneratedDir.resolve(InterfaceDefaultsGenerator.KOTLIN_BRIDGE_FILE_NAME).deleteIfExists()
        }

        if (kotlinGeneratedDir != null) {
            val foundationBridgePath = kotlinGeneratedDir.resolve(FoundationBridge.KOTLIN_BRIDGE_FILE_NAME)
            val foundationBridgeContent = if (foundationConfig.enabled && usedFoundationTypes.isNotEmpty()) {
                FoundationBridge.generateKotlinBridge(
                    usedTypes = usedFoundationTypes,
                    useKotlinxDatetimeInstant = useKotlinxDatetimeInstant,
                )
            } else {
                null
            }
            if (foundationBridgeContent != null) {
                kotlinGeneratedDir.createDirectories()
                writeIfChanged(foundationBridgePath, foundationBridgeContent)
            } else {
                foundationBridgePath.deleteIfExists()
            }
        }

        if (settings.apiNotesPath.isNotBlank()) {
            val apiNotesFile = moduleRootDir.resolve(settings.apiNotesPath).normalize()
            if (!apiNotes.isEmpty()) {
                apiNotesFile.createParentDirectories()
                writeIfChanged(apiNotesFile, apiNotes.render())
            } else {
                apiNotesFile.deleteIfExists()
            }
        }

        if (immutableResult != null) {
            SendableGenerator().generate(
                types = immutableResult.verifiedTypes,
                hierarchyFqNames = filteredHierarchies.map { it.fqName }.toSet(),
                hiddenSealedEnumMap = hiddenSealedEnumMap,
                hiddenKotlinEnumMap = hiddenKotlinEnumMap,
                renamedTypeMap = renamedTypeMap,
                valueClassFqNames = valueClassFqNames,
                swiftStructFqNames = swiftStructFqNames,
            )?.let { generated += it }
        }

        val runtimeFile = SwiftSupportRuntimeGenerator().generate(
            includeSealedProtocol = includeSealedProtocol,
            includeCastHelpers = includeCastHelpers,
            includeEnumProtocol = includeEnumProtocol,
            includeStructProtocol = includeStructProtocol,
            includeObservableProtocol = includeObservableProtocol,
            bitSize = bitSize,
            usedFoundationTypes = usedFoundationTypes,
            valueClasses = valueClassSpecs,
            refinePrimitives = refinePrimitives,
            foundationConfig = foundationConfig,
            hiddenSealedEnumMap = hiddenSealedEnumMap,
            hiddenKotlinEnumMap = hiddenKotlinEnumMap,
            valueClassMap = valueClassMap,
            mirroredInterfaces = mirroredInterfacesForRuntime,
        )
        if (runtimeFile != null) {
            generated.add(0, runtimeFile)
        }

        val (written, deleted) = syncOutputDirectory(outputDir, generated)
        return GenerationReport(
            scannedFiles = kotlinFiles.size,
            generatedFiles = generated.size,
            writtenFiles = written,
            deletedFiles = deleted,
            identifiableCount = identifiableTypesCount,
            immutableCount = immutableCount,
            swiftNameCount = cleanNamingResult.swiftNameCount,
        )
    }

    private fun deleteStaleIdentifiableChecks(dir: Path) {
        Files.list(dir).use { stream ->
            stream
                .filter { it.isRegularFile() && it.name.startsWith("KotlinSwiftIdentifiableChecks_") && it.name.endsWith(".kt") }
                .forEach { it.deleteIfExists() }
        }
    }

    private fun toolchainSourceRoots(moduleRootDir: Path): List<Path> =
        settings.sourceModules.ifEmpty { listOf(".") }.flatMap { relativeModule ->
            val moduleDir = moduleRootDir.resolve(relativeModule).normalize()
            if (!moduleDir.isDirectory()) return@flatMap emptyList()
            Files.list(moduleDir).use { stream ->
                stream
                    .filter { it.isDirectory() && isIncludedSourceDir(it.name) }
                    .sorted()
                    .toList()
            }
        }

    private fun collectKotlinSourceFiles(sourceRoots: List<Path>): List<Path> =
        sourceRoots.filter { it.isDirectory() }.flatMap { root ->
            Files.walk(root).use { stream ->
                stream
                    .filter { it.isRegularFile() && it.name.endsWith(".kt") }
                    .sorted()
                    .toList()
            }
        }

    private fun isIncludedSourceDir(dirName: String): Boolean =
        dirName == "src" ||
            dirName == "src@ios" ||
            dirName == "src@apple" ||
            dirName.startsWith("src@ios")

    private fun syncOutputDirectory(
        outputDir: Path,
        generatedFiles: List<GeneratedSwiftFile>,
    ): Pair<Int, Int> {
        outputDir.createDirectories()

        val expectedNames = generatedFiles.map { it.fileName }.toSet()
        var written = 0
        var deleted = 0

        for (file in generatedFiles) {
            val target = outputDir.resolve(file.fileName)
            if (writeIfChanged(target, file.content)) {
                written++
            }
        }

        Files.list(outputDir).use { stream ->
            stream
                .filter { it.isRegularFile() && it.name.endsWith(".swift") && it.name !in expectedNames }
                .forEach { stale ->
                    val firstLine = Files.newBufferedReader(stale).use { it.readLine().orEmpty() }
                    if (firstLine.startsWith(GENERATED_HEADER_PREFIX)) {
                        stale.deleteIfExists()
                        deleted++
                    }
                }
        }

        return written to deleted
    }

    private companion object {
        const val GENERATED_HEADER_PREFIX = "// Generated by kotlin-swift-support."
    }
}

// Drop declarations bridged by `ResultThrowsGenerator` from the other generators' inputs.

private fun SealedMemberOwner.withoutClaimedMembers(claims: ResultThrowsClaims): SealedMemberOwner =
    if (claims == ResultThrowsClaims.EMPTY) this else copy(
        properties = properties.filterNot { claims.claimsProperty(fqName, it.name) },
        functions = functions.filterNot { claims.claimsFunction(fqName, it.name, it.params.size) },
    )

private fun KotlinEnumDecl.withoutClaimedMembers(claims: ResultThrowsClaims): KotlinEnumDecl =
    if (claims == ResultThrowsClaims.EMPTY) this else copy(
        properties = properties.filterNot { claims.claimsProperty(fqName, it.name) },
        functions = functions.filterNot { claims.claimsFunction(fqName, it.name, it.params.size) },
    )

private fun BridgedValueClassSpec.withoutClaimedMembers(claims: ResultThrowsClaims): BridgedValueClassSpec =
    if (claims == ResultThrowsClaims.EMPTY) this else copy(
        decl = decl.copy(
            bodyProperties = decl.bodyProperties.filterNot { claims.claimsProperty(fqName, it.name) },
            functions = decl.functions.filterNot { claims.claimsFunction(fqName, it.name, it.params.size) },
        ),
    )

private fun TopLevelFileDecl.withoutClaimedMembers(claims: ResultThrowsClaims): TopLevelFileDecl {
    if (claims == ResultThrowsClaims.EMPTY) return this
    val facadeFq = if (packageName.isEmpty()) facadeClassName else "$packageName.$facadeClassName"
    return copy(
        properties = properties.filterNot { claims.claimsProperty(facadeFq, it.name) },
        functions = functions.filterNot { claims.claimsFunction(facadeFq, it.name, it.params.size) },
    )
}

/**
 * Maps every spelling of an `@Observable` Kotlin class (FQ, relative, flat exported, and unambiguous
 * simple name) to its renamed Swift name `__Name`, so all generators refer to the Kotlin class.
 */
private fun observableRenameMap(
    scan: ObservableScanResult,
    swiftNames: Map<String, String>,
): Map<String, String> {
    if (scan.types.isEmpty()) return emptyMap()
    val simpleCounts = scan.types.groupingBy { it.simpleName }.eachCount()
    return buildMap {
        for (type in scan.types) {
            val hidden = ObservableGenerator.hiddenSwiftName(swiftNames.getValue(type.fqName))
            put(type.fqName, hidden)
            put(type.relativeQualifiedName, hidden)
            put(KotlinObjCNaming.exportedTypeName(type.enclosingNames, type.simpleName), hidden)
            if (simpleCounts[type.simpleName] == 1) put(type.simpleName, hidden)
        }
    }
}
