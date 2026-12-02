package dev.omalauncher.widgets

import android.Manifest
import android.content.Context
import dev.omalauncher.system.declares
import dev.omalauncher.widgets.lang.Global
import dev.omalauncher.widgets.lang.Program

internal class BuildLimits(
    val readsTexts: Boolean,
    val readsCallLog: Boolean,
    val allFiles: Boolean = false,
) {
    fun warnings(program: Program): List<String> {
        val kinds = program.globals.filterIsInstance<Global.Source>().map { it.kind }.toSet()
        return buildList {
            if (!readsTexts && "android.sms" in kinds) add(NO_TEXTS)
            if (!readsCallLog && "android.calls" in kinds) add(NO_CALL_LOG)
        }
    }

    val guide: String
        get() =
            buildString {
                if (allFiles) {
                    append(
                        "\n## Полный доступ к /sdcard (эта сборка)\n\n" +
                            "В этой сборке объявлен доступ ко всем файлам Android (MANAGE_EXTERNAL_STORAGE). Когда он включён в " +
                            "Настройки › Разрешения › Доступ ко всем файлам (или через adb appops), /sdcard напрямую открывает " +
                            "память телефона (/storage/emulated/0) на чтение и запись, снимая ограничение выше. Перед удалением или " +
                            "перезаписью личных файлов в /sdcard всегда спрашивай пользователя.\n",
                    )
                }
                if (!readsTexts || !readsCallLog) {
                    val cant =
                        listOfNotNull(
                            if (readsTexts) null else "SMS",
                            if (readsCallLog) null else "журнал звонков",
                        ).joinToString(" и ")
                    append(
                        "\n## Что этот лаунчер не может читать\n\n" +
                            "Это сборка из Google Play, которая не может читать $cant: правила Play разрешают это только " +
                            "системным приложениям сообщений и звонков.\n" +
                            (if (readsTexts) "" else "- $NO_TEXTS\n") +
                            (if (readsCallLog) "" else "- $NO_CALL_LOG\n") +
                            "\nЕсли пользователь просит приложение для SMS, виджет сообщений/кодов входа или историю звонков, " +
                            "сразу скажи, что эта сборка не может их читать, и предложи рабочий вариант вместо этого.\n",
                    )
                }
            }

    companion object {
        const val NO_TEXTS =
            "android.sms в этой сборке (Google Play) не читает сообщения: `available` равно false, списки пусты, " +
                "а sms(\"send\", …) только открывает приложение сообщений с подставленным текстом. Не делай виджет или " +
                "приложение для чтения SMS; кнопка открытия системного приложения сообщений работает."

        const val NO_CALL_LOG =
            "android.calls в этой сборке (Google Play) не читает журнал звонков: `log` равно false, а `calls` содержит " +
                "только звонки из уведомлений после calls(\"request\"). Контакты, звонок и номеронабиратель работают; " +
                "история прошлых звонков — нет."

        fun of(context: Context) =
            BuildLimits(
                readsTexts = context.declares(Manifest.permission.READ_SMS),
                readsCallLog = context.declares(Manifest.permission.READ_CALL_LOG),
                allFiles = context.declares(Manifest.permission.MANAGE_EXTERNAL_STORAGE),
            )
    }
}
