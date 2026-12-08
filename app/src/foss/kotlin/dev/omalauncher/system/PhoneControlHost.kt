package dev.omalauncher.system

import android.content.Context
import android.content.Intent
import android.provider.Settings
import dev.omalauncher.linux.PhoneBridge
import dev.omalauncher.widgets.lang.Lst
import dev.omalauncher.widgets.lang.Obj
import dev.omalauncher.widgets.lang.Str
import dev.omalauncher.widgets.lang.bool

class PhoneControlHost(
    private val context: Context,
) {
    val available: Boolean = true

    fun enabled(): Boolean = PhoneControlService.current.get() != null

    fun expandNotifications(): Boolean = PhoneControlService.current.get()?.performKey("notifications") == true

    fun openSettings() {
        runCatching {
            context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    internal suspend fun handle(args: List<String>): PhoneBridge.Answer {
        val action =
            PhoneControlContract.parse(args)
                ?: return PhoneBridge.Answer.Usage("ui <tree|tap <x> <y>|click <text>|text <value>|swipe <x1> <y1> <x2> <y2> [ms]|key <back|home|recents|notifications|quick_settings>|wait <text> [ms]>")
        if (PhoneControlService.hasActiveSessionLock() && action != UiAction.Tree) {
            return PhoneBridge.Answer.Error("busy: active device control session")
        }
        val service =
            PhoneControlService.current.get()
                ?: return PhoneBridge.Answer.Denied("accessibility service isn't enabled; turn it on in Settings > Permissions > UI control")
        return when (action) {
            UiAction.Tree -> {
                val (pkg, capped) = service.captureTree()
                val (nodes, truncated) = capped
                PhoneBridge.Answer.Ok(
                    Obj(
                        mapOf(
                            "package" to Str(pkg),
                            "nodes" to Lst(nodes.map(UiNodeSnapshot::toValue)),
                            "truncated" to bool(truncated),
                        ),
                    ),
                )
            }
            is UiAction.Tap ->
                if (service.performTap(action.x, action.y)) PhoneBridge.Answer.Ok(Obj(mapOf("ok" to bool(true))))
                else PhoneBridge.Answer.Error("ui tap failed")
            is UiAction.Click ->
                if (service.performClickByQuery(action.query)) PhoneBridge.Answer.Ok(Obj(mapOf("clicked" to Str(action.query))))
                else PhoneBridge.Answer.Error("ui click: '${action.query}' not found")
            is UiAction.Text ->
                if (service.performSetText(action.value)) PhoneBridge.Answer.Ok(Obj(mapOf("ok" to bool(true))))
                else PhoneBridge.Answer.Error("ui text: no editable field")
            is UiAction.Swipe ->
                if (service.performSwipe(action.x1, action.y1, action.x2, action.y2, action.durationMs)) PhoneBridge.Answer.Ok(Obj(mapOf("ok" to bool(true))))
                else PhoneBridge.Answer.Error("ui swipe failed")
            is UiAction.Key ->
                if (service.performKey(action.name)) PhoneBridge.Answer.Ok(Obj(mapOf("key" to Str(action.name))))
                else PhoneBridge.Answer.Error("ui key failed")
            is UiAction.Wait ->
                if (service.performWait(action.query, action.timeoutMs)) PhoneBridge.Answer.Ok(Obj(mapOf("found" to Str(action.query))))
                else PhoneBridge.Answer.Error("ui wait: '${action.query}' timed out")
        }
    }
}
