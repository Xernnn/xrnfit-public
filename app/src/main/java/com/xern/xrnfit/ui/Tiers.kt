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
import com.xern.xrnfit.data.stepTier
import com.xern.xrnfit.data.toNextText

// The step tiers as figures: a period's medal and its days by tier, a day's tier and the way to the next.

/** The tiers from master down to none, as the counts row lists them. */
private val DOWN = StepTier.entries.reversed()

/**
 * A week's, month's, year's or all days' tiers: the period's own medal (its average day's), what that
 * average still needs for the next tier, the period before's medal in grey, then each tier's days
 * with the period before's under them in grey.
 */
@Composable
fun TierCard(now: TierTally, goal: Int, before: TierTally?, beforeTitle: String?) {
    FitCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Medal(now.tier, Modifier.size(44.dp))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(tierLabel(now.tier), style = Type.value, color = if (now.tier == StepTier.UNDER) colors.text else tierInk(now.tier), maxLines = 1)
                Text(if (now.average == null) "a day" else "a day · ${toNextText(now.average, goal)}", style = Type.small, color = colors.muted, maxLines = 1)
            }
            if (before != null && beforeTitle != null) {
                Column(horizontalAlignment = Alignment.End) {
                    Text(if (before.days == 0) "–" else tierLabel(before.tier), style = Type.label, color = colors.muted, maxLines = 1)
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
                    Text(tierLabel(t), style = Type.tiny, color = colors.muted, maxLines = 1)
                    Text("$n", style = Type.value, color = if (n == 0) colors.faint else colors.text, maxLines = 1)
                    if (before != null) Text("${before.of(t)}", style = Type.small, color = colors.faint, maxLines = 1)
                }
            }
        }
    }
}

/** A day's medal, its tier and the way to the next one: "Silver · 1,840 to Gold". */
@Composable
fun TierLine(steps: Double?, goal: Int, modifier: Modifier = Modifier) {
    val tier = stepTier(steps, goal)
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Medal(tier, Modifier.size(18.dp))
        Spacer(Modifier.width(6.dp))
        if (tier != StepTier.UNDER) {
            Text(tierLabel(tier), style = Type.label, color = tierInk(tier), maxLines = 1)
            Text(" · ", style = Type.label, color = colors.faint)
        }
        Text(toNextText(steps, goal), style = Type.label, color = colors.muted, maxLines = 1)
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
