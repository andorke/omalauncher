package dev.omalauncher.digitalassistant.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.FileProvider
import androidx.lifecycle.lifecycleScope
import dev.omalauncher.App
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.voice.AgentTab
import dev.omalauncher.voice.AttachmentErrorKind
import dev.omalauncher.voice.voiceUnlocked
import java.io.File
import java.util.UUID
import kotlinx.coroutines.launch

internal enum class AssistantAttachmentSource(val label: Int) {
    Gallery(R.string.deck_attach_gallery), Camera(R.string.deck_attach_camera), Files(R.string.deck_attach_files)
}

internal class AssistantPickActivity : ComponentActivity() {
    private val requestId get() = intent.getStringExtra("request")
    private val tab get() = (application as App).runtime.agentHub.activeTab?.takeIf {
        requestId != null && it.assistantPick == requestId
    }
    private var capture: File? = null
    private val files = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { receive(it) }
    private val gallery = registerForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(10)) { receive(it) }
    private val camera = registerForActivityResult(ActivityResultContracts.TakePicture()) { saved ->
        if (saved) receive(emptyList(), capture) else finish()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        capture = savedInstanceState?.getString("capture")?.let(::File)
        val store = tab?.assistantStore
        if (store == null || store.discarded || !voiceUnlocked()) {
            finish()
            return
        }
        if (savedInstanceState != null) return
        runCatching {
            when (AssistantAttachmentSource.valueOf(requireNotNull(intent.getStringExtra("source")))) {
                AssistantAttachmentSource.Gallery -> gallery.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                AssistantAttachmentSource.Camera -> {
                    val file = store.createCameraCaptureFile()
                    capture = file
                    camera.launch(FileProvider.getUriForFile(this, "$packageName.files", file))
                }
                AssistantAttachmentSource.Files -> files.launch(arrayOf("*/*"))
            }
        }.onFailure {
            store.lastError = AttachmentErrorKind.Failed
            finish()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("capture", capture?.path)
        super.onSaveInstanceState(outState)
    }

    private fun receive(uris: List<Uri>, photo: File? = null) {
        val target = tab
        val store = target?.assistantStore
        if (store == null || store.discarded || !voiceUnlocked()) {
            finish()
            return
        }
        lifecycleScope.launch {
            try {
                if (photo != null) store.importCameraFile(photo)
                for (uri in uris) {
                    if (!voiceUnlocked() || tab !== target || store.discarded) break
                    store.importUri(uri)
                }
            } finally {
                finish()
            }
        }
    }

    override fun onDestroy() {
        if (isFinishing) {
            capture?.delete()
            tab?.assistantPick = null
        }
        super.onDestroy()
    }

    companion object {
        fun open(context: Context, runtime: Runtime, tab: AgentTab, source: AssistantAttachmentSource): Boolean {
            if (!context.voiceUnlocked() || runtime.agentHub.activeTab !== tab) return false
            val store = runtime.assistantAttachments(tab)
            val id = UUID.randomUUID().toString()
            tab.assistantPick = id
            return runCatching {
                context.startActivity(Intent(context, AssistantPickActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    .putExtra("request", id)
                    .putExtra("source", source.name))
            }.onFailure {
                tab.assistantPick = null
                store.lastError = AttachmentErrorKind.Failed
            }.isSuccess
        }
    }
}
