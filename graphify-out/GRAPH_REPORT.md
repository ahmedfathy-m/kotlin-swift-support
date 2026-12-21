# Graph Report - kotlin-swift-support  (2026-12-21)

## Corpus Check
- 116 files · ~143,646 words
- Verdict: corpus is large enough that graph structure adds value.
- Unclassified: 9 file(s) not represented in the graph (top: .properties 2, .bat 2, (none) 1)

## Summary
- 1922 nodes · 6491 edges · 382 communities (43 shown, 339 thin omitted)
- Extraction: 98% EXTRACTED · 2% INFERRED · 0% AMBIGUOUS · INFERRED: 125 edges (avg confidence: 0.9)
- Token cost: 0 input · 0 output

## Graph Freshness
- Built from commit: `d1dafdbe`
- Run `git rev-parse HEAD` and compare to check if the graph is stale.
- Run `graphify update .` after code changes (no API cost).

## Community Hubs (Navigation)
- Gradle Extension & Feature Options
- Kotlin Lexer & Flow Parsing
- Clean Naming Parser
- Type Mapping & Default Values
- SealedFunctionParam
- API Notes & Sealed Enum Tests
- Result & Throws Generation
- Suspend Function Generation
- Kotlin Enum Parser
- Kotlin Declaration Scanner
- Value Class Parser
- Gradle Functional Tests
- SealedHierarchy
- Result & Throws Scanner
- Sealed Type Model
- KDoc Scanner
- Suspend Function Scanner
- KDocIndex
- Sealed Member Parser
- Pipeline & Test Utilities
- BridgedValueClassSpec
- SwiftDefaultValueTranslator
- KDoc to Swift DocC preservation
- Settings Parity Tests
- FrameworkOverlayTest.kt
- kotlin-swift-support README
- Interface default method bridging (on hold)
- Sealed Type Single-File Parser
- CLAUDE.md
- Gradle Generation Tasks
- Swift Struct Parsing & Validation
- Gradle Framework Overlay
- SingleFileFlowParser
- Immutability Model & Sendable
- Annotation Feature Docs
- Gradle Plugin Setup
- Toolchain Plugin Settings
- Flow, Suspend & Observable Docs
- Immutability Validator
- Observable Generator Tests
- Toolchain Settings Adapter
- Sealed Enum & Gradle Docs
- Overlay Compile Actions
- Constructor & Copy Generation
- Observable Parser
- Declaration Models & Defaults
- Immutable Validator Tests
- Result, Either & typed throws
- Identifiable Model
- Identifiable Parser
- Objective-C Naming
- Identifiable Tests
- Toolchain Plugin Module Config
- Toolchain Plugin Task Config
- Foundation Bridge Tests
- Swift Struct Tests
- Marker Annotations
- Clean Naming Tests
- Result & Throws Tests
- Core Module Config
- Combine Tests
- Suspend Function Tests
- Kotlin Enum Tests
- Value Class Tests
- Framework Naming
- Defaults & Copy Tests
- KDoc Tests
- Toolchain Generation Task
- Pipeline Tests
- Default arguments & idiomatic copy(...)
- Observation Backend Type
- project.yaml
- GenerationReport

## God Nodes (most connected - your core abstractions)
1. `KotlinTypeRef` - 155 edges
2. `BridgedValueClassSpec` - 91 edges
3. `FoundationConfig` - 56 edges
4. `FoundationTypeKind` - 55 edges
5. `SealedHierarchy` - 51 edges
6. `Token` - 50 edges
7. `Visibility` - 49 edges
8. `KDocIndex` - 48 edges
9. `PlatformBitSize` - 45 edges
10. `KotlinDeclarationScanner` - 44 edges

## Surprising Connections (you probably didn't know these)
- `ImmutableValidator` --implements--> `Deep immutability validation`  [INFERRED]
  core/src/parser/ImmutableValidator.kt → Docs/immutable-sendable.md
- `PlatformBitSize` --implements--> `Bit-size integers & primitive unboxing`  [INFERRED]
  core/src/Settings.kt → Docs/primitives.md
