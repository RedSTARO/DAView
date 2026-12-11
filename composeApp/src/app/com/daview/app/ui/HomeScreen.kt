@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package com.daview.app.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.VideoLibrary
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.daview.app.data.AppState
import com.daview.app.data.HomeSection
import com.daview.app.data.PlaybackController
import com.daview.app.data.Screen
import com.daview.app.data.ShelfKind
import com.daview.shared.model.MediaItemDto
import com.daview.shared.model.ScanProgressDto

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(state: AppState, playback: PlaybackController) {
    val home = state.home
    val libraries = state.libraries
    val sections = state.homeSections
    val programme = remember(home, libraries, sections) { homeProgramme(home, libraries, sections) }
    val empty = libraries.none { it.itemCount > 0 } && home.latest.isEmpty() && home.resume.isEmpty() &&
        home.nextUp.isEmpty() && home.favourites.isEmpty() && home.unwatched.values.none { it.isNotEmpty() }
    val firstRun = empty && libraries.isEmpty()
    val running = state.scanStatus.filter { it.running }
    // Startup checks stay in the background; only scans the viewer requested get a banner.
    val scans = running.filterNot { it.automatic }
    val listState = rememberLazyListState()
    val openSettings = { state.switchTo(Screen.Settings) }
    val openSearch = { state.switchTo(Screen.Search) }
    val itemMenu = cardMenu(state, playback)
    val play: (MediaItemDto) -> Unit = { playback.play(it) }
    val open: (MediaItemDto) -> Unit = { state.navigate(Screen.Detail(it.id)) }

    BoxWithConstraints(Modifier.fillMaxSize().clipToBounds(), contentAlignment = Alignment.TopCenter) {
        val pageWidth = maxWidth.coerceAtMost(1440.dp)
        val margin = pageMargin(pageWidth)
        val growth = (LocalDensity.current.fontScale - 1f).coerceAtLeast(0f)
        val shortPane = maxHeight < (400f + 80f * growth).dp
        val wide = pageWidth >= 720.dp
        val totalItems = libraries.sumOf { it.itemCount }
        val subtitle = when {
            libraries.isEmpty() -> "你的私人片库"
            totalItems == 0 -> "${libraries.size} 个媒体库 · 等待扫描"
            else -> "${libraries.size} 个媒体库 · $totalItems 部作品"
        }
        val topBar: @Composable () -> Unit = {
            HomeTopBar(
                margin = margin,
                wide = wide,
                title = if (empty) "DAView" else "为你推荐",
                subtitle = if (state.homeLoaded) subtitle else null,
                showSearch = state.homeLoaded && !empty,
                onSearch = openSearch,
                onRefresh = { state.refreshHome() }
            )
        }
        val pageArea = Modifier.widthIn(max = pageWidth).fillMaxSize()
        if (!state.homeLoaded) {
            Column(pageArea) {
                topBar()
                val error = state.homeError
                if (error == null || state.homeRefreshing) LoadingPane()
                else EmptyState("首页读取失败", error, icon = Icons.Outlined.ErrorOutline) {
                    Button(onClick = { state.refreshHome() }) { Text("重试") }
                }
            }
            return@BoxWithConstraints
        }

        val cover = programme.filterIsInstance<ProgrammeEntry.Cover>().firstOrNull()
        val rest = programme.filterNot { it.key == cover?.key }
        val content: @Composable () -> Unit = {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(bottom = 64.dp)
            ) {
                item(key = "top-bar") { topBar() }
                if (empty) {
                    // The welcome hero is the page's billboard; scanning is shown inside it.
                    item(key = "welcome") {
                        HomeWelcome(
                            state = state, shortPane = shortPane, margin = margin,
                            firstRun = firstRun, scanning = scans.isNotEmpty(), canStartScan = running.isEmpty()
                        )
                    }
                    if (!firstRun && sections.any { it.first == HomeSection.LIBRARIES && it.second }) {
                        item(key = "libraries") {
                            Box(Modifier.padding(top = 28.dp)) {
                                LibraryIndex(libraries, margin) { state.switchTo(Screen.Library(it.id)) }
                            }
                        }
                    }
                } else if (cover != null) {
                    item(key = "hero") {
                        HomeSpotlight(
                            item = cover.item,
                            label = cover.from.title,
                            shortPane = shortPane,
                            onPlay = { play(cover.item) },
                            onOpen = { open(cover.item) },
                            onSeries = cover.item.seriesId?.let { id -> { state.navigate(Screen.Detail(id)) } },
                            onFavorite = { state.toggleFavorite(cover.item) }
                        ) { dismiss -> ItemMenuItems(state, playback, cover.item, dismiss) }
                    }
                    if (scans.isNotEmpty()) {
                        item(key = "scan") { ScanBanner(scans, margin, openSettings, Modifier.padding(top = 16.dp)) }
                    }
                    items(rest, key = { it.key }) { entry -> ProgrammeRow(entry, state, margin, play, open, itemMenu) }
                } else if (rest.isEmpty()) {
                    if (scans.isNotEmpty()) {
                        item(key = "scan") { ScanBanner(scans, margin, openSettings, Modifier.padding(top = 16.dp)) }
                    }
                    item(key = "no-sections") { HomeNoSections(margin, openSettings) }
                } else {
                    if (scans.isNotEmpty()) {
                        item(key = "scan") { ScanBanner(scans, margin, openSettings, Modifier.padding(top = 16.dp)) }
                    }
                    items(rest, key = { it.key }) { entry -> ProgrammeRow(entry, state, margin, play, open, itemMenu) }
                }
            }
        }
        Box(pageArea) {
            if (hasHoverPointer || firstRun) content()
            else PullToRefreshBox(
                isRefreshing = state.homePulling,
                onRefresh = { state.refreshHome(pulled = true) },
                modifier = Modifier.fillMaxSize()
            ) { content() }
            VerticalScrollbarFor(listState, Modifier.align(Alignment.CenterEnd).padding(vertical = 8.dp))
        }
    }
}

