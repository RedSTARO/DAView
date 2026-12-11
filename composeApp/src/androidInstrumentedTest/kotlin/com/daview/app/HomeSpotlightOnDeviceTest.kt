package com.daview.app

import android.graphics.Bitmap
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.rightClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import coil3.SingletonImageLoader
import com.daview.app.theme.DaViewTheme
import com.daview.app.ui.HomeSpotlight
import com.daview.app.ui.ProgrammeArtworkTag
import com.daview.shared.model.ItemKind
import com.daview.shared.model.MediaItemDto
import com.daview.shared.model.UserDataDto
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The billboard is now a full-bleed player hero. These checks are semantics
 * and geometry only: the artwork is deliberately under two scrims, so pixel
 * sampling would test the gradient rather than the image.
 */
@RunWith(AndroidJUnit4::class)
class HomeSpotlightOnDeviceTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    @OptIn(coil3.annotation.DelicateCoilApi::class)
    @After
    fun releaseStandaloneLoader() {
        // Full-App tests install their own catalogue-aware singleton later in this process.
        SingletonImageLoader.reset()
    }

    @Test
    fun wideBillboardFillsTheCardAndKeepsThePlayerActions() = withSpotlight(Scene()) { selected, _ ->
        val card = fixture().bounds()
        val art = artwork().bounds()
        assertEquals("the still is the billboard", card, art)
        text("继续观看").assertExists()
        text(Episode).assertExists()
        val title = text(Series).assertHasClickAction()
        title.assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
        val play = text("继续播放").assertHasClickAction()
        val details = text("详情").assertHasClickAction()
        val series = text("整部剧").assertHasClickAction()
        val overflow = more().assertHasClickAction()
        val targets = listOf(title, play, details, series, overflow).map { it.fetchSemanticsNode().touchBoundsInRoot }
        targets.forEachIndexed { index, target ->
            assertTrue("tap target outside the billboard: $target / $card", target.left >= card.left &&
                target.right <= card.right && target.top >= card.top && target.bottom <= card.bottom)
            assertTrue("minimum touch target: $target", target.width >= 48f && target.height >= 48f)
            targets.drop(index + 1).forEach { assertFalse("overlapping hit areas: $target / $it", target.overlaps(it)) }
        }
        progress().assert(
            SemanticsMatcher.expectValue(
                SemanticsProperties.ProgressBarRangeInfo,
                ProgressBarRangeInfo(0.25f, 0f..1f)
            )
        )
        play.performTouchInput { click() }
        details.performTouchInput { click() }
        series.performTouchInput { click() }
        title.performClick()
        compose.runOnIdle { assertEquals(listOf("play", "details", "series", "details"), selected) }
    }

    @Test
    fun missingStillsFallBackWithoutChangingTheBillboard() = withSpotlight(
        Scene(width = 330.dp, dark = false, backdrop = Source.Absent, duration = null)
    ) { _, scene ->
        val card = fixture().bounds()
        assertEquals("an illustrated cover still fills the hero", card, artwork().bounds())
        text("已看 2:30").assertExists()
        progress().assertDoesNotExist()
        text("继续播放").assertHasClickAction()
        text("详情").assertHasClickAction()

        compose.runOnIdle { scene.value = scene.value.copy(backdrop = Source.Missing, poster = Source.Photo) }
        assertEquals("poster fallback keeps the same box", card, artwork().bounds())
        compose.runOnIdle { scene.value = scene.value.copy(width = 280.dp, poster = Source.Missing) }
        assertEquals("a failed cover is replaced, not removed", card.height, fixture().bounds().height, 1f)
        text("继续播放").assertHasClickAction()
    }

    @Test
    fun largeTextKeepsAllActionsReachableInAShortPane() = withSpotlight(
        Scene(width = 300.dp, fontScale = 2f, short = true, dark = false, backdrop = Source.Absent, poster = Source.Absent)
    ) { selected, _ ->
        val card = fixture().bounds()
        assertEquals("the illustrated billboard stays", card, artwork().bounds())
        val title = text(LongTitle).assertHasClickAction()
        val play = text("继续播放").assertHasClickAction()
        val details = text("详情").assertHasClickAction()
        val overflow = more().assertHasClickAction()
        val targets = listOf(title, play, details, overflow).map { it.fetchSemanticsNode().touchBoundsInRoot }
        targets.forEachIndexed { index, target ->
            // The fixture uses 1 px/dp, regardless of the physical device's density.
            assertTrue("tap target outside the card: $target / $card", target.left >= card.left &&
                target.right <= card.right && target.top >= card.top && target.bottom <= card.bottom)
            assertTrue("minimum touch target: $target", target.width >= 48f && target.height >= 48f)
            targets.drop(index + 1).forEach { assertFalse("overlapping hit areas: $target / $it", target.overlaps(it)) }
        }
        text("整部剧").assertDoesNotExist()
        progress().assert(
            SemanticsMatcher.expectValue(
                SemanticsProperties.ProgressBarRangeInfo,
                ProgressBarRangeInfo(0.25f, 0f..1f)
            )
        )
        play.performTouchInput { click() }
        details.performTouchInput { click() }
        title.performClick()
        overflow.performTouchInput { click() }
        text("整部剧").assertHasClickAction().performClick()
        text("整部剧").assertDoesNotExist()
        overflow.performClick()
        restart().performClick()
        restart().assertDoesNotExist()
        compose.runOnIdle { assertEquals(listOf("play", "details", "details", "series", "restart"), selected) }
    }

    @Test
    fun rtlMirrorsTheActionsAndAllWaysOfOpeningTheMenuStillWork() = withSpotlight(
        Scene(direction = LayoutDirection.Rtl, dark = false, backdrop = Source.Absent, poster = Source.Absent)
    ) { selected, scene ->
        val card = fixture().bounds()
        val tag = text("继续观看")
        val art = artwork().bounds()
        assertEquals(card, art)
        assertTrue("the reading column starts on the right", tag.bounds().right > card.center.x)
        assertTrue(text("继续播放").bounds().left >= text("详情").bounds().right)
        assertTrue(text("详情").bounds().left >= text("整部剧").bounds().right)
        val title = text(Series).assertHasClickAction()
        title.assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
        title.performTouchInput { longClick() }
        restart().performClick()
        restart().assertDoesNotExist()
        title.performMouseInput { rightClick() }
        restart().performClick()
        restart().assertDoesNotExist()
        // Semantics actions have no pointer event: even a previous mouse click must not disable them.
        title.performSemanticsAction(SemanticsActions.OnLongClick)
        restart().performClick()
        restart().assertDoesNotExist()
        compose.runOnIdle {
            assertEquals("no detail or playback behind the context menu", listOf("restart", "restart", "restart"), selected)
            scene.value = scene.value.copy(played = true)
        }
        progress().assertDoesNotExist()
        text("已看 2:30").assertDoesNotExist()
        text("播放").assertHasClickAction()
    }

    private fun text(label: String) = compose.onNodeWithText(label)
    private fun restart() = text("从头播放")
    private fun more() = compose.onNodeWithContentDescription("更多操作")
    private fun progress() = compose.onNodeWithContentDescription("观看进度")
    private fun fixture() = compose.onNodeWithTag(Fixture)
    private fun artwork() = compose.onNodeWithTag(ProgrammeArtworkTag)
    private fun SemanticsNodeInteraction.bounds() = fetchSemanticsNode().boundsInRoot

    private fun withSpotlight(initial: Scene, test: (List<String>, MutableState<Scene>) -> Unit) {
        val scene = mutableStateOf(initial)
        val actions = mutableListOf<String>()
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                fun photo(color: Int): File {
                    val file = File.createTempFile("spotlight", ".png", activity.cacheDir)
                    val bitmap = Bitmap.createBitmap(640, 360, Bitmap.Config.ARGB_8888)
                    try {
                        bitmap.eraseColor(color)
                        file.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
                    } finally {
                        bitmap.recycle()
                    }
                    return file
                }
                val still = photo(0xFF20768B.toInt())
                val poster = photo(0xFFE8E990.toInt())
                fun resolve(source: Source, file: File): String? = when (source) {
                    Source.Photo -> file.absolutePath
                    Source.Missing -> file.resolveSibling("missing-${file.name}").absolutePath
                    Source.Absent -> null
                }
                activity.setContent {
                    val current = scene.value
                    CompositionLocalProvider(
                        LocalDensity provides Density(1f, current.fontScale),
                        LocalLayoutDirection provides current.direction
                    ) {
                        DaViewTheme(darkTheme = current.dark) {
                            val safe = WindowInsets.systemBars.union(WindowInsets.displayCutout)
                            Box(Modifier.windowInsetsPadding(safe).padding(8.dp)) {
                                HomeSpotlight(
                                    item = MediaItemDto(
                                        "episode", "shows", ItemKind.EPISODE,
                                        seriesName = if (current.fontScale > 1f) LongTitle else Series,
                                        name = "The opening, but not the ending", parentIndexNumber = 2, indexNumber = 1,
                                        runtimeMs = current.duration, userData = UserDataDto(positionMs = 150_000, played = current.played),
                                        backdropUrl = resolve(current.backdrop, still), posterUrl = resolve(current.poster, poster)
                                    ),
                                    label = "继续观看", shortPane = current.short,
                                    onPlay = { actions += "play" }, onOpen = { actions += "details" }, onSeries = { actions += "series" },
                                    modifier = Modifier.width(current.width).background(MaterialTheme.colorScheme.surface).testTag(Fixture)
                                ) { dismiss ->
                                    DropdownMenuItem(text = { Text("从头播放") }, onClick = { dismiss(); actions += "restart" })
                                }
                            }
                        }
                    }
                }
            }
            test(actions, scene)
        }
    }

    private enum class Source { Photo, Missing, Absent }
    private data class Scene(
        val width: Dp = 728.dp,
        val fontScale: Float = 1f,
        val direction: LayoutDirection = LayoutDirection.Ltr,
        val short: Boolean = false,
        val dark: Boolean = true,
        val backdrop: Source = Source.Photo,
        val poster: Source = Source.Photo,
        val duration: Long? = 600_000,
        val played: Boolean = false
    )

    private companion object {
        const val Fixture = "Home spotlight fixture"
        const val Series = "Demo Series"
        const val Episode = "S02E01 · The opening, but not the ending"
        const val LongTitle = "这是一个很长的剧名，用来验证字号放大时仍然可以查看完整详情"
    }
}
