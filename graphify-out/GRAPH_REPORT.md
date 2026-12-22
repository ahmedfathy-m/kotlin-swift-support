# Graph Report - kotlin-swift-support  (2026-12-22)

## Corpus Check
- 123 files · ~162,730 words
- Verdict: corpus is large enough that graph structure adds value.
- Unclassified: 9 file(s) not represented in the graph (top: .properties 2, .bat 2, (none) 1)

## Summary
- 2034 nodes · 6882 edges · 343 communities (42 shown, 301 thin omitted)
- Extraction: 98% EXTRACTED · 2% INFERRED · 0% AMBIGUOUS · INFERRED: 133 edges (avg confidence: 0.9)
- Token cost: 0 input · 0 output

## Graph Freshness
- Built from commit: `9eea5f99`
- Run `git rev-parse HEAD` and compare to check if the graph is stale.
- Run `graphify update .` after code changes (no API cost).

## Community Hubs (Navigation)
- Gradle Extension & Feature Options
- Kotlin Lexer & Flow Parsing
- Clean Naming Parser
- ObservableGenerator.kt
- SwiftStructParser.kt
- SealedHierarchy
- .generate
- .generate
- Kotlin Enum Parser
- Kotlin Declaration Scanner
- Value Class Parser
- Gradle Functional Tests
- ApiNotesBuilder
- .generate
- SingleFileParser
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
- ScannedTypeDecl
- Default arguments & idiomatic copy(...)
- FoundationTypeKind
- CLAUDE.md
- .parseSources
- Gradle Generation Tasks
- BridgedValueClassSpec
- Gradle Framework Overlay
- SingleFileFlowParser
- IdentifiableParser
- ImmutableValidatorTest
- @SwiftStruct value-type mirrors
- Gradle Plugin Setup
- Toolchain Plugin Settings
- Flow, Suspend & Observable Docs
- Toolchain plugin README
- ObservableGeneratorTest
- ObservableParser.kt
- Interface Default Method Bridging (`interfaceDefaults`, opt-in)
- AGENTS.md
- GEMINI.md
- Sealed Enum & Gradle Docs
- copilot-instructions.md
- Overlay Compile Actions
- Constructor & Copy Generation
- ImmutableKind
- KotlinObjCNaming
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
1. `KotlinTypeRef` - 174 edges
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
- `ImmutableValidator` --implements--> `Deep immutability validation`  [INFERRED]
  core/src/parser/ImmutableValidator.kt → Docs/immutable-sendable.md
- `How It Works` --references--> `Either`  [INFERRED]
  Docs/interface-defaults.md → core/src/swift/SuspendFunctionGenerator.kt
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

## Communities (343 total, 301 thin omitted)

### Community 0 - "Gradle Extension & Feature Options"
Cohesion: 0.08
Nodes (66): CleanNamingSettings, CombineSettings, DefaultsAndCopySettings, EnumsSettings, FlowsSettings, FoundationSettings, IdentifiableSettings, ImmutableSettings (+58 more)

### Community 1 - "Kotlin Lexer & Flow Parsing"
Cohesion: 0.09
Nodes (29): KotlinClassInitParam, ConstructorCopyParser, SingleFileConstructorCopyParser, KotlinLexer, Token, TokenKind, ARROW, AT (+21 more)

### Community 2 - "Clean Naming Parser"
Cohesion: 0.08
Nodes (35): CleanNamingScanResult, ExtensionFunctionDecl, ExtensionPropertyDecl, ParsedSwiftFunctionName, SwiftNameValidationError, SwiftTypeRename, TopLevelFileDecl, TopLevelFunctionDecl (+27 more)

### Community 3 - "ObservableGenerator.kt"
Cohesion: 0.13
Nodes (15): FlowFunctionParam, FlowKind, FLOW, SHARED_FLOW, STATE_FLOW, FlowMember, FlowMemberKind, FUNCTION (+7 more)

### Community 4 - "SwiftStructParser.kt"
Cohesion: 0.15
Nodes (10): BridgedKotlinTypeMap, isInterfaceMirrorKey(), isSwiftStructKey(), observableDowncastHiddenType(), SwiftStructDecl, SwiftStructField, SwiftStructScanResult, SwiftStructValidationError (+2 more)

### Community 5 - "SealedHierarchy"
Cohesion: 0.05
Nodes (38): KotlinConstructorParam, KotlinProperty, KotlinTypeParameter, SealedEnumValidationError, SealedHierarchy, SealedKind, CLASS, INTERFACE (+30 more)

### Community 6 - ".generate"
Cohesion: 0.08
Nodes (28): EitherTypeSpec, ResultPropertyDecl, ResultThrowsFunctionDecl, ResultThrowsKind, EITHER, KOTLIN_RESULT, THROWS_MULTI, THROWS_SINGLE (+20 more)

