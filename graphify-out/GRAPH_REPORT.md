# Graph Report - kotlin-swift-support  (2026-12-22)

## Corpus Check
- 123 files · ~161,513 words
- Verdict: corpus is large enough that graph structure adds value.
- Unclassified: 9 file(s) not represented in the graph (top: .properties 2, .bat 2, (none) 1)

## Summary
- 2030 nodes · 6865 edges · 338 communities (39 shown, 299 thin omitted)
- Extraction: 98% EXTRACTED · 2% INFERRED · 0% AMBIGUOUS · INFERRED: 133 edges (avg confidence: 0.9)
- Token cost: 0 input · 0 output

## Graph Freshness
- Built from commit: `5a4fa451`
- Run `git rev-parse HEAD` and compare to check if the graph is stale.
- Run `graphify update .` after code changes (no API cost).

## Community Hubs (Navigation)
- Gradle Extension & Feature Options
- Kotlin Lexer & Flow Parsing
- Clean Naming Parser
- FoundationTypeKind
- SwiftStructParser.kt
- API Notes & Sealed Enum Tests
- .generate
- .generate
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
- PlatformBitSize
- IdentifiableType
- KDoc to Swift DocC preservation
- Settings Parity Tests
- FrameworkOverlayTest.kt
- InterfaceDefaultsGenerator.kt
- Foundation type bridging
- BridgedValueClassSpec
- CLAUDE.md
- InterfaceDefaultsGeneratorTest
- Gradle Generation Tasks
- .escapeSwiftIdentifier
- Gradle Framework Overlay
- SingleFileFlowParser
- @SwiftStruct value-type mirrors
- Gradle Plugin Setup
- Toolchain Plugin Settings
- Flow, Suspend & Observable Docs
- ObservableGeneratorTest
- toCore
- Interface Default Method Bridging (`interfaceDefaults`, opt-in)
- AGENTS.md
- GEMINI.md
- Sealed Enum & Gradle Docs
- copilot-instructions.md
- Overlay Compile Actions
- Constructor & Copy Generation
- ScannedTypeDecl
- Result, Either & typed throws
- Identifiable Tests
- Toolchain Plugin Module Config
- Toolchain Plugin Task Config
- Foundation Bridge Tests
- Swift Struct Tests
- Settings
- Core Module Config
- Framework Naming
- kotlin-swift-support README
- project.yaml
- Settings
- Settings

## God Nodes (most connected - your core abstractions)
1. `KotlinTypeRef` - 172 edges
2. `BridgedValueClassSpec` - 98 edges
3. `FoundationTypeKind` - 61 edges
4. `FoundationConfig` - 60 edges
5. `SealedHierarchy` - 57 edges
6. `KDocIndex` - 52 edges
7. `Token` - 50 edges
8. `Visibility` - 50 edges
9. `PlatformBitSize` - 48 edges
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

## Communities (338 total, 299 thin omitted)

### Community 0 - "Gradle Extension & Feature Options"
Cohesion: 0.08
Nodes (66): CleanNamingSettings, CombineSettings, DefaultsAndCopySettings, EnumsSettings, FlowsSettings, FoundationSettings, IdentifiableSettings, ImmutableSettings (+58 more)

### Community 1 - "Kotlin Lexer & Flow Parsing"
Cohesion: 0.10
Nodes (28): ConstructorCopyParser, SingleFileConstructorCopyParser, KotlinLexer, Token, TokenKind, ARROW, AT, COLON (+20 more)

### Community 2 - "Clean Naming Parser"
Cohesion: 0.15
Nodes (18): CleanNamingScanResult, ExtensionFunctionDecl, ExtensionPropertyDecl, ParsedSwiftFunctionName, SwiftNameValidationError, SwiftTypeRename, TopLevelFileDecl, TopLevelFunctionDecl (+10 more)

### Community 3 - "FoundationTypeKind"
Cohesion: 0.17
Nodes (12): FlowOwner, FlowGenerator, FoundationConfig, FoundationTypeKind, BYTE_ARRAY, DURATION, INSTANT, LOCAL_DATE (+4 more)

### Community 4 - "SwiftStructParser.kt"
Cohesion: 0.16
Nodes (9): BridgedKotlinTypeMap, isSwiftStructKey(), observableDowncastHiddenType(), SwiftStructDecl, SwiftStructField, SwiftStructScanResult, SwiftStructValidationError, SwiftStructValidationException (+1 more)

### Community 5 - "API Notes & Sealed Enum Tests"
Cohesion: 0.09
Nodes (11): FlowMemberParser, SealedMemberParser, SealedTypeParser, ApiNotesBuilder, ApiNotesMethod, ApiNotesProperty, ApiNotesTypeEntry, FlowGeneratorTest (+3 more)

