package org.hddq.softkeystore.ui

import android.app.Application
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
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
import org.hddq.softkeystore.data.KeyCounts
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
    val isSystem: Boolean = false,
    /** Other profiles the app is installed in, besides this one. */
    val otherProfiles: List<Int> = emptyList(),
    /** Installed only in other profiles, not in the one this app runs in. */
    val notInThisProfile: Boolean = false,
    /** APK to read the label and icon from, for an app this profile can't look up. */
    val apkPath: String? = null,
)

data class UiState(
    val root: RootStatus = RootStatus.Checking,
    val module: ModuleState? = null,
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
)

/** A one-off message; [detail] is command output appended to the text. */
data class Message(val text: Int, val detail: String? = null)

class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    private val _messages = Channel<Message>(Channel.BUFFERED)
    val messages = _messages.receiveAsFlow()

    /** Set while the export file picker is open; never saved. */
    private var exportPassword: CharArray? = null
    private var importFile: ByteArray? = null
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
                val counts = if (module is ModuleState.NotInstalled) emptyMap() else Root.keyCounts()
                policyMutex.withLock {
                    val policy = Root.packagePolicy()
                    val apps = installedApps(policy).map { app ->
                        AppItem(
                            packageName = app.packageName,
                            label = app.label,
                            enabled = policy.isEnabled(app.packageName, app.isSystem),
                            keys = counts[app.packageName],
                            isSystem = app.isSystem,
                            otherProfiles = (app.users - currentUser).sorted(),
                            notInThisProfile = app.users.isNotEmpty() && currentUser !in app.users,
                            apkPath = app.apkPath,
                        )
                    }
                    _state.update { it.copy(module = module, apps = apps, includeNewApps = policy.includeNewApps) }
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
        // Apps installed only in other profiles: this profile can't look them up, so read
        // their label from the APK.
        val elsewhere = thirdParty.filterKeys { it !in infos && it != self }.mapValues { it.value.first() }
        val apks = Root.apkPaths(elsewhere)
        return withContext(Dispatchers.IO) {
            (thirdParty.keys + policy.included)
                .filter { it != self && (it in thirdParty || it in infos) }
                .map { pkg ->
                    val apk = apks[pkg]
                    val info = infos[pkg] ?: apk?.let { archiveInfo(pm, it) }
                    val label = info?.let { pm.getApplicationLabel(it).toString() } ?: pkg
                    InstalledApp(pkg, label, isSystem = pkg !in thirdParty, users = thirdParty[pkg].orEmpty(), apkPath = apk)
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
                _messages.send(Message(R.string.message_identity_exported))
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
            .onSuccess { _messages.send(Message(R.string.message_identity_imported)) }
            .onFailure { e -> fail(e) }
        importFile = null
        _state.update { it.copy(identityBusy = false, importNeedsPassword = false, importWrongPassword = false) }
        refresh()
    }

    private suspend fun fail(e: Throwable) {
        Log.w("softkeystore", "operation failed", e)
        val message = when (e) {
            is IdentityFile.NotAnIdentityException -> Message(R.string.error_not_identity)
            is RootCommandException ->
                if ("software keys exist" in e.message.orEmpty()) Message(R.string.error_identity_keys_exist)
                else Message(R.string.error_command, e.message)
            else -> Message(R.string.error_command, e.message ?: e.javaClass.simpleName)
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
