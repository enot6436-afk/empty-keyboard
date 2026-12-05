package com.example.emptykeyboard

import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.TextView

/**
 * Длительности показа пузыря.
 * Вынесены в начало файла, чтобы быстро подстроить задержку скрытия.
 */
internal object KeyPopupTuning {
    /** Задержка скрытия пузыря после отпускания последнего пальца. */
    const val POPUP_HIDE_DELAY_MS = 40L

    /** Аварийный таймаут показа пузыря: страховка, если потерялось отпускание. */
    const val POPUP_TIMEOUT_MS = 5000L

    /** Начальный масштаб панели вариантов: анимация «всплытия» 0.92 → 1. */
    const val ALT_SCALE_START = 0.92f

    /** Длительность «всплытия» панели вариантов, миллисекунды. */
    const val ALT_ANIM_MS = 90L

    /** Начальный масштаб пузыря над буквой: выпрыгивает из клавиши. */
    const val POPUP_SCALE_START = 0.72f

    /** Длительность появления пузыря над буквой, миллисекунды. */
    const val POPUP_ANIM_MS = 90L

    /** Тень под пузырём: пузырь висит над клавиатурой, а не лежит на ней. */
    const val POPUP_ELEVATION_DP = 8
}

/**
 * Всплывающие окна клавиатуры: пузырь над буквой и меню альтернатив при долгом нажатии.
 *
 * Пузырь устроен из одной вьюхи: контейнер-окно показывается на всё окно
 * клавиатуры один раз за жест, а дальше пузырь только переезжает — setText,
 * setTranslationX/Y и setVisibility(VISIBLE), без анимации появления и без
 * пересоздания окна. У окна отключена системная анимация (animationStyle = 0),
 * касания проходят сквозь него к клавишам. Скрытие — через 40 мс после
 * отпускания последнего пальца.
 */
internal class KeyPopup(private val service: EmptyKeyboardService) {

    /** Окно пузыря над буквой (null, если пузырь не показан). */
    var popupWindow: PopupWindow? = null

    /** Текст пузыря: нужен стилизатору, чтобы перекрасить пузырь при смене темы. */
    var popupTextView: TextView? = null

    /** Клавиша, над которой сейчас показан пузырь. */
    var activePopupKey: Button? = null

    var popupGestureActive = false
    var popupBroken = false

    private var altPopup: PopupWindow? = null

    /** Панель вариантов: ряд с кнопками, значения и выбор пальцем. */
    private var altRow: LinearLayout? = null
    private var altButtons: List<Button>? = null
    private var altBackgrounds: List<Pair<Drawable, Drawable>>? = null
    private var altValues: List<String>? = null

    /** Какое касание ведёт выбор в панели: остальные пальцы работают как обычно. */
    var altPointerId = -1
        private set

    /** Выбранный вариант: -1 — выбранного нет. */
    private var altSelectedIndex = -1

    /**
     * Пузырь: одна и та же вьюшка переиспользуется от нажатия к нажатию.
     * Оформление собирается один раз, а в обработчике нажатия меняется только
     * текст.
     */
    private var bubbleView: TextView? = null

    /**
     * Контейнер пузыря: пустое окно поверх клавиатуры, внутри которого пузырь
     * переезжает сдвигом. Создаётся один раз и живёт столько же, сколько сервис.
     */
    private var bubbleContainer: FrameLayout? = null

    /** Переиспользуемый буфер координат, чтобы не создавать массивы в обработчике нажатия. */
    private val locationBuffer = IntArray(2)

    /** Отдельный буфер координат для выбора варианта в панели. */
    private val altLocation = IntArray(2)

    /** Позиция пузыря на экране: считается один раз на показ. */
    private var bubbleX = 0
    private var bubbleY = 0

    private val popupDismissRunnable = Runnable {
        dismissPopupWindow()
    }
    private val popupTimeoutRunnable = Runnable {
        dismissPopupWindow()
    }

    /** Появление пузыря: замедление, без отскока. */
    private val popupInterpolator = DecelerateInterpolator()

    fun cancelScheduledDismiss() {
        service.uiHandler.removeCallbacks(popupDismissRunnable)
        service.uiHandler.removeCallbacks(popupTimeoutRunnable)
    }

