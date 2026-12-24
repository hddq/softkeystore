package org.hddq.softkeystore.data

import android.util.Base64
import android.util.Log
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

data class KeysImportResult(val imported: Int, val replaced: Int)

/** State of the installed identity's fingerprint. */
sealed interface IdentityFingerprint {
    data class Present(val hex: String) : IdentityFingerprint
    /** Confirmed that no identity file exists yet. */
    data object NotCreated : IdentityFingerprint
    /** Fingerprint could not be read (older module CLI, malformed file, or error). */
    data object Unavailable : IdentityFingerprint
}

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
    /** Prints the id of every Android user (profile), one per line. */
    private const val USERS = "pm list users | sed -n 's/.*UserInfo{\\([0-9]*\\):.*/\\1/p'"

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

    /** Policy for which apps' new keys go to the software keystore. */
    suspend fun packagePolicy(): PackagePolicy = withContext(Dispatchers.IO) {
        PackagePolicy.parse(run("cat $PACKAGES 2>/dev/null; true"))
    }

    suspend fun writePackagePolicy(policy: PackagePolicy) = withContext(Dispatchers.IO) {
        val content = policy.format().trimEnd('\n')
        val dir = PACKAGES.substringBeforeLast('/')
        // Joined by hand: the heredoc's closing line must start at column 0, and trimIndent()
        // strips nothing once the multi-line content is interpolated.
        run(
            listOf(
                "mkdir -p $dir && cat <<'SKS_PACKAGES_EOF' > $PACKAGES.tmp && mv -f $PACKAGES.tmp $PACKAGES",
                content,
                "SKS_PACKAGES_EOF",
            ).joinToString("\n")
        )
        Unit
    }

    /**
     * Key counts per package and Android user (profile), for every app that has keys.
     */
    suspend fun keyCountsByUser(): Map<String, Map<Int, KeyCounts>> = withContext(Dispatchers.IO) {
        val counts = mutableMapOf<String, MutableMap<Int, KeyCounts>>()
        run(
            "(for u in \$(${USERS}); do out=\$($CLI status --user \$u) || exit \$?; if [ -n \"\$out\" ]; then printf '%s\\n' \"\$out\" | sed \"s/^/\$u /\"; fi; done)"
        ).forEach { line ->
            val f = line.split(' ')
            if (f.size != 4) return@forEach
            val user = f[0].toIntOrNull() ?: return@forEach
            val soft = f[2].toIntOrNull() ?: return@forEach
            val hard = f[3].toIntOrNull() ?: return@forEach
            counts.getOrPut(f[1]) { mutableMapOf() }[user] = KeyCounts(soft, hard)
        }
        counts
    }

    /**
     * Third-party apps of every Android user (profile), with the users each is installed in:
     * the same set the module's `*` covers.
     */
    suspend fun thirdPartyApps(): Map<String, Set<Int>> = withContext(Dispatchers.IO) {
        val users = mutableMapOf<String, MutableSet<Int>>()
        run("for u in $(${USERS}); do cmd package list packages -3 --user \$u | sed \"s/^package:/\$u /\"; done")
            .forEach { line ->
                val (user, pkg) = line.trim().split(' ').takeIf { it.size == 2 } ?: return@forEach
                users.getOrPut(pkg) { mutableSetOf() } += user.toIntOrNull() ?: return@forEach
            }
        users
    }

    /**
     * Android users (profiles) each of [packages] is installed in, across all apps (including
     * preinstalled system apps).
     */
    suspend fun installedProfiles(packages: Collection<String>): Map<String, Set<Int>> = withContext(Dispatchers.IO) {
        val wanted = packages.filter(PackagePolicy::isValidPackageName).toSet()
        if (wanted.isEmpty()) return@withContext emptyMap()
        val users = mutableMapOf<String, MutableSet<Int>>()
        run(
            "(for u in \$(${USERS}); do out=\$(cmd package list packages --user \$u) || exit \$?; if [ -n \"\$out\" ]; then printf '%s\\n' \"\$out\" | sed \"s/^package:/\$u /\"; fi; done)"
        )
            .forEach { line ->
                val (user, pkg) = line.trim().split(' ').takeIf { it.size == 2 } ?: return@forEach
                if (pkg in wanted) {
                    users.getOrPut(pkg) { mutableSetOf() } += user.toIntOrNull() ?: return@forEach
                }
            }
        users
    }

    /**
     * Base APK path of each of [packages] (installed in [user]). Apps can't look up apps that
     * are only in other profiles, but any app can read their APK for the label and icon.
     */
    suspend fun apkPaths(packages: Map<String, Int>): Map<String, String> = withContext(Dispatchers.IO) {
        if (packages.isEmpty()) return@withContext emptyMap()
        packages.filterKeys { PackagePolicy.isValidPackageName(it) }.mapNotNull { (pkg, user) ->
            run("pm path --user $user $pkg 2>/dev/null; true")
                .map { it.removePrefix("package:").trim() }
                .firstOrNull { it.endsWith("/base.apk") }
                ?.let { pkg to it }
        }.toMap()
    }

    /** SHA-256 fingerprint of the installed identity. */
    suspend fun identityFingerprint(): IdentityFingerprint = withContext(Dispatchers.IO) {
        try {
            val hex = run("$CLI identity fingerprint").firstOrNull()?.trim().orEmpty()
            if (hex.isNotEmpty()) IdentityFingerprint.Present(hex) else IdentityFingerprint.Unavailable
        } catch (e: RootCommandException) {
            if ("no identity yet" in e.message.orEmpty()) {
                IdentityFingerprint.NotCreated
            } else {
                Log.w("softkeystore", "identity fingerprint unavailable: ${e.message}")
                IdentityFingerprint.Unavailable
            }
        }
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

    /**
     * Exports software keys of [user] as a `softkeystore-keys` JSON file.
     * Exports all apps when [packages] is null, or only the listed packages otherwise.
     */
    suspend fun exportKeys(user: Int, packages: List<String>? = null): ByteArray = withContext(Dispatchers.IO) {
        val args = if (packages == null) {
            "--all"
        } else {
            require(packages.isNotEmpty() && packages.all(PackagePolicy::isValidPackageName)) {
                "invalid package name"
            }
            packages.joinToString(" ")
        }
        val out = run(
            "(T=/data/local/tmp/sks-keys-${'$'}${'$'}; $CLI export --user $user ${'$'}T $args && base64 -w 0 ${'$'}T; r=${'$'}?; rm -f ${'$'}T; exit ${'$'}r)"
        )
        Base64.decode(out.joinToString(""), Base64.DEFAULT)
    }

    /**
     * Imports software keys for [packages] in [user] from a `softkeystore-keys` JSON file.
     * Streams the file via heredoc to avoid shell argument-length limits on large exports.
     */
    suspend fun importKeys(user: Int, fileBytes: ByteArray, packages: List<String>): KeysImportResult =
        withContext(Dispatchers.IO) {
            require(packages.isNotEmpty() && packages.all(PackagePolicy::isValidPackageName)) {
                "invalid package name"
            }
            val b64 = Base64.encodeToString(fileBytes, Base64.DEFAULT).trimEnd('\n')
            val pkgArgs = packages.joinToString(" ")
            val script = listOf(
                "(umask 077; T=/data/local/tmp/sks-keys-${'$'}${'$'}; base64 -d <<'SKS_KEYS_EOF' > ${'$'}T",
                b64,
                "SKS_KEYS_EOF",
                "r=${'$'}?; [ ${'$'}r -eq 0 ] && { $CLI import --user $user ${'$'}T $pkgArgs 2>&1; r=${'$'}?; }; rm -f ${'$'}T; exit ${'$'}r)"
            ).joinToString("\n")
            val lines = run(script)
            var imported = 0
            var replaced = 0
            val regex = Regex("""imported (\d+) key\(s\), replaced (\d+)""")
            for (line in lines) {
                val m = regex.find(line) ?: continue
                imported += m.groupValues[1].toInt()
                replaced += m.groupValues[2].toInt()
            }
            KeysImportResult(imported = imported, replaced = replaced)
        }
}
