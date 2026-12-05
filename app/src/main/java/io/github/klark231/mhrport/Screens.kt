@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package io.github.klark231.mhrport

import android.graphics.BitmapFactory
import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.klark231.mhrport.core.Porter
import io.github.klark231.mhrport.core.Weapons
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun PortApp(vm: AppViewModel) {
    var settings by rememberSaveable { mutableStateOf(false) }
    val snack = remember { SnackbarHostState() }
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Backdrop(vm)
        if (settings) {
            BackHandler { settings = false }
            SettingsScreen(vm, snack) { settings = false }
        } else {
            MainScreen(vm, snack) { settings = true }
        }
    }
}

/** The user's photo behind everything, dimmed with the theme's background so text stays readable */
@Composable
private fun Backdrop(vm: AppViewModel) {
    val bmp by produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, vm.backgroundVersion) {
        value = withContext(Dispatchers.IO) {
            val f = vm.prefs.background
            if (f.exists()) runCatching { BitmapFactory.decodeFile(f.path)?.asImageBitmap() }.getOrNull() else null
        }
    }
    bmp?.let {
        Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background.copy(alpha = 0.80f)))
    }
}

// ---------------------------------------------------------------- main

@Composable
private fun MainScreen(vm: AppViewModel, snack: SnackbarHostState, openSettings: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val scroll = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u -> if (u != null) vm.open(u) }
    val create = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { u ->
        if (u != null) vm.save(u) { err -> err?.let { m -> scope.launch { snack.showSnackbar(m.text(ctx)) } } }
    }
    val openPicker = { pick.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/vnd.rar", "application/x-rar-compressed", "application/x-rar", "application/octet-stream")) }
    var picker by remember { mutableStateOf(false) }

    Scaffold(
        modifier = Modifier.nestedScroll(scroll.nestedScrollConnection),
        containerColor = Color.Transparent,
        snackbarHost = { SnackbarHost(snack) },
        topBar = {
            LargeTopAppBar(
                title = {
                    Column {
                        Text(stringResource(R.string.app_name), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (scroll.state.collapsedFraction < 0.5f) {
                            Text(stringResource(R.string.tagline), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                },
                scrollBehavior = scroll,
                colors = TopAppBarDefaults.largeTopAppBarColors(containerColor = Color.Transparent, scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainer),
                actions = { IconButton(onClick = openSettings) { Icon(Icons.Default.Settings, stringResource(R.string.settings)) } },
            )
        },
    ) { pad ->
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                .padding(start = 16.dp, end = 16.dp, top = pad.calculateTopPadding() + 4.dp, bottom = pad.calculateBottomPadding() + 32.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            ModCard(vm, openPicker)
            val a = vm.analysis
            if (a != null && !vm.reading) {
                if (a.variants.size > 1) VariantsCard(vm, a)
                if (!a.switchAlready && a.weapons.isNotEmpty()) LayerCard(vm, a) { picker = true }
                if (!a.switchAlready && (a.prefabs > 0 || a.customModels > 0)) PrefabCard(vm, a)
                OutputCard(vm)
                ConvertCard(vm, onSave = { create.launch(vm.outName) }, onShare = { vm.shareIntent()?.let { ctx.startActivity(it) } })
            }
        }
    }
    if (picker) WeaponPicker(vm, onDismiss = { picker = false }) { m ->
        vm.target = m
        vm.resetResult()
        picker = false
    }
}

@Composable
fun Section(title: String, icon: ImageVector, modifier: Modifier = Modifier, action: @Composable RowScope.() -> Unit = {}, content: @Composable ColumnScope.() -> Unit) {
    Card(modifier.fillMaxWidth().animateContentSize(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = 0.94f))) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Icon(icon, null, tint = MaterialTheme.colorScheme.primary)
                Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                action()
            }
            content()
        }
    }
}

/** A weapon type's name in the app's language (type_<folder> strings), the English one if there's none */
@Composable
fun typeLabel(t: Weapons.Type): String {
    val ctx = LocalContext.current
    val id = remember(t) { ctx.resources.getIdentifier("type_" + t.folder(), "string", ctx.packageName) }
    return if (id != 0) stringResource(id) else t.name
}

