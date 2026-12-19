package com.fathy.kotlinswiftsupport.toolchain

import java.lang.reflect.InvocationHandler
import java.lang.reflect.Method
import java.lang.reflect.Proxy
import kotlin.test.Test
import kotlin.test.assertEquals
import com.fathy.kotlinswiftsupport.Settings as CoreSettings

/** The toolchain re-declares the core settings because `@Configurable` interfaces must live in the plugin module. */
class SettingsParityTest {

    @Test
    fun `declares every core setting with the same default`() {
        val core = flatten(CoreSettings::class.java, proxy(CoreSettings::class.java, changed = false))
        assertEquals(core, flatten(Settings::class.java, proxy(Settings::class.java, changed = false)))
        assertEquals(core, flatten(CoreSettings::class.java, proxy(Settings::class.java, changed = false).toCore()))
    }

    @Test
    fun `forwards configured values to the matching core setting`() {
        val configured = proxy(Settings::class.java, changed = true)
        assertEquals(
            flatten(Settings::class.java, configured),
            flatten(CoreSettings::class.java, configured.toCore()),
        )
    }

    /** Implements a settings interface with its defaults, or with a distinct non-default value per property. */
    private fun <T : Any> proxy(type: Class<T>, changed: Boolean, path: String = ""): T {
        val handler = InvocationHandler { self, method, _ ->
            when {
                !method.isDefault -> proxy(method.returnType, changed, "$path${method.name}.")
                !changed -> InvocationHandler.invokeDefault(self, method)
                else -> when (val default = InvocationHandler.invokeDefault(self, method)) {
                    is Boolean -> !default
                    is Int -> default + 1
                    is String -> "$path${method.name}"
                    is List<*> -> listOf("$path${method.name}")
                    else -> error("Unhandled setting type: $method")
                }
            }
        }
        return type.cast(Proxy.newProxyInstance(type.classLoader, arrayOf(type), handler))
    }

    private fun flatten(type: Class<*>, value: Any, path: String = ""): Map<String, Any> = buildMap {
        for (method in type.methods.filter(::isProperty)) {
            val result = method.invoke(value)
            if (method.returnType.isInterface && method.returnType != List::class.java) {
                putAll(flatten(method.returnType, result, "$path${method.name}."))
            } else {
                put("$path${method.name}", result)
            }
        }
    }

    private fun isProperty(method: Method) = method.name.startsWith("get") && method.parameterCount == 0
}
