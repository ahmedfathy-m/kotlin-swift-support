package com.fathy.kotlinswiftsupport.gradle

import org.gradle.testkit.runner.TaskOutcome
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.condition.EnabledOnOs
import org.junit.jupiter.api.condition.OS
import org.junit.jupiter.api.io.TempDir
import java.io.File
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Links real frameworks and compiles Swift code against them; needs macOS with Xcode. */
@EnabledOnOs(OS.MAC)
class FrameworkFunctionalTest {
    @TempDir
    lateinit var directory: File
    private lateinit var project: GradleProject

    @BeforeEach
    fun setUp() {
        project = GradleProject(directory)
        project.file("src/commonMain/kotlin/Route.kt").writeText(
            """
            package com.example
            import com.fathy.kotlinswiftsupport.annotations.SwiftEnumRepresentable
            import kotlinx.coroutines.flow.Flow
            import kotlinx.coroutines.flow.flowOf

            @SwiftEnumRepresentable
            sealed class Route {
                data object Home : Route()
                data class Detail(val id: Int) : Route()
            }

            class Navigator {
                val routes: Flow<Route> = flowOf(Route.Home, Route.Detail(7))
            }
            """.trimIndent(),
        )
    }

    @Test
    fun `compiles the overlay into linked frameworks and XCFrameworks`() {
        project.buildScript(
            kotlin = """
                val xcframework = XCFramework("MySharedKit")
                listOf(iosArm64(), iosSimulatorArm64(), iosX64()).forEach {
                    it.binaries.framework {
                        baseName = "MySharedKit"
                        isStatic = true
                        xcframework.add(this)
                    }
                }
            """,
        )
        val link = "linkDebugFrameworkIosSimulatorArm64"
        val linked = project.file("build/bin/iosSimulatorArm64/debugFramework/MySharedKit.framework")

        project.run(link)
        assertSwiftCompiles(linked, "arm64")
        assertEquals(TaskOutcome.UP_TO_DATE, project.run(link).task(":$link")?.outcome)

        project.run("assembleMySharedKitDebugXCFramework")
        val xcframework = project.file("build/XCFrameworks/debug/MySharedKit.xcframework")
        assertSwiftCompiles(xcframework.resolve("ios-arm64/MySharedKit.framework"), "arm64", sdk = "iphoneos")
        val simulator = xcframework.resolve("ios-arm64_x86_64-simulator/MySharedKit.framework")
        assertSwiftCompiles(simulator, "arm64")
        assertSwiftCompiles(simulator, "x86_64")

        // Assembling the XCFramework must leave the linked frameworks intact.
        assertSwiftCompiles(linked, "arm64")
        assertEquals(TaskOutcome.UP_TO_DATE, project.run(link).task(":$link")?.outcome)
    }

    @Test
    fun `supports embedAndSignAppleFrameworkForXcode`() {
        project.buildScript(
            kotlin = """iosSimulatorArm64 { binaries.framework { baseName = "MySharedKit"; isStatic = true } }""",
        )
        val products = project.file("products").also { it.mkdirs() }

        project.run(
            "embedAndSignAppleFrameworkForXcode",
            environment = mapOf(
                "CONFIGURATION" to "Debug",
                "SDK_NAME" to "iphonesimulator",
                "ARCHS" to "arm64",
                "TARGET_BUILD_DIR" to products.path,
                "BUILT_PRODUCTS_DIR" to products.path,
                "FRAMEWORKS_FOLDER_PATH" to "App.app/Frameworks",
                "IPHONEOS_DEPLOYMENT_TARGET" to "18.0",
            ),
        )

        assertSwiftCompiles(products.resolve("MySharedKit.framework"), "arm64", iosVersion = "18.0")
    }

    @Test
    fun `explains that dynamic frameworks are unsupported`() {
        project.buildScript(kotlin = """iosSimulatorArm64 { binaries.framework { baseName = "MySharedKit" } }""")

        val result = project.runAndFail("linkDebugFrameworkIosSimulatorArm64")

        assertContains(result.output, "MySharedKit.framework is dynamic. Set `isStatic = true`")
    }

    @Test
    fun `removes the overlay when Swift generation is turned off`() {
        val kotlin = """iosSimulatorArm64 { binaries.framework { baseName = "MySharedKit"; isStatic = true } }"""
        val framework = project.file("build/bin/iosSimulatorArm64/debugFramework/MySharedKit.framework")
        val overlay = listOf(
            "Modules/MySharedKit.swiftmodule",
            "Headers/MySharedKit.apinotes",
            ".kotlin-swift-support-arm64.sha256",
        ).map(framework::resolve)

        project.buildScript(kotlin)
        project.run("linkDebugFrameworkIosSimulatorArm64")
        for (file in overlay) assertTrue(file.exists(), "$file")

        project.buildScript(kotlin, swiftSupport = "generateSwift = false")
        project.run("linkDebugFrameworkIosSimulatorArm64")
        for (file in overlay) assertFalse(file.exists(), "$file")
        assertTrue(framework.resolve("Headers/MySharedKit.h").isFile)
    }

