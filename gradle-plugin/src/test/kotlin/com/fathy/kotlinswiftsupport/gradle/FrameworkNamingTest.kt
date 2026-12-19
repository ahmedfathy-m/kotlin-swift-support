package com.fathy.kotlinswiftsupport.gradle

import kotlin.test.Test
import kotlin.test.assertEquals

class FrameworkNamingTest {
    @Test
    fun `derives the Objective-C prefix like Kotlin Native`() {
        assertEquals("Shared", defaultObjCPrefix("shared"))
        assertEquals("KotlinModules", defaultObjCPrefix("KotlinModules"))
        assertEquals("MSK", defaultObjCPrefix("MySharedKit"))
        assertEquals("MSK", defaultObjCPrefix("mySharedKit"))
    }

    @Test
    fun `replaces dashes in framework names`() {
        assertEquals("my_kit", frameworkModuleName("my-kit"))
    }
}
