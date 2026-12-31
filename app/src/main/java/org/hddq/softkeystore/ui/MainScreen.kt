@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class, ExperimentalLayoutApi::class)

package org.hddq.softkeystore.ui

import android.content.ClipData
import android.content.ClipboardManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.outlined.Block
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Fingerprint
import androidx.compose.material.icons.outlined.InstallMobile
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.RestartAlt
import androidx.compose.material.icons.outlined.SearchOff
import androidx.compose.material.icons.outlined.Upload
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.SheetState
import androidx.compose.material3.SheetValue
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.VerticalDivider
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.hddq.softkeystore.R
import org.hddq.softkeystore.data.IdentityFingerprint
import org.hddq.softkeystore.data.KeyCounts
import org.hddq.softkeystore.data.ModuleState
import org.hddq.softkeystore.ui.components.AppSearchBar
import org.hddq.softkeystore.ui.components.ExpressiveCardGroup
import org.hddq.softkeystore.ui.components.ExpressiveEmptyState
import org.hddq.softkeystore.ui.components.ExpressiveInfoFooter
import org.hddq.softkeystore.ui.components.ExpressiveSectionHeader
import org.hddq.softkeystore.ui.components.expressiveListItemColors

@Composable
fun MainScreen(viewModel: MainViewModel, modifier: Modifier = Modifier) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    var showExportSheet by rememberSaveable { mutableStateOf(false) }
    var showExportAllKeysSheet by rememberSaveable { mutableStateOf(false) }
    var selectedAppPackage by rememberSaveable { mutableStateOf<String?>(null) }
    // Saved across process death while the system file picker is open.
    var pendingExportUser by rememberSaveable { mutableStateOf<Int?>(null) }
    var pendingExportPackage by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingImportUser by rememberSaveable { mutableStateOf<Int?>(null) }
    var pendingImportPackage by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingImportLabel by rememberSaveable { mutableStateOf<String?>(null) }

    LifecycleResumeEffect(viewModel) {
        viewModel.refresh()
        onPauseOrDispose { }
    }
    LaunchedEffect(viewModel) {
        viewModel.messages.collect { m ->
            val text = when (m) {
                is Message.Text -> if (m.arg != null) context.getString(m.resId, m.arg) else context.getString(m.resId)
                is Message.KeysImported -> if (m.replaced > 0) {
                    context.resources.getQuantityString(R.plurals.message_keys_imported_replaced, m.imported, m.imported, m.replaced)
                } else {
                    context.resources.getQuantityString(R.plurals.message_keys_imported, m.imported, m.imported)
                }
            }
            snackbarHostState.showSnackbar(text)
        }
    }

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { uri -> viewModel.export(uri) }
    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri -> viewModel.pickedImport(uri) }
    val exportKeysLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        val user = pendingExportUser
        val pkg = pendingExportPackage
        pendingExportUser = null
        pendingExportPackage = null
        if (user != null) viewModel.exportKeys(uri, user, pkg)
    }
    val importAppKeysLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        val user = pendingImportUser
        val pkg = pendingImportPackage
        val label = pendingImportLabel
        pendingImportUser = null
        pendingImportPackage = null
        pendingImportLabel = null
        if (user != null && pkg != null && label != null) viewModel.importAppKeys(uri, user, pkg, label)
    }
    val importBulkKeysLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri -> viewModel.pickedBulkKeysImport(uri) }
    val fileName = stringResource(R.string.identity_file_name)
    val keysFileName = stringResource(R.string.keys_file_name)

    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()
    Scaffold(
        modifier = modifier
            .fillMaxSize()
            .nestedScroll(scrollBehavior.nestedScrollConnection),
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                scrollBehavior = scrollBehavior,
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                    scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainer
                ),
                title = {
                    Text(
                        text = stringResource(R.string.app_name),
                        style = MaterialTheme.typography.headlineMediumEmphasized,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            )
        }
    ) { padding ->
        when (state.root) {
            RootStatus.Checking -> Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                LoadingIndicator()
            }
            RootStatus.Denied -> Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                ExpressiveEmptyState(
                    icon = Icons.Outlined.Lock,
                    title = stringResource(R.string.root_required_title),
                    subtitle = stringResource(R.string.root_required_subtitle),
                    action = {
                        Button(onClick = viewModel::refresh, shapes = ButtonDefaults.shapes()) {
                            Text(stringResource(R.string.action_try_again))
                        }
                    }
                )
            }
            RootStatus.Granted -> Content(
                state = state,
                contentPadding = padding,
                onCopyFingerprint = { fp ->
                    val clipboard = context.getSystemService(ClipboardManager::class.java)
                    clipboard?.setPrimaryClip(ClipData.newPlainText(context.getString(R.string.identity_fingerprint), fp))
                    scope.launch {
                        snackbarHostState.showSnackbar(context.getString(R.string.message_fingerprint_copied))
                    }
                },
                onExport = { showExportSheet = true },
                onImport = { importLauncher.launch(arrayOf("*/*")) },
                onExportAllKeys = {
                    if (state.softwareKeyProfiles.size > 1) {
                        showExportAllKeysSheet = true
                    } else {
                        val user = state.softwareKeyProfiles.firstOrNull() ?: state.currentUser
                        pendingExportUser = user
                        pendingExportPackage = null
                        exportKeysLauncher.launch(keysFileName)
                    }
                },
                onImportKeys = { importBulkKeysLauncher.launch(arrayOf("application/json", "*/*")) },
                onToggleIncludeNewApps = viewModel::setIncludeNewApps,
                onSelectApp = { selectedAppPackage = it.packageName },
                onToggle = viewModel::setEnabled
            )
        }
    }

    if (showExportSheet) {
        ExportSheet(
            onDismiss = { showExportSheet = false },
            onChooseFile = { password ->
                viewModel.prepareExport(password)
                showExportSheet = false
                exportLauncher.launch(fileName)
            }
        )
    }
    if (showExportAllKeysSheet && state.softwareKeyProfiles.isNotEmpty()) {
        ExportAllKeysSheet(
            profiles = state.softwareKeyProfiles,
            currentUser = state.currentUser,
            onDismiss = { showExportAllKeysSheet = false },
            onChooseFile = { user ->
                pendingExportUser = user
                pendingExportPackage = null
                showExportAllKeysSheet = false
                exportKeysLauncher.launch("softkeystore-keys-profile-$user.json")
            }
        )
    }
    if (state.importNeedsPassword) {
        ImportPasswordSheet(
            busy = state.identityBusy,
            wrongPassword = state.importWrongPassword,
            onDismiss = viewModel::cancelImport,
            onImport = viewModel::importWithPassword
        )
    }
    val selectedApp = selectedAppPackage?.let { pkg -> state.apps?.firstOrNull { it.packageName == pkg } }
    if (selectedApp != null) {
        AppKeysSheet(
            app = selectedApp,
            currentUser = state.currentUser,
            busy = state.keysBusy,
            onDismiss = { selectedAppPackage = null },
            onExport = { user ->
                pendingExportUser = user
                pendingExportPackage = selectedApp.packageName
                selectedAppPackage = null
                exportKeysLauncher.launch("${selectedApp.packageName}-keys.json")
            },
            onImport = { user ->
                pendingImportUser = user
                pendingImportPackage = selectedApp.packageName
                pendingImportLabel = selectedApp.label
                selectedAppPackage = null
                importAppKeysLauncher.launch(arrayOf("application/json", "*/*"))
            }
        )
    }
    state.bulkImport?.let { bulk ->
        BulkKeysImportSheet(
            bulk = bulk,
            apps = state.apps.orEmpty(),
            currentUser = state.currentUser,
            busy = state.keysBusy,
            onDismiss = viewModel::cancelBulkKeysImport,
            onImport = viewModel::confirmBulkKeysImport
        )
    }
}

