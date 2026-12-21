# Graph Report - kotlin-swift-support  (2026-12-21)

## Corpus Check
- 123 files · ~152,235 words
- Verdict: corpus is large enough that graph structure adds value.
- Unclassified: 9 file(s) not represented in the graph (top: .properties 2, .bat 2, (none) 1)

## Summary
- 2009 nodes · 6714 edges · 411 communities (44 shown, 367 thin omitted)
- Extraction: 98% EXTRACTED · 2% INFERRED · 0% AMBIGUOUS · INFERRED: 130 edges (avg confidence: 0.9)
- Token cost: 0 input · 0 output

## Graph Freshness
- Built from commit: `293523fd`
- Run `git rev-parse HEAD` and compare to check if the graph is stale.
- Run `graphify update .` after code changes (no API cost).

## Community Hubs (Navigation)
- Gradle Extension & Feature Options
- Kotlin Lexer & Flow Parsing
- Clean Naming Parser
- FoundationConfig
- SealedFunctionParam
- API Notes & Sealed Enum Tests
- .generate
- BridgedValueClassSpec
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
- SwiftSupportPipeline.kt
- BridgedValueClassSpec
- FoundationTypeKind
- KDoc to Swift DocC preservation
- Settings Parity Tests
- FrameworkOverlayTest.kt
- .generate
- IdentifiableType
- Sealed Type Single-File Parser
- CLAUDE.md
- InterfaceDefaultsGeneratorTest
- Gradle Generation Tasks
- Swift Struct Parsing & Validation
- Gradle Framework Overlay
- SingleFileFlowParser
- Immutability Model & Sendable
- Toolchain plugin README
- @SwiftStruct value-type mirrors
- Gradle Plugin Setup
- Toolchain Plugin Settings
- Flow, Suspend & Observable Docs
- Immutability Validator
- Observable Generator Tests
- toCore
- Interface Default Method Bridging (`interfaceDefaults`, opt-in)
- AGENTS.md
- GEMINI.md
- Sealed Enum & Gradle Docs
- copilot-instructions.md
- Overlay Compile Actions
- Constructor & Copy Generation
- Observable Parser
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
- Clean Naming Tests
- Core Module Config
- Framework Naming
- Default arguments & idiomatic copy(...)
- project.yaml

## God Nodes (most connected - your core abstractions)
1. `KotlinTypeRef` - 161 edges
2. `BridgedValueClassSpec` - 95 edges
3. `FoundationTypeKind` - 57 edges
4. `FoundationConfig` - 57 edges
5. `SealedHierarchy` - 54 edges
6. `KDocIndex` - 51 edges
7. `Visibility` - 50 edges
8. `Token` - 50 edges
9. `PlatformBitSize` - 47 edges
10. `KotlinSwiftSupportExtension` - 46 edges

## Surprising Connections (you probably didn't know these)
- `ImmutableValidator` --implements--> `Deep immutability validation`  [INFERRED]
  core/src/parser/ImmutableValidator.kt → Docs/immutable-sendable.md
- `How It Works` --references--> `Either`  [INFERRED]
  Docs/interface-defaults.md → core/src/swift/SuspendFunctionGenerator.kt
- `PlatformBitSize` --implements--> `Bit-size integers & primitive unboxing`  [INFERRED]
  core/src/Settings.kt → Docs/primitives.md
- `SwiftDefaultValueTranslator` --implements--> `Default value translation`  [INFERRED]
  core/src/swift/SwiftDefaultValueTranslator.kt → Docs/defaults-and-copy.md
- `SealedEnumsOptions` --implements--> `Sealed types to Swift enums`  [INFERRED]
  gradle-plugin/src/main/kotlin/com/fathy/kotlinswiftsupport/gradle/FeatureOptions.kt → Docs/sealed-enums.md

## Import Cycles
- None detected.