### Community 6 - ".generate"
Cohesion: 0.06
Nodes (51): EitherTypeSpec, ResultPropertyDecl, ResultThrowsFunctionDecl, ResultThrowsKind, EITHER, KOTLIN_RESULT, THROWS_MULTI, THROWS_SINGLE (+43 more)

### Community 7 - ".generate"
Cohesion: 0.27
Nodes (5): KotlinEnumDecl, TopLevelGenerator, ExtensionReceiverTarget, ResolvedExtensionFunction, ResolvedExtensionProperty

### Community 8 - "Kotlin Enum Parser"
Cohesion: 0.25
Nodes (6): KotlinEnumEntry, KotlinEnumFunction, KotlinEnumFunctionParam, KotlinEnumProperty, KotlinEnumParser, SingleFileKotlinEnumParser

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
Cohesion: 0.19
Nodes (6): SealedHierarchy, SealedMemberFunction, SealedMemberOwner, SealedMemberProperty, SealedEnumGenerator, DestructuredField

### Community 14 - "Sealed Type Model"
Cohesion: 0.12
Nodes (27): KotlinConstructorParam, KotlinProperty, KotlinTypeParameter, SealedEnumValidationError, SealedKind, CLASS, INTERFACE, SealedSubtype (+19 more)

### Community 15 - "KDoc Scanner"
Cohesion: 0.27
Nodes (3): KDocParser, SingleFileKDocScanner, DocCFormatter

### Community 17 - "KDocIndex"
Cohesion: 0.15
Nodes (7): KDocComment, KDocIndex, KDocThrowEntry, GeneratedFlowArtifacts, KotlinEnumGenerator, GeneratedSwiftFile, SwiftStructGenerator

### Community 19 - "SwiftSupportPipeline.kt"
Cohesion: 0.05
Nodes (16): SwiftNameValidationException, ObservableType, COMBINE, SWIFT_OBSERVATION, SealedEnumValidationException, ScannedSource, MarkerAnnotations, writeIfChanged() (+8 more)

### Community 20 - "PlatformBitSize"
Cohesion: 0.13
Nodes (9): isInterfaceMirrorKey(), PlatformBitSize, BITS_32, BITS_64, FoundationBridge, FoundationTypeSpec, PrimitiveSpec, SwiftSupportRuntimeGenerator (+1 more)

### Community 21 - "IdentifiableType"
Cohesion: 0.42
Nodes (3): IdentifiableType, IdentifiableArtifacts, IdentifiableGenerator

### Community 25 - "InterfaceDefaultsGenerator.kt"
Cohesion: 0.27
Nodes (8): InterfaceDefaultFunction, InterfaceDefaultProperty, InterfaceDefaultsDecl, InterfaceDefaultsScanResult, InterfaceDefaultsParser, GeneratedInterfaceDefaultsArtifacts, InterfaceDefaultsGenerator, InterfaceRenderSpec

### Community 26 - "Foundation type bridging"
Cohesion: 0.40
Nodes (5): DateComponents / TimeZone crash caveat, Foundation type bridging, KotlinSwiftFoundationBridge.kt, KotlinSwiftValueClassBridge.kt, On-demand Kotlin bridge helpers

### Community 27 - "BridgedValueClassSpec"
Cohesion: 0.26
Nodes (3): BridgedValueClassSpec, GeneratedValueClassArtifacts, ValueClassGenerator

### Community 32 - "Gradle Framework Overlay"
Cohesion: 0.11
Nodes (3): configureFrameworkTasks(), FrameworkLock, SwiftCompilerVersion

### Community 33 - "SingleFileFlowParser"
Cohesion: 0.21
Nodes (11): FlowFunctionParam, FlowKind, FLOW, SHARED_FLOW, STATE_FLOW, FlowMember, FlowMemberKind, FUNCTION (+3 more)

### Community 36 - "@SwiftStruct value-type mirrors"
Cohesion: 0.18
Nodes (13): @SwiftName annotation, Kotlin enum class to native Swift enum, KotlinBridgedEnum protocol, KotlinSwiftIdentifiableChecks_<module>.kt, @Identifiable bridging, Deep immutability validation, @Immutable to Swift 6 Sendable, KotlinBridgedStruct protocol (+5 more)

### Community 37 - "Gradle Plugin Setup"
Cohesion: 0.20
Nodes (3): defaultObjCPrefix(), frameworkModuleName(), KotlinSwiftSupportPlugin

### Community 38 - "Toolchain Plugin Settings"
Cohesion: 0.19
Nodes (19): CleanNamingSettings, CombineSettings, DefaultsAndCopySettings, EnumsSettings, FlowsSettings, FoundationSettings, IdentifiableSettings, ImmutableSettings (+11 more)

