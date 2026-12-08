package com.example.emptykeyboard

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.os.SystemClock
import android.view.Choreographer
import android.view.View
import android.view.ViewGroup
import kotlin.math.max

/**
 * Наложение эффектов нажатия: волна, искры, след пальца и послесвечение подсветки.
 *
 * [KeyFxView] создаётся один раз при сборке клавиатуры и лежит поверх страниц,
 * касания не перехватывает. Рисует только переиспользуемыми объектами: на
 * нажатии ничего не создаётся, волна и искры живут в пуле по одному слоту
 * на палец, поэтому быстрый набор перезапускает эффект, а не накапливает.
 * Перерисовывается только испорченная область: кадр планирует Хореограф,
 * пока жив хоть один эффект.
 */
internal class KeyFx(private val service: EmptyKeyboardService) {

    /** Наложение: создаётся один раз, добавляется в сборщик вида. */
    val view: KeyFxView = KeyFxView(service)

    /** Волны: по одному слоту на палец. */
    private val ripples = Array(MAX_POINTERS) { Ripple() }

    /** Частицы искр: общий пул без аллокаций. */
    private val sparks = Array(MAX_SPARKS) { Spark() }

    /** Следы пальцев: по одному слоту на палец. */
    private val trails = Array(MAX_POINTERS) { Trail() }

    /** Послесвечение подсветки после отпускания. */
    private val afterglows = Array(MAX_POINTERS) { Afterglow() }

    /** Служебный прямоугольник клавиши при нажатии. */
    private val keyBounds = IntArray(4)

    fun press(style: String, pointerId: Int, entry: KeyEntry, rawX: Float, rawY: Float) {
        when (style) {
            KeyboardAnimationStyles.WAVE -> {
                val slot = keyRect(entry)
                restartRipple(
                    pointerId,
                    rawX, rawY,
                    slot[0], slot[1], slot[2], slot[3],
                    service.fxColorFor(style),
                    service.fxIntensityOf(style)
                )
            }
            KeyboardAnimationStyles.SPARKS -> {
                killSparks(pointerId)
                spawnSparks(
                    pointerId,
                    rawX, rawY,
                    service.fxColorFor(style),
                    service.fxIntensityOf(style)
                )
            }
            KeyboardAnimationStyles.TRAIL -> {
                startTrail(pointerId, rawX, rawY, service.fxColorFor(style))
            }
        }
        view.kick()
    }

    fun move(style: String, pointerId: Int, rawX: Float, rawY: Float) {
        if (style != KeyboardAnimationStyles.TRAIL) return
        appendTrailPoint(pointerId, rawX, rawY)
        view.kick()
    }

    fun release(style: String, pointerId: Int, entry: KeyEntry) {
        if (style == KeyboardAnimationStyles.WAVE) {
            clearRipple(pointerId)
        } else if (style == KeyboardAnimationStyles.SPARKS) {
            killSparks(pointerId)
        } else if (style == KeyboardAnimationStyles.TRAIL) {
            finishTrail(pointerId)
        } else if (style == KeyboardAnimationStyles.HIGHLIGHT) {
            val slot = keyRect(entry)
            startAfterglow(
                slot[0], slot[1], slot[2], slot[3],
                service.fxColorFor(style),
                service.fxIntensityOf(style)
            )
        }
        view.kick()
    }

    fun cancelAll() {
        for (ripple in ripples) ripple.active = false
        for (spark in sparks) spark.active = false
        for (trail in trails) {
            trail.pointerId = -1
            trail.finished = true
            trail.count = 0
        }
        for (glow in afterglows) glow.active = false
        view.kick()
    }

    // ---------- волна ----------

    private fun restartRipple(
        pointerId: Int,
        rawX: Float, rawY: Float,
        left: Int, top: Int, right: Int, bottom: Int,
        color: Int, intensity: Int
    ) {
        var slot = ripples.firstOrNull { it.active && it.pointerId == pointerId }
        slot = slot ?: ripples.firstOrNull { !it.active }
        slot = slot ?: ripples.first()
        slot.active = true
        slot.pointerId = pointerId
        slot.cx = rawX
        slot.cy = rawY
        slot.left = left
        slot.top = top
        slot.right = right
        slot.bottom = bottom
        slot.born = SystemClock.uptimeMillis()
        slot.color = color
        val strength = intensity.coerceIn(0, 100) / 100f
        slot.alpha = (96 + 120 * strength).toInt().coerceIn(0, 255)
        val w = (right - left).toFloat()
        val h = (bottom - top).toFloat()
        slot.maxRadius = max(w, h) * (0.55f + 0.25f * strength)
    }

