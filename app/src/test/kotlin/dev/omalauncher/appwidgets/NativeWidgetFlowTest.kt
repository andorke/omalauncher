package dev.omalauncher.appwidgets

import dev.omalauncher.widgets.Screen
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class NativeWidgetFlowTest {
    @get:Rule val temporary = TemporaryFolder()
    private val provider = NativeWidgetProvider("example/.Widget", 0, "Example", "Calendar", NativeWidgetDimensions(60, 80))

    private class Gateway : NativeWidgetGateway {
        val alive = mutableSetOf<Int>()
        var allowed = false
        var valid = true
        var room = true
        var failBind = false
        var failDelete = false
        override fun allocate() = (alive.maxOrNull()?.plus(1) ?: 1).also { alive += it }
        override fun bind(record: NativeWidgetRecord): Boolean {
            check(!failBind)
            return allowed
        }
        override fun matches(record: NativeWidgetRecord) = valid
        override fun place(attempt: NativeWidgetAttempt) = room
        override fun delete(record: NativeWidgetRecord) {
            check(!failDelete)
            alive -= record.id
        }
    }

    @Test fun cancellingBindingReleasesIdWithoutAddingAnInstance() {
        val store = NativeWidgetStore(temporary.newFile())
        val gateway = Gateway()
        val flow = NativeWidgetFlow(store, gateway)
        assertTrue(flow.begin(provider, Screen.MAIN, 1))
        assertEquals(NativeWidgetStage.Binding, store.pending?.stage)
        flow.result(NativeWidgetStage.Binding, null, false)
        assertTrue(store.entries.isEmpty())
        assertTrue(gateway.alive.isEmpty())
        assertNull(store.pending)
    }

    @Test fun duplicateClickAndCallbackCreateOnlyOneConfiguredInstance() {
        val store = NativeWidgetStore(temporary.newFile())
        val gateway = Gateway()
        val flow = NativeWidgetFlow(store, gateway)
        val configurable = provider.copy(configure = true)
        assertTrue(flow.begin(configurable, Screen.MAIN, 2))
        assertFalse(flow.begin(configurable, Screen.MAIN, 2))
        flow.result(NativeWidgetStage.Binding, null, true)
        assertTrue(store.entries.isEmpty())
        assertEquals(NativeWidgetStage.Configuring, store.pending?.stage)
        flow.result(NativeWidgetStage.Configuring, null, true)
        flow.result(NativeWidgetStage.Configuring, null, true)
        assertEquals(1, store.entries.size)
        assertEquals(1, gateway.alive.size)
        assertNull(store.pending)
    }

    @Test fun allowedWidgetWithoutRequiredConfigurationAddsImmediately() {
        val store = NativeWidgetStore(temporary.newFile())
        val gateway = Gateway().apply { allowed = true }
        val flow = NativeWidgetFlow(store, gateway)
        assertTrue(flow.begin(provider, Screen.MAIN, 1))
        assertEquals(1, store.entries.size)
        assertNull(store.pending)
    }

    @Test fun wrongCallbackCannotCompleteTheCurrentAttempt() {
        val store = NativeWidgetStore(temporary.newFile())
        val flow = NativeWidgetFlow(store, Gateway())
        flow.begin(provider, Screen.MAIN, 1)
        flow.result(NativeWidgetStage.Binding, 999, true)
        assertEquals(NativeWidgetStage.Binding, store.pending?.stage)
        assertTrue(store.entries.isEmpty())
    }

    @Test fun failedBindingOrPlacementDoesNotLeakAllocatedIds() {
        for (binding in listOf(true, false)) {
            val store = NativeWidgetStore(temporary.newFile())
            val gateway = Gateway().apply { allowed = true; failBind = binding; room = false }
            NativeWidgetFlow(store, gateway).begin(provider, Screen.MAIN, 1)
            assertTrue(gateway.alive.isEmpty())
            assertTrue(store.entries.isEmpty())
            assertNull(store.pending)
        }
    }

    @Test fun cancellingReconfigurationKeepsExistingInstance() {
        val store = NativeWidgetStore(temporary.newFile())
        val gateway = Gateway().apply { allowed = true }
        val flow = NativeWidgetFlow(store, gateway)
        flow.begin(provider, Screen.MAIN, 1)
        val record = store.entries.single()
        flow.reconfigure(record.key, Screen.MAIN, 1)
        flow.result(NativeWidgetStage.Configuring, null, false)
        assertEquals(listOf(record), store.entries)
        assertEquals(setOf(record.id), gateway.alive)
    }

    @Test fun coldRestartCancelsLostAttemptButKeepsAddedInstances() {
        val file = temporary.newFile()
        val store = NativeWidgetStore(file)
        val gateway = Gateway().apply { allowed = true }
        val flow = NativeWidgetFlow(store, gateway)
        flow.begin(provider, Screen.MAIN, 1)
        gateway.allowed = false
        flow.begin(provider, Screen.MAIN, 1)
        NativeWidgetFlow(NativeWidgetStore(file), gateway).recover(false)
        assertEquals(1, NativeWidgetStore(file).entries.size)
        assertEquals(setOf(1), gateway.alive)
        assertNull(NativeWidgetStore(file).pending)
    }

    @Test fun invalidBindingCannotCreateAnInstance() {
        val store = NativeWidgetStore(temporary.newFile())
        val gateway = Gateway().apply { valid = false }
        val flow = NativeWidgetFlow(store, gateway)
        flow.begin(provider, Screen.MAIN, 1)
        flow.result(NativeWidgetStage.Binding, null, true)
        assertTrue(store.entries.isEmpty())
        assertTrue(gateway.alive.isEmpty())
    }

    @Test fun failedDeletionIsRetriedAfterReload() {
        val file = temporary.newFile()
        val store = NativeWidgetStore(file)
        val gateway = Gateway().apply { allowed = true }
        val flow = NativeWidgetFlow(store, gateway)
        flow.begin(provider, Screen.MAIN, 1)
        val record = store.entries.single()
        gateway.failDelete = true
        flow.remove(record.key)
        assertTrue(NativeWidgetStore(file).entries.single().removing)
        gateway.failDelete = false
        NativeWidgetFlow(NativeWidgetStore(file), gateway).recover(false)
        assertTrue(NativeWidgetStore(file).entries.isEmpty())
        assertTrue(gateway.alive.isEmpty())
    }

    @Test fun replacementKeepsOriginalUntilTheNewInstanceIsReady() {
        val store = NativeWidgetStore(temporary.newFile())
        val gateway = Gateway().apply { allowed = true }
        val flow = NativeWidgetFlow(store, gateway)
        flow.begin(provider, Screen.MAIN, 1)
        val original = store.entries.single()
        flow.begin(provider.copy(configure = true), Screen.MAIN, 1, replacing = original.key)
        flow.result(NativeWidgetStage.Configuring, null, false)
        assertEquals(listOf(original), store.entries)
        flow.begin(provider.copy(configure = true), Screen.MAIN, 1, replacing = original.key)
        flow.result(NativeWidgetStage.Configuring, null, true)
        assertEquals(1, store.entries.size)
        assertNotEquals(original.key, store.entries.single().key)
        assertEquals(setOf(store.entries.single().id), gateway.alive)
    }

    @Test fun recoveringPlacementWaitsForTheHomeGeometry() {
        val store = NativeWidgetStore(temporary.newFile())
        val gateway = Gateway().apply { allowed = true }
        val record = NativeWidgetRecord("android-widget:pending", gateway.allocate(), provider.component, 0, "Calendar")
        store.pending = NativeWidgetAttempt(record, Screen.MAIN, 1, false, NativeWidgetStage.Placing)
        val flow = NativeWidgetFlow(store, gateway)
        flow.recover(false, readyToPlace = false)
        assertTrue(store.entries.isEmpty())
        assertEquals(NativeWidgetStage.Placing, store.pending?.stage)
        flow.recover(true)
        assertEquals(listOf(record), store.entries)
        assertNull(store.pending)
    }

    @Test fun restoredAllocationWithoutAnExternalResultIsCancelled() {
        val file = temporary.newFile()
        val store = NativeWidgetStore(file)
        val gateway = Gateway().apply { allowed = true }
        NativeWidgetFlow(store, gateway).begin(provider, Screen.MAIN, 1)
        val existing = store.entries.single()
        val pending = existing.copy(key = "android-widget:interrupted", id = gateway.allocate())
        store.pending = NativeWidgetAttempt(pending, Screen.MAIN, 1, false)
        val restored = NativeWidgetStore(file)
        NativeWidgetFlow(restored, gateway).recover(true)
        assertNull(restored.pending)
        assertEquals(listOf(existing), restored.entries)
        assertEquals(setOf(existing.id), gateway.alive)
    }
}
