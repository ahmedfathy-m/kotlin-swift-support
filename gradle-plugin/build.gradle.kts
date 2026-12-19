import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.dsl.KotlinVersion

plugins {
    kotlin("jvm") version "2.5.0"
    `java-gradle-plugin`
    `maven-publish`
}

group = "com.fathy"
version = "0.1.0"

val kotlinGradlePlugin = "org.jetbrains.kotlin:kotlin-gradle-plugin:2.5.0"

// Functional tests apply the Kotlin plugin from the same class loader as this plugin, like a consumer's `plugins {}`.
val testedPlugins = configurations.create("testedPlugins")

dependencies {
    compileOnly(kotlinGradlePlugin)
    compileOnly(kotlin("stdlib"))

    testImplementation(kotlinGradlePlugin)
    testImplementation(kotlin("test-junit5"))
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
    testedPlugins(kotlinGradlePlugin)
}

// `core` has no Gradle build of its own: its sources and the overlay script are compiled into this plugin.
sourceSets.main {
    kotlin.srcDir("../core/src")
    resources.srcDir("../core/scripts")
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions {
        jvmTarget = JvmTarget.JVM_17
        freeCompilerArgs.add("-Xjdk-release=17")
    }
    target.compilations.named("main") {
        compileTaskProvider.configure {
            compilerOptions {
                // Gradle loads plugins with its embedded Kotlin stdlib, which is older than the compiler used here.
                apiVersion = KotlinVersion.KOTLIN_2_2
                languageVersion = KotlinVersion.KOTLIN_2_2
            }
        }
    }
}

gradlePlugin {
    plugins.create("kotlinSwiftSupport") {
        id = "com.fathy.kotlin-swift-support"
        implementationClass = "com.fathy.kotlinswiftsupport.gradle.KotlinSwiftSupportPlugin"
        displayName = "kotlin-swift-support"
        description = "Turns Kotlin Multiplatform's Objective-C export into an idiomatic, Swift 6-ready Swift API."
    }
}

tasks.pluginUnderTestMetadata {
    pluginClasspath.from(testedPlugins)
}

tasks.test {
    useJUnitPlatform()
    testLogging.exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
}
