# Graph Report - kotlin-swift-support  (2026-12-22)

## Corpus Check
- 123 files · ~155,961 words
- Verdict: corpus is large enough that graph structure adds value.
- Unclassified: 9 file(s) not represented in the graph (top: .properties 2, .bat 2, (none) 1)

## Summary
- 2015 nodes · 6762 edges · 375 communities (42 shown, 333 thin omitted)
- Extraction: 98% EXTRACTED · 2% INFERRED · 0% AMBIGUOUS · INFERRED: 132 edges (avg confidence: 0.9)
- Token cost: 0 input · 0 output

## Graph Freshness
- Built from commit: `847b9ed5`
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
- @Observable class bridging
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
- Foundation type bridging
- Sealed Type Single-File Parser
- CLAUDE.md
- Gradle Generation Tasks
- SwiftDefaultValueTranslator
- Gradle Framework Overlay
- SingleFileFlowParser
- Immutability Model & Sendable
- Toolchain plugin README
- @SwiftStruct value-type mirrors
- Gradle Plugin Setup
- Toolchain Plugin Settings
- Flow, Suspend & Observable Docs
- Immutability Validator
- ObservableGeneratorTest
- toCore
- Interface Default Method Bridging (`interfaceDefaults`, opt-in)
- AGENTS.md
- GEMINI.md
- Sealed Enum & Gradle Docs
- copilot-instructions.md
- Overlay Compile Actions
- Constructor & Copy Generation
- Observable Parser
- Result, Either & typed throws
- Identifiable Model
- Identifiable Parser
- Identifiable Tests
- Toolchain Plugin Module Config
- Toolchain Plugin Task Config
- Foundation Bridge Tests
- Swift Struct Tests
- Clean Naming Tests
- Core Module Config
- Framework Naming
- kotlin-swift-support README
- project.yaml
- Settings

## God Nodes (most connected - your core abstractions)
1. `KotlinTypeRef` - 168 edges
2. `BridgedValueClassSpec` - 96 edges
3. `FoundationTypeKind` - 58 edges
4. `FoundationConfig` - 57 edges
5. `SealedHierarchy` - 55 edges
6. `KDocIndex` - 51 edges
7. `Token` - 50 edges
8. `Visibility` - 50 edges
9. `PlatformBitSize` - 47 edges
10. `KotlinSwiftSupportExtension` - 46 edges

## Surprising Connections (you probably didn't know these)
- `How It Works` --references--> `Either`  [INFERRED]
  Docs/interface-defaults.md → core/src/swift/SuspendFunctionGenerator.kt
- `ImmutableValidator` --implements--> `Deep immutability validation`  [INFERRED]
  core/src/parser/ImmutableValidator.kt → Docs/immutable-sendable.md
- `CleanNamingOptions` --implements--> `Clean naming & top-level bridging`  [INFERRED]
  gradle-plugin/src/main/kotlin/com/fathy/kotlinswiftsupport/gradle/FeatureOptions.kt → Docs/clean-naming.md
- `CombineOptions` --implements--> `Combine AnyPublisher bridge`  [INFERRED]
  gradle-plugin/src/main/kotlin/com/fathy/kotlinswiftsupport/gradle/FeatureOptions.kt → Docs/combine.md
- `DefaultsAndCopyOptions` --implements--> `Default arguments & idiomatic copy(...)`  [INFERRED]
  gradle-plugin/src/main/kotlin/com/fathy/kotlinswiftsupport/gradle/FeatureOptions.kt → Docs/defaults-and-copy.md

## Import Cycles
- None detected.

## Hyperedges (group relationships)
- **Annotations validated in every module** — toolchain_plugin_readme_validation_only_mode, docs_identifiable_identifiable_feature, docs_immutable_sendable_immutable_sendable_feature, docs_observables_observables_feature, docs_sealed_enums_sealed_enums_feature, docs_swift_structs_swift_structs_feature [EXTRACTED 1.00]
- **Features built on the Flow bridge** — docs_flows_flows_feature, docs_combine_combine_feature, docs_observables_observables_feature [EXTRACTED 1.00]
- **On-demand Kotlin bridge files** — readme_on_demand_kotlin_bridges, docs_foundation_kotlinswiftfoundationbridge, docs_suspend_functions_kotlinswiftsuspendbridge, docs_value_classes_kotlinswiftvalueclassbridge [EXTRACTED 1.00]

## Communities (375 total, 333 thin omitted)

### Community 0 - "Gradle Extension & Feature Options"
Cohesion: 0.05
Nodes (72): CleanNamingSettings, CombineSettings, DefaultsAndCopySettings, EnumsSettings, FlowsSettings, FoundationSettings, IdentifiableSettings, ImmutableSettings (+64 more)

