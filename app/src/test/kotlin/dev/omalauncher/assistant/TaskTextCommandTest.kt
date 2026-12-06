package dev.omalauncher.assistant

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class TaskTextCommandTest {
    @Test
    fun parsesRussianAndEnglishDirectTaskCommandsWithOptionalConstraints() {
        val d1 = TaskTextCommand.parse("дело: найти прямые билеты в Тбилиси | прямые, до 300 евро")
        assertNotNull(d1)
        assertEquals("найти прямые билеты в Тбилиси", d1!!.goal)
        assertEquals(listOf("прямые", "до 300 евро"), d1.constraints)

        val d2 = TaskTextCommand.parse("создай дело подготовить черновик письма по notes.md")
        assertNotNull(d2)
        assertEquals("подготовить черновик письма по notes.md", d2!!.goal)
        assertEquals(emptyList<String>(), d2.constraints)

        val d3 = TaskTextCommand.parse("/task compare pixel and galaxy constraints: camera; battery")
        assertNotNull(d3)
        assertEquals("compare pixel and galaxy", d3!!.goal)
        assertEquals(listOf("camera", "battery"), d3.constraints)

        val d4 = TaskTextCommand.parse("добавь задачу: проверить статус доставки")
        assertNotNull(d4)
        assertEquals("проверить статус доставки", d4!!.goal)

        val d5 = TaskTextCommand.parse("в дела: сравнить тарифы на интернет")
        assertNotNull(d5)
        assertEquals("сравнить тарифы на интернет", d5!!.goal)
    }

    @Test
    fun ignoresRegularChatQuestionsAndEmptyBodies() {
        assertNull(TaskTextCommand.parse("что у меня зависло по делам?"))
        assertNull(TaskTextCommand.parse("расскажи про дело с билетами"))
        assertNull(TaskTextCommand.parse("дело:"))
        assertNull(TaskTextCommand.parse("/task   "))
        assertNull(TaskTextCommand.parse("создай дело\nвторая строка"))
    }
}
