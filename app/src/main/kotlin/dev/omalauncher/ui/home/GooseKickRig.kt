package dev.omalauncher.ui.home

import androidx.compose.ui.geometry.Offset
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

internal class GooseKickJoint(var x: Float = 0f, var y: Float = 0f, var z: Float = 0f) {
    fun set(x: Float, y: Float, z: Float) {
        this.x = x
        this.y = y
        this.z = z
    }

    fun extend(from: GooseKickJoint, x: Float, y: Float, z: Float, length: Float) {
        val scale = length / sqrt(x * x + y * y + z * z)
        set(from.x + x * scale, from.y + y * scale, from.z + z * scale)
    }
}

internal class GooseKickChain(side: Float) {
    val hip = GooseKickJoint(side * 20f, 74f, 10f)
    val knee = GooseKickJoint()
    val ankle = GooseKickJoint()
    var pitch = 0f
    var yaw = 0f

    fun transform(voxel: Goose3DVoxel, out: GooseKickJoint) {
        if (voxel.y3 <= 100f) {
            val t = ((voxel.y3 - 82f) / 18f).coerceIn(0f, 1f)
            out.set(knee.x + (ankle.x - knee.x) * t, knee.y + (ankle.y - knee.y) * t, knee.z + (ankle.z - knee.z) * t)
            return
        }
        val dx = voxel.x3 - hip.x
        val dy = voxel.y3 - 100f
        val dz = voxel.z3 - 10f
        val y = dy * cos(pitch) - dz * sin(pitch)
        val z = dy * sin(pitch) + dz * cos(pitch)
        out.set(ankle.x + dx * cos(yaw) + z * sin(yaw), ankle.y + y, ankle.z - dx * sin(yaw) + z * cos(yaw))
    }
}

internal class GooseKickRig {
    val left = GooseKickChain(-1f)
    val right = GooseKickChain(1f)
    val scratch = GooseKickJoint()
    var extension = 0f
        private set
    var chamber = 0f
        private set
    var yaw = 0f
        private set
    val lean get() = .60f * chamber
    val facing get() = sin(right.pitch) * cos(right.yaw + yaw)

    fun at(elapsedMs: Float) {
        val ms = gooseKickReferenceMs(elapsedMs)
        val p = gooseChatPhase(ms)
        val spin = ((p - .083f) / .897f).coerceIn(0f, 1f)
        val originalYaw = (1f - (1f - spin).pow(2.53f)) * 2f * PI.toFloat()
        yaw = originalYaw + (2f * PI.toFloat() - originalYaw) * gooseEase(ms, 650f, 1080f)
        chamber = gooseEase(ms, 640f, 970f) * (1f - gooseEase(ms, 1380f, 1545f))
        extension = gooseEase(ms, 1080f, 1192.8f) * (1f - gooseEase(ms, 1340f, 1470f))
        val upperX = .65f + (-.35f - .65f) * extension
        val upperY = -.70f + (-.28f + .70f) * extension
        val upperZ = -.30f + (.895f + .30f) * extension
        val upperLength = sqrt(upperX * upperX + upperY * upperY + upperZ * upperZ)
        val lowerX = .5f + (-.35f - .5f) * extension
        val lowerY = -.35f + (-.28f + .35f) * extension
        val lowerZ = -.79f + (.895f + .79f) * extension
        val lowerLength = sqrt(lowerX * lowerX + lowerY * lowerY + lowerZ * lowerZ)
        right.knee.extend(right.hip,
            (upperX * cos(yaw) - upperZ * sin(yaw)) / upperLength * chamber,
            1f - chamber + upperY / upperLength * chamber,
            (upperX * sin(yaw) + upperZ * cos(yaw)) / upperLength * chamber, 8f)
        right.ankle.extend(right.knee,
            (lowerX * cos(yaw) - lowerZ * sin(yaw)) / lowerLength * chamber,
            1f - chamber + lowerY / lowerLength * chamber,
            (lowerX * sin(yaw) + lowerZ * cos(yaw)) / lowerLength * chamber, 18f)
        right.pitch = (2f - .52f * extension) * chamber
        right.yaw = (2f * PI.toFloat() - yaw) * chamber
        left.knee.extend(left.hip, 0f, 1f - chamber + .95f * chamber, -.31f * chamber, 8f)
        left.ankle.extend(left.knee, 0f, 1f - chamber + .85f * chamber, -.52f * chamber, 18f)
        left.pitch = 2.28f * chamber
        left.yaw = 0f
    }

    fun body(x: Float, y: Float, z: Float, head: Boolean, neck: Boolean = false): GooseKickJoint {
        if (head) {
            scratch.set(x, 74f - 66f * cos(lean) + 5f * sin(lean) + y - 8f,
                10f - 66f * sin(lean) - 5f * cos(lean) + z - 5f)
        } else {
            val weight = ((74f - y) / 43f).coerceIn(0f, 1f) * if (neck) gooseEase(y, -18f, 10f) else 1f
            val a = lean * weight
            val dy = y - 74f
            val dz = z - 10f
            scratch.set(x, 74f + dy * cos(a) - dz * sin(a), 10f + dy * sin(a) + dz * cos(a))
        }
        return scratch
    }
}

internal fun goosePawPressure(ms: Float): Float =
    gooseEase(ms, GOOSE_CHAT_KICK_CONTACT_MS - 24f, GOOSE_CHAT_KICK_CONTACT_MS + 36f) *
        (1f - gooseEase(ms, GOOSE_CHAT_KICK_CONTACT_MS + 36f, GOOSE_KICK_READ_START_MS))

internal fun projectGooseKickPaw(point: ProjectedSphere, ankle: Offset, extension: Float, pressure: Float = 0f) {
    if (extension <= 0f) return
    val depth = point.z + 225f * extension + 8f * pressure
    val ratio = (330f - point.z) / max(52f, 330f - depth)
    val angle = PI.toFloat() * .5f * extension
    val dx = point.x - ankle.x
    val dy = point.y - ankle.y
    point.x = ankle.x + (dx * cos(angle) - dy * sin(angle)) * ratio * (1f - .085f * pressure)
    point.y = ankle.y + (dx * sin(angle) + dy * cos(angle)) * ratio * (1f + .07f * pressure)
    point.r *= ratio * (1f + .05f * pressure)
    point.z = depth
    point.alpha = ((depth + 90f) / 125f).coerceIn(.55f, 1f)
}
