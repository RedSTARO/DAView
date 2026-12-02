@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package com.daview.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.material.icons.outlined.Slideshow
import androidx.compose.material.icons.outlined.Tv
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.daview.app.data.ModalMarker
import com.daview.app.libraryIcon
import com.daview.shared.model.ItemKind
import com.daview.shared.model.LibraryDto
import com.daview.shared.model.LibraryKind
import com.daview.shared.model.MediaItemDto
import kotlinx.coroutines.launch

/** A short, joined index on the page. A large collection never pushes the programme off screen. */
@Composable
internal fun LibraryIndex(libraries: List<LibraryDto>, margin: Dp, onOpen: (LibraryDto) -> Unit) {
    if (libraries.isEmpty()) return
    var browseAll by remember { mutableStateOf(false) }
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = margin)) {
        val gap = ListItemDefaults.SegmentedGap
        val textScale = LocalDensity.current.fontScale.coerceAtLeast(1f)
        // The insets, icon and gap take 84dp. Leave another 80dp for five body-width CJK
        // characters. A phone can fit a pair; at large type the names get the full row.
        val minSegmentWidth = 84.dp + 80.dp * textScale
        val columns = ((maxWidth + gap) / (minSegmentWidth + gap)).toInt().coerceIn(1, 4)
        val across = columns > 1
        val preview = libraries.take(if (across) columns else 2)
        val splitHeading = maxWidth < 204.dp * textScale
        val showIcon = maxWidth >= 168.dp
        Column {
            CollectionHeading("馆藏索引", split = splitHeading) {
                if (preview.size < libraries.size) {
                    TextButton(onClick = { browseAll = true }) { Text("查看全部（${libraries.size}）") }
                } else {
                    Text("${libraries.size} 个媒体库", style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (across) {
                Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(gap)) {
                    preview.forEachIndexed { index, library ->
                        key(library.id) {
                            LibrarySegment(library, indexShape(index, preview.size, across = true),
                                Modifier.weight(1f).fillMaxHeight(), onOpen = onOpen)
                        }
                    }
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(gap)) {
                    preview.forEachIndexed { index, library ->
                        key(library.id) {
                            LibrarySegment(library, indexShape(index, preview.size), Modifier.fillMaxWidth(),
                                showIcon = showIcon, onOpen = onOpen)
                        }
                    }
                }
            }
        }
    }
    if (browseAll) {
        ModalMarker()
        AdaptiveAlertDialog(
            onDismissRequest = { browseAll = false },
            title = { Text("全部媒体库", Modifier.semantics { heading() }) },
            confirmButton = { TextButton(onClick = { browseAll = false }) { Text("关闭") } },
            text = {
                val scroll = rememberLazyListState()
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    val showIcon = maxWidth >= 168.dp
                    LazyColumn(Modifier.fillMaxWidth().heightIn(max = 400.dp), state = scroll,
                        verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
                        itemsIndexed(libraries, key = { _, library -> library.id }) { index, library ->
                            LibrarySegment(library, indexShape(index, libraries.size), Modifier.fillMaxWidth(), showIcon) {
                                browseAll = false
                                onOpen(it)
                            }
                        }
                    }
                    Box(Modifier.matchParentSize()) {
                        VerticalScrollbarFor(scroll, Modifier.align(Alignment.CenterEnd).fillMaxHeight())
                    }
                }
            }
        )
    }
}

@Composable
private fun indexShape(index: Int, count: Int, across: Boolean = false): Shape {
    val outer = MaterialTheme.shapes.largeIncreased
    val seam = MaterialTheme.shapes.extraSmall.topStart
    return when {
        count == 1 -> outer
        index == 0 && across -> outer.copy(topEnd = seam, bottomEnd = seam)
        index == 0 -> outer.copy(bottomStart = seam, bottomEnd = seam)
        index == count - 1 && across -> outer.copy(topStart = seam, bottomStart = seam)
        index == count - 1 -> outer.copy(topStart = seam, topEnd = seam)
        else -> MaterialTheme.shapes.extraSmall
    }
}

