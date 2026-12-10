package dev.omalauncher.ui.home

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color

internal const val GOOSE_CLAY_TO3D_LED_ARRIVE_MS = 460f
internal const val GOOSE_CLAY_TO3D_LED_FLIGHT_MS = 540f
internal const val GOOSE_CLAY_TO3D_V1_START_MS = 380f
internal const val GOOSE_CLAY_TO3D_V1_DURATION_MS = 4_617f
internal const val GOOSE_CLAY_TO3D_V1_END_MS = GOOSE_CLAY_TO3D_V1_START_MS + GOOSE_CLAY_TO3D_V1_DURATION_MS
internal const val GOOSE_CLAY_TO3D_HAPTIC_MS = 2_813f
internal const val GOOSE_CLAY_TO3D_V2_START_MS = 4_550f
internal const val GOOSE_CLAY_TO3D_V2_DURATION_MS = 3_300f
internal const val GOOSE_CLAY_TO3D_TOTAL_MS = GOOSE_CLAY_TO3D_V2_START_MS + GOOSE_CLAY_TO3D_V2_DURATION_MS

internal const val GOOSE_CLAY_TO2D_V3_DURATION_SEC = 3.15f
internal const val GOOSE_CLAY_TO2D_V4_START_SEC = 2.35f
internal const val GOOSE_CLAY_TO2D_V4_DURATION_SEC = 5.0f
internal const val GOOSE_CLAY_TO2D_V4_END_SEC = GOOSE_CLAY_TO2D_V4_START_SEC + GOOSE_CLAY_TO2D_V4_DURATION_SEC
internal const val GOOSE_CLAY_TO2D_SNAP_SEC = 5.433f
internal const val GOOSE_CLAY_TO2D_DUST_SEC = 5.76f
internal const val GOOSE_CLAY_TO2D_DURATION_SEC = 7.90f

internal enum class GooseClayClipKind {
    Idle,
    Work,
    Voice,
    OneShot,
    Portal,
    Center,
}

internal enum class GooseClayClipId {
    S00_IDLE,
    R01_CODE,
    R02_SEARCH,
    R03_THINK,
    R04_VOICE,
    R05_DONE,
    R06_ERROR,
    R07_SLEEP,
    V2_IN,
    V3_OUT,
    V1_TO3D,
    V4_TO2D,
}

@Immutable
internal data class GooseClayClipSpec(
    val id: GooseClayClipId,
    val assetPath: String,
    val cols: Int,
    val cellSize: Int,
    val frames: Int,
    val fps: Float,
    val introEnd: Int,
    val loopStart: Int,
    val loopEnd: Int,
    val outroStart: Int,
    val staticFrame: Int,
    val videoDurationMs: Int,
    val videoLoopStartMs: Int,
    val videoLoopWrapMs: Int,
    val videoOutroStartMs: Int,
    val videoStaticMs: Int,
    val kind: GooseClayClipKind,
    val pingPong: Boolean,
    val rimColor: Color,
) {
    val isTransient: Boolean
        get() = kind == GooseClayClipKind.Center

    val isPinned: Boolean
        get() = id == GooseClayClipId.S00_IDLE

    fun clampFrame(frame: Int): Int = frame.coerceIn(0, frames - 1)
}

