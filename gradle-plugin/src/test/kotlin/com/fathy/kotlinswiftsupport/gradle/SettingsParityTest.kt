package com.fathy.kotlinswiftsupport.gradle

import com.fathy.kotlinswiftsupport.Settings
import org.gradle.api.provider.ListProperty
import org.gradle.api.provider.Property
import org.gradle.testfixtures.ProjectBuilder
import java.lang.reflect.InvocationHandler
import java.lang.reflect.Method
import java.lang.reflect.Proxy
import kotlin.test.Test
import kotlin.test.assertEquals

/** Keeps the Gradle DSL in step with core's `Settings`. */
class SettingsParityTest {
    /** Derived from the Gradle project instead of configured, or handled by the generate task. */
    private val adapted = setOf("getOutputDir", "getApiNotesPath", "getKotlinFrameworkName", "getObjcPrefix", "getSourceModules")

    private val extension = ProjectBuilder.builder().build().objects.newInstance(KotlinSwiftSupportExtension::class.java).also {
        it.kotlinFrameworkName.set("Shared")
        it.objcPrefix.set("Shared")
    }

    @Test
    fun `every core setting is an option with the same default`() {
        assertEquals(flattenSettings(Settings::class.java, defaults(Settings::class.java)), flattenOptions(extension))
    }

    @Test
    fun `configured options reach the matching core setting`() {
        configureEverything(extension)
        assertEquals(flattenOptions(extension), flattenSettings(Settings::class.java, extension.toCore("", "")))
    }

    private fun <T : Any> defaults(type: Class<T>): T = type.cast(
        Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { self, method, _ ->
            if (method.isDefault) InvocationHandler.invokeDefault(self, method) else defaults(method.returnType)
        },
    )

    private fun flattenSettings(type: Class<*>, value: Any, path: String = ""): Map<String, Any> = buildMap {
        for (method in type.getters()) {
            val result = method.invoke(value)
            if (method.returnType.isInterface && method.returnType != List::class.java) {
                putAll(flattenSettings(method.returnType, result, "$path${method.name}."))
            } else {
                put("$path${method.name}", result)
            }
        }
    }

    private fun flattenOptions(options: Any, path: String = ""): Map<String, Any> = buildMap {
        for (method in options.optionGetters()) {
            when (val result = method.invoke(options)) {
                is Property<*> -> put("$path${method.name}", result.get())
                is ListProperty<*> -> put("$path${method.name}", result.get())
                else -> putAll(flattenOptions(result, "$path${method.name}."))
            }
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun configureEverything(options: Any, path: String = "") {
        for (method in options.optionGetters()) {
            when (val result = method.invoke(options)) {
                is ListProperty<*> -> (result as ListProperty<String>).set(listOf("$path${method.name}"))
                is Property<*> -> when (val default = result.get()) {
                    is Boolean -> (result as Property<Boolean>).set(!default)
                    is Int -> (result as Property<Int>).set(default + 1)
                    is String -> (result as Property<String>).set("$path${method.name}")
                    else -> error("Unhandled option type: $method")
                }
                else -> configureEverything(result, "$path${method.name}.")
            }
        }
    }

    private fun Class<*>.getters(): List<Method> =
        methods.filter { it.name.startsWith("get") && it.parameterCount == 0 && it.name !in adapted }

    /** Getters declared by the option class itself rather than by Gradle's generated subclass. */
    private fun Any.optionGetters(): List<Method> =
        javaClass.superclass.declaredMethods.filter {
            it.name.startsWith("get") && it.parameterCount == 0 && it.name !in adapted && it.name != "getIosDeploymentTarget"
        }
}
