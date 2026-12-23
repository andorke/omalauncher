package dev.omalauncher.voice

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import org.junit.Assert.*
import org.junit.Test

class DictationEditTest {
    private val draft = DictationDraft("до [сюда] после", 9, 3)
    private val raw = "до эээ слово после"
    private val edited = "до слово после"

    @Test fun onlyTheSpokenSelectionChangesAndUndoRestoresTheRawFragmentOnce() = runBlocking {
        val editor = DictationEdit()
        val updates = mutableListOf(raw)
        editor.start(this, draft, "эээ слово", { it == updates.last() }, updates::add) {
            assertEquals("эээ слово", it)
            "слово"
        }
        yield()
        assertTrue(editor.canUndo)
        assertEquals(TextRange(8), editor.value(edited).selection)
        editor.undo()
        editor.undo()
        assertFalse(editor.canUndo)
        assertEquals(listOf(raw, edited, raw), updates)
        assertEquals(TextRange(12), editor.value(raw).selection)
    }

    @Test fun submittingMovingTheCursorTypingAndStartingAgainRevokeLateEdits() = runBlocking {
        for (case in 0..4) {
            val editor = DictationEdit()
            val gate = CompletableDeferred<Unit>()
            var current = raw
            val writes = mutableListOf<String>()
            editor.start(this, draft, "эээ слово", { it == current }, writes::add) {
                withContext(NonCancellable) { gate.await() }
                "поздно"
            }
            yield()
            when (case) {
                0 -> editor.cancel()
                1 -> editor.input(TextFieldValue(raw, TextRange(1)))
                2 -> {
                    editor.input(TextFieldValue(raw + "а"))
                    editor.input(TextFieldValue(raw))
                }
                3 -> editor.input(TextFieldValue(raw, TextRange(1), TextRange(0, 2)))
                else -> current = "другой чат"
            }
            gate.complete(Unit)
            yield()
            assertTrue(writes.isEmpty())
            assertFalse(editor.pending)
            assertFalse(editor.canUndo)
        }
    }

    @Test fun aNewTurnCannotInheritAnOldResultOrUndo() = runBlocking {
        val editor = DictationEdit()
        val writes = mutableListOf<String>()
        val gate = CompletableDeferred<Unit>()
        editor.start(this, draft, "эээ слово", { true }, writes::add) {
            withContext(NonCancellable) { gate.await() }
            "поздно"
        }
        yield()
        editor.start(this, draft, "новое", { true }, writes::add) { "свежее" }
        gate.complete(Unit)
        yield()
        editor.input(TextFieldValue("мой текст"))
        editor.undo()
        assertEquals(listOf("до свежее после"), writes)
    }

    @Test fun emptyBusyIncompleteUnchangedOrFailedEditsNeverOverwriteTheOriginal() = runBlocking {
        val editor = DictationEdit()
        val writes = mutableListOf<String>()
        for (result in listOf(null, " ", "эээ слово", "failure")) {
            editor.start(this, draft, "эээ слово", { true }, writes::add) {
                if (result == "failure") error("engine")
                result
            }
            yield()
            assertFalse(editor.canUndo)
        }
        var called = false
        editor.start(this, draft, "", { true }, writes::add) { called = true; "x" }
        editor.start(this, draft, "текст", { false }, writes::add) { called = true; "x" }
        yield()
        assertFalse(called)
        assertTrue(writes.isEmpty())
    }
}