internal object GooseClayCatalog {
    private val specs: Map<GooseClayClipId, GooseClayClipSpec> = mapOf(
        GooseClayClipId.S00_IDLE to GooseClayClipSpec(
            id = GooseClayClipId.S00_IDLE,
            assetPath = "goose/s00.mp4",
            cols = 8,
            cellSize = 384,
            frames = 48,
            fps = 12f,
            introEnd = 0,
            loopStart = 0,
            loopEnd = 47,
            outroStart = 47,
            staticFrame = 0,
            videoDurationMs = 4_017,
            videoLoopStartMs = 0,
            videoLoopWrapMs = 4_000,
            videoOutroStartMs = 4_000,
            videoStaticMs = 0,
            kind = GooseClayClipKind.Idle,
            pingPong = false,
            rimColor = Color(0xFF78C8C0),
        ),
        GooseClayClipId.R01_CODE to GooseClayClipSpec(
            id = GooseClayClipId.R01_CODE,
            assetPath = "goose/r01.mp4",
            cols = 8,
            cellSize = 384,
            frames = 48,
            fps = 12f,
            introEnd = 11,
            loopStart = 12,
            loopEnd = 29,
            outroStart = 30,
            staticFrame = 18,
            videoDurationMs = 5_350,
            videoLoopStartMs = 1_000,
            videoLoopWrapMs = 3_800,
            videoOutroStartMs = 3_833,
            videoStaticMs = 1_500,
            kind = GooseClayClipKind.Work,
            pingPong = true,
            rimColor = Color(0xFF38BDF8),
        ),
        GooseClayClipId.R02_SEARCH to GooseClayClipSpec(
            id = GooseClayClipId.R02_SEARCH,
            assetPath = "goose/r02.mp4",
            cols = 8,
            cellSize = 384,
            frames = 48,
            fps = 12f,
            introEnd = 11,
            loopStart = 12,
            loopEnd = 35,
            outroStart = 36,
            staticFrame = 18,
            videoDurationMs = 5_850,
            videoLoopStartMs = 1_000,
            videoLoopWrapMs = 4_800,
            videoOutroStartMs = 4_833,
            videoStaticMs = 1_500,
            kind = GooseClayClipKind.Work,
            pingPong = true,
            rimColor = Color(0xFF60A5FA),
        ),
        GooseClayClipId.R03_THINK to GooseClayClipSpec(
            id = GooseClayClipId.R03_THINK,
            assetPath = "goose/r03.mp4",
            cols = 8,
            cellSize = 384,
            frames = 48,
            fps = 12f,
            introEnd = 14,
            loopStart = 15,
            loopEnd = 34,
            outroStart = 35,
            staticFrame = 22,
            videoDurationMs = 5_517,
            videoLoopStartMs = 1_250,
            videoLoopWrapMs = 4_380,
            videoOutroStartMs = 4_417,
            videoStaticMs = 1_833,
            kind = GooseClayClipKind.Work,
            pingPong = true,
            rimColor = Color(0xFFFBBF24),
        ),
        GooseClayClipId.R04_VOICE to GooseClayClipSpec(
            id = GooseClayClipId.R04_VOICE,
            assetPath = "goose/r04.mp4",
            cols = 8,
            cellSize = 384,
            frames = 48,
            fps = 12f,
            introEnd = 14,
            loopStart = 15,
            loopEnd = 30,
            outroStart = 31,
            staticFrame = 20,
            videoDurationMs = 5_183,
            videoLoopStartMs = 1_250,
            videoLoopWrapMs = 3_720,
            videoOutroStartMs = 3_750,
            videoStaticMs = 1_667,
            kind = GooseClayClipKind.Voice,
            pingPong = true,
            rimColor = Color(0xFFA78BFA),
        ),
        GooseClayClipId.R05_DONE to GooseClayClipSpec(
            id = GooseClayClipId.R05_DONE,
            assetPath = "goose/r05.mp4",
            cols = 8,
            cellSize = 384,
            frames = 48,
            fps = 12f,
            introEnd = 14,
            loopStart = 15,
            loopEnd = 35,
            outroStart = 36,
            staticFrame = 20,
            videoDurationMs = 4_017,
            videoLoopStartMs = 1_250,
            videoLoopWrapMs = 3_000,
            videoOutroStartMs = 3_000,
            videoStaticMs = 1_667,
            kind = GooseClayClipKind.OneShot,
            pingPong = false,
            rimColor = Color(0xFF4ADE80),
        ),
        GooseClayClipId.R06_ERROR to GooseClayClipSpec(
            id = GooseClayClipId.R06_ERROR,
            assetPath = "goose/r06.mp4",
            cols = 8,
            cellSize = 384,
            frames = 48,
            fps = 12f,
            introEnd = 11,
            loopStart = 12,
            loopEnd = 34,
            outroStart = 35,
            staticFrame = 20,
            videoDurationMs = 4_017,
            videoLoopStartMs = 1_000,
            videoLoopWrapMs = 2_917,
            videoOutroStartMs = 2_917,
            videoStaticMs = 1_667,
            kind = GooseClayClipKind.OneShot,
            pingPong = false,
            rimColor = Color(0xFFF87171),
        ),
        GooseClayClipId.R07_SLEEP to GooseClayClipSpec(
            id = GooseClayClipId.R07_SLEEP,
            assetPath = "goose/r07.mp4",
            cols = 8,
            cellSize = 384,
            frames = 48,
            fps = 12f,
            introEnd = 14,
            loopStart = 15,
            loopEnd = 33,
            outroStart = 34,
            staticFrame = 24,
            videoDurationMs = 5_433,
            videoLoopStartMs = 1_250,
            videoLoopWrapMs = 4_220,
            videoOutroStartMs = 4_250,
            videoStaticMs = 2_000,
            kind = GooseClayClipKind.Work,
            pingPong = true,
            rimColor = Color(0xFF94A3B8),
        ),
        GooseClayClipId.V2_IN to GooseClayClipSpec(
            id = GooseClayClipId.V2_IN,
            assetPath = "goose/v2.mp4",
            cols = 8,
            cellSize = 384,
            frames = 48,
            fps = 12f,
            introEnd = 0,
            loopStart = 5,
            loopEnd = 47,
            outroStart = 47,
            staticFrame = 47,
            videoDurationMs = 3_600,
            videoLoopStartMs = 0,
            videoLoopWrapMs = 3_583,
            videoOutroStartMs = 3_583,
            videoStaticMs = 3_583,
            kind = GooseClayClipKind.Portal,
            pingPong = false,
            rimColor = Color(0xFF7EB3E6),
        ),
        GooseClayClipId.V3_OUT to GooseClayClipSpec(
            id = GooseClayClipId.V3_OUT,
            assetPath = "goose/v3.mp4",
            cols = 8,
            cellSize = 384,
            frames = 48,
            fps = 12f,
            introEnd = 0,
            loopStart = 0,
            loopEnd = 47,
            outroStart = 47,
            staticFrame = 0,
            videoDurationMs = 4_017,
            videoLoopStartMs = 0,
            videoLoopWrapMs = 4_000,
            videoOutroStartMs = 4_000,
            videoStaticMs = 0,
            kind = GooseClayClipKind.Portal,
            pingPong = false,
            rimColor = Color(0xFF7EB3E6),
        ),
        GooseClayClipId.V1_TO3D to GooseClayClipSpec(
            id = GooseClayClipId.V1_TO3D,
            assetPath = "goose/v1.mp4",
            cols = 10,
            cellSize = 512,
            frames = 60,
            fps = 12f,
            introEnd = 0,
            loopStart = 0,
            loopEnd = 59,
            outroStart = 59,
            staticFrame = 35,
            videoDurationMs = 4_617,
            videoLoopStartMs = 0,
            videoLoopWrapMs = 4_600,
            videoOutroStartMs = 4_600,
            videoStaticMs = 2_433,
            kind = GooseClayClipKind.Center,
            pingPong = false,
            rimColor = Color(0xFFFDE047),
        ),
        GooseClayClipId.V4_TO2D to GooseClayClipSpec(
            id = GooseClayClipId.V4_TO2D,
            assetPath = "goose/v4.mp4",
            cols = 10,
            cellSize = 512,
            frames = 60,
            fps = 12f,
            introEnd = 0,
            loopStart = 0,
            loopEnd = 59,
            outroStart = 59,
            staticFrame = 37,
            videoDurationMs = 5_017,
            videoLoopStartMs = 0,
            videoLoopWrapMs = 5_000,
            videoOutroStartMs = 5_000,
            videoStaticMs = 3_083,
            kind = GooseClayClipKind.Center,
            pingPong = false,
            rimColor = Color(0xFFFDE047),
        ),
    )