## Hyperedges (group relationships)
- **Annotations validated in every module** — toolchain_plugin_readme_validation_only_mode, docs_identifiable_identifiable_feature, docs_immutable_sendable_immutable_sendable_feature, docs_observables_observables_feature, docs_sealed_enums_sealed_enums_feature, docs_swift_structs_swift_structs_feature [EXTRACTED 1.00]
- **Features built on the Flow bridge** — docs_flows_flows_feature, docs_combine_combine_feature, docs_observables_observables_feature [EXTRACTED 1.00]
- **On-demand Kotlin bridge files** — readme_on_demand_kotlin_bridges, docs_foundation_kotlinswiftfoundationbridge, docs_suspend_functions_kotlinswiftsuspendbridge, docs_value_classes_kotlinswiftvalueclassbridge [EXTRACTED 1.00]

## Communities (411 total, 367 thin omitted)

### Community 0 - "Gradle Extension & Feature Options"
Cohesion: 0.08
Nodes (71): CleanNamingSettings, CombineSettings, DefaultsAndCopySettings, EnumsSettings, FlowsSettings, FoundationSettings, IdentifiableSettings, ImmutableSettings (+63 more)

### Community 1 - "Kotlin Lexer & Flow Parsing"
Cohesion: 0.10
Nodes (27): SingleFileConstructorCopyParser, KotlinLexer, Token, TokenKind, ARROW, AT, COLON, COMMA (+19 more)

### Community 2 - "Clean Naming Parser"
Cohesion: 0.15
Nodes (16): CleanNamingScanResult, ExtensionPropertyDecl, ParsedSwiftFunctionName, SwiftNameValidationError, SwiftNameValidationException, SwiftTypeRename, TopLevelFileDecl, TopLevelFunctionDecl (+8 more)

### Community 3 - "FoundationConfig"
Cohesion: 0.22
Nodes (3): FoundationConfig, KotlinEnumGenerator, SwiftDefaultValueTranslator

### Community 4 - "SealedFunctionParam"
Cohesion: 0.32
Nodes (9): InterfaceDefaultFunction, InterfaceDefaultProperty, InterfaceDefaultsDecl, InterfaceDefaultsScanResult, SealedFunctionParam, SealedMemberFunction, SealedMemberOwner, SealedMemberProperty (+1 more)

### Community 5 - "API Notes & Sealed Enum Tests"
Cohesion: 0.09
Nodes (9): FlowMemberParser, ApiNotesBuilder, ApiNotesMethod, ApiNotesProperty, ApiNotesTypeEntry, FlowGeneratorTest, PrimitiveRefinementTest, SealedEnumGeneratorTest (+1 more)

### Community 6 - ".generate"
Cohesion: 0.06
Nodes (47): EitherTypeSpec, ResultPropertyDecl, ResultThrowsFunctionDecl, ResultThrowsKind, EITHER, KOTLIN_RESULT, THROWS_MULTI, THROWS_SINGLE (+39 more)

### Community 7 - "BridgedValueClassSpec"
Cohesion: 0.28
Nodes (4): FlowOwner, BridgedValueClassSpec, FlowGenerator, GeneratedFlowArtifacts

### Community 8 - "Kotlin Enum Parser"
Cohesion: 0.23
Nodes (7): KotlinEnumDecl, KotlinEnumEntry, KotlinEnumFunction, KotlinEnumFunctionParam, KotlinEnumProperty, KotlinEnumParser, SingleFileKotlinEnumParser

### Community 9 - "Kotlin Declaration Scanner"
Cohesion: 0.25
Nodes (7): KotlinDeclarationScanner, HeaderResult, InferredLiteral, NULL, Type, Unknown, PrimaryConstructor

### Community 10 - "Value Class Parser"
Cohesion: 0.23
Nodes (7): KotlinValueClassDecl, ValueClassFunction, ValueClassProperty, SingleFileValueClassParser, ValueCtorResult, ValueClassParser, Value class wrapper structs

