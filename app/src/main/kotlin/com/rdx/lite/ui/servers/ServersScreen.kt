// Ported from RDX VPN (shared/.../ui/servers/ServersScreen.kt, AutoSelectUi.kt,
// components/Sections.kt, PsiphonCountryField.kt countryName, navigation/NavBar.kt):
// the location view (collapsible country groups with flags and best ping), the compact
// server card, the auto-select card, the Clover ping and add buttons, and the pill nav bar.
// Removed for Lite: subscriptions sheet, grid/two columns, search, reorder, QR/share,
// edit, chains, Psiphon, Foxy section rendering, bento, personalization options.
// Original: ZedSecure, Copyright (C) 2026 CluvexStudio, AGPL-3.0 (see LICENSE, COPYRIGHT).
package com.rdx.lite.ui.servers

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rdx.lite.R
import com.rdx.lite.data.LayoutEntry
import com.rdx.lite.data.LayoutPlanner
import com.rdx.lite.data.ProfileCountry
import com.rdx.lite.data.RdxNames
import com.rdx.lite.data.RemoteLayout
import com.rdx.lite.data.VpnProfile
import com.rdx.lite.ui.components.FlagBadge
import com.rdx.lite.ui.components.ProtocolGlyph
import com.rdx.lite.ui.components.ProtocolMarks
import com.rdx.lite.ui.home.ltrIsolate
import com.rdx.lite.ui.theme.ZedLime
import com.rdx.lite.ui.theme.pingColor
import com.rdx.lite.ui.theme.readableOn
import java.util.Locale

/** Everything the servers page shows. Built by MainActivity from its lists and Sub.DELAYS. */
class ServersUi(
    val mine: List<VpnProfile>,
    val rdx: List<VpnProfile>,
    val layout: RemoteLayout,
    /** Link of the selected config, or [AUTO_ID]. */
    val activeId: String,
    val autoLine: String,
    /** Auto mode is connected right now. */
    val autoLive: Boolean,
    val loaded: Boolean,
    val refreshing: Boolean,
    val testing: Boolean,
    /** Links of personal configs that came from a personal subscription (delete removes the whole subscription). */
    val fromSub: Set<String>,
) {
    val total: Int get() = mine.size + rdx.size

    companion object {
        const val AUTO_ID = "auto"
        const val AUTO_TITLE = "بهترین سرور (خودکار)"
    }
}

class ServersActions(
    val onSelect: (String) -> Unit,
    val onRefresh: () -> Unit,
    val onPing: () -> Unit,
    val onStopPing: () -> Unit,
    val onAdd: () -> Unit,
    val onRename: (VpnProfile) -> Unit,
    val onCopy: (VpnProfile) -> Unit,
    val onDelete: (VpnProfile) -> Unit,
)

