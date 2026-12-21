package com.fathy.kotlinswiftsupport.gradle

import org.gradle.testkit.runner.TaskOutcome
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.io.TempDir
import java.io.File
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Generation is pure JVM work, so these tests run on every operating system. */
class GenerationFunctionalTest {
    @TempDir
    lateinit var directory: File
    private lateinit var project: GradleProject

    @BeforeEach
    fun setUp() {
        project = GradleProject(directory)
        project.file("src/commonMain/kotlin/Route.kt").writeText(sealedRoute("Route"))
    }

    @Test
    fun `scans only source sets shared by the iOS targets`() {
        project.buildScript(kotlin = "jvm(); $IOS_FRAMEWORKS")
        project.file("src/iosMain/kotlin/IosRoute.kt").writeText(sealedRoute("IosRoute"))
        project.file("src/iosArm64Main/kotlin/DeviceRoute.kt").writeText(sealedRoute("DeviceRoute"))
        project.file("src/jvmMain/kotlin/JvmRoute.kt").writeText(sealedRoute("JvmRoute"))
        project.file("src/commonTest/kotlin/TestRoute.kt").writeText(sealedRoute("TestRoute"))

        project.run("generateSwiftSupport")

        val enums = project.generated("swift/SealedEnums.swift").readText()
        assertContains(enums, "enum Route")
        assertContains(enums, "enum IosRoute")
        for (excluded in listOf("DeviceRoute", "JvmRoute", "TestRoute")) assertFalse(excluded in enums, excluded)
        assertContains(project.generated("MyKit.apinotes").readText(), "Name: MyKitRoute")
        for (target in listOf("iosArm64", "iosSimulatorArm64")) {
            assertTrue(project.generated("kotlin/bridges/$target/KotlinSwiftFlowBridge.kt").isFile, target)
        }
    }

    @Test
    fun `is incremental and reuses the configuration cache`() {
        project.buildScript(kotlin = IOS_FRAMEWORKS)
        assertEquals(TaskOutcome.SUCCESS, project.run("generateSwiftSupport").task(":generateSwiftSupport")?.outcome)

        val unchanged = project.run("generateSwiftSupport")
        assertEquals(TaskOutcome.UP_TO_DATE, unchanged.task(":generateSwiftSupport")?.outcome)
        assertContains(unchanged.output, "Reusing configuration cache.")

        project.file("src/commonMain/kotlin/Route.kt").writeText("package com.example\nclass Empty\n")
        assertEquals(TaskOutcome.SUCCESS, project.run("generateSwiftSupport").task(":generateSwiftSupport")?.outcome)
        assertFalse(project.generated("swift/SealedEnums.swift").exists())
        assertFalse(project.generated("MyKit.apinotes").exists())
    }

    @Test
    fun `supports a single iOS target whose own source set is scanned`() {
        project.buildScript(kotlin = """iosArm64 { binaries.framework { baseName = "MyKit"; isStatic = true } }""")
        project.file("src/iosArm64Main/kotlin/DeviceRoute.kt").writeText(sealedRoute("DeviceRoute"))

        project.run("generateSwiftSupport")

        assertContains(project.generated("swift/SealedEnums.swift").readText(), "enum DeviceRoute")
    }

    @Test
    fun `common code compiles against the generated annotations without iOS targets`() {
        project.buildScript(kotlin = "jvm()", swiftSupport = "generateSwift = false")

        project.run("compileKotlinJvm")

        assertTrue(project.generated("swift").listFiles().isNullOrEmpty())
    }

    @Test
    fun `validates annotations during JVM compilation in validation-only mode`() {
        project.buildScript(kotlin = "jvm()", swiftSupport = "generateSwift = false")
        project.file("src/commonMain/kotlin/BadImmutable.kt").writeText(
            """
            package com.example
            annotation class Immutable
            @Immutable
            class MutableHolder(var value: Int)
            """.trimIndent(),
        )

        val result = project.runAndFail("compileKotlinJvm")

        assertContains(result.output, "MutableHolder")
    }

    @Test
    fun `changing unrelated Swift options does not rerun annotation generation`() {
        project.buildScript(kotlin = IOS_FRAMEWORKS)
        assertEquals(TaskOutcome.SUCCESS, project.run("generateSwiftSupportAnnotations").task(":generateSwiftSupportAnnotations")?.outcome)

        project.buildScript(kotlin = IOS_FRAMEWORKS, swiftSupport = "kdoc { enabled = false }\ncombine { enabled = true }")
        assertEquals(TaskOutcome.UP_TO_DATE, project.run("generateSwiftSupportAnnotations").task(":generateSwiftSupportAnnotations")?.outcome)
    }

    @Test
    fun `validation-only mode allows projects with multiple iOS frameworks`() {
        project.buildScript(
            kotlin = """
                jvm()
                iosArm64 { binaries.framework { baseName = "One" } }
                iosSimulatorArm64 { binaries.framework { baseName = "Two" } }
            """,
            swiftSupport = "generateSwift = false",
        )

        project.run("compileKotlinJvm")
    }

    @Test
    fun `applies options and scans sibling modules`() {
        project.buildScript(
            kotlin = IOS_FRAMEWORKS,
            swiftSupport = """
                sourceModules = listOf("models")
                objcPrefix = "Custom"
                sealedEnums { exclude.add("Route") }
                combine { enabled = true }
            """,
        )
        project.file("models/src/commonMain/kotlin/ModelRoute.kt").writeText(sealedRoute("ModelRoute"))

        project.run("generateSwiftSupport")

        val enums = project.generated("swift/SealedEnums.swift").readText()
        assertContains(enums, "enum ModelRoute")
        assertFalse("enum Route" in enums)
        assertTrue(project.generated("swift/KotlinCombine.swift").isFile)
        assertContains(project.generated("MyKit.apinotes").readText(), "Name: CustomModelRoute")
    }

    @Test
    fun `reports configuration mistakes`() {
        project.buildScript(kotlin = IOS_FRAMEWORKS, swiftSupport = """sourceModules = listOf("missing")""")
        assertContains(project.runAndFail("generateSwiftSupport").output, "sourceModules entry \"missing\" is not a directory")

        project.buildScript(
            kotlin = """
                iosArm64 { binaries.framework { baseName = "One" } }
                iosSimulatorArm64 { binaries.framework { baseName = "Two" } }
            """,
        )
        assertContains(project.runAndFail("generateSwiftSupport").output, "builds iOS frameworks named One, Two")

        project.file("build.gradle.kts").writeText("""plugins { id("com.fathy.kotlin-swift-support") }""")
        assertContains(project.runAndFail("help").output, "requires the 'org.jetbrains.kotlin.multiplatform' plugin")
    }

    private fun sealedRoute(name: String) = """
        package com.example
        import com.fathy.kotlinswiftsupport.annotations.SwiftEnumRepresentable

        @SwiftEnumRepresentable
        sealed class $name {
            data object Home : $name()
            data class Detail(val id: Int) : $name()
        }
    """.trimIndent()

    private companion object {
        const val IOS_FRAMEWORKS = """
            listOf(iosArm64(), iosSimulatorArm64()).forEach {
                it.binaries.framework { baseName = "MyKit"; isStatic = true }
            }
        """
    }
}