### Community 1 - "Kotlin Lexer & Flow Parsing"
Cohesion: 0.10
Nodes (27): SingleFileConstructorCopyParser, KotlinLexer, Token, TokenKind, ARROW, AT, COLON, COMMA (+19 more)

### Community 2 - "Clean Naming Parser"
Cohesion: 0.15
Nodes (16): CleanNamingScanResult, ExtensionPropertyDecl, SwiftNameValidationError, SwiftNameValidationException, SwiftTypeRename, TopLevelFileDecl, TopLevelFunctionDecl, TopLevelPropertyDecl (+8 more)

### Community 4 - "SealedFunctionParam"
Cohesion: 0.61
Nodes (5): InterfaceDefaultFunction, InterfaceDefaultProperty, InterfaceDefaultsDecl, InterfaceDefaultsScanResult, InterfaceDefaultsParser

### Community 5 - "API Notes & Sealed Enum Tests"
Cohesion: 0.09
Nodes (10): FlowMemberParser, SealedMemberParser, ApiNotesBuilder, ApiNotesMethod, ApiNotesProperty, ApiNotesTypeEntry, FlowGeneratorTest, PrimitiveRefinementTest (+2 more)

### Community 6 - ".generate"
Cohesion: 0.06
Nodes (48): EitherTypeSpec, ResultPropertyDecl, ResultThrowsFunctionDecl, ResultThrowsKind, EITHER, KOTLIN_RESULT, THROWS_MULTI, THROWS_SINGLE (+40 more)

### Community 7 - "@Observable class bridging"
Cohesion: 0.22
Nodes (8): deinit / AutoCloseable cleanup, Annotation-free bridging (baseClasses), @Observable class bridging, Class hierarchy mirroring (traceInheritance), Gradle plugin README, Gradle generation and link tasks, Multi-module setup (sourceModules, emitAnnotation), Static frameworks only

### Community 8 - "Kotlin Enum Parser"
Cohesion: 0.25
Nodes (7): KotlinEnumDecl, KotlinEnumEntry, KotlinEnumFunction, KotlinEnumFunctionParam, KotlinEnumProperty, KotlinEnumParser, SingleFileKotlinEnumParser

### Community 9 - "Kotlin Declaration Scanner"
Cohesion: 0.25
Nodes (7): KotlinDeclarationScanner, HeaderResult, InferredLiteral, NULL, Type, Unknown, PrimaryConstructor

### Community 10 - "Value Class Parser"
Cohesion: 0.25
Nodes (6): KotlinValueClassDecl, ValueClassFunction, ValueClassProperty, SingleFileValueClassParser, ValueCtorResult, ValueClassParser

### Community 11 - "Gradle Functional Tests"
Cohesion: 0.14
Nodes (3): FrameworkFunctionalTest, GenerationFunctionalTest, GradleProject

### Community 12 - "SealedHierarchy"
Cohesion: 0.11
Nodes (6): SealedHierarchy, KotlinObjCNaming, SealedEnumGenerator, DestructuredField, TopLevelGenerator, ResolvedExtensionProperty

### Community 14 - "Sealed Type Model"
Cohesion: 0.10
Nodes (30): KotlinConstructorParam, KotlinProperty, KotlinTypeParameter, KotlinTypeRef, SealedEnumValidationError, SealedEnumValidationException, SealedKind, CLASS (+22 more)

### Community 15 - "KDoc Scanner"
Cohesion: 0.27
Nodes (3): KDocParser, SingleFileKDocScanner, DocCFormatter

### Community 17 - "KDocIndex"
Cohesion: 0.18
Nodes (6): FlowOwner, KDocComment, KDocIndex, KDocThrowEntry, FlowGenerator, GeneratedFlowArtifacts

### Community 19 - "SwiftSupportPipeline.kt"
Cohesion: 0.05
Nodes (21): ObservableType, COMBINE, SWIFT_OBSERVATION, BridgedKotlinTypeMap, isSwiftStructKey(), observableDowncastHiddenType(), SwiftStructDecl, SwiftStructField (+13 more)

### Community 20 - "BridgedValueClassSpec"
Cohesion: 0.11
Nodes (16): ParsedSwiftFunctionName, SealedMemberFunction, SealedMemberOwner, SealedMemberProperty, isInterfaceMirrorKey(), BridgedValueClassSpec, PlatformBitSize, BITS_32 (+8 more)

### Community 21 - "FoundationTypeKind"
Cohesion: 0.13
Nodes (14): IdentifiableType, FoundationBridge, FoundationTypeKind, BYTE_ARRAY, DURATION, INSTANT, LOCAL_DATE, LOCAL_DATE_TIME (+6 more)

