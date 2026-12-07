package com.jarvis.assistant.tools

import com.jarvis.assistant.core.JarvisEventBus
import com.jarvis.assistant.core.JarvisState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Coordinates interactive user confirmation for sensitive or irreversible operations
 * (sending messages, deleting files, sensitive UI actions).
 */
object ConfirmationCoordinator {

    private val pending = ConcurrentHashMap<String, CompletableDeferred<Boolean>>()

    suspend fun requestConfirmation(
        title: String,
        detail: String,
        riskLevel: String = "medium",
        timeoutMs: Long = 60_000L
    ): Boolean {
        val id = UUID.randomUUID().toString()
        val deferred = CompletableDeferred<Boolean>()
        pending[id] = deferred

        val prevState = JarvisEventBus.state.value
        JarvisEventBus.updateState(JarvisState.CONFIRMING, title)
        JarvisEventBus.emitConfirmation(id, title, detail, riskLevel)

        return try {
            val result = withTimeoutOrNull(timeoutMs) { deferred.await() } ?: false
            JarvisEventBus.emitConfirmationResolved(id, result)
            result
        } finally {
            pending.remove(id)
            if (JarvisEventBus.state.value == JarvisState.CONFIRMING) {
                JarvisEventBus.updateState(prevState, "")
            }
        }
    }

    fun resolve(requestId: String, approved: Boolean) {
        pending[requestId]?.complete(approved)
    }

    fun resolveLatest(approved: Boolean): Boolean {
        val entry = pending.entries.firstOrNull() ?: return false
        entry.value.complete(approved)
        return true
    }

    fun cancelAll() {
        pending.values.forEach { it.complete(false) }
        pending.clear()
    }
}