    fun dismissPopups() {
        dismissPopupWindow()
        dismissAltPopup()
    }

    /** Скрывает пузырь: окно закрывается сразу, без анимаций. */
    fun dismissPopupWindow() {
        service.uiHandler.removeCallbacks(popupDismissRunnable)
        service.uiHandler.removeCallbacks(popupTimeoutRunnable)
        activePopupKey = null
        bubbleView?.let { bubble ->
            bubble.animate().cancel()
            bubble.visibility = View.GONE
            // Масштаб и прозрачность возвращаются в исходные: следующее
            // появление начинается с чистого состояния.
            bubble.scaleX = 1f
            bubble.scaleY = 1f
            bubble.alpha = 1f
        }
        val popup = popupWindow ?: return
        popupWindow = null
        popupTextView = null
        try {
            popup.dismiss()
        } catch (t: Throwable) {
            Log.e("KB", "popup dismiss failed", t)
        }
    }

    fun dropPopupWindow() {
        dismissPopupWindow()
        popupWindow = null
        popupTextView = null
    }

    fun dismissAltPopup() {
        try {
            altPopup?.dismiss()
        } catch (t: Throwable) {
            Log.e("KB", "alt popup dismiss failed", t)
        } finally {
            altPopup = null
            altRow = null
            altButtons = null
            altBackgrounds = null
            altValues = null
            altPointerId = -1
            altSelectedIndex = -1
        }
    }

    /** Панель вариантов сейчас показана. */
    fun altPopupActive(): Boolean = altPopup != null

    /** Скрывает пузырь через 40 мс: к этому моменту палец уже отпущен. */
    fun dismissPopupSoon() {
        service.uiHandler.removeCallbacks(popupDismissRunnable)
        service.uiHandler.removeCallbacks(popupTimeoutRunnable)
        service.uiHandler.postDelayed(popupDismissRunnable, KeyPopupTuning.POPUP_HIDE_DELAY_MS)
    }

    fun updatePopupForMove(rawX: Float, rawY: Float) {
        val entry = service.touchHandler.findKeyEntryAt(rawX, rawY)
        val target = entry?.takeIf { service.touchHandler.isPopupKey(it.spec) }?.button
        if (target == null) {
            dismissPopupWindow()
            return
        }
        if (target !== activePopupKey) {
            // Смена клавиши: пузырь переезжает мгновенно — setText и сдвиг,
            // окно не пересоздаётся.
            showPopup(target)
        }
    }

    /**
     * Показывает пузырь над клавишей.
     *
     * Окно-контейнер показывается один раз за жест; пузырь в нём переезжает
     * сдвигом: setText, setTranslationX/Y и setVisibility(VISIBLE) — всё в том
     * же кадре, что и ввод символа. Перед показом окна пузырь уже стоит на
     * месте и виден: пустого кадра не видно.
     */
    fun showPopup(button: Button) {
        // Отложенное скрытие предыдущей клавиши отменяем: пузырь должен показаться сразу.
        service.uiHandler.removeCallbacks(popupDismissRunnable)
        service.uiHandler.removeCallbacks(popupTimeoutRunnable)
        if (popupBroken || service.destroyed) return
        try {
            if (!button.isAttachedToWindow || button.rootView == null || button.width <= 0) {
                return
            }
            val root = button.rootView ?: return
            val bubble = bubble()
            // Текст пузыря: та же вьюха, только setText.
            bubble.text = button.text
            if (!computeBubblePosition(button, bubble)) return
            var popup = popupWindow
            if (popup == null || !popup.isShowing) {
                // Первое появление в жесте: окно показывается сразу, без анимации.
                dismissPopupWindow()
                val container = bubbleContainerView()
                popup = createBubbleWindow(container)
                // Пузырь готов до показа окна: иначе первый кадр пустой.
                placeBubble(bubble)
                popup.showAtLocation(root, Gravity.TOP or Gravity.LEFT, 0, 0)
                popupWindow = popup
                popupTextView = bubble
                animateBubbleIn()
            } else {
                // Пузырь уже на экране: просто переезжает на новую клавишу.
                placeBubble(bubble)
            }
            activePopupKey = button
            service.uiHandler.postDelayed(popupTimeoutRunnable, KeyPopupTuning.POPUP_TIMEOUT_MS)
        } catch (e: WindowManager.BadTokenException) {
            popupBroken = true
            Log.e("KB", "popup show BadTokenException", e)
            dropPopupWindow()
        } catch (t: Throwable) {
            popupBroken = true
            Log.e("KB", "popup show failed", t)
            dropPopupWindow()
        }
    }