### Community 22 - "KDoc to Swift DocC preservation"
Cohesion: 0.32
Nodes (5): inject_object_into_archive(), apply-to-framework.sh script, KDoc to Swift DocC preservation, KDoc tag to DocC callout translation, Framework injection

### Community 26 - "Foundation type bridging"
Cohesion: 0.50
Nodes (4): Default value translation, DateComponents / TimeZone crash caveat, Foundation type bridging, KotlinSwiftFoundationBridge.kt

### Community 32 - "Gradle Framework Overlay"
Cohesion: 0.11
Nodes (3): configureFrameworkTasks(), FrameworkLock, SwiftCompilerVersion

### Community 33 - "SingleFileFlowParser"
Cohesion: 0.19
Nodes (13): FlowFunctionParam, FlowKind, FLOW, SHARED_FLOW, STATE_FLOW, FlowMember, FlowMemberKind, FUNCTION (+5 more)

### Community 34 - "Immutability Model & Sendable"
Cohesion: 0.17
Nodes (12): ImmutableKind, CLASS, ENUM_CLASS, INTERFACE, OBJECT, SEALED_CLASS, SEALED_INTERFACE, ImmutableParseResult (+4 more)

### Community 35 - "Toolchain plugin README"
Cohesion: 0.28
Nodes (7): KotlinSwiftIdentifiableChecks_<module>.kt, @Identifiable bridging, Deep immutability validation, @Immutable to Swift 6 Sendable, Toolchain plugin README, NSObject property name collisions, Validation-only mode (generateSwift: false)

### Community 36 - "@SwiftStruct value-type mirrors"
Cohesion: 0.22
Nodes (8): @SwiftName annotation, Kotlin enum class to native Swift enum, KotlinBridgedEnum protocol, KotlinBridgedStruct protocol, Opt-in Codable, @SwiftStruct value-type mirrors, KotlinSwiftValueClassBridge.kt, Value class wrapper structs

### Community 37 - "Gradle Plugin Setup"
Cohesion: 0.20
Nodes (3): defaultObjCPrefix(), frameworkModuleName(), KotlinSwiftSupportPlugin

### Community 38 - "Toolchain Plugin Settings"
Cohesion: 0.19
Nodes (19): CleanNamingSettings, CombineSettings, DefaultsAndCopySettings, EnumsSettings, FlowsSettings, FoundationSettings, IdentifiableSettings, ImmutableSettings (+11 more)

### Community 39 - "Flow, Suspend & Observable Docs"
Cohesion: 0.29
Nodes (5): CombineGenerator, Combine AnyPublisher bridge, KotlinSwiftFlowSubscription, KotlinSwiftFlowBridge.kt (rendezvous channel), Observation vs Combine backend

### Community 40 - "Immutability Validator"
Cohesion: 0.33
Nodes (3): ImmutableValidator, Checker, ScannedTypeDecl

### Community 42 - "toCore"
Cohesion: 0.20
Nodes (19): toCore(), CoreCleanNamingSettings, CoreCombineSettings, CoreDefaultsAndCopySettings, CoreEnumsSettings, CoreFlowsSettings, CoreFoundationSettings, CoreIdentifiableSettings (+11 more)

### Community 43 - "Interface Default Method Bridging (`interfaceDefaults`, opt-in)"
Cohesion: 0.33
Nodes (5): Configuration, How It Works, Interface Default Method Bridging (`interfaceDefaults`, opt-in), Kotlin, Swift

### Community 46 - "Sealed Enum & Gradle Docs"
Cohesion: 0.60
Nodes (4): Projection mode (sealedEnum()), Sealed types to Swift enums, Sealed protocol, @SwiftEnumRepresentable mode

### Community 48 - "Overlay Compile Actions"
Cohesion: 0.22
Nodes (7): XCFrameworks tied to a Swift compiler version, AttachOverlaysToXCFramework, CompileOverlay, CopyOverlayToFatFramework, DetachOverlays, moveTo(), PrepareFramework

### Community 49 - "Constructor & Copy Generation"
Cohesion: 0.20
Nodes (6): KotlinClassInitCopyDecl, KotlinClassInitParam, ConstructorCopyParser, ConstructorCopyGenerator, SwiftValueBridge, Default arguments & idiomatic copy(...)

### Community 50 - "Observable Parser"
Cohesion: 0.20
Nodes (8): ObservableFunction, ObservableProperty, ObservableScanResult, ObservableTypeDecl, ObservableValidationError, ObservableValidationException, resolveScannedType(), ObservableParser

### Community 53 - "Result, Either & typed throws"
Cohesion: 0.22
Nodes (8): Bit-size integers & primitive unboxing, Either detection, KotlinThrowable: Error conformance, Result, Either & typed throws, Cooperative Task to Job cancellation, KotlinSwiftSuspendBridge.kt, Cancellable suspend functions, Clang API Notes (KotlinModules.apinotes)

