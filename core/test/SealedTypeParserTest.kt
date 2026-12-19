package com.fathy.kotlinswiftsupport

import com.fathy.kotlinswiftsupport.model.SealedKind
import com.fathy.kotlinswiftsupport.model.SubtypeKind
import com.fathy.kotlinswiftsupport.parser.SealedTypeParser
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SealedTypeParserTest {

    private val parser = SealedTypeParser()

    @Test
    fun `parses generic sealed interface with nested subtypes`() {
        val source = """
            package com.example.base

            sealed interface LoadingState<out T> {
                data object Idle: LoadingState<Nothing>
                data object Loading: LoadingState<Nothing>
                data class Loaded<T>(val value: T): LoadingState<T>
                data class Failure(val message: String): LoadingState<Nothing>
            }
        """.trimIndent()

        val parsed = parser.parseFiles(listOf(source))
        assertEquals(1, parsed.hierarchies.size)

        val h = parsed.hierarchies.single()
        assertEquals("LoadingState", h.simpleName)
        assertEquals(SealedKind.INTERFACE, h.kind)
        assertEquals(listOf("T"), h.typeParameters.map { it.name })
        assertEquals(listOf("Idle", "Loading", "Loaded", "Failure"), h.subtypes.map { it.simpleName })

        assertEquals(SubtypeKind.DATA_OBJECT, h.subtypes[0].kind)
        assertTrue(h.subtypes[0].properties.isEmpty())

        assertEquals(SubtypeKind.DATA_CLASS, h.subtypes[2].kind)
        assertEquals(listOf("value"), h.subtypes[2].properties.map { it.name })
        assertEquals("T", h.subtypes[2].properties.single().type.name)

        assertEquals(listOf("message"), h.subtypes[3].properties.map { it.name })
        assertEquals("String", h.subtypes[3].properties.single().type.name)
    }

    @Test
    fun `links top-level subtypes declared across multiple files in the same package`() {
        val routeFile = """
            package com.example.navigation

            sealed class AppRoute
        """.trimIndent()

        val launchFile = """
            package com.example.navigation

            data object LaunchRoute : AppRoute()
        """.trimIndent()

        val sampleFile = """
            package com.example.navigation

            data object PostsListRoute : AppRoute()
            data class PostDetailRoute(val postID: Int) : AppRoute()
        """.trimIndent()

        val parsed = parser.parseFiles(listOf(routeFile, launchFile, sampleFile))
        assertEquals(1, parsed.hierarchies.size)

        val h = parsed.hierarchies.single()
        assertEquals("AppRoute", h.simpleName)
        assertEquals(SealedKind.CLASS, h.kind)
        assertEquals(
            listOf("LaunchRoute", "PostsListRoute", "PostDetailRoute"),
            h.subtypes.map { it.simpleName },
        )
        assertEquals(emptyList(), h.subtypes[2].enclosingNames)
        assertEquals(listOf("postID"), h.subtypes[2].properties.map { it.name })
    }

    @Test
    fun `ignores constructor-only parameters without val or var`() {
        val source = """
            package com.example.error

            sealed class AppError(message: String, cause: Throwable? = null) : Exception(message, cause) {
                class Network(cause: Throwable? = null) : AppError("Network request failed", cause)
                class HTTP(val statusCode: Int) : AppError("HTTP ${'$'}statusCode")
                class Unknown(private val secret: String, val code: Int) : AppError("Unexpected")
            }
        """.trimIndent()

        val parsed = parser.parseFiles(listOf(source))
        val h = parsed.hierarchies.single()

        assertEquals(emptyList(), h.subtypes[0].properties)
        assertEquals(listOf("statusCode"), h.subtypes[1].properties.map { it.name })
        assertEquals(listOf("code"), h.subtypes[2].properties.map { it.name })
    }

    @Test
    fun `skips empty and non-public sealed hierarchies`() {
        val source = """
            package com.example.events

            sealed interface EmptyEffect
            internal sealed class InternalState {
                data object A : InternalState()
            }
            private sealed interface PrivateEvent {
                data object B : PrivateEvent
            }
        """.trimIndent()

        val parsed = parser.parseFiles(listOf(source))
        assertTrue(parsed.hierarchies.isEmpty())
    }

    @Test
    fun `handles annotations comments strings and multi-property data classes`() {
        val source = """
            package com.example.custom

            /* outer /* nested comment with sealed class Fake { data object X : Fake() } */ */
            @Suppress("unused")
            sealed class Action {
                // line comment with data object Ignored : Action()
                data class Custom(
                    @Deprecated("old") val n1: Int = 0,
                    val s2: String = "hello { } world",
                ) : Action()
            }
        """.trimIndent()

        val parsed = parser.parseFiles(listOf(source))
        val h = parsed.hierarchies.single()
        assertEquals("Action", h.simpleName)
        assertEquals(1, h.subtypes.size)
        val custom = h.subtypes.single()
        assertEquals(listOf("n1", "s2"), custom.properties.map { it.name })
        assertEquals(listOf("Int", "String"), custom.properties.map { it.type.name })
    }
}
