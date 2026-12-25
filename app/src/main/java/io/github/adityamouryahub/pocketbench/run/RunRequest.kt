package io.github.adityamouryahub.pocketbench.run

import android.content.Intent
import io.github.adityamouryahub.pocketbench.BuildConfig
import io.github.adityamouryahub.pocketbench.core.TestPlan

/** A run asked for over adb. Debug builds only, see [fromIntent]. */
data class RunRequest(
    val plan: TestPlan,
    val modelId: String,
    val sessionId: String,
    /** Names of blocking checks to run in spite of. They are recorded in the session. */
    val allow: Set<String>,
) {
    companion object {
        const val ACTION = "${BuildConfig.APPLICATION_ID}.RUN"

        /** Null unless this is a well-formed request in a debug build. The activity is exported, so a
         *  release build must not let other apps start runs or name files. */
        fun fromIntent(intent: Intent?): RunRequest? {
            if (!BuildConfig.DEBUG || intent?.action != ACTION) return null
            return RunRequest(
                plan = TestPlan.byId(intent.getStringExtra("plan").orEmpty()) ?: return null,
                modelId = intent.getStringExtra("model")?.takeIf(SessionStore.VALID_ID::matches) ?: return null,
                sessionId = intent.getStringExtra("session")?.takeIf(SessionStore.VALID_ID::matches) ?: return null,
                allow = intent.getStringExtra("allow").orEmpty().split(',').filter { it.isNotBlank() }.toSet(),
            )
        }
    }
}
