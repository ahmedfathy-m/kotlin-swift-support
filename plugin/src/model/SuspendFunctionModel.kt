package com.fathy.kotlinswiftsupport.model

enum class SuspendOwnerKind {
    CLASS_OR_OBJECT,
    INTERFACE,
    ENUM,
    SEALED,
    VALUE_CLASS,
    TOP_LEVEL,
}

data class SuspendFunctionDecl(
    val name: String,
    val params: List<SealedFunctionParam>,
    /** `null` when the function returns `Unit` (implicit or explicit). */
    val returnType: KotlinTypeRef?,
    val isOverride: Boolean = false,
    val swiftName: ParsedSwiftFunctionName? = null,
)

data class SuspendFunctionOwner(
    val simpleName: String,
    val packageName: String,
    val enclosingNames: List<String>,
    val kind: SuspendOwnerKind,
    val isGeneric: Boolean = false,
    val typeParameters: List<String> = emptyList(),
    val supertypeNames: List<String> = emptyList(),
    val imports: Map<String, String> = emptyMap(),
    val wildcardImports: List<String> = emptyList(),
    /** Non-empty only for [SuspendOwnerKind.TOP_LEVEL]. */
    val fileNameStem: String = "",
    /** For [SuspendOwnerKind.TOP_LEVEL], true when the file has other non-bridged public top-level members. */
    val hasOtherPublicTopLevel: Boolean = false,
    val functions: List<SuspendFunctionDecl>,
) {
    val relativeQualifiedName: String
        get() = (enclosingNames + simpleName).joinToString(".")

    val fqName: String
        get() = if (packageName.isEmpty()) relativeQualifiedName else "$packageName.$relativeQualifiedName"

    val isInterface: Boolean
        get() = kind == SuspendOwnerKind.INTERFACE

    val facadeClassName: String
        get() = if (fileNameStem.isEmpty()) "" else "${fileNameStem.replaceFirstChar { it.uppercaseChar() }}Kt"
}

data class SuspendScanResult(
    val owners: List<SuspendFunctionOwner> = emptyList(),
    val knownTypeFqNames: Set<String> = emptySet(),
    val knownTypesBySimpleName: Map<String, List<String>> = emptyMap(),
    val supertypeMap: Map<String, List<String>> = emptyMap(),
)