### Community 11 - "Gradle Functional Tests"
Cohesion: 0.14
Nodes (3): FrameworkFunctionalTest, GenerationFunctionalTest, GradleProject

### Community 12 - "SealedHierarchy"
Cohesion: 0.18
Nodes (5): SealedHierarchy, SealedEnumGenerator, DestructuredField, TopLevelGenerator, ResolvedExtensionProperty

### Community 14 - "Sealed Type Model"
Cohesion: 0.12
Nodes (24): KotlinConstructorParam, KotlinProperty, KotlinTypeParameter, KotlinTypeRef, SealedEnumValidationError, SealedEnumValidationException, SealedKind, CLASS (+16 more)

### Community 15 - "KDoc Scanner"
Cohesion: 0.27
Nodes (3): KDocParser, SingleFileKDocScanner, DocCFormatter

### Community 17 - "KDocIndex"
Cohesion: 0.14
Nodes (8): KDocComment, KDocIndex, KDocThrowEntry, GeneratedInterfaceDefaultsArtifacts, GeneratedSwiftFile, SwiftStructGenerator, GeneratedValueClassArtifacts, ValueClassGenerator

### Community 19 - "SwiftSupportPipeline.kt"
Cohesion: 0.05
Nodes (16): ObservableType, COMBINE, SWIFT_OBSERVATION, ScannedSource, SealedMemberParser, MarkerAnnotations, writeIfChanged(), GenerationReport (+8 more)

### Community 20 - "BridgedValueClassSpec"
Cohesion: 0.18
Nodes (6): isInterfaceMirrorKey(), PlatformBitSize, BITS_32, BITS_64, PrimitiveSpec, SwiftSupportRuntimeGenerator

### Community 21 - "FoundationTypeKind"
Cohesion: 0.16
Nodes (11): FoundationBridge, FoundationTypeKind, BYTE_ARRAY, DURATION, INSTANT, LOCAL_DATE, LOCAL_DATE_TIME, LOCAL_TIME (+3 more)

### Community 22 - "KDoc to Swift DocC preservation"
Cohesion: 0.32
Nodes (5): inject_object_into_archive(), apply-to-framework.sh script, KDoc to Swift DocC preservation, KDoc tag to DocC callout translation, Framework injection

### Community 26 - "IdentifiableType"
Cohesion: 0.42
Nodes (3): IdentifiableType, IdentifiableArtifacts, IdentifiableGenerator

### Community 31 - "Swift Struct Parsing & Validation"
Cohesion: 0.15
Nodes (9): BridgedKotlinTypeMap, isSwiftStructKey(), observableDowncastHiddenType(), SwiftStructDecl, SwiftStructField, SwiftStructScanResult, SwiftStructValidationError, SwiftStructValidationException (+1 more)

### Community 32 - "Gradle Framework Overlay"
Cohesion: 0.11
Nodes (3): configureFrameworkTasks(), FrameworkLock, SwiftCompilerVersion

### Community 33 - "SingleFileFlowParser"
Cohesion: 0.21
Nodes (11): FlowFunctionParam, FlowKind, FLOW, SHARED_FLOW, STATE_FLOW, FlowMember, FlowMemberKind, FUNCTION (+3 more)

### Community 34 - "Immutability Model & Sendable"
Cohesion: 0.17
Nodes (12): ImmutableKind, CLASS, ENUM_CLASS, INTERFACE, OBJECT, SEALED_CLASS, SEALED_INTERFACE, ImmutableParseResult (+4 more)

### Community 35 - "Toolchain plugin README"
Cohesion: 0.19
Nodes (11): KotlinSwiftIdentifiableChecks_<module>.kt, @Identifiable bridging, Deep immutability validation, @Immutable to Swift 6 Sendable, deinit / AutoCloseable cleanup, Annotation-free bridging (baseClasses), @Observable class bridging, Class hierarchy mirroring (traceInheritance) (+3 more)