    /** Ставит пузырь на место над клавишей и показывает его. */
    private fun placeBubble(bubble: TextView) {
        bubble.translationX = bubbleX.toFloat()
        bubble.translationY = bubbleY.toFloat()
        bubble.visibility = View.VISIBLE
    }

    /**
     * Появление пузыря: короткое «выпрыгивание» из клавиши.
     *
     * Ввод символа к этому моменту уже отправлен, поэтому анимация ничего
     * не задерживает.
     */
    private fun animateBubbleIn() {
        val bubble = bubbleView ?: return
        bubble.animate().cancel()
        bubble.scaleX = KeyPopupTuning.POPUP_SCALE_START
        bubble.scaleY = KeyPopupTuning.POPUP_SCALE_START
        bubble.alpha = 0f
        bubble.animate()
            .scaleX(1f)
            .scaleY(1f)
            .alpha(1f)
            .setDuration(KeyPopupTuning.POPUP_ANIM_MS)
            .setInterpolator(popupInterpolator)
            .start()
    }

    /**
     * Панель вариантов над клавишей.
     *
     * Панель ведёт палец: сразу выбран первый вариант, движение пальца
     * подсвечивает вариант под ним, отпускание вводит выбранный. Кнопки
     * сами касаний не получают — выбор считается по координатам пальца
     * относительно кнопок панели.
     */
    fun showAltPopup(anchor: Button, alternatives: List<String>, pointerId: Int) {
        dismissAltPopup()
        dismissPopupWindow()

        val row = LinearLayout(service).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(service.dp(4), service.dp(4), service.dp(4), service.dp(4))
            background = GradientDrawable().apply {
                setColor(service.keyboardTheme.serviceKeyColor)
                cornerRadius = service.styler.themeCornerRadiusPx()
                setStroke(service.dp(1), service.keyboardTheme.accentColor)
            }
        }

