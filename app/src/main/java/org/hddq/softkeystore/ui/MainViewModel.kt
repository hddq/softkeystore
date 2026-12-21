package org.hddq.softkeystore.ui

import android.app.Application
import android.content.pm.ApplicationInfo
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
    private var policy = PackagePolicy()
    private val policyMutex = Mutex()

    private data class InstalledApp(val packageName: String, val label: String, val isSystem: Boolean)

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
                    val loadedPolicy = Root.packagePolicy()
                    val apps = installedApps(loadedPolicy).map { app ->
                        AppItem(
                            packageName = app.packageName,
                            label = app.label,
                            enabled = loadedPolicy.isEnabled(app.packageName, app.isSystem),
                            keys = counts[app.packageName],
                            isSystem = app.isSystem,
                        )
                    }
                    policy = loadedPolicy
                    _state.update {
                        it.copy(
                            module = module,
                            apps = apps,
                            includeNewApps = loadedPolicy.includeNewApps,
                        )
                    }
                }
            }.onFailure { e -> fail(e) }
        }
    }

    /** User apps, plus any explicitly included system app; sorted by label. */
    private suspend fun installedApps(policy: PackagePolicy): List<InstalledApp> =
        withContext(Dispatchers.IO) {
            val pm = getApplication<Application>().packageManager
            val self = getApplication<Application>().packageName
            pm.getInstalledApplications(0)
                .filter { it.packageName != self }
                .mapNotNull { info ->
                    val isSystem = info.flags and ApplicationInfo.FLAG_SYSTEM != 0
                    if (!isSystem || info.packageName in policy.included) {
                        InstalledApp(info.packageName, pm.getApplicationLabel(info).toString(), isSystem)
                    } else {
                        null
                    }
                }
                .sortedBy { it.label.lowercase() }
        }

    fun setEnabled(packageName: String, enabled: Boolean) {
        _state.update { it.copy(pendingToggles = it.pendingToggles + packageName) }
        viewModelScope.launch {
            runCatching {
                policyMutex.withLock {
                    val isSystem = _state.value.apps?.firstOrNull { it.packageName == packageName }?.isSystem ?: false
                    val nextPolicy = policy.withAppEnabled(packageName, enabled, isSystem)
                    Root.writePackagePolicy(nextPolicy)
                    policy = nextPolicy
                    _state.update { s ->
                        s.copy(
                            apps = s.apps?.map {
                                if (it.packageName == packageName) it.copy(enabled = enabled) else it
                            }
                        )
                    }
                }
            }.onFailure { e -> fail(e) }
            _state.update { it.copy(pendingToggles = it.pendingToggles - packageName) }
        }
    }

    fun setIncludeNewApps(enabled: Boolean) {
        val currentApps = _state.value.apps ?: return
        _state.update { it.copy(includeNewAppsPending = true) }
        viewModelScope.launch {
            runCatching {
                policyMutex.withLock {
                    val apps = _state.value.apps ?: currentApps
                    val installedUserPackages = apps
                        .filterNot { it.isSystem }
                        .mapTo(mutableSetOf()) { it.packageName }
                    val nextPolicy = policy.withIncludeNewApps(enabled, installedUserPackages)
                    Root.writePackagePolicy(nextPolicy)
                    policy = nextPolicy
                    _state.update { s ->
                        s.copy(
                            includeNewApps = nextPolicy.includeNewApps,
                            apps = s.apps?.map { app ->
                                app.copy(enabled = nextPolicy.isEnabled(app.packageName, app.isSystem))
                            }
                        )
                    }
                }
            }.onFailure { e -> fail(e) }
            _state.update { it.copy(includeNewAppsPending = false) }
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
