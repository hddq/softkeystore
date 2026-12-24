package org.hddq.softkeystore.data

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class RootKeysTest {
    @Test
    fun exportRejectsEmptySelectionInsteadOfExportingAllPackages() {
        assertInvalidSelection { Root.exportKeys(user = 0, packages = emptyList()) }
    }

    @Test
    fun exportRejectsSelectionContainingAnInvalidPackage() {
        assertInvalidSelection { Root.exportKeys(user = 0, packages = listOf("com.example.app", "two words")) }
    }

    @Test
    fun importRejectsEmptySelection() {
        assertInvalidSelection { Root.importKeys(user = 10, fileBytes = byteArrayOf(), packages = emptyList()) }
    }

    @Test
    fun importRejectsSelectionContainingAnInvalidPackage() {
        assertInvalidSelection {
            Root.importKeys(user = 10, fileBytes = byteArrayOf(), packages = listOf("android", "two words"))
        }
    }

    @Test
    fun installedProfilesReturnsEmptyWhenThereAreNoValidPackagesToLookUp() {
        assertEquals(emptyMap<String, Set<Int>>(), runBlocking { Root.installedProfiles(emptyList()) })
        assertEquals(emptyMap<String, Set<Int>>(), runBlocking { Root.installedProfiles(listOf("", "two words")) })
    }

    private fun assertInvalidSelection(action: suspend () -> Unit) {
        val exception = assertThrows(IllegalArgumentException::class.java) {
            runBlocking { action() }
        }
        assertEquals("invalid package name", exception.message)
    }
}
