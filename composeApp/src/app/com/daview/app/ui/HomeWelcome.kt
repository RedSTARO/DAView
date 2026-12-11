@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package com.daview.app.ui

import androidx.compose.foundation.background
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.outlined.Cloud
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.VideoLibrary
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.daview.app.data.AppState
import com.daview.app.data.Screen

@Composable
internal fun HomeWelcome(
    state: AppState, shortPane: Boolean, margin: Dp, firstRun: Boolean, scanning: Boolean, canStartScan: Boolean
) {
    val storageReady = state.serverInfo?.storageConfigured == true
    val step = when {
        !storageReady -> SetupStage.Connect
        firstRun -> SetupStage.Add
        scanning -> SetupStage.Scanning
        else -> SetupStage.Scan
    }
    var pickingFolder by rememberSaveable { mutableStateOf(false) }
    if (pickingFolder && storageReady) WebDavPickerDialog(state) { pickingFolder = false }
    Column(Modifier.fillMaxWidth()) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val heroMargin = pageMargin(maxWidth)
            val growth = (LocalDensity.current.fontScale - 1f).coerceAtLeast(0f)
            val height = if (shortPane) (300f + 140f * growth).dp
            else (maxWidth * 0.54f).coerceIn(360.dp, 480.dp) + (100f * growth).dp
            val titleStyle = when {
                shortPane -> MaterialTheme.typography.headlineMediumEmphasized
                maxWidth >= 900.dp -> MaterialTheme.typography.displayLargeEmphasized
                else -> MaterialTheme.typography.displayMediumEmphasized
            }
            HeroBillboard(
                height = height,
                artwork = { area -> ProjectionArtwork(area) }
            ) {
                WelcomeScrim(Modifier.matchParentSize())
                Column(
                    Modifier.fillMaxWidth().heightIn(min = height).padding(
                        horizontal = heroMargin,
                        vertical = if (shortPane) 20.dp else 36.dp
                    ),
                    verticalArrangement = Arrangement.Bottom
                ) {
                    Column(
                        Modifier.widthIn(max = 560.dp),
                        verticalArrangement = Arrangement.spacedBy(if (shortPane) 8.dp else 12.dp)
                    ) {
                        Surface(shape = CircleShape, color = Color.Black.copy(alpha = 0.36f), contentColor = Color.White) {
                            Row(
                                Modifier.padding(start = 10.dp, end = 12.dp, top = 5.dp, bottom = 5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(7.dp)
                            ) {
                                Box(Modifier.size(6.dp).background(MaterialTheme.colorScheme.tertiaryFixed, CircleShape))
                                Text(
                                    if (firstRun) "还没有媒体库" else "片库里还没有内容",
                                    style = MaterialTheme.typography.labelLargeEmphasized,
                                    color = Color.White, maxLines = 1
                                )
                            }
                        }
                        Text(
                            step.title, Modifier.semantics { heading() },
                            style = titleStyle.copy(lineBreak = LineBreak.Heading), color = Color.White
                        )
                        Text(
                            step.description, style = MaterialTheme.typography.bodyLarge,
                            color = Color.White.copy(alpha = 0.80f), maxLines = 2, overflow = TextOverflow.Ellipsis
                        )
                        if (step != SetupStage.Scanning) {
                            WelcomeButton(
                                label = step.action, icon = step.icon,
                                compact = shortPane,
                                onClick = {
                                    when (step) {
                                        SetupStage.Connect -> state.switchTo(Screen.Settings)
                                        SetupStage.Add -> pickingFolder = true
                                        SetupStage.Scan -> state.scanAllLibraries()
                                        SetupStage.Scanning -> Unit
                                    }
                                }
                            )
                        }
                    }
                }
            }
        }
        if (firstRun) SetupGuide(margin, storageReady)
    }
}

