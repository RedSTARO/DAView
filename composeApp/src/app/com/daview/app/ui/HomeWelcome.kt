@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package com.daview.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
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
    Column(Modifier.fillMaxWidth().padding(horizontal = margin), verticalArrangement = Arrangement.spacedBy(20.dp)) {
        ProgrammeCover(shortPane = shortPane) { beside ->
            val type = MaterialTheme.typography
            val colors = MaterialTheme.colorScheme
            val inset = if (beside) 32.dp else if (shortPane) 16.dp else 20.dp
            Column(
                Modifier.fillMaxWidth().padding(inset),
                verticalArrangement = Arrangement.spacedBy(if (shortPane) 8.dp else 12.dp)
            ) {
                Surface(color = colors.tertiaryContainer, contentColor = colors.onTertiaryContainer, shape = MaterialTheme.shapes.extraSmall) {
                    Text(if (firstRun) "还没有媒体库" else "媒体库里还没有内容",
                        Modifier.padding(horizontal = 8.dp, vertical = 4.dp), style = type.labelLargeEmphasized)
                }
                Text(step.title, Modifier.semantics { heading() }, style = when {
                    beside -> type.displayMediumEmphasized
                    shortPane -> type.headlineMediumEmphasized
                    else -> type.headlineLargeEmphasized
                })
                Text(step.description, Modifier.widthIn(max = 440.dp), style = type.bodyLarge)
                if (step != SetupStage.Scanning) {
                    PrimaryPageAction(step.action, step.icon, modifier = Modifier.padding(top = 4.dp),
                        largeTarget = !shortPane, enabled = step != SetupStage.Scan || canStartScan, onClick = {
                        when (step) {
                            SetupStage.Connect -> state.switchTo(Screen.Settings)
                            SetupStage.Add -> pickingFolder = true
                            SetupStage.Scan -> state.scanAllLibraries()
                            SetupStage.Scanning -> Unit
                        }
                    })
                }
            }
        }
        if (firstRun) SetupGuide(storageReady)
    }
}

private enum class SetupStage(val title: String, val description: String, val action: String, val icon: ImageVector) {
    Connect("从这里开场", "把 WebDAV 上的电影和剧集收进片库。", "连接 WebDAV", Icons.Outlined.Cloud),
    Add("选一个影片目录", "WebDAV 已配置。选好目录后，DAView 会扫描影片，整理成你的片库。", "添加媒体库", Icons.Outlined.FolderOpen),
    Scan("让影片入场", "媒体库已经建好。扫描目录里的视频，影片和剧集就会出现在这里。", "扫描全部媒体库", Icons.Filled.Refresh),
    Scanning("正在整理片库", "扫描发现的影片会出现在这里。你可以离开此页，扫描会继续。", "", Icons.Outlined.VideoLibrary)
}

/** Explanatory steps, not two extra buttons competing with the one real next action. */
@Composable
private fun SetupGuide(storageReady: Boolean) {
    val type = MaterialTheme.typography
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("接入片库", style = type.titleLargeEmphasized, modifier = Modifier.semantics { heading() })
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val paired = maxWidth >= 548.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
            val first: @Composable (Modifier) -> Unit = { area ->
                GuideStep("01", if (storageReady) "WebDAV 已配置" else "连接存储", "在设置中填写地址与账号，测试连接。",
                    active = !storageReady, complete = storageReady, first = true, paired = paired, modifier = area)
            }
            val second: @Composable (Modifier) -> Unit = { area ->
                GuideStep("02", "选择目录", "将影片目录添加为媒体库，自动扫描内容。",
                    active = storageReady, complete = false, first = false, paired = paired, modifier = area)
            }
            if (paired) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                first(Modifier.weight(1f)); second(Modifier.weight(1f))
            } else Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                first(Modifier.fillMaxWidth()); second(Modifier.fillMaxWidth())
            }
        }
    }
}

@Composable
private fun GuideStep(number: String, title: String, hint: String, active: Boolean, complete: Boolean, first: Boolean, paired: Boolean, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    val outer = MaterialTheme.shapes.largeIncreased
    val seam = MaterialTheme.shapes.extraSmall.topStart
    val shape = when {
        paired && first -> outer.copy(topEnd = seam, bottomEnd = seam)
        paired -> outer.copy(topStart = seam, bottomStart = seam)
        first -> outer.copy(bottomStart = seam, bottomEnd = seam)
        else -> outer.copy(topStart = seam, topEnd = seam)
    }
    Row(
        modifier.background(colors.surfaceContainer, shape).heightIn(min = 72.dp).padding(16.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        val discColor = if (active) colors.secondaryContainer else colors.surfaceContainerHigh
        val ink = if (active) colors.onSecondaryContainer else colors.onSurfaceVariant
        val discSize = 40.dp * LocalDensity.current.fontScale.coerceIn(1f, 1.5f)
        Box(Modifier.size(discSize).background(discColor, CircleShape), contentAlignment = Alignment.Center) {
            if (complete) Icon(Icons.Filled.Check, null, tint = ink)
            else Text(number, style = type.labelLargeEmphasized, color = ink)
        }
        Column(Modifier.weight(1f)) {
            Text(title, style = type.titleMediumEmphasized, color = colors.onSurface)
            Text(hint, style = type.bodyMedium, color = colors.onSurfaceVariant)
        }
    }
}
