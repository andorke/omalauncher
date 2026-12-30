package dev.omalauncher.voice.live

import java.util.ArrayDeque
import java.time.DayOfWeek

internal class CallSummary(private val now: () -> Long = System::currentTimeMillis) {
    private val window = ArrayDeque<Pair<Long, String>>()
    private val outcomes = ArrayDeque<String>()
    var day: DayOfWeek? = null
        private set
    private var action = ""

    fun topic(text: String) {
        val phrase = text.trim().take(500)
        if (phrase.isBlank()) return
        val safe = !unsafe(phrase)
        val lower = phrase.lowercase()
        val days = weekdays.mapIndexedNotNull { index, name ->
            if (name.containsMatchIn(lower)) DayOfWeek.of(index + 1) else null
        }
        if (!safe || cancellation.containsMatchIn(lower) || days.isNotEmpty()) {
            day = days.singleOrNull()?.takeIf {
                safe && !cancellation.containsMatchIn(lower) && revisit.containsMatchIn(lower)
            }
        }
        if (!safe || phrase.length < 5) return
        trim()
        if (window.size >= 3) window.removeFirst()
        window.addLast(now() to phrase)
    }

    private fun trim() {
        while (window.isNotEmpty() && now() - window.first.first > 90_000L) window.removeFirst()
    }

    fun action(value: String) {
        action = value
    }

    fun result(value: String) {
        outcomes.remove(value)
        if (outcomes.size == 2) outcomes.removeFirst()
        outcomes.addLast(value)
    }

    fun text(): String = combine(outcomes.toList().ifEmpty { listOf(action) })

    fun takeContext(): List<String> {
        trim()
        return window.map { it.second }.also { window.clear() }
    }

    companion object {
        fun combine(results: List<String>): String {
            val parts = results.filter { it.isNotBlank() }.distinct().takeLast(2)
            val both = parts.joinToString(" ")
            if (both.length <= 180) return both
            val last = parts.last()
            if (last.length <= 180) return last
            val prefix = last.take(179)
            val boundary = prefix.lastIndexOf(". ").takeIf { it > 0 }?.plus(1)
                ?: prefix.lastIndexOf(' ').takeIf { it > 0 } ?: prefix.length
            return prefix.take(boundary).dropLastWhile(Char::isHighSurrogate).trimEnd('.', ' ') + "…"
        }

        private val weekdays = listOf("понедельник", "вторник", "среду", "четверг", "пятницу", "субботу", "воскресенье")
            .map { Regex("""(?<!\p{L})$it(?!\p{L})""") }
        private val revisit = Regex("""(?<!\p{L})(?:верн[её]мся к (?:задаче|теме|этому|вопросу|проекту)|обсудим|продолжим разговор)(?!\p{L})""")
        private val cancellation = Regex("""\?|(?<!\p{L})(?:не|нет|отмена|отмени|отменяем|вместо|передумал[аи]?|может|если|забудь|или|пока|наверное|потом|завтра|сегодня)(?!\p{L})""")
        private val risky = Regex("""(?iu)https?[:/]|www\.|[\p{C}`#@<>|\\/*{}\[\]_"«»]|(?:\d[\s()+-]*){7}|(?:api.?key|password|token|secret|парол|секрет|токен|код подтверждения|sk-)|[\p{L}\d-]{32,}""")
        private val operations = Regex("""(?iu)отправ|созда[нл]|удал[еёи]|напоминание|опла[тч]|записа[лн]|выпол[н]|отмени|перен[её]с|sent|paid|deleted|booked|scheduled""")
        private val number = Regex("""\d+""")
        private val word = Regex("""[\p{L}\d]+""")
        private fun unsafe(value: String) = risky.containsMatchIn(value)

        fun safeSentence(candidate: String, originals: List<String>, agentResult: Boolean = false): String? {
            val text = candidate.trim()
            val limit = if (agentResult) 640 else 180
            if (text.isEmpty() || text.length > limit || unsafe(text)) return null
            if (!agentResult && text.count { it == '!' || it == '?' || it == '.' } > 2) return null
            val clean = text.lowercase().trimEnd('.', '!', '?')
            for (input in originals) {
                val original = input.trim().lowercase().trimEnd('.', '!', '?')
                if (clean == original || original.length > 8 && clean.contains(original)) return null
                if (!agentResult && original.contains(clean)) return null
            }
            val words = word.findAll(clean).map { it.value }.toList()
            if (agentResult) return text.takeIf { words.isNotEmpty() }
            if (text.length < 5 || words.size < 2 || words.windowed(5).any { phrase -> originals.any { it.contains(phrase.joinToString(" "), true) } }) return null
            return text
        }

        fun fromConversation(candidate: String, input: List<String>): String? {
            val last = input.lastOrNull()?.lowercase() ?: return null
            val text = safeSentence(candidate, input) ?: return null
            if (operations.containsMatchIn(text)) return null
            if (number.findAll(text).any { n -> number.findAll(last).none { it.value == n.value } }) return null
            val tokens = word.findAll(last).map { it.value }.toSet()
            if (tokens.any { it in setOf("не", "нет", "никогда", "без", "not", "no") }) return null
            val roots = tokens.filter { it.length >= 4 }.map { it.take(4) }
            val key = word.findAll(text.lowercase()).map { it.value }.filter { it.length >= 4 }.toList()
            if (key.none { it.take(4) in roots }) return null
            if (key.any { it.take(4) !in roots && it.take(4) !in setOf("обсу", "реше", "верн", "дого", "вопр", "план", "зада") }) return null
            return text
        }
    }
}