private enum class SetupStage(val title: String, val description: String, val action: String, val icon: ImageVector) {
    Connect("连接你的片库", "把 WebDAV 上的电影和剧集收进 DAView，片库会整理成节目单。", "连接 WebDAV", Icons.Outlined.Cloud),
    Add("选一个影片目录", "WebDAV 已配置。选好目录后，DAView 会扫描影片并整理成片库。", "添加媒体库", Icons.Outlined.FolderOpen),
    Scan("扫描你的影片", "片库已经建好。扫描目录里的视频，影片和剧集就会出现在这里。", "扫描全部媒体库", Icons.Filled.Refresh),
    Scanning("正在整理片库", "扫描发现的影片会出现在这里。你可以离开此页，扫描会继续。", "", Icons.Outlined.VideoLibrary)
}

@Composable
private fun WelcomeScrim(modifier: Modifier) {
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    Box(
        modifier.drawBehind {
            drawRect(
                Brush.horizontalGradient(
                    colors = listOf(Color.Black.copy(alpha = 0.44f), Color.Transparent),
                    startX = if (rtl) size.width else 0f,
                    endX = if (rtl) 0f else size.width
                )
            )
        }
    )
}

@Composable
private fun WelcomeButton(label: String, icon: ImageVector, compact: Boolean, onClick: () -> Unit) {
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
        Icon(icon, contentDescription = null, modifier = Modifier.size(if (compact) 20.dp else 24.dp))
        Spacer(Modifier.size(8.dp))
        Text(
            label,
            style = if (compact) MaterialTheme.typography.labelLargeEmphasized
            else MaterialTheme.typography.titleMediumEmphasized
        )
    }
}

@Composable
private fun SetupGuide(margin: Dp, storageReady: Boolean) {
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    Column(
        Modifier.fillMaxWidth().padding(start = margin, end = margin, top = 28.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.size(6.dp).background(colors.tertiary, CircleShape))
            Text("开始使用", style = type.titleLargeEmphasized, modifier = Modifier.semantics { heading() })
            Text("2 步", style = type.labelMedium, color = colors.onSurfaceVariant)
        }
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val paired = maxWidth >= 548.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
            val first: @Composable (Modifier) -> Unit = { area ->
                GuideStep(
                    "01", if (storageReady) "WebDAV 已配置" else "连接存储",
                    "在设置中填写地址与账号。",
                    active = !storageReady, complete = storageReady, modifier = area
                )
            }
            val second: @Composable (Modifier) -> Unit = { area ->
                GuideStep(
                    "02", "选择目录", "选择目录，自动扫描影片。",
                    active = storageReady, complete = false, modifier = area
                )
            }
            if (paired) Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                first(Modifier.weight(1f).fillMaxHeight())
                second(Modifier.weight(1f).fillMaxHeight())
            } else Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                first(Modifier.fillMaxWidth())
                second(Modifier.fillMaxWidth())
            }
        }
    }
}

@Composable
private fun GuideStep(
    number: String,
    title: String,
    hint: String,
    active: Boolean,
    complete: Boolean,
    modifier: Modifier
) {
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    val container = if (active) colors.surfaceContainer else colors.surfaceContainerLow
    Row(
        modifier.background(container, MaterialTheme.shapes.large)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        val discColor = when {
            complete -> colors.tertiaryContainer
            active -> colors.primaryContainer
            else -> colors.surfaceContainerHighest
        }
        val ink = when {
            complete -> colors.onTertiaryContainer
            active -> colors.onPrimaryContainer
            else -> colors.onSurfaceVariant
        }
        val discSize = 40.dp * LocalDensity.current.fontScale.coerceIn(1f, 1.35f)
        Box(Modifier.size(discSize).background(discColor, CircleShape), contentAlignment = Alignment.Center) {
            if (complete) Icon(Icons.Filled.Check, null, tint = ink)
            else Text(number, style = type.labelLargeEmphasized, color = ink)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title, style = type.titleMediumEmphasized, color = colors.onSurface, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(hint, style = type.bodyMedium, color = colors.onSurfaceVariant)
        }
    }
}