        val buttons = ArrayList<Button>(alternatives.size)
        val backgrounds = ArrayList<Pair<Drawable, Drawable>>(alternatives.size)
        for (alternative in alternatives) {
            val button = Button(service).apply {
                text = alternative
                isAllCaps = false
                setTextColor(service.styler.altMenuTextColor())
                textSize = if (alternative.length > 2) 14f else 18f
                minWidth = 0
                minHeight = 0
                setPadding(service.dp(10), service.dp(4), service.dp(10), service.dp(4))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    service.dp(44)
                ).apply {
                    setMargins(service.dp(2), 0, service.dp(2), 0)
                }
            }
            // Свои фоны у каждой кнопки: у Drawable общие границы, одним
            // экземпляром на весь ряд подсветку не разложить.
            val normal = service.styler.makeKeyBackground(KeyRole.SERVICE, false)
            val selected = service.styler.makeKeyBackground(KeyRole.SERVICE, true)
            button.background = normal
            backgrounds.add(normal to selected)
            button.typeface = service.styler.themeTypeface()
            row.addView(button)
            buttons.add(button)
        }

        try {
            anchor.post {
                if (service.destroyed || !anchor.isAttachedToWindow || anchor.rootView == null) {
                    return@post
                }
                // Пока панель собиралась, палец мог уже отпуститься: тогда
                // панели без хозяина быть не должно.
                if (service.touchHandler.activePointerStates()
                        .none { it.pointerId == pointerId }
                ) {
                    return@post
                }
                var popup: PopupWindow? = null
                try {
                    row.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
                    val width = row.measuredWidth
                    val height = row.measuredHeight
                    val root = anchor.rootView ?: return@post
                    val location = IntArray(2)
                    anchor.getLocationInWindow(location)
                    val rootWidth = if (root.width > 0) {
                        root.width
                    } else {
                        service.resources.displayMetrics.widthPixels
                    }
                    val minX = service.dp(4)
                    val maxX = (rootWidth - width - service.dp(4)).coerceAtLeast(minX)
                    val x = (location[0] + (anchor.width - width) / 2)
                        .coerceIn(minX, maxX)
                    val minY = service.dp(2)
                    var y = location[1] - height - service.dp(8)
                    if (y < minY) y = minY

                    popup = createPopupWindow(row)
                    // Всплытие: панель вырастает из нижнего края, к клавише.
                    row.pivotX = width / 2f
                    row.pivotY = height.toFloat()
                    row.scaleX = KeyPopupTuning.ALT_SCALE_START
                    row.scaleY = KeyPopupTuning.ALT_SCALE_START
                    popup.showAtLocation(
                        root,
                        Gravity.TOP or Gravity.LEFT,
                        x,
                        y
                    )
                    row.animate()
                        .scaleX(1f)
                        .scaleY(1f)
                        .setDuration(KeyPopupTuning.ALT_ANIM_MS)
                        .start()
                    altPopup = popup
                    altRow = row
                    altButtons = buttons
                    altBackgrounds = backgrounds
                    altValues = alternatives
                    altPointerId = pointerId
                    selectAlt(0)
                } catch (e: WindowManager.BadTokenException) {
                    Log.e("KB", "alt popup BadTokenException", e)
                    try {
                        popup?.dismiss()
                    } catch (_: Throwable) {
                    }
                    dismissAltPopup()
                } catch (t: Throwable) {
                    Log.e("KB", "alt popup failed", t)
                    try {
                        popup?.dismiss()
                    } catch (_: Throwable) {
                    }
                    dismissAltPopup()
                }
            }
        } catch (t: Throwable) {
            Log.e("KB", "alt popup post failed", t)
        }
    }

    /** Подсветка выбранного варианта: -1 гасит выделение. */
    private fun selectAlt(index: Int) {
        altSelectedIndex = index
        val buttons = altButtons ?: return
        val backgrounds = altBackgrounds ?: return
        for (i in buttons.indices) {
            val pair = backgrounds[i]
            buttons[i].background = if (i == index) pair.second else pair.first
        }
    }

    /**
     * Выбор варианта по координатам пальца.
     *
     * Палец в полосе панели — подсвечивается вариант под ним; выше панели —
     * выбор гаснет; ниже (на клавише) — прежний выбор остаётся.
     */
    fun updateAltSelection(rawX: Float, rawY: Float) {
        val row = altRow ?: return
        val buttons = altButtons ?: return
        if (altPopup == null) return
        row.getLocationOnScreen(altLocation)
        val rowTop = altLocation[1]
        if (rawY < rowTop) {
            selectAlt(-1)
            return
        }
        if (rawY >= rowTop + row.height) return
        var found = -1
        for (i in buttons.indices) {
            val button = buttons[i]
            button.getLocationOnScreen(altLocation)
            if (rawX >= altLocation[0] && rawX < altLocation[0] + button.width) {
                found = i
                break
            }
        }
        selectAlt(found)
    }

    /**
     * Отпускание: панель закрывается и отдаёт выбранный вариант.
     * Выбранного нет (палец ушёл выше панели) — null, набранная буква остаётся.
     */
    fun commitAltSelection(): String? {
        val index = altSelectedIndex
        val values = altValues
        val selected = if (index >= 0 && values != null && index < values.size) {
            values[index]
        } else {
            null
        }
        dismissAltPopup()
        return selected
    }

    /**
     * Окно без системных анимаций: animationStyle = 0 убирает анимацию появления
     * и исчезновения, поэтому панель вариантов показывается и пропадает мгновенно.
     */
    private fun createPopupWindow(content: View): PopupWindow =
        PopupWindow(
            content,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            false
        ).apply {
            isOutsideTouchable = false
            isFocusable = false
            animationStyle = 0
        }

    /**
     * Окно пузыря: на всё окно клавиатуры, без анимаций и без касаний —
     * пустое место контейнера прозрачно для пальца, клавиши работают как обычно.
     */
    private fun createBubbleWindow(container: FrameLayout): PopupWindow =
        PopupWindow(
            container,
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT,
            false
        ).apply {
            isOutsideTouchable = false
            isFocusable = false
            isTouchable = false
            animationStyle = 0
        }

    /**
     * Контейнер пузыря: создаётся один раз, дальше только переиспользуется.
     *
     * Пузырь добавляется с явными параметрами WRAP_CONTENT: у FrameLayout
     * параметры по умолчанию MATCH_PARENT, и пузырь растянулся бы на всё
     * окно клавиатуры вместо размера своей буквы.
     */
    private fun bubbleContainerView(): FrameLayout {
        val existing = bubbleContainer
        if (existing != null) return existing
        val created = FrameLayout(service)
        created.clipChildren = false
        created.clipToPadding = false
        created.addView(
            bubble(),
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.START
            )
        )
        bubbleContainer = created
        return created
    }

    /**
     * Оформление пузыря и меню альтернатив по теме.
     *
     * Вызывается при показе клавиатуры: если пузырь уже показан, он
     * перекрашивается на новую тему. Ничего не перемещается — пузырь
     * остаётся ровно над той клавишей, над которой показан.
     */
    fun refreshTheme() {
        try {
            val bubble = bubbleView ?: return
            applyPopupSize(bubble)
            applyBubbleTheme(bubble)
        } catch (t: Throwable) {
            Log.e("KB", "refreshTheme failed", t)
        }
    }

    /** Пузырь: текст клавиши в оформленной темы рамке. */
    private fun bubble(): TextView {
        val existing = bubbleView
        if (existing != null) return existing
        val created = TextView(service)
        applyPopupSize(created)
        applyBubbleTheme(created)
        bubbleView = created
        return created
    }

    /** Цвета и шрифт пузыря: по теме, без анимаций и перемещений. */
    private fun applyBubbleTheme(bubble: TextView) {
        bubble.setTextColor(service.styler.popupTextColor())
        bubble.typeface = service.styler.themeTypeface()
        bubble.background = service.styler.makePopupBackground()
        // Пузырь висит над клавиатурой: лёгкая тень отделяет его от ключей.
        bubble.elevation = service.dp(KeyPopupTuning.POPUP_ELEVATION_DP).toFloat()
    }

    /**
     * Считает позицию пузыря над клавишей. Координаты — в системе координат окна
     * клавиатуры: окно пузыря позиционируется относительно окна, в котором показано.
     */
    private fun computeBubblePosition(button: Button, bubble: TextView): Boolean {
        bubble.measure(
            View.MeasureSpec.UNSPECIFIED,
            View.MeasureSpec.UNSPECIFIED
        )
        val popupWidth = bubble.measuredWidth
        val popupHeight = bubble.measuredHeight
        if (popupWidth <= 0 || popupHeight <= 0) return false
        val root = button.rootView ?: return false
        button.getLocationInWindow(locationBuffer)
        val rootWidth = if (root.width > 0) {
            root.width
        } else {
            service.resources.displayMetrics.widthPixels
        }
        val minX = service.dp(4)
        val maxX = (rootWidth - popupWidth - service.dp(4)).coerceAtLeast(minX)
        bubbleX = (locationBuffer[0] + (button.width - popupWidth) / 2)
            .coerceIn(minX, maxX)
        val minY = service.dp(2)
        bubbleY = (locationBuffer[1] - popupHeight - service.dp(8)).coerceAtLeast(minY)
        return true
    }

    /** Применяет выбранный в настройках размер пузыря и масштаб шрифта темы. */
    private fun applyPopupSize(textView: TextView) {
        val textSp: Float
        val padHorizontal: Int
        val padVertical: Int
        when (service.popupSize) {
            KeyboardPopupSizes.SMALL -> {
                textSp = 20f
                padHorizontal = service.dp(12)
                padVertical = service.dp(6)
            }
            KeyboardPopupSizes.LARGE -> {
                textSp = 36f
                padHorizontal = service.dp(20)
                padVertical = service.dp(10)
            }
            else -> {
                textSp = 28f
                padHorizontal = service.dp(16)
                padVertical = service.dp(8)
            }
        }
        val scale = service.keyboardTheme.font.sizeScale.coerceIn(0.5f, 2f)
        textView.setTextSize(TypedValue.COMPLEX_UNIT_SP, textSp * scale)
        textView.setPadding(padHorizontal, padVertical, padHorizontal, padVertical)
    }
}
