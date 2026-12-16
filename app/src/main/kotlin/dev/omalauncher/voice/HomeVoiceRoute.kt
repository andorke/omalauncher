package dev.omalauncher.voice

internal const val VOICE_MODE_ENABLED = false

internal enum class HomeVoiceEntry { Mic, Shortcut, Widget }

internal enum class HomeVoiceRoute { Dictate, Compose, Edit, Conversation }

internal fun homeVoiceRoute(
    entry: HomeVoiceEntry,
    canTalk: Boolean = false,
    enabled: Boolean = VOICE_MODE_ENABLED,
): HomeVoiceRoute =
    when {
        enabled && (entry != HomeVoiceEntry.Mic || canTalk) -> HomeVoiceRoute.Conversation
        entry == HomeVoiceEntry.Mic -> HomeVoiceRoute.Dictate
        entry == HomeVoiceEntry.Widget -> HomeVoiceRoute.Edit
        else -> HomeVoiceRoute.Compose
    }