@Composable
private fun Content(
    state: UiState,
    contentPadding: PaddingValues,
    onCopyFingerprint: (String) -> Unit,
    onExport: () -> Unit,
    onImport: () -> Unit,
    onExportAllKeys: () -> Unit,
    onImportKeys: () -> Unit,
    onToggleIncludeNewApps: (Boolean) -> Unit,
    onSelectApp: (AppItem) -> Unit,
    onToggle: (AppItem, Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    val moduleInstalled = state.module != null && state.module != ModuleState.NotInstalled
    val hasSoftwareKeys = state.softwareKeyProfiles.isNotEmpty()
    val searchState = rememberTextFieldState()
    val searchQuery = searchState.text.toString().trim()
    val allApps = state.apps
    val apps = remember(allApps, searchQuery) {
        if (allApps == null || searchQuery.isEmpty()) allApps
        else allApps.filter {
            it.label.contains(searchQuery, ignoreCase = true) || it.packageName.contains(searchQuery, ignoreCase = true)
        }
    }
    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .consumeWindowInsets(contentPadding)
            .imePadding(),
        contentPadding = PaddingValues(
            start = 16.dp,
            end = 16.dp,
            top = contentPadding.calculateTopPadding() + 8.dp,
            bottom = contentPadding.calculateBottomPadding() + 16.dp
        )
    ) {
        item(key = "module") {
            ModuleSection(module = state.module)
            Spacer(Modifier.height(16.dp))
        }
        item(key = "identity") {
            IdentitySection(
                fingerprint = state.identityFingerprint,
                enabled = moduleInstalled && !state.identityBusy,
                busy = state.identityBusy,
                onCopyFingerprint = onCopyFingerprint,
                onExport = onExport,
                onImport = onImport
            )
            Spacer(Modifier.height(16.dp))
        }
        item(key = "keys") {
            KeysSection(
                enabled = moduleInstalled && !state.keysBusy,
                canExport = hasSoftwareKeys,
                busy = state.keysBusy,
                onExportAll = onExportAllKeys,
                onImport = onImportKeys
            )
            Spacer(Modifier.height(16.dp))
        }
        item(key = "apps-header") {
            ExpressiveSectionHeader(title = stringResource(R.string.section_apps))
        }
        item(key = "include-new-apps") {
            IncludeNewAppsRow(
                checked = state.includeNewApps,
                enabled = moduleInstalled && state.apps != null && !state.includeNewAppsPending,
                onToggle = onToggleIncludeNewApps,
                modifier = Modifier.padding(bottom = 12.dp)
            )
        }
        if (!allApps.isNullOrEmpty()) {
            item(key = "apps-search") {
                AppSearchBar(state = searchState, modifier = Modifier.padding(bottom = 12.dp))
            }
        }
        when {
            apps == null -> item(key = "apps-loading") {
                Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                    LoadingIndicator()
                }
            }
            apps.isEmpty() && searchQuery.isNotEmpty() -> item(key = "apps-search-empty") {
                ExpressiveEmptyState(
                    icon = Icons.Outlined.SearchOff,
                    title = stringResource(R.string.search_apps_empty),
                    modifier = Modifier.fillMaxWidth().padding(vertical = 48.dp)
                )
            }
            apps.isEmpty() -> item(key = "apps-empty") {
                Text(
                    text = stringResource(R.string.apps_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            else -> itemsIndexed(apps, key = { _, app -> app.packageName }) { index, app ->
                AppRow(
                    app = app,
                    index = index,
                    count = apps.size,
                    enabled = moduleInstalled && !state.includeNewAppsPending && app.packageName !in state.pendingToggles,
                    onClick = { onSelectApp(app) },
                    onToggle = { onToggle(app, it) },
                    modifier = Modifier.padding(bottom = if (index < apps.lastIndex) ListItemDefaults.SegmentedGap else 0.dp)
                )
            }
        }
        item(key = "apps-footer") {
            ExpressiveInfoFooter(text = stringResource(R.string.apps_footer))
        }
    }
}

@Composable
private fun ModuleSection(module: ModuleState?, modifier: Modifier = Modifier) {
    Column(modifier = modifier.fillMaxWidth()) {
        ExpressiveSectionHeader(title = stringResource(R.string.section_module))
        ExpressiveCardGroup {
            val (title, detail) = when (module) {
                null -> stringResource(R.string.module_inactive) to null
                is ModuleState.Active -> stringResource(R.string.module_active) to
                    stringResource(R.string.module_version, module.version)
                is ModuleState.Failed -> stringResource(R.string.module_failed) to
                    stringResource(R.string.module_failed_detail, module.reason)
                is ModuleState.Inactive -> stringResource(R.string.module_inactive) to
                    stringResource(R.string.module_inactive_detail)
                ModuleState.PendingReboot -> stringResource(R.string.module_pending_reboot) to
                    stringResource(R.string.module_pending_reboot_detail)
                ModuleState.Disabled -> stringResource(R.string.module_disabled) to
                    stringResource(R.string.module_disabled_detail)
                ModuleState.NotInstalled -> stringResource(R.string.module_not_installed) to
                    stringResource(R.string.module_not_installed_detail)
            }
            val active = module is ModuleState.Active
            SegmentedListItem(
                shapes = ListItemDefaults.segmentedShapes(index = 0, count = 1),
                verticalAlignment = Alignment.CenterVertically,
                colors = expressiveListItemColors(),
                leadingContent = {
                    Icon(
                        imageVector = when (module) {
                            is ModuleState.Active -> Icons.Outlined.CheckCircle
                            ModuleState.PendingReboot, is ModuleState.Inactive -> Icons.Outlined.RestartAlt
                            ModuleState.Disabled -> Icons.Outlined.Block
                            else -> Icons.Outlined.ErrorOutline
                        },
                        contentDescription = null,
                        tint = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
                    )
                },
                supportingContent = detail?.let { { Text(it) } },
                content = { Text(title) }
            )
        }
        ExpressiveInfoFooter(text = stringResource(R.string.module_warning))
    }
}

@Composable
private fun IdentitySection(
    fingerprint: IdentityFingerprint?,
    enabled: Boolean,
    busy: Boolean,
    onCopyFingerprint: (String) -> Unit,
    onExport: () -> Unit,
    onImport: () -> Unit,
    modifier: Modifier = Modifier
) {
    val formatted = (fingerprint as? IdentityFingerprint.Present)?.hex?.let(::formatFingerprint)
    val detail = when (fingerprint) {
        is IdentityFingerprint.Present -> formatted
        IdentityFingerprint.NotCreated -> stringResource(R.string.identity_fingerprint_none)
        IdentityFingerprint.Unavailable -> stringResource(R.string.identity_fingerprint_unavailable)
        null -> null
    }
    Column(modifier = modifier.fillMaxWidth()) {
        ExpressiveSectionHeader(title = stringResource(R.string.section_identity))
        ExpressiveCardGroup {
            if (formatted != null) {
                SegmentedListItem(
                    onClick = { onCopyFingerprint(formatted) },
                    shapes = ListItemDefaults.segmentedShapes(index = 0, count = 3),
                    verticalAlignment = Alignment.CenterVertically,
                    colors = expressiveListItemColors(),
                    leadingContent = { Icon(Icons.Outlined.Fingerprint, contentDescription = null) },
                    trailingContent = {
                        Icon(
                            Icons.Outlined.ContentCopy,
                            contentDescription = stringResource(R.string.identity_fingerprint_copy)
                        )
                    },
                    supportingContent = { Text(formatted, fontFamily = FontFamily.Monospace) },
                    content = { Text(stringResource(R.string.identity_fingerprint)) }
                )
            } else {
                SegmentedListItem(
                    shapes = ListItemDefaults.segmentedShapes(index = 0, count = 3),
                    verticalAlignment = Alignment.CenterVertically,
                    colors = expressiveListItemColors(),
                    leadingContent = { Icon(Icons.Outlined.Fingerprint, contentDescription = null) },
                    supportingContent = detail?.let { { Text(it) } },
                    content = { Text(stringResource(R.string.identity_fingerprint)) }
                )
            }
            SegmentedListItem(
                onClick = onExport,
                enabled = enabled,
                shapes = ListItemDefaults.segmentedShapes(index = 1, count = 3),
                verticalAlignment = Alignment.CenterVertically,
                colors = expressiveListItemColors(),
                leadingContent = { Icon(Icons.Outlined.Upload, contentDescription = null) },
                trailingContent = if (busy) {
                    { LoadingIndicator(modifier = Modifier.size(24.dp)) }
                } else null,
                supportingContent = { Text(stringResource(R.string.identity_export_detail)) },
                content = { Text(stringResource(R.string.identity_export)) }
            )
            SegmentedListItem(
                onClick = onImport,
                enabled = enabled,
                shapes = ListItemDefaults.segmentedShapes(index = 2, count = 3),
                verticalAlignment = Alignment.CenterVertically,
                colors = expressiveListItemColors(),
                leadingContent = { Icon(Icons.Outlined.Download, contentDescription = null) },
                supportingContent = { Text(stringResource(R.string.identity_import_detail)) },
                content = { Text(stringResource(R.string.identity_import)) }
            )
        }
        ExpressiveInfoFooter(text = stringResource(R.string.identity_footer))
    }
}

private fun formatFingerprint(hex: String): String =
    hex.take(16).uppercase().chunked(4).joinToString("-")

@Composable
private fun KeysSection(
    enabled: Boolean,
    canExport: Boolean,
    busy: Boolean,
    onExportAll: () -> Unit,
    onImport: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(modifier = modifier.fillMaxWidth()) {
        ExpressiveSectionHeader(title = stringResource(R.string.section_keys))
        ExpressiveCardGroup {
            SegmentedListItem(
                onClick = onExportAll,
                enabled = enabled && canExport,
                shapes = ListItemDefaults.segmentedShapes(index = 0, count = 2),
                verticalAlignment = Alignment.CenterVertically,
                colors = expressiveListItemColors(),
                leadingContent = { Icon(Icons.Outlined.Upload, contentDescription = null) },
                trailingContent = if (busy) {
                    { LoadingIndicator(modifier = Modifier.size(24.dp)) }
                } else null,
                supportingContent = {
                    Text(
                        stringResource(
                            if (canExport) R.string.keys_export_all_detail else R.string.keys_export_all_empty
                        )
                    )
                },
                content = { Text(stringResource(R.string.keys_export_all)) }
            )
            SegmentedListItem(
                onClick = onImport,
                enabled = enabled,
                shapes = ListItemDefaults.segmentedShapes(index = 1, count = 2),
                verticalAlignment = Alignment.CenterVertically,
                colors = expressiveListItemColors(),
                leadingContent = { Icon(Icons.Outlined.Download, contentDescription = null) },
                supportingContent = { Text(stringResource(R.string.keys_import_detail)) },
                content = { Text(stringResource(R.string.keys_import)) }
            )
        }
        ExpressiveInfoFooter(text = stringResource(R.string.keys_footer))
    }
}

@Composable
private fun IncludeNewAppsRow(
    checked: Boolean,
    enabled: Boolean,
    onToggle: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    SegmentedListItem(
        onClick = { onToggle(!checked) },
        enabled = enabled,
        modifier = modifier,
        shapes = ListItemDefaults.segmentedShapes(index = 0, count = 1),
        verticalAlignment = Alignment.CenterVertically,
        colors = expressiveListItemColors(),
        leadingContent = {
            Icon(
                imageVector = Icons.Outlined.InstallMobile,
                contentDescription = null,
                tint = if (checked && enabled) MaterialTheme.colorScheme.primary else LocalContentColor.current
            )
        },
        trailingContent = {
            Switch(
                checked = checked,
                onCheckedChange = onToggle,
                enabled = enabled,
                thumbContent = if (checked) {
                    { Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(SwitchDefaults.IconSize)) }
                } else null
            )
        },
        supportingContent = { Text(stringResource(R.string.apps_include_new_detail)) },
        content = { Text(stringResource(R.string.apps_include_new)) }
    )
}

@Composable
private fun AppRow(
    app: AppItem,
    index: Int,
    count: Int,
    enabled: Boolean,
    onClick: () -> Unit,
    onToggle: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    SegmentedListItem(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier,
        shapes = ListItemDefaults.segmentedShapes(index = index, count = count),
        verticalAlignment = Alignment.CenterVertically,
        colors = expressiveListItemColors(),
        leadingContent = { AppIcon(app.packageName, app.apkPath) },
        trailingContent = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.width(8.dp))
                VerticalDivider(
                    modifier = Modifier.height(28.dp),
                    color = MaterialTheme.colorScheme.outlineVariant
                )
                Spacer(Modifier.width(12.dp))
                Switch(
                    checked = app.enabled,
                    onCheckedChange = onToggle,
                    enabled = enabled,
                    thumbContent = if (app.enabled) {
                        { Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(SwitchDefaults.IconSize)) }
                    } else null
                )
            }
        },
        supportingContent = { Text(appSummary(app), maxLines = 1, overflow = TextOverflow.Ellipsis) },
        content = { Text(app.label, maxLines = 1, overflow = TextOverflow.Ellipsis) }
    )
}

