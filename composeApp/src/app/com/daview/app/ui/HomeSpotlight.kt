@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package com.daview.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.Tv
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.daview.shared.model.MediaItemDto
import kotlin.math.roundToInt

/** The facing pages of the home programme: an opaque reading surface and a separate, unlettered image. */
@Composable
internal fun ProgrammeCover(
    shortPane: Boolean,
    hasImage: Boolean = false,
    modifier: Modifier = Modifier,
    artwork: @Composable (Modifier) -> Unit = { ProjectionArtwork(it) },
    copy: @Composable (sideBySide: Boolean) -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val outer = MaterialTheme.shapes.extraLarge
    val inner = MaterialTheme.shapes.extraSmall.topStart
    val fontScale = LocalDensity.current.fontScale
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val seam = 4.dp
        // Programme proportions, not window classes: leave space for scaled type on the copy page.
        val copyWidth = maxOf(maxWidth * 0.52f, 288.dp * fontScale.coerceAtLeast(1f))
        val beside = maxWidth != Dp.Infinity && (hasImage || !shortPane) && maxWidth >= 600.dp && maxWidth - copyWidth - seam >= 224.dp
        val above = !beside && !shortPane && (hasImage || (maxWidth >= 320.dp && fontScale <= 1.5f))
        val copyShape = when {
            beside -> outer.copy(topEnd = inner, bottomEnd = inner)
            above -> outer.copy(topStart = inner, topEnd = inner)
            else -> outer
        }
        val copyPage: @Composable (Modifier) -> Unit = { area ->
            Surface(area, shape = copyShape, color = colors.primaryContainer, contentColor = colors.onPrimaryContainer) {
                copy(beside)
            }
        }
        if (beside) {
            Box(Modifier.fillMaxWidth()) {
                copyPage(Modifier.width(copyWidth))
                // A crop can never dictate the row height. Start padding also mirrors the seam in RTL.
                artwork(Modifier.matchParentSize().padding(start = copyWidth + seam)
                    .clip(outer.copy(topStart = inner, bottomStart = inner)).testTag(ProgrammeArtworkTag))
            }
        } else {
            val bannerHeight = (maxWidth * 0.44f).coerceIn(104.dp, 184.dp)
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(seam)) {
                if (above) {
                    artwork(Modifier.fillMaxWidth().height(bannerHeight)
                        .clip(outer.copy(bottomStart = inner, bottomEnd = inner)).testTag(ProgrammeArtworkTag))
                }
                copyPage(Modifier.fillMaxWidth())
            }
        }
    }
}

internal const val ProgrammeArtworkTag = "home-programme-artwork"

@Composable
internal fun HomeSpotlight(
    item: MediaItemDto,
    label: String,
    shortPane: Boolean,
    onPlay: () -> Unit,
    onOpen: () -> Unit,
    onSeries: (() -> Unit)?,
    modifier: Modifier = Modifier,
    menu: @Composable ColumnScope.(dismiss: () -> Unit) -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    var menuOpen by remember(item.id) { mutableStateOf(false) }
    val dismiss = { menuOpen = false }
    val openMenu = { menuOpen = true }

    // A still can be stored as a poster. Try both real sources before using the illustrated cover.
    val sources = remember(item.backdropUrl, item.posterUrl) {
        listOfNotNull(item.backdropUrl, item.posterUrl).filter(String::isNotBlank).distinct()
    }
    var failed by remember(item.id, sources) { mutableStateOf(emptySet<String>()) }
    val image = sources.firstOrNull { it !in failed }
    val series = item.seriesName?.takeIf(String::isNotBlank)
    val headline = series ?: item.name
    val episode = listOfNotNull(item.episodeLabel, item.name.takeIf { series != null && it.isNotBlank() && it != series })
        .joinToString(" · ")
    val facts = listOfNotNull(
        item.year?.toString(), formatRuntime(item.runtimeMs),
        item.communityRating?.takeIf { it.isFinite() && it > 0 }?.let { "评分 ${(it * 10).roundToInt() / 10.0}" }
    ).joinToString(" · ")
    val resume = item.userData.positionMs > 0 && !item.userData.played
    val playLabel = if (resume) "继续播放" else "播放"

    ProgrammeCover(shortPane, hasImage = image != null, modifier = modifier, artwork = { area ->
        if (image == null) ProjectionArtwork(area)
        else key(item.id, image) {
            AsyncImage(
                model = image, contentDescription = null, contentScale = ContentScale.Crop,
                modifier = area.background(colors.surfaceContainerHigh), onError = { failed = failed + image }
            )
        }
    }) { beside ->
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val inset = if (shortPane || maxWidth < 320.dp) 16.dp else 24.dp
            val room = maxWidth - inset * 2
            val largePlay = !shortPane && room >= 248.dp && LocalDensity.current.fontScale <= 1.5f
            val inlineSeries = onSeries != null && fitsSeriesAction(room, playLabel, largePlay)
            val titleStyle = when {
                shortPane -> type.headlineSmallEmphasized
                beside && maxWidth >= 400.dp -> type.displayMediumEmphasized
                beside -> type.displaySmallEmphasized
                else -> type.headlineLargeEmphasized
            }
            Column(
                Modifier.fillMaxWidth().padding(horizontal = inset, vertical = if (shortPane) 8.dp else 16.dp),
                verticalArrangement = Arrangement.spacedBy(if (shortPane) 4.dp else 8.dp)
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) {
                        Surface(
                            shape = MaterialTheme.shapes.extraSmall,
                            color = colors.tertiaryContainer, contentColor = colors.onTertiaryContainer
                        ) {
                            Text(label, Modifier.padding(horizontal = 8.dp, vertical = 4.dp), style = type.labelLargeEmphasized)
                        }
                    }
                    // Keep even the overflow off the photograph. Anchor the popup to its real button.
                    Box {
                        Tooltip("更多操作") {
                            IconButton(onClick = openMenu) {
                                Icon(Icons.Filled.MoreHoriz, contentDescription = "更多操作", tint = colors.onPrimaryContainer)
                            }
                        }
                        AppMenu(expanded = menuOpen, onDismissRequest = dismiss) {
                            if (onSeries != null && !inlineSeries) {
                                DropdownMenuItem(
                                    text = { Text("整部剧") }, leadingIcon = { Icon(Icons.Outlined.Tv, contentDescription = null) },
                                    onClick = { dismiss(); onSeries() }
                                )
                            }
                            menu(dismiss)
                        }
                    }
                }
                key(item.id) { SpotlightTitle(headline, titleStyle, onOpen, openMenu) }
                if (episode.isNotEmpty() || facts.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (episode.isNotEmpty()) Text(episode, style = type.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        if (facts.isNotEmpty()) Text(facts, style = type.bodyMedium)
                    }
                }
                if (resume) SpotlightProgress(item)
                FlowRow(
                    modifier = Modifier.padding(top = if (shortPane) 0.dp else 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(ActionGap),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    itemVerticalAlignment = Alignment.CenterVertically
                ) {
                    PrimaryPageAction(playLabel, Icons.Filled.PlayArrow, onPlay, largeTarget = largePlay)
                    val small = ButtonDefaults.MinHeight
                    OutlinedButton(
                        onClick = onOpen, shapes = ButtonDefaults.shapesFor(small),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.onPrimaryContainer),
                        border = BorderStroke(1.dp, colors.onPrimaryContainer), contentPadding = ButtonDefaults.contentPaddingFor(small)
                    ) { Text("详情", maxLines = 1) }
                    if (onSeries != null && inlineSeries) {
                        TextButton(
                            onClick = onSeries, colors = ButtonDefaults.textButtonColors(contentColor = colors.onPrimaryContainer),
                            contentPadding = ButtonDefaults.contentPaddingFor(small)
                        ) { Text("整部剧", maxLines = 1) }
                    }
                }
            }
        }
    }
}

