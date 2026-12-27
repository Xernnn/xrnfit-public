package com.xern.xrnfit.watch

import kotlinx.serialization.Serializable

/**
 * One entry of the watch's own menu, the list its button opens (Gadgetbridge's display items,
 * 2/29 to read, 2/30 to set): [code] is the watch's name for it, [name] the label it shows.
 * [shown] false takes it out of the menu; [more] puts it in the menu's "More" section. The watch's
 * Settings entry ([settings]) can't be taken out. The list's order is the menu's.
 */
data class MenuItem(
    val code: String,
    val name: String,
    val shown: Boolean = true,
    val more: Boolean = false,
    val settings: Boolean = false,
)

/**
 * The watch's own count of the day's steps ([steps]) as its minute files said it after a round
 * ([DaySteps]), on the day [epochDay], at [at] (ms since the epoch). Kept with today's figures
 * ([com.xern.xrnfit.sync.TodayState.watch]), a floor under today's steps on its own day.
 */
@Serializable
data class WatchSteps(val epochDay: Long, val steps: Int, val at: Long)

/**
 * Why the menu [wanted] can't go to a watch that listed [listed], or null when it can. Only the
 * very entries the watch listed, each once, go back to it, and its Settings entry stays shown: a
 * menu without it would leave no way on the watch to its settings, and an entry left out or made up
 * is one the watch would drop or not know.
 */
fun menuRefusal(listed: List<MenuItem>?, wanted: List<MenuItem>): String? {
    if (listed.isNullOrEmpty()) return "the watch hasn't listed its menu"
    val codes = wanted.map { it.code }
    if (codes.toSet().size != codes.size) return "an entry twice"
    if (codes.toSet() != listed.map { it.code }.toSet()) return "not the watch's entries"
    val settings = listed.filter { it.settings }.map { it.code }.toSet()
    if (wanted.any { !it.shown && (it.settings || it.code in settings) }) return "Settings hidden"
    return null
}

/**
 * [wanted] laid out as Gadgetbridge's setDisplayItems sends it: the shown entries first, the main
 * ones before those in More, each in its order, then the hidden ones. Names and the Settings mark
 * are the watch's own ([listed]), whatever the page sent; a hidden entry is in no section.
 * Only for a list [menuRefusal] lets go.
 */
fun menuForWatch(listed: List<MenuItem>, wanted: List<MenuItem>): List<MenuItem> {
    val byCode = listed.associateBy { it.code }
    val main = wanted.filter { it.shown && !it.more }
    val more = wanted.filter { it.shown && it.more }
    val hidden = wanted.filter { !it.shown }
    return (main + more + hidden).map { w ->
        val onWatch = byCode.getValue(w.code)
        MenuItem(w.code, onWatch.name, shown = w.shown, more = w.shown && w.more, settings = onWatch.settings)
    }
}

/** Whether the menu read [back] shows what was [sent]: the same entries in the main part and in More, each in order. */
fun menuTook(sent: List<MenuItem>, back: List<MenuItem>): Boolean = sections(sent) == sections(back)

/** A menu as the watch shows it: the main part's entries, then More's, each in order; the rest are hidden. */
private fun sections(menu: List<MenuItem>): Pair<List<String>, List<String>> =
    menu.filter { it.shown && !it.more }.map { it.code } to menu.filter { it.shown && it.more }.map { it.code }

/**
 * Whether to ask the watch for its menu (2/29), which this watch may not answer at all: at most
 * once a connection while it doesn't ([mayAsk]), and on connecting only until it has failed to
 * once ([silent]); the Watch page opening still asks, once a connection.
 */
internal class MenuAsks {
    private var unansweredOn: Any? = null

    /** The watch didn't answer the last time it was asked, on this link or one before. */
    @Volatile var silent = false
        private set

    @Synchronized
    fun mayAsk(link: Any): Boolean = unansweredOn !== link

    @Synchronized
    fun unanswered(link: Any) {
        unansweredOn = link
        silent = true
    }

    @Synchronized
    fun answered() {
        unansweredOn = null
        silent = false
    }
}
