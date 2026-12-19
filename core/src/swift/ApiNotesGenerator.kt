package com.fathy.kotlinswiftsupport.swift

data class ApiNotesProperty(
    val objcName: String,
    val swiftName: String,
    val swiftPrivate: Boolean = true,
)

data class ApiNotesMethod(
    val selector: String,
    val swiftName: String,
    val methodKind: String = "Instance",
    val swiftPrivate: Boolean = true,
)

data class ApiNotesTypeEntry(
    val objcName: String,
    var swiftPrivate: Boolean = false,
    var swiftName: String? = null,
    val properties: LinkedHashMap<String, ApiNotesProperty> = linkedMapOf(),
    val methods: LinkedHashMap<String, ApiNotesMethod> = linkedMapOf(),
)

class ApiNotesBuilder(
    private val frameworkName: String,
) {
    private val classes = linkedMapOf<String, ApiNotesTypeEntry>()
    private val protocols = linkedMapOf<String, ApiNotesTypeEntry>()

    fun hideType(
        objcName: String,
        swiftName: String,
        isProtocol: Boolean,
    ) {
        val entry = entryFor(objcName, isProtocol)
        entry.swiftPrivate = true
        entry.swiftName = swiftName
    }

    fun renameType(
        objcName: String,
        swiftName: String,
        isProtocol: Boolean,
    ) {
        val entry = entryFor(objcName, isProtocol)
        entry.swiftName = swiftName
    }

    fun hideProperty(
        ownerObjcName: String,
        isProtocol: Boolean,
        objcPropName: String,
        swiftName: String,
    ) {
        val entry = entryFor(ownerObjcName, isProtocol)
        entry.properties[objcPropName] = ApiNotesProperty(
            objcName = objcPropName,
            swiftName = swiftName,
        )
    }

    fun hideMethod(
        ownerObjcName: String,
        isProtocol: Boolean,
        selector: String,
        swiftName: String,
        methodKind: String = "Instance",
    ) {
        val entry = entryFor(ownerObjcName, isProtocol)
        entry.methods[selector] = ApiNotesMethod(
            selector = selector,
            swiftName = swiftName,
            methodKind = methodKind,
        )
    }

    fun isEmpty(): Boolean = classes.isEmpty() && protocols.isEmpty()

    fun render(): String = buildString {
        appendLine("---")
        appendLine("Name: $frameworkName")

        if (classes.isNotEmpty()) {
            appendLine("Classes:")
            for (entry in classes.values.sortedBy { it.objcName }) {
                renderEntry(entry)
            }
        }

        if (protocols.isNotEmpty()) {
            appendLine("Protocols:")
            for (entry in protocols.values.sortedBy { it.objcName }) {
                renderEntry(entry)
            }
        }
    }

    private fun entryFor(objcName: String, isProtocol: Boolean): ApiNotesTypeEntry {
        val map = if (isProtocol) protocols else classes
        return map.getOrPut(objcName) { ApiNotesTypeEntry(objcName = objcName) }
    }

    private fun StringBuilder.renderEntry(entry: ApiNotesTypeEntry) {
        appendLine("  - Name: ${entry.objcName}")
        if (entry.swiftPrivate) {
            appendLine("    SwiftPrivate: true")
        }
        entry.swiftName?.let {
            appendLine("    SwiftName: $it")
        }
        if (entry.properties.isNotEmpty()) {
            appendLine("    Properties:")
            for (prop in entry.properties.values) {
                appendLine("      - Name: ${prop.objcName}")
                if (prop.swiftPrivate) appendLine("        SwiftPrivate: true")
                appendLine("        SwiftName: ${prop.swiftName}")
            }
        }
        if (entry.methods.isNotEmpty()) {
            appendLine("    Methods:")
            for (method in entry.methods.values) {
                appendLine("      - Selector: \"${method.selector}\"")
                appendLine("        MethodKind: ${method.methodKind}")
                if (method.swiftPrivate) appendLine("        SwiftPrivate: true")
                appendLine("        SwiftName: \"${method.swiftName}\"")
            }
        }
    }
}
