package com.daview.app.ui

import com.daview.app.data.HomeData
import com.daview.app.data.HomeSection
import com.daview.app.data.Screen
import com.daview.app.data.ShelfKind
import com.daview.shared.model.LibraryDto
import com.daview.shared.model.MediaItemDto

/** The front page is an edit of the catalogue; opening a shelf always opens its *full* collection. */
internal sealed interface ProgrammeEntry {
    val key: String

    data class Cover(val item: MediaItemDto, val from: ShelfKind) : ProgrammeEntry {
        override val key = "hero"
    }
    data object Libraries : ProgrammeEntry { override val key = "libraries" }
    data class Shelf(
        val destination: Screen.Shelf,
        val title: String,
        val items: List<MediaItemDto>
    ) : ProgrammeEntry {
        override val key = "shelf:${destination.kind.name}:${destination.libraryId.orEmpty()}"
    }
}

internal fun homeProgramme(
    home: HomeData,
    libraries: List<LibraryDto>,
    sections: List<Pair<HomeSection, Boolean>>
): List<ProgrammeEntry> {
    val enabled = sections.filter { it.second }.map { it.first }
    val cover = if (HomeSection.HERO !in enabled) null else
        home.resume.firstOrNull()?.let { ProgrammeEntry.Cover(it, ShelfKind.RESUME) }
            ?: home.nextUp.firstOrNull()?.let { ProgrammeEntry.Cover(it, ShelfKind.NEXT_UP) }
            ?: home.latest.firstOrNull()?.let { ProgrammeEntry.Cover(it, ShelfKind.LATEST) }
    return buildList {
        fun shelf(kind: ShelfKind, items: List<MediaItemDto>, library: LibraryDto? = null) {
            // Only omit the cover from the shelf it stands for. A favourite remains a favourite.
            val rest = if (kind == cover?.from) items.drop(1) else items
            if (rest.isNotEmpty()) add(ProgrammeEntry.Shelf(
                Screen.Shelf(kind, library?.id), library?.let { "${it.name} · 未观看" } ?: kind.title, rest
            ))
        }
        for (section in enabled) when (section) {
            HomeSection.HERO -> cover?.let(::add)
            HomeSection.LIBRARIES -> if (libraries.isNotEmpty()) add(ProgrammeEntry.Libraries)
            HomeSection.RESUME -> shelf(ShelfKind.RESUME, home.resume)
            HomeSection.NEXT_UP -> shelf(ShelfKind.NEXT_UP, home.nextUp)
            HomeSection.LATEST -> shelf(ShelfKind.LATEST, home.latest)
            HomeSection.FAVOURITES -> shelf(ShelfKind.FAVOURITES, home.favourites)
            HomeSection.UNWATCHED -> libraries.forEach { shelf(ShelfKind.UNWATCHED, home.unwatched[it.id].orEmpty(), it) }
        }
    }
}
