package org.hddq.softkeystore.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PackagePolicyTest {

    @Test
    fun parse_legacyAllowlistWithComments() {
        val policy = PackagePolicy.parse(
            listOf(
                "# Comment line",
                "",
                "com.example.a",
                "  com.example.b  # inline comment",
                "!com.ignored.when.no.wildcard",
            )
        )

        assertFalse(policy.includeNewApps)
        assertEquals(setOf("com.example.a", "com.example.b"), policy.included)
        assertTrue(policy.excluded.isEmpty())
        assertTrue(policy.isEnabled("com.example.a", isSystemApp = false))
        assertFalse(policy.isEnabled("com.example.new", isSystemApp = false))
    }

    @Test
    fun parse_wildcardWithExclusionsAndExplicitSystemApp() {
        val policy = PackagePolicy.parse(
            listOf(
                "# Header",
                "*",
                "com.system.explicit",
                "!com.example.bank",
                "!com.example.conflict",
                "com.example.conflict",
            )
        )

        assertTrue(policy.includeNewApps)
        assertEquals(setOf("com.system.explicit"), policy.included)
        assertEquals(setOf("com.example.bank", "com.example.conflict"), policy.excluded)

        // Newly installed user app is enabled automatically.
        assertTrue(policy.isEnabled("com.newly.installed", isSystemApp = false))
        // Excluded user app is disabled.
        assertFalse(policy.isEnabled("com.example.bank", isSystemApp = false))
        assertFalse(policy.isEnabled("com.example.conflict", isSystemApp = false))
        // System apps are not auto-enabled unless explicitly included.
        assertFalse(policy.isEnabled("com.google.android.gms", isSystemApp = true))
        assertTrue(policy.isEnabled("com.system.explicit", isSystemApp = true))
    }

    @Test
    fun withIncludeNewApps_enablingPreservesCurrentAppStatesAndIncludesFutureApps() {
        val initial = PackagePolicy(
            includeNewApps = false,
            included = setOf("com.example.on", "com.system.on"),
        )
        val installedUserApps = setOf("com.example.on", "com.example.off", "com.example.bank")

        val updated = initial.withIncludeNewApps(enabled = true, installedUserPackages = installedUserApps)

        assertTrue(updated.includeNewApps)
        assertEquals(setOf("com.system.on"), updated.included)
        assertEquals(setOf("com.example.off", "com.example.bank"), updated.excluded)

        // Existing apps keep their exact enabled/disabled state.
        assertTrue(updated.isEnabled("com.example.on", isSystemApp = false))
        assertFalse(updated.isEnabled("com.example.off", isSystemApp = false))
        assertFalse(updated.isEnabled("com.example.bank", isSystemApp = false))
        assertTrue(updated.isEnabled("com.system.on", isSystemApp = true))
        assertFalse(updated.isEnabled("com.system.other", isSystemApp = true))

        // Newly installed user app is automatically enabled.
        assertTrue(updated.isEnabled("com.newly.installed", isSystemApp = false))
    }

    @Test
    fun withIncludeNewApps_disablingPreservesCurrentAppStatesAndStopsIncludingFutureApps() {
        val initial = PackagePolicy(
            includeNewApps = true,
            included = setOf("com.system.on"),
            excluded = setOf("com.example.bank", "com.uninstalled.excluded"),
        )
        val installedUserApps = setOf("com.example.on", "com.newly.installed", "com.example.bank")

        val updated = initial.withIncludeNewApps(enabled = false, installedUserPackages = installedUserApps)

        assertFalse(updated.includeNewApps)
        assertEquals(setOf("com.example.on", "com.newly.installed", "com.system.on"), updated.included)
        assertTrue(updated.excluded.isEmpty())

        assertTrue(updated.isEnabled("com.example.on", isSystemApp = false))
        assertTrue(updated.isEnabled("com.newly.installed", isSystemApp = false))
        assertTrue(updated.isEnabled("com.system.on", isSystemApp = true))
        assertFalse(updated.isEnabled("com.example.bank", isSystemApp = false))
        assertFalse(updated.isEnabled("com.future.app", isSystemApp = false))
    }

    @Test
    fun withAppEnabled_inWildcardModeUpdatesExclusionsAndPreservesUninstalledExclusions() {
        val initial = PackagePolicy(
            includeNewApps = true,
            included = setOf("com.system.on"),
            excluded = setOf("com.uninstalled.bank"),
        )

        val disabledUser = initial.withAppEnabled("com.example.a", enabled = false, isSystemApp = false)
        assertEquals(setOf("com.uninstalled.bank", "com.example.a"), disabledUser.excluded)
        assertFalse(disabledUser.isEnabled("com.example.a", isSystemApp = false))

        val reenabledUser = disabledUser.withAppEnabled("com.example.a", enabled = true, isSystemApp = false)
        assertEquals(setOf("com.uninstalled.bank"), reenabledUser.excluded)
        assertTrue(reenabledUser.isEnabled("com.example.a", isSystemApp = false))
        assertTrue("com.example.a" !in reenabledUser.included)

        val disabledSystem = reenabledUser.withAppEnabled("com.system.on", enabled = false, isSystemApp = true)
        assertTrue(disabledSystem.included.isEmpty())
        assertEquals(setOf("com.uninstalled.bank"), disabledSystem.excluded)
        assertFalse(disabledSystem.isEnabled("com.system.on", isSystemApp = true))
    }

    @Test
    fun formatAndParse_roundTrip() {
        val original = PackagePolicy(
            includeNewApps = true,
            included = setOf("com.system.a"),
            excluded = setOf("com.example.z", "com.example.a"),
        )

        val formatted = original.format()
        val parsed = PackagePolicy.parse(formatted.lines())

        assertEquals(original, parsed)
    }
}
