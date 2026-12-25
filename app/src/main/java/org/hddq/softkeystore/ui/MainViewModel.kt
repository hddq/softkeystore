package org.hddq.softkeystore.ui

import android.app.Application
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.hddq.softkeystore.R
import org.hddq.softkeystore.data.IdentityFile
import org.hddq.softkeystore.data.IdentityFingerprint
import org.hddq.softkeystore.data.KeyCounts
import org.hddq.softkeystore.data.KeysFile
import org.hddq.softkeystore.data.ModuleState
import org.hddq.softkeystore.data.PackagePolicy
import org.hddq.softkeystore.data.Root
import org.hddq.softkeystore.data.RootCommandException

enum class RootStatus { Checking, Granted, Denied }

data class AppItem(
    val packageName: String,
    val label: String,
    val enabled: Boolean,
    val keys: KeyCounts?,
    /** Per-profile key counts for this app. */
    val keysByProfile: Map<Int, KeyCounts> = emptyMap(),
    /** All profiles the app is installed in, sorted. */
    val profiles: List<Int> = emptyList(),
    val isSystem: Boolean = false,
    /** Other profiles the app is installed in, besides this one. */
    val otherProfiles: List<Int> = emptyList(),
    /** Installed only in other profiles, not in the one this app runs in. */
    val notInThisProfile: Boolean = false,
    /** APK to read the label and icon from, for an app this profile can't look up. */
    val apkPath: String? = null,
)

/** Parsed summary of a picked `softkeystore-keys` file awaiting package selection. */
data class BulkKeysImport(
    val packages: Map<String, Int>,
    /** Installed profiles for each package in [packages], across all apps (including system apps). */
    val installedByPackage: Map<String, Set<Int>>,
    val profiles: List<Int>,
)

data class UiState(
    val root: RootStatus = RootStatus.Checking,
    val currentUser: Int = android.os.Process.myUid() / 100_000,
    val module: ModuleState? = null,
    /** Null while loading. */
    val identityFingerprint: IdentityFingerprint? = null,
    /** Null while loading. */
    val apps: List<AppItem>? = null,
    val includeNewApps: Boolean = false,
    val includeNewAppsPending: Boolean = false,
    /** Apps whose toggle is being written. */
    val pendingToggles: Set<String> = emptySet(),
    val identityBusy: Boolean = false,
    /** A password-protected identity file was picked for import. */
    val importNeedsPassword: Boolean = false,
    val importWrongPassword: Boolean = false,
    val keysBusy: Boolean = false,
    /** Profiles that currently have at least one software key (across all apps). */
    val softwareKeyProfiles: List<Int> = emptyList(),
    /** A keys JSON file was picked for bulk import. */
    val bulkImport: BulkKeysImport? = null,
)

/** A one-off message shown in a snackbar. */
sealed interface Message {
    data class Text(val resId: Int, val arg: String? = null) : Message
    data class KeysImported(val imported: Int, val replaced: Int) : Message
}

