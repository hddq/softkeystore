@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class, ExperimentalLayoutApi::class)

package org.hddq.softkeystore.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.exclude
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.outlined.Block
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.InstallMobile
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.RestartAlt
import androidx.compose.material.icons.outlined.Upload
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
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
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.hddq.softkeystore.R
import org.hddq.softkeystore.data.KeyCounts
import org.hddq.softkeystore.data.ModuleState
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
    var showExportSheet by rememberSaveable { mutableStateOf(false) }

    LifecycleResumeEffect(viewModel) {
        viewModel.refresh()
        onPauseOrDispose { }
    }
    LaunchedEffect(viewModel) {
        viewModel.messages.collect { m ->
            val text = context.getString(m.text, m.detail ?: "")
            snackbarHostState.showSnackbar(text)
        }
    }

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { uri -> viewModel.export(uri) }
    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri -> viewModel.pickedImport(uri) }
    val fileName = stringResource(R.string.identity_file_name)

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
                onExport = { showExportSheet = true },
                onImport = { importLauncher.launch(arrayOf("*/*")) },
                onToggleIncludeNewApps = viewModel::setIncludeNewApps,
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
    if (state.importNeedsPassword) {
        ImportPasswordSheet(
            busy = state.identityBusy,
            wrongPassword = state.importWrongPassword,
            onDismiss = viewModel::cancelImport,
            onImport = viewModel::importWithPassword
        )
    }
}

@Composable
private fun Content(
    state: UiState,
    contentPadding: PaddingValues,
    onExport: () -> Unit,
    onImport: () -> Unit,
    onToggleIncludeNewApps: (Boolean) -> Unit,
    onToggle: (String, Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    val moduleInstalled = state.module != null && state.module != ModuleState.NotInstalled
    LazyColumn(
        modifier = modifier.fillMaxSize(),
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
                enabled = moduleInstalled && !state.identityBusy,
                busy = state.identityBusy,
                onExport = onExport,
                onImport = onImport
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
        val apps = state.apps
        when {
            apps == null -> item(key = "apps-loading") {
                Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                    LoadingIndicator()
                }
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
                    onToggle = { onToggle(app.packageName, it) },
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
    enabled: Boolean,
    busy: Boolean,
    onExport: () -> Unit,
    onImport: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(modifier = modifier.fillMaxWidth()) {
        ExpressiveSectionHeader(title = stringResource(R.string.section_identity))
        ExpressiveCardGroup {
            SegmentedListItem(
                onClick = onExport,
                enabled = enabled,
                shapes = ListItemDefaults.segmentedShapes(index = 0, count = 2),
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
                shapes = ListItemDefaults.segmentedShapes(index = 1, count = 2),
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
    onToggle: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    SegmentedListItem(
        onClick = { onToggle(!app.enabled) },
        enabled = enabled,
        modifier = modifier,
        shapes = ListItemDefaults.segmentedShapes(index = index, count = count),
        verticalAlignment = Alignment.CenterVertically,
        colors = expressiveListItemColors(),
        leadingContent = { AppIcon(app.packageName, app.apkPath) },
        trailingContent = {
            Switch(
                checked = app.enabled,
                onCheckedChange = onToggle,
                enabled = enabled,
                thumbContent = if (app.enabled) {
                    { Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(SwitchDefaults.IconSize)) }
                } else null
            )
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

/** Two-step sheet with a pinned primary action, as in Restoid. */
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
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        contentWindowInsets = { WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal) }
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .imePadding()
                .padding(horizontal = 16.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleLargeEmphasized,
                color = MaterialTheme.colorScheme.onSurface
            )
            Spacer(Modifier.height(12.dp))
            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(bottom = 12.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                content()
            }
            val ctaHeight = ButtonDefaults.MediumContainerHeight
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .graphicsLayer { translationY = -sheetState.offsetOrZero() }
                    .background(MaterialTheme.colorScheme.surfaceContainerLow)
                    .windowInsetsPadding(WindowInsets.navigationBars.exclude(WindowInsets.ime))
                    .padding(top = 8.dp, bottom = 12.dp)
            ) {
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
}

private fun SheetState.offsetOrZero(): Float =
    runCatching { requireOffset() }.getOrDefault(0f).coerceAtLeast(0f)
