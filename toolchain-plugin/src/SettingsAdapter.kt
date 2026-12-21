package com.fathy.kotlinswiftsupport.toolchain

import com.fathy.kotlinswiftsupport.CleanNamingSettings as CoreCleanNamingSettings
import com.fathy.kotlinswiftsupport.CombineSettings as CoreCombineSettings
import com.fathy.kotlinswiftsupport.DefaultsAndCopySettings as CoreDefaultsAndCopySettings
import com.fathy.kotlinswiftsupport.EnumsSettings as CoreEnumsSettings
import com.fathy.kotlinswiftsupport.FlowsSettings as CoreFlowsSettings
import com.fathy.kotlinswiftsupport.FoundationSettings as CoreFoundationSettings
import com.fathy.kotlinswiftsupport.IdentifiableSettings as CoreIdentifiableSettings
import com.fathy.kotlinswiftsupport.ImmutableSettings as CoreImmutableSettings
import com.fathy.kotlinswiftsupport.InterfaceDefaultsSettings as CoreInterfaceDefaultsSettings
import com.fathy.kotlinswiftsupport.KDocSettings as CoreKDocSettings
import com.fathy.kotlinswiftsupport.ObservablesSettings as CoreObservablesSettings
import com.fathy.kotlinswiftsupport.PrimitivesSettings as CorePrimitivesSettings
import com.fathy.kotlinswiftsupport.ResultsAndThrowsSettings as CoreResultsAndThrowsSettings
import com.fathy.kotlinswiftsupport.SealedEnumsSettings as CoreSealedEnumsSettings
import com.fathy.kotlinswiftsupport.Settings as CoreSettings
import com.fathy.kotlinswiftsupport.SuspendFunctionsSettings as CoreSuspendFunctionsSettings
import com.fathy.kotlinswiftsupport.SwiftStructsSettings as CoreSwiftStructsSettings
import com.fathy.kotlinswiftsupport.ValueClassesSettings as CoreValueClassesSettings

/**
 * Adapts the Kotlin Toolchain's `@Configurable` [Settings] to the build-tool-independent settings read by
 * `SwiftSupportPipeline`. `SettingsParityTest` fails when a property is missing here or has another default.
 */
internal fun Settings.toCore(): CoreSettings = object : CoreSettings {
    override val sourceModules: List<String> = this@toCore.sourceModules
    override val outputDir: String = this@toCore.outputDir
    override val kotlinFrameworkName: String = this@toCore.kotlinFrameworkName
    override val apiNotesPath: String = this@toCore.apiNotesPath
    override val objcPrefix: String = this@toCore.objcPrefix
    override val platformBitSize: Int = this@toCore.platformBitSize
    override val generateSwift: Boolean = this@toCore.generateSwift
    override val sealedEnums: CoreSealedEnumsSettings = this@toCore.sealedEnums.toCore()
    override val enums: CoreEnumsSettings = this@toCore.enums.toCore()
    override val flows: CoreFlowsSettings = this@toCore.flows.toCore()
    override val primitives: CorePrimitivesSettings = this@toCore.primitives.toCore()
    override val identifiable: CoreIdentifiableSettings = this@toCore.identifiable.toCore()
    override val immutable: CoreImmutableSettings = this@toCore.immutable.toCore()
    override val defaultsAndCopy: CoreDefaultsAndCopySettings = this@toCore.defaultsAndCopy.toCore()
    override val foundation: CoreFoundationSettings = this@toCore.foundation.toCore()
    override val cleanNaming: CoreCleanNamingSettings = this@toCore.cleanNaming.toCore()
    override val valueClasses: CoreValueClassesSettings = this@toCore.valueClasses.toCore()
    override val kdoc: CoreKDocSettings = this@toCore.kdoc.toCore()
    override val suspendFunctions: CoreSuspendFunctionsSettings = this@toCore.suspendFunctions.toCore()
    override val resultsAndThrows: CoreResultsAndThrowsSettings = this@toCore.resultsAndThrows.toCore()
    override val observables: CoreObservablesSettings = this@toCore.observables.toCore()
    override val combine: CoreCombineSettings = this@toCore.combine.toCore()
    override val swiftStructs: CoreSwiftStructsSettings = this@toCore.swiftStructs.toCore()
    override val interfaceDefaults: CoreInterfaceDefaultsSettings = this@toCore.interfaceDefaults.toCore()
}

private fun SealedEnumsSettings.toCore(): CoreSealedEnumsSettings = object : CoreSealedEnumsSettings {
    override val enabled: Boolean = this@toCore.enabled
    override val emitAnnotation: Boolean = this@toCore.emitAnnotation
    override val exclude: List<String> = this@toCore.exclude
}

