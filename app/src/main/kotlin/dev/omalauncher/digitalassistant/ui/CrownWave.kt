package dev.omalauncher.digitalassistant.ui

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import dev.omalauncher.digitalassistant.state.DockEdge
import dev.omalauncher.digitalassistant.ui.CrownArrival.Companion.ease
import dev.omalauncher.digitalassistant.ui.CrownArrival.Companion.fraction
import dev.omalauncher.digitalassistant.ui.CrownArrival.Companion.settle
import dev.omalauncher.digitalassistant.ui.CrownArrival.Companion.smooth
import kotlin.math.*

internal class CrownWave {
    private var launchPitch = 0f
    private val launch = FloatArray(26)
    private val paintDot = Paint(Paint.ANTI_ALIAS_FLAG)
    private val fog = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }
    private val rimPoints = arrayOfNulls<LedPoints>(6 * 4 * 24)
    private val horizontalFade = FloatArray(7) { bell(it.toFloat(), 3f) }
    private val colors =
        intArrayOf(
            0x55c4ff,
            0x8375ff,
            0xfeb037,
            0xff7573,
            0x30dac8,
            0xf886ca,
            0xa96dff,
            0xffcf49,
            0xffffff,
            0xff376e,
            0x4599ff,
            0xfc8d37,
        )
    private val gradients =
        Array(colors.size) { i ->
            val c = colors[i]
            RadialGradient(
                0f,
                0f,
                1f,
                intArrayOf(
                    c or 0xff000000.toInt(),
                    c or 0xc8000000.toInt(),
                    c or 0x52000000,
                    c or 0x18000000,
                    c,
                ),
                floatArrayOf(0f, .19f, .44f, .67f, 1f),
                Shader.TileMode.CLAMP,
            )
        }
    private val cols = intArrayOf(-2, -2, -2, -1, -1, 0, 0, 0, 1, 1, 2, 2, 2)
    private val rows = intArrayOf(0, 1, 2, 0, 1, 0, 1, 2, 0, 1, 0, 1, 2)
    private var owner: CrownArrival? = null
    private var width = 0f
    private val point = FloatArray(2)
    private val dust = FloatArray(2)

    private fun mix(a: Float, b: Float, q: Float) = a + (b - a) * q

    private fun bell(t: Float, w: Float) = exp(-t * t / (w * w))

    private fun rimDot(x: Float, y: Float, r: Float, tint: Int, alpha: Float) {
        if (alpha < .009f) return
        val opacity = (sqrt(alpha) * 24f).roundToInt().coerceIn(1, 24)
        val size = ((r - .8f) / .31f).roundToInt().coerceIn(0, 3)
        val index = (tint * 4 + size) * 24 + opacity - 1
        val points = rimPoints[index] ?: LedPoints(12).also { rimPoints[index] = it }
        points.add(x, y)
    }

    private fun drawRim(c: Canvas) {
        for (i in rimPoints.indices) {
            val points = rimPoints[i] ?: continue
            val opacity = (i % 24 + 1) / 24f
            val color = colors[i / 96] or ((opacity * opacity * 255f).roundToInt() shl 24)
            points.draw(c, rimPaint, Color(color), 1.6f + .62f * (i / 24 % 4))
            points.clear()
        }
    }

    private fun dot(c: Canvas, x: Float, y: Float, r: Float, k: Int, p: Float) {
        if (p < .009f || r <= 0f) return
        paintDot.color = colors[k]
        paintDot.alpha = (p * 255).roundToInt().coerceIn(0, 255)
        c.drawCircle(x, y, r, paintDot)
    }

    private fun bloom(c: Canvas, x: Float, y: Float, w: Float, h: Float, k: Int, p: Float) {
        if (p < .003f || w <= 0f || h <= 0f) return
        fog.shader = gradients[k]
        fog.alpha = (p * 255).roundToInt().coerceIn(0, 255)
        c.save()
        c.translate(x, y)
        c.scale(w, h)
        c.drawRect(-1f, -1f, 1f, 1f, fog)
        c.restore()
    }

    private fun cubic(q: Float, a: Float, b: Float, c: Float, d: Float): Float {
        val p = 1f - q
        return p * p * p * a + 3f * p * q * (p * b + q * c) + q * q * q * d
    }

    private fun glide(q: Float) = q * (2f - q)

    private fun material(c: Canvas, x: Float, y: Float, r: Float, p: Float) {
        if (p < .001f || r <= 0f) return
        paintDot.color = android.graphics.Color.BLACK
        paintDot.alpha = (p * 255).roundToInt().coerceIn(0, 255)
        c.drawCircle(x, y, r, paintDot)
    }

    private fun edges(c: Canvas, t: Float, top: Float, y: Float, hand: Int, k: Int, peak: Float) {
        val left = hand < 0
        val dir = if (left) 1f else -1f
        val wall = if (left) 0f else width
        val near = if (left) 0 else 5
        val far = if (left) 1 else 3
        val head = (t - .487f) / .585f
        val offset = if (left) .82f else 3.64f
        val taper = 1f - ease(t, 1.15f, 1.66f)
        if (head < -.12f || taper < .01f) return
        val size = (y - 19f).coerceAtLeast(36f)
        val count = ceil(size / 4.55f).toInt().coerceIn(1, 180)
        for (i in 0..count) {
            val u = i / count.toFloat()
            val lag = head - u
            if (lag < -.104f) break
            val v =
                .56f +
                    .26f * sin(u * 13f - 5f * t + offset) +
                    .18f * cos(u * 21f + 3.3f * t + offset)
            val crest = bell(lag - .08f, .184f)
            val s =
                peak *
                    taper *
                    ease(lag, -.12f, .09f) *
                    (.18f + .53f * ease(u, -.19f, .60f) + .29f * v) *
                    (1f - .74f * ease(lag, .2f, .99f)) *
                    (.4f + .32f * v + .37f * crest) *
                    ease(u, -.07f, .115f)
            if (s < .01f) continue
            val radius = (14f + v * 22f + 12f * crest) * (1f - .21f * ease(u, .83f, 1f))
            val ay = y - size * u
            val tint = if (u < .36f) k else if (u < .67f) near else far
            if (i % 3 == 0) {
                bloom(c, wall + dir * 6f, ay, radius * 2.7f, 129f, tint, .127f * s)
                bloom(c, wall, ay, radius * 1.52f, 71f, if (u < .62f) near else far, .196f * s)
                bloom(c, wall + dir * 1.8f, ay, 11f, 37f, tint, .36f * s)
            }
            for (j in 0..10) {
                val z = j * 4.55f + 2.2f
                val power = .77f * s * bell(z, radius * .79f)
                if (power < .009f) break
                val pulse = .82f + .18f * cos(10f * u - 9f * t + j * .22f)
                val r = (1.61f - .078f * j) * (.95f + .12f * v)
                rimDot(wall + dir * z, ay, r, tint, power * pulse)
            }
        }
        val span = if (left) top else width - top
        for (i in 0..44) {
            val q = i / 44f
            val x = wall + dir * q * span
            val progress = 1.04f + .345f * q
            val power =
                peak *
                    taper *
                    ease(t, progress - .097f, progress + .025f) *
                    (1f - ease(q, .42f, 1.09f)) *
                    (1f - ease(t - progress, .04f, .46f))
            if (power < .005f) continue
            val p = (.72f + .28f * cos(q * 9f + 6f * t + offset)) * power
            val ay = 4f + 14f * (1f - ease(q, 0f, .19f))
            if (i % 2 == 0) {
                bloom(c, x, ay, 56f, 52f, far, .22f * p)
                bloom(c, x, ay, 34f, 19f, near, .29f * p)
            }
            for (j in horizontalFade.indices) rimDot(x, ay + j * 4.41f, 1.42f, far, p * .71f * horizontalFade[j])
        }
    }

    private fun island(
        c: Canvas,
        visible: VisibleCrown,
        d: Float,
        x: Float,
        y: Float,
        rotation: Float,
        halfX: Float,
        halfY: Float,
        split: Float,
        alpha: Float,
    ) {
        if (alpha < .001f || halfX <= 0f || halfY <= 0f) return
        visible.pad = CrownPad(Offset(x * d, y * d), halfX * d, halfY * d, rotation, alpha)
        val r = halfY * .95f
        c.save()
        c.translate(x, y)
        c.rotate(rotation * 57.29578f)
        paintDot.color = android.graphics.Color.BLACK
        paintDot.alpha = (alpha * 255f).roundToInt().coerceIn(0, 255)
        c.drawRoundRect(-halfX, -halfY, halfX, halfY, r, r, paintDot)
        for (j in -1..1 step 2) {
            material(
                c,
                j * (halfX * .36f + split * 32f),
                -split * 12f,
                r * (.72f + .08f * split),
                alpha,
            )
        }
        c.restore()
    }

    private fun slide(
        c: Canvas,
        panel: Path,
        a: CrownArrival,
        t: Float,
        d: Float,
        dir: Float,
        side: Int,
        diameter: Float,
        xy: FloatArray,
        visible: VisibleCrown,
    ) {

        val sx = launch[12] / d
        val sy = launch[13] / d
        val ex = xy[12] / d
        val ey = xy[13] / d
        val topX = (width * .5f) + side * 22f
        val topY = min(118f, sy * .323f).coerceAtLeast(min(94f, max(64f, sy * .63f)))
        val peak = .97f
        val liftX = mix(sx, (width * .5f), .64f)
        val liftY = max(sy - min(147f, sy * .268f), min(148f, sy * .7f))
        val rimY = max(108f, liftY - (if (side == 0) 87f else 43f))
        val launchSide =
            if (side < 0) -1f else if (side > 0) 1f else if (sx < (width * .5f)) -1f else 1f
        val end = a.contact - CrownArrival.LIFT
        val q = fraction(a.time, CrownArrival.FALL, a.contact)
        val fall = a.fall
        val tx = mix(topX, ex, settle(q)) + launchSide * 11f * sin(PI.toFloat() * q) * (1f - q)
        val ty = mix(topY, ey, fall) + 3.6f * (1f - q) * sin((t - 1.42f) * 6f)
        val ang = launchSide * (.079f * sin(q * PI.toFloat() * 2f) - .061f * (1f - q))
        val scale = 1f - .085f * bell(q - .22f, .13f)
        val stretch = 1f + .086f * sin(q * PI.toFloat())
        val size = mix(16.32f, diameter / d / .84f, settle(fraction(q, .21f, 1f)))
        val shape = 1f - ease(q, .856f, .999f)
        val assemblyProgress = ease(t, 1.218f, 1.448f)
        val spreadIn = sin(PI.toFloat() * assemblyProgress)
        val converge = settle(fraction(t, end - .191f, end))
        val launchU = fraction(t, 0f, .390f)
        val pitch = mix(launchPitch, 10.85f, ease(t, 0f, .254f))
        val springX =
            mix(sx, liftX, smooth(launchU)) - launchSide * 9f * sin(launchU * PI.toFloat())
        val springY = mix(sy, liftY, glide(launchU))
        val tilt = launchSide * (-.251f * sin(launchU * PI.toFloat()) + .04f * launchU)
        val dirX = if (dir > 0f) 1f else -1f
        if (t in .35f..1.71f) {
            c.save()
            c.scale(1f / d, 1f / d)
            c.clipOutPath(panel)
            c.scale(d, d)
            c.clipRect(0f, 0f, width, min(a.height / d - 32f, rimY + 44f))
            edges(c, t, topX, rimY, -1, 4, peak)
            edges(c, t - .023f, topX, rimY, 1, 2, peak)
            drawRim(c)
            c.restore()
        }
        if (assemblyProgress > 0f && shape > 0f) {
            val f = assemblyProgress * (1f + .067f * bell(t - 1.47f, .097f)) * shape
            val halfX = size * 3.50f * f * (scale + .06f * spreadIn)
            val halfY = size * 2.44f * f * stretch * (1f - .06f * spreadIn)
            island(c, visible, d, tx, ty, ang, halfX, halfY, spreadIn, 1f)
        }
        val before = ease(t, .001f, .14f)
        if (t < .424f) {
            val opening = ease(t, .261f, .420f)
            val pad = mix(.69f, 1f, ease(t, 0f, .099f))
            val halfX = pitch * 3.58f * pad * (1f - .99f * opening * opening)
            val halfY = pitch * 2.52f * pad * (1f + .085f * bell(t - .128f, .093f)) * (1f - opening)
            island(
                c,
                visible,
                d,
                springX,
                springY,
                tilt,
                halfX,
                halfY,
                opening * 1.35f,
                1f - ease(t, .311f, .403f),
            )
        }
        val cosAngle = cos(ang)
        val sinAngle = sin(ang)
        val cosTilt = cos(tilt)
        val sinTilt = sin(tilt)
        for (n in 0..12) {
            val j = cols[n]
            val r = rows[n]
            val b = j * dirX
            val hand = if (b == 0f) (if (r == 1) -launchSide else launchSide) else sign(b)

            val tag = if (hand < 0f) 4 else 3
            val tint = if (hand < 0f) 0 else 5
            val f = (n * 17 % 13) / 12f
            val part = (n * 7 % 13) / 12f
            val lag = .075f * f + if (hand > 0f) .023f else 0f
            val depart = .267f + .034f * (2 - abs(j))
            val edge = if (hand > 0) width else 0f
            val wall = edge - hand * (5.2f + f * 10f)
            val ox = launch[2 * n] / d - sx
            val oy = launch[2 * n + 1] / d - sy
            val px = b * pitch * (1f - .13f * bell(t - .074f, .07f))
            val py = (1 - r) * pitch * (1f + .18f * bell(t - .09f, .07f))
            val gx = springX + mix(ox, px * cosTilt - py * sinTilt, before)
            val gy = springY + mix(oy, px * sinTilt + py * cosTilt, before)
            val u = b * size * scale
            val v = (1 - r) * size * stretch
            val hx = tx + mix(u * cosAngle - v * sinAngle, xy[2 * n] / d - ex, converge)
            val hy = ty + mix(u * sinAngle + v * cosAngle, xy[2 * n + 1] / d - ey, converge)
            val destY = rimY + 24f * (part - .5f)
            val upper = 34f + f * 17f
            val hit = .555f + lag
            val bend = 1.021f + .087f * part
            val assembly = 1.347f + .162f * f
            fun position(at: Float, buff: FloatArray) {
                if (at >= assembly) {
                    buff[0] = hx
                    buff[1] = hy
                } else if (at < depart) {
                    buff[0] = gx
                    buff[1] = gy
                } else if (at < hit) {
                    val l = fraction(at, depart, hit)
                    buff[0] = cubic(l, gx, gx + hand * (18f + 39f * f), wall, wall)
                    buff[1] = cubic(l, gy, gy - 39f * part, destY + 41f, destY)
                } else if (at < bend) {
                    val l = fraction(at, hit, bend)
                    val w = l + .063f * sin(PI.toFloat() * l * 2f + PI.toFloat())
                    buff[0] = wall - hand * (1f - cos(l * 6.283f)) * (1.9f + f * 6.3f)
                    buff[1] =
                        cubic(
                            w,
                            destY,
                            destY - (destY - upper) * .27f,
                            upper + min(92f, (destY - upper) * .39f),
                            upper,
                        )
                } else {
                    val l = CrownArrival.joinProgress(fraction(at, bend, assembly))
                    buff[0] = cubic(l, wall, wall, hx + hand * (67f + 17f * f), hx)
                    buff[1] = cubic(l, upper, upper - 27f, hy - 85f + f * 75f, hy)
                }
            }
            position(t, point)
            val spread = ease(t, depart, hit) * (1f - ease(t, bend, assembly))
            val radius =
                mix(
                    mix(.42f * launchPitch, 4.26f, ease(t, 0f, .208f)),
                    .422f * size,
                    ease(t, 1.121f, assembly),
                )
            val core = radius * (1f - .338f * spread)
            val inside = bell(t - .173f, .078f) * .082f + .905f * spread
            if (t > depart && t < assembly + .059f) {
                for (i in 7 downTo 1) {
                    val z = 1f - i / 8f
                    val at = t - i * .0115f
                    if (at < depart || at >= assembly) continue
                    position(at, dust)
                    val p = .47f * z * (.34f + .70f * spread) * peak
                    dot(c, dust[0], dust[1], 1.45f + z * 1.31f, tint, p)
                }
                for (i in 1..5) {
                    val z = (i + .95f * f) / 6.5f
                    val at = max(depart, t - z * .082f)
                    position(at, dust)
                    val theta = i * 2.399f + n * 1.61f + at * 3.9f
                    val scatter = spread * (5f + z * 26f)
                    val x = dust[0] + cos(theta) * scatter
                    val y = dust[1] + sin(theta) * scatter
                    dot(
                        c,
                        x,
                        y,
                        1.04f + .71f * (1f - z),
                        if (i == 2) 8 else tag,
                        peak * spread * (.88f - .42f * z),
                    )
                }
            }
            val gold = ease(t, 1.07f, assembly - .012f)
            if (t > 1.166f && t < assembly) {
                val blend = ease(t, 1.166f, 1.319f)
                material(c, point[0], point[1], core * (1.12f + .45f * blend), .94f * blend)
            }
            if (inside > .01f) {
                bloom(c, point[0], point[1], 20f, 20f, tint, inside * .53f * peak)
                bloom(c, point[0], point[1], 8f, 8f, 7, inside * .39f)
            }
            val ink = if (t < .68f || gold > .16f) 7 else tint
            visible.add(point[0] * d, point[1] * d, core * d, colors[ink] or 0xff000000.toInt())
            dot(c, point[0], point[1], core, ink, .995f)
        }
    }

    fun draw(
        a: CrownArrival,
        canvas: Canvas,
        panel: Path,
        xy: FloatArray,
        diameter: Float,
        gold: Int,
        dir: Float,
        visible: VisibleCrown,
    ) {
        val scale = a.maxPitch / 16.32f
        if (owner !== a) {
            owner = a
            a.home.copyInto(launch)
            launchPitch = hypot(launch[0] - launch[2], launch[1] - launch[3]) / scale
            width = a.width / scale
        }
        colors[7] = gold and 0xffffff
        val side =
            when (a.edge) {
                DockEdge.Bottom -> 0
                DockEdge.Left -> -1
                DockEdge.Right -> 1
            }
        canvas.save()
        canvas.scale(scale, scale)
        slide(canvas, panel, a, a.time - CrownArrival.LIFT, scale, dir, side, diameter, xy, visible)
        canvas.restore()
    }
}
