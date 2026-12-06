package dev.omalauncher.appwidgets

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.omalauncher.widgets.Screen
import java.util.UUID

interface NativeWidgetGateway {
    fun allocate(): Int
    fun bind(record: NativeWidgetRecord): Boolean
    fun matches(record: NativeWidgetRecord): Boolean
    fun place(attempt: NativeWidgetAttempt): Boolean
    fun delete(record: NativeWidgetRecord)
}

enum class NativeWidgetError { Unavailable, DoesNotFit }

class NativeWidgetFlow(private val store: NativeWidgetStore, private val gateway: NativeWidgetGateway) {
    var error by mutableStateOf<NativeWidgetError?>(null)

    fun begin(provider: NativeWidgetProvider, screen: Screen, page: Int, replacing: String? = null): Boolean {
        if (store.pending != null) return false
        error = null
        return try {
            val record = NativeWidgetRecord("android-widget:${UUID.randomUUID()}", gateway.allocate(), provider.component, provider.profile, provider.label)
            store.pending = NativeWidgetAttempt(record, screen, page, provider.configure, replacing = replacing)
            if (gateway.bind(record)) bound() else store.pending = store.pending?.copy(stage = NativeWidgetStage.Binding, requestCode = store.requestCode())
            true
        } catch (_: Exception) {
            cancel(NativeWidgetError.Unavailable)
            false
        }
    }

    fun launched() {
        store.pending?.let { store.pending = it.copy(launched = true) }
    }

    fun result(stage: NativeWidgetStage, id: Int?, accepted: Boolean) {
        val pending = store.pending ?: return
        if (pending.stage != stage || (id != null && id != pending.record.id)) return
        if (!accepted) {
            cancel()
            return
        }
        try {
            if (!gateway.matches(pending.record)) cancel(NativeWidgetError.Unavailable)
            else if (stage == NativeWidgetStage.Binding) bound()
            else if (stage == NativeWidgetStage.Configuring) {
                if (pending.reconfigure) store.pending = null else finish()
            }
        } catch (_: Exception) {
            cancel(NativeWidgetError.Unavailable)
        }
    }

    fun reconfigure(key: String, screen: Screen, page: Int) {
        if (store.pending != null) return
        val record = store.entries.firstOrNull { it.key == key && !it.removing && it.id > 0 } ?: return
        error = null
        store.pending = NativeWidgetAttempt(record, screen, page, true, NativeWidgetStage.Configuring, reconfigure = true, requestCode = store.requestCode())
    }

    fun cancel(reason: NativeWidgetError? = null) {
        val pending = store.pending
        if (pending != null && !pending.reconfigure) {
            store.put(pending.record.copy(removing = true))
            remove(pending.record.key)
        }
        store.pending = null
        if (reason != null) error = reason
    }

    fun remove(key: String) {
        val record = store.entries.firstOrNull { it.key == key } ?: return
        store.markRemoving(key)
        runCatching { gateway.delete(record) }
            .onSuccess { store.remove(key) }
            .onFailure { error = NativeWidgetError.Unavailable }
    }

    fun recover(restoreResult: Boolean, readyToPlace: Boolean = true) {
        store.entries.filter { it.removing }.forEach { remove(it.key) }
        val pending = store.pending ?: return
        if (pending.stage == NativeWidgetStage.Placing) {
            if (readyToPlace) runCatching { finish() }.onFailure { cancel(NativeWidgetError.Unavailable) }
        } else if (pending.stage == NativeWidgetStage.Allocated || !restoreResult) cancel()
    }

    private fun bound() {
        val pending = store.pending ?: return
        if (!gateway.matches(pending.record)) {
            cancel(NativeWidgetError.Unavailable)
        } else if (pending.configure) {
            store.pending = pending.copy(stage = NativeWidgetStage.Configuring, launched = false, requestCode = store.requestCode())
        } else finish()
    }

    private fun finish() {
        val pending = store.pending ?: return
        store.pending = pending.copy(stage = NativeWidgetStage.Placing)
        if (!gateway.matches(pending.record)) {
            cancel(NativeWidgetError.Unavailable)
        } else if (!gateway.place(pending)) {
            cancel(NativeWidgetError.DoesNotFit)
        } else {
            store.put(pending.record)
            store.pending = null
            pending.replacing?.let(::remove)
        }
    }
}
