package com.kaisarnajar.tapster.a11y

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AppMatcherTest {
    private val apps = listOf(
        LaunchableApp("WhatsApp", "com.whatsapp"),
        LaunchableApp("Settings", "com.android.settings"),
        LaunchableApp("Samsung Internet", "com.sec.android.app.sbrowser"),
        LaunchableApp("Chrome", "com.android.chrome"),
        LaunchableApp("Clock", "com.sec.android.app.clockpackage"),
        LaunchableApp("Calculator", "com.sec.android.app.popupcalculator"),
        LaunchableApp("Calendar", "com.samsung.android.calendar"),
    )

    private fun pick(q: String) = AppMatcher.best(q, apps)?.packageName

    @Test fun exactIgnoringCaseAndSpaces() = assertEquals("com.whatsapp", pick("whats app"))
    @Test fun packageName() = assertEquals("com.android.chrome", pick("com.android.chrome"))
    @Test fun alias() = assertEquals("com.android.chrome", pick("browser"))
    @Test fun prefix() = assertEquals("com.sec.android.app.popupcalculator", pick("calcu"))
    @Test fun typo() = assertEquals("com.samsung.android.calendar", pick("calender"))
    @Test fun appNameInsideLongerQuery() = assertEquals("com.android.settings", pick("the settings app"))
    @Test fun unknown() = assertNull(pick("Spotify"))
}
