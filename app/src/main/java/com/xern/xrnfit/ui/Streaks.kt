package com.xern.xrnfit.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import com.xern.xrnfit.data.TierRun

/**
 * Each colour's run of days at it or higher, side by side from 1× to 3×: its medal, the run now
 * (faint while there's none), and under it the longest there has been, in grey.
 */
@Composable
fun StreakCard(runs: List<TierRun>, modifier: Modifier = Modifier) {
    FitCard(modifier, padding = 14.dp) {
        Row(Modifier.fillMaxWidth()) {
            runs.forEach { r ->
                Column(
                    Modifier.weight(1f).clearAndSetSemantics { contentDescription = "${tierLabel(r.tier)}: ${r.current} days, longest ${r.longest}" },
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Medal(r.tier, Modifier.size(30.dp))
                    Spacer(Modifier.size(8.dp))
                    Text("${r.current}", style = Type.value, color = if (r.current > 0) colors.text else colors.faint, maxLines = 1)
                    Text("${r.longest}", style = Type.small, color = colors.faint, maxLines = 1)
                }
            }
        }
    }
}