@Composable
private fun LibrarySegment(
    library: LibraryDto, shape: Shape, modifier: Modifier, showIcon: Boolean = true, onOpen: (LibraryDto) -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    Surface(onClick = { onOpen(library) }, interactionSource = interaction, shape = shape,
        modifier = modifier.pointerHoverIcon(PointerIcon.Hand).semantics { role = Role.Button },
        color = colors.surfaceContainer, contentColor = colors.onSurface,
        border = if (focused) BorderStroke(2.dp, colors.primary) else null) {
        Row(Modifier.heightIn(min = 72.dp).padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (showIcon) {
                val (fill, ink) = when (library.kind) {
                    LibraryKind.MOVIE -> colors.tertiaryContainer to colors.onTertiaryContainer
                    LibraryKind.SERIES -> colors.primaryContainer to colors.onPrimaryContainer
                    LibraryKind.ANIME -> colors.secondaryContainer to colors.onSecondaryContainer
                    LibraryKind.OTHER -> colors.surfaceContainerHighest to colors.onSurfaceVariant
                }
                Box(Modifier.size(40.dp).background(fill, MaterialTheme.shapes.medium), contentAlignment = Alignment.Center) {
                    Icon(libraryIcon(library.kind), contentDescription = null, tint = ink, modifier = Modifier.size(20.dp))
                }
            }
            Column(Modifier.weight(1f)) {
                Text(library.name, style = MaterialTheme.typography.titleMediumEmphasized,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text("${library.itemCount} 项", style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
            }
        }
    }
}

/** An uncontained row: the programme captions and controls live outside the artwork. */
@Composable
internal fun ProgrammeShelf(
    title: String,
    items: List<MediaItemDto>,
    itemWidth: Dp,
    shape: CardShape,
    onSeeAll: (() -> Unit)?,
    downloaded: (MediaItemDto) -> Boolean,
    menu: @Composable ColumnScope.(item: MediaItemDto, dismiss: () -> Unit) -> Unit,
    onItemPlay: (MediaItemDto) -> Unit,
    horizontal: Dp,
    onItemClick: (MediaItemDto) -> Unit
) {
    if (items.isEmpty()) return
    val state = rememberLazyListState()
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val innerWidth = (maxWidth - horizontal * 2).coerceAtLeast(1.dp)
        val width = itemWidth.coerceAtMost(innerWidth)
        val textScale = LocalDensity.current.fontScale.coerceAtLeast(1f)
        val controls = hasHoverPointer && (state.canScrollBackward || state.canScrollForward)
        val arrowWidth = if (controls) 96.dp else 0.dp
        val compact = innerWidth < 216.dp * textScale + arrowWidth
        val actionWidth = arrowWidth + if (onSeeAll != null) 48.dp else 0.dp
        val split = compact && actionWidth > 0.dp && innerWidth < 112.dp * textScale + actionWidth
        Column {
            CollectionHeading(title, split, modifier = Modifier.padding(horizontal = horizontal)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (onSeeAll != null) {
                        if (compact) TipIconButton("查看全部$title", onSeeAll) {
                            Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = "查看全部$title")
                        } else TextButton(onClick = onSeeAll) { Text("查看全部") }
                    }
                    if (controls) ProgrammeDirections(title, state)
                }
            }
            MediaStrip(state, items, horizontal) { index, item ->
                val saved = downloaded(item)
                // Without a series name the episode title already occupies the headline.
                val loneEpisode = item.kind == ItemKind.EPISODE && item.seriesName.isNullOrBlank()
                PosterCard(item = item, width = width, shape = shape, downloaded = saved,
                    title = if (loneEpisode) item.name else null,
                    subtitle = if (loneEpisode) item.episodeLabel.orEmpty() else null,
                    menu = { dismiss -> menu(item, dismiss) }, onPlay = { onItemPlay(item) },
                    artwork = { landscape -> ProgrammeArtwork(item, landscape) },
                    caption = { name, detail -> ProgrammeCaption(index + 1, items.size, name, detail, saved) },
                    onClick = { onItemClick(item) })
            }
        }
    }
}