@Composable
fun ServersScreen(
    ui: ServersUi,
    actions: ServersActions,
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier,
) {
    var expandedGroups by rememberSaveable { mutableStateOf(listOf<String>()) }
    var collapsedGroups by rememberSaveable { mutableStateOf(listOf<String>()) }

    Box(modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)) {
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = contentPadding.calculateTopPadding(),
                bottom = contentPadding.calculateBottomPadding() + 88.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            item(key = "header") {
                Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) {
                        PageHeader(
                            title = stringResource(R.string.nav_servers),
                            subtitle = if (ui.total == 0) null else stringResource(R.string.servers_count, ui.total),
                            singleLine = true,
                            modifier = Modifier.padding(start = 0.dp),
                        )
                    }
                    if (ui.refreshing) {
                        Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                        }
                    } else {
                        IconButton(onClick = actions.onRefresh) {
                            Icon(painterResource(R.drawable.ic_sync), contentDescription = stringResource(R.string.subs_update))
                        }
                    }
                }
                Spacer(Modifier.height(6.dp))
            }
            item(key = "auto-select") {
                AutoSelectCard(
                    title = ServersUi.AUTO_TITLE,
                    line = ui.autoLine,
                    active = ui.activeId == ServersUi.AUTO_ID,
                    live = ui.autoLive,
                    onSelect = { actions.onSelect(ServersUi.AUTO_ID) },
                )
            }

            item(key = "sec-mine") { LayoutSectionHeader("کانفیگ‌های من", ui.mine.size) }
            if (ui.mine.isEmpty()) {
                item(key = "mine-empty") {
                    HintText(if (ui.loaded) "هنوز کانفیگی نداری. با دکمه + لینک یا اشتراک خودت را بگذار" else "در حال بارگذاری")
                }
            } else {
                items(ui.mine, key = { "m:" + it.id }) { p ->
                    ServerCard(
                        profile = p,
                        active = p.id == ui.activeId,
                        onClick = { actions.onSelect(p.id) },
                        menu = PersonalMenu(fromSub = p.id in ui.fromSub, actions = actions),
                    )
                }
            }

            item(key = "sec-rdx") { LayoutSectionHeader("سرورهای RDX", ui.rdx.size) }
            if (ui.rdx.isEmpty()) {
                item(key = "rdx-empty") {
                    HintText(if (ui.refreshing || !ui.loaded) "در حال دریافت" else "سروری نیامد؛ به‌روزرسانی را بزن")
                }
            } else {
                locationEntries(
                    ui = ui,
                    expanded = expandedGroups,
                    collapsed = collapsedGroups,
                    onToggle = { key, open ->
                        if (open) {
                            expandedGroups = expandedGroups - key
                            collapsedGroups = collapsedGroups + key
                        } else {
                            expandedGroups = expandedGroups + key
                            collapsedGroups = collapsedGroups - key
                        }
                    },
                    onSelect = actions.onSelect,
                )
            }
        }

        // Add button (bottom end), as in RDX VPN.
        Surface(
            shape = MaterialShapes.Clover4Leaf.toShape(),
            color = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
            shadowElevation = 6.dp,
            onClick = actions.onAdd,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 20.dp, bottom = contentPadding.calculateBottomPadding() + 14.dp)
                .size(56.dp),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(painterResource(R.drawable.ic_add), stringResource(R.string.servers_add))
            }
        }

        // Ping button on the opposite edge (right in RTL), within thumb reach.
        Surface(
            shape = MaterialShapes.Clover4Leaf.toShape(),
            color = MaterialTheme.colorScheme.secondaryContainer,
            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
            shadowElevation = 6.dp,
            onClick = { if (ui.testing) actions.onStopPing() else actions.onPing() },
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(start = 20.dp, bottom = contentPadding.calculateBottomPadding() + 14.dp)
                .size(56.dp),
        ) {
            Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
                Icon(
                    painterResource(if (ui.testing) R.drawable.ic_close else R.drawable.ic_speed),
                    contentDescription = stringResource(if (ui.testing) R.string.ping_stop else R.string.ping_test),
                )
            }
        }
    }
}

