package dev.natter.mobile

import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.foundation.border
import androidx.compose.animation.scaleOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.fadeIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CleaningServices
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogWindowProvider
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId

/** The menu, panel, popup and empty-screen pieces shared by Natter and NatterCode. */
private val PanelShape = RoundedCornerShape(18.dp)
private val ControlShape = RoundedCornerShape(14.dp)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun NatterPanel(
    title: String,
    onDismiss: () -> Unit,
    subtitle: String? = null,
    /** Set when this panel sits on top of Settings: shows a back arrow, and the cross closes both. */
    onCloseAll: (() -> Unit)? = null,
    action: @Composable () -> Unit = {},
    footer: (@Composable ColumnScope.() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    fun hideThen(done: () -> Unit) {
        scope.launch { sheetState.hide() }.invokeOnCompletion { done() }
    }
    NatterBottomSheet(onDismissRequest = onDismiss, containerColor = MaterialTheme.colorScheme.surface, sheetState = sheetState) {
        Column(Modifier.fillMaxWidth().imePadding()) {
            Row(
                Modifier.fillMaxWidth().padding(start = if (onCloseAll == null) 20.dp else 6.dp, end = 6.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (onCloseAll != null) {
                    IconButton(onClick = { hideThen(onDismiss) }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Column(Modifier.weight(1f)) {
                    Text(title, style = MaterialTheme.typography.titleLarge.copy(fontSize = 20.sp), fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (!subtitle.isNullOrBlank()) {
                        Text(subtitle, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
                action()
                IconButton(onClick = { hideThen(onCloseAll ?: onDismiss) }) {
                    Icon(Icons.Default.Close, contentDescription = "Close $title", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Column(
                Modifier.weight(1f, fill = false).fillMaxWidth().verticalScroll(rememberScrollState())
                    .padding(start = 16.dp, end = 16.dp, bottom = if (footer == null) 24.dp else 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                content = content,
            )
            if (footer != null) {
                Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 20.dp), content = footer)
            }
        }
    }
}

/** Rows sit one pixel-line apart, so the outline behind them shows through as the divider. */
@Composable
internal fun PanelGroup(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier.fillMaxWidth().clip(PanelShape).background(MaterialTheme.colorScheme.outline),
        verticalArrangement = Arrangement.spacedBy(1.dp),
        content = content,
    )
}

@Composable
internal fun PanelRow(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    destructive: Boolean = false,
    /** Null for a plain row, true or false for one choice in a list. */
    chosen: Boolean? = null,
    opensPanel: Boolean = false,
    fontFamily: FontFamily? = null,
    trailing: @Composable () -> Unit = {},
    onClick: (() -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    val fade = if (enabled) 1f else 0.38f
    Row(
        modifier.fillMaxWidth().background(colors.surfaceContainer)
            .then(if (onClick != null) Modifier.clickable(enabled = enabled, role = if (chosen != null) Role.RadioButton else Role.Button, onClick = onClick) else Modifier)
            .then(if (chosen != null) Modifier.semantics { selected = chosen } else Modifier)
            .heightIn(min = 54.dp).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, tint = (if (destructive) colors.error else colors.onSurfaceVariant).copy(alpha = fade), modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(14.dp))
        }
        Column(Modifier.weight(1f).padding(end = 8.dp)) {
            Text(
                title,
                color = (if (destructive) colors.error else colors.onSurface).copy(alpha = fade),
                style = MaterialTheme.typography.bodyMedium.let { if (fontFamily == null) it else it.copy(fontFamily = fontFamily) },
                fontWeight = FontWeight.Medium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(subtitle, color = colors.onSurfaceVariant.copy(alpha = fade), style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
        trailing()
        if (chosen == true) Icon(Icons.Default.Check, contentDescription = null, tint = colors.primary, modifier = Modifier.padding(start = 10.dp).size(20.dp))
        if (opensPanel) Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = colors.onSurfaceVariant, modifier = Modifier.padding(start = 6.dp).size(20.dp))
    }
}

@Composable
internal fun PanelSwitchRow(title: String, subtitle: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    PanelRow(
        title,
        Modifier.toggleable(value = checked, role = Role.Switch, onValueChange = onCheckedChange),
        subtitle = subtitle,
        trailing = {
            Spacer(Modifier.width(4.dp))
            Switch(checked = checked, onCheckedChange = null, colors = natterSwitchColors())
        },
    )
}

@Composable
internal fun PanelLabel(text: String) {
    Text(
        text,
        Modifier.padding(start = 4.dp, top = 6.dp),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        style = MaterialTheme.typography.labelLarge,
        fontWeight = FontWeight.SemiBold,
    )
}

@Composable
internal fun PanelNote(text: String, error: Boolean = false) {
    Text(
        text,
        Modifier.padding(horizontal = 4.dp),
        color = if (error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
        style = MaterialTheme.typography.bodySmall,
    )
}

/** A few short options share one bar; longer sets wrap onto more lines. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun <T> PanelChoices(options: List<Pair<T, String>>, selected: T, enabled: Boolean = true, onSelect: (T) -> Unit) {
    val colors = MaterialTheme.colorScheme
    @Composable
    fun Option(value: T, label: String, modifier: Modifier, chosenColor: Color, textColor: Color) {
        val chosen = value == selected
        Box(
            modifier.clip(RoundedCornerShape(11.dp)).background(if (chosen) chosenColor else Color.Transparent)
                .clickable(enabled = enabled, role = Role.RadioButton) { onSelect(value) }
                .semantics { this.selected = chosen }.height(44.dp).padding(horizontal = 6.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                label,
                color = (if (chosen) textColor else colors.onSurfaceVariant).copy(alpha = if (enabled) 1f else 0.38f),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = if (chosen) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
    if (options.size <= 4 && options.all { it.second.length <= 11 }) {
        Row(Modifier.fillMaxWidth().clip(ControlShape).background(colors.surfaceContainer).padding(4.dp)) {
            options.forEach { (value, label) -> Option(value, label, Modifier.weight(1f), colors.surfaceContainerHighest, colors.onSurface) }
        }
    } else {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            options.forEach { (value, label) ->
                Option(value, label, Modifier.clip(ControlShape).background(colors.surfaceContainer).widthIn(min = 56.dp), colors.onSurface, colors.surface)
            }
        }
    }
}

@Composable
internal fun PanelField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    placeholder: String = "",
    minLines: Int = 1,
    maxLines: Int = minLines,
    password: Boolean = false,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    onDone: (() -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    val style = MaterialTheme.typography.bodyMedium.copy(color = colors.onSurface)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        PanelLabel(label)
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            modifier = Modifier.fillMaxWidth().semantics { contentDescription = label },
            textStyle = style,
            singleLine = maxLines == 1,
            minLines = minLines,
            maxLines = maxLines,
            cursorBrush = SolidColor(colors.primary),
            visualTransformation = if (password) PasswordVisualTransformation() else VisualTransformation.None,
            keyboardOptions = keyboardOptions,
            keyboardActions = KeyboardActions(onDone = onDone?.let { done -> { done() } }),
            decorationBox = { field ->
                Box(Modifier.fillMaxWidth().clip(ControlShape).background(colors.surfaceContainer).padding(horizontal = 16.dp, vertical = 15.dp)) {
                    if (value.isEmpty()) Text(placeholder, color = colors.onSurfaceVariant, style = style.copy(color = colors.onSurfaceVariant))
                    field()
                }
            },
        )
    }
}

@Composable
internal fun PanelSearch(query: String, onQueryChange: (String) -> Unit, placeholder: String) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().height(46.dp).clip(ControlShape).background(colors.surfaceContainer).padding(start = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Default.Search, contentDescription = null, tint = colors.onSurfaceVariant, modifier = Modifier.size(19.dp))
        Spacer(Modifier.width(10.dp))
        BasicTextField(
            value = query,
            onValueChange = { onQueryChange(it.take(120)) },
            modifier = Modifier.weight(1f).semantics { contentDescription = placeholder },
            singleLine = true,
            textStyle = MaterialTheme.typography.bodyMedium.copy(color = colors.onSurface),
            cursorBrush = SolidColor(colors.primary),
            decorationBox = { field ->
                if (query.isEmpty()) Text(placeholder, color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                field()
            },
        )
        if (query.isNotEmpty()) {
            IconButton(onClick = { onQueryChange("") }) {
                Icon(Icons.Default.Close, contentDescription = "Clear search", tint = colors.onSurfaceVariant, modifier = Modifier.size(18.dp))
            }
        }
    }
}

internal enum class PanelButtonKind { MAIN, QUIET, DANGER }

@Composable
internal fun PanelButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier.fillMaxWidth(),
    kind: PanelButtonKind = PanelButtonKind.MAIN,
    enabled: Boolean = true,
    loading: Boolean = false,
    icon: ImageVector? = null,
) {
    val colors = MaterialTheme.colorScheme
    val (container, ink) = when (kind) {
        PanelButtonKind.MAIN -> colors.onSurface to colors.surface
        PanelButtonKind.QUIET -> colors.surfaceContainerHighest to colors.onSurface
        PanelButtonKind.DANGER -> Color(0xFFD01824) to Color.White
    }
    val on = enabled && !loading
    Row(
        modifier.heightIn(min = 50.dp).clip(RoundedCornerShape(16.dp))
            .background(if (on) container else colors.surfaceContainerHighest)
            .clickable(enabled = on, role = Role.Button, onClick = onClick).padding(horizontal = 14.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val content = if (on) ink else colors.onSurfaceVariant
        if (loading) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = content)
        else if (icon != null) Icon(icon, contentDescription = null, tint = content, modifier = Modifier.size(20.dp))
        if (loading || icon != null) Spacer(Modifier.width(8.dp))
        Text(text, color = content, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
    }
}

@Composable
internal fun PanelButtonPair(first: @Composable (Modifier) -> Unit, second: @Composable (Modifier) -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        first(Modifier.weight(1f))
        second(Modifier.weight(1f))
    }
}

@Composable
internal fun NatterDialog(
    title: String,
    onDismiss: () -> Unit,
    confirmLabel: String,
    onConfirm: () -> Unit,
    message: String? = null,
    confirmEnabled: Boolean = true,
    destructive: Boolean = false,
    dismissLabel: String = "Cancel",
    onDismissButton: () -> Unit = onDismiss,
    content: (@Composable ColumnScope.() -> Unit)? = null,
) {
    Dialog(onDismissRequest = onDismiss) {
        val view = androidx.compose.ui.platform.LocalView.current
        LaunchedEffect(view) { (view.parent as? DialogWindowProvider)?.window?.requestHighestRefreshRate() }
        Surface(shape = RoundedCornerShape(26.dp), color = MaterialTheme.colorScheme.surface, contentColor = MaterialTheme.colorScheme.onSurface) {
            Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Text(title, style = MaterialTheme.typography.titleLarge.copy(fontSize = 20.sp), fontWeight = FontWeight.SemiBold)
                Column(
                    Modifier.weight(1f, fill = false).fillMaxWidth().verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    if (message != null) Text(message, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                    content?.invoke(this)
                }
                PanelButtonPair(
                    { PanelButton(dismissLabel, onDismissButton, it, PanelButtonKind.QUIET) },
                    { PanelButton(confirmLabel, onConfirm, it, if (destructive) PanelButtonKind.DANGER else PanelButtonKind.MAIN, confirmEnabled) },
                )
            }
        }
    }
}

@Composable
internal fun RenameDialog(title: String, current: String, onSave: (String) -> Unit, onDismiss: () -> Unit) {
    var draft by rememberSaveable(current) { mutableStateOf(current) }
    NatterDialog(title, onDismiss, "Save", { onSave(draft) }, confirmEnabled = draft.isNotBlank()) {
        PanelField(draft, { draft = it }, "Name")
    }
}

internal data class HistoryEntry(val id: String, val title: String, val searchText: String, val updatedAt: Long)

internal fun historyGroups(entries: List<HistoryEntry>, now: Long, zone: ZoneId = ZoneId.systemDefault()): List<Pair<String, List<HistoryEntry>>> {
    fun day(time: Long) = Instant.ofEpochMilli(time).atZone(zone).toLocalDate()
    val today = day(now)
    return entries.sortedByDescending { it.updatedAt }.groupBy {
        val date = day(it.updatedAt)
        when {
            !date.isBefore(today) -> "Today"
            date == today.minusDays(1) -> "Yesterday"
            date.isAfter(today.minusDays(7)) -> "Last 7 days"
            else -> "Earlier"
        }
    }.toList()
}

@Composable
internal fun NatterDrawer(
    isCode: Boolean,
    entries: List<HistoryEntry>,
    selectedId: String?,
    onSwitchApp: () -> Unit,
    onClose: () -> Unit,
    newLabel: String,
    onNew: () -> Unit,
    sideIcon: ImageVector,
    sideLabel: String,
    onSide: () -> Unit,
    onOpen: (String) -> Unit,
    statusIcon: ImageVector,
    statusTitle: String,
    statusText: String,
    statusOn: Boolean,
    onStatus: () -> Unit,
    onSettings: () -> Unit,
    onCleanup: (() -> Unit)? = null,
    onProjects: (() -> Unit)? = null,
    entryMenu: (@Composable ColumnScope.(HistoryEntry, () -> Unit) -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    val noun = if (isCode) "sessions" else "chats"
    var query by rememberSaveable { mutableStateOf("") }
    val groups = remember(entries, query) {
        historyGroups(entries.filter { it.searchText.contains(query.trim(), ignoreCase = true) }, System.currentTimeMillis())
    }
    ModalDrawerSheet(
        modifier = Modifier.widthIn(max = 326.dp),
        drawerContainerColor = colors.surface,
        drawerContentColor = colors.onSurface,
        drawerTonalElevation = 0.dp,
    ) {
        Column(Modifier.fillMaxSize().padding(start = 14.dp, end = 14.dp, top = 10.dp, bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(Modifier.fillMaxWidth().padding(start = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                NatterMark(30.dp)
                Spacer(Modifier.width(10.dp))
                Text("NatterLM", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge.copy(fontSize = 20.sp), fontWeight = FontWeight.SemiBold)
                IconButton(onClick = onClose) { Icon(Icons.Default.Close, contentDescription = "Close menu", tint = colors.onSurfaceVariant) }
            }
            PanelChoices(listOf(false to "Chat", true to "Code"), isCode) { if (it != isCode) onSwitchApp() }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PanelButton(newLabel, onNew, Modifier.weight(1f), icon = Icons.Default.Add)
                Box(
                    Modifier.size(50.dp).clip(RoundedCornerShape(16.dp)).background(colors.surfaceContainerHighest).clickable(role = Role.Button, onClick = onSide),
                    contentAlignment = Alignment.Center,
                ) { Icon(sideIcon, contentDescription = sideLabel, modifier = Modifier.size(20.dp)) }
            }
            if (onProjects != null) PanelGroup { PanelRow("Projects", icon = Icons.Outlined.Folder, opensPanel = true, onClick = onProjects) }
            PanelSearch(query, { query = it }, "Search $noun")
            if (groups.isEmpty()) {
                Text(
                    if (query.isBlank()) "Your $noun will appear here." else "Nothing matches. Try another word.",
                    Modifier.weight(1f).padding(horizontal = 12.dp, vertical = 8.dp),
                    color = colors.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall,
                )
            } else {
                LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
                    groups.forEachIndexed { index, (name, rows) ->
                        item(key = "group-$name") {
                            Row(Modifier.fillMaxWidth().padding(start = 12.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    name,
                                    Modifier.weight(1f).padding(top = 8.dp, bottom = 6.dp),
                                    color = colors.onSurfaceVariant,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                if (index == 0 && onCleanup != null && query.isBlank()) IconButton(onClick = onCleanup, modifier = Modifier.size(40.dp)) {
                                    Icon(Icons.Outlined.CleaningServices, contentDescription = "Clean up chats", tint = colors.onSurfaceVariant, modifier = Modifier.size(18.dp))
                                }
                            }
                        }
                        items(rows, key = { it.id }) { entry -> HistoryRow(entry, entry.id == selectedId, { onOpen(entry.id) }, entryMenu) }
                    }
                }
            }
            HorizontalDivider(color = colors.outline)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Row(
                    Modifier.weight(1f).clip(ControlShape).clickable(role = Role.Button, onClick = onStatus).padding(horizontal = 10.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(statusIcon, contentDescription = null, tint = colors.onSurfaceVariant, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(14.dp))
                    Column {
                        Text(statusTitle, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            StatusDot(statusOn)
                            Spacer(Modifier.width(7.dp))
                            Text(statusText, color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
                IconButton(onClick = onSettings) { Icon(Icons.Default.Settings, contentDescription = "Settings", tint = colors.onSurfaceVariant) }
            }
        }
    }
}

@Composable
private fun HistoryRow(
    entry: HistoryEntry,
    selected: Boolean,
    onOpen: () -> Unit,
    menu: (@Composable ColumnScope.(HistoryEntry, () -> Unit) -> Unit)?,
) {
    val colors = MaterialTheme.colorScheme
    var menuOpen by remember(entry.id) { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().heightIn(min = 46.dp).clip(ControlShape).background(if (selected) colors.surfaceContainer else Color.Transparent)
            .clickable(onClick = onOpen).semantics { this.selected = selected }.padding(start = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            entry.title,
            Modifier.weight(1f).padding(end = if (menu == null) 12.dp else 0.dp),
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (menu != null) Box {
            IconButton(onClick = { menuOpen = true }, modifier = Modifier.size(44.dp)) {
                Icon(Icons.Default.MoreVert, contentDescription = "Options for ${entry.title}", tint = colors.onSurfaceVariant, modifier = Modifier.size(18.dp))
            }
            NatterMenu(menuOpen, { menuOpen = false }) { menu(entry) { menuOpen = false } }
        }
    }
}

@Composable
internal fun StatusDot(on: Boolean, size: Dp = 7.dp) {
    Box(Modifier.size(size).background(if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant, CircleShape))
}

@Composable
internal fun TopCircleButton(icon: ImageVector, label: String, onClick: () -> Unit) {
    Box(
        Modifier.size(44.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceVariant).clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, contentDescription = label, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(21.dp)) }
}

/** Appears in the corner above the message box when the newest message is out of view. */
@Composable
internal fun JumpToLatestButton(visible: Boolean, assistantWorking: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    AnimatedVisibility(visible, modifier, enter = fadeIn(tween(180)) + scaleIn(tween(220), 0.7f), exit = fadeOut(tween(160)) + scaleOut(tween(180), 0.7f)) {
        // The circle is small, the area that can be tapped is not.
        Box(
            Modifier.size(56.dp).clickable(interactionSource = null, indication = null, role = Role.Button, onClick = onClick)
                .semantics { contentDescription = if (assistantWorking) "Assistant is replying. Jump to latest" else "Jump to latest" },
            contentAlignment = Alignment.Center,
        ) {
            Box(
                Modifier.size(34.dp).clip(CircleShape).background(colors.surfaceVariant).border(1.dp, colors.onSurface.copy(alpha = 0.14f), CircleShape),
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Default.ArrowDownward, contentDescription = null, tint = if (assistantWorking) colors.primary else colors.onSurface, modifier = Modifier.size(17.dp)) }
        }
    }
}

/** The logo without its tile, so it sits on light and dark backgrounds. */
@Composable
internal fun NatterMark(size: Dp, modifier: Modifier = Modifier) {
    val ink = MaterialTheme.colorScheme.onBackground
    val stroke = remember {
        Path().apply {
            moveTo(130f, 396f); cubicTo(162f, 386f, 176f, 362f, 176f, 326f); lineTo(176f, 176f); lineTo(336f, 332f); lineTo(336f, 262f)
        }
    }
    Canvas(modifier.size(size)) {
        val unit = this.size.width / 310f
        withTransform({
            scale(unit, unit, androidx.compose.ui.geometry.Offset.Zero)
            translate(-90f, -120f)
        }) {
            drawPath(stroke, ink, style = Stroke(44f, cap = StrokeCap.Round, join = StrokeJoin.Round))
            drawCircle(Color(0xFF1B9BF2), 31f, androidx.compose.ui.geometry.Offset(336f, 176f))
        }
    }
}

/** The centred logo, title and line of text on an empty, loading or stopped screen. */
@Composable
internal fun NatterHero(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    mark: @Composable () -> Unit = { NatterMark(84.dp) },
    extra: @Composable ColumnScope.() -> Unit = {},
) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        mark()
        Spacer(Modifier.height(4.dp))
        Text(title, color = MaterialTheme.colorScheme.onBackground, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
        if (subtitle != null) {
            Text(subtitle, Modifier.widthIn(max = 280.dp), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
        }
        extra()
    }
}

internal data class Starter(val label: String, val prompt: String, val icon: ImageVector)

@Composable
internal fun StarterList(starters: List<Starter>, onPick: (String) -> Unit, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp)) {
        starters.forEachIndexed { index, starter ->
            if (index > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outline)
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button) { onPick(starter.prompt) }.padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(starter.icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(19.dp))
                Spacer(Modifier.width(14.dp))
                Text(starter.label, color = MaterialTheme.colorScheme.onBackground, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

/** An empty chat: the hero fills the space, and the starters give way when the keyboard needs the room. */
@Composable
internal fun EmptyChat(starters: List<Starter>, onPick: (String) -> Unit, modifier: Modifier = Modifier, hero: @Composable () -> Unit) {
    androidx.compose.foundation.layout.BoxWithConstraints(modifier.fillMaxWidth()) {
        val roomForStarters = maxHeight > 420.dp
        Column(Modifier.fillMaxSize().padding(top = 56.dp)) {
            Box(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 28.dp), contentAlignment = Alignment.Center) { hero() }
            if (roomForStarters && starters.isNotEmpty()) StarterList(starters, onPick)
        }
    }
}

/** The message box text. Text set from outside, such as a starter, leaves the cursor at its end so the user can carry on typing. */
@Composable
internal fun ComposerField(value: String, onValueChange: (String) -> Unit, label: String, hint: String, focus: FocusRequester, enabled: Boolean = true, compact: Boolean = false) {
    val colors = MaterialTheme.colorScheme
    var typed by remember { mutableStateOf(TextFieldValue()) }
    BasicTextField(
        value = if (typed.text == value) typed else TextFieldValue(value, TextRange(value.length)),
        onValueChange = {
            typed = it
            if (it.text != value) onValueChange(it.text)
        },
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = if (compact) 5.dp else 8.dp)
            .heightIn(min = 30.dp)
            .focusRequester(focus)
            .semantics { contentDescription = label },
        enabled = enabled,
        textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.onSurface),
        cursorBrush = SolidColor(colors.primary),
        maxLines = 5,
        decorationBox = { field ->
            Box(contentAlignment = Alignment.CenterStart) {
                if (value.isEmpty()) Text(hint, color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                field()
            }
        },
    )
}
