package org.hddq.softkeystore.data

import android.util.Base64
import com.topjohnwu.superuser.Shell
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The module as seen from the running system. */
sealed interface ModuleState {
    data object NotInstalled : ModuleState
    /** Installed or updated, waiting for a reboot. */
    data object PendingReboot : ModuleState
    data object Disabled : ModuleState
    /** Installed but not loaded into keystore2. */
    data class Inactive(val version: String) : ModuleState
    data class Active(val version: String) : ModuleState
    /** Loaded, but its software keystore could not start: new keys go to hardware. */
    data class Failed(val version: String, val reason: String) : ModuleState
}

data class KeyCounts(val software: Int, val hardware: Int)

/** Thrown when a root command fails; [message] is what the command printed. */
class RootCommandException(message: String) : Exception(message)

/**
 * Everything the app does as root. Talks to the module only through its files and
 * the `softkeystore` command, so the module never depends on this app.
 */
object Root {
    private const val MODULE = "/data/adb/modules/softkeystore"
    private const val PACKAGES = "/data/adb/softkeystore/packages"
    private const val STATE_DIR = "/data/misc/keystore/softkeystore"
    // Absolute path: /system/bin/softkeystore only exists after the first reboot.
    private const val CLI = "$MODULE/system/bin/softkeystore"
    private val PACKAGE_NAME = Regex("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)+$")

    suspend fun isGranted(): Boolean = withContext(Dispatchers.IO) {
        Shell.getShell().isRoot
    }

    /** Runs [script] in libsu's shared root shell. Never `exit` in it: that ends the shell. */
    private fun run(script: String): List<String> {
        // libsu discards stderr unless asked for it, and that is where the command's errors go.
        val out = mutableListOf<String>()
        val err = mutableListOf<String>()
        val result = Shell.cmd(script).to(out, err).exec()
        if (!result.isSuccess) {
            val message = (err + out).joinToString("\n").ifBlank { "exit code ${result.code}" }
            throw RootCommandException(message.removePrefix("softkeystore: "))
        }
        return out
    }

    suspend fun moduleState(): ModuleState = withContext(Dispatchers.IO) {
        val lines = run(
            """
            M=$MODULE
            [ -d /data/adb/modules_update/softkeystore ] && echo update
            if [ -f ${'$'}M/module.prop ]; then
              grep '^version=' ${'$'}M/module.prop
              [ -f ${'$'}M/disable ] && echo disabled
              [ -f ${'$'}M/remove ] && echo removing
              p=${'$'}(pidof keystore2) && grep -q libsks_keystore /proc/${'$'}p/maps && echo active
              sed 's/^/error=/' $STATE_DIR/error 2>/dev/null
            fi
            true
            """.trimIndent()
        )
        val version = lines.firstOrNull { it.startsWith("version=") }?.removePrefix("version=")
        val error = lines.firstOrNull { it.startsWith("error=") }?.removePrefix("error=")
        when {
            "update" in lines -> ModuleState.PendingReboot
            version == null -> ModuleState.NotInstalled
            "disabled" in lines || "removing" in lines -> ModuleState.Disabled
            "active" in lines && error != null -> ModuleState.Failed(version, error)
            "active" in lines -> ModuleState.Active(version)
            else -> ModuleState.Inactive(version)
        }
    }

    /** Packages whose new keys go to the software keystore. */
    suspend fun enabledPackages(): Set<String> = withContext(Dispatchers.IO) {
        run("cat $PACKAGES 2>/dev/null; true")
            .map { it.substringBefore('#').trim() }
            .filter { it.isNotEmpty() }
            .toSet()
    }

    suspend fun setEnabled(packageName: String, enabled: Boolean) = withContext(Dispatchers.IO) {
        require(PACKAGE_NAME.matches(packageName)) { "invalid package name" }
        val script = if (enabled) {
            "mkdir -p ${PACKAGES.substringBeforeLast('/')}; grep -qxF '$packageName' $PACKAGES 2>/dev/null || echo '$packageName' >> $PACKAGES"
        } else {
            "grep -vxF '$packageName' $PACKAGES > $PACKAGES.tmp; mv -f $PACKAGES.tmp $PACKAGES"
        }
        run(script)
        Unit
    }

    /** Key counts per package, for every app that has keys. */
    suspend fun keyCounts(): Map<String, KeyCounts> = withContext(Dispatchers.IO) {
        run("$CLI status").mapNotNull { line ->
            val f = line.split(' ')
            if (f.size != 3) return@mapNotNull null
            val soft = f[1].toIntOrNull() ?: return@mapNotNull null
            val hard = f[2].toIntOrNull() ?: return@mapNotNull null
            f[0] to KeyCounts(soft, hard)
        }.toMap()
    }

    /** The raw identity, created by the module if this phone has none yet. */
    suspend fun exportIdentity(): ByteArray = withContext(Dispatchers.IO) {
        val out = run(
            "(T=/data/local/tmp/sks-identity-${'$'}${'$'}; $CLI identity export ${'$'}T && base64 -w 0 ${'$'}T; r=${'$'}?; rm -f ${'$'}T; exit ${'$'}r)"
        )
        Base64.decode(out.joinToString(""), Base64.DEFAULT)
    }

    /** Installs a raw identity. Refused by the module while software keys exist. */
    suspend fun importIdentity(identity: ByteArray) = withContext(Dispatchers.IO) {
        val b64 = Base64.encodeToString(identity, Base64.NO_WRAP)
        run(
            "(T=/data/local/tmp/sks-identity-${'$'}${'$'}; echo '$b64' | base64 -d > ${'$'}T && $CLI identity import ${'$'}T; r=${'$'}?; rm -f ${'$'}T; exit ${'$'}r)"
        )
        Unit
    }
}
