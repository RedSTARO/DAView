@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package com.daview.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Tv
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.border
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.daview.shared.model.ItemKind
import com.daview.shared.model.MediaItemDto
import kotlin.math.roundToInt

internal const val ProgrammeArtworkTag = "home-programme-artwork"

/**
 * The full-bleed artwork, two scrims and the content that sits over it.
 * Shared by the featured title and the first-run welcome so both open the
 * page the same way.
 */
@Composable
internal fun HeroBillboard(
    height: Dp,
    modifier: Modifier = Modifier,
    artwork: @Composable (Modifier) -> Unit,
    content: @Composable BoxScope.() -> Unit
) {
    Box(modifier.fillMaxWidth().heightIn(min = height).clipToBounds()) {
        artwork(Modifier.matchParentSize())
        HeroScrims(Modifier.matchParentSize())
        content()
    }
}

@Composable
private fun HeroScrims(modifier: Modifier) {
    val surface = MaterialTheme.colorScheme.surface
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    Canvas(modifier) {
        // Darken the reading edge and the bottom, then hand the last few
        // pixels back to the page so the billboard has no hard cut.
        drawRect(
            Brush.verticalGradient(
                colorStops = arrayOf(
                    0f to Color.Transparent,
                    0.42f to Color.Transparent,
                    0.66f to Color.Black.copy(alpha = 0.34f),
                    1f to Color.Black.copy(alpha = 0.90f)
                )
            )
        )
        drawRect(
            Brush.horizontalGradient(
                colors = listOf(
                    Color.Black.copy(alpha = 0.58f),
                    Color.Black.copy(alpha = 0.16f),
                    Color.Transparent
                ),
                startX = if (rtl) size.width else 0f,
                endX = if (rtl) 0f else size.width
            )
        )
        val fade = 28.dp.toPx()
        drawRect(
            Brush.verticalGradient(
                colors = listOf(Color.Transparent, surface),
                startY = size.height - fade,
                endY = size.height
            )
        )
    }
}

/**
 * The featured title: one still, a dark reading scrim, and the title,
 * metadata and actions a player expects at the top of the library.
 */
