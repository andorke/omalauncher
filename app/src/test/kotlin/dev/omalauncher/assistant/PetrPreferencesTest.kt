package dev.omalauncher.assistant

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.time.ZoneId
import java.time.ZonedDateTime

class PetrPreferencesTest {
    @get:Rule val folder = TemporaryFolder()
    private val zone = ZoneId.of("Europe/Moscow")
    private val now = ZonedDateTime.parse("2026-12-30T10:00:00+03:00").toInstant().toEpochMilli()
    private var book = FollowThrough()
    private fun ask(body: String, chat: String? = "agy-a"): JSONObject {
        val (next, answer) = book.command(JSONObject(body), chat, now, zone)
        book = next
        return answer
    }

    @Test fun allAgentsShareRulesButOnlyOneChatPauses() {
        assertEquals("applied", ask("""{"operation":"set","version":0,"exclude":["заказ"],"days":[3,5],"from":"09:00","to":"11:00"}""").getString("status"))
        assertFalse(book.allows("codex", "Проверить заказ", now, zone))
        assertTrue(book.allows("codex", "Обещание", now, zone))
        assertFalse(book.allows("codex", "Обещание", now + 3600000, zone))
        ask("""{"operation":"set","version":1,"scope":"chat","pause_until":"2026-12-30T10:30"}""")
        assertFalse(book.allows("agy-a", "Обещание", now, zone))
        assertTrue(book.allows("agy-b", "Обещание", now, zone))
        assertTrue(book.allows("agy-a", "Обещание", now + 1800000, zone))
        val store = AssistantTaskStore(folder.root)
        store.updateState { it.copy(followThrough = book) }
        assertEquals(book, AssistantTaskStore(folder.root).load().followThrough)
    }

    @Test fun repeatedUndoCannotRollBackAnotherChange() {
        ask("""{"operation":"set","version":0,"enabled":false}""")
        val cmd = """{"operation":"set","version":1,"scope":"chat","enabled":false}"""
        ask(cmd)
        assertEquals("conflict", ask(cmd).getString("status"))
        assertEquals("applied", ask("""{"operation":"undo","scope":"chat","version":2}""").getString("status"))
        assertEquals("conflict", ask("""{"operation":"undo","scope":"chat","version":2}""").getString("status"))
        assertFalse(book.allows("agy-a", "Anything", now, zone))
        assertEquals(1, book.rules.size)
        assertEquals("applied", ask("""{"operation":"undo","version":3}""","codex").getString("status"))
        assertTrue(book.rules.isEmpty())
    }

    @Test fun malformedOrUnboundChangesFailClosed() {
        for (fields in listOf(""""days":[0]""",""""enabled":"false"""",""""pause_until":"yesterday"""",""""from":"09:00"""",""""prompt":"send mail"""",""""scope":"chat","enabled":false""")) {
            assertEquals("invalid", ask("""{"operation":"set","version":0,$fields}""", null).getString("status"))
        }
        assertEquals(FollowThrough(), book)
        assertEquals("invalid", ask("""{"operation":"read","enabled":false}""").getString("status"))
    }

    @Test fun repeatedReadCannotRevealAnUnrelatedLocalRule() {
        ask("""{"operation":"set","scope":"chat","version":0,"suggest":"ZFG","days":[5]}""")
        assertFalse(ask("""{"operation":"read"}""","claude").toString().contains("ZFG"))
        assertTrue(ask("""{"operation":"read"}""").toString().contains("ZFG"))
    }
}
