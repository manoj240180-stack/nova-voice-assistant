package com.example.nova

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.os.SystemClock
import android.util.AttributeSet
import android.view.View
import androidx.core.graphics.ColorUtils
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

// A glowing, animated sci-fi interface that reacts to what Nova is doing
class HudView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : View(context, attrs) {

    // Set from outside
    var mode: NovaMode = NovaMode.ASLEEP

    private val dp = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val corePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val dash = DashPathEffect(floatArrayOf(7 * dp, 11 * dp), 0f)
    private val oval = RectF()

    private val cAsleep = Color.parseColor("#3F6B80")
    private val cStandby = Color.parseColor("#00E5FF")
    private val cListen = Color.parseColor("#7DF9FF")
    private val cThink = Color.parseColor("#FFB300")
    private val cSpeak = Color.parseColor("#40C4FF")

    private var cx = 0f
    private var cy = 0f
    private var r = 0f
    private var ticks = FloatArray(0)

    private var last = 0L
    private var clock = 0f
    private var rotA = 0f
    private var rotB = 0f
    private var speed = 0.3f
    private var energy = 0.3f
    private var level = 0f
    private var color = cAsleep

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        cx = w / 2f
        cy = h / 2f
        r = min(w, h) / 2f - 6 * dp

        val t = FloatArray(120 * 4)
        for (i in 0 until 120) {
            val a = i * 3.0 * PI / 180.0
            val len = if (i % 5 == 0) 11 * dp else 5 * dp
            t[i * 4] = (cx + cos(a) * r).toFloat()
            t[i * 4 + 1] = (cy + sin(a) * r).toFloat()
            t[i * 4 + 2] = (cx + cos(a) * (r - len)).toFloat()
            t[i * 4 + 3] = (cy + sin(a) * (r - len)).toFloat()
        }
        ticks = t

