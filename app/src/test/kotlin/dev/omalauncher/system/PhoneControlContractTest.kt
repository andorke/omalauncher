package dev.omalauncher.system

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneControlContractTest {
    @Test
    fun parsesAllSupportedUiSubcommands() {
        assertEquals(UiAction.Tree, PhoneControlContract.parse(listOf("tree")))
        assertEquals(UiAction.Tap(540f, 1200f), PhoneControlContract.parse(listOf("tap", "540", "1200")))
        assertEquals(UiAction.Click("Отправить"), PhoneControlContract.parse(listOf("click", "Отправить")))
        assertEquals(UiAction.Text("привет мир"), PhoneControlContract.parse(listOf("text", "привет", "мир")))
        assertEquals(UiAction.Swipe(100f, 900f, 100f, 200f, 300L), PhoneControlContract.parse(listOf("swipe", "100", "900", "100", "200")))
        assertEquals(UiAction.Swipe(100f, 900f, 100f, 200f, 600L), PhoneControlContract.parse(listOf("swipe", "100", "900", "100", "200", "600")))
        assertEquals(UiAction.Key("back"), PhoneControlContract.parse(listOf("key", "back")))
        assertEquals(UiAction.Wait("Готово", 5000L), PhoneControlContract.parse(listOf("wait", "Готово", "5000")))
        assertEquals(null, PhoneControlContract.parse(listOf("key", "power_off")))
        assertEquals(null, PhoneControlContract.parse(listOf("tap", "abc", "10")))
        assertEquals(null, PhoneControlContract.parse(emptyList()))
    }

    @Test
    fun capsNodeListAt300AndFlagsTruncation() {
        val sample =
            (1..350).map {
                UiNodeSnapshot(
                    text = "n$it",
                    desc = "",
                    id = "",
                    cls = "View",
                    bounds = listOf(0, 0, 10, 10),
                    clickable = true,
                    editable = false,
                    scrollable = false,
                )
            }
        val (kept, truncated) = PhoneControlContract.capNodes(sample)
        assertEquals(300, kept.size)
        assertTrue(truncated)
    }

    @Test
    fun clampsWaitTimeoutTo30Seconds() {
        assertEquals(UiAction.Wait("OK", 30_000L), PhoneControlContract.parse(listOf("wait", "OK", "999999")))
    }
}