@Composable
private fun appSummary(app: AppItem): String {
    val keys = keySummary(app.keys)
    if (app.otherProfiles.isEmpty()) return keys
    val profiles = app.otherProfiles.joinToString(", ")
    val where = stringResource(
        if (app.notInThisProfile) R.string.apps_only_in_profiles else R.string.apps_also_in_profiles,
        profiles
    )
    return where + stringResource(R.string.apps_keys_separator) + keys
}

@Composable
private fun keySummary(keys: KeyCounts?): String {
    if (keys == null || keys.software + keys.hardware == 0) return stringResource(R.string.apps_no_keys)
    val parts = buildList {
        if (keys.software > 0) add(pluralStringResource(R.plurals.apps_software_keys, keys.software, keys.software))
        if (keys.hardware > 0) add(pluralStringResource(R.plurals.apps_hardware_keys, keys.hardware, keys.hardware))
    }
    return parts.joinToString(stringResource(R.string.apps_keys_separator))
}

@Composable
private fun AppIcon(packageName: String, apkPath: String?, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val size = 40.dp
    val icon by produceState<ImageBitmap?>(initialValue = null, packageName, apkPath) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                val px = (size.value * context.resources.displayMetrics.density).toInt()
                val pm = context.packageManager
                // An app only in another profile can't be looked up here: read its APK.
                val info = apkPath?.let { archiveInfo(pm, it) } ?: pm.getApplicationInfo(packageName, 0)
                info.loadIcon(pm).toBitmap(px, px).asImageBitmap()
            }.getOrNull()
        }
    }
    Box(modifier = modifier.size(size)) {
        icon?.let { Image(bitmap = it, contentDescription = null, modifier = Modifier.fillMaxSize()) }
    }
}

