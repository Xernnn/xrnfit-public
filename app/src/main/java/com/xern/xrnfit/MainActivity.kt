package com.xern.xrnfit

import android.app.Application
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.xern.xrnfit.ui.App
import com.xern.xrnfit.ui.FitTheme

class FitApp : Application()

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { FitTheme { App() } }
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
