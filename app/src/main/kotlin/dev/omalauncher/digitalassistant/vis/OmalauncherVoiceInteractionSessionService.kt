package dev.omalauncher.digitalassistant.vis

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Bundle
import android.service.voice.VoiceInteractionSession
import android.service.voice.VoiceInteractionSessionService
import dev.omalauncher.R
import dev.omalauncher.system.declares
import dev.omalauncher.voice.AssistantAsr

class OmalauncherVoiceInteractionSessionService : VoiceInteractionSessionService() {
    private var recording = false

    internal fun beginDictation() {
        if (recording || !declares(android.Manifest.permission.FOREGROUND_SERVICE_MICROPHONE)) return
        val channel = "assistant-mic"
        val title = getString(R.string.digital_assistant_title)
        try {
            getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(channel, title, NotificationManager.IMPORTANCE_LOW),
            )
            val notification = Notification.Builder(this, channel).setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(title).setContentText(getString(R.string.prompt_listening))
                .setOngoing(true).setOnlyAlertOnce(true).build()
            startForeground(5863, notification)
            recording = true
        } catch (failure: RuntimeException) {
            android.util.Log.w("AssistantMic", "Cannot start foreground recording", failure)
        }
    }

    internal fun endDictation() {
        if (!recording) return
        recording = false
        stopForeground(STOP_FOREGROUND_REMOVE)
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        AssistantAsr.clear()
    }

    override fun onDestroy() {
        endDictation()
        super.onDestroy()
    }

    override fun onNewSession(args: Bundle?): VoiceInteractionSession =
        OmalauncherVoiceInteractionSession(this)
}
