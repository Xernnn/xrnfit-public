package com.xern.xrnfit

import android.app.Application
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.xern.xrnfit.ui.App
import com.xern.xrnfit.ui.FitTheme
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class FitApp : Application()

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) Landing.go(intent?.getStringExtra(Landing.EXTRA))
        setContent { FitTheme { App() } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        Landing.go(intent.getStringExtra(Landing.EXTRA))
    }
}

/** The tab a notification opens the app on: Me for an update that's ready. */
object Landing {
    const val EXTRA = "com.xern.xrnfit.TAB"
    const val ME = "me"
    private val TABS = setOf(ME, "devices", "health")
    private val _tab = MutableStateFlow<String?>(null)
    val tab: StateFlow<String?> = _tab.asStateFlow()

    fun go(tab: String?) {
        if (tab in TABS) _tab.value = tab
    }

    fun done() {
        _tab.value = null
    }

    /** Opens the app on [tab], as the launcher would, keeping the app's task. */
    fun intent(context: Context, tab: String): PendingIntent {
        val open = (context.packageManager.getLaunchIntentForPackage(context.packageName) ?: Intent(context, MainActivity::class.java))
            .putExtra(EXTRA, tab)
        // A request code of its own: PendingIntents that differ only in their extras are one and the same.
        return PendingIntent.getActivity(context, 2, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }
}

/** What Health Connect shows when asked why xrnfit wants the data. */
class RationaleActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { FitTheme { com.xern.xrnfit.ui.Rationale(onDone = ::finish) } }
    }
}
