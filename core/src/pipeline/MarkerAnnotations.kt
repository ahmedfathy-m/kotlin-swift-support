package com.fathy.kotlinswiftsupport.pipeline

import com.fathy.kotlinswiftsupport.Settings
import com.fathy.kotlinswiftsupport.swift.ObservableGenerator
import com.fathy.kotlinswiftsupport.swift.SealedEnumGenerator
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.deleteIfExists
import kotlin.io.path.exists
import kotlin.io.path.isRegularFile
import kotlin.io.path.readText
import kotlin.io.path.writeText

/** Emits the marker annotations (`@SwiftEnumRepresentable`, `@Observable`) that consumer sources compile against. */
object MarkerAnnotations {
    fun sync(settings: Settings, directory: Path) {
        sync(
            emitSealedEnumAnnotation = settings.sealedEnums.enabled && settings.sealedEnums.emitAnnotation,
            emitObservableAnnotation = settings.observables.enabled && settings.observables.emitAnnotation,
            directory = directory,
        )
    }

    fun sync(
        emitSealedEnumAnnotation: Boolean,
        emitObservableAnnotation: Boolean,
        directory: Path,
    ) {
        directory.createDirectories()
        syncFile(
            target = directory.resolve(SealedEnumGenerator.KOTLIN_ANNOTATION_FILE_NAME),
            content = SealedEnumGenerator.generateKotlinAnnotation().takeIf { emitSealedEnumAnnotation },
        )
        syncFile(
            target = directory.resolve(ObservableGenerator.KOTLIN_ANNOTATION_FILE_NAME),
            content = ObservableGenerator.generateKotlinAnnotation().takeIf { emitObservableAnnotation },
        )
    }

    private fun syncFile(target: Path, content: String?) {
        if (content != null) writeIfChanged(target, content) else target.deleteIfExists()
    }
}

/** Writes [content] only when it differs, so build tools and Xcode see unchanged files as unchanged. */
internal fun writeIfChanged(target: Path, content: String): Boolean {
    val current = if (target.exists() && target.isRegularFile()) target.readText() else null
    if (current == content) return false
    target.writeText(content)
    return true
}