@Composable
fun Hint(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun Note(text: String, icon: ImageVector = Icons.Default.Info, warn: Boolean = false) {
    val bg = if (warn) MaterialTheme.colorScheme.tertiaryContainer else MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.6f)
    val fg = if (warn) MaterialTheme.colorScheme.onTertiaryContainer else MaterialTheme.colorScheme.onSecondaryContainer
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(bg).padding(10.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(icon, null, Modifier.size(18.dp), tint = fg)
        Text(text, style = MaterialTheme.typography.bodySmall, color = fg)
    }
}

@Composable
private fun Stat(icon: ImageVector, text: String) {
    AssistChip(onClick = {}, label = { Text(text) }, leadingIcon = { Icon(icon, null, Modifier.size(AssistChipDefaults.IconSize)) })
}

@Composable
private fun ModCard(vm: AppViewModel, choose: () -> Unit) {
    val ctx = LocalContext.current
    val a = vm.analysis
    when {
        vm.reading -> Section(stringResource(R.string.mod_title), Icons.Default.FolderZip) {
            Text(vm.modName ?: "", style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
            LinearProgressIndicator(Modifier.fillMaxWidth())
            Hint(stringResource(R.string.mod_reading))
        }
        a == null -> {
            // nothing picked yet: one big target
            Card(
                Modifier.fillMaxWidth().clickable(onClick = choose),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
            ) {
                Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Icon(Icons.Default.FolderZip, null, Modifier.size(48.dp), tint = MaterialTheme.colorScheme.onPrimaryContainer)
                    Text(stringResource(R.string.mod_choose), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onPrimaryContainer)
                    Text(stringResource(R.string.mod_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f))
                }
            }
            vm.openError?.let { Note(it.text(ctx), Icons.Default.ErrorOutline, warn = true) }
        }
        else -> Section(
            stringResource(R.string.mod_title), Icons.Default.FolderZip,
            action = {
                TextButton(onClick = choose, enabled = !vm.busy) { Text(stringResource(R.string.change)) }
                IconButton(onClick = vm::clearMod, enabled = !vm.busy) { Icon(Icons.Default.Close, stringResource(R.string.clear)) }
            },
        ) {
            Text(vm.modName ?: "", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Hint(Formatter.formatShortFileSize(ctx, vm.modBytes) + " · " + stringResource(R.string.mod_files, a.files))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (a.textures > 0) Stat(Icons.Default.Image, stringResource(R.string.mod_textures, a.textures))
                if (a.materials > 0) Stat(Icons.Default.Palette, stringResource(R.string.mod_materials, a.materials))
                if (a.meshes > 0) Stat(Icons.Default.ViewInAr, stringResource(R.string.mod_meshes, a.meshes))
                if (a.prefabs > 0) Stat(Icons.Default.Extension, stringResource(R.string.mod_prefabs, a.prefabs))
            }
            for (w in a.weapons) {
                val t = vm.typeOf(w)
                val m = t?.let { vm.weapons.model(it.name, w.id) }
                Text(
                    if (t != null && m != null) stringResource(R.string.mod_weapon, typeLabel(t), w.id, m.labels.firstOrNull() ?: "?")
                    else stringResource(R.string.mod_weapon_unknown, w.toString()),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            if (a.switchAlready) Note(stringResource(R.string.mod_switch))
            if (a.armor) Note(stringResource(R.string.mod_armor))
        }
    }
}

@Composable
private fun RadioLine(selected: Boolean, enabled: Boolean = true, onClick: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
            .selectable(selected, enabled = enabled, role = Role.RadioButton, onClick = onClick).padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected, onClick = null, enabled = enabled, modifier = Modifier.padding(horizontal = 8.dp))
        Column(Modifier.weight(1f), content = content)
    }
}

@Composable
private fun VariantsCard(vm: AppViewModel, a: Porter.Analysis) {
    Section(stringResource(R.string.variants_title), Icons.Default.Layers) {
        Column(Modifier.selectableGroup()) {
            a.variants.forEachIndexed { i, v ->
                val value = if (i == 0) "" else v.label
                RadioLine(vm.variant == value, !vm.busy, onClick = { vm.variant = value; vm.resetResult() }) {
                    Text(if (i == 0) stringResource(R.string.variants_main) else stringResource(R.string.variants_with, v.label.ifEmpty { stringResource(R.string.variants_root) }))
                    Hint(stringResource(R.string.variants_count, v.files))
                }
            }
        }
    }
}

