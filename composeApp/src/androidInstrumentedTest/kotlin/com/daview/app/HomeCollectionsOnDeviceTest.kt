package com.daview.app

import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.daview.app.theme.DaViewTheme
import com.daview.app.ui.LibraryIndex
import com.daview.shared.model.LibraryDto
import com.daview.shared.model.LibraryKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class HomeCollectionsOnDeviceTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test
    fun phoneIndexMakesRoomForLargeTextAndOpensTheUnpreviewedLibrary() {
        val libraries = listOf(
            LibraryDto("film", "电影馆", LibraryKind.MOVIE, "/films", itemCount = 37),
            LibraryDto("series", "剧集馆", LibraryKind.SERIES, "/series", itemCount = 12),
            LibraryDto("anime", "动画馆", LibraryKind.ANIME, "/anime", itemCount = 5)
        )
        val scale = mutableFloatStateOf(1f)
        val selected = mutableListOf<LibraryDto>()
        fun entry(library: LibraryDto) = compose.onNode(hasText(library.name) and hasClickAction())
        val seeAll = compose.onNode(hasText("查看全部", substring = true) and hasClickAction())

        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    // One pixel per dp keeps the fixture width and hit-target checks device-independent.
                    CompositionLocalProvider(LocalDensity provides Density(1f, scale.floatValue)) {
                        DaViewTheme {
                            Box(Modifier.windowInsetsPadding(WindowInsets.safeDrawing).width(380.dp)) {
                                LibraryIndex(libraries, margin = 0.dp) { selected += it }
                            }
                        }
                    }
                }
            }
            for (fontScale in listOf(1f, 2f)) {
                compose.runOnIdle { scale.floatValue = fontScale }
                val cards = libraries.take(2).map { library ->
                    entry(library).assert(hasText("${library.itemCount} 项")).fetchSemanticsNode().touchBoundsInRoot
                }
                compose.onNodeWithText(libraries.last().name).assertDoesNotExist()
                val targets = cards + seeAll.fetchSemanticsNode().touchBoundsInRoot
                targets.forEachIndexed { index, target ->
                    assertTrue("undersized touch target: $target", target.width >= 48f && target.height >= 48f)
                    targets.drop(index + 1).forEach { assertFalse("overlapping targets: $target / $it", target.overlaps(it)) }
                }
                val (first, second) = cards
                if (fontScale == 1f) assertEquals("two libraries share one row", first.center.y, second.center.y, 1f)
                else {
                    assertTrue("large text gets a separate row", first.bottom <= second.top)
                    assertEquals("stacked rows start together", first.left, second.left, 1f)
                }
            }
            seeAll.performTouchInput { click() }
            compose.onNodeWithText("全部媒体库").assertExists()
            compose.onNode(hasScrollToIndexAction()).performScrollToIndex(libraries.lastIndex)
            entry(libraries.last()).assert(hasText("5 项")).performTouchInput { click() }
            compose.runOnIdle { assertEquals(listOf(libraries.last()), selected) }
            compose.onNodeWithText("全部媒体库").assertDoesNotExist()
        }
    }
}
