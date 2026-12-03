package ir.tabdil.app

import kotlinx.coroutines.flow.MutableStateFlow

object LiveState {
    val running = MutableStateFlow(false)
    val finished = MutableStateFlow(false)
    val busy = MutableStateFlow(false)
    val text = MutableStateFlow("")
    val elapsedMs = MutableStateFlow(0L)
    val level = MutableStateFlow(0f)
    val status = MutableStateFlow("")

    fun reset() {
        running.value = false
        finished.value = false
        busy.value = false
        text.value = ""
        elapsedMs.value = 0L
        level.value = 0f
        status.value = ""
    }
}