@Composable
private fun LayerCard(vm: AppViewModel, a: Porter.Analysis, pick: () -> Unit) {
    val src = vm.source
    val t = vm.typeOf(src)
    Section(stringResource(R.string.layer_title), Icons.Default.SwapHoriz) {
        if (a.weapons.size > 1) {
            Text(stringResource(R.string.layer_source), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            Hint(stringResource(R.string.layer_source_help))
            Column(Modifier.selectableGroup()) {
                for (w in a.weapons) RadioLine(src == w, !vm.busy, onClick = {
                    vm.source = w
                    // a target of another type may not fit the new source
                    if (vm.target?.let { it.type != vm.typeOf(w)?.name && !Porter.crossSupported(w.type, it.type) } == true) vm.target = null
                    vm.resetResult()
                }) { Text(w.toString(), fontFamily = FontFamily.Monospace) }
            }
            HorizontalDivider()
        }
        if (src != null && t != null) Hint(stringResource(R.string.layer_replaces, src.id, typeLabel(t)))
        else Hint(stringResource(R.string.layer_help))
        val tgt = vm.target
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (tgt == null) {
                Text(stringResource(R.string.layer_none), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            } else {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.layer_selected, vm.weapons.type(tgt.type)?.let { typeLabel(it) } ?: tgt.type, tgt.number), style = MaterialTheme.typography.titleSmall)
                    Hint(tgt.labels.joinToString(" / "), Modifier)
                }
                IconButton(onClick = { vm.target = null; vm.resetResult() }, enabled = !vm.busy) { Icon(Icons.Default.Close, stringResource(R.string.clear)) }
            }
            FilledTonalButton(onClick = pick, enabled = !vm.busy && src != null && t != null) {
                Icon(Icons.Default.Search, null, Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(stringResource(if (tgt == null) R.string.layer_pick else R.string.change))
            }
        }
        if (tgt != null && vm.isCross(tgt)) Note(stringResource(R.string.layer_cross), Icons.Default.Science, warn = true)
        if (tgt != null && tgt.doubtful()) Note(stringResource(R.string.layer_doubtful), Icons.Default.Warning, warn = true)
    }
}

@Composable
private fun PrefabCard(vm: AppViewModel, a: Porter.Analysis) {
    Section(
        stringResource(R.string.prefab_title), Icons.Default.Extension,
        action = { Switch(vm.dropPrefab, onCheckedChange = { vm.dropPrefab = it; vm.resetResult() }, enabled = !vm.busy) },
    ) {
        Hint(stringResource(R.string.prefab_help))
        if (a.customModels > 0) Note(stringResource(R.string.mod_custom, a.customModels), warn = !vm.dropPrefab)
    }
}

@Composable
private fun OutputCard(vm: AppViewModel) {
    Section(stringResource(R.string.output_title), Icons.Default.Inventory2) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.output_patch), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
            FilledTonalIconButton(onClick = { vm.patch = (vm.patch - 1).coerceAtLeast(0); vm.resetResult() }, enabled = !vm.busy && vm.patch > 0) {
                Icon(Icons.Default.Remove, null)
            }
            Text("%03d".format(vm.patch.coerceIn(0, 999)), Modifier.padding(horizontal = 12.dp), style = MaterialTheme.typography.titleLarge, fontFamily = FontFamily.Monospace)
            FilledTonalIconButton(onClick = { vm.patch = (vm.patch + 1).coerceAtMost(999); vm.resetResult() }, enabled = !vm.busy && vm.patch < 999) {
                Icon(Icons.Default.Add, null)
            }
        }
        Text(vm.outName, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.primary)
        Hint(stringResource(R.string.output_help))
    }
}

