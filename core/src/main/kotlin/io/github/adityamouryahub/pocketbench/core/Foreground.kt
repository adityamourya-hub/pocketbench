package io.github.adityamouryahub.pocketbench.core

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Knows whether the app is in front, and counts how often it was not. The count matters: a brief
 * interruption can begin and end between two looks at the current state.
 */
class ForegroundTracker {
    private val state = MutableStateFlow(true)
    val isForeground: StateFlow<Boolean> = state.asStateFlow()

    @Volatile
    var interruptions = 0
        private set

    @Synchronized
    fun set(foreground: Boolean) {
        if (!foreground && state.value) interruptions++
        state.value = foreground
    }
}