- `SwiftDefaultValueTranslator` --implements--> `Default value translation`  [INFERRED]
  core/src/swift/SwiftDefaultValueTranslator.kt → Docs/defaults-and-copy.md
- `SealedEnumsOptions` --implements--> `Sealed types to Swift enums`  [INFERRED]
  gradle-plugin/src/main/kotlin/com/fathy/kotlinswiftsupport/gradle/FeatureOptions.kt → Docs/sealed-enums.md
- `EnumsOptions` --implements--> `Kotlin enum class to native Swift enum`  [INFERRED]
  gradle-plugin/src/main/kotlin/com/fathy/kotlinswiftsupport/gradle/FeatureOptions.kt → Docs/enums.md

## Import Cycles
- None detected.

## Hyperedges (group relationships)
- **Annotations validated in every module** — toolchain_plugin_readme_validation_only_mode, docs_identifiable_identifiable_feature, docs_immutable_sendable_immutable_sendable_feature, docs_observables_observables_feature, docs_sealed_enums_sealed_enums_feature, docs_swift_structs_swift_structs_feature [EXTRACTED 1.00]
- **Features built on the Flow bridge** — docs_flows_flows_feature, docs_combine_combine_feature, docs_observables_observables_feature [EXTRACTED 1.00]
- **On-demand Kotlin bridge files** — readme_on_demand_kotlin_bridges, docs_foundation_kotlinswiftfoundationbridge, docs_suspend_functions_kotlinswiftsuspendbridge, docs_value_classes_kotlinswiftvalueclassbridge [EXTRACTED 1.00]

## Communities (382 total, 339 thin omitted)

### Community 0 - "Gradle Extension & Feature Options"
Cohesion: 0.09
Nodes (66): CleanNamingSettings, CombineSettings, DefaultsAndCopySettings, EnumsSettings, FlowsSettings, FoundationSettings, IdentifiableSettings, ImmutableSettings (+58 more)

### Community 1 - "Kotlin Lexer & Flow Parsing"
Cohesion: 0.10
Nodes (27): SingleFileConstructorCopyParser, KotlinLexer, Token, TokenKind, ARROW, AT, COLON, COMMA (+19 more)

### Community 2 - "Clean Naming Parser"
Cohesion: 0.17
Nodes (12): CleanNamingScanResult, ExtensionPropertyDecl, SwiftNameValidationError, SwiftTypeRename, TopLevelFileDecl, TopLevelFunctionDecl, TopLevelPropertyDecl, CleanNamingParser (+4 more)

### Community 3 - "Type Mapping & Default Values"
Cohesion: 0.15
Nodes (14): FoundationBridge, FoundationConfig, FoundationTypeKind, BYTE_ARRAY, DURATION, INSTANT, LOCAL_DATE, LOCAL_DATE_TIME (+6 more)

### Community 4 - "SealedFunctionParam"
Cohesion: 0.32
Nodes (9): SealedFunctionParam, SealedMemberFunction, SealedMemberOwner, SealedMemberProperty, BoundTypeArg, RawSupertypeRecord, RawSuspendExtensionRecord, RawSuspendTypeRecord (+1 more)

### Community 5 - "API Notes & Sealed Enum Tests"
Cohesion: 0.11
Nodes (7): ApiNotesBuilder, ApiNotesMethod, ApiNotesProperty, ApiNotesTypeEntry, PrimitiveRefinementTest, SealedEnumGeneratorTest, SealedTypeParserTest

### Community 6 - "Result & Throws Generation"
Cohesion: 0.13
Nodes (18): EitherTypeSpec, ResultPropertyDecl, ResultThrowsFunctionDecl, ResultThrowsKind, EITHER, KOTLIN_RESULT, THROWS_MULTI, THROWS_SINGLE (+10 more)

### Community 7 - "Suspend Function Generation"
Cohesion: 0.12
Nodes (19): ParsedSwiftFunctionName, SuspendFunctionDecl, SuspendFunctionOwner, SuspendOwnerKind, CLASS_OR_OBJECT, ENUM, INTERFACE, SEALED (+11 more)