@Composable
private fun ConvertCard(vm: AppViewModel, onSave: () -> Unit, onShare: () -> Unit) {
    val ctx = LocalContext.current
    var details by rememberSaveable { mutableStateOf(false) }
    when (vm.phase) {
        AppViewModel.Phase.IDLE -> Button(onClick = vm::convert, Modifier.fillMaxWidth().height(56.dp)) {
            Icon(Icons.Default.AutoFixHigh, null)
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.convert), style = MaterialTheme.typography.titleMedium)
        }
        AppViewModel.Phase.RUNNING -> Section(stringResource(R.string.convert), Icons.Default.AutoFixHigh,
            action = { OutlinedButton(onClick = vm::stop) { Icon(Icons.Default.Stop, null); Text(stringResource(R.string.stop)) } }) {
            LinearProgressIndicator({ vm.progress }, Modifier.fillMaxWidth())
            Row {
                Hint(stringResource(R.string.converting), Modifier.weight(1f))
                Hint(vm.progressText)
            }
            vm.log.lastOrNull()?.let { Text(it.text(ctx), style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        }
        AppViewModel.Phase.DONE -> Card(
            Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer),
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Icon(Icons.Default.CheckCircle, null, tint = MaterialTheme.colorScheme.onTertiaryContainer)
                    val size = vm.result?.length() ?: 0L
                    Text(
                        stringResource(R.string.result_ok, vm.resultCount, Formatter.formatShortFileSize(ctx, size)),
                        style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onTertiaryContainer,
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = onSave, Modifier.weight(1f)) {
                        Icon(if (vm.saved) Icons.Default.Check else Icons.Default.Save, null)
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(if (vm.saved) R.string.result_saved else R.string.result_save))
                    }
                    OutlinedButton(onClick = onShare) {
                        Icon(Icons.Default.Share, null)
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.share))
                    }
                }
                if (vm.saved) Text(stringResource(R.string.result_saved_to), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onTertiaryContainer)
            }
        }
        AppViewModel.Phase.FAILED -> {
            Note(stringResource(R.string.result_failed) + ": " + (vm.error?.text(ctx) ?: ""), Icons.Default.ErrorOutline, warn = true)
            Button(onClick = vm::convert, Modifier.fillMaxWidth()) {
                Icon(Icons.Default.Refresh, null)
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.convert))
            }
        }
    }
    if (vm.log.isNotEmpty() && vm.phase != AppViewModel.Phase.RUNNING) {
        TextButton(onClick = { details = !details }) {
            Icon(if (details) Icons.Default.ExpandLess else Icons.Default.ExpandMore, null)
            Text(stringResource(R.string.details))
        }
        AnimatedVisibility(details) {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 360.dp).padding(12.dp)) {
                    items(vm.log) { Text(it.text(ctx), style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace) }
                }
            }
        }
    }
}

// ---------------------------------------------------------------- weapon picker