        corePaint.shader = RadialGradient(
            cx, cy, r * 0.22f,
            intArrayOf(Color.WHITE, Color.parseColor("#B2EBF2"), Color.parseColor("#0000E5FF")),
            floatArrayOf(0f, 0.45f, 1f),
            Shader.TileMode.CLAMP
        )
    }

    override fun onDraw(canvas: Canvas) {
        val now = SystemClock.uptimeMillis()
        val dt = if (last == 0L) 0.016f else ((now - last) / 1000f).coerceAtMost(0.05f)
        last = now
        clock += dt

        // What the interface should look like in the current mode
        var tSpeed = 0.35f
        var tEnergy = 0.55f
        var tColor = cStandby
        var tLevel = 0.08f + 0.05f * sin(clock * 1.5f)
        when (mode) {
            NovaMode.ASLEEP -> { tSpeed = 0.08f; tEnergy = 0.22f; tColor = cAsleep; tLevel = 0f }
            NovaMode.STANDBY -> { }
            NovaMode.LISTENING -> { tSpeed = 0.9f; tEnergy = 0.95f; tColor = cListen; tLevel = NovaState.level }
            NovaMode.THINKING -> {
                tSpeed = 2.6f; tEnergy = 0.85f; tColor = cThink
                tLevel = 0.25f + 0.2f * abs(sin(clock * 6f))
            }
            NovaMode.SPEAKING -> {
                tSpeed = 0.7f; tEnergy = 1f; tColor = cSpeak
                tLevel = 0.3f + 0.4f * abs(sin(clock * 7.3f)) * abs(sin(clock * 2.1f + 1f))
            }
        }

        // Smooth changes between modes
        val k = (dt * 6f).coerceIn(0f, 1f)
        speed += (tSpeed - speed) * k
        energy += (tEnergy - energy) * k
        level += (tLevel - level) * (k * 1.5f).coerceAtMost(1f)
        color = ColorUtils.blendARGB(color, tColor, k)
        rotA += 38f * speed * dt
        rotB -= 24f * speed * dt

        // 1. soft glow behind everything
        paint.style = Paint.Style.FILL
        for (i in 0 until 8) {
            paint.color = ColorUtils.setAlphaComponent(color, (2 + 9 * energy).toInt())
            canvas.drawCircle(cx, cy, r * (0.95f - i * 0.1f), paint)
        }

        // 2. radar sweep
        oval.set(cx - r * 0.8f, cy - r * 0.8f, cx + r * 0.8f, cy + r * 0.8f)
        for (i in 0 until 14) {
            paint.color = ColorUtils.setAlphaComponent(color, ((14 - i) * 3.2f * energy).toInt())
            canvas.drawArc(oval, rotA * 2f - i * 3f, 3f, true, paint)
        }

        // 3. outer ring and tick marks
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 1.5f * dp
        paint.color = ColorUtils.setAlphaComponent(color, (90 + 80 * energy).toInt())
        canvas.drawCircle(cx, cy, r, paint)

        paint.strokeWidth = 1f * dp
        canvas.save()
        canvas.rotate(rotB * 0.6f, cx, cy)
        canvas.drawLines(ticks, paint)
        canvas.restore()

        // 4. four amber markers
        paint.strokeWidth = 3f * dp
        paint.color = ColorUtils.setAlphaComponent(cThink, (120 + 100 * energy).toInt())
        for (q in 0 until 4) {
            canvas.save()
            canvas.rotate(q * 90f, cx, cy)
            canvas.drawLine(cx + r + 3 * dp, cy, cx + r - 14 * dp, cy, paint)
            canvas.restore()
        }

        // 5. thick segmented ring
        paint.strokeWidth = 5f * dp
        paint.color = ColorUtils.setAlphaComponent(color, (150 + 90 * energy).toInt().coerceAtMost(255))
        oval.set(cx - r * 0.86f, cy - r * 0.86f, cx + r * 0.86f, cy + r * 0.86f)
        val starts = floatArrayOf(0f, 100f, 175f, 285f)
        val sweeps = floatArrayOf(78f, 48f, 92f, 38f)
        for (i in starts.indices) canvas.drawArc(oval, starts[i] + rotA, sweeps[i], false, paint)

        // 6. dashed ring
        paint.strokeWidth = 2f * dp
        paint.color = ColorUtils.setAlphaComponent(color, (110 + 100 * energy).toInt())
        paint.pathEffect = dash
        canvas.save()
        canvas.rotate(rotB * 1.6f, cx, cy)
        canvas.drawCircle(cx, cy, r * 0.72f, paint)
        canvas.restore()
        paint.pathEffect = null

        // 7. voice bars (they jump with your voice)
        paint.strokeWidth = 2.2f * dp
        paint.strokeCap = Paint.Cap.ROUND
        val bars = 72
        val inner = r * 0.46f
        val maxLen = r * 0.2f
        for (i in 0 until bars) {
            val a = i * 2.0 * PI / bars
            val wob = 0.35f + 0.65f * abs(sin(i * 0.55f + clock * 5f + (i % 3)))
            val len = 3f * dp + level * maxLen * wob
            paint.color = ColorUtils.setAlphaComponent(color, (120 + 130 * wob * energy).toInt().coerceAtMost(255))
            canvas.drawLine(
                (cx + cos(a) * inner).toFloat(), (cy + sin(a) * inner).toFloat(),
                (cx + cos(a) * (inner + len)).toFloat(), (cy + sin(a) * (inner + len)).toFloat(),
                paint
            )
        }
        paint.strokeCap = Paint.Cap.BUTT

        // 8. inner ring and the arc reactor segments
        paint.strokeWidth = 2f * dp
        paint.color = ColorUtils.setAlphaComponent(color, (140 + 100 * energy).toInt().coerceAtMost(255))
        canvas.drawCircle(cx, cy, r * 0.40f, paint)

        paint.strokeWidth = 9f * dp
        oval.set(cx - r * 0.31f, cy - r * 0.31f, cx + r * 0.31f, cy + r * 0.31f)
        canvas.save()
        canvas.rotate(rotB * 0.5f, cx, cy)
        for (i in 0 until 10) canvas.drawArc(oval, i * 36f, 24f, false, paint)
        canvas.restore()

        // 9. glowing core
        val pulse = 1f + 0.10f * energy * sin(clock * (2f + speed * 2f)) + level * 0.25f
        paint.style = Paint.Style.FILL
        paint.color = ColorUtils.setAlphaComponent(color, 90)
        canvas.drawCircle(cx, cy, r * 0.2f * pulse, paint)
        corePaint.alpha = (180 + 75 * energy).toInt().coerceAtMost(255)
        canvas.save()
        canvas.scale(pulse, pulse, cx, cy)
        canvas.drawCircle(cx, cy, r * 0.22f, corePaint)
        canvas.restore()

        postInvalidateOnAnimation()
    }
}