    private fun clearRipple(pointerId: Int) {
        for (ripple in ripples) {
            if (ripple.active && ripple.pointerId == pointerId) {
                ripple.active = false
            }
        }
    }

    // ---------- искры ----------

    private fun killSparks(pointerId: Int) {
        for (spark in sparks) {
            if (spark.active && spark.owner == pointerId) {
                spark.active = false
            }
        }
    }

    private fun spawnSparks(pointerId: Int, rawX: Float, rawY: Float, color: Int, intensity: Int) {
        val strength = intensity.coerceIn(0, 100) / 100f
        val born = SystemClock.uptimeMillis()
        // Скорость в px/с: за жизнь искра улетает на 20–35 dp.
        val baseSpeed = service.dp(140) * (0.4f + 0.6f * strength)
        var spawned = 0
        for (spark in sparks) {
            if (spawned >= SPARKS_PER_PRESS) break
            if (spark.active) continue
            spark.active = true
            spark.owner = pointerId
            spark.x = rawX
            spark.y = rawY
            val angle = (spawned * 45 + random.nextInt(-14, 14)) * Math.PI.toFloat() / 180f
            val speed = baseSpeed * (0.55f + random.nextFloat() * 0.45f)
            spark.vx = kotlin.math.cos(angle) * speed
            spark.vy = kotlin.math.sin(angle) * speed
            spark.born = born
            spark.color = color
            spark.alpha = (150 + 105 * strength).toInt().coerceIn(0, 255)
            spawned++
        }
    }

    // ---------- след пальца ----------

    private fun startTrail(pointerId: Int, rawX: Float, rawY: Float, color: Int) {
        var slot: Trail? = null
        for (trail in trails) {
            if (trail.pointerId == pointerId) {
                slot = trail
                break
            }
            if (slot == null && (!trail.active || (trail.finished && trail.count == 0))) {
                slot = trail
            }
        }
        val trail = slot ?: trails.first()
        trail.active = true
        trail.finished = false
        trail.pointerId = pointerId
        trail.count = 0
        trail.color = color
        trail.born = SystemClock.uptimeMillis()
        pushPoint(trail, rawX, rawY)
    }

    private fun appendTrailPoint(pointerId: Int, rawX: Float, rawY: Float) {
        for (trail in trails) {
            if (!trail.active || trail.finished || trail.pointerId != pointerId) continue
            if (trail.count > 0) {
                val last = trail.count - 1
                val dx = rawX - trail.xs[last]
                val dy = rawY - trail.ys[last]
                if (dx * dx + dy * dy < TRAIL_MIN_STEP_DP * TRAIL_MIN_STEP_DP) return
            }
            pushPoint(trail, rawX, rawY)
            return
        }
    }

    private fun pushPoint(trail: Trail, rawX: Float, rawY: Float) {
        if (trail.count == TRAIL_POINTS) {
            for (i in 1 until trail.count) {
                trail.xs[i - 1] = trail.xs[i]
                trail.ys[i - 1] = trail.ys[i]
                trail.ts[i - 1] = trail.ts[i]
            }
            trail.count--
        }
        trail.xs[trail.count] = rawX
        trail.ys[trail.count] = rawY
        trail.ts[trail.count] = SystemClock.uptimeMillis()
        trail.count++
    }

    private fun finishTrail(pointerId: Int) {
        for (trail in trails) {
            if (trail.active && trail.pointerId == pointerId) {
                trail.finished = true
            }
        }
    }

    // ---------- послесвечение подсветки ----------

