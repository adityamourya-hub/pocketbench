package io.github.adityamouryahub.pocketbench

import android.content.Intent
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.adityamouryahub.pocketbench.run.BenchViewModel
import io.github.adityamouryahub.pocketbench.run.RunRequest
import io.github.adityamouryahub.pocketbench.run.Screen
import io.github.adityamouryahub.pocketbench.ui.PocketBenchScreens
import io.github.adityamouryahub.pocketbench.ui.PocketBenchTheme

class MainActivity : ComponentActivity() {
    private val viewModel: BenchViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) RunRequest.fromIntent(intent)?.let(viewModel::startFromAdb)
        setContent {
            val state by viewModel.ui.collectAsStateWithLifecycle()
            LaunchedEffect(state.screen is Screen.Running) { keepScreenOn(state.screen is Screen.Running) }
            PocketBenchTheme { PocketBenchScreens(state, viewModel) }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        RunRequest.fromIntent(intent)?.let(viewModel::startFromAdb)
    }

    // Android may move an app that is not in front to slower cores, so a trial that overlaps with
    // losing the foreground is not comparable.
    override fun onResume() {
        super.onResume()
        viewModel.foreground.set(true)
        viewModel.refresh()
    }

    override fun onPause() {
        viewModel.foreground.set(false)
        super.onPause()
    }

    private fun keepScreenOn(on: Boolean) {
        if (on) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }
}
