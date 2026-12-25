package io.github.adityamouryahub.pocketbench

import android.app.Application
import io.github.adityamouryahub.pocketbench.core.Clock
import io.github.adityamouryahub.pocketbench.device.DeviceProbe
import io.github.adityamouryahub.pocketbench.engine.RunAnywhereEngine
import io.github.adityamouryahub.pocketbench.run.SessionStore

class PocketBenchApp : Application() {
    val engine by lazy { RunAnywhereEngine(this, Clock.System) }
    val probe by lazy { DeviceProbe(this, Clock.System) }
    val sessions by lazy { SessionStore(this) }
}
