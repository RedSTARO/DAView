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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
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
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasTestTag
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
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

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
    fun wideProgrammePrefersTheStillThenFillsItsSeparatePageWithThePoster() = withSpotlight(Scene()) { selected, scene ->
        awaitFullBleedPhoto(StillColor)
        val card = fixture().bounds()
        val art = artwork().bounds()
        val play = text("继续播放").assertHasClickAction()
        val details = text("详情").assertHasClickAction()
        val series = text("整部剧").assertHasClickAction()
        assertEquals(card.top, art.top, 1f)
        assertEquals(card.bottom, art.bottom, 1f)
        assertEquals(card.right, art.right, 1f)
        assertTrue("both copy and artwork should have real width", art.width >= card.width / 3 && art.left > card.center.x - 24f)
        listOf(text("继续观看"), text(Series), text(Episode), progress(), play, details, series, more()).forEach {
            assertTrue("$it overlaps the photograph", it.bounds().right < art.left)
        }
        assertEquals(play.bounds().center.y, details.bounds().center.y, 1f)
        assertEquals(play.bounds().center.y, series.bounds().center.y, 1f)
        assertTrue(play.bounds().right <= details.bounds().left && details.bounds().right <= series.bounds().left)
        series.performTouchInput { click() }
        compose.runOnIdle {
            assertEquals(listOf("series"), selected)
            scene.value = scene.value.copy(backdrop = Source.Missing)
        }
        awaitFullBleedPhoto(PosterColor)
        assertEquals("an episode still in the poster slot keeps the same framing", art, artwork().bounds())
    }

    @Test
    fun stackedStillBecomesAnIllustrationOrMakesWayForActions() = withSpotlight(
        Scene(width = 330.dp, dark = false, backdrop = Source.Absent, duration = null)
    ) { _, scene ->
        awaitFullBleedPhoto(PosterColor)
        val card = fixture().bounds()
        val art = artwork().bounds()
        assertEquals(card.left, art.left, 1f)
        assertEquals(card.right, art.right, 1f)
        assertEquals(card.top, art.top, 1f)
        listOf(text("继续观看"), more(), text(Series), text("继续播放"), text("详情")).forEach {
            assertTrue("the copy and actions are below, not on, the image", art.bottom < it.bounds().top)
        }
        compose.runOnIdle { scene.value = scene.value.copy(poster = Source.Missing) }
        awaitIllustration()
        assertEquals("fallback should not move the surrounding programme", art, artwork().bounds())
        text("已看 2:30").assertExists()
        progress().assertDoesNotExist()

        // A very narrow pane may show a real photo, but not a blank/failed substitute.
        compose.runOnIdle { scene.value = scene.value.copy(width = 280.dp, poster = Source.Photo) }
        awaitFullBleedPhoto(PosterColor)
        val withArt = fixture().bounds().height
        val banner = artwork().bounds().height
        compose.runOnIdle { scene.value = scene.value.copy(poster = Source.Missing) }
        compose.waitUntil(timeoutMillis = 5_000) {
            compose.onAllNodes(hasTestTag(ProgrammeArtworkTag)).fetchSemanticsNodes().isEmpty()
        }
        assertTrue("a failed image must release the full banner height", fixture().bounds().height <= withArt - banner)
        text("继续播放").assertHasClickAction()
        text("详情").assertHasClickAction()
    }

    @Test
    fun largeTextKeepsAllActionsReachableInAShortPane() = withSpotlight(
        Scene(width = 300.dp, fontScale = 2f, short = true, dark = false, backdrop = Source.Absent, poster = Source.Absent)
    ) { selected, _ ->
        artwork().assertDoesNotExist()
        val title = text(LongTitle).assertHasClickAction()
        val play = text("继续播放").assertHasClickAction()
        val details = text("详情").assertHasClickAction()
        val overflow = more().assertHasClickAction()
        val card = fixture().bounds()
        val targets = listOf(title, play, details, overflow).map { it.fetchSemanticsNode().touchBoundsInRoot }
        targets.forEachIndexed { i, target ->
            // The fixture uses 1 px/dp, regardless of the physical device's density.
            assertTrue("tap target outside the card: $target / $card", target.left >= card.left && target.right <= card.right &&
                target.top >= card.top && target.bottom <= card.bottom)
            assertTrue("minimum touch target: $target", target.width >= 48f && target.height >= 48f)
            targets.drop(i + 1).forEach { assertTrue("overlapping hit areas: $target / $it", !target.overlaps(it)) }
        }
        text("整部剧").assertDoesNotExist()
        progress().assert(SemanticsMatcher.expectValue(SemanticsProperties.ProgressBarRangeInfo, ProgressBarRangeInfo(0.25f, 0f..1f)))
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
    fun rtlMirrorsThePagesAndAllWaysOfOpeningTheMenuStillWork() = withSpotlight(
        Scene(direction = LayoutDirection.Rtl, dark = false, backdrop = Source.Absent, poster = Source.Absent)
    ) { selected, scene ->
        awaitIllustration()
        val art = artwork().bounds()
        val title = text(Series).assertHasClickAction()
        assertEquals(fixture().bounds().left, art.left, 1f)
        listOf(title, more(), progress()).forEach { assertTrue("reading page should be on the right", art.right < it.bounds().left) }
        assertTrue(text("继续播放").bounds().left >= text("详情").bounds().right)
        assertTrue(text("详情").bounds().left >= text("整部剧").bounds().right)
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
            scene.value = scene.value.copy(played = true, short = true)
        }
        artwork().assertDoesNotExist()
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

    // Check the image itself, not just Coil's presence in the tree. Midpoints avoid rounded corners;
    // all four must be filled by the selected source, including when a wide still came via posterUrl.
    private fun awaitFullBleedPhoto(color: Color) = compose.waitUntil(timeoutMillis = 5_000) {
        val image = artwork().captureToImage()
        val px = image.toPixelMap()
        val cx = image.width / 2
        val cy = image.height / 2
        px[cx, cy] == color && px[cx, 2] == color && px[cx, image.height - 3] == color &&
            px[2, cy] == color && px[image.width - 3, cy] == color
    }

    // The crop may evolve. Look for distinct interior colours rather than prescribing a pixel in
    // the illustration. A stale photo and an empty loading matte are both single-colour fixtures.
    private fun awaitIllustration() = compose.waitUntil(timeoutMillis = 5_000) {
        val image = artwork().captureToImage()
        val px = image.toPixelMap()
        val sample = buildSet {
            for (y in 2..10) for (x in 2..10) add(px[x * image.width / 12, y * image.height / 12])
        }
        sample.size >= 3 && StillColor !in sample && PosterColor !in sample
    }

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
        val StillColor = Color(0xFF20768B)
        val PosterColor = Color(0xFFE8E990)
    }
}