@Composable
private fun WeaponPicker(vm: AppViewModel, onDismiss: () -> Unit, onPick: (Weapons.Model) -> Unit) {
    val types = remember(vm.source) { vm.targetTypes() }
    if (types.isEmpty()) {
        LaunchedEffect(Unit) { onDismiss() }
        return
    }
    var tab by rememberSaveable { mutableIntStateOf(types.indexOfFirst { it.name == vm.target?.type }.coerceAtLeast(0)) }
    var query by rememberSaveable { mutableStateOf("") }
    val type = types[tab.coerceIn(types.indices)]
    val own = vm.typeOf(vm.source)
    val list = remember(type, query, vm.namesVersion) { vm.weapons.search(type.name, query.trim()).filter { !(type === own && it.number == vm.source?.id) } }
    val state = rememberLazyListState()
    LaunchedEffect(type, query) { state.scrollToItem(0) }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = { Text(stringResource(R.string.picker_title)) },
                    navigationIcon = { IconButton(onClick = onDismiss) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.close)) } },
                )
            },
        ) { pad ->
            Column(Modifier.fillMaxSize().padding(pad)) {
                if (types.size > 1) {
                    ScrollableTabRow(tab, edgePadding = 12.dp) {
                        types.forEachIndexed { i, t ->
                            Tab(tab == i, onClick = { tab = i }, text = {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(typeLabel(t))
                                    if (t !== own) {
                                        Spacer(Modifier.width(6.dp))
                                        Icon(Icons.Default.Science, stringResource(R.string.picker_cross_tag), Modifier.size(16.dp))
                                    }
                                }
                            })
                        }
                    }
                }
                OutlinedTextField(
                    query, { query = it }, Modifier.fillMaxWidth().padding(12.dp),
                    placeholder = { Text(stringResource(R.string.picker_search)) },
                    leadingIcon = { Icon(Icons.Default.Search, null) },
                    trailingIcon = { if (query.isNotEmpty()) IconButton(onClick = { query = "" }) { Icon(Icons.Default.Close, stringResource(R.string.clear)) } },
                    singleLine = true,
                )
                if (list.isEmpty()) {
                    Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) { Hint(stringResource(R.string.picker_empty)) }
                }
                LazyColumn(state = state, contentPadding = PaddingValues(bottom = 24.dp)) {
                    items(list, key = { it.type + it.number }) { m ->
                        ListItem(
                            modifier = Modifier.clickable { onPick(m) },
                            leadingContent = {
                                Text(m.number, style = MaterialTheme.typography.titleMedium, fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.primary)
                            },
                            headlineContent = { Text(m.labels.joinToString(" / "), maxLines = 2, overflow = TextOverflow.Ellipsis) },
                            supportingContent = {
                                Column {
                                    if (m.ids.isNotEmpty()) Text(m.ids.joinToString(" ") { "#$it" }, fontFamily = FontFamily.Monospace, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    if (m.doubtful()) Text(stringResource(R.string.picker_doubtful_tag), color = MaterialTheme.colorScheme.tertiary)
                                }
                            },
                            trailingContent = { if (vm.target == m) Icon(Icons.Default.Check, null, tint = MaterialTheme.colorScheme.primary) },
                        )
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------- settings

@Composable
private fun SettingsScreen(vm: AppViewModel, snack: SnackbarHostState, back: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val photo = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { u ->
        if (u != null) vm.setBackground(u) { m -> scope.launch { snack.showSnackbar(m.text(ctx)) } }
    }
    var lang by remember { mutableStateOf(UiLang.get(ctx)) }
    Scaffold(
        containerColor = Color.Transparent,
        snackbarHost = { SnackbarHost(snack) },
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.settings)) },
                navigationIcon = { IconButton(onClick = back) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.close)) } },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent),
            )
        },
    ) { pad ->
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                .padding(start = 16.dp, end = 16.dp, top = pad.calculateTopPadding() + 4.dp, bottom = pad.calculateBottomPadding() + 32.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Section(stringResource(R.string.settings_language), Icons.Default.Translate) {
                Column(Modifier.selectableGroup()) {
                    val all = listOf("" to stringResource(R.string.settings_language_system)) + UiLang.choices
                    for ((tag, name) in all) RadioLine(lang.equals(tag, ignoreCase = true), onClick = { lang = tag; UiLang.set(ctx, tag) }) { Text(name) }
                }
            }
            Section(stringResource(R.string.settings_theme), Icons.Default.Palette) {
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    val labels = listOf(R.string.settings_theme_system, R.string.settings_theme_light, R.string.settings_theme_dark)
                    labels.forEachIndexed { i, l ->
                        SegmentedButton(vm.theme == i, onClick = { vm.updateTheme(i) }, shape = SegmentedButtonDefaults.itemShape(i, labels.size)) {
                            Text(stringResource(l), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
                if (android.os.Build.VERSION.SDK_INT >= 31) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.settings_dynamic), Modifier.weight(1f))
                        Switch(vm.dynamic, onCheckedChange = vm::updateDynamic)
                    }
                }
            }
            Section(stringResource(R.string.settings_background), Icons.Default.Wallpaper) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalButton(onClick = { photo.launch(androidx.activity.result.PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }) {
                        Text(stringResource(R.string.settings_background_pick))
                    }
                    val has = remember(vm.backgroundVersion) { vm.prefs.background.exists() }
                    if (has) OutlinedButton(onClick = { vm.setBackground(null) {} }) { Text(stringResource(R.string.settings_background_remove)) }
                }
            }
            Section(
                stringResource(R.string.settings_texture_limit), Icons.Default.PhotoSizeSelectLarge,
                action = { Switch(vm.limit2k, onCheckedChange = { vm.updateLimit2k(it); vm.resetResult() }, enabled = !vm.busy) },
            ) {
                Hint(stringResource(R.string.settings_texture_limit_help))
            }
            Section(stringResource(R.string.settings_about), Icons.Default.Info) {
                Text(stringResource(R.string.about_version, BuildConfig.VERSION_NAME), style = MaterialTheme.typography.bodyMedium)
                Hint(stringResource(R.string.about_text))
            }
        }
    }
}