@Composable
private fun ProgrammeRow(
    entry: ProgrammeEntry,
    state: AppState,
    margin: Dp,
    play: (MediaItemDto) -> Unit,
    open: (MediaItemDto) -> Unit,
    itemMenu: @Composable ColumnScope.(item: MediaItemDto, dismiss: () -> Unit) -> Unit
) {
    when (entry) {
        is ProgrammeEntry.Cover -> Unit
        ProgrammeEntry.Libraries -> LibraryChips(state.libraries, margin) { state.switchTo(Screen.Library(it.id)) }
        is ProgrammeEntry.Shelf -> HomeRail(
            title = when (entry.destination.kind) {
                ShelfKind.FAVOURITES -> "我的片单"
                else -> entry.title
            },
            items = entry.items,
            style = when (entry.destination.kind) {
                ShelfKind.RESUME, ShelfKind.NEXT_UP -> RailStyle.CONTINUE
                else -> RailStyle.POSTER
            },
            kind = entry.destination.kind,
            onSeeAll = { state.navigate(entry.destination) },
            downloaded = state::isDownloaded,
            menu = itemMenu,
            onItemPlay = play,
            horizontal = margin,
            onItemClick = open
        )
    }
}

/** The page header: a compact home label on wide panes, the brand on phones. */
@Composable
private fun HomeTopBar(
    margin: Dp,
    wide: Boolean,
    title: String,
    subtitle: String?,
    showSearch: Boolean,
    onSearch: () -> Unit,
    onRefresh: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    Row(
        Modifier.fillMaxWidth().padding(horizontal = margin, vertical = 8.dp).heightIn(min = 56.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (wide) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(Modifier.size(6.dp).background(colors.tertiary, CircleShape))
                    Text(title, style = type.titleMediumEmphasized, color = colors.onSurface, maxLines = 1)
                }
                if (subtitle != null) {
                    Text(
                        subtitle, style = type.bodySmall, color = colors.onSurfaceVariant,
                        maxLines = 1, overflow = TextOverflow.Ellipsis
                    )
                }
            }
        } else {
            AppMark()
            Text("DAView", style = type.titleMediumEmphasized, color = colors.onSurface, maxLines = 1)
            Spacer(Modifier.weight(1f))
        }
        if (showSearch) {
            if (wide) SearchField(onSearch) else Tooltip("搜索片库") {
                FilledTonalIconButton(onClick = onSearch, modifier = Modifier.size(48.dp)) {
                    Icon(Icons.Outlined.Search, contentDescription = "搜索片库")
                }
            }
        }
        Tooltip(if (hasHoverPointer) "刷新首页（F5）" else "刷新首页") {
            FilledTonalIconButton(onClick = onRefresh, modifier = Modifier.size(48.dp)) {
                Icon(Icons.Filled.Refresh, contentDescription = "刷新首页")
            }
        }
    }
}

