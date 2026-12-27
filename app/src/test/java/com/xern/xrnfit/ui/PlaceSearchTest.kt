package com.xern.xrnfit.ui

import com.xern.xrnfit.data.WeatherPlace
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The weather's place search: what it asks the hub for as the field is typed in, and what it shows. */
class PlaceSearchTest {
    private val wait = 40L
    private val testville = WeatherPlace("Testville", -33.0, 151.0, "New South Wales", "Australia")
    private val testvale = WeatherPlace("Testvale", 51.0, -1.0, "England", "United Kingdom")

    /** A search whose finds are recorded, answered by [answer]. */
    private fun CoroutineScope.search(asked: MutableList<String>, answer: suspend (String) -> List<WeatherPlace>?) =
        PlaceSearch(this, wait) { words -> asked += words; answer(words) }

    private suspend fun PlaceSearch.settled(words: String) = withTimeout(2_000) { state.first { it.asked == words && !it.looking } }

    @Test fun typing_fast_asks_only_for_the_last_words() = runBlocking {
        val asked = mutableListOf<String>()
        val search = search(asked) { listOf(testville) }
        search.type("Te")
        search.type("Tes")
        search.type("Test")
        assertEquals(listOf(testville), search.settled("Test").places)
        assertEquals(listOf("Test"), asked)
    }

    @Test fun an_answer_for_words_typed_over_is_never_shown_even_if_the_search_ignores_its_cancelling() = runBlocking {
        val asked = mutableListOf<String>()
        val gate = CompletableDeferred<Unit>()
        val search = search(asked) { words ->
            // As a search that doesn't hang up when it's cancelled: its answer still comes, late.
            if (words == "Tes") withContext(NonCancellable) { gate.await() }
            if (words == "Tes") listOf(testvale) else listOf(testville)
        }
        search.type("Tes")
        withTimeout(2_000) { search.state.first { it.looking } }
        search.type("Test")
        assertEquals(listOf(testville), search.settled("Test").places)
        gate.complete(Unit)
        delay(wait * 3)
        assertEquals(PlaceFind("Test", listOf(testville)), search.state.value)
    }

    @Test fun a_late_answer_after_the_field_is_cleared_is_never_shown() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        val search = search(mutableListOf()) {
            withContext(NonCancellable) { gate.await() }
            listOf(testville)
        }
        search.type("Test")
        withTimeout(2_000) { search.state.first { it.looking } }
        search.type("")
        assertEquals(PlaceFind(), search.state.value)
        gate.complete(Unit)
        delay(wait * 3)
        assertEquals(PlaceFind(), search.state.value)
    }

    @Test fun one_letter_asks_for_nothing_and_clears_what_was_found() = runBlocking {
        val asked = mutableListOf<String>()
        val search = search(asked) { listOf(testville) }
        search.type("Test")
        search.settled("Test")
        search.type("T")
        delay(wait * 3)
        assertEquals(PlaceFind(), search.state.value)
        assertEquals(listOf("Test"), asked)
    }

    @Test fun a_space_after_the_words_asks_for_nothing_new() = runBlocking {
        val asked = mutableListOf<String>()
        val search = search(asked) { listOf(testville) }
        search.type("Test")
        search.settled("Test")
        search.type("Test ")
        delay(wait * 3)
        assertEquals(listOf("Test"), asked)
        assertEquals(listOf(testville), search.state.value.places)
    }

    @Test fun the_last_places_stay_while_the_next_words_are_looked_for() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        val search = search(mutableListOf()) { words ->
            if (words == "Testv") gate.await()
            listOf(testville)
        }
        search.type("Test")
        search.settled("Test")
        search.type("Testv")
        val looking = withTimeout(2_000) { search.state.first { it.looking } }
        assertEquals(listOf(testville), looking.places)
        gate.complete(Unit)
        assertFalse(search.settled("Testv").looking)
    }

    @Test fun a_server_that_cant_be_reached_says_so_and_search_asks_again() = runBlocking {
        val asked = mutableListOf<String>()
        var reached = false
        val search = search(asked) { if (reached) listOf(testville) else null }
        search.type("Test")
        val unreached = search.settled("Test")
        assertTrue(unreached.unreached)
        assertFalse(unreached.none)
        reached = true
        search.now()
        val found = withTimeout(2_000) { search.state.first { !it.looking && !it.unreached } }
        assertEquals(listOf(testville), found.places)
        assertEquals(listOf("Test", "Test"), asked)
    }

    @Test fun a_search_that_fails_shows_the_server_unreached() = runBlocking {
        val search = search(mutableListOf()) { throw IOException("no route") }
        search.type("Test")
        assertTrue(search.settled("Test").unreached)
    }

    @Test fun no_places_by_that_name_shows_none() = runBlocking {
        val search = search(mutableListOf()) { emptyList() }
        search.type("Qqq")
        val found = search.settled("Qqq")
        assertTrue(found.none)
        assertFalse(found.unreached)
    }

    @Test fun a_closed_search_asks_for_nothing_more() = runBlocking {
        val asked = mutableListOf<String>()
        val scope = CoroutineScope(coroutineContext + kotlinx.coroutines.Job())
        val search = PlaceSearch(scope, wait) { words -> asked += words; listOf(testville) }
        search.type("Test")
        scope.cancel()
        delay(wait * 3)
        assertEquals(emptyList<String>(), asked)
    }
}