### Community 8 - "Kotlin Enum Parser"
Cohesion: 0.25
Nodes (7): KotlinEnumDecl, KotlinEnumEntry, KotlinEnumFunction, KotlinEnumFunctionParam, KotlinEnumProperty, KotlinEnumParser, SingleFileKotlinEnumParser

### Community 9 - "Kotlin Declaration Scanner"
Cohesion: 0.24
Nodes (7): KotlinDeclarationScanner, HeaderResult, InferredLiteral, NULL, Type, Unknown, PrimaryConstructor

### Community 10 - "Value Class Parser"
Cohesion: 0.25
Nodes (6): KotlinValueClassDecl, ValueClassFunction, ValueClassProperty, SingleFileValueClassParser, ValueCtorResult, ValueClassParser

### Community 11 - "Gradle Functional Tests"
Cohesion: 0.14
Nodes (3): FrameworkFunctionalTest, GenerationFunctionalTest, GradleProject

### Community 12 - "SealedHierarchy"
Cohesion: 0.15
Nodes (6): IdentifiableType, SealedHierarchy, IdentifiableArtifacts, IdentifiableGenerator, SealedEnumGenerator, DestructuredField

### Community 14 - "Sealed Type Model"
Cohesion: 0.13
Nodes (24): KotlinConstructorParam, KotlinProperty, KotlinTypeParameter, KotlinTypeRef, SealedEnumValidationError, SealedEnumValidationException, SealedKind, CLASS (+16 more)

### Community 15 - "KDoc Scanner"
Cohesion: 0.27
Nodes (3): KDocParser, SingleFileKDocScanner, DocCFormatter

### Community 17 - "KDocIndex"
Cohesion: 0.11
Nodes (12): FlowOwner, KDocComment, KDocIndex, KDocThrowEntry, FlowGenerator, GeneratedFlowArtifacts, GeneratedSwiftFile, GeneratedSuspendArtifacts (+4 more)

### Community 20 - "BridgedValueClassSpec"
Cohesion: 0.18
Nodes (6): BridgedValueClassSpec, PlatformBitSize, BITS_32, BITS_64, SwiftSupportRuntimeGenerator, ValueClassGenerator

### Community 22 - "KDoc to Swift DocC preservation"
Cohesion: 0.38
Nodes (4): inject_object_into_archive(), apply-to-framework.sh script, KDoc to Swift DocC preservation, KDoc tag to DocC callout translation

### Community 25 - "kotlin-swift-support README"
Cohesion: 0.26
Nodes (6): Bit-size integers & primitive unboxing, kotlin-swift-support README, Clang API Notes (KotlinModules.apinotes), Compiler plugin approach (SKIE, Swift Export), Read-only Swift overlay, Framework injection

### Community 26 - "Interface default method bridging (on hold)"
Cohesion: 0.67
Nodes (3): Interface default method bridging (on hold), Option B: Kotlin open base class, Option A: Swift mirror protocol

### Community 31 - "Swift Struct Parsing & Validation"
Cohesion: 0.17
Nodes (9): BridgedKotlinTypeMap, isSwiftStructKey(), observableDowncastHiddenType(), SwiftStructDecl, SwiftStructField, SwiftStructScanResult, SwiftStructValidationError, SwiftStructValidationException (+1 more)

### Community 32 - "Gradle Framework Overlay"
Cohesion: 0.11
Nodes (3): configureFrameworkTasks(), FrameworkLock, SwiftCompilerVersion

### Community 33 - "SingleFileFlowParser"
Cohesion: 0.15
Nodes (13): FlowFunctionParam, FlowKind, FLOW, SHARED_FLOW, STATE_FLOW, FlowMember, FlowMemberKind, FUNCTION (+5 more)

### Community 34 - "Immutability Model & Sendable"
Cohesion: 0.17
Nodes (12): ImmutableKind, CLASS, ENUM_CLASS, INTERFACE, OBJECT, SEALED_CLASS, SEALED_INTERFACE, ImmutableParseResult (+4 more)

### Community 35 - "Annotation Feature Docs"
Cohesion: 0.17
Nodes (14): @SwiftName annotation, Kotlin enum class to native Swift enum, KotlinBridgedEnum protocol, KotlinSwiftIdentifiableChecks_<module>.kt, @Identifiable bridging, Deep immutability validation, @Immutable to Swift 6 Sendable, KotlinBridgedStruct protocol (+6 more)