private val ActionGap = 8.dp

/** The optional series link only leaves overflow if the real button labels fit on a single line. */
@Composable
private fun fitsSeriesAction(room: Dp, playLabel: String, largePlay: Boolean): Boolean {
    val density = LocalDensity.current
    val direction = LocalLayoutDirection.current
    val type = MaterialTheme.typography
    val measurer = rememberTextMeasurer()
    val small = ButtonDefaults.MinHeight
    fun buttonWidth(text: String, style: TextStyle, height: Dp = small, icon: Dp = 0.dp): Dp {
        val labelWidth = with(density) { measurer.measure(text, style, softWrap = false, maxLines = 1).size.width.toDp() }
        val padding = ButtonDefaults.contentPaddingFor(height)
        return (labelWidth + padding.calculateLeftPadding(direction) + padding.calculateRightPadding(direction) + icon)
            .coerceAtLeast(ButtonDefaults.MinWidth)
    }
    val playWidth = if (largePlay) buttonWidth(playLabel, type.titleMediumEmphasized, ButtonDefaults.MediumContainerHeight, 24.dp + ActionGap)
        else buttonWidth(playLabel, type.labelLargeEmphasized, icon = 20.dp + ActionGap)
    return playWidth + buttonWidth("详情", type.labelLarge) + buttonWidth("整部剧", type.labelLarge) + ActionGap * 2 + 2.dp <= room
}

@Composable
private fun SpotlightTitle(headline: String, style: TextStyle, onOpen: () -> Unit, onMenu: () -> Unit) {
    var lastPointer by remember { mutableStateOf(PointerType.Unknown) }
    Tooltip(headline) {
        Box(
            Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small)
                .secondaryClick(onPointerType = { lastPointer = it }, onOpen = { onMenu() })
                // Assistive technology can invoke a long-click with no new pointer event.
                .semantics { onLongClick(label = "打开菜单") { onMenu(); true } }
                .combinedClickable(
                    role = Role.Button, onClickLabel = "查看详情", onClick = onOpen, onLongClickLabel = "打开菜单",
                    onLongClick = { if (lastPointer != PointerType.Mouse) onMenu() }
                ).heightIn(min = 48.dp),
            contentAlignment = Alignment.CenterStart
        ) {
            Text(headline, style = style, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.semantics { heading() })
        }
    }
}

@Composable
private fun SpotlightProgress(item: MediaItemDto) {
    val colors = MaterialTheme.colorScheme
    val position = item.userData.positionMs
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("已看 ${formatDuration(position)}", style = MaterialTheme.typography.labelLarge)
        item.runtimeMs?.takeIf { it > 0 }?.let { duration ->
            LinearProgressIndicator(
                progress = { (position.toDouble() / duration).toFloat().coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth().semantics { contentDescription = "观看进度" },
                color = colors.onPrimaryContainer, trackColor = colors.onPrimaryContainer.copy(alpha = 0.24f)
            )
        }
    }
}
