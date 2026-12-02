package com.daview.app.ui

import com.daview.app.data.HomeData
import com.daview.app.data.HomeSection
import com.daview.app.data.Screen
import com.daview.app.data.ShelfKind
import com.daview.shared.model.ItemKind
import com.daview.shared.model.LibraryDto
import com.daview.shared.model.LibraryKind
import com.daview.shared.model.MediaItemDto
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class HomeProgrammeTest {
    private val library = LibraryDto("one", "电影", LibraryKind.MOVIE, "/films")
    private val another = library.copy(id = "two", name = "番剧")
    private val a = MediaItemDto("a", "one", ItemKind.MOVIE, name = "A")
    private val b = a.copy(id = "b", name = "B")
    private fun page(data: HomeData, vararg sections: HomeSection) =
        homeProgramme(data, listOf(library, another), sections.map { it to true })

    @Test
    fun `front cover favours resume then next then latest`() {
        fun cover(data: HomeData) = assertIs<ProgrammeEntry.Cover>(page(data, HomeSection.HERO).single())
        val next = HomeData(nextUp = listOf(b), latest = listOf(a))
        assertEquals(ProgrammeEntry.Cover(a, ShelfKind.RESUME), cover(next.copy(resume = listOf(a))))
        assertEquals(ProgrammeEntry.Cover(b, ShelfKind.NEXT_UP), cover(next))
        assertEquals(ProgrammeEntry.Cover(a, ShelfKind.LATEST), cover(next.copy(nextUp = emptyList())))
        assertTrue(page(HomeData(), HomeSection.HERO).isEmpty())
    }

    @Test
    fun `the cover leaves its preview without removing any other route to the film`() {
        val data = HomeData(latest = listOf(a, b), favourites = listOf(a))
        val entries = page(data, HomeSection.LATEST, HomeSection.FAVOURITES, HomeSection.HERO)
        val preview = assertIs<ProgrammeEntry.Shelf>(entries[0])
        assertEquals(listOf(b), preview.items)
        assertEquals(Screen.Shelf(ShelfKind.LATEST), preview.destination)
        assertEquals(listOf(a), assertIs<ProgrammeEntry.Shelf>(entries[1]).items)
        assertEquals(a, assertIs<ProgrammeEntry.Cover>(entries[2]).item)
        val withoutCover = homeProgramme(data, emptyList(), listOf(HomeSection.HERO to false, HomeSection.LATEST to true))
        assertEquals(listOf(a, b), assertIs<ProgrammeEntry.Shelf>(withoutCover.single()).items)
    }

    @Test
    fun `honour custom order and key each nonempty unwatched shelf to its own library`() {
        val data = HomeData(resume = listOf(a), unwatched = mapOf("one" to listOf(b), "two" to listOf(a)))
        val rows = page(data, HomeSection.UNWATCHED, HomeSection.RESUME, HomeSection.HERO, HomeSection.LIBRARIES)
        val shelves = rows.filterIsInstance<ProgrammeEntry.Shelf>()
        assertEquals(listOf(Screen.Shelf(ShelfKind.UNWATCHED, "one"), Screen.Shelf(ShelfKind.UNWATCHED, "two")), shelves.map { it.destination })
        assertEquals(ProgrammeEntry.Libraries, rows.last())
        assertEquals(rows.size, rows.distinctBy { it.key }.size)
        assertTrue(page(data).isEmpty())
    }
}