@Composable
private fun ExportSheet(
    onDismiss: () -> Unit,
    onChooseFile: (CharArray?) -> Unit
) {
    val sheetState = rememberBottomSheetState(initialValue = SheetValue.Hidden)
    var protect by rememberSaveable { mutableStateOf(false) }
    // Passwords are deliberately not saved across process death.
    var password by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    val mismatch = confirm.isNotEmpty() && password != confirm
    val canExport = !protect || (password.isNotEmpty() && password == confirm)

    Sheet(
        title = stringResource(R.string.export_sheet_title),
        sheetState = sheetState,
        onDismiss = onDismiss,
        ctaLabel = stringResource(R.string.export_choose_file),
        ctaEnabled = canExport,
        busy = false,
        onCta = { onChooseFile(if (protect) password.toCharArray() else null) }
    ) {
        val motionScheme = MaterialTheme.motionScheme
        ExpressiveCardGroup {
            SegmentedListItem(
                onClick = { protect = !protect },
                shapes = ListItemDefaults.segmentedShapes(index = 0, count = if (protect) 3 else 1),
                verticalAlignment = Alignment.CenterVertically,
                colors = expressiveListItemColors(),
                leadingContent = { Icon(Icons.Outlined.Lock, contentDescription = null) },
                trailingContent = {
                    Switch(
                        checked = protect,
                        onCheckedChange = { protect = it },
                        thumbContent = if (protect) {
                            { Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(SwitchDefaults.IconSize)) }
                        } else null
                    )
                },
                supportingContent = { Text(stringResource(R.string.export_protect_detail)) },
                content = { Text(stringResource(R.string.export_protect)) }
            )
            AnimatedVisibility(
                visible = protect,
                enter = expandVertically(motionScheme.defaultSpatialSpec()) + fadeIn(motionScheme.fastEffectsSpec()),
                exit = shrinkVertically(motionScheme.defaultSpatialSpec()) + fadeOut(motionScheme.fastEffectsSpec())
            ) {
                ExpressiveCardGroup {
                    SegmentedListItem(
                        shapes = ListItemDefaults.segmentedShapes(index = 1, count = 3),
                        colors = expressiveListItemColors()
                    ) {
                        PasswordField(
                            value = password,
                            onValueChange = { password = it },
                            label = stringResource(R.string.export_password)
                        )
                    }
                    SegmentedListItem(
                        shapes = ListItemDefaults.segmentedShapes(index = 2, count = 3),
                        colors = expressiveListItemColors()
                    ) {
                        PasswordField(
                            value = confirm,
                            onValueChange = { confirm = it },
                            label = stringResource(R.string.export_password_confirm),
                            error = if (mismatch) stringResource(R.string.export_password_mismatch) else null
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ImportPasswordSheet(
    busy: Boolean,
    wrongPassword: Boolean,
    onDismiss: () -> Unit,
    onImport: (CharArray) -> Unit
) {
    val sheetState = rememberBottomSheetState(initialValue = SheetValue.Hidden)
    var password by remember { mutableStateOf("") }
    Sheet(
        title = stringResource(R.string.import_sheet_title),
        sheetState = sheetState,
        onDismiss = onDismiss,
        ctaLabel = stringResource(R.string.import_action),
        ctaEnabled = password.isNotEmpty() && !busy,
        busy = busy,
        onCta = { onImport(password.toCharArray()) }
    ) {
        ExpressiveCardGroup {
            SegmentedListItem(
                shapes = ListItemDefaults.segmentedShapes(index = 0, count = 1),
                colors = expressiveListItemColors()
            ) {
                PasswordField(
                    value = password,
                    onValueChange = { password = it },
                    label = stringResource(R.string.export_password),
                    error = if (wrongPassword) stringResource(R.string.import_password_wrong) else null
                )
            }
        }
    }
}

@Composable
private fun PasswordField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    error: String? = null
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        singleLine = true,
        isError = error != null,
        supportingText = error?.let { { Text(it) } },
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
        modifier = modifier.fillMaxWidth()
    )
}

@Composable
private fun AppKeysSheet(
    app: AppItem,
    currentUser: Int,
    busy: Boolean,
    onDismiss: () -> Unit,
    onExport: (Int) -> Unit,
    onImport: (Int) -> Unit
) {
    val sheetState = rememberBottomSheetState(initialValue = SheetValue.Hidden)
    val defaultProfile = if (currentUser in app.profiles) currentUser else app.profiles.firstOrNull() ?: currentUser
    var selectedProfile by rememberSaveable(app.packageName) { mutableStateOf(defaultProfile) }
    val effectiveProfile = if (selectedProfile in app.profiles) selectedProfile else defaultProfile
    val profileKeys = app.keysByProfile[effectiveProfile]
    val canExport = (profileKeys?.software ?: 0) > 0

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        modifier = Modifier.statusBarsPadding(),
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        contentWindowInsets = { WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal) }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(bottom = 16.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                AppIcon(app.packageName, app.apkPath)
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = app.label,
                        style = MaterialTheme.typography.titleLargeEmphasized,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = app.packageName,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Spacer(Modifier.height(12.dp))
            if (app.profiles.size > 1) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    app.profiles.forEach { user ->
                        FilterChip(
                            selected = effectiveProfile == user,
                            onClick = { selectedProfile = user },
                            label = { Text(stringResource(R.string.app_keys_profile, user)) }
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
            }
            Text(
                text = keySummary(profileKeys),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(12.dp))
            ExpressiveCardGroup {
                SegmentedListItem(
                    onClick = { onExport(effectiveProfile) },
                    enabled = canExport && !busy,
                    shapes = ListItemDefaults.segmentedShapes(index = 0, count = 2),
                    verticalAlignment = Alignment.CenterVertically,
                    colors = expressiveListItemColors(),
                    leadingContent = { Icon(Icons.Outlined.Upload, contentDescription = null) },
                    supportingContent = {
                        Text(
                            if (canExport) {
                                pluralStringResource(R.plurals.apps_software_keys, profileKeys!!.software, profileKeys.software)
                            } else {
                                stringResource(R.string.app_keys_export_empty)
                            }
                        )
                    },
                    content = { Text(stringResource(R.string.app_keys_export)) }
                )
                SegmentedListItem(
                    onClick = { onImport(effectiveProfile) },
                    enabled = !busy,
                    shapes = ListItemDefaults.segmentedShapes(index = 1, count = 2),
                    verticalAlignment = Alignment.CenterVertically,
                    colors = expressiveListItemColors(),
                    leadingContent = { Icon(Icons.Outlined.Download, contentDescription = null) },
                    supportingContent = { Text(stringResource(R.string.app_keys_import_detail)) },
                    content = { Text(stringResource(R.string.app_keys_import)) }
                )
            }
            ExpressiveInfoFooter(text = stringResource(R.string.keys_footer))
        }
    }
}

@Composable
private fun ExportAllKeysSheet(
    profiles: List<Int>,
    currentUser: Int,
    onDismiss: () -> Unit,
    onChooseFile: (Int) -> Unit
) {
    val sheetState = rememberBottomSheetState(initialValue = SheetValue.Hidden)
    var selectedProfile by rememberSaveable {
        mutableStateOf(if (currentUser in profiles) currentUser else profiles.first())
    }
    val effectiveProfile = if (selectedProfile in profiles) selectedProfile else profiles.first()

    Sheet(
        title = stringResource(R.string.keys_export_profile_sheet_title),
        sheetState = sheetState,
        onDismiss = onDismiss,
        ctaLabel = stringResource(R.string.export_choose_file),
        ctaEnabled = true,
        busy = false,
        onCta = { onChooseFile(effectiveProfile) }
    ) {
        Text(
            text = stringResource(R.string.keys_export_profile_detail),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            profiles.forEach { user ->
                FilterChip(
                    selected = effectiveProfile == user,
                    onClick = { selectedProfile = user },
                    label = { Text(stringResource(R.string.app_keys_profile, user)) }
                )
            }
        }
    }
}

@Composable
private fun BulkKeysImportSheet(
    bulk: BulkKeysImport,
    apps: List<AppItem>,
    currentUser: Int,
    busy: Boolean,
    onDismiss: () -> Unit,
    onImport: (List<String>, Int) -> Unit
) {
    val sheetState = rememberBottomSheetState(initialValue = SheetValue.Hidden)
    val appsByPackage = remember(apps) { apps.associateBy { it.packageName } }
    var selectedProfile by rememberSaveable(bulk.packages) {
        mutableStateOf(if (currentUser in bulk.profiles) currentUser else bulk.profiles.firstOrNull() ?: currentUser)
    }
    val effectiveProfile = if (selectedProfile in bulk.profiles) {
        selectedProfile
    } else {
        if (currentUser in bulk.profiles) currentUser else bulk.profiles.firstOrNull() ?: currentUser
    }
    val entries = remember(bulk.packages, appsByPackage) {
        bulk.packages.entries.sortedBy { (pkg, _) -> (appsByPackage[pkg]?.label ?: pkg).lowercase() }
    }
    val installedInProfile = remember(entries, bulk.installedByPackage, effectiveProfile) {
        entries.map { it.key }.filter { pkg ->
            effectiveProfile in bulk.installedByPackage[pkg].orEmpty()
        }.toSet()
    }
    // Track explicit exclusions keyed on stable backup data so refreshes never undo user choices.
    var deselected by rememberSaveable(
        bulk.packages,
        effectiveProfile,
        stateSaver = listSaver<Set<String>, String>(
            save = { it.toList() },
            restore = { it.toSet() }
        )
    ) { mutableStateOf(emptySet()) }
    val activeSelected = installedInProfile - deselected

    Sheet(
        title = stringResource(R.string.bulk_import_sheet_title),
        sheetState = sheetState,
        onDismiss = onDismiss,
        ctaLabel = stringResource(R.string.import_action),
        ctaEnabled = activeSelected.isNotEmpty() && !busy,
        busy = busy,
        onCta = { onImport(activeSelected.toList(), effectiveProfile) }
    ) {
        if (bulk.profiles.size > 1) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                bulk.profiles.forEach { user ->
                    FilterChip(
                        selected = effectiveProfile == user,
                        onClick = { selectedProfile = user },
                        label = { Text(stringResource(R.string.app_keys_profile, user)) }
                    )
                }
            }
        }
        ExpressiveCardGroup {
            entries.forEachIndexed { index, (pkg, keyCount) ->
                val app = appsByPackage[pkg]
                val installed = pkg in installedInProfile
                val checked = pkg in activeSelected
                val keysText = pluralStringResource(R.plurals.keys_count, keyCount, keyCount)
                val detail = if (installed) {
                    keysText
                } else {
                    keysText + stringResource(R.string.apps_keys_separator) + stringResource(R.string.app_keys_not_installed)
                }
                SegmentedListItem(
                    onClick = {
                        deselected = if (checked) deselected + pkg else deselected - pkg
                    },
                    enabled = installed && !busy,
                    shapes = ListItemDefaults.segmentedShapes(index = index, count = entries.size),
                    verticalAlignment = Alignment.CenterVertically,
                    colors = expressiveListItemColors(),
                    leadingContent = app?.let { { AppIcon(it.packageName, it.apkPath) } },
                    trailingContent = {
                        Checkbox(
                            checked = checked,
                            onCheckedChange = null,
                            enabled = installed && !busy
                        )
                    },
                    supportingContent = { Text(detail, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    content = { Text(app?.label ?: pkg, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                )
            }
        }
    }
}

/** Adaptive bottom sheet with a primary action in normal column flow. */
@Composable
private fun Sheet(
    title: String,
    sheetState: SheetState,
    onDismiss: () -> Unit,
    ctaLabel: String,
    ctaEnabled: Boolean,
    busy: Boolean,
    onCta: () -> Unit,
    content: @Composable () -> Unit
) {
    // Half-open, the sheet has no room left above the keyboard: open it fully
    // whenever the keyboard shows so the focused field stays visible.
    val imeVisible = WindowInsets.isImeVisible
    LaunchedEffect(imeVisible) {
        if (imeVisible && sheetState.currentValue != SheetValue.Hidden) sheetState.expand()
    }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        modifier = Modifier.statusBarsPadding(),
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        contentWindowInsets = { WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal) }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(bottom = 16.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleLargeEmphasized,
                color = MaterialTheme.colorScheme.onSurface
            )
            Spacer(Modifier.height(12.dp))
            Column(
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                content()
            }
            Spacer(Modifier.height(20.dp))
            val ctaHeight = ButtonDefaults.MediumContainerHeight
            Button(
                onClick = onCta,
                enabled = ctaEnabled,
                shapes = ButtonDefaults.shapesFor(ctaHeight),
                contentPadding = ButtonDefaults.contentPaddingFor(ctaHeight),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = ctaHeight)
            ) {
                if (busy) {
                    LoadingIndicator(modifier = Modifier.size(24.dp), color = MaterialTheme.colorScheme.primary)
                } else {
                    Text(text = ctaLabel, style = ButtonDefaults.textStyleFor(ctaHeight))
                }
            }
        }
    }
}
