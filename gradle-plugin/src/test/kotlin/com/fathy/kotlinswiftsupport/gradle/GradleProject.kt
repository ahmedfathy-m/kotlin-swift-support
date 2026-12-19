package com.fathy.kotlinswiftsupport.gradle

import org.gradle.testkit.runner.BuildResult
import org.gradle.testkit.runner.GradleRunner
import java.io.File

/** A throwaway Kotlin Multiplatform project applying the plugin under test. */
class GradleProject(val root: File) {
    init {
        file("settings.gradle.kts").writeText(
            """
            dependencyResolutionManagement { repositories { mavenCentral() } }
            rootProject.name = "shared"
            """.trimIndent(),
        )
        file("gradle.properties").writeText(
            """
            org.gradle.configuration-cache=true
            org.gradle.jvmargs=-Xmx2g
            kotlin.native.ignoreDisabledTargets=true
            """.trimIndent(),
        )
    }

    fun file(path: String): File = root.resolve(path).also { it.parentFile.mkdirs() }

    fun generated(path: String): File = root.resolve("build/kotlin-swift-support/$path")

    fun buildScript(kotlin: String, swiftSupport: String = "") = file("build.gradle.kts").writeText(
        """
        import org.jetbrains.kotlin.gradle.plugin.mpp.apple.XCFramework

        plugins {
            kotlin("multiplatform")
            id("com.fathy.kotlin-swift-support")
        }
        kotlin {
            $kotlin
            sourceSets.commonMain.dependencies {
                api("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.11.0")
            }
        }
        kotlinSwiftSupport {
            $swiftSupport
        }
        """.trimIndent(),
    )

    fun run(vararg arguments: String, environment: Map<String, String> = emptyMap()): BuildResult =
        runner(*arguments).withEnvironment(System.getenv() + environment).build()

    fun runAndFail(vararg arguments: String): BuildResult = runner(*arguments).buildAndFail()

    private fun runner(vararg arguments: String) = GradleRunner.create()
        .withProjectDir(root)
        .withPluginClasspath()
        .withArguments(*arguments, "--stacktrace")
}