@Composable
internal fun HomeSpotlight(
    item: MediaItemDto,
    label: String,
    shortPane: Boolean,
    onPlay: () -> Unit,
    onOpen: () -> Unit,
    onSeries: (() -> Unit)?,
    modifier: Modifier = Modifier,
    onFavorite: (() -> Unit)? = null,
    menu: @Composable ColumnScope.(dismiss: () -> Unit) -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    var menuOpen by remember(item.id) { mutableStateOf(false) }
    val dismiss = { menuOpen = false }
    val openMenu = { menuOpen = true }

    // A still can be stored as a poster. Try both real sources before falling
    // back to the illustrated cover.
    val sources = remember(item.backdropUrl, item.posterUrl) {
        listOfNotNull(item.backdropUrl, item.posterUrl).filter(String::isNotBlank).distinct()
    }
    var failed by remember(item.id, sources) { mutableStateOf(emptySet<String>()) }
    val image = sources.firstOrNull { it !in failed }
    val series = item.seriesName?.takeIf(String::isNotBlank)
    val title = series ?: item.name
    val episode = if (item.kind == ItemKind.EPISODE) {
        listOfNotNull(item.episodeLabel, item.name.takeIf { it.isNotBlank() && it != series })
            .joinToString(" · ")
    } else {
        ""
    }
    val facts = buildList {
        item.year?.let { add(it.toString()) }
        when (item.kind) {
            ItemKind.SERIES -> item.episodeCount?.takeIf { it > 0 }?.let { add("全 $it 集") }
                ?: item.childCount?.let { add("$it 季") }
            ItemKind.SEASON -> item.episodeCount?.takeIf { it > 0 }?.let { add("$it 集") }
            else -> formatRuntime(item.runtimeMs)?.let(::add)
        }
    }
    val rating = item.communityRating?.takeIf { it.isFinite() && it > 0 }?.let { (it * 10).roundToInt() / 10.0 }
    val genres = item.genres.filter(String::isNotBlank).take(2)
    val overview = item.overview?.takeIf(String::isNotBlank)
    val resume = item.userData.positionMs > 0 && !item.userData.played
    val playLabel = if (resume) "继续播放" else "播放"
    val favorite = item.userData.favorite
    val kind = when (item.kind) {
        ItemKind.MOVIE -> "电影"
        ItemKind.SERIES, ItemKind.SEASON -> "剧集"
        ItemKind.EPISODE -> "剧集"
    }

    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val margin = pageMargin(maxWidth)
        val fontScale = LocalDensity.current.fontScale
        val growth = (fontScale - 1f).coerceAtLeast(0f)
        val height = if (shortPane) (300f + 150f * growth).dp
        else (maxWidth * 0.40f).coerceIn(380.dp, 480.dp) + (120f * growth).dp
        val wide = maxWidth >= 620.dp
        val compact = shortPane || maxWidth < 420.dp
        val titleStyle = when {
            shortPane -> type.headlineLargeEmphasized
            // A display size at 2x no longer fits a four-character title on a
            // phone; step down one rung instead of leaving an orphan line.
            fontScale >= 1.6f -> type.headlineLargeEmphasized
            maxWidth >= 900.dp -> type.displayLargeEmphasized
            else -> type.displayMediumEmphasized
        }
        HeroBillboard(
            height = height,
            modifier = modifier,
            artwork = { area ->
                if (image == null) {
                    ProjectionArtwork(area.testTag(ProgrammeArtworkTag))
                } else {
                    key(item.id, image) {
                        AsyncImage(
                            model = image,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            alignment = if (maxWidth < 600.dp) Alignment.CenterEnd else Alignment.Center,
                            modifier = area.background(colors.surfaceContainerHigh).testTag(ProgrammeArtworkTag),
                            onError = { failed = failed + image }
                        )
                    }
                }
            }
        ) {
            Column(
                Modifier.fillMaxWidth().heightIn(min = height).padding(
                    horizontal = margin,
                    vertical = if (shortPane) 20.dp else 40.dp
                ),
                verticalArrangement = Arrangement.Bottom
            ) {
                Column(
                    Modifier.widthIn(max = 680.dp),
                    verticalArrangement = Arrangement.spacedBy(if (shortPane) 8.dp else 12.dp)
                ) {
                    HeroTag(label, kind)
                    HeroTitle(title, titleStyle, onOpen, openMenu)
                    if (episode.isNotEmpty()) {
                        Text(
                            episode, style = type.titleMedium,
                            color = Color.White.copy(alpha = 0.85f),
                            maxLines = 2, overflow = TextOverflow.Ellipsis
                        )
                    }
                    if (facts.isNotEmpty() || rating != null || genres.isNotEmpty()) {
                        HeroMeta(facts, rating, genres)
                    }
                    if (overview != null && !shortPane) {
                        Text(
                            overview,
                            style = type.bodyMedium,
                            color = Color.White.copy(alpha = 0.72f),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.widthIn(max = 540.dp)
                        )
                    }
                    if (resume) HeroProgress(item)
                    FlowRow(
                        modifier = Modifier.padding(top = if (shortPane) 2.dp else 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        itemVerticalAlignment = Alignment.CenterVertically
                    ) {
                        HeroPlayButton(playLabel, onPlay, compact)
                        HeroGlassButton("详情", Icons.Outlined.Info, onOpen, compact)
                        if (wide && onFavorite != null) {
                            HeroGlassIcon(
                                icon = if (favorite) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                                description = if (favorite) "取消收藏" else "收藏",
                                onClick = onFavorite,
                                tint = if (favorite) colors.tertiaryFixed else Color.White
                            )
                        }
                        if (wide && onSeries != null) {
                            HeroGlassButton("整部剧", Icons.Outlined.Tv, onSeries, compact)
                        }
                        Box {
                            HeroGlassIcon(Icons.Filled.MoreHoriz, "更多操作", openMenu)
                            AppMenu(expanded = menuOpen, onDismissRequest = dismiss) {
                                if (onSeries != null && !wide) {
                                    DropdownMenuItem(
                                        text = { Text("整部剧") },
                                        leadingIcon = { Icon(Icons.Outlined.Tv, contentDescription = null) },
                                        onClick = { dismiss(); onSeries() }
                                    )
                                }
                                menu(dismiss)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HeroTag(label: String, kind: String) {
    Surface(shape = CircleShape, color = Color.Black.copy(alpha = 0.36f), contentColor = Color.White) {
        Row(
            Modifier.padding(start = 10.dp, end = 12.dp, top = 5.dp, bottom = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp)
        ) {
            Box(Modifier.size(6.dp).background(MaterialTheme.colorScheme.tertiaryFixed, CircleShape))
            Text(label, style = MaterialTheme.typography.labelLargeEmphasized, color = Color.White, maxLines = 1)
            Box(Modifier.size(3.dp).background(Color.White.copy(alpha = 0.45f), CircleShape))
            Text(kind, style = MaterialTheme.typography.labelMedium, color = Color.White.copy(alpha = 0.76f), maxLines = 1)
        }
    }
}

@Composable
private fun HeroTitle(headline: String, style: TextStyle, onOpen: () -> Unit, onMenu: () -> Unit) {
    var lastPointer by remember { mutableStateOf(PointerType.Unknown) }
    CompositionLocalProvider(LocalContentColor provides Color.White) {
        Tooltip(headline) {
            Box(
                Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small)
                    .secondaryClick(onPointerType = { lastPointer = it }, onOpen = { onMenu() })
                    .semantics { onLongClick(label = "打开菜单") { onMenu(); true } }
                    .combinedClickable(
                        role = Role.Button,
                        onClickLabel = "查看详情",
                        onClick = onOpen,
                        onLongClickLabel = "打开菜单",
                        onLongClick = { if (lastPointer != PointerType.Mouse) onMenu() }
                    ).heightIn(min = 48.dp),
                contentAlignment = Alignment.CenterStart
            ) {
                Text(
                    headline, style = style.copy(lineBreak = LineBreak.Heading), color = Color.White,
                    maxLines = 2, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(vertical = 2.dp).semantics { heading() }
                )
            }
        }
    }
}

@Composable
private fun HeroMeta(facts: List<String>, rating: Double?, genres: List<String>) {
    val accent = MaterialTheme.colorScheme.tertiaryFixed
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
        itemVerticalAlignment = Alignment.CenterVertically
    ) {
        facts.forEachIndexed { index, fact ->
            if (index > 0) FactDot()
            Text(fact, style = MaterialTheme.typography.labelLarge, color = Color.White.copy(alpha = 0.82f))
        }
        if (rating != null) {
            if (facts.isNotEmpty()) FactDot()
            Icon(
                Icons.Filled.Star, contentDescription = null,
                modifier = Modifier.size(14.dp), tint = accent
            )
            Text(
                rating.toString(),
                style = MaterialTheme.typography.labelLargeEmphasized,
                color = Color.White.copy(alpha = 0.94f)
            )
        }
        genres.forEachIndexed { index, genre ->
            if (facts.isNotEmpty() || rating != null || index > 0) FactDot()
            Text(genre, style = MaterialTheme.typography.labelLarge, color = Color.White.copy(alpha = 0.68f))
        }
    }
}

@Composable
private fun FactDot() {
    Box(Modifier.size(3.dp).background(Color.White.copy(alpha = 0.38f), CircleShape))
}

@Composable
private fun HeroProgress(item: MediaItemDto) {
    val position = item.userData.positionMs
    val duration = item.runtimeMs?.takeIf { it > 0 }
    val accent = MaterialTheme.colorScheme.tertiaryFixed
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "已看 ${formatDuration(position)}",
                style = MaterialTheme.typography.labelMedium,
                color = Color.White.copy(alpha = 0.88f)
            )
            Spacer(Modifier.weight(1f))
            if (duration != null) {
                Text(
                    formatDuration(duration),
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White.copy(alpha = 0.60f)
                )
            }
        }
        if (duration != null) {
            LinearProgressIndicator(
                progress = { (position.toDouble() / duration).toFloat().coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth().height(4.dp).clip(CircleShape)
                    .semantics { contentDescription = "观看进度" },
                color = accent,
                trackColor = Color.White.copy(alpha = 0.26f),
                gapSize = 0.dp,
                drawStopIndicator = {}
            )
        }
    }
}

@Composable
private fun HeroPlayButton(label: String, onClick: () -> Unit, compact: Boolean) {
    val height = if (compact) 48.dp else 56.dp
    Button(
        onClick = onClick,
        modifier = Modifier.heightIn(min = height),
        shapes = ButtonDefaults.shapesFor(height),
        contentPadding = ButtonDefaults.contentPaddingFor(height),
        colors = ButtonDefaults.buttonColors(
            containerColor = Color.White,
            contentColor = Color(0xFF101014)
        )
    ) {
        Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(if (compact) 20.dp else 24.dp))
        Spacer(Modifier.size(8.dp))
        Text(
            label,
            style = if (compact) MaterialTheme.typography.labelLargeEmphasized
            else MaterialTheme.typography.titleMediumEmphasized
        )
    }
}

@Composable
private fun HeroGlassButton(label: String, icon: ImageVector, onClick: () -> Unit, compact: Boolean) {
    val height = if (compact) 48.dp else 56.dp
    Button(
        onClick = onClick,
        modifier = Modifier.heightIn(min = height),
        shapes = ButtonDefaults.shapesFor(height),
        contentPadding = ButtonDefaults.contentPaddingFor(height),
        colors = ButtonDefaults.buttonColors(
            containerColor = Color.White.copy(alpha = 0.16f),
            contentColor = Color.White
        ),
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.18f))
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(if (compact) 18.dp else 20.dp))
        Spacer(Modifier.size(8.dp))
        Text(
            label,
            style = if (compact) MaterialTheme.typography.labelLargeEmphasized
            else MaterialTheme.typography.titleMediumEmphasized
        )
    }
}

@Composable
private fun HeroGlassIcon(
    icon: ImageVector,
    description: String,
    onClick: () -> Unit,
    tint: Color = Color.White
) {
    Tooltip(description) {
        FilledTonalIconButton(
            onClick = onClick,
            modifier = Modifier.size(48.dp).clip(CircleShape)
                .border(1.dp, Color.White.copy(alpha = 0.18f), CircleShape),
            colors = IconButtonDefaults.filledTonalIconButtonColors(
                containerColor = Color.White.copy(alpha = 0.16f),
                contentColor = Color.White
            )
        ) {
            Icon(icon, contentDescription = description, tint = tint)
        }
    }
}