### Community 36 - "@SwiftStruct value-type mirrors"
Cohesion: 0.29
Nodes (6): @SwiftName annotation, Kotlin enum class to native Swift enum, KotlinBridgedEnum protocol, KotlinBridgedStruct protocol, Opt-in Codable, @SwiftStruct value-type mirrors

### Community 37 - "Gradle Plugin Setup"
Cohesion: 0.20
Nodes (3): defaultObjCPrefix(), frameworkModuleName(), KotlinSwiftSupportPlugin

### Community 38 - "Toolchain Plugin Settings"
Cohesion: 0.19
Nodes (19): CleanNamingSettings, CombineSettings, DefaultsAndCopySettings, EnumsSettings, FlowsSettings, FoundationSettings, IdentifiableSettings, ImmutableSettings (+11 more)

### Community 39 - "Flow, Suspend & Observable Docs"
Cohesion: 0.22
Nodes (7): CombineGenerator, Combine AnyPublisher bridge, KotlinSwiftFlowSubscription, collect / await(until:) helpers, Kotlin Flows to Swift AsyncSequence, KotlinSwiftFlowBridge.kt (rendezvous channel), Observation vs Combine backend

### Community 40 - "Immutability Validator"
Cohesion: 0.15
Nodes (13): Visibility, INTERNAL, PRIVATE, PROTECTED, PUBLIC, ImmutableValidator, Checker, annotationArgumentsOf() (+5 more)

### Community 42 - "toCore"
Cohesion: 0.20
Nodes (19): toCore(), CoreCleanNamingSettings, CoreCombineSettings, CoreDefaultsAndCopySettings, CoreEnumsSettings, CoreFlowsSettings, CoreFoundationSettings, CoreIdentifiableSettings (+11 more)

### Community 43 - "Interface Default Method Bridging (`interfaceDefaults`, opt-in)"
Cohesion: 0.33
Nodes (5): Configuration, How It Works, Interface Default Method Bridging (`interfaceDefaults`, opt-in), Kotlin, Swift

### Community 46 - "Sealed Enum & Gradle Docs"
Cohesion: 0.28
Nodes (8): Projection mode (sealedEnum()), Sealed types to Swift enums, Sealed protocol, @SwiftEnumRepresentable mode, Gradle plugin README, Gradle generation and link tasks, Multi-module setup (sourceModules, emitAnnotation), Static frameworks only

### Community 48 - "Overlay Compile Actions"
Cohesion: 0.22
Nodes (7): XCFrameworks tied to a Swift compiler version, AttachOverlaysToXCFramework, CompileOverlay, CopyOverlayToFatFramework, DetachOverlays, moveTo(), PrepareFramework

### Community 49 - "Constructor & Copy Generation"
Cohesion: 0.20
Nodes (5): KotlinClassInitCopyDecl, KotlinClassInitParam, ConstructorCopyParser, ConstructorCopyGenerator, SwiftValueBridge

### Community 50 - "Observable Parser"
Cohesion: 0.27
Nodes (7): ObservableFunction, ObservableProperty, ObservableScanResult, ObservableTypeDecl, ObservableValidationError, ObservableValidationException, ObservableParser

### Community 53 - "Result, Either & typed throws"
Cohesion: 0.22
Nodes (8): Bit-size integers & primitive unboxing, Either detection, KotlinThrowable: Error conformance, Result, Either & typed throws, Cooperative Task to Job cancellation, KotlinSwiftSuspendBridge.kt, Cancellable suspend functions, Clang API Notes (KotlinModules.apinotes)

### Community 54 - "Identifiable Model"
Cohesion: 0.21
Nodes (9): IdentifiableKind, CLASS, ENUM_CLASS, OBJECT, SEALED_CLASS, SEALED_INTERFACE, IdentifiableParseResult, IdentifiableValidationError (+1 more)

