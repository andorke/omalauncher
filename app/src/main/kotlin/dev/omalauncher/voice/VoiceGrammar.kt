package dev.omalauncher.voice

internal fun voiceGuardSupported(bin: String) = bin in VOICE_LINKS && bin != "pi"

internal fun guardedLabel(label: String, guarded: Boolean) = if (guarded) "🔒 $label" else label

internal class EdgeTranscript(private val collect: Boolean) {
    @Volatile var committed = ""
        private set
    @Volatile var done = false
        private set
    @Volatile var preview = ""
        private set
    private var last = Long.MIN_VALUE

    @Synchronized
    fun accept(id: Long, text: String, final: Boolean): String? {
        if (done || id <= last || (!final && text.isBlank())) return null
        val current = listOf(committed, text.trim()).filter { it.isNotBlank() }.joinToString(" ")
        preview = current
        if (final) {
            last = id
            committed = current
            done = !collect && current.any(Char::isLetterOrDigit)
        }
        return current
    }
}

internal fun matchesChallenge(expected: String, heard: String): Boolean {
    val ru = listOf("ноль", "один", "два", "три", "четыре", "пять", "шесть", "семь", "восемь", "девять")
    val en = listOf("zero", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine")
    val digits = heard.lowercase().trim().split(Regex("[\\s.,!?-]+")).filter(String::isNotEmpty).joinToString("") {
        when {
            it.all(Char::isDigit) -> it
            it in ru -> ru.indexOf(it).toString()
            it in en -> en.indexOf(it).toString()
            else -> "?"
        }
    }
    return digits.length == 4 && digits == expected.replace(" ", "")
}

internal class WakeTranscript(private val word: String) {
    private var transcript = EdgeTranscript(true)
    @Volatile private var confirmed = false
    @Volatile var activated = false
        private set
    @Volatile var done = false
        private set
    @Volatile var preview = ""
        private set
    @Volatile private var committed: String? = null
    val command get() = committed?.takeIf { it == preview }
    val verified get() = confirmed && !done && committed.orEmpty() == preview

    @Synchronized
    fun continueAfterWake(): Boolean {
        if (!confirmed || done || committed != null) return false
        transcript = EdgeTranscript(true)
        return true
    }

    @Synchronized
    fun accept(id: Long, text: String, final: Boolean): String? {
        if (done || transcript.accept(id, text, final) == null) return null
        val content = text.trim()
        val standalone = WakeTemplates.sameWord(content.trimEnd('.', '!', '?', ','), word)
        val candidate = when {
            standalone && committed == null -> null
            confirmed -> content.takeIf { it.any(Char::isLetterOrDigit) }
            else -> WakeTemplates.command(content, word)
        }
        if (standalone || candidate != null) activated = true
        preview = listOfNotNull(committed, candidate).joinToString(" ")
        if (final) {
            if (!confirmed && !standalone && candidate == null) done = true
            confirmed = confirmed || standalone || candidate != null
            committed = preview.takeIf { it.isNotBlank() }
        }
        return preview.takeIf { it.isNotEmpty() }
    }
}

internal sealed interface QuickAction {
    data class Volume(val amount: Int, val relative: Boolean) : QuickAction {
        fun target(current: Int) = if (relative) (current + amount).coerceIn(0, 100) else amount
    }

    data class Open(val label: String) : QuickAction

    data object Invalid : QuickAction

    enum class Control(vararg val args: String) : QuickAction {
        Anc("airpods", "anc"),
        Pause("media", "pause"),
        Play("media", "play"),
        Next("media", "next"),
        Previous("media", "previous"),
        Torch("modes", "torch", "on"),
        Dark("modes", "torch", "off"),
        Dnd("modes", "dnd", "on"),
        Ring("modes", "dnd", "off"),
        Alarm("alarm"),
        Proxy("proxy", "status"),
    }
}

internal object VoiceGrammar {
    private val lexicon = linkedMapOf<String, QuickAction>()

    private val spaces = Regex("\\s+")
    private val grammar by lazy { lexicon.keys.joinToString("\n") }
    private val actions by lazy { lexicon.values.toList() }

    private fun add(phrase: String, action: QuickAction) {
        check(lexicon.put(phrase, action) == null)
    }

    init {
        run {
            add("шумодав", QuickAction.Control.Anc)
            add("включи шумодав", QuickAction.Control.Anc)
            add("пауза", QuickAction.Control.Pause)
            add("продолжи музыку", QuickAction.Control.Play)
            add("следующий трек", QuickAction.Control.Next)
            add("предыдущий трек", QuickAction.Control.Previous)
            add("включи фонарик", QuickAction.Control.Torch)
            add("выключи фонарик", QuickAction.Control.Dark)
            add("включи не беспокоить", QuickAction.Control.Dnd)
            add("выключи не беспокоить", QuickAction.Control.Ring)
            add("когда будильник", QuickAction.Control.Alarm)
            add("статус прокси", QuickAction.Control.Proxy)
        }
        val small = "ноль один два три четыре пять шесть семь восемь девять десять одиннадцать двенадцать тринадцать четырнадцать пятнадцать шестнадцать семнадцать восемнадцать девятнадцать".split(' ')
        val tens = "двадцать тридцать сорок пятьдесят шестьдесят семьдесят восемьдесят девяносто".split(' ')
        for (i in 0..100) {
            val words = when (i) {
                100 -> "сто"
                in 0..19 -> small[i]
                else -> tens[i / 10 - 2] + if (i % 10 == 0) "" else " " + small[i % 10]
            }
            for (number in listOf(words, i.toString())) {
                add("тише на $number", QuickAction.Volume(-i, true))
                add("громче на $number", QuickAction.Volume(i, true))
                add("громкость $number", QuickAction.Volume(i, false))
            }
        }
    }

    fun parse(text: String, native: Boolean = false): QuickAction? {
        val phrase = text.trim().lowercase().trimEnd('.', '!', '?').replace(spaces, " ")
        if (phrase.startsWith("открой ")) {
            val name = phrase.removePrefix("открой ")
            return if (name.length in 1..64 && name.all { it.isLetterOrDigit() || it in " -+" } && " и " !in name) QuickAction.Open(name) else null
        }
        val normalized = phrase.removeSuffix("%").removeSuffix(" процентов").removeSuffix(" процента").removeSuffix(" процент").trimEnd()
        if (normalized.length > 100) return null
        val action = if (native) actions.getOrNull(EdgeNative.command(grammar, normalized)) else lexicon[normalized]
        if (action == null && normalized.matches(Regex("(громкость|тише на|громче на) (-?\\d+|сто .+)"))) return QuickAction.Invalid
        return action?.takeIf { normalized == phrase || it is QuickAction.Volume }
    }
}