### Community 37 - "Gradle Plugin Setup"
Cohesion: 0.20
Nodes (3): defaultObjCPrefix(), frameworkModuleName(), KotlinSwiftSupportPlugin

### Community 38 - "Toolchain Plugin Settings"
Cohesion: 0.30
Nodes (17): CleanNamingSettings, CombineSettings, DefaultsAndCopySettings, EnumsSettings, FlowsSettings, FoundationSettings, IdentifiableSettings, ImmutableSettings (+9 more)

### Community 39 - "Flow, Suspend & Observable Docs"
Cohesion: 0.16
Nodes (11): CombineGenerator, Combine AnyPublisher bridge, KotlinSwiftFlowSubscription, collect / await(until:) helpers, Kotlin Flows to Swift AsyncSequence, KotlinSwiftFlowBridge.kt (rendezvous channel), deinit / AutoCloseable cleanup, Annotation-free bridging (baseClasses) (+3 more)

### Community 40 - "Immutability Validator"
Cohesion: 0.33
Nodes (3): ImmutableValidator, Checker, ScannedTypeDecl

### Community 42 - "Toolchain Settings Adapter"
Cohesion: 0.22
Nodes (18): toCore(), CoreCleanNamingSettings, CoreCombineSettings, CoreDefaultsAndCopySettings, CoreEnumsSettings, CoreFlowsSettings, CoreFoundationSettings, CoreIdentifiableSettings (+10 more)

### Community 46 - "Sealed Enum & Gradle Docs"
Cohesion: 0.28
Nodes (8): Projection mode (sealedEnum()), Sealed types to Swift enums, Sealed protocol, @SwiftEnumRepresentable mode, Gradle plugin README, Gradle generation and link tasks, Multi-module setup (sourceModules, emitAnnotation), Static frameworks only

### Community 48 - "Overlay Compile Actions"
Cohesion: 0.22
Nodes (7): XCFrameworks tied to a Swift compiler version, AttachOverlaysToXCFramework, CompileOverlay, CopyOverlayToFatFramework, DetachOverlays, moveTo(), PrepareFramework

### Community 49 - "Constructor & Copy Generation"
Cohesion: 0.30
Nodes (3): KotlinClassInitCopyDecl, ConstructorCopyGenerator, SwiftValueBridge

### Community 50 - "Observable Parser"
Cohesion: 0.20
Nodes (8): ObservableFunction, ObservableProperty, ObservableScanResult, ObservableTypeDecl, ObservableValidationError, ObservableValidationException, resolveScannedType(), ObservableParser

### Community 51 - "Declaration Models & Defaults"
Cohesion: 0.19
Nodes (11): KotlinClassInitParam, Visibility, INTERNAL, PRIVATE, PROTECTED, PUBLIC, ConstructorCopyParser, annotationArgumentsOf() (+3 more)

### Community 53 - "Result, Either & typed throws"
Cohesion: 0.18
Nodes (10): SuspendEitherStyle, RESULT, TYPED_THROWS, Either detection, KotlinThrowable: Error conformance, Result, Either & typed throws, suspendEitherStyle, Cooperative Task to Job cancellation (+2 more)

### Community 54 - "Identifiable Model"
Cohesion: 0.21
Nodes (9): IdentifiableKind, CLASS, ENUM_CLASS, OBJECT, SEALED_CLASS, SEALED_INTERFACE, IdentifiableParseResult, IdentifiableValidationError (+1 more)

### Community 55 - "Identifiable Parser"
Cohesion: 0.29
Nodes (6): IdentifiableParser, IdLookupResult, DeferredToExternalSupertype, Found, Missing, ScannedSource

### Community 58 - "Toolchain Plugin Module Config"
Cohesion: 0.17
Nodes (11): dependencies, version, jdk, version, pluginInfo, id, settingsClass, product (+3 more)

### Community 59 - "Toolchain Plugin Task Config"
Cohesion: 0.17
Nodes (11): markerDir, moduleRootDir, settings, commands, generated, sources, action, directory (+3 more)