class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    private val _messages = Channel<Message>(Channel.BUFFERED)
    val messages = _messages.receiveAsFlow()

    /** Set while the export file picker is open; never saved. */
    private var exportPassword: CharArray? = null
    private var importFile: ByteArray? = null
    private var bulkImportFile: ByteArray? = null
    private val policyMutex = Mutex()

    /**
     * Apps of every profile the module can serve: each third-party app of any Android user,
     * plus explicitly included system apps. [isSystem] means "not covered by `*`", exactly as
     * the module decides it.
     */
    private data class InstalledApp(
        val packageName: String,
        val label: String,
        val isSystem: Boolean,
        /** Android users (profiles) the app is installed in; empty for system apps. */
        val users: Set<Int>,
        val apkPath: String?,
    )

    fun refresh() {
        viewModelScope.launch {
            if (!Root.isGranted()) {
                _state.update { it.copy(root = RootStatus.Denied) }
                return@launch
            }
            _state.update { it.copy(root = RootStatus.Granted) }
            runCatching {
                val module = Root.moduleState()
                val fingerprint = if (module is ModuleState.NotInstalled) {
                    IdentityFingerprint.Unavailable
                } else {
                    runCatching { Root.identityFingerprint() }.getOrElse { e ->
                        if (e is CancellationException) throw e
                        Log.w("softkeystore", "identity fingerprint failed", e)
                        IdentityFingerprint.Unavailable
                    }
                }
                val countsByUser = if (module is ModuleState.NotInstalled) emptyMap() else Root.keyCountsByUser()
                policyMutex.withLock {
                    val policy = Root.packagePolicy()
                    val apps = installedApps(policy).map { app ->
                        val perProfile = countsByUser[app.packageName].orEmpty()
                        val total = perProfile.values.takeIf { it.isNotEmpty() }?.let { list ->
                            KeyCounts(list.sumOf { it.software }, list.sumOf { it.hardware })
                        }
                        val profiles = (if (app.users.isEmpty()) setOf(currentUser) else app.users).sorted()
                        AppItem(
                            packageName = app.packageName,
                            label = app.label,
                            enabled = policy.isEnabled(app.packageName, app.isSystem),
                            keys = total,
                            keysByProfile = perProfile,
                            profiles = profiles,
                            isSystem = app.isSystem,
                            otherProfiles = (app.users - currentUser).sorted(),
                            notInThisProfile = app.users.isNotEmpty() && currentUser !in app.users,
                            apkPath = app.apkPath,
                        )
                    }
                    val softwareKeyProfiles = countsByUser.values
                        .flatMap { perUser -> perUser.entries.filter { it.value.software > 0 }.map { it.key } }
                        .toSet()
                        .sorted()
                    val currentBulk = _state.value.bulkImport
                    val refreshedBulk = currentBulk?.let { bulk ->
                        val installedByPackage = Root.installedProfiles(bulk.packages.keys)
                        val profiles = (apps.flatMap { it.profiles } + installedByPackage.values.flatten() + currentUser)
                            .toSet()
                            .sorted()
                        bulk.copy(installedByPackage = installedByPackage, profiles = profiles)
                    }
                    _state.update {
                        it.copy(
                            module = module,
                            identityFingerprint = fingerprint,
                            apps = apps,
                            includeNewApps = policy.includeNewApps,
                            softwareKeyProfiles = softwareKeyProfiles,
                            bulkImport = if (it.bulkImport === currentBulk) refreshedBulk else it.bulkImport,
                        )
                    }
                }
            }.onFailure { e -> fail(e) }
        }
    }

    private val currentUser = android.os.Process.myUid() / 100_000

    private suspend fun installedApps(policy: PackagePolicy): List<InstalledApp> {
        val thirdParty = Root.thirdPartyApps()
        val self = getApplication<Application>().packageName
        val pm = getApplication<Application>().packageManager
        val infos = withContext(Dispatchers.IO) {
            pm.getInstalledApplications(0).associateBy { it.packageName }
        }
        val systemProfiles = Root.installedProfiles(policy.included.filter { it !in thirdParty && it != self })
        val allUsers = thirdParty + systemProfiles
        // Apps installed only in other profiles: this profile can't look them up, so read
        // their label from the APK.
        val elsewhere = allUsers.filterKeys { it !in infos && it != self }.mapValues { it.value.first() }
        val apks = Root.apkPaths(elsewhere)
        return withContext(Dispatchers.IO) {
            (thirdParty.keys + policy.included)
                .filter { it != self && (it in allUsers || it in infos) }
                .map { pkg ->
                    val apk = apks[pkg]
                    val info = infos[pkg] ?: apk?.let { archiveInfo(pm, it) }
                    val label = info?.let { pm.getApplicationLabel(it).toString() } ?: pkg
                    InstalledApp(pkg, label, isSystem = pkg !in thirdParty, users = allUsers[pkg].orEmpty(), apkPath = apk)
                }
                .sortedBy { it.label.lowercase() }
        }
    }

    /** [app] is the row as shown: its isSystem decides whether turning it off under * needs `!`. */
    fun setEnabled(app: AppItem, enabled: Boolean) {
        val packageName = app.packageName
        _state.update { it.copy(pendingToggles = it.pendingToggles + packageName) }
        viewModelScope.launch {
            runCatching {
                policyMutex.withLock {
                    // From the file, not a copy: a change made since the screen loaded stays.
                    // The row's own classification, not a fresh lookup: an app uninstalled while the
                    // screen is open would look like a system app and get no `!` line.
                    val next = Root.packagePolicy().withAppEnabled(packageName, enabled, app.isSystem)
                    Root.writePackagePolicy(next)
                    show(next)
                }
            }.onFailure { e -> fail(e) }
            _state.update { it.copy(pendingToggles = it.pendingToggles - packageName) }
        }
    }

    /** Shows every switch as [policy] has it, including changes made to the file meanwhile. */
    private fun show(policy: PackagePolicy) = _state.update { s ->
        s.copy(
            includeNewApps = policy.includeNewApps,
            apps = s.apps?.map { it.copy(enabled = policy.isEnabled(it.packageName, it.isSystem)) },
        )
    }

    fun setIncludeNewApps(enabled: Boolean) {
        _state.update { it.copy(includeNewAppsPending = true) }
        viewModelScope.launch {
            runCatching {
                policyMutex.withLock {
                    // The apps installed now, in every profile, not the list the screen shows:
                    // an app installed since then keeps its state too.
                    val installed = Root.thirdPartyApps().keys - getApplication<Application>().packageName
                    val next = Root.packagePolicy().withIncludeNewApps(enabled, installed)
                    Root.writePackagePolicy(next)
                    // Before the switch unlocks, so a second tap reverses the new mode.
                    show(next)
                }
            }.onFailure { e -> fail(e) }
            _state.update { it.copy(includeNewAppsPending = false) }
            refresh()
        }
    }

    /** Remembers the optional password until the picker returns a file. */
    fun prepareExport(password: CharArray?) {
        exportPassword?.fill('\u0000')
        exportPassword = password
    }

    fun export(uri: Uri?) {
        val password = exportPassword
        exportPassword = null
        if (uri == null) {
            password?.fill('\u0000')
            return
        }
        _state.update { it.copy(identityBusy = true) }
        viewModelScope.launch {
            runCatching {
                val identity = Root.exportIdentity()
                val bytes = withContext(Dispatchers.Default) {
                    if (password != null) IdentityFile.encrypt(identity, password) else identity
                }
                withContext(Dispatchers.IO) {
                    getApplication<Application>().contentResolver.openOutputStream(uri, "wt")!!.use { it.write(bytes) }
                }
            }.onSuccess {
                _messages.send(Message.Text(R.string.message_identity_exported))
            }.onFailure { e -> fail(e) }
            password?.fill('\u0000')
            _state.update { it.copy(identityBusy = false) }
            refresh()
        }
    }

    fun pickedImport(uri: Uri?) {
        if (uri == null) return
        _state.update { it.copy(identityBusy = true) }
        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    getApplication<Application>().contentResolver.openInputStream(uri)!!.use { it.readBytes() }
                }
            }.onSuccess { bytes ->
                if (IdentityFile.isEncrypted(bytes)) {
                    importFile = bytes
                    _state.update { it.copy(identityBusy = false, importNeedsPassword = true, importWrongPassword = false) }
                } else {
                    runImport { IdentityFile.plain(bytes) }
                }
            }.onFailure { e ->
                fail(e)
                _state.update { it.copy(identityBusy = false) }
            }
        }
    }

    fun importWithPassword(password: CharArray) {
        val file = importFile ?: return
        _state.update { it.copy(identityBusy = true, importWrongPassword = false) }
        viewModelScope.launch {
            val identity = try {
                withContext(Dispatchers.Default) { IdentityFile.decrypt(file, password) }
            } catch (_: IdentityFile.WrongPasswordException) {
                _state.update { it.copy(identityBusy = false, importWrongPassword = true) }
                return@launch
            } catch (e: Exception) {
                fail(e)
                cancelImport()
                return@launch
            } finally {
                password.fill('\u0000')
            }
            runImport { identity }
        }
    }

    fun cancelImport() {
        importFile = null
        _state.update { it.copy(identityBusy = false, importNeedsPassword = false, importWrongPassword = false) }
    }

    private suspend fun runImport(identity: () -> ByteArray) {
        _state.update { it.copy(identityBusy = true) }
        runCatching { Root.importIdentity(identity()) }
            .onSuccess { _messages.send(Message.Text(R.string.message_identity_imported)) }
            .onFailure { e -> fail(e) }
        importFile = null
        _state.update { it.copy(identityBusy = false, importNeedsPassword = false, importWrongPassword = false) }
        refresh()
    }

    fun exportKeys(uri: Uri?, user: Int, packageName: String?) {
        if (uri == null) return
        _state.update { it.copy(keysBusy = true) }
        viewModelScope.launch {
            runCatching {
                val bytes = Root.exportKeys(
                    user = user,
                    packages = packageName?.let(::listOf),
                )
                withContext(Dispatchers.IO) {
                    getApplication<Application>().contentResolver.openOutputStream(uri, "wt")!!.use { it.write(bytes) }
                }
            }.onSuccess {
                _messages.send(Message.Text(R.string.message_keys_exported))
            }.onFailure { e -> fail(e) }
            _state.update { it.copy(keysBusy = false) }
        }
    }

    fun importAppKeys(uri: Uri?, user: Int, packageName: String, label: String) {
        if (uri == null) return
        _state.update { it.copy(keysBusy = true) }
        viewModelScope.launch {
            runCatching {
                val bytes = withContext(Dispatchers.IO) {
                    getApplication<Application>().contentResolver.openInputStream(uri)!!.use { it.readBytes() }
                }
                val summary = withContext(Dispatchers.Default) { KeysFile.parseSummary(bytes) }
                if (packageName !in summary) {
                    _messages.send(Message.Text(R.string.error_keys_not_for_app, label))
                    return@runCatching
                }
                val result = Root.importKeys(user, bytes, listOf(packageName))
                _messages.send(Message.KeysImported(result.imported, result.replaced))
            }.onFailure { e -> fail(e) }
            _state.update { it.copy(keysBusy = false) }
            refresh()
        }
    }

    fun pickedBulkKeysImport(uri: Uri?) {
        if (uri == null) return
        _state.update { it.copy(keysBusy = true) }
        viewModelScope.launch {
            runCatching {
                val bytes = withContext(Dispatchers.IO) {
                    getApplication<Application>().contentResolver.openInputStream(uri)!!.use { it.readBytes() }
                }
                val summary = withContext(Dispatchers.Default) { KeysFile.parseSummary(bytes) }
                if (summary.isEmpty()) {
                    _messages.send(Message.Text(R.string.error_keys_empty))
                    return@runCatching
                }
                val installedByPackage = Root.installedProfiles(summary.keys)
                val profiles = (_state.value.apps?.flatMap { it.profiles }.orEmpty() +
                    installedByPackage.values.flatten() +
                    currentUser).toSet().sorted()
                bulkImportFile = bytes
                _state.update { it.copy(bulkImport = BulkKeysImport(summary, installedByPackage, profiles)) }
            }.onFailure { e -> fail(e) }
            _state.update { it.copy(keysBusy = false) }
        }
    }

    fun confirmBulkKeysImport(packages: List<String>, user: Int) {
        val bytes = bulkImportFile ?: return
        if (packages.isEmpty()) return
        _state.update { it.copy(keysBusy = true) }
        viewModelScope.launch {
            runCatching {
                val result = Root.importKeys(user, bytes, packages)
                _messages.send(Message.KeysImported(result.imported, result.replaced))
            }.onFailure { e -> fail(e) }
            bulkImportFile = null
            _state.update { it.copy(keysBusy = false, bulkImport = null) }
            refresh()
        }
    }

    fun cancelBulkKeysImport() {
        bulkImportFile = null
        _state.update { it.copy(bulkImport = null) }
    }

    private suspend fun fail(e: Throwable) {
        Log.w("softkeystore", "operation failed", e)
        val message = when (e) {
            is IdentityFile.NotAnIdentityException -> Message.Text(R.string.error_not_identity)
            is KeysFile.InvalidKeysFileException -> Message.Text(R.string.error_not_keys_file)
            is RootCommandException ->
                if ("software keys exist" in e.message.orEmpty()) Message.Text(R.string.error_identity_keys_exist)
                else Message.Text(R.string.error_command, e.message)
            else -> Message.Text(R.string.error_command, e.message ?: e.javaClass.simpleName)
        }
        _messages.send(message)
    }
}

/** The [ApplicationInfo] of an APK file, set up so its label and icon load from that file. */
internal fun archiveInfo(pm: PackageManager, apkPath: String): ApplicationInfo? =
    pm.getPackageArchiveInfo(apkPath, 0)?.applicationInfo?.apply {
        sourceDir = apkPath
        publicSourceDir = apkPath
    }