    private fun startAfterglow(
        left: Int, top: Int, right: Int, bottom: Int,
        color: Int, intensity: Int
    ) {
        var slot: Afterglow? = null
        for (glow in afterglows) {
            if (glow.active && glow.left == left && glow.top == top) {
                slot = glow
                break
            }
            if (slot == null && !glow.active) slot = glow
        }
        val glow = slot ?: afterglows.first()
        glow.active = true
        glow.left = left
        glow.top = top
        glow.right = right
        glow.bottom = bottom
        glow.born = SystemClock.uptimeMillis()
        glow.color = color
        glow.alpha = (150 * intensity.coerceIn(0, 100) / 100f).toInt().coerceIn(0, 255)
    }

    /** Прямоугольник клавиши на экране: в [keyBounds], без аллокаций. */
    private fun keyRect(entry: KeyEntry): IntArray {
        val button = entry.button
        button.getLocationOnScreen(service.keyFxLocation)
        keyBounds[0] = service.keyFxLocation[0]
        keyBounds[1] = service.keyFxLocation[1]
        keyBounds[2] = service.keyFxLocation[0] + button.width
        keyBounds[3] = service.keyFxLocation[1] + button.height
        return keyBounds
    }

    private companion object {
        /** Слотов эффектов на палец. */
        const val MAX_POINTERS = 12

        /** Частиц в пуле: 12 пальцев по 8 искр. */
        const val MAX_SPARKS = MAX_POINTERS * 8

        /** Искр на одно нажатие. */
        const val SPARKS_PER_PRESS = 8

        /** Точек следа на палец. */
        const val TRAIL_POINTS = 32

        /** Минимальный шаг точки следа, квадрат px. */
        const val TRAIL_MIN_STEP_DP = 4f

        /** Длительность волны, мс. */
        const val RIPPLE_MS = 150L

        /** Жизнь искры, мс. */
        const val SPARKS_LIFE_MS = 250L

        /** Затухание следа, мс. */
        const val TRAIL_FADE_MS = 200L

        /** Послесвечение подсветки, мс. */
        const val AFTERGLOW_MS = 60L

        /** Базовая прозрачность следа. */
        const val BASE_TRAIL_ALPHA = 150
    }

    private val random = kotlin.random.Random(System.nanoTime())

    internal class Ripple {
        var active = false
        var pointerId = 0
        var cx = 0f
        var cy = 0f
        var left = 0
        var top = 0
        var right = 0
        var bottom = 0
        var born = 0L
        var color = 0
        var alpha = 0
        var maxRadius = 0f
    }

    internal class Spark {
        var active = false
        var owner = 0
        var x = 0f
        var y = 0f
        var vx = 0f
        var vy = 0f
        var born = 0L
        var color = 0
        var alpha = 0
    }

    internal class Trail {
        var active = false
        var finished = false
        var pointerId = -1
        var count = 0
        var born = 0L
        var color = 0
        val xs = FloatArray(TRAIL_POINTS)
        val ys = FloatArray(TRAIL_POINTS)
        val ts = LongArray(TRAIL_POINTS)
    }

    internal class Afterglow {
        var active = false
        var left = 0
        var top = 0
        var right = 0
        var bottom = 0
        var born = 0L
        var color = 0
        var alpha = 0
    }

    /**
     * Вид наложения: рисует эффекты поверх клавиатуры.
     *
     * Касания не принимает, перерисовывает только испорченную область.
     * Все эффекты живут в [KeyFx], вид только рисует и планирует кадры.
     */
    internal class KeyFxView(private val service: EmptyKeyboardService) : View(service) {

        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            strokeCap = Paint.Cap.ROUND
        }

        /** Испорченная область текущего кадра. */
        private val dirty = Rect()

        /** Область, нарисованная прошлым кадром: её тоже надо стереть. */
        private val lastDirty = Rect()

        /** Область живых эффектов текущего кадра. */
        private val current = Rect()

        private val location = IntArray(2)

        private var scheduled = false

        init {
            isClickable = false
            isFocusable = false
            isFocusableInTouchMode = false
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        }