@Composable
private fun SearchField(onSearch: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val focused by interaction.collectIsFocusedAsState()
    val container by animateColorAsState(
        if (hovered) colors.surfaceContainerHighest else colors.surfaceContainerHigh,
        animationSpec = MaterialTheme.motionScheme.fastEffectsSpec(),
        label = "home-search"
    )
    Surface(
        onClick = onSearch,
        interactionSource = interaction,
        shape = CircleShape,
        color = container,
        contentColor = colors.onSurfaceVariant,
        border = if (focused) BorderStroke(2.dp, colors.primary) else null,
        modifier = Modifier.heightIn(min = 48.dp).widthIn(min = 248.dp, max = 300.dp)
            .pointerHoverIcon(PointerIcon.Hand)
    ) {
        Row(
            Modifier.heightIn(min = 48.dp).padding(start = 16.dp, end = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(Icons.Outlined.Search, contentDescription = null, modifier = Modifier.size(20.dp))
            Text("搜索片库", style = MaterialTheme.typography.labelLargeEmphasized, color = colors.onSurface, maxLines = 1)
            Spacer(Modifier.weight(1f))
            Surface(
                shape = MaterialTheme.shapes.extraSmall,
                color = colors.surface,
                border = BorderStroke(1.dp, colors.outlineVariant)
            ) {
                Text(
                    "Ctrl F", Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                    style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant, maxLines = 1
                )
            }
        }
    }
}

/** A quiet status strip: the billboard should be the first thing seen, not a full-width alert. */
@Composable
private fun ScanBanner(scanning: List<ScanProgressDto>, margin: Dp, onOpen: () -> Unit, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier.fillMaxWidth().padding(horizontal = margin),
        shape = MaterialTheme.shapes.large,
        color = colors.surfaceContainerHigh,
        contentColor = colors.onSurface
    ) {
        Row(
            Modifier.padding(start = 14.dp, end = 10.dp, top = 12.dp, bottom = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                Modifier.size(40.dp).background(colors.secondaryContainer, CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Outlined.VideoLibrary, null, tint = colors.onSecondaryContainer, modifier = Modifier.size(20.dp))
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "正在扫描片库", Modifier.weight(1f).semantics { heading() },
                        style = MaterialTheme.typography.titleSmallEmphasized
                    )
                    TextButton(
                        onClick = onOpen,
                        colors = ButtonDefaults.textButtonColors(contentColor = colors.primary)
                    ) { Text("查看") }
                }
                scanning.forEach { status ->
                    val progress = if (status.total > 0) status.current.toFloat() / status.total else null
                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(
                            "${status.libraryName} · ${scanPhaseLabel(status.phase)}" +
                                (if (status.total > 0) " ${status.current}/${status.total}" else ""),
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant,
                            maxLines = 1, overflow = TextOverflow.Ellipsis
                        )
                        if (progress != null) {
                            LinearProgressIndicator(
                                progress = { progress.coerceIn(0f, 1f) },
                                modifier = Modifier.fillMaxWidth().height(3.dp),
                                color = colors.primary,
                                trackColor = colors.surfaceVariant,
                                gapSize = 0.dp,
                                drawStopIndicator = {}
                            )
                        } else {
                            LinearProgressIndicator(
                                modifier = Modifier.fillMaxWidth().height(3.dp),
                                color = colors.primary,
                                trackColor = colors.surfaceVariant
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HomeNoSections(margin: Dp, onSettings: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Box(
        Modifier.fillMaxWidth().padding(horizontal = margin, vertical = 32.dp),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            Modifier.widthIn(max = 560.dp).fillMaxWidth(),
            shape = MaterialTheme.shapes.extraLarge,
            color = colors.surfaceContainerLow
        ) {
            Column(
                Modifier.padding(horizontal = 28.dp, vertical = 32.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Surface(shape = CircleShape, color = colors.secondaryContainer) {
                    Icon(
                        Icons.Outlined.VideoLibrary, contentDescription = null,
                        tint = colors.onSecondaryContainer,
                        modifier = Modifier.padding(16.dp).size(28.dp)
                    )
                }
                Text(
                    "这里暂时没有节目",
                    Modifier.semantics { heading() },
                    style = MaterialTheme.typography.headlineSmallEmphasized,
                    textAlign = TextAlign.Center
                )
                Text(
                    "所有首页栏目都被隐藏，或片库里还没有可展示的内容。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
                FilledTonalButton(onClick = onSettings, modifier = Modifier.heightIn(min = 48.dp)) {
                    Icon(Icons.Outlined.Settings, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("调整首页布局")
                }
            }
        }
    }
}

/** Plays [item] with whatever this device has. Kept for the call sites that still name it so. */
fun PlaybackController.playInternalOrExternal(item: MediaItemDto, startPositionMs: Long? = null) =
    play(item, startPositionMs)