    fun spec(id: GooseClayClipId): GooseClayClipSpec = specs.getValue(id)

    fun allSpecs(): Collection<GooseClayClipSpec> = specs.values

    fun clipForWorkScene(scene: Goose3DWorkScene): GooseClayClipId = when (scene) {
        Goose3DWorkScene.Idle -> GooseClayClipId.S00_IDLE
        Goose3DWorkScene.CodeLaptop,
        Goose3DWorkScene.BuildFlask,
        Goose3DWorkScene.WidgetGear,
        Goose3DWorkScene.PlanBoard -> GooseClayClipId.R01_CODE
        Goose3DWorkScene.SearchLens,
        Goose3DWorkScene.WebGlobe,
        Goose3DWorkScene.Calendar -> GooseClayClipId.R02_SEARCH
        Goose3DWorkScene.ThinkOrbit,
        Goose3DWorkScene.AskQuestion,
        Goose3DWorkScene.ChatBubble,
        Goose3DWorkScene.SubtaskMiniGoose -> GooseClayClipId.R03_THINK
        Goose3DWorkScene.VoiceEq -> GooseClayClipId.R04_VOICE
        Goose3DWorkScene.DoneConfetti -> GooseClayClipId.R05_DONE
        Goose3DWorkScene.ErrorSmoke,
        Goose3DWorkScene.DeleteShred -> GooseClayClipId.R06_ERROR
        Goose3DWorkScene.SleepZzz -> GooseClayClipId.R07_SLEEP
    }

    fun clipForEasterEgg(egg: GooseEasterEgg): GooseClayClipId = when (egg) {
        GooseEasterEgg.HackerTerminal -> GooseClayClipId.R01_CODE
        GooseEasterEgg.FaceScanner -> GooseClayClipId.R02_SEARCH
        GooseEasterEgg.MatrixDodge,
        GooseEasterEgg.ZeroGFlip -> GooseClayClipId.R03_THINK
        GooseEasterEgg.RaveMode -> GooseClayClipId.R04_VOICE
        GooseEasterEgg.CrownJuggle,
        GooseEasterEgg.BubblePop,
        GooseEasterEgg.GoldenLegend -> GooseClayClipId.R05_DONE
        GooseEasterEgg.FootKnock -> GooseClayClipId.R06_ERROR
        GooseEasterEgg.GlassSmoosh -> GooseClayClipId.R07_SLEEP
    }

