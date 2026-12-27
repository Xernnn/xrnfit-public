package com.xern.xrnfit.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.xern.xrnfit.data.DASH
import com.xern.xrnfit.data.stepTier
import com.xern.xrnfit.data.topDays
import com.xern.xrnfit.data.topMonths
import com.xern.xrnfit.data.topYears
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

private val LEADER_DAY = DateTimeFormatter.ofPattern("EEE d MMM yyyy", Locale.ENGLISH)
private val LEADER_MONTH = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.ENGLISH)

/** How many places each list of the leaderboard shows. */
const val LEADER_PLACES = 10

/** One place on the leaderboard: what it is, its figure, and the tab and date a tap opens. */
private data class Place(val label: String, val value: Double, val tab: String, val date: LocalDate, val perDay: Boolean)

/**
 * The best days, months and (on All) years of [daily], highest first. Steps are coloured by tier (a
 * month's and a year's by its average day). A tap on a place opens it: a day on [onOpen] with "day",
 * a month with "month", a year with "year".
 */
@Composable
fun Leaderboard(amount: Amount, daily: List<Pair<LocalDate, Double?>>, goal: Int?, years: Boolean, onOpen: (tab: String, date: LocalDate) -> Unit) {
    var which by rememberSaveable { mutableStateOf("days") }
    val lists = buildList {
        add("days" to "Days")
        add("months" to "Months")
        if (years) add("years" to "Years")
    }
    val places = when (which) {
        "months" -> topMonths(daily, LEADER_PLACES).map { (m, v) -> Place(m.atDay(1).format(LEADER_MONTH), v, "month", m.atDay(1), true) }
        "years" -> topYears(daily, LEADER_PLACES).map { (y, v) -> Place("$y", v, "year", LocalDate.of(y, 1, 1), true) }
        else -> topDays(daily, LEADER_PLACES).map { (d, v) -> Place(d.format(LEADER_DAY), v, "day", d, false) }
    }
    RowsCard {
        Text("Best", Modifier.padding(start = 18.dp, top = 14.dp, bottom = 10.dp), style = Type.cardTitle, color = colors.text)
        Segments(lists, if (lists.any { it.first == which }) which else "days", { which = it }, Modifier.padding(horizontal = 12.dp))
        Spacer(Modifier.padding(top = 4.dp))
        if (places.isEmpty()) {
            Text(DASH, Modifier.fillMaxWidth().padding(vertical = 18.dp), style = Type.body, color = colors.muted, textAlign = TextAlign.Center)
        }
        places.forEachIndexed { i, p ->
            if (i > 0) RowDivider(start = 58.dp)
            PlaceRow(i + 1, p, amount, goal) { onOpen(p.tab, p.date) }
        }
        Spacer(Modifier.padding(bottom = 6.dp))
    }
}

@Composable
private fun PlaceRow(rank: Int, p: Place, amount: Amount, goal: Int?, onClick: () -> Unit) {
    val tier = goal?.let { stepTier(p.value, it) }
    val ink = tier?.let { tierInk(it) } ?: amount.color()
    Row(
        Modifier.fillMaxWidth().clickable(onClickLabel = "Open", onClick = onClick).heightIn(min = 52.dp).padding(start = 18.dp, end = 10.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("$rank", Modifier.width(22.dp), style = Type.number, color = if (rank <= 3) colors.text else colors.muted, maxLines = 1)
        if (tier != null) Medal(tier, Modifier.size(18.dp)) else Spacer(Modifier.width(18.dp))
        Spacer(Modifier.width(12.dp))
        Text(p.label, Modifier.weight(1f), style = Type.body, color = colors.text, maxLines = 1)
        Column(horizontalAlignment = Alignment.End) {
            Text(amount.text(p.value), style = Type.number, color = ink, maxLines = 1)
            if (p.perDay) Text("a day", style = Type.tiny, color = colors.muted, maxLines = 1)
        }
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.padding(start = 4.dp).size(20.dp), tint = colors.faint)
    }
}