### Community 54 - "Identifiable Model"
Cohesion: 0.21
Nodes (9): IdentifiableKind, CLASS, ENUM_CLASS, OBJECT, SEALED_CLASS, SEALED_INTERFACE, IdentifiableParseResult, IdentifiableValidationError (+1 more)

### Community 55 - "Identifiable Parser"
Cohesion: 0.23
Nodes (8): IdentifiableParser, IdLookupResult, DeferredToExternalSupertype, Found, Missing, annotationArgumentsOf(), hasAnnotation(), ScannedProperty

### Community 58 - "Toolchain Plugin Module Config"
Cohesion: 0.17
Nodes (11): dependencies, version, jdk, version, pluginInfo, id, settingsClass, product (+3 more)

### Community 59 - "Toolchain Plugin Task Config"
Cohesion: 0.17
Nodes (11): markerDir, moduleRootDir, settings, commands, generated, sources, action, directory (+3 more)

### Community 69 - "Core Module Config"
Cohesion: 0.25
Nodes (7): version, jdk, version, product, settings, jvm, kotlin

### Community 82 - "kotlin-swift-support README"
Cohesion: 0.33
Nodes (4): kotlin-swift-support README, Compiler plugin approach (SKIE, Swift Export), On-demand Kotlin bridge helpers, Read-only Swift overlay

## Knowledge Gaps
- **91 isolated node(s):** `CLASS_OR_OBJECT`, `INTERFACE`, `ENUM`, `SEALED`, `VALUE_CLASS` (+86 more)
  These have ≤1 connection - possible missing edges or undocumented components. (Counts symbols only; 511 node(s) total have ≤1 connection when file, concept and rationale nodes are included.)
- **333 thin communities (<3 nodes) omitted from report** — run `graphify query` to explore isolated nodes.

## Suggested Questions
_Questions this graph is uniquely positioned to answer:_

- **Why does `KotlinTypeRef` connect `Sealed Type Model` to `Kotlin Lexer & Flow Parsing`, `Clean Naming Parser`, `FoundationConfig`, `SealedFunctionParam`, `API Notes & Sealed Enum Tests`, `.generate`, `Kotlin Enum Parser`, `Kotlin Declaration Scanner`, `Value Class Parser`, `SealedHierarchy`, `Result & Throws Scanner`, `Suspend Function Scanner`, `Sealed Member Parser`, `SwiftSupportPipeline.kt`, `BridgedValueClassSpec`, `FoundationTypeKind`, `.generate`, `Sealed Type Single-File Parser`, `SwiftDefaultValueTranslator`, `SingleFileFlowParser`, `Immutability Model & Sendable`, `Immutability Validator`, `Constructor & Copy Generation`, `Observable Parser`, `Identifiable Model`, `Identifiable Parser`?**
  _High betweenness centrality (0.194) - this node is a cross-community bridge._
- **What connects `CLASS_OR_OBJECT`, `INTERFACE`, `ENUM` to the rest of the system?**
  _91 weakly-connected nodes found - possible documentation gaps or missing edges._
- **Should `Gradle Extension & Feature Options` be split into smaller, more focused modules?**
  _Cohesion score 0.0541280353200883 - nodes in this community are weakly interconnected._
- **Why does `Token` connect `Kotlin Lexer & Flow Parsing` to `Clean Naming Parser`, `Kotlin Enum Parser`, `Kotlin Declaration Scanner`, `Value Class Parser`, `Result & Throws Scanner`, `KDoc Scanner`, `Suspend Function Scanner`, `Sealed Member Parser`, `Sealed Type Single-File Parser`, `SingleFileFlowParser`?**
  _High betweenness centrality (0.054) - this node is a cross-community bridge._
- **Should `Kotlin Lexer & Flow Parsing` be split into smaller, more focused modules?**
  _Cohesion score 0.10432692307692308 - nodes in this community are weakly interconnected._
- **Why does `PlatformBitSize` connect `BridgedValueClassSpec` to `Gradle Extension & Feature Options`, `Clean Naming Parser`, `FoundationConfig`, `API Notes & Sealed Enum Tests`, `.generate`, `SealedHierarchy`, `KDocIndex`, `Sealed Member Parser`, `SwiftSupportPipeline.kt`, `FoundationTypeKind`, `.generate`, `SwiftDefaultValueTranslator`, `Constructor & Copy Generation`, `Result, Either & typed throws`?**
  _High betweenness centrality (0.054) - this node is a cross-community bridge._
- **Should `Clean Naming Parser` be split into smaller, more focused modules?**
  _Cohesion score 0.14711538461538462 - nodes in this community are weakly interconnected._