    @Test
    fun `links a project without anything to bridge`() {
        project.buildScript(kotlin = """iosSimulatorArm64 { binaries.framework { baseName = "MySharedKit"; isStatic = true } }""")
        project.file("src/commonMain/kotlin/Route.kt").writeText("package com.example\nclass Plain\n")

        project.run("linkDebugFrameworkIosSimulatorArm64")
    }

    @Test
    fun `compiles Swift mirror protocols for interfaceDefaults and bridges conformers across boundaries`() {
        project.file("src/commonMain/kotlin/AnalyticsDelegate.kt").writeText(
            """
            package com.example

            interface AnalyticsDelegate {
                val tag: String
                val enabled: Boolean get() = true
                fun onEvent(name: String)
                fun onError(code: Long, message: String): String = "[${'$'}tag] ${'$'}code: ${'$'}message"
                fun format(prefix: String): String = "${'$'}prefix:${'$'}{onError(42L, "ok")}"
            }

            class AnalyticsHub {
                var delegate: AnalyticsDelegate? = null
                fun runFormat(d: AnalyticsDelegate): String = d.format("KOTLIN")
                fun isSame(a: AnalyticsDelegate, b: AnalyticsDelegate): Boolean = a === b
            }

            class ConsoleDelegate : AnalyticsDelegate {
                override val tag: String = "KotlinConsole"
                override fun onEvent(name: String) {}
                override fun onError(code: Long, message: String): String = "KT:${'$'}code:${'$'}message"
            }

            fun defaultDelegate(): AnalyticsDelegate = ConsoleDelegate()
            """.trimIndent(),
        )
        project.buildScript(
            kotlin = """iosSimulatorArm64 { binaries.framework { baseName = "MySharedKit"; isStatic = true } }""",
            swiftSupport = "interfaceDefaults { enabled = true }",
        )

        project.run("linkDebugFrameworkIosSimulatorArm64")

        val framework = project.file("build/bin/iosSimulatorArm64/debugFramework/MySharedKit.framework")
        val source = project.file("consumer/interface_defaults.swift")
        source.writeText(
            """
            import MySharedKit

            // Pure Swift class (not NSObject) implementing only the required abstract members.
            final class MinimalDelegate: AnalyticsDelegate {
                var tag: String { "SwiftApp" }
                func onEvent(name: String) {}
            }

            // Pure Swift class overriding one Kotlin default method while keeping the others.
            final class CustomErrorDelegate: AnalyticsDelegate {
                var tag: String { "Custom" }
                func onEvent(name: String) {}
                func onError(code: Int, message: String) -> String { "OVERRIDE:\(code):\(message)" }
            }

            let minimal = MinimalDelegate()
            let _: Bool = minimal.enabled
            let _: String = minimal.format(prefix: "SWIFT")

            let custom = CustomErrorDelegate()
            let hub = AnalyticsHub()
            hub.delegate = custom
            let back: (any AnalyticsDelegate)? = hub.delegate
            let _: Bool = (back === custom)
            let _: String = hub.runFormat(d: custom)
            let _: Bool = hub.isSame(a: custom, b: custom)

            let ktDelegate: any AnalyticsDelegate = defaultDelegate()
            let _: String = ktDelegate.format(prefix: "FROM_SWIFT")
            let _: String = ConsoleDelegate().asAnalyticsDelegate().tag
            """.trimIndent(),
        )
        val process = ProcessBuilder(
            "xcrun", "--sdk", "iphonesimulator", "swiftc", source.path,
            "-target", "arm64-apple-ios17.0-simulator",
            "-F", framework.parentFile.path, "-framework", framework.nameWithoutExtension,
            "-module-cache-path", project.file("consumer/module-cache").path,
            "-o", project.file("consumer/interface_defaults_app").path,
        ).redirectErrorStream(true).start()
        val output = process.inputStream.bufferedReader().readText()
        assertEquals(0, process.waitFor(), "interfaceDefaults Swift compile failed:\n$output")
    }

    /** Links a Swift executable that uses the bridged API, so missing modules and missing symbols both fail. */
    private fun assertSwiftCompiles(
        framework: File,
        arch: String,
        sdk: String = "iphonesimulator",
        iosVersion: String = "17.0",
    ) {
        val source = project.file("consumer/main.swift")
        source.writeText(
            """
            import MySharedKit

            func title(_ route: Route) -> String {
                switch route {
                case .home: "home"
                case .detail(let id): "detail \(id)"
                }
            }
            for await route in Navigator().routes {
                print(title(route))
            }
            """.trimIndent(),
        )
        val suffix = if (sdk == "iphonesimulator") "-simulator" else ""
        val process = ProcessBuilder(
            "xcrun", "--sdk", sdk, "swiftc", source.path,
            "-target", "$arch-apple-ios$iosVersion$suffix",
            "-F", framework.parentFile.path, "-framework", framework.nameWithoutExtension,
            "-module-cache-path", project.file("consumer/module-cache").path,
            "-o", project.file("consumer/app").path,
        ).redirectErrorStream(true).start()
        val output = process.inputStream.bufferedReader().readText()
        assertEquals(0, process.waitFor(), "$framework ($arch):\n$output")
    }
}
