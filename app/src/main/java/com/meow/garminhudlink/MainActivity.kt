package com.meow.garminhudlink

import android.content.Context
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.ViewModelProvider
import com.meow.garminhudlink.ui.ReconScreen
import com.meow.garminhudlink.ui.ReconViewModel
import com.meow.garminhudlink.ui.theme.GarminHudLinkTheme

class MainActivity : ComponentActivity() {
    private val vm: ReconViewModel by lazy { ViewModelProvider(this)[ReconViewModel::class.java] }

    override fun attachBaseContext(newBase: Context) {
        // Apply the in-app language override before resources are inflated.
        super.attachBaseContext(AppLanguage.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppSession.activities.add(this)
        // Opening the app clears any previous self-shutdown (NavDumper gate).
        com.meow.garminhudlink.bt.HudPrefs(this).shutDown = false
        enableEdgeToEdge()
        setContent {
            GarminHudLinkTheme {
                ReconScreen(vm)
            }
        }
    }

    override fun onDestroy() {
        AppSession.activities.remove(this)
        super.onDestroy()
    }
}
