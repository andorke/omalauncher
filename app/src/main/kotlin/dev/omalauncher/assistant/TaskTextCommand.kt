package dev.omalauncher.assistant

data class TextTaskDraft(
    val title: String,
    val goal: String,
    val constraints: List<String> = emptyList(),
)

object TaskTextCommand {
    private val PREFIXES =
        listOf(
            Regex("""(?i)^/(?:task|дело|задача)\s+(.+)$"""),
            Regex("""(?i)^(?:дело|задача|task)\s*:\s*(.+)$"""),
            Regex("""(?i)^(?:создай|добавь|запомни|новое|запиши)\s+(?:дело|задачу)\s*:?\s*(.+)$"""),
            Regex("""(?i)^в\s+дела\s*:?\s+(.+)$"""),
            Regex("""(?i)^(?:create|add|new|save)\s+task\s*:?\s+(.+)$"""),
        )

    private val CONSTRAINTS_SPLIT = Regex("""(?i)\s*(?:\||(?:ограничения|constraints)\s*:)\s*""")

    fun parse(input: String): TextTaskDraft? {
        val trimmed = input.trim()
        if (trimmed.isEmpty() || '\n' in trimmed) return null
        var body: String? = null
        for (pattern in PREFIXES) {
            val match = pattern.matchEntire(trimmed)
            if (match != null) {
                body = match.groupValues[1].trim()
                break
            }
        }
        val rawBody = body?.takeIf { it.isNotEmpty() } ?: return null
        val parts = CONSTRAINTS_SPLIT.split(rawBody, limit = 2)
        val goal = parts[0].trim()
        if (goal.isEmpty()) return null
        val constraints =
            parts.getOrNull(1)
                ?.split(',', ';')
                ?.map { it.trim() }
                ?.filter { it.isNotEmpty() }
                .orEmpty()
        return TextTaskDraft(
            title = goal.take(64),
            goal = goal,
            constraints = constraints,
        )
    }
}