        /**
         * Оверлей лежит в wrap-родителе с MATCH_PARENT: обычное измерение
         * раздувает его до высоты экрана, и вся клавиатура растягивается
         * вслед за ним. Высоту берём у соседних страниц клавиш — рисовать
         * эффекты нужно только там.
         */
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            var height = 0
            (parent as? ViewGroup)?.let { pages ->
                for (index in 0 until pages.childCount) {
                    val sibling = pages.getChildAt(index)
                    if (sibling !== this) {
                        height = maxOf(height, sibling.measuredHeight)
                    }
                }
            }
            if (height <= 0) {
                height = getDefaultSize(suggestedMinimumHeight, heightMeasureSpec)
            }
            setMeasuredDimension(getDefaultSize(suggestedMinimumWidth, widthMeasureSpec), height)
        }

        private val frameCallback = Choreographer.FrameCallback {
            scheduled = false
            val fx = service.keyFx
            if (fx.anyActive()) {
                fx.unionDirty(current)
                dirty.set(current)
                dirty.union(lastDirty)
                if (!dirty.isEmpty) {
                    // Из координат экрана в координаты вида.
                    getLocationOnScreen(location)
                    dirty.offset(-location[0], -location[1])
                    // Частичная перерисовка оставлена намеренно: замена
                    // invalidate() без аргументов перерисовывает всё
                    // представление и меняет объём работы на кадр.
                    @Suppress("DEPRECATION")
                    invalidate(dirty)
                }
                lastDirty.set(current)
                kick()
            } else {
                lastDirty.setEmpty()
            }
        }

        /** Планирует следующий кадр, пока эффекты живы. */
        fun kick() {
            if (scheduled) return
            if (service.keyboardRoot == null) return
            scheduled = true
            Choreographer.getInstance().postFrameCallback(frameCallback)
        }

        override fun onDraw(canvas: Canvas) {
            val fx = service.keyFx
            getLocationOnScreen(location)
            canvas.save()
            canvas.translate(-location[0].toFloat(), -location[1].toFloat())
            val now = SystemClock.uptimeMillis()
            val drew = fx.drawEffects(canvas, paint, now)
            canvas.restore()
            if (drew) kick()
        }
    }

    /** Есть ли живой эффект: Хореограф останавливается, когда его нет. */
    internal fun anyActive(): Boolean {
        for (ripple in ripples) if (ripple.active) return true
        for (spark in sparks) if (spark.active) return true
        for (trail in trails) {
            if (trail.active && !trail.finished) return true
            if (trail.count > 0) return true
        }
        for (glow in afterglows) if (glow.active) return true
        return false
    }

    /** Объединяет прямоугольники живых эффектов в [out] (координаты экрана). */
    internal fun unionDirty(out: Rect) {
        out.setEmpty()
        val now = SystemClock.uptimeMillis()
        for (ripple in ripples) {
            if (!ripple.active) continue
            val radius = rippleRadius(ripple, now)
            out.union(
                (ripple.cx - radius).toInt(), (ripple.cy - radius).toInt(),
                (ripple.cx + radius).toInt(), (ripple.cy + radius).toInt()
            )
        }
        for (spark in sparks) {
            if (!spark.active) continue
            out.union((spark.x - 4).toInt(), (spark.y - 4).toInt(),
                (spark.x + 4).toInt(), (spark.y + 4).toInt())
        }
        for (trail in trails) {
            if (trail.count == 0) continue
            for (i in 0 until trail.count) {
                out.union(
                    (trail.xs[i] - 6).toInt(), (trail.ys[i] - 6).toInt(),
                    (trail.xs[i] + 6).toInt(), (trail.ys[i] + 6).toInt()
                )
            }
        }
        for (glow in afterglows) {
            if (!glow.active) continue
            out.union(glow.left, glow.top, glow.right, glow.bottom)
        }
    }

    /**
     * Рисует эффекты: холст в координатах экрана (вид сдвинул его сам).
     *
     * Возвращает, были ли живые эффекты в этом кадре.
     */
    internal fun drawEffects(canvas: Canvas, paint: Paint, now: Long): Boolean {
        var drew = false
        val accentDirty = Rect()
        for (ripple in ripples) {
            if (!ripple.active) continue
            val t = (now - ripple.born) / RIPPLE_MS.toFloat()
            if (t >= 1f) {
                ripple.active = false
                continue
            }
            drew = true
            val radius = rippleRadius(ripple, now)
            val alpha = (ripple.alpha * (1f - t)).toInt().coerceIn(0, 255)
            paint.style = Paint.Style.FILL
            paint.color = (alpha shl 24) or (ripple.color and 0x00FFFFFF)
            val save = canvas.save()
            canvas.clipRect(ripple.left, ripple.top, ripple.right, ripple.bottom)
            canvas.drawCircle(ripple.cx, ripple.cy, radius, paint)
            canvas.restoreToCount(save)
            accentDirty.union(
                (ripple.cx - radius).toInt(), (ripple.cy - radius).toInt(),
                (ripple.cx + radius).toInt(), (ripple.cy + radius).toInt()
            )
        }
        for (spark in sparks) {
            if (!spark.active) continue
            val t = (now - spark.born) / SPARKS_LIFE_MS.toFloat()
            if (t >= 1f) {
                spark.active = false
                continue
            }
            drew = true
            val x = spark.x + spark.vx * t * SPARKS_LIFE_MS / 1000f
            val y = spark.y + spark.vy * t * SPARKS_LIFE_MS / 1000f
            val alpha = (spark.alpha * (1f - t)).toInt().coerceIn(0, 255)
            paint.style = Paint.Style.FILL
            paint.color = (alpha shl 24) or (spark.color and 0x00FFFFFF)
            val radius = service.dp(2) * (1f - t * 0.5f)
            canvas.drawCircle(x, y, radius, paint)
            accentDirty.union(
                (x - radius).toInt(), (y - radius).toInt(),
                (x + radius).toInt(), (y + radius).toInt()
            )
        }
        for (trail in trails) {
            if (trail.count == 0) continue
            var alive = false
            val width = service.dp(4).toFloat()
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = width
            for (i in 1 until trail.count) {
                val age = now - trail.ts[i]
                if (age > TRAIL_FADE_MS) continue
                alive = true
                val alpha = (BASE_TRAIL_ALPHA * (1f - age / TRAIL_FADE_MS.toFloat()))
                    .toInt().coerceIn(0, 255)
                paint.color = (alpha shl 24) or (trail.color and 0x00FFFFFF)
                canvas.drawLine(
                    trail.xs[i - 1], trail.ys[i - 1], trail.xs[i], trail.ys[i], paint
                )
            }
            // Отработанные точки выбрасываются: слот освобождается сам.
            var keep = 0
            for (i in 0 until trail.count) {
                if (now - trail.ts[i] <= TRAIL_FADE_MS) {
                    trail.xs[keep] = trail.xs[i]
                    trail.ys[keep] = trail.ys[i]
                    trail.ts[keep] = trail.ts[i]
                    keep++
                }
            }
            if (keep != trail.count) {
                trail.count = keep
                drew = true
            }
            if (alive || trail.count > 0) {
                drew = drew || alive
                if (trail.active && trail.finished && trail.count == 0) {
                    trail.active = false
                    trail.pointerId = -1
                }
            }
        }
        for (glow in afterglows) {
            if (!glow.active) continue
            val t = (now - glow.born) / AFTERGLOW_MS.toFloat()
            if (t >= 1f) {
                glow.active = false
                continue
            }
            drew = true
            val alpha = (glow.alpha * (1f - t)).toInt().coerceIn(0, 255)
            paint.style = Paint.Style.FILL
            paint.color = (alpha shl 24) or (glow.color and 0x00FFFFFF)
            canvas.drawRoundRect(
                glow.left.toFloat(), glow.top.toFloat(),
                glow.right.toFloat(), glow.bottom.toFloat(),
                service.dp(10).toFloat(), service.dp(10).toFloat(), paint
            )
            accentDirty.union(glow.left, glow.top, glow.right, glow.bottom)
        }
        paint.style = Paint.Style.FILL
        return drew
    }

    /** Радиус волны в момент [now]: рост за 150 мс. */
    private fun rippleRadius(ripple: Ripple, now: Long): Float {
        val t = ((now - ripple.born) / RIPPLE_MS.toFloat()).coerceIn(0f, 1f)
        val eased = 1f - (1f - t) * (1f - t)
        return max(ripple.maxRadius * eased, service.dp(3).toFloat())
    }
}