### Community 55 - "Identifiable Parser"
Cohesion: 0.32
Nodes (5): IdentifiableParser, IdLookupResult, DeferredToExternalSupertype, Found, Missing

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
Cohesion: 0.22
Nodes (9): Default value translation, DateComponents / TimeZone crash caveat, Foundation type bridging, KotlinSwiftFoundationBridge.kt, KotlinSwiftValueClassBridge.kt, kotlin-swift-support README, Compiler plugin approach (SKIE, Swift Export), On-demand Kotlin bridge helpers (+1 more)

## Knowledge Gaps
- **91 isolated node(s):** `BITS_32`, `BITS_64`, `FLOW`, `SHARED_FLOW`, `STATE_FLOW` (+86 more)
  These have ≤1 connection - possible missing edges or undocumented components. (Counts symbols only; 512 node(s) total have ≤1 connection when file, concept and rationale nodes are included.)
- **367 thin communities (<3 nodes) omitted from report** — run `graphify query` to explore isolated nodes.

## Suggested Questions
_Questions this graph is uniquely positioned to answer:_

- **Why does `KotlinTypeRef` connect `Sealed Type Model` to `Kotlin Lexer & Flow Parsing`, `Clean Naming Parser`, `FoundationConfig`, `SealedFunctionParam`, `API Notes & Sealed Enum Tests`, `.generate`, `BridgedValueClassSpec`, `Kotlin Enum Parser`, `Kotlin Declaration Scanner`, `Value Class Parser`, `SealedHierarchy`, `Result & Throws Scanner`, `Suspend Function Scanner`, `KDocIndex`, `Sealed Member Parser`, `BridgedValueClassSpec`, `FoundationTypeKind`, `.generate`, `IdentifiableType`, `Sealed Type Single-File Parser`, `Swift Struct Parsing & Validation`, `SingleFileFlowParser`, `Immutability Model & Sendable`, `Immutability Validator`, `Constructor & Copy Generation`, `Observable Parser`, `Identifiable Model`, `Identifiable Parser`?**
  _High betweenness centrality (0.127) - this node is a cross-community bridge._
- **What connects `BITS_32`, `BITS_64`, `FLOW` to the rest of the system?**
  _91 weakly-connected nodes found - possible documentation gaps or missing edges._
- **Should `Gradle Extension & Feature Options` be split into smaller, more focused modules?**
  _Cohesion score 0.0825068870523416 - nodes in this community are weakly interconnected._
- **Why does `Token` connect `Kotlin Lexer & Flow Parsing` to `Clean Naming Parser`, `Kotlin Enum Parser`, `Kotlin Declaration Scanner`, `Value Class Parser`, `Result & Throws Scanner`, `KDoc Scanner`, `Suspend Function Scanner`, `Sealed Member Parser`, `Sealed Type Single-File Parser`, `SingleFileFlowParser`?**
  _High betweenness centrality (0.052) - this node is a cross-community bridge._
- **Should `Kotlin Lexer & Flow Parsing` be split into smaller, more focused modules?**
  _Cohesion score 0.10432692307692308 - nodes in this community are weakly interconnected._
- **Why does `PlatformBitSize` connect `BridgedValueClassSpec` to `Gradle Extension & Feature Options`, `Clean Naming Parser`, `FoundationConfig`, `SealedFunctionParam`, `API Notes & Sealed Enum Tests`, `.generate`, `BridgedValueClassSpec`, `Kotlin Enum Parser`, `Value Class Parser`, `SealedHierarchy`, `Sealed Type Model`, `KDocIndex`, `Sealed Member Parser`, `SwiftSupportPipeline.kt`, `.generate`, `IdentifiableType`, `Swift Struct Parsing & Validation`, `Constructor & Copy Generation`, `Result, Either & typed throws`?**
  _High betweenness centrality (0.051) - this node is a cross-community bridge._
- **Should `Clean Naming Parser` be split into smaller, more focused modules?**
  _Cohesion score 0.1485576923076923 - nodes in this community are weakly interconnected._