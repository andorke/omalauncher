package dev.omalauncher.ui.home

import androidx.compose.ui.geometry.Offset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.sqrt

class GooseKickRigTest {
    @Test fun shortSegmentsKeepTheirLengths() {
        val rig = GooseKickRig()
        fun distance(a: GooseKickJoint, b: GooseKickJoint): Float {
            val x = a.x - b.x
            val y = a.y - b.y
            val z = a.z - b.z
            return sqrt(x * x + y * y + z * z)
        }
        for (ms in 486..GOOSE_CHAT_RETURN_START_MS.toInt() step 5) {
            rig.at(ms.toFloat())
            for (chain in listOf(rig.left, rig.right)) {
                assertEquals(8f, distance(chain.hip, chain.knee), .0001f)
                assertEquals(18f, distance(chain.knee, chain.ankle), .0001f)
            }
        }
    }

    @Test fun onlyTheFootGetsNearPerspective() {
        val point = ProjectedSphere(x = 100f, y = 130f, z = 25f, r = 5f)
        projectGooseKickPaw(point, Offset(90f, 120f), 0f)
        assertEquals(100f, point.x, 0f)
        assertEquals(130f, point.y, 0f)
        assertEquals(5f, point.r, 0f)
        projectGooseKickPaw(point, Offset(90f, 120f), 1f)
        assertTrue(point.r > 15f)
        assertEquals(250f, point.z, 0f)
        assertTrue(point.x.isFinite() && point.y.isFinite())
        val anchor = ProjectedSphere(x = 90f, y = 120f, z = 270f, r = 5f)
        projectGooseKickPaw(anchor, Offset(90f, 120f), 1f)
        assertEquals(90f, anchor.x, 0f)
        assertEquals(120f, anchor.y, 0f)
        assertTrue(anchor.r.isFinite() && anchor.r > 0f)
    }

    @Test fun strikeExtendsOnceAndRetracts() {
        val rig = GooseKickRig()
        for (ms in listOf(0f, 970f, 1080f, GOOSE_KICK_RETRACT_END_MS, GOOSE_CHAT_RETURN_START_MS)) {
            rig.at(ms)
            assertEquals(0f, rig.extension, 0f)
        }
        for (ms in listOf(GOOSE_CHAT_KICK_CONTACT_MS, GOOSE_KICK_READ_START_MS, GOOSE_KICK_READ_END_MS)) {
            rig.at(ms)
            assertEquals(1f, rig.extension, 0f)
        }
        var previous = 0f
        var retracting = false
        for (ms in 1080..GOOSE_CHAT_RETURN_START_MS.toInt()) {
            rig.at(ms.toFloat())
            if (rig.extension < previous) retracting = true
            if (retracting) assertTrue(rig.extension <= previous)
            previous = rig.extension
        }
    }

    @Test fun tattooRemainsInOnePoseForTheWholeReadingWindow() {
        val rig = GooseKickRig()
        rig.at(GOOSE_KICK_READ_START_MS)
        val x = rig.right.ankle.x
        val y = rig.right.ankle.y
        val z = rig.right.ankle.z
        val yaw = rig.yaw
        val pitch = rig.right.pitch
        for (ms in GOOSE_KICK_READ_START_MS.toInt()..GOOSE_KICK_READ_END_MS.toInt() step 10) {
            rig.at(ms.toFloat())
            assertEquals(1f, rig.extension, 0f)
            assertEquals(x, rig.right.ankle.x, 0f)
            assertEquals(y, rig.right.ankle.y, 0f)
            assertEquals(z, rig.right.ankle.z, 0f)
            assertEquals(yaw, rig.yaw, 0f)
            assertEquals(pitch, rig.right.pitch, 0f)
        }
    }

    @Test fun thePawCompressesAndReleasesBeforeReading() {
        assertEquals(0f, goosePawPressure(GOOSE_CHAT_KICK_CONTACT_MS - 25f), 0f)
        assertTrue(goosePawPressure(GOOSE_CHAT_KICK_CONTACT_MS) > 0f)
        assertEquals(1f, goosePawPressure(GOOSE_CHAT_KICK_CONTACT_MS + 36f), 0f)
        assertEquals(0f, goosePawPressure(GOOSE_KICK_READ_START_MS), 0f)
    }

    @Test fun shortRigMatchesTheSelectedConceptKeyframes() {
        val rig = GooseKickRig()
        val lines = checkNotNull(javaClass.getResourceAsStream("/goose-kick-v3.csv")).bufferedReader().use { it.readLines() }
        for (line in lines) {
            val row = line.split(',').map(String::toFloat)
            rig.at(row[0])
            val a = rig.right
            val b = rig.left
            val actual = listOf(rig.yaw, rig.chamber, rig.extension, rig.lean,
                a.knee.x, a.knee.y, a.knee.z, a.ankle.x, a.ankle.y, a.ankle.z, a.pitch, a.yaw,
                b.knee.x, b.knee.y, b.knee.z, b.ankle.x, b.ankle.y, b.ankle.z, b.pitch, b.yaw)
            actual.forEachIndexed { index, value -> assertEquals("time=${row[0]}, component=$index", row[index + 1], value, .004f) }
        }
    }
}