    fun resolveClip(
        state: GooseState,
        activity: MascotActivityKind?,
        activeEgg: GooseEasterEgg?,
        timeSec: Float = 0f,
    ): GooseClayClipId {
        if (activeEgg != null) return clipForEasterEgg(activeEgg)
        return clipForWorkScene(resolveGoose3DWorkScene(state, activity, timeSec))
    }
}

internal enum class Goose3DWorkScene {
    Idle,
    CodeLaptop,
    Calendar,
    SearchLens,
    WebGlobe,
    BuildFlask,
    PlanBoard,
    WidgetGear,
    SubtaskMiniGoose,
    DeleteShred,
    ThinkOrbit,
    VoiceEq,
    ChatBubble,
    AskQuestion,
    DoneConfetti,
    ErrorSmoke,
    SleepZzz,
}

internal fun resolveGoose3DWorkScene(
    state: GooseState,
    activity: MascotActivityKind?,
    timeSec: Float = 0f,
): Goose3DWorkScene {
    if (state == GooseState.Delete) return Goose3DWorkScene.DeleteShred
    if (state == GooseState.Subtask || activity == MascotActivityKind.Subagent) return Goose3DWorkScene.SubtaskMiniGoose
    if (state == GooseState.Off) return Goose3DWorkScene.SleepZzz
    if (state == GooseState.Ready || state == GooseState.Starting) return Goose3DWorkScene.Idle
    if (state == GooseState.Failed || state == GooseState.Cancelled || activity == MascotActivityKind.Failed || activity == MascotActivityKind.Stopped) {
        val burst = if (state == GooseState.Cancelled || activity == MascotActivityKind.Stopped) GooseKingFrames.CANCELLED_BURST_SEC else GooseKingFrames.FAILED_BURST_SEC
        return if (timeSec >= burst) Goose3DWorkScene.Idle else Goose3DWorkScene.ErrorSmoke
    }
    if (state == GooseState.Done || activity == MascotActivityKind.Done) {
        return if (timeSec >= GooseKingFrames.DONE_BURST_SEC) Goose3DWorkScene.Idle else Goose3DWorkScene.DoneConfetti
    }
    if (state == GooseState.Ask || state == GooseState.Question || activity == MascotActivityKind.Approval || activity == MascotActivityKind.Question) {
        return Goose3DWorkScene.AskQuestion
    }
    if (state == GooseState.Listening || state == GooseState.Speaking || activity == MascotActivityKind.Listening || activity == MascotActivityKind.Speaking) {
        return Goose3DWorkScene.VoiceEq
    }
    if (state == GooseState.Thinking || state == GooseState.Retrying || activity == MascotActivityKind.Thinking) {
        return Goose3DWorkScene.ThinkOrbit
    }
    if (state == GooseState.Text) return Goose3DWorkScene.ChatBubble
    when (activity) {
        MascotActivityKind.Calendar -> return Goose3DWorkScene.Calendar
        MascotActivityKind.Widget, MascotActivityKind.Media -> return Goose3DWorkScene.WidgetGear
        MascotActivityKind.Testing -> return Goose3DWorkScene.BuildFlask
        MascotActivityKind.Messages -> return Goose3DWorkScene.ChatBubble
        MascotActivityKind.WebSearch -> return Goose3DWorkScene.WebGlobe
        MascotActivityKind.Planning -> return Goose3DWorkScene.PlanBoard
        MascotActivityKind.Coding, MascotActivityKind.Command, MascotActivityKind.Git, MascotActivityKind.Writing -> {
            return Goose3DWorkScene.CodeLaptop
        }
        MascotActivityKind.ReadingCode, MascotActivityKind.Notes, MascotActivityKind.Phone -> {
            return Goose3DWorkScene.SearchLens
        }
        else -> Unit
    }
    return when (state) {
        GooseState.SearchWeb -> Goose3DWorkScene.WebGlobe
        GooseState.Search, GooseState.Read -> Goose3DWorkScene.SearchLens
        GooseState.Plan -> Goose3DWorkScene.PlanBoard
        GooseState.Tool -> Goose3DWorkScene.WidgetGear
        GooseState.Edit, GooseState.Write, GooseState.Run, GooseState.Working -> Goose3DWorkScene.CodeLaptop
        GooseState.Off,
        GooseState.Starting,
        GooseState.Ready,
        GooseState.Thinking,
        GooseState.Delete,
        GooseState.Subtask,
        GooseState.Ask,
        GooseState.Question,
        GooseState.Text,
        GooseState.Done,
        GooseState.Cancelled,
        GooseState.Retrying,
        GooseState.Failed,
        GooseState.Listening,
        GooseState.Speaking,
        -> Goose3DWorkScene.Idle
    }
}