private fun LazyListScope.locationEntries(
    ui: ServersUi,
    expanded: List<String>,
    collapsed: List<String>,
    onToggle: (String, Boolean) -> Unit,
    onSelect: (String) -> Unit,
) {
    val layout = ui.layout
    LayoutPlanner.plan(ui.rdx, layout).forEach { entry ->
        when (entry) {
            is LayoutEntry.Single -> item(key = "r:" + entry.profile.id) {
                ServerCard(
                    profile = entry.profile,
                    active = entry.profile.id == ui.activeId,
                    onClick = { onSelect(entry.profile.id) },
                    displayName = singleName(entry.profile, layout),
                )
            }
            is LayoutEntry.Section -> {
                item(key = "sec-" + entry.key) { LayoutSectionHeader(entry.title, entry.members.size) }
                items(entry.members, key = { "r:" + it.id }) { p ->
                    ServerCard(
                        profile = p,
                        active = p.id == ui.activeId,
                        onClick = { onSelect(p.id) },
                        displayName = LayoutPlanner.displayName(p.name, layout),
                    )
                }
            }
            is LayoutEntry.Group -> {
                val g = entry
                val containsActive = g.members.any { it.id == ui.activeId }
                val isOpen = g.key in expanded || (
                    g.key !in collapsed && (
                        g.key in layout.expanded ||
                            (containsActive && g.key !in layout.collapsed)
                        )
                    )
                item(key = "loc-" + g.key) {
                    LocationGroupHeader(
                        group = g,
                        expanded = isOpen,
                        containsActive = containsActive,
                        showPing = true,
                        onToggle = { onToggle(g.key, isOpen) },
                    )
                }
                if (isOpen) {
                    items(g.members, key = { "r:" + it.id }) { p ->
                        Box(Modifier.padding(start = 10.dp)) {
                            ServerCard(
                                profile = p,
                                active = p.id == ui.activeId,
                                onClick = { onSelect(p.id) },
                                displayName = RdxNames.protocolPart(LayoutPlanner.displayName(p.name, layout)),
                                showFlag = false,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HintText(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 4.dp, vertical = 6.dp),
    )
}

/** The ⋮ menu of a personal config (RDX VPN ServerMenuItems, cut to what Lite does). */
class PersonalMenu(val fromSub: Boolean, val actions: ServersActions)

@Composable
private fun ServerCard(
    profile: VpnProfile,
    active: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    menu: PersonalMenu? = null,
    /** Inside a location group only the protocol part of the name is shown. */
    displayName: String = profile.name,
    showFlag: Boolean = true,
) {
    var menuOpen by remember { mutableStateOf(false) }
    val container = if (active) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh
    val onContainer = MaterialTheme.colorScheme.onSurface
    val vPad = 6.dp
    Surface(
        shape = RoundedCornerShape(22.dp),
        color = container,
        contentColor = onContainer,
        modifier = modifier
            .fillMaxWidth()
            .alpha(if (profile.disabled) 0.45f else 1f)
            .clip(RoundedCornerShape(22.dp))
            .combinedClickable(
                onClick = onClick,
                onLongClick = if (menu != null) ({ menuOpen = true }) else null,
            ),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 52.dp)
                .padding(start = 14.dp, end = if (menu != null) 4.dp else 14.dp, top = vPad, bottom = vPad),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    ProtocolGlyph(
                        mark = ProtocolMarks.of(profile),
                        color = if (active) onContainer else onContainer.copy(alpha = 0.78f),
                        size = 16.dp,
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = displayName,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = onContainer,
                        maxLines = 2, // long single rows ("آمریکا ⟫ Shadowsocks") wrap instead of "Shado…"
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (RdxNames.isGaming(profile.name)) {
                        Spacer(Modifier.width(6.dp))
                        GamingTag()
                    }
                    ProfileCountry.of(profile)?.takeIf { showFlag }?.let { code ->
                        Spacer(Modifier.width(6.dp))
                        FlagBadge(countryCode = code, size = 18.dp)
                    }
                }
                val subtle = onContainer.copy(alpha = 0.72f)
                Text(
                    text = buildString {
                        append(profile.transportLabel)
                        if (profile.address.isNotBlank() && profile.address != "-") {
                            append("  •  ")
                            append(ltrIsolate(profile.address + if (profile.port > 0) ":${profile.port}" else ""))
                        }
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = subtle,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            profile.lastPingMs?.let { ping ->
                Spacer(Modifier.width(6.dp))
                Text(
                    text = if (ping == 0) "…" else ltrIsolate(pingLabel(ping, profile.pingApprox)),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = if (ping == 0) MaterialTheme.colorScheme.onSurfaceVariant else pingColor(ping, container),
                    maxLines = 1,
                )
                Spacer(Modifier.width(4.dp))
            }
            if (active) {
                Icon(
                    painterResource(R.drawable.ic_check_circle),
                    contentDescription = stringResource(R.string.config_active),
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp),
                )
            }
            if (menu != null) {
                Box {
                    IconButton(onClick = { menuOpen = true }) {
                        Icon(painterResource(R.drawable.ic_more_vert), contentDescription = stringResource(R.string.servers_actions))
                    }
                    DropdownMenu(
                        expanded = menuOpen,
                        onDismissRequest = { menuOpen = false },
                        shape = MaterialTheme.shapes.largeIncreased,
                    ) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.servers_rename)) },
                            onClick = { menuOpen = false; menu.actions.onRename(profile) },
                        )
                        DropdownMenuItem(
                            text = { Text("کپی لینک") },
                            onClick = { menuOpen = false; menu.actions.onCopy(profile) },
                        )
                        DropdownMenuItem(
                            text = {
                                Text(
                                    if (menu.fromSub) "حذف کل این اشتراک" else stringResource(R.string.action_delete),
                                    color = MaterialTheme.colorScheme.error,
                                )
                            },
                            onClick = { menuOpen = false; menu.actions.onDelete(profile) },
                        )
                    }
                }
            }
        }
    }
}

/** "~" marks an estimated ping; a dead host shows a dash instead of -1. */
internal fun pingLabel(ping: Int, approx: Boolean): String = when {
    ping <= 0 -> "\u2014"
    approx -> "~$ping ms"
    else -> "$ping ms"
}