### Community 7 - ".generate"
Cohesion: 0.44
Nodes (4): TopLevelGenerator, ExtensionReceiverTarget, ResolvedExtensionFunction, ResolvedExtensionProperty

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

### Community 12 - "ApiNotesBuilder"
Cohesion: 0.14
Nodes (7): ApiNotesBuilder, ApiNotesMethod, ApiNotesProperty, ApiNotesTypeEntry, GeneratedSwiftFile, SwiftStructGenerator, GeneratedTopLevelArtifacts

### Community 13 - ".generate"
Cohesion: 0.22
Nodes (12): SuspendFunctionDecl, SuspendFunctionOwner, SuspendScanResult, ObservableSuspendContext, BridgedSuspendEntry, ExtensionReceiverSwiftTarget, GeneratedSuspendArtifacts, SuspendFunctionGenerator (+4 more)

### Community 15 - "KDoc Scanner"
Cohesion: 0.27
Nodes (3): KDocParser, SingleFileKDocScanner, DocCFormatter

### Community 17 - "KDocIndex"
Cohesion: 0.20
Nodes (5): KDocComment, KDocIndex, KDocThrowEntry, GeneratedValueClassArtifacts, ValueClassGenerator

### Community 19 - "SwiftSupportPipeline.kt"
Cohesion: 0.06
Nodes (17): SwiftNameValidationException, ObservableType, COMBINE, SWIFT_OBSERVATION, SealedEnumValidationException, ScannedSource, SealedMemberParser, MarkerAnnotations (+9 more)

### Community 20 - "PlatformBitSize"
Cohesion: 0.23
Nodes (5): PlatformBitSize, BITS_32, BITS_64, KotlinEnumGenerator, SwiftSupportRuntimeGenerator

### Community 21 - "IdentifiableType"
Cohesion: 0.17
Nodes (12): IdentifiableKind, CLASS, ENUM_CLASS, OBJECT, SEALED_CLASS, SEALED_INTERFACE, IdentifiableParseResult, IdentifiableType (+4 more)

### Community 22 - "KDoc to Swift DocC preservation"
Cohesion: 0.38
Nodes (4): inject_object_into_archive(), apply-to-framework.sh script, KDoc to Swift DocC preservation, KDoc tag to DocC callout translation

### Community 25 - "ScannedTypeDecl"
Cohesion: 0.33
Nodes (3): ImmutableValidator, Checker, ScannedTypeDecl

### Community 26 - "Default arguments & idiomatic copy(...)"
Cohesion: 0.25
Nodes (7): ARC do* prefix cleanup, Default value translation, Default arguments & idiomatic copy(...), Idiomatic copy(...) replacing doCopy, DateComponents / TimeZone crash caveat, Foundation type bridging, KotlinSwiftFoundationBridge.kt

### Community 27 - "FoundationTypeKind"
Cohesion: 0.16
Nodes (11): FoundationBridge, FoundationTypeKind, BYTE_ARRAY, DURATION, INSTANT, LOCAL_DATE, LOCAL_DATE_TIME, LOCAL_TIME (+3 more)

### Community 31 - "BridgedValueClassSpec"
Cohesion: 0.17
Nodes (3): BridgedValueClassSpec, FoundationConfig, SwiftDefaultValueTranslator

### Community 32 - "Gradle Framework Overlay"
Cohesion: 0.11
Nodes (3): configureFrameworkTasks(), FrameworkLock, SwiftCompilerVersion

### Community 34 - "IdentifiableParser"
Cohesion: 0.30
Nodes (6): IdentifiableParser, IdLookupResult, DeferredToExternalSupertype, Found, Missing, ScannedProperty

### Community 36 - "@SwiftStruct value-type mirrors"
Cohesion: 0.19
Nodes (9): @SwiftName annotation, Kotlin enum class to native Swift enum, KotlinBridgedEnum protocol, KotlinSwiftIdentifiableChecks_<module>.kt, @Identifiable bridging, KotlinBridgedStruct protocol, Opt-in Codable, @SwiftStruct value-type mirrors (+1 more)

### Community 37 - "Gradle Plugin Setup"
Cohesion: 0.20
Nodes (3): defaultObjCPrefix(), frameworkModuleName(), KotlinSwiftSupportPlugin

### Community 38 - "Toolchain Plugin Settings"
Cohesion: 0.10
Nodes (38): CleanNamingSettings, CombineSettings, DefaultsAndCopySettings, EnumsSettings, FlowsSettings, FoundationSettings, IdentifiableSettings, ImmutableSettings (+30 more)

### Community 39 - "Flow, Suspend & Observable Docs"
Cohesion: 0.29
Nodes (5): CombineGenerator, Combine AnyPublisher bridge, KotlinSwiftFlowSubscription, KotlinSwiftFlowBridge.kt (rendezvous channel), Observation vs Combine backend

