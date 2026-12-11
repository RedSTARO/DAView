@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package com.daview.app.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.DownloadDone
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.material.icons.outlined.Slideshow
import androidx.compose.material.icons.outlined.Tv
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.daview.app.data.ModalMarker
import com.daview.app.data.ShelfKind
import com.daview.app.libraryIcon
import com.daview.shared.model.ItemKind
import com.daview.shared.model.LibraryDto
import com.daview.shared.model.LibraryKind
import com.daview.shared.model.MediaItemDto
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * The index of libraries, as connected segments rather than a row of boxes.
 * Each one carries the library's own colour, its real count, and a chevron
 * that wakes up under the pointer.
 */
@Composable
internal fun LibraryIndex(libraries: List<LibraryDto>, margin: Dp, onOpen: (LibraryDto) -> Unit) {
    if (libraries.isEmpty()) return
    var browseAll by remember { mutableStateOf(false) }
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = margin)) {
        val indexWidth = maxWidth
        val gap = ListItemDefaults.SegmentedGap
        val textScale = LocalDensity.current.fontScale.coerceAtLeast(1f)
        // Icon, inset, a readable CJK name and a chevron when there is room.
        val minSegmentWidth = 88.dp + 68.dp * textScale
        val columns = ((indexWidth + gap) / (minSegmentWidth + gap)).toInt().coerceIn(1, 4)
        val across = columns > 1
        val preview = libraries.take(if (across) columns else 2)
        Column {
            CollectionHeading(
                title = "馆藏索引",
                detail = "${libraries.size} 个媒体库",
                accent = MaterialTheme.colorScheme.secondary,
                split = indexWidth < 340.dp * textScale,
                modifier = Modifier.padding(bottom = 10.dp)
            ) {
                if (preview.size < libraries.size) {
                    TextButton(onClick = { browseAll = true }, modifier = Modifier.heightIn(min = 48.dp)) {
                        Text("查看全部（${libraries.size}）")
                    }
                }
            }
            if (across) {
                val tile = (indexWidth - gap * (preview.size - 1)) / preview.size
                Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(gap)) {
                    preview.forEachIndexed { index, library ->
                        key(library.id) {
                            LibrarySegment(
                                library, indexShape(index, preview.size, across = true),
                                Modifier.weight(1f).fillMaxHeight(),
                                showIcon = tile >= 148.dp, showChevron = tile >= 232.dp, onOpen = onOpen
                            )
                        }
                    }
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(gap)) {
                    preview.forEachIndexed { index, library ->
                        key(library.id) {
                            LibrarySegment(
                                library, indexShape(index, preview.size), Modifier.fillMaxWidth(),
                                showIcon = indexWidth >= 148.dp, showChevron = indexWidth >= 232.dp, onOpen = onOpen
                            )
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
                    val dialogWidth = maxWidth
                    val showIcon = dialogWidth >= 148.dp
                    val showChevron = dialogWidth >= 232.dp
                    LazyColumn(
                        Modifier.fillMaxWidth().heightIn(max = 400.dp), state = scroll,
                        verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)
                    ) {
                        itemsIndexed(libraries, key = { _, library -> library.id }) { index, library ->
                            LibrarySegment(
                                library, indexShape(index, libraries.size), Modifier.fillMaxWidth(),
                                showIcon = showIcon, showChevron = showChevron
                            ) {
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
    val seam = MaterialTheme.shapes.small.topStart
    return when {
        count == 1 -> outer
        index == 0 && across -> outer.copy(topEnd = seam, bottomEnd = seam)
        index == 0 -> outer.copy(bottomStart = seam, bottomEnd = seam)
        index == count - 1 && across -> outer.copy(topStart = seam, bottomStart = seam)
        index == count - 1 -> outer.copy(topStart = seam, topEnd = seam)
        else -> MaterialTheme.shapes.small
    }
}

@Composable
private fun LibrarySegment(
    library: LibraryDto,
    shape: Shape,
    modifier: Modifier,
    showIcon: Boolean = true,
    showChevron: Boolean = true,
    onOpen: (LibraryDto) -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val hovered by interaction.collectIsHoveredAsState()
    val container by animateColorAsState(
        if (hovered) colors.surfaceContainerHigh else colors.surfaceContainerLow,
        animationSpec = MaterialTheme.motionScheme.fastEffectsSpec(),
        label = "library-tile"
    )
    val (fill, ink) = when (library.kind) {
        LibraryKind.MOVIE -> colors.tertiaryContainer to colors.onTertiaryContainer
        LibraryKind.SERIES -> colors.primaryContainer to colors.onPrimaryContainer
        LibraryKind.ANIME -> colors.secondaryContainer to colors.onSecondaryContainer
        LibraryKind.OTHER -> colors.surfaceContainerHighest to colors.onSurfaceVariant
    }
    Surface(
        onClick = { onOpen(library) },
        interactionSource = interaction,
        shape = shape,
        modifier = modifier.pointerHoverIcon(PointerIcon.Hand).semantics { role = Role.Button },
        color = container,
        contentColor = colors.onSurface,
        border = if (focused) BorderStroke(2.dp, colors.primary) else null
    ) {
        Row(
            Modifier.fillMaxHeight().heightIn(min = 84.dp).padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (showIcon) {
                Box(
                    Modifier.size(44.dp).background(fill, MaterialTheme.shapes.medium),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(libraryIcon(library.kind), contentDescription = null, tint = ink, modifier = Modifier.size(22.dp))
                }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    library.name, style = MaterialTheme.typography.titleMediumEmphasized,
                    maxLines = 2, overflow = TextOverflow.Ellipsis
                )
                Text(
                    "${library.itemCount} 项", style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant, maxLines = 1
                )
            }
            if (showChevron) {
                Box(
                    Modifier.size(32.dp).background(
                        if (hovered) colors.primaryContainer else colors.surfaceContainerHighest,
                        CircleShape
                    ),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null,
                        tint = if (hovered) colors.onPrimaryContainer else colors.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }
    }
}

/** A small heading used by the full library index on the empty home. */
@Composable
private fun CollectionHeading(
    title: String,
    detail: String?,
    accent: Color,
    split: Boolean = false,
    modifier: Modifier = Modifier,
    actions: @Composable RowScope.() -> Unit
) {
    val name: @Composable (Modifier) -> Unit = { area ->
        Row(area.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(Modifier.size(8.dp).background(accent, CircleShape))
            Text(
                title, Modifier.weight(1f, fill = false).semantics { heading() },
                style = MaterialTheme.typography.titleLargeEmphasized,
                maxLines = 1, overflow = TextOverflow.Ellipsis
            )
            if (detail != null && !split) {
                Text(detail, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
            }
        }
    }
    if (split) {
        Column(modifier.fillMaxWidth()) {
            name(Modifier.fillMaxWidth())
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, content = actions)
        }
    } else {
        Row(
            modifier.fillMaxWidth().heightIn(min = 48.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            name(Modifier.weight(1f))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp), content = actions)
        }
    }
}

/** A compact row of libraries for a home with content. The full index stays for the empty state. */
@Composable
internal fun LibraryChips(libraries: List<LibraryDto>, horizontal: Dp, onOpen: (LibraryDto) -> Unit) {
    if (libraries.isEmpty()) return
    LazyRow(
        Modifier.fillMaxWidth().padding(top = 16.dp),
        contentPadding = PaddingValues(horizontal = horizontal),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        item(key = "label") {
            Text(
                "媒体库",
                Modifier.padding(end = 4.dp).semantics { heading() },
                style = MaterialTheme.typography.titleSmallEmphasized,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        items(libraries, key = { it.id }) { library -> LibraryChip(library, onOpen) }
    }
}

@Composable
private fun LibraryChip(library: LibraryDto, onOpen: (LibraryDto) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val focused by interaction.collectIsFocusedAsState()
    val container by animateColorAsState(
        if (hovered) colors.surfaceContainerHigh else colors.surfaceContainer,
        animationSpec = MaterialTheme.motionScheme.fastEffectsSpec(),
        label = "library-chip"
    )
    val tint = when (library.kind) {
        LibraryKind.MOVIE -> colors.tertiary
        LibraryKind.SERIES -> colors.primary
        LibraryKind.ANIME -> colors.secondary
        LibraryKind.OTHER -> colors.onSurfaceVariant
    }
    Surface(
        onClick = { onOpen(library) },
        interactionSource = interaction,
        shape = CircleShape,
        color = container,
        contentColor = colors.onSurface,
        border = if (focused) BorderStroke(2.dp, colors.primary)
        else BorderStroke(1.dp, colors.outlineVariant.copy(alpha = 0.7f)),
        modifier = Modifier.pointerHoverIcon(PointerIcon.Hand).semantics { role = Role.Button }
    ) {
        Row(
            Modifier.heightIn(min = 48.dp).padding(start = 14.dp, end = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(libraryIcon(library.kind), contentDescription = null, tint = tint, modifier = Modifier.size(18.dp))
            Text(library.name, style = MaterialTheme.typography.labelLargeEmphasized, maxLines = 1)
            Text(
                "${library.itemCount} 项",
                style = MaterialTheme.typography.labelSmall,
                color = colors.onSurfaceVariant,
                maxLines = 1
            )
        }
    }
}

internal enum class RailStyle { CONTINUE, POSTER }

/**
 * A horizontal shelf with a player's edge controls: the heading and the
 * "see all" route live above the strip, and the chevrons only appear under a
 * pointer, never over a poster at rest.
 */
@Composable
internal fun HomeRail(
    title: String,
    items: List<MediaItemDto>,
    style: RailStyle,
    kind: ShelfKind,
    onSeeAll: (() -> Unit)?,
    downloaded: (MediaItemDto) -> Boolean,
    menu: @Composable ColumnScope.(item: MediaItemDto, dismiss: () -> Unit) -> Unit,
    onItemPlay: (MediaItemDto) -> Unit,
    horizontal: Dp,
    onItemClick: (MediaItemDto) -> Unit
) {
    if (items.isEmpty()) return
    val state = rememberLazyListState()
    val hover = remember { MutableInteractionSource() }
    val hovered by hover.collectIsHoveredAsState()
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val innerWidth = (maxWidth - horizontal * 2).coerceAtLeast(1.dp)
        val gap = 12.dp
        val wide = maxWidth >= 720.dp
        val width = if (style == RailStyle.CONTINUE) {
            val columns = when {
                innerWidth >= 880.dp -> 3
                innerWidth >= 520.dp -> 2
                else -> 1
            }
            if (columns == 1) (innerWidth * 0.88f).coerceIn(280.dp, 420.dp)
            else (innerWidth - gap * (columns - 1)) / columns
        } else {
            val columns = when {
                innerWidth >= 1050.dp -> 6
                innerWidth >= 850.dp -> 5
                innerWidth >= 650.dp -> 4
                innerWidth >= 450.dp -> 3
                innerWidth >= 300.dp -> 2
                else -> 1
            }
            when {
                columns == 1 -> (innerWidth * 0.62f).coerceIn(150.dp, 240.dp)
                columns == 2 -> (innerWidth * 0.45f).coerceIn(140.dp, 190.dp)
                else -> (innerWidth - gap * (columns - 1)) / columns
            }
        }
        Column {
            Row(
                Modifier.fillMaxWidth().padding(
                    start = horizontal, end = horizontal,
                    top = if (wide) 32.dp else 24.dp,
                    bottom = 12.dp
                ),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    title,
                    Modifier.weight(1f).semantics { heading() },
                    style = if (wide) MaterialTheme.typography.headlineSmallEmphasized
                    else MaterialTheme.typography.titleLargeEmphasized,
                    maxLines = 1, overflow = TextOverflow.Ellipsis
                )
                if (onSeeAll != null) {
                    TextButton(onClick = onSeeAll, modifier = Modifier.heightIn(min = 48.dp)) {
                        Text("查看全部", style = MaterialTheme.typography.labelLargeEmphasized)
                        Spacer(Modifier.width(4.dp))
                        Icon(
                            Icons.AutoMirrored.Filled.KeyboardArrowRight,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }
            Box(Modifier.fillMaxWidth().hoverable(hover)) {
                MediaStrip(state, items, horizontal, spacing = gap) { _, item ->
                    when (style) {
                        RailStyle.CONTINUE -> ContinueCard(
                            item = item,
                            kind = kind,
                            width = width,
                            downloaded = downloaded(item),
                            menu = { dismiss -> menu(item, dismiss) },
                            onPlay = { onItemPlay(item) },
                            onOpen = { onItemClick(item) }
                        )
                        RailStyle.POSTER -> PosterCard(
                            item = item,
                            width = width,
                            shape = CardShape.PORTRAIT,
                            downloaded = downloaded(item),
                            menu = { dismiss -> menu(item, dismiss) },
                            onPlay = { onItemPlay(item) },
                            artwork = { landscape -> ProgrammeArtwork(item, landscape) },
                            caption = { name, detail -> PosterCaption(name, detail, item) },
                            onClick = { onItemClick(item) }
                        )
                    }
                }
                if (hasHoverPointer) {
                    RowChevron(
                        visible = hovered && state.canScrollBackward,
                        left = true,
                        title = title,
                        state = state,
                        modifier = Modifier.align(Alignment.CenterStart).padding(4.dp)
                    )
                    RowChevron(
                        visible = hovered && state.canScrollForward,
                        left = false,
                        title = title,
                        state = state,
                        modifier = Modifier.align(Alignment.CenterEnd).padding(4.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun RowChevron(
    visible: Boolean,
    left: Boolean,
    title: String,
    state: LazyListState,
    modifier: Modifier = Modifier
) {
    val scope = rememberCoroutineScope()
    val label = if (left) "向左滚动$title" else "向右滚动$title"
    fun scroll(direction: Int) {
        val layout = state.layoutInfo
        val viewport = layout.viewportSize.width - layout.beforeContentPadding - layout.afterContentPadding
        val stride = (layout.visibleItemsInfo.firstOrNull()?.size ?: return) + layout.mainAxisItemSpacing
        if (stride > 0) {
            scope.launch {
                state.animateScrollBy((viewport / stride).coerceAtLeast(1) * stride * direction.toFloat())
            }
        }
    }
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(MaterialTheme.motionScheme.fastEffectsSpec()),
        exit = fadeOut(MaterialTheme.motionScheme.fastEffectsSpec()),
        modifier = modifier
    ) {
        Tooltip(label) {
            FilledTonalIconButton(
                onClick = { scroll(if (left) -1 else 1) },
                modifier = Modifier.size(48.dp),
                colors = IconButtonDefaults.filledTonalIconButtonColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.94f),
                    contentColor = MaterialTheme.colorScheme.onSurface
                )
            ) {
                Icon(
                    if (left) Icons.AutoMirrored.Filled.KeyboardArrowLeft
                    else Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    contentDescription = label
                )
            }
        }
    }
}

/**
 * A continue-watching card: still, progress, and a caption with its own play
 * target, so a phone never has to hover to start the next episode.
 */
@Composable
private fun ContinueCard(
    item: MediaItemDto,
    kind: ShelfKind,
    width: Dp,
    downloaded: Boolean,
    menu: @Composable ColumnScope.(dismiss: () -> Unit) -> Unit,
    onPlay: () -> Unit,
    onOpen: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val scale by animateFloatAsState(
        targetValue = if (hovered) 1.03f else 1f,
        animationSpec = MaterialTheme.motionScheme.fastSpatialSpec(),
        label = "continue-scale"
    )
    var menuOpen by remember(item.id) { mutableStateOf(false) }
    var lastPointer by remember { mutableStateOf(PointerType.Unknown) }
    val shape = MaterialTheme.shapes.large
    val position = item.userData.positionMs
    val duration = item.runtimeMs?.takeIf { it > 0 }
    val progress = duration?.let { (position.toDouble() / it).toFloat().coerceIn(0f, 1f) } ?: 0f
    val resume = position > 0 && !item.userData.played
    val nextUp = kind == ShelfKind.NEXT_UP
    val headline = item.seriesName?.takeIf(String::isNotBlank) ?: item.name
    val eyebrow = when {
        nextUp -> "下一集"
        resume -> "继续观看 · ${(progress * 100).roundToInt()}%"
        else -> "继续观看"
    }
    val meta = listOfNotNull(
        item.episodeLabel?.takeIf(String::isNotBlank),
        if (item.kind == ItemKind.EPISODE) formatRuntime(item.runtimeMs)
        else listOfNotNull(item.year?.toString(), formatRuntime(item.runtimeMs)).joinToString(" · ")
    ).joinToString(" · ")
    val playLabel = if (nextUp) "播放下一集" else if (resume) "继续播放" else "播放"
    Box(Modifier.width(width)) {
        Column(
            Modifier.fillMaxWidth().clip(shape).hoverable(interaction)
                .secondaryClick(onPointerType = { lastPointer = it }, onOpen = { menuOpen = true })
                .semantics {
                    stateDescription = if (resume) "已看 ${(progress * 100).roundToInt()}%" else "未观看"
                }
                .combinedClickable(
                    interactionSource = interaction,
                    role = Role.Button,
                    onClickLabel = "查看详情",
                    onClick = onOpen,
                    onLongClickLabel = "打开菜单",
                    onLongClick = { if (lastPointer != PointerType.Mouse) menuOpen = true }
                )
        ) {
            Box(
                Modifier.fillMaxWidth().aspectRatio(16f / 9f)
                    .background(colors.surfaceContainerHigh).clip(shape)
            ) {
                Box(Modifier.fillMaxSize().graphicsLayer { scaleX = scale; scaleY = scale }) {
                    ProgrammeArtwork(item, true)
                }
                if (downloaded) {
                    Surface(
                        Modifier.align(Alignment.TopEnd).padding(8.dp),
                        shape = CircleShape,
                        color = Color.Black.copy(alpha = 0.44f)
                    ) {
                        Icon(
                            Icons.Filled.DownloadDone, contentDescription = null,
                            tint = Color.White, modifier = Modifier.padding(4.dp).size(14.dp)
                        )
                    }
                }
                if (!nextUp && progress > 0.01f && !item.userData.played) {
                    Box(
                        Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(3.dp)
                            .background(Color.Black.copy(alpha = 0.42f))
                    ) {
                        Box(
                            Modifier.fillMaxWidth(progress).fillMaxHeight()
                                .background(colors.tertiaryFixed)
                        )
                    }
                }
            }
            Row(
                Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 2.dp),
                verticalAlignment = Alignment.Top
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(
                        eyebrow,
                        style = type.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = if (nextUp) colors.secondary else colors.tertiary,
                        maxLines = 1
                    )
                    Tooltip(headline) {
                        Text(
                            headline, style = type.titleMediumEmphasized, color = colors.onSurface,
                            maxLines = 2, overflow = TextOverflow.Ellipsis
                        )
                    }
                    if (meta.isNotBlank()) {
                        Text(
                            meta, style = type.bodySmall, color = colors.onSurfaceVariant,
                            maxLines = 1, overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                Spacer(Modifier.width(8.dp))
                Tooltip(playLabel) {
                    FilledTonalIconButton(
                        onClick = onPlay,
                        modifier = Modifier.size(48.dp),
                        colors = IconButtonDefaults.filledTonalIconButtonColors(
                            containerColor = colors.primaryContainer,
                            contentColor = colors.onPrimaryContainer
                        )
                    ) {
                        Icon(Icons.Filled.PlayArrow, contentDescription = playLabel)
                    }
                }
            }
        }
        AppMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
            menu { menuOpen = false }
        }
    }
}

@Composable
private fun PosterCaption(name: String, detail: String, item: MediaItemDto) {
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    val rating = item.communityRating?.takeIf { it.isFinite() && it > 0 }
        ?.let { (it * 10).roundToInt() / 10.0 }
    Column(
        Modifier.fillMaxWidth().padding(start = 2.dp, end = 2.dp, top = 10.dp, bottom = 2.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        Tooltip(name) {
            Text(
                name, style = type.titleSmallEmphasized, color = colors.onSurface,
                maxLines = 2, overflow = TextOverflow.Ellipsis
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (detail.isNotBlank()) {
                Text(
                    detail, style = type.bodySmall, color = colors.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
            }
            if (rating != null) {
                Spacer(Modifier.width(4.dp))
                Icon(Icons.Filled.Star, contentDescription = null, modifier = Modifier.size(11.dp), tint = colors.tertiary)
                Spacer(Modifier.width(2.dp))
                Text(rating.toString(), style = type.labelSmall, color = colors.onSurfaceVariant, maxLines = 1)
            }
        }
    }
}

@Composable
private fun ProgrammeArtwork(item: MediaItemDto, landscape: Boolean) {
    val candidates = remember(item.posterUrl, item.backdropUrl, item.kind, landscape) {
        val urls = if (landscape) listOf(item.backdropUrl, item.posterUrl)
        else listOf(item.posterUrl, item.backdropUrl)
        urls.filterNotNull().filter(String::isNotBlank).distinct()
    }
    var attempt by remember(item.id, candidates) { mutableIntStateOf(0) }
    val image = candidates.getOrNull(attempt)
    if (image != null) {
        AsyncImage(
            model = image, contentDescription = null, contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(), onError = { attempt = candidates.indexOf(image) + 1 }
        )
    } else {
        // A quiet stock mark, not a second illustration competing with the billboard.
        val colors = MaterialTheme.colorScheme
        Box(
            Modifier.fillMaxSize().background(
                Brush.linearGradient(listOf(colors.surfaceContainerHigh, colors.surfaceContainer))
            ).clearAndSetSemantics { },
            contentAlignment = Alignment.Center
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Surface(shape = CircleShape, color = colors.surfaceContainerHighest) {
                    Icon(
                        when (item.kind) {
                            ItemKind.MOVIE -> Icons.Outlined.Movie
                            ItemKind.EPISODE -> Icons.Outlined.Slideshow
                            else -> Icons.Outlined.Tv
                        },
                        contentDescription = null, tint = colors.onSurfaceVariant,
                        modifier = Modifier.padding(12.dp).size(24.dp)
                    )
                }
                Text(
                    if (landscape) "暂无剧照" else "暂无海报",
                    style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant
                )
            }
        }
    }
}
