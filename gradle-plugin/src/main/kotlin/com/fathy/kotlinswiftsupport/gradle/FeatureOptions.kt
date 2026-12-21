package com.fathy.kotlinswiftsupport.gradle

import com.fathy.kotlinswiftsupport.CleanNamingSettings
import com.fathy.kotlinswiftsupport.CombineSettings
import com.fathy.kotlinswiftsupport.DefaultsAndCopySettings
import com.fathy.kotlinswiftsupport.EnumsSettings
import com.fathy.kotlinswiftsupport.FlowsSettings
import com.fathy.kotlinswiftsupport.FoundationSettings
import com.fathy.kotlinswiftsupport.IdentifiableSettings
import com.fathy.kotlinswiftsupport.ImmutableSettings
import com.fathy.kotlinswiftsupport.InterfaceDefaultsSettings
import com.fathy.kotlinswiftsupport.KDocSettings
import com.fathy.kotlinswiftsupport.ObservablesSettings
import com.fathy.kotlinswiftsupport.PrimitivesSettings
import com.fathy.kotlinswiftsupport.ResultsAndThrowsSettings
import com.fathy.kotlinswiftsupport.SealedEnumsSettings
import com.fathy.kotlinswiftsupport.SuspendFunctionsSettings
import com.fathy.kotlinswiftsupport.SwiftStructsSettings
import com.fathy.kotlinswiftsupport.ValueClassesSettings
import org.gradle.api.provider.ListProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input

// Gradle counterparts of the settings groups in core's Settings.kt, which documents every option. Defaults are
// read from there; `SettingsParityTest` fails when an option is missing here.

abstract class SealedEnumsOptions {
    @get:Input
    abstract val enabled: Property<Boolean>

    @get:Input
    abstract val emitAnnotation: Property<Boolean>

    @get:Input
    abstract val exclude: ListProperty<String>

    init {
        val defaults = object : SealedEnumsSettings {}
        enabled.convention(defaults.enabled)
        emitAnnotation.convention(defaults.emitAnnotation)
        exclude.convention(defaults.exclude)
    }

    internal fun toCore(): SealedEnumsSettings = object : SealedEnumsSettings {
        override val enabled: Boolean = this@SealedEnumsOptions.enabled.get()
        override val emitAnnotation: Boolean = this@SealedEnumsOptions.emitAnnotation.get()
        override val exclude: List<String> = this@SealedEnumsOptions.exclude.get()
    }
}

abstract class EnumsOptions {
    @get:Input
    abstract val enabled: Property<Boolean>

    @get:Input
    abstract val hideKotlinTypes: Property<Boolean>

    @get:Input
    abstract val enumSuffix: Property<String>

    @get:Input
    abstract val exclude: ListProperty<String>

    init {
        val defaults = object : EnumsSettings {}
        enabled.convention(defaults.enabled)
        hideKotlinTypes.convention(defaults.hideKotlinTypes)
        enumSuffix.convention(defaults.enumSuffix)
        exclude.convention(defaults.exclude)
    }

    internal fun toCore(): EnumsSettings = object : EnumsSettings {
        override val enabled: Boolean = this@EnumsOptions.enabled.get()
        override val hideKotlinTypes: Boolean = this@EnumsOptions.hideKotlinTypes.get()
        override val enumSuffix: String = this@EnumsOptions.enumSuffix.get()
        override val exclude: List<String> = this@EnumsOptions.exclude.get()
    }
}

abstract class FlowsOptions {
    @get:Input
    abstract val enabled: Property<Boolean>

    @get:Input
    abstract val exclude: ListProperty<String>

    init {
        val defaults = object : FlowsSettings {}
        enabled.convention(defaults.enabled)
        exclude.convention(defaults.exclude)
    }

    internal fun toCore(): FlowsSettings = object : FlowsSettings {
        override val enabled: Boolean = this@FlowsOptions.enabled.get()
        override val exclude: List<String> = this@FlowsOptions.exclude.get()
    }
}

abstract class PrimitivesOptions {
    @get:Input
    abstract val enabled: Property<Boolean>

    @get:Input
    abstract val exclude: ListProperty<String>

    init {
        val defaults = object : PrimitivesSettings {}
        enabled.convention(defaults.enabled)
        exclude.convention(defaults.exclude)
    }

    internal fun toCore(): PrimitivesSettings = object : PrimitivesSettings {
        override val enabled: Boolean = this@PrimitivesOptions.enabled.get()
        override val exclude: List<String> = this@PrimitivesOptions.exclude.get()
    }
}

abstract class IdentifiableOptions {
    @get:Input
    abstract val enabled: Property<Boolean>

    @get:Input
    abstract val annotationName: Property<String>

    @get:Input
    abstract val exclude: ListProperty<String>

    init {
        val defaults = object : IdentifiableSettings {}
        enabled.convention(defaults.enabled)
        annotationName.convention(defaults.annotationName)
        exclude.convention(defaults.exclude)
    }

