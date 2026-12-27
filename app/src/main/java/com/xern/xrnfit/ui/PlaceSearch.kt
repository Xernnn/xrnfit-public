package com.xern.xrnfit.ui

import com.xern.xrnfit.data.WeatherPlace
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** How long the typing has to stop before the words are asked for. */
const val PLACE_TYPING_MS = 400L

/** Fewer letters than this ask for nothing. */
const val PLACE_MIN_LETTERS = 2

/**
 * What the place search shows: the places found for [asked] (kept on screen while the next words are
 * [looking]), or that the server couldn't be reached ([unreached]).
 */
data class PlaceFind(
    val asked: String = "",
    val places: List<WeatherPlace> = emptyList(),
    val looking: Boolean = false,
    val unreached: Boolean = false,
) {
    /** The words were asked for and nothing is called that. */
    val none: Boolean get() = asked.isNotEmpty() && !looking && !unreached && places.isEmpty()
}

/**
 * The weather's place search as the field is typed in: the words are asked for once the typing stops
 * for [waitMs], and only the latest; a search still going when the words change is cancelled, and an
 * answer for words no longer in the field is never shown, however late it comes.
 */
class PlaceSearch(
    private val scope: CoroutineScope,
    private val waitMs: Long = PLACE_TYPING_MS,
    /** Places named like the words; null when the server can't reach its source. */
    private val find: suspend (String) -> List<WeatherPlace>?,
) {
    private val shown = MutableStateFlow(PlaceFind())
    val state: StateFlow<PlaceFind> = shown.asStateFlow()
    private var words = ""
    private var job: Job? = null

    fun type(text: String) {
        val asked = text.trim()
        if (asked == words) return
        words = asked
        ask(waitMs)
    }

    /** The keyboard's Search: the words in the field asked for at once, again if the server couldn't be reached. */
    fun now() = ask(0)

    private fun ask(wait: Long) {
        val asked = words
        job?.cancel()
        if (asked.length < PLACE_MIN_LETTERS) {
            shown.value = PlaceFind()
            return
        }
        job = scope.launch {
            delay(wait)
            shown.update { it.copy(looking = true, unreached = false) }
            val found = try {
                find(asked)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
            // A search that didn't stop when it was cancelled still never shows its answer.
            ensureActive()
            if (asked != words) return@launch
            shown.value = if (found == null) PlaceFind(asked, unreached = true) else PlaceFind(asked, found)
        }
    }
}
