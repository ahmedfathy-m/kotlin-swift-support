package com.fathy.kotlinswiftsupport.gradle

import org.gradle.testfixtures.ProjectBuilder
import org.junit.jupiter.api.io.TempDir
import java.io.File
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class FrameworkOverlayTest {
    @TempDir
    lateinit var directory: File

    @Test
    fun `AttachOverlaysToXCFramework skips Mac Catalyst slices and slices missing the framework`() {
        val project = ProjectBuilder.builder().withProjectDir(directory).build()
        val inputDevice = directory.resolve("in/device/MyKit.framework").also {
            it.resolve("Modules/MyKit.swiftmodule/arm64-apple-ios.swiftmodule").apply {
                parentFile.mkdirs()
                writeText("device-module")
            }
        }
        val inputSim = directory.resolve("in/sim/MyKit.framework").also {
            it.resolve("Modules/MyKit.swiftmodule/arm64-apple-ios-simulator.swiftmodule").apply {
                parentFile.mkdirs()
                writeText("sim-module")
            }
        }

        val xcframework = directory.resolve("out/MyKit.xcframework").also { root ->
            root.resolve("ios-arm64/MyKit.framework").mkdirs()
            root.resolve("ios-arm64_x86_64-simulator/MyKit.framework").mkdirs()
            root.resolve("ios-arm64_x86_64-maccatalyst/MyKit.framework").mkdirs()
            root.resolve("ios-arm64-other").mkdirs()
        }

        val task = project.tasks.register("fakeXCFramework").get().apply {
            inputs.files(inputDevice, inputSim)
            outputs.dir(xcframework)
        }

        DetachOverlays().execute(task)
        assertFalse(inputDevice.resolve("Modules/MyKit.swiftmodule").exists())
        assertFalse(inputSim.resolve("Modules/MyKit.swiftmodule").exists())

        AttachOverlaysToXCFramework().execute(task)

        // Device and simulator overlays are restored and attached to their matching iOS slices.
        assertTrue(inputDevice.resolve("Modules/MyKit.swiftmodule/arm64-apple-ios.swiftmodule").isFile)
        assertTrue(inputSim.resolve("Modules/MyKit.swiftmodule/arm64-apple-ios-simulator.swiftmodule").isFile)
        assertTrue(xcframework.resolve("ios-arm64/MyKit.framework/Modules/MyKit.swiftmodule/arm64-apple-ios.swiftmodule").isFile)
        assertTrue(xcframework.resolve("ios-arm64_x86_64-simulator/MyKit.framework/Modules/MyKit.swiftmodule/arm64-apple-ios-simulator.swiftmodule").isFile)

        // Mac Catalyst slice and slices without MyKit.framework must remain untouched.
        assertFalse(xcframework.resolve("ios-arm64_x86_64-maccatalyst/MyKit.framework/Modules").exists())
        assertFalse(xcframework.resolve("ios-arm64-other/MyKit.framework").exists())
    }
}
