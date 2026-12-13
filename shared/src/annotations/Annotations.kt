package com.fathy.showcase.annotations

/** Marks a public Kotlin type for Swift `Identifiable` conformance. */
@Target(AnnotationTarget.CLASS)
@Retention(AnnotationRetention.SOURCE)
annotation class Identifiable

/** Marks a Kotlin type as deeply immutable, validated at build time and exported as Swift `Sendable`. */
@Target(AnnotationTarget.CLASS)
@Retention(AnnotationRetention.SOURCE)
annotation class Immutable

/** Customizes the Swift name (and optional function parameter labels) emitted by `kotlin-swift-support`. */
@Target(
    AnnotationTarget.CLASS,
    AnnotationTarget.FUNCTION,
    AnnotationTarget.PROPERTY,
)
@Retention(AnnotationRetention.SOURCE)
annotation class SwiftName(val name: String)
