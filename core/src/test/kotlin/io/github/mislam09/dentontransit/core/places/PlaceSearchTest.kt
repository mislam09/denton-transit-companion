package io.github.mislam09.dentontransit.core.places

import kotlin.test.Test
import kotlin.test.assertEquals

class PlaceSearchTest {
    private val search = PlaceSearch(
        listOf(
            Searchable(1, "NB Bonnie Brae @ University", listOf("2382816")),
            Searchable(2, "University Place", listOf("839406", "NB Bernard @ Eagle Dr")),
            Searchable(3, "UNT Transfer", listOf("4216846", "Main Campus"), priority = -1),
            Searchable(4, "SB Bonnie Brae @ Women's Center"),
            Searchable(5, "Caf\u00e9 Uni", listOf("R7")),
        ),
    )

    @Test
    fun `words match in any order by their beginning`() = assertEquals(listOf(1), search.search("uni bonn"))

    @Test
    fun `names that start with the query come before names that contain it`() =
        assertEquals(listOf(2, 1), search.search("univ"))

    @Test
    fun `keywords match after names`() = assertEquals(listOf(3), search.search("main camp"))

    @Test
    fun `an exact code wins`() {
        assertEquals(listOf(5), search.search(" r7 "))
        assertEquals(listOf(1), search.search("2382816"))
    }

    @Test
    fun `apostrophes, accents, symbols and case do not matter`() {
        assertEquals(listOf(4), search.search("womens"))
        assertEquals(listOf(4), search.search("WOMEN\u2019S @"))
        assertEquals(listOf(5), search.search("cafe"))
    }

    @Test
    fun `a blank query finds nothing and a limit is respected`() {
        assertEquals(emptyList(), search.search("  @ "))
        assertEquals(1, search.search("b", limit = 1).size)
    }
}
