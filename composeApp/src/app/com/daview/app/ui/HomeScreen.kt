@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package com.daview.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.VideoLibrary
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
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
        // Keep the rail, insets and fold outside the page. On ultrawide monitors the programme
        // stays together rather than growing a cinema-scope crop and very long lines of type.
        val pageWidth = maxWidth.coerceAtMost(1440.dp)
        val margin = pageMargin(pageWidth)
        val growth = (LocalDensity.current.fontScale - 1f).coerceAtLeast(0f)
        val shortPane = maxHeight < (400f + 80f * growth).dp
        val wide = pageWidth >= 720.dp
        val masthead: @Composable () -> Unit = {
            HomeMasthead(margin, shortPane, showSearch = state.homeLoaded && !empty,
                onRefresh = { state.refreshHome() }, onSearch = openSearch)
        }
        val pageArea = Modifier.widthIn(max = pageWidth).fillMaxSize()
        if (!state.homeLoaded) {
            Column(pageArea) {
                masthead()
                val error = state.homeError
                if (error == null || state.homeRefreshing) LoadingPane()
                else EmptyState("首页读取失败", error, icon = Icons.Outlined.ErrorOutline) {
                    Button(onClick = { state.refreshHome() }) { Text("重试") }
                }
            }
            return@BoxWithConstraints
        }
        val content: @Composable () -> Unit = {
            LazyColumn(
                state = listState, modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(bottom = 32.dp),
                verticalArrangement = Arrangement.spacedBy(if (shortPane) 8.dp else 16.dp)
            ) {
                item(key = "masthead") { masthead() }
                if (scans.isNotEmpty()) item(key = "scan") { ScanBanner(scans, margin, openSettings) }
                if (empty) {
                    item(key = "welcome") {
                        HomeWelcome(state, shortPane, margin, firstRun, scanning = scans.isNotEmpty(), canStartScan = running.isEmpty())
                    }
                    if (!firstRun && sections.any { it.first == HomeSection.LIBRARIES && it.second }) item(key = "libraries") {
                        LibraryIndex(libraries, margin) { state.switchTo(Screen.Library(it.id)) }
                    }
                } else if (programme.isEmpty()) {
                    item(key = "no-sections") {
                        Column(Modifier.fillMaxWidth().padding(horizontal = margin, vertical = 16.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("当前栏目没有可显示的内容", style = MaterialTheme.typography.titleLarge,
                                modifier = Modifier.semantics { heading() })
                            Text("可以搜索片库，也可以在设置的「通用」里调整首页布局。", color = MaterialTheme.colorScheme.onSurfaceVariant)
                            TextButton(onClick = openSettings) { Text("前往设置") }
                        }
                    }
                } else items(programme, key = { it.key }) { entry ->
                    when (entry) {
                        is ProgrammeEntry.Cover -> {
                            val item = entry.item
                            HomeSpotlight(
                                item = item, label = entry.from.title, shortPane = shortPane,
                                onPlay = { play(item) }, onOpen = { open(item) },
                                onSeries = item.seriesId?.let { id -> { state.navigate(Screen.Detail(id)) } },
                                modifier = Modifier.padding(horizontal = margin)
                            ) { dismiss -> ItemMenuItems(state, playback, item, dismiss) }
                        }
                        ProgrammeEntry.Libraries -> LibraryIndex(libraries, margin) { state.switchTo(Screen.Library(it.id)) }
                        is ProgrammeEntry.Shelf -> {
                            val landscape = when (entry.destination.kind) {
                                ShelfKind.RESUME, ShelfKind.NEXT_UP, ShelfKind.LATEST -> true
                                ShelfKind.FAVOURITES, ShelfKind.UNWATCHED -> false
                            }
                            val width = if (landscape) {
                                if (wide) ((pageWidth - margin * 2 - 16.dp) / 3).coerceIn(208.dp, 324.dp)
                                else (pageWidth * 0.62f).coerceIn(152.dp, 248.dp)
                            } else if (wide) 164.dp else (pageWidth * 0.36f).coerceIn(112.dp, 152.dp)
                            ProgrammeShelf(
                                title = entry.title, items = entry.items, itemWidth = width,
                                shape = if (landscape) CardShape.LANDSCAPE else CardShape.PORTRAIT,
                                onSeeAll = { state.navigate(entry.destination) }, downloaded = state::isDownloaded,
                                menu = itemMenu, onItemPlay = play, horizontal = margin, onItemClick = open
                            )
                        }
                    }
                }
            }
        }
        Box(pageArea) {
            if (hasHoverPointer || firstRun) content()
            else PullToRefreshBox(isRefreshing = state.homePulling, onRefresh = { state.refreshHome(pulled = true) },
                modifier = Modifier.fillMaxSize()) { content() }
            VerticalScrollbarFor(listState, Modifier.align(Alignment.CenterEnd).padding(vertical = 8.dp))
        }
    }
}

@Composable
private fun HomeMasthead(margin: Dp, shortPane: Boolean, showSearch: Boolean, onRefresh: () -> Unit, onSearch: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    BoxWithConstraints(Modifier.fillMaxWidth().padding(start = margin, end = margin, top = if (shortPane) 4.dp else 16.dp)) {
        val roomForSearchLabel = maxWidth >= 600.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                if (!shortPane) Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(16.dp, 4.dp).background(colors.tertiary, CircleShape))
                    Text("SCREENING ROOM", style = type.labelMediumEmphasized, color = colors.onSurfaceVariant)
                }
                Text("放映室", modifier = Modifier.semantics { heading() },
                    style = if (shortPane) type.headlineSmall else type.headlineMediumEmphasized, color = colors.onSurface)
            }
            if (showSearch) {
                if (roomForSearchLabel) FilledTonalButton(onClick = onSearch) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Outlined.Search, null, Modifier.size(20.dp))
                        Text("搜索片库")
                    }
                } else TipIconButton("搜索片库", onSearch) { Icon(Icons.Outlined.Search, "搜索片库") }
            }
            TipIconButton(if (hasHoverPointer) "刷新首页（F5）" else "刷新首页", onRefresh) { Icon(Icons.Filled.Refresh, "刷新首页") }
        }
    }
}

@Composable
private fun ScanBanner(scanning: List<ScanProgressDto>, margin: Dp, onOpen: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(Modifier.fillMaxWidth().padding(horizontal = margin), shape = MaterialTheme.shapes.large,
        color = colors.surfaceContainer, contentColor = colors.onSurface) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Icon(Icons.Outlined.VideoLibrary, null, tint = colors.secondary)
                Text("正在扫描媒体库", Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleMediumEmphasized)
                TextButton(onClick = onOpen) { Text("查看") }
            }
            scanning.forEach { status ->
                Text("${status.libraryName} · ${scanPhaseLabel(status.phase)}" +
                    (if (status.total > 0) " ${status.current}/${status.total}" else ""),
                    style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
                if (status.total > 0) LinearWavyProgressIndicator(
                    progress = { (status.current.toFloat() / status.total).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth()
                ) else LinearWavyProgressIndicator(Modifier.fillMaxWidth())
            }
        }
    }
}

/** Plays [item] with whatever this device has. Kept for the call sites that still name it so. */
fun PlaybackController.playInternalOrExternal(item: MediaItemDto, startPositionMs: Long? = null) =
    play(item, startPositionMs)