### Community 69 - "Core Module Config"
Cohesion: 0.25
Nodes (7): version, jdk, version, product, settings, jvm, kotlin

### Community 82 - "Default arguments & idiomatic copy(...)"
Cohesion: 0.20
Nodes (9): ARC do* prefix cleanup, Default value translation, Default arguments & idiomatic copy(...), Idiomatic copy(...) replacing doCopy, DateComponents / TimeZone crash caveat, Foundation type bridging, KotlinSwiftFoundationBridge.kt, KotlinSwiftValueClassBridge.kt (+1 more)

### Community 83 - "Observation Backend Type"
Cohesion: 0.50
Nodes (3): ObservableType, COMBINE, SWIFT_OBSERVATION

## Knowledge Gaps
- **91 isolated node(s):** `BITS_32`, `BITS_64`, `FLOW`, `SHARED_FLOW`, `STATE_FLOW` (+86 more)
  These have ≤1 connection - possible missing edges or undocumented components. (Counts symbols only; 466 node(s) total have ≤1 connection when file, concept and rationale nodes are included.)
- **339 thin communities (<3 nodes) omitted from report** — run `graphify query` to explore isolated nodes.

## Suggested Questions
_Questions this graph is uniquely positioned to answer:_

- **Why does `KotlinTypeRef` connect `Sealed Type Model` to `Kotlin Lexer & Flow Parsing`, `Clean Naming Parser`, `Type Mapping & Default Values`, `SealedFunctionParam`, `Result & Throws Generation`, `Suspend Function Generation`, `Kotlin Enum Parser`, `Kotlin Declaration Scanner`, `Value Class Parser`, `SealedHierarchy`, `Result & Throws Scanner`, `Suspend Function Scanner`, `KDocIndex`, `Sealed Member Parser`, `BridgedValueClassSpec`, `SwiftDefaultValueTranslator`, `Sealed Type Single-File Parser`, `Swift Struct Parsing & Validation`, `SingleFileFlowParser`, `Immutability Model & Sendable`, `Immutability Validator`, `Constructor & Copy Generation`, `Observable Parser`, `Declaration Models & Defaults`, `Identifiable Model`, `Identifiable Parser`?**
  _High betweenness centrality (0.138) - this node is a cross-community bridge._
- **What connects `BITS_32`, `BITS_64`, `FLOW` to the rest of the system?**
  _91 weakly-connected nodes found - possible documentation gaps or missing edges._
- **Should `Gradle Extension & Feature Options` be split into smaller, more focused modules?**
  _Cohesion score 0.08644121365360304 - nodes in this community are weakly interconnected._
- **Why does `PlatformBitSize` connect `BridgedValueClassSpec` to `Gradle Extension & Feature Options`, `Clean Naming Parser`, `Type Mapping & Default Values`, `SealedFunctionParam`, `API Notes & Sealed Enum Tests`, `Result & Throws Generation`, `Suspend Function Generation`, `SealedHierarchy`, `Sealed Type Model`, `KDocIndex`, `Sealed Member Parser`, `Pipeline & Test Utilities`, `SwiftDefaultValueTranslator`, `kotlin-swift-support README`, `Swift Struct Parsing & Validation`, `Constructor & Copy Generation`?**
  _High betweenness centrality (0.060) - this node is a cross-community bridge._
- **Should `Kotlin Lexer & Flow Parsing` be split into smaller, more focused modules?**
  _Cohesion score 0.10256410256410256 - nodes in this community are weakly interconnected._
- **Why does `Token` connect `Kotlin Lexer & Flow Parsing` to `Clean Naming Parser`, `Kotlin Enum Parser`, `Kotlin Declaration Scanner`, `Value Class Parser`, `Result & Throws Scanner`, `KDoc Scanner`, `Suspend Function Scanner`, `Sealed Member Parser`, `Sealed Type Single-File Parser`, `SingleFileFlowParser`?**
  _High betweenness centrality (0.050) - this node is a cross-community bridge._
- **Should `API Notes & Sealed Enum Tests` be split into smaller, more focused modules?**
  _Cohesion score 0.10707070707070707 - nodes in this community are weakly interconnected._