    internal fun toCore(): IdentifiableSettings = object : IdentifiableSettings {
        override val enabled: Boolean = this@IdentifiableOptions.enabled.get()
        override val annotationName: String = this@IdentifiableOptions.annotationName.get()
        override val exclude: List<String> = this@IdentifiableOptions.exclude.get()
    }
}

abstract class ImmutableOptions {
    @get:Input
    abstract val enabled: Property<Boolean>

    @get:Input
    abstract val annotationName: Property<String>

    @get:Input
    abstract val assumeImmutable: ListProperty<String>

    @get:Input
    abstract val exclude: ListProperty<String>

    init {
        val defaults = object : ImmutableSettings {}
        enabled.convention(defaults.enabled)
        annotationName.convention(defaults.annotationName)
        assumeImmutable.convention(defaults.assumeImmutable)
        exclude.convention(defaults.exclude)
    }

    internal fun toCore(): ImmutableSettings = object : ImmutableSettings {
        override val enabled: Boolean = this@ImmutableOptions.enabled.get()
        override val annotationName: String = this@ImmutableOptions.annotationName.get()
        override val assumeImmutable: List<String> = this@ImmutableOptions.assumeImmutable.get()
        override val exclude: List<String> = this@ImmutableOptions.exclude.get()
    }
}

abstract class DefaultsAndCopyOptions {
    @get:Input
    abstract val defaultArguments: Property<Boolean>

    @get:Input
    abstract val dataClassCopy: Property<Boolean>

    @get:Input
    abstract val exclude: ListProperty<String>

    init {
        val defaults = object : DefaultsAndCopySettings {}
        defaultArguments.convention(defaults.defaultArguments)
        dataClassCopy.convention(defaults.dataClassCopy)
        exclude.convention(defaults.exclude)
    }

    internal fun toCore(): DefaultsAndCopySettings = object : DefaultsAndCopySettings {
        override val defaultArguments: Boolean = this@DefaultsAndCopyOptions.defaultArguments.get()
        override val dataClassCopy: Boolean = this@DefaultsAndCopyOptions.dataClassCopy.get()
        override val exclude: List<String> = this@DefaultsAndCopyOptions.exclude.get()
    }
}

abstract class FoundationOptions {
    @get:Input
    abstract val enabled: Property<Boolean>

    @get:Input
    abstract val bridgeByteArray: Property<Boolean>

    @get:Input
    abstract val exclude: ListProperty<String>

    init {
        val defaults = object : FoundationSettings {}
        enabled.convention(defaults.enabled)
        bridgeByteArray.convention(defaults.bridgeByteArray)
        exclude.convention(defaults.exclude)
    }

    internal fun toCore(): FoundationSettings = object : FoundationSettings {
        override val enabled: Boolean = this@FoundationOptions.enabled.get()
        override val bridgeByteArray: Boolean = this@FoundationOptions.bridgeByteArray.get()
        override val exclude: List<String> = this@FoundationOptions.exclude.get()
    }
}

abstract class CleanNamingOptions {
    @get:Input
    abstract val enabled: Property<Boolean>

    @get:Input
    abstract val bridgeTopLevel: Property<Boolean>

    @get:Input
    abstract val stripDoPrefix: Property<Boolean>

    @get:Input
    abstract val annotationName: Property<String>

    @get:Input
    abstract val exclude: ListProperty<String>

    init {
        val defaults = object : CleanNamingSettings {}
        enabled.convention(defaults.enabled)
        bridgeTopLevel.convention(defaults.bridgeTopLevel)
        stripDoPrefix.convention(defaults.stripDoPrefix)
        annotationName.convention(defaults.annotationName)
        exclude.convention(defaults.exclude)
    }

    internal fun toCore(): CleanNamingSettings = object : CleanNamingSettings {
        override val enabled: Boolean = this@CleanNamingOptions.enabled.get()
        override val bridgeTopLevel: Boolean = this@CleanNamingOptions.bridgeTopLevel.get()
        override val stripDoPrefix: Boolean = this@CleanNamingOptions.stripDoPrefix.get()
        override val annotationName: String = this@CleanNamingOptions.annotationName.get()
        override val exclude: List<String> = this@CleanNamingOptions.exclude.get()
    }
}

abstract class ValueClassesOptions {
    @get:Input
    abstract val enabled: Property<Boolean>

    @get:Input
    abstract val exclude: ListProperty<String>

    init {
        val defaults = object : ValueClassesSettings {}
        enabled.convention(defaults.enabled)
        exclude.convention(defaults.exclude)
    }

    internal fun toCore(): ValueClassesSettings = object : ValueClassesSettings {
        override val enabled: Boolean = this@ValueClassesOptions.enabled.get()
        override val exclude: List<String> = this@ValueClassesOptions.exclude.get()
    }
}

abstract class KDocOptions {
    @get:Input
    abstract val enabled: Property<Boolean>

    init {
        val defaults = object : KDocSettings {}
        enabled.convention(defaults.enabled)
    }