/** Small lime tag for the gaming WireGuard. */
@Composable
internal fun GamingTag() {
    Box(
        Modifier.height(18.dp).clip(RoundedCornerShape(9.dp)).background(RdxLime).padding(horizontal = 7.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            "گیمینگ",
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp, fontWeight = FontWeight.SemiBold),
            color = RdxOnLime,
            maxLines = 1,
        )
    }
}

internal val RdxLime = Color(0xFFC7F24E)
internal val RdxOnLime = Color(0xFF16190C)

/** Title row of an always-open section. */
@Composable
internal fun LayoutSectionHeader(title: String, count: Int) {
    Row(
        Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, top = 14.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(width = 3.dp, height = 16.dp).clip(RoundedCornerShape(2.dp)).background(MaterialTheme.colorScheme.primary))
        Spacer(Modifier.width(8.dp))
        Text(
            title,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
        Spacer(Modifier.width(8.dp))
        Text(
            "$count",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
        )
    }
}

/** One collapsible country row of the location view. */
@Composable
internal fun LocationGroupHeader(
    group: LayoutEntry.Group,
    expanded: Boolean,
    containsActive: Boolean,
    showPing: Boolean,
    onToggle: () -> Unit,
) {
    val rotation by animateFloatAsState(if (expanded) 180f else 0f, label = "chevron")
    val title = group.title?.takeIf { it.isNotBlank() }
        ?: group.code?.let { countryName(it) + (group.suffix?.let { n -> " $n" } ?: "") }
        ?: "سایر"
    val container = if (containsActive) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainer
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = container,
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).clickable(onClick = onToggle),
    ) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (group.code != null) {
                FlagBadge(countryCode = group.code, size = 26.dp)
                Spacer(Modifier.width(12.dp))
            }
            Column(Modifier.weight(1f)) {
                Text(
                    title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    "${group.members.size} کانفیگ",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
            }
            val best = group.bestPing
            if (showPing && best != null) {
                Text(
                    ltrIsolate(pingLabel(best, group.anyApproxBest)),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = pingColor(best, container),
                    maxLines = 1,
                )
                Spacer(Modifier.width(6.dp))
            }
            Icon(
                painterResource(R.drawable.ic_keyboard_arrow_down),
                contentDescription = if (expanded) "بستن" else "باز کردن",
                modifier = Modifier.size(24.dp).graphicsLayer { rotationZ = rotation },
            )
        }
    }
}

/** Country name in Persian ("سوئد"), the code itself when Android has no name for it. */
/** A lone RDX server row: "<country> ⟫ <protocol>" in Persian instead of the long "❖ RDX ❖ …" label (display only). */
internal fun singleName(p: VpnProfile, layout: com.rdx.lite.data.RemoteLayout): String {
    val shown = LayoutPlanner.displayName(p.name, layout)
    if (shown != p.name || !p.name.contains("RDX")) return shown
    val code = LayoutPlanner.groupCountry(p) ?: return shown
    val num = LayoutPlanner.serverSuffix(p.name)?.let { " $it" }.orEmpty()
    return countryName(code) + num + " \u27EB " + RdxNames.protocolPart(p.name)
}

internal fun countryName(code: String): String {
    val name = runCatching { Locale("", code).getDisplayCountry(Locale("fa")) }.getOrNull().orEmpty()
    return name.ifBlank { code }
}

