package dev.omalauncher.appwidgets

import dev.omalauncher.widgets.Screen
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class NativeWidgetStoreTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun instancesAndPendingAttemptSurviveReload() {
        val file = temporary.newFile()
        val store = NativeWidgetStore(file)
        val first = NativeWidgetRecord("android-widget:first", 41, "example/.Calendar", 0, "Calendar")
        val second = first.copy(key = "android-widget:second", id = 42)
        store.put(first)
        store.put(second)
        store.pending = NativeWidgetAttempt(second.copy(key = "android-widget:pending", id = 43), Screen.COVER, 2, true)
        val restored = NativeWidgetStore(file)
        assertEquals(listOf(first, second), restored.entries)
        assertEquals(43, restored.pending?.record?.id)
        assertEquals(Screen.COVER, restored.pending?.screen)
        assertEquals(2, restored.pending?.page)
    }

    @Test fun oneMalformedEntryDoesNotDiscardOtherInstances() {
        val file = temporary.newFile()
        val store = NativeWidgetStore(file)
        store.put(NativeWidgetRecord("android-widget:good", 9, "example/.Widget", 0, "Example"))
        val root = JSONObject(file.readText())
        root.getJSONObject("data").getJSONArray("entries").put(JSONObject().put("id", "broken"))
        file.writeText(root.toString())
        assertEquals(listOf("android-widget:good"), NativeWidgetStore(file).entries.map { it.key })
    }

    @Test fun unknownReferenceIsAPlaceholderWithoutASystemId() {
        val store = NativeWidgetStore(temporary.newFile())
        store.reference("android-widget:missing")
        assertEquals(0, store.entries.single().id)
        store.reference("android-widget:missing")
        assertEquals(1, store.entries.size)
    }

    @Test fun deletionIntentSurvivesInterruptionAndKeepsOtherInstance() {
        val file = temporary.newFile()
        val store = NativeWidgetStore(file)
        store.put(NativeWidgetRecord("android-widget:a", 1, "example/.Widget", 0, "Example"))
        store.put(NativeWidgetRecord("android-widget:b", 2, "example/.Widget", 0, "Example"))
        store.markRemoving("android-widget:a")
        val restored = NativeWidgetStore(file)
        assertTrue(restored.entries.first { it.id == 1 }.removing)
        restored.remove("android-widget:a")
        assertEquals(listOf(2), NativeWidgetStore(file).entries.map { it.id })
    }
}