### Community 39 - "Flow, Suspend & Observable Docs"
Cohesion: 0.22
Nodes (7): CombineGenerator, Combine AnyPublisher bridge, KotlinSwiftFlowSubscription, collect / await(until:) helpers, Kotlin Flows to Swift AsyncSequence, KotlinSwiftFlowBridge.kt (rendezvous channel), Observation vs Combine backend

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
Cohesion: 0.19
Nodes (6): KotlinClassInitCopyDecl, KotlinClassInitParam, ConstructorCopyGenerator, SwiftValueBridge, Default value translation, Default arguments & idiomatic copy(...)

### Community 50 - "ScannedTypeDecl"
Cohesion: 0.05
Nodes (41): IdentifiableKind, CLASS, ENUM_CLASS, OBJECT, SEALED_CLASS, SEALED_INTERFACE, IdentifiableParseResult, IdentifiableValidationError (+33 more)

### Community 53 - "Result, Either & typed throws"
Cohesion: 0.18
Nodes (10): deinit / AutoCloseable cleanup, Annotation-free bridging (baseClasses), @Observable class bridging, Class hierarchy mirroring (traceInheritance), Either detection, KotlinThrowable: Error conformance, Result, Either & typed throws, Cooperative Task to Job cancellation (+2 more)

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
Cohesion: 0.22
Nodes (8): inject_object_into_archive(), apply-to-framework.sh script, Bit-size integers & primitive unboxing, kotlin-swift-support README, Clang API Notes (KotlinModules.apinotes), Compiler plugin approach (SKIE, Swift Export), Read-only Swift overlay, Framework injection

## Knowledge Gaps
- **92 isolated node(s):** `CLASS_OR_OBJECT`, `INTERFACE`, `ENUM`, `SEALED`, `VALUE_CLASS` (+87 more)
  These have ≤1 connection - possible missing edges or undocumented components. (Counts symbols only; 512 node(s) total have ≤1 connection when file, concept and rationale nodes are included.)
- **299 thin communities (<3 nodes) omitted from report** — run `graphify query` to explore isolated nodes.

## Suggested Questions
_Questions this graph is uniquely positioned to answer:_

- **Why does `KotlinTypeRef` connect `.generate` to `Kotlin Lexer & Flow Parsing`, `Clean Naming Parser`, `FoundationTypeKind`, `SwiftStructParser.kt`, `API Notes & Sealed Enum Tests`, `.generate`, `Kotlin Enum Parser`, `Kotlin Declaration Scanner`, `Value Class Parser`, `SealedHierarchy`, `Result & Throws Scanner`, `Sealed Type Model`, `Suspend Function Scanner`, `KDocIndex`, `Sealed Member Parser`, `SwiftSupportPipeline.kt`, `PlatformBitSize`, `IdentifiableType`, `InterfaceDefaultsGenerator.kt`, `BridgedValueClassSpec`, `.escapeSwiftIdentifier`, `SingleFileFlowParser`, `Constructor & Copy Generation`, `ScannedTypeDecl`?**
  _High betweenness centrality (0.156) - this node is a cross-community bridge._
- **What connects `CLASS_OR_OBJECT`, `INTERFACE`, `ENUM` to the rest of the system?**
  _92 weakly-connected nodes found - possible documentation gaps or missing edges._
- **Should `Gradle Extension & Feature Options` be split into smaller, more focused modules?**
  _Cohesion score 0.08070175438596491 - nodes in this community are weakly interconnected._
- **Why does `PlatformBitSize` connect `PlatformBitSize` to `Gradle Extension & Feature Options`, `Clean Naming Parser`, `FoundationTypeKind`, `SwiftStructParser.kt`, `API Notes & Sealed Enum Tests`, `.generate`, `.generate`, `SealedHierarchy`, `KDocIndex`, `Sealed Member Parser`, `SwiftSupportPipeline.kt`, `IdentifiableType`, `InterfaceDefaultsGenerator.kt`, `BridgedValueClassSpec`, `.escapeSwiftIdentifier`, `Constructor & Copy Generation`, `kotlin-swift-support README`?**
  _High betweenness centrality (0.071) - this node is a cross-community bridge._
- **Should `Kotlin Lexer & Flow Parsing` be split into smaller, more focused modules?**
  _Cohesion score 0.09995477159656264 - nodes in this community are weakly interconnected._
- **Why does `Token` connect `Kotlin Lexer & Flow Parsing` to `Clean Naming Parser`, `Kotlin Enum Parser`, `Kotlin Declaration Scanner`, `Value Class Parser`, `Result & Throws Scanner`, `Sealed Type Model`, `KDoc Scanner`, `Suspend Function Scanner`, `Sealed Member Parser`, `SingleFileFlowParser`?**
  _High betweenness centrality (0.047) - this node is a cross-community bridge._
- **Should `Clean Naming Parser` be split into smaller, more focused modules?**
  _Cohesion score 0.14918414918414918 - nodes in this community are weakly interconnected._