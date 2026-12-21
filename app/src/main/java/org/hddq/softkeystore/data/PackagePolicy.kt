package org.hddq.softkeystore.data

/**
 * Policy stored in `/data/adb/softkeystore/packages`.
 *
 * Syntax (one entry per line, `#` starts a comment):
 * - `*` includes all user-installed apps (including newly installed ones).
 * - `!package.name` excludes a package when `*` is active.
 * - `package.name` explicitly includes a package.
 */
data class PackagePolicy(
    val includeNewApps: Boolean = false,
    val included: Set<String> = emptySet(),
    val excluded: Set<String> = emptySet(),
) {
    fun isEnabled(packageName: String, isSystemApp: Boolean): Boolean =
        if (includeNewApps) {
            if (isSystemApp) packageName in included && packageName !in excluded
            else packageName !in excluded
        } else {
            packageName in included
        }

    fun withAppEnabled(packageName: String, enabled: Boolean, isSystemApp: Boolean): PackagePolicy {
        require(isValidPackageName(packageName)) { "invalid package name" }
        return if (includeNewApps) {
            if (enabled) {
                if (isSystemApp) {
                    copy(included = included + packageName, excluded = excluded - packageName)
                } else {
                    copy(excluded = excluded - packageName)
                }
            } else {
                if (isSystemApp) {
                    copy(included = included - packageName, excluded = excluded - packageName)
                } else {
                    copy(included = included - packageName, excluded = excluded + packageName)
                }
            }
        } else {
            if (enabled) {
                copy(included = included + packageName)
            } else {
                copy(included = included - packageName)
            }
        }
    }

    /**
     * Switches [includeNewApps] while preserving the current enabled/disabled state
     * of every currently installed app (matching Restoid's "Include newly installed apps").
     */
    fun withIncludeNewApps(enabled: Boolean, installedUserPackages: Set<String>): PackagePolicy {
        if (includeNewApps == enabled) return this
        return if (enabled) {
            PackagePolicy(
                includeNewApps = true,
                // Keep any explicitly included system (or uninstalled) packages; installed user
                // apps are covered by `*` unless excluded.
                included = included - installedUserPackages,
                excluded = installedUserPackages - included,
            )
        } else {
            PackagePolicy(
                includeNewApps = false,
                included = (installedUserPackages - excluded) + (included - excluded),
                excluded = emptySet(),
            )
        }
    }

    fun format(): String = buildString {
        appendLine(HEADER)
        if (includeNewApps) {
            appendLine("*")
            for (pkg in included.sorted()) {
                require(isValidPackageName(pkg)) { "invalid package name" }
                appendLine(pkg)
            }
            for (pkg in excluded.sorted()) {
                require(isValidPackageName(pkg)) { "invalid package name" }
                appendLine("!$pkg")
            }
        } else {
            for (pkg in included.sorted()) {
                require(isValidPackageName(pkg)) { "invalid package name" }
                appendLine(pkg)
            }
        }
    }

    companion object {
        // Android package names usually have a dot, but some system ones (`android`) don't.
        private val PACKAGE_NAME = Regex("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)*$")
        private val HEADER = """
            # One package name per line. New keys of these apps are created
            # in the software KeyMint; applied within a few seconds.
            # Use * to include all user apps (including newly installed ones),
            # and !package.name to exclude an app.
        """.trimIndent()

        fun isValidPackageName(name: String): Boolean = PACKAGE_NAME.matches(name)

        fun parse(lines: List<String>): PackagePolicy {
            var includeNewApps = false
            val included = linkedSetOf<String>()
            val excluded = linkedSetOf<String>()
            for (raw in lines) {
                val entry = raw.substringBefore('#').trim()
                if (entry.isEmpty()) continue
                when {
                    entry == "*" -> includeNewApps = true
                    entry.startsWith("!") -> {
                        val pkg = entry.removePrefix("!").trim()
                        if (isValidPackageName(pkg)) excluded += pkg
                    }
                    isValidPackageName(entry) -> included += entry
                }
            }
            return if (includeNewApps) {
                PackagePolicy(
                    includeNewApps = true,
                    included = included - excluded,
                    excluded = excluded,
                )
            } else {
                PackagePolicy(
                    includeNewApps = false,
                    included = included,
                    excluded = emptySet(),
                )
            }
        }
    }
}