### Community 40 - "Toolchain plugin README"
Cohesion: 0.23
Nodes (10): Clean naming & top-level bridging, Deep immutability validation, @Immutable to Swift 6 Sendable, deinit / AutoCloseable cleanup, Annotation-free bridging (baseClasses), @Observable class bridging, Class hierarchy mirroring (traceInheritance), Toolchain plugin README (+2 more)

### Community 42 - "ObservableParser.kt"
Cohesion: 0.40
Nodes (6): ObservableFunction, ObservableProperty, ObservableScanResult, ObservableTypeDecl, ObservableValidationError, ObservableValidationException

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
Cohesion: 0.30
Nodes (3): KotlinClassInitCopyDecl, ConstructorCopyGenerator, SwiftValueBridge

### Community 50 - "ImmutableKind"
Cohesion: 0.17
Nodes (12): ImmutableKind, CLASS, ENUM_CLASS, INTERFACE, OBJECT, SEALED_CLASS, SEALED_INTERFACE, ImmutableParseResult (+4 more)

### Community 53 - "Result, Either & typed throws"
Cohesion: 0.18
Nodes (10): SuspendEitherStyle, RESULT, TYPED_THROWS, Either detection, KotlinThrowable: Error conformance, Result, Either & typed throws, suspendEitherStyle, Cooperative Task to Job cancellation (+2 more)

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
Cohesion: 0.24
Nodes (8): Bit-size integers & primitive unboxing, KotlinSwiftValueClassBridge.kt, kotlin-swift-support README, Clang API Notes (KotlinModules.apinotes), Compiler plugin approach (SKIE, Swift Export), On-demand Kotlin bridge helpers, Read-only Swift overlay, Framework injection

## Knowledge Gaps
- **92 isolated node(s):** `Standard`, `NULL`, `Unknown`, `ARROW`, `AT` (+87 more)
  These have ≤1 connection - possible missing edges or undocumented components. (Counts symbols only; 513 node(s) total have ≤1 connection when file, concept and rationale nodes are included.)
- **301 thin communities (<3 nodes) omitted from report** — run `graphify query` to explore isolated nodes.

## Suggested Questions
_Questions this graph is uniquely positioned to answer:_

- **Why does `KotlinTypeRef` connect `Clean Naming Parser` to `Kotlin Lexer & Flow Parsing`, `ObservableGenerator.kt`, `SwiftStructParser.kt`, `SealedHierarchy`, `.generate`, `.generate`, `Kotlin Enum Parser`, `Kotlin Declaration Scanner`, `Value Class Parser`, `ApiNotesBuilder`, `.generate`, `SingleFileParser`, `Suspend Function Scanner`, `KDocIndex`, `Sealed Member Parser`, `SwiftSupportPipeline.kt`, `IdentifiableType`, `ScannedTypeDecl`, `FoundationTypeKind`, `.parseSources`, `BridgedValueClassSpec`, `SingleFileFlowParser`, `IdentifiableParser`, `ObservableParser.kt`, `Constructor & Copy Generation`, `ImmutableKind`, `KotlinObjCNaming`?**
  _High betweenness centrality (0.196) - this node is a cross-community bridge._
- **What connects `Standard`, `NULL`, `Unknown` to the rest of the system?**
  _92 weakly-connected nodes found - possible documentation gaps or missing edges._
- **Should `Gradle Extension & Feature Options` be split into smaller, more focused modules?**
  _Cohesion score 0.08070175438596491 - nodes in this community are weakly interconnected._
- **Why does `PlatformBitSize` connect `PlatformBitSize` to `Gradle Extension & Feature Options`, `Clean Naming Parser`, `ObservableGenerator.kt`, `SwiftStructParser.kt`, `SealedHierarchy`, `.generate`, `.generate`, `ApiNotesBuilder`, `.generate`, `KDocIndex`, `Sealed Member Parser`, `SwiftSupportPipeline.kt`, `IdentifiableType`, `BridgedValueClassSpec`, `Constructor & Copy Generation`, `KotlinObjCNaming`, `kotlin-swift-support README`?**
  _High betweenness centrality (0.045) - this node is a cross-community bridge._
- **Should `Kotlin Lexer & Flow Parsing` be split into smaller, more focused modules?**
  _Cohesion score 0.09358178053830228 - nodes in this community are weakly interconnected._
- **Why does `Token` connect `Kotlin Lexer & Flow Parsing` to `Clean Naming Parser`, `.generate`, `Kotlin Enum Parser`, `Kotlin Declaration Scanner`, `Value Class Parser`, `SingleFileParser`, `KDoc Scanner`, `Suspend Function Scanner`, `Sealed Member Parser`, `SingleFileFlowParser`?**
  _High betweenness centrality (0.042) - this node is a cross-community bridge._
- **Should `Clean Naming Parser` be split into smaller, more focused modules?**
  _Cohesion score 0.08328479906814211 - nodes in this community are weakly interconnected._