@Composable
private fun CollectionHeading(title: String, split: Boolean = false, modifier: Modifier = Modifier, actions: @Composable () -> Unit) {
    val name: @Composable (Modifier) -> Unit = { modifier ->
        Text(title, modifier.semantics { heading() }, style = MaterialTheme.typography.titleLargeEmphasized,
            maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
    Column(modifier.fillMaxWidth().padding(bottom = 8.dp)) {
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        if (split) {
            name(Modifier.padding(top = 8.dp))
            Box(Modifier.align(Alignment.End)) { actions() }
        } else {
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                name(Modifier.weight(1f))
                actions()
            }
        }
    }
}

@Composable
private fun ProgrammeDirections(title: String, state: LazyListState) {
    val scope = rememberCoroutineScope()
    fun scroll(direction: Int) {
        val layout = state.layoutInfo
        val width = layout.viewportSize.width - layout.beforeContentPadding - layout.afterContentPadding
        val stride = (layout.visibleItemsInfo.firstOrNull()?.size ?: return) + layout.mainAxisItemSpacing
        if (stride > 0) scope.launch { state.animateScrollBy((width / stride).coerceAtLeast(1) * stride * direction.toFloat()) }
    }
    TipIconButton("上一组$title", { scroll(-1) }, enabled = state.canScrollBackward) {
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = "上一组$title")
    }
    TipIconButton("下一组$title", { scroll(1) }, enabled = state.canScrollForward) {
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = "下一组$title")
    }
}

@Composable
private fun ProgrammeCaption(number: Int, count: Int, name: String, detail: String, downloaded: Boolean) {
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().padding(start = 6.dp, end = 6.dp, top = 8.dp, bottom = 6.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(number.toString().padStart(2, '0'), Modifier.clearAndSetSemantics {
                text = AnnotatedString("本栏第 $number 项，共 $count 项" + if (downloaded) "，已下载" else "")
            }, style = MaterialTheme.typography.labelMediumEmphasized.copy(fontFeatureSettings = "tnum"), color = colors.tertiary)
            if (detail.isNotBlank()) {
                Spacer(Modifier.width(1.dp).height(12.dp).background(colors.outlineVariant))
                Text(detail, style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Tooltip(name) {
            Text(name, style = MaterialTheme.typography.titleMediumEmphasized, color = colors.onSurface,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun ProgrammeArtwork(item: MediaItemDto, landscape: Boolean) {
    val candidates = remember(item.posterUrl, item.backdropUrl, item.kind, landscape) {
        val urls = if (landscape && item.kind != ItemKind.EPISODE) listOf(item.backdropUrl, item.posterUrl)
        else listOf(item.posterUrl, item.backdropUrl)
        urls.filterNotNull().filter(String::isNotBlank).distinct()
    }
    var attempt by remember(item.id, candidates) { mutableIntStateOf(0) }
    val image = candidates.getOrNull(attempt)
    if (image != null) {
        AsyncImage(model = image, contentDescription = null, contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(), onError = { attempt = candidates.indexOf(image) + 1 })
    } else {
        // A quiet stock mark, not a second illustration competing with the spotlight.
        val colors = MaterialTheme.colorScheme
        Box(Modifier.fillMaxSize().background(colors.surfaceContainerHigh).clearAndSetSemantics { },
            contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(when (item.kind) {
                    ItemKind.MOVIE -> Icons.Outlined.Movie
                    ItemKind.EPISODE -> Icons.Outlined.Slideshow
                    else -> Icons.Outlined.Tv
                }, contentDescription = null, tint = colors.onSurfaceVariant, modifier = Modifier.size(24.dp))
                Text(if (landscape) "暂无剧照" else "暂无海报", style = MaterialTheme.typography.labelSmall,
                    color = colors.onSurfaceVariant)
            }
        }
    }
}
