package com.ksra.sebplayer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Discovery is a real catalogue library, not one merged list. */
class SebDiscoveryTest {

    private fun item(
        id: String,
        released: String? = null,
        rating: String? = null,
        year: Int? = released?.take(4)?.toIntOrNull(),
    ) = SebCatalogueItem(
        imdbId = id, type = SebCinemeta.MOVIE, title = id,
        year = year, rating = rating, released = released,
        blurb = null, runtimeMin = null, genres = listOf("Drama"),
        cast = emptyList(), director = emptyList(),
        posterUrl = "https://example.invalid/$id.jpg",
    )

    @Test fun shelvesKeepPopularLatestHighestAndComingSeparate() {
        val shelves = SebDiscovery.buildShelves(
            type = SebCinemeta.MOVIE,
            popular = listOf(item("tt2"), item("tt1"), item("tt2")),
            newest = listOf(
                item("ttOld", "2020-01-01", "9.9"),
                item("ttNew", "2026-12-01", "7.0"),
                item("ttFuture", "2027-01-01", "8.0"),
            ),
            featured = listOf(
                item("ttMid", "2024-01-01", "8.4"),
                item("ttTop", "1994-01-01", "9.3"),
                item("ttNoRating", "2025-01-01", null),
            ),
            today = "2026-12-17",
        )
        assertEquals(
            listOf("latest", "popular", "highest", "coming"),
            shelves.map { it.id })
        assertEquals(listOf("ttNew", "ttOld"),
            shelves[0].items.map { it.imdbId })
        // Popular keeps Cinemeta's ranking and dedupes.
        assertEquals(listOf("tt2", "tt1"),
            shelves[1].items.map { it.imdbId })
        assertEquals(listOf(1, 2), shelves[1].items.map { it.rank })
        assertEquals(listOf("ttTop", "ttMid"),
            shelves[2].items.map { it.imdbId })
        assertEquals(listOf("ttFuture"),
            shelves[3].items.map { it.imdbId })
    }

    @Test fun trendingPoolIsPopularTopTitlesOnly() {
        val shelves = SebDiscovery.buildShelves(
            type = SebCinemeta.MOVIE,
            popular = (1..25).map { item("tt$it") } + item("tt1"),
            newest = listOf(item("ttNew", "2026-12-01", "7.0")),
            featured = listOf(item("ttTop", "1994-01-01", "9.3")),
            today = "2026-12-17",
        )
        val pool = SebDiscovery.trendingPool(shelves, SebCinemeta.MOVIE)
        // Top 20 of the Popular ranking, deduped, nothing from
        // Latest/Highest shelves leaks into Featured.
        assertEquals((1..20).map { "tt$it" }, pool.map { it.imdbId })
        assertTrue(SebDiscovery.trendingPool(
            shelves, SebCinemeta.SERIES).isEmpty())
        assertTrue(SebDiscovery.trendingPool(
            emptyList(), SebCinemeta.MOVIE).isEmpty())
    }

    @Test fun featuredIndexHandlesAnySeed() {
        assertEquals(-1, sebFeaturedIndex(7, 0))
        assertEquals(0, sebFeaturedIndex(0, 20))
        assertEquals(19, sebFeaturedIndex(-1, 20))
        assertEquals(5, sebFeaturedIndex(25, 20))
    }

    @Test fun catalogueParserKeepsPosterAndRealFields() {
        val body = """
            {"metas":[{
              "id":"tt1234567","type":"movie","name":"Real Film",
              "releaseInfo":"2026","released":"2026-12-01",
              "imdbRating":"8.7","runtime":"121 min",
              "poster":"https://example.invalid/poster.jpg",
              "background":"https://example.invalid/back.jpg",
              "genres":["Drama"],"cast":["A"],"director":["B"]
            }]}
        """.trimIndent()
        val parsed = SebDiscovery.parseCatalogue(
            body, SebCinemeta.MOVIE, rankOffset = 50)
        assertEquals(1, parsed.size)
        assertEquals("Real Film", parsed[0].title)
        assertEquals(51, parsed[0].rank)
        assertTrue(parsed[0].posterUrl!!.endsWith("poster.jpg"))
        assertEquals(121, parsed[0].runtimeMin)
    }
}