    internal fun toCore(): KDocSettings = object : KDocSettings {
        override val enabled: Boolean = this@KDocOptions.enabled.get()
    }
}

abstract class SuspendFunctionsOptions {
    @get:Input
    abstract val enabled: Property<Boolean>

    @get:Input
    abstract val exclude: ListProperty<String>

    init {
        val defaults = object : SuspendFunctionsSettings {}
        enabled.convention(defaults.enabled)
        exclude.convention(defaults.exclude)
    }

    internal fun toCore(): SuspendFunctionsSettings = object : SuspendFunctionsSettings {
        override val enabled: Boolean = this@SuspendFunctionsOptions.enabled.get()
        override val exclude: List<String> = this@SuspendFunctionsOptions.exclude.get()
    }
}

abstract class ResultsAndThrowsOptions {
    @get:Input
    abstract val enabled: Property<Boolean>

    @get:Input
    abstract val eitherTypes: ListProperty<String>

    @get:Input
    abstract val suspendEitherStyle: Property<String>

    @get:Input
    abstract val exclude: ListProperty<String>

    init {
        val defaults = object : ResultsAndThrowsSettings {}
        enabled.convention(defaults.enabled)
        eitherTypes.convention(defaults.eitherTypes)
        suspendEitherStyle.convention(defaults.suspendEitherStyle)
        exclude.convention(defaults.exclude)
    }

    internal fun toCore(): ResultsAndThrowsSettings = object : ResultsAndThrowsSettings {
        override val enabled: Boolean = this@ResultsAndThrowsOptions.enabled.get()
        override val eitherTypes: List<String> = this@ResultsAndThrowsOptions.eitherTypes.get()
        override val suspendEitherStyle: String = this@ResultsAndThrowsOptions.suspendEitherStyle.get()
        override val exclude: List<String> = this@ResultsAndThrowsOptions.exclude.get()
    }
}

abstract class ObservablesOptions {
    @get:Input
    abstract val enabled: Property<Boolean>

    @get:Input
    abstract val emitAnnotation: Property<Boolean>

    @get:Input
    abstract val type: Property<String>

    @get:Input
    abstract val traceInheritance: Property<Boolean>

    @get:Input
    abstract val baseClasses: ListProperty<String>

    @get:Input
    abstract val exclude: ListProperty<String>

    init {
        val defaults = object : ObservablesSettings {}
        enabled.convention(defaults.enabled)
        emitAnnotation.convention(defaults.emitAnnotation)
        type.convention(defaults.type)
        traceInheritance.convention(defaults.traceInheritance)
        baseClasses.convention(defaults.baseClasses)
        exclude.convention(defaults.exclude)
    }

    internal fun toCore(): ObservablesSettings = object : ObservablesSettings {
        override val enabled: Boolean = this@ObservablesOptions.enabled.get()
        override val emitAnnotation: Boolean = this@ObservablesOptions.emitAnnotation.get()
        override val type: String = this@ObservablesOptions.type.get()
        override val traceInheritance: Boolean = this@ObservablesOptions.traceInheritance.get()
        override val baseClasses: List<String> = this@ObservablesOptions.baseClasses.get()
        override val exclude: List<String> = this@ObservablesOptions.exclude.get()
    }
}

abstract class CombineOptions {
    @get:Input
    abstract val enabled: Property<Boolean>

    init {
        val defaults = object : CombineSettings {}
        enabled.convention(defaults.enabled)
    }

    internal fun toCore(): CombineSettings = object : CombineSettings {
        override val enabled: Boolean = this@CombineOptions.enabled.get()
    }
}

abstract class SwiftStructsOptions {
    @get:Input
    abstract val enabled: Property<Boolean>

    @get:Input
    abstract val annotationName: Property<String>

    @get:Input
    abstract val exclude: ListProperty<String>

    init {
        val defaults = object : SwiftStructsSettings {}
        enabled.convention(defaults.enabled)
        annotationName.convention(defaults.annotationName)
        exclude.convention(defaults.exclude)
    }

    internal fun toCore(): SwiftStructsSettings = object : SwiftStructsSettings {
        override val enabled: Boolean = this@SwiftStructsOptions.enabled.get()
        override val annotationName: String = this@SwiftStructsOptions.annotationName.get()
        override val exclude: List<String> = this@SwiftStructsOptions.exclude.get()
    }
}

abstract class InterfaceDefaultsOptions {
    @get:Input
    abstract val enabled: Property<Boolean>

    @get:Input
    abstract val exclude: ListProperty<String>

    init {
        val defaults = object : InterfaceDefaultsSettings {}
        enabled.convention(defaults.enabled)
        exclude.convention(defaults.exclude)
    }

    internal fun toCore(): InterfaceDefaultsSettings = object : InterfaceDefaultsSettings {
        override val enabled: Boolean = this@InterfaceDefaultsOptions.enabled.get()
        override val exclude: List<String> = this@InterfaceDefaultsOptions.exclude.get()
    }
}
