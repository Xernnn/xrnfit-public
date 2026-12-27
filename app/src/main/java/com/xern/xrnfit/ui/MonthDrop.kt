package com.xern.xrnfit.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.xern.xrnfit.data.DaysDoc
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale

private val MONTH_TITLE = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.ENGLISH)
private val WEEKDAYS = listOf("M", "T", "W", "T", "F", "S", "S")

/**
 * The month the page's day is in, in a sheet from the day chooser: a ring a day round its date,
 * coloured by tier, the arrows (or a swipe) going a month back or on. A tap on a day shows it.
 * [live] holds figures newer than the hub's, such as today's.
 */
@Composable
fun MonthDrop(expanded: Boolean, close: () -> Unit, day: LocalDate, today: LocalDate, goal: Int, live: Map<LocalDate, Double?>, pick: (LocalDate) -> Unit) {
    if (!expanded) return
    Sheet(close) {
        var month by remember(day) { mutableStateOf(YearMonth.from(day)) }
        val last = minOf(month.atEndOfMonth(), today)
        val doc = rememberDoc<DaysDoc>("api/v1/health/days?from=${month.atDay(1)}&to=$last")
        val steps = remember(doc.value, live, month) {
            buildMap<LocalDate, Double?> {
                doc.value?.days.orEmpty().forEach { d -> runCatching { LocalDate.parse(d.date) }.getOrNull()?.let { put(it, d.steps) } }
                live.forEach { (d, v) -> if (v != null && YearMonth.from(d) == month) put(d, v) }
            }
        }
        MonthBody(month, today, day, steps, goal, { month = it }, close) { d ->
            pick(d)
            close()
        }
    }
}

/** What [MonthDrop] shows, apart from its window, so a preview can draw it: the month, and Cancel. */
@Composable
fun MonthBody(month: YearMonth, today: LocalDate, selected: LocalDate?, steps: Map<LocalDate, Double?>, goal: Int, onMonth: (YearMonth) -> Unit, close: () -> Unit, onPick: (LocalDate) -> Unit) {
    SheetBody(null, listOf(cancel(close))) {
        MonthGrid(month, today, selected, steps, goal, onMonth, Modifier.bleed(10.dp), onPick)
    }
}

/** A month of day rings, Monday first; the days to come faint and not to be picked. */
@Composable
fun MonthGrid(month: YearMonth, today: LocalDate, selected: LocalDate?, steps: Map<LocalDate, Double?>, goal: Int, onMonth: (YearMonth) -> Unit, modifier: Modifier = Modifier, onPick: (LocalDate) -> Unit) {
    val thisMonth = YearMonth.from(today)
    val later = month < thisMonth
    Column(modifier.padding(horizontal = 10.dp, vertical = 4.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            IconButton({ onMonth(month.minusMonths(1)) }) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Month before", tint = colors.text) }
            Text(month.atDay(1).format(MONTH_TITLE), Modifier.weight(1f), style = Type.cardTitle, color = colors.text, textAlign = TextAlign.Center, maxLines = 1)
            IconButton({ onMonth(month.plusMonths(1)) }, enabled = later) {
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "Month after", tint = if (later) colors.text else colors.faint)
            }
        }
        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
            WEEKDAYS.forEach { Text(it, Modifier.weight(1f), style = Type.tiny, color = colors.muted, textAlign = TextAlign.Center) }
        }
        val first = month.atDay(1)
        val lead = first.dayOfWeek.value - 1
        val cells = lead + month.lengthOfMonth()
        Column(
            Modifier.swipeStep { by -> if (by < 0 || later) onMonth(month.plusMonths(by)) },
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            for (row in 0 until (cells + 6) / 7) {
                Row(Modifier.fillMaxWidth()) {
                    for (col in 0 until 7) {
                        val i = row * 7 + col - lead
                        Box(Modifier.weight(1f).height(46.dp), Alignment.Center) {
                            if (i in 0 until month.lengthOfMonth()) {
                                val d = first.plusDays(i.toLong())
                                DayCell(d, today, d == selected, steps[d], goal, onPick)
                            }
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(6.dp))
    }
}

@Composable
private fun DayCell(d: LocalDate, today: LocalDate, chosen: Boolean, steps: Double?, goal: Int, onPick: (LocalDate) -> Unit) {
    val future = d > today
    Box(
        Modifier.size(44.dp).clip(CircleShape)
            .background(if (chosen) colors.card2 else Color.Transparent)
            .clickable(enabled = !future) { onPick(d) },
        Alignment.Center,
    ) {
        DayRing(steps, goal, Modifier.size(40.dp), stroke = 3.dp, future = future) {
            Text(
                "${d.dayOfMonth}",
                style = Type.small.copy(fontWeight = if (d == today) FontWeight.Bold else FontWeight.Normal),
                color = when {
                    future -> colors.faint
                    d == today || chosen -> colors.text
                    else -> colors.muted
                },
                maxLines = 1,
            )
        }
    }
}