@Composable
fun PageHeader(
    title: String,
    subtitle: String? = null,
    modifier: Modifier = Modifier,
    singleLine: Boolean = false,
) {
    Column(modifier.fillMaxWidth().padding(horizontal = 6.dp)) {
        BoxWithConstraints {
            val room = maxWidth
            Text(
                text = title,
                style = when {
                    !singleLine -> MaterialTheme.typography.displaySmall
                    room < 210.dp -> MaterialTheme.typography.headlineSmall
                    room < 280.dp -> MaterialTheme.typography.headlineMedium
                    else -> MaterialTheme.typography.displaySmall
                },
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = if (singleLine) 1 else Int.MAX_VALUE,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (subtitle != null) {
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
fun AutoSelectCard(
    title: String,
    line: String,
    active: Boolean,
    live: Boolean,
    onSelect: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val container = if (active) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh
    val onContainer = if (active) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface
    Surface(
        onClick = onSelect,
        shape = RoundedCornerShape(22.dp),
        color = container,
        contentColor = onContainer,
        modifier = modifier.fillMaxWidth(),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(start = 12.dp, end = 14.dp, top = 12.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val badge = if (live) ZedLime else MaterialTheme.colorScheme.primary
            Box(
                Modifier
                    .size(42.dp)
                    .clip(MaterialShapes.Cookie9Sided.toShape())
                    .background(badge),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painterResource(R.drawable.ic_bolt),
                    contentDescription = null,
                    tint = badge.readableOn(),
                    modifier = Modifier.size(22.dp),
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    title,
                    style = MaterialTheme.typography.titleMediumEmphasized,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    line,
                    style = MaterialTheme.typography.bodySmall,
                    color = onContainer.copy(alpha = 0.75f),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (active) {
                Icon(
                    painterResource(R.drawable.ic_check_circle),
                    contentDescription = stringResource(R.string.config_active),
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}

/** RDX VPN's default "expressive pill" navigation bar, two tabs. */
@Composable
fun ExpressivePillBar(current: Int, onSelect: (Int) -> Unit) {
    val tabs = listOf(R.drawable.ic_home to R.string.nav_home, R.drawable.ic_dns to R.string.nav_servers)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(bottom = 10.dp, start = 16.dp, end = 16.dp),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            shape = RoundedCornerShape(28.dp),
            color = MaterialTheme.colorScheme.surfaceContainer,
            tonalElevation = 3.dp,
        ) {
            Row(
                Modifier.padding(horizontal = 8.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                tabs.forEachIndexed { index, (icon, label) ->
                    val selected = current == index
                    val bg by animateColorAsState(
                        if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainer,
                        label = "exp-bg",
                    )
                    val fg by animateColorAsState(
                        if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                        label = "exp-fg",
                    )
                    Surface(onClick = { onSelect(index) }, shape = CircleShape, color = bg, contentColor = fg) {
                        Row(
                            Modifier.padding(horizontal = if (selected) 14.dp else 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(painterResource(icon), contentDescription = stringResource(label), modifier = Modifier.size(22.dp))
                            AnimatedContent(selected, label = "exp-label") { show ->
                                if (show) {
                                    Row {
                                        Spacer(Modifier.width(8.dp))
                                        Text(
                                            stringResource(label),
                                            style = MaterialTheme.typography.labelLarge,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                } else {
                                    Spacer(Modifier.width(0.dp))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

// ---- dialogs (Lite's own add / rename / delete, in Material 3 dialogs) ----

@Composable
fun AddDialog(
    initial: String,
    readClipboard: () -> String,
    onAdd: (String) -> Boolean,
    onEmptyClipboard: () -> Unit,
    onDismiss: () -> Unit,
) {
    var text by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("افزودن کانفیگ شخصی") },
        text = {
            Column {
                Text(
                    "یک یا چند لینک، هر کدام در یک خط، یا لینک اشتراک https",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    placeholder = { Text("vless  vmess  trojan  ss  ssh  IKEv2  https", style = MaterialTheme.typography.bodySmall) },
                    textStyle = MaterialTheme.typography.bodySmall.copy(textDirection = TextDirection.Ltr),
                    minLines = 3,
                    maxLines = 6,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { if (onAdd(text)) onDismiss() }) { Text("افزودن") }
        },
        dismissButton = {
            Row {
                TextButton(onClick = {
                    val t = readClipboard()
                    if (t.isEmpty()) onEmptyClipboard()
                    else {
                        val cur = text.trim()
                        text = if (cur.isEmpty() || cur == t.trim()) t else cur + "\n" + t
                    }
                }) { Text("چسباندن") }
                TextButton(onClick = onDismiss) { Text("لغو") }
            }
        },
    )
}

@Composable
fun RenameDialog(current: String, onSave: (String) -> Unit, onDismiss: () -> Unit) {
    var text by remember { mutableStateOf(current) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.servers_rename)) },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyMedium.copy(textDirection = TextDirection.Content),
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = { TextButton(onClick = { onSave(text.trim()); onDismiss() }) { Text("ذخیره") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("لغو") } },
    )
}

@Composable
fun DeleteDialog(message: String, onDelete: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        text = { Text(message) },
        confirmButton = {
            TextButton(onClick = { onDelete(); onDismiss() }) {
                Text(stringResource(R.string.action_delete), color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("لغو") } },
    )
}
