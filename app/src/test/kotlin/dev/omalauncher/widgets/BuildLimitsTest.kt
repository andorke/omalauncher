package dev.omalauncher.widgets

import dev.omalauncher.widgets.lang.Compiler
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class BuildLimitsTest {
    private val play = BuildLimits(readsTexts = false, readsCallLog = false)
    private val github = BuildLimits(readsTexts = true, readsCallLog = true)

    private fun example(name: String) = Compiler.compile(File("src/main/assets/widgets/examples/$name.owl").readText())

    @Test fun playWarnsAboutTextsAndTheCallLog() {
        assertEquals(listOf(BuildLimits.NO_TEXTS), play.warnings(example("messages")))
        assertEquals(listOf(BuildLimits.NO_CALL_LOG), play.warnings(example("phone")))
        assertEquals(emptyList<String>(), play.warnings(example("calendar")))
    }

    @Test fun githubWarnsAboutNothing() {
        assertEquals(emptyList<String>(), github.warnings(example("messages")))
        assertEquals(emptyList<String>(), github.warnings(example("phone")))
        assertEquals("", github.guide)
    }

    @Test fun playGuideSaysWhatItCantRead() {
        val guide = WidgetEngine.agentGuide(play)
        assertTrue(guide.contains("не может читать SMS и журнал звонков"))
        assertTrue(guide.contains(BuildLimits.NO_TEXTS))
        assertTrue(guide.contains(BuildLimits.NO_CALL_LOG))
        assertTrue(guide.endsWith("вместо этого.\n"))
    }

    @Test fun githubGuideIsUnchanged() {
        assertEquals(WidgetEngine.agentGuide(github), WidgetEngine.agentGuide(BuildLimits(readsTexts = true, readsCallLog = true)))
        assertFalse(WidgetEngine.agentGuide(github).contains("Google Play"))
    }

    @Test fun guideIsRussianAndReferencesUserPromptAndAgy() {
        val guide = WidgetEngine.agentGuide(BuildLimits(readsTexts = true, readsCallLog = true, allFiles = true))
        assertTrue(guide.contains("Отвечай пользователю на русском"))
        assertTrue(guide.contains(WidgetEngine.GUEST_USER_PROMPT))
        assertTrue(guide.contains("/sdcard"))
        assertFalse(guide.contains("Google Play"))
        assertTrue(WidgetEngine.AGENT_GLOBAL_FILES.contains(".gemini/config/rules/omalauncher.md"))
    }

    @Test fun userPromptIgnoresBlankTemplateAndReturnsUserRules() {
        val home = Files.createTempDirectory("oma-home").toFile()
        try {
            val file =
                File(home, WidgetEngine.GUEST_USER_PROMPT).apply {
                    parentFile?.mkdirs()
                    writeText("# Мои правила для агентов\n\n<!-- добавь свои правила ниже -->\n")
                }
            assertEquals(null, WidgetEngine.userPromptText(home))
            file.appendText("Пиши коротко и без воды.\n")
            assertEquals("Пиши коротко и без воды.", WidgetEngine.userPromptText(home))
        } finally {
            home.deleteRecursively()
        }
    }
}
