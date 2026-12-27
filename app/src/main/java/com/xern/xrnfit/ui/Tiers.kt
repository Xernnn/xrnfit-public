package com.xern.xrnfit.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.xern.xrnfit.data.StepTier
import com.xern.xrnfit.data.TierTally
import com.xern.xrnfit.data.toNextTier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import java.util.Locale
import com.xern.xrnfit.data.stepTier
import com.xern.xrnfit.data.toNextText

// The step tiers as figures: a period's medal and its days by tier, a day's tier and the way to the next.

/** The tiers from master down to none, as the counts row lists them. */
private val DOWN = StepTier.entries.reversed()

/** How many goals an average day walked, the figure a period's tier is shown by: "2.1×". */
private fun timesText(average: Double?, goal: Int): String =
    average?.let { String.format(Locale.ENGLISH, "%.1f×", it / goal.coerceAtLeast(1)) } ?: "–"

/**
 * A week's, month's, year's or all days' tiers, by colour only: the period's own medal (its average
 * day's) and how many goals that average walked, what it still needs for the next tier, the period
 * before's medal in grey, then each tier's medal with its days and the period before's under them in grey.
 */
@Composable
fun TierCard(now: TierTally, goal: Int, before: TierTally?, beforeTitle: String?) {
    FitCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Medal(now.tier, Modifier.size(44.dp))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(timesText(now.average, goal), style = Type.value, color = if (now.tier == StepTier.UNDER) colors.text else tierInk(now.tier), maxLines = 1)
                if (now.average == null) {
                    Text("a day", style = Type.small, color = colors.muted, maxLines = 1)
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("a day · ", style = Type.small, color = colors.muted, maxLines = 1)
                        ToNextLine(now.average, goal, Type.small, colors.muted, 12.dp)
                    }
                }
            }
            if (before != null && beforeTitle != null) {
                Column(horizontalAlignment = Alignment.End) {
                    Text(if (before.days == 0) "–" else timesText(before.average, goal), style = Type.label, color = colors.muted, maxLines = 1)
                    Text(beforeTitle, style = Type.small, color = colors.faint, maxLines = 1)
                }
                Spacer(Modifier.width(8.dp))
                Medal(if (before.days == 0) StepTier.UNDER else before.tier, Modifier.size(26.dp), dim = true)
            }
        }
        Spacer(Modifier.height(16.dp))
        Row(Modifier.fillMaxWidth()) {
            DOWN.forEach { t ->
                val n = now.of(t)
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Medal(t, Modifier.size(24.dp))
                    Spacer(Modifier.height(2.dp))
                    Text("$n", style = Type.value, color = if (n == 0) colors.faint else colors.text, maxLines = 1)
                    if (before != null) Text("${before.of(t)}", style = Type.small, color = colors.faint, maxLines = 1)
                }
            }
        }
    }
}

/**
 * The way to the next tier, by colour: "1,840 to" and the next tier's medal. A day at the top tier,
 * with none above, says how many goals it walked: "3.2× goal".
 */
@Composable
fun ToNextLine(steps: Double?, goal: Int, style: TextStyle = Type.label, color: androidx.compose.ui.graphics.Color = colors.muted, medal: Dp = 14.dp, modifier: Modifier = Modifier) {
    val next = toNextTier(steps, goal)
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Text(toNextText(steps, goal), style = style, color = color, maxLines = 1)
        if (next != null) {
            Spacer(Modifier.width(5.dp))
            Medal(next.tier, Modifier.size(medal))
        }
    }
}

/** A day's medal and the way to the next one: "● 1,840 to ●". */
@Composable
fun TierLine(steps: Double?, goal: Int, modifier: Modifier = Modifier) {
    val tier = stepTier(steps, goal)
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        if (tier != StepTier.UNDER) {
            Medal(tier, Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
        }
        ToNextLine(steps, goal)
    }
}

/** Each tier a week reached, highest first, as a small medal and its days: the week card's figure. */
@Composable
fun MedalCounts(counts: Map<StepTier, Int>, modifier: Modifier = Modifier) {
    val reached = DOWN.filter { it != StepTier.UNDER && (counts[it] ?: 0) > 0 }
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        if (reached.isEmpty()) Text("0", style = Type.label, color = colors.muted)
        reached.forEach { t ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Medal(t, Modifier.size(14.dp))
                Text("${counts[t]}", Modifier.padding(start = 3.dp), style = Type.label, color = colors.text)
            }
        }
    }
}