private fun EnumsSettings.toCore(): CoreEnumsSettings = object : CoreEnumsSettings {
    override val enabled: Boolean = this@toCore.enabled
    override val hideKotlinTypes: Boolean = this@toCore.hideKotlinTypes
    override val enumSuffix: String = this@toCore.enumSuffix
    override val exclude: List<String> = this@toCore.exclude
}

private fun FlowsSettings.toCore(): CoreFlowsSettings = object : CoreFlowsSettings {
    override val enabled: Boolean = this@toCore.enabled
    override val exclude: List<String> = this@toCore.exclude
}

private fun PrimitivesSettings.toCore(): CorePrimitivesSettings = object : CorePrimitivesSettings {
    override val enabled: Boolean = this@toCore.enabled
    override val exclude: List<String> = this@toCore.exclude
}

private fun IdentifiableSettings.toCore(): CoreIdentifiableSettings = object : CoreIdentifiableSettings {
    override val enabled: Boolean = this@toCore.enabled
    override val annotationName: String = this@toCore.annotationName
    override val exclude: List<String> = this@toCore.exclude
}

private fun ImmutableSettings.toCore(): CoreImmutableSettings = object : CoreImmutableSettings {
    override val enabled: Boolean = this@toCore.enabled
    override val annotationName: String = this@toCore.annotationName
    override val assumeImmutable: List<String> = this@toCore.assumeImmutable
    override val exclude: List<String> = this@toCore.exclude
}

private fun DefaultsAndCopySettings.toCore(): CoreDefaultsAndCopySettings = object : CoreDefaultsAndCopySettings {
    override val defaultArguments: Boolean = this@toCore.defaultArguments
    override val dataClassCopy: Boolean = this@toCore.dataClassCopy
    override val exclude: List<String> = this@toCore.exclude
}

private fun FoundationSettings.toCore(): CoreFoundationSettings = object : CoreFoundationSettings {
    override val enabled: Boolean = this@toCore.enabled
    override val bridgeByteArray: Boolean = this@toCore.bridgeByteArray
    override val exclude: List<String> = this@toCore.exclude
}

private fun CleanNamingSettings.toCore(): CoreCleanNamingSettings = object : CoreCleanNamingSettings {
    override val enabled: Boolean = this@toCore.enabled
    override val bridgeTopLevel: Boolean = this@toCore.bridgeTopLevel
    override val stripDoPrefix: Boolean = this@toCore.stripDoPrefix
    override val annotationName: String = this@toCore.annotationName
    override val exclude: List<String> = this@toCore.exclude
}

private fun ValueClassesSettings.toCore(): CoreValueClassesSettings = object : CoreValueClassesSettings {
    override val enabled: Boolean = this@toCore.enabled
    override val exclude: List<String> = this@toCore.exclude
}

private fun KDocSettings.toCore(): CoreKDocSettings = object : CoreKDocSettings {
    override val enabled: Boolean = this@toCore.enabled
}

private fun SuspendFunctionsSettings.toCore(): CoreSuspendFunctionsSettings = object : CoreSuspendFunctionsSettings {
    override val enabled: Boolean = this@toCore.enabled
    override val exclude: List<String> = this@toCore.exclude
}

private fun ResultsAndThrowsSettings.toCore(): CoreResultsAndThrowsSettings = object : CoreResultsAndThrowsSettings {
    override val enabled: Boolean = this@toCore.enabled
    override val eitherTypes: List<String> = this@toCore.eitherTypes
    override val suspendEitherStyle: String = this@toCore.suspendEitherStyle
    override val exclude: List<String> = this@toCore.exclude
}

private fun ObservablesSettings.toCore(): CoreObservablesSettings = object : CoreObservablesSettings {
    override val enabled: Boolean = this@toCore.enabled
    override val emitAnnotation: Boolean = this@toCore.emitAnnotation
    override val type: String = this@toCore.type
    override val traceInheritance: Boolean = this@toCore.traceInheritance
    override val baseClasses: List<String> = this@toCore.baseClasses
    override val exclude: List<String> = this@toCore.exclude
}

private fun CombineSettings.toCore(): CoreCombineSettings = object : CoreCombineSettings {
    override val enabled: Boolean = this@toCore.enabled
}

private fun SwiftStructsSettings.toCore(): CoreSwiftStructsSettings = object : CoreSwiftStructsSettings {
    override val enabled: Boolean = this@toCore.enabled
    override val annotationName: String = this@toCore.annotationName
    override val exclude: List<String> = this@toCore.exclude
}

private fun InterfaceDefaultsSettings.toCore(): CoreInterfaceDefaultsSettings = object : CoreInterfaceDefaultsSettings {
    override val enabled: Boolean = this@toCore.enabled
    override val exclude: List<String> = this@toCore.exclude
}
