package dev.omalauncher.system.devicecontrol

import android.content.Context
import android.graphics.Bitmap
import dev.omalauncher.apps.AndroidAppCatalog
import dev.omalauncher.linux.Proot
import dev.omalauncher.system.ShizukuHost
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject

class DeviceControlHostImpl(
    @Suppress("UNUSED_PARAMETER") context: Context,
    @Suppress("UNUSED_PARAMETER") proot: Proot,
    @Suppress("UNUSED_PARAMETER") shizuku: ShizukuHost,
    @Suppress("UNUSED_PARAMETER") androidApps: AndroidAppCatalog,
    @Suppress("UNUSED_PARAMETER") scope: CoroutineScope,
    @Suppress("UNUSED_PARAMETER") onMainSessionStart: () -> Unit = {},
    @Suppress("UNUSED_PARAMETER") onMainSessionEnd: () -> Unit = {},
    @Suppress("UNUSED_PARAMETER") onAllVirtualSessionsStoppedByUser: () -> Unit = {},
    @Suppress("UNUSED_PARAMETER") suppressBubbleForDigitalAssistant: () -> Boolean = { false },
) : DeviceControlHost {
    private val emptyFrameFlow: StateFlow<Bitmap?> = MutableStateFlow<Bitmap?>(null).asStateFlow()

    override val available: Boolean = false

    override val state: StateFlow<DeviceSessionUiState> = MutableStateFlow(DeviceSessionUiState()).asStateFlow()

    override val sessionsState: StateFlow<DeviceControlUiState> = MutableStateFlow(DeviceControlUiState()).asStateFlow()

    override suspend fun handleMcp(
        clientPid: String,
        rawJson: String,
        readOnly: Boolean,
    ): String {
        val id: Any =
            runCatching {
                val obj = JSONObject(rawJson)
                if (obj.has("id")) obj.get("id") else JSONObject.NULL
            }.getOrDefault(JSONObject.NULL)
        return JSONObject()
            .put("jsonrpc", "2.0")
            .put("id", id)
            .put(
                "error",
                JSONObject()
                    .put("code", -32000)
                    .put("message", PLAY_UNSUPPORTED_MESSAGE),
            )
            .toString()
    }

    override suspend fun handleMcpClose(clientPid: String) = Unit

    override fun cancelActiveSession() = Unit

    override fun openViewer() = Unit

    override fun openViewer(sessionId: String?) = Unit

    override fun pauseSession(sessionId: String?) = Unit

    override fun resumeSession(sessionId: String?) = Unit

    override fun stopSession(sessionId: String?) = Unit

    override fun focusSession(sessionId: String) = Unit

    override fun showBubble() = Unit

    override fun framesFlow(sessionId: String): StateFlow<Bitmap?> = emptyFrameFlow

    override suspend fun runDiagnostic(): DiagnosticResult =
        DiagnosticResult(
            ok = false,
            status = "play_unsupported",
            detail = PLAY_UNSUPPORTED_MESSAGE,
        )

    private companion object {
        const val PLAY_UNSUPPORTED_MESSAGE = "device control is only available in the foss build"
    }
}
