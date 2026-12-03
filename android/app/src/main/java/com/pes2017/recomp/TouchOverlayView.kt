package com.pes2017.recomp

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.os.SystemClock
import android.util.AttributeSet
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * The on-screen pad: what it looks like, what a finger on it means, and the
 * editor that lets the player move it about.
 */
class TouchOverlayView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    private val prefs by lazy { Prefs(context) }

    var layout: ControlLayout = ControlLayout.defaults()
        set(value) {
            field = value
            releaseEverything()
            invalidate()
        }

    var onSelectionChanged: ((ControlElement?) -> Unit)? = null
    var onLayoutEdited: (() -> Unit)? = null

    var editing: Boolean = false
        set(value) {
            if (field == value) return
            field = value
            releaseEverything()
            selected = if (value) selected else null
            invalidate()
        }

    var selected: ControlElement? = null
        private set

    var playStation: Boolean = true
        set(value) {
            if (field == value) return
            field = value
            invalidate()
        }

    var snapToGrid: Boolean = false

    private val density = resources.displayMetrics.density

    private val claims = HashMap<Int, ControlElement>()
    private val stickPositions = HashMap<String, FloatArray>()
    private val held = HashSet<String>()
    private val toggled = HashSet<String>()
    private var lookPointer = -1
    private var lookLastX = 0f
    private var lookLastY = 0f

    // ---- football pad: floating stick, swipe variants, menu mode -------------
    private val stickTarget = HashMap<String, FloatArray>()
    private val stickOrigin = HashMap<String, FloatArray>()
    private val swiped = HashSet<String>()
    private val downY = HashMap<Int, Float>()
    private var easing = false
    private var lastEaseMs = 0L

    /** Menu mode (football pad): drag scrolls, tap confirms, big Back / OK / Start / Select keys. */
    var menuMode: Boolean = true
        set(value) {
            if (field == value) return
            field = value
            releaseEverything()
            invalidate()
        }

    /** Automatic Attack/Defense context inferred from player actions (no manual toggle chip). */
    private var autoDefending: Boolean = false
        set(value) {
            if (field == value) return
            field = value
            invalidate()
        }

    private val footballPad get() = layout.preset == ControlLayout.PRESET_FOOTBALL
    private val menuActive get() = menuMode && footballPad && !editing

    private class MenuKey(val label: String, val bit: Int, val xFrac: Float, val yFrac: Float, val sizeDp: Float)
    private val menuKeys = listOf(
        MenuKey("BACK", NativeBridge.B, 0.09f, 0.84f, 76f),
        MenuKey("OK", NativeBridge.A, 0.91f, 0.84f, 76f),
        MenuKey("LB", NativeBridge.LB, 0.08f, 0.20f, 54f),
        MenuKey("RB", NativeBridge.RB, 0.92f, 0.20f, 54f),
        MenuKey("X", NativeBridge.X, 0.78f, 0.88f, 52f),
        MenuKey("Y", NativeBridge.Y, 0.91f, 0.60f, 52f),
        MenuKey("SELECT", NativeBridge.BACK, 0.36f, 0.78f, 56f),
        MenuKey("START", NativeBridge.START, 0.64f, 0.78f, 56f),
    )
    private val menuHeld = HashMap<Int, MenuKey>()
    private val menuLatched = HashSet<MenuKey>()
    private val menuPressedAt = HashMap<Int, Long>()
    private var menuPulse = 0
    private var menuDragId = -1
    private var menuAnchorX = 0f
    private var menuAnchorY = 0f
    private var menuDownTime = 0L
    private var menuMoved = false
    private val chip = RectF()

    private val footballPrefs = context.getSharedPreferences("pes17_football", Context.MODE_PRIVATE)
    var swapShootPass: Boolean = footballPrefs.getBoolean("swap_shoot_pass", false)
        set(value) { field = value; footballPrefs.edit().putBoolean("swap_shoot_pass", value).apply() }

    private val swipedDown = HashSet<String>()
    private val pressedAt = HashMap<Int, Long>()
    private var padPulse = 0
    private var dashPointer = -1
    private var stickDownT = 0L
    private var stickDownX = 0f
    private var stickDownY = 0f
    private var stickMaxMove = 0f

    // Periodic re-push while START/SELECT are held/latched so slow cutscenes never drop them.
    private val menuKeepAlive = object : Runnable {
        override fun run() {
            if (!footballPad) return
            val activeInPlay = held.contains("start") || held.contains("back")
            val activeInMenu = menuHeld.values.any { it.bit == NativeBridge.START || it.bit == NativeBridge.BACK } ||
                menuLatched.any { it.bit == NativeBridge.START || it.bit == NativeBridge.BACK }
            if (activeInPlay || activeInMenu) {
                pushState()
                postDelayed(this, 50L)
            }
        }
    }

    private fun startMenuKeepAlive() {
        removeCallbacks(menuKeepAlive)
        postDelayed(menuKeepAlive, 50L)
    }

    // Dribbling skills with Left Stick combo support.
    private val heading = floatArrayOf(1f, 0f)
    private var skillSteps: List<Step>? = null
    private var skillIdx = -1
    private var skillHeading = floatArrayOf(1f, 0f)
    private var skillRs: FloatArray? = null
    private var skillLs: FloatArray? = null
    private var skillBtn = 0
    private var skillFlashText = ""
    private var skillFlashUntil = 0L
    private val recognizer = SkillRecognizer(
        this,
        resources.displayMetrics.density,
        { heading },
        { stickTarget["stick"] ?: stickPositions["stick"] },
    ) { playSkill(it) }
    private val skillAdvance = Runnable { nextSkillStep() }

    private var dpadPointer = -1
    private val dpadBits = HashMap<String, Int>()
    private var dpadClear: Runnable? = null

    private var pendingPush = false
    private var macroFlushScheduled = false
    private val macroFlush = object : Runnable {
        override fun run() {
            if (Macro.playing) {
                postDelayed(this, MACRO_FLUSH_MS)
                return
            }
            macroFlushScheduled = false
            if (pendingPush) {
                pushState()
                invalidate()
            }
        }
    }

    // ---- editing -----------------------------------------------------------
    private var dragPointer = -1
    private var dragElement: ControlElement? = null
    private var dragOffsetX = 0f
    private var dragOffsetY = 0f
    private var dragMoved = false
    private var pinchStartDistance = 0f
    private var pinchStartSize = 0f
    private var pinching = false

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f * density
    }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        isFakeBoldText = true
    }
    private val subText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        isFakeBoldText = true
    }
    private val highlightPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }
    private val notchPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }
    private val dimplePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val dashed = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f * density
        pathEffect = DashPathEffect(floatArrayOf(10f * density, 8f * density), 0f)
    }
    private val path = Path()
    private val box = RectF()
    private val tempRect = RectF()

    init {
        isFocusable = false
        isClickable = false
        setWillNotDraw(false)
    }

    // ---- geometry ----------------------------------------------------------

    private fun centreX(element: ControlElement) = stickOrigin[element.id]?.get(0) ?: (element.xFrac * width)
    private fun centreY(element: ControlElement) = stickOrigin[element.id]?.get(1) ?: (element.yFrac * height)
    private fun radius(element: ControlElement) = element.sizeDp * density * 0.5f

    private fun rectOf(element: ControlElement, into: RectF) {
        val halfWidth = element.sizeDp * density * 0.5f
        val halfHeight = halfWidth * 0.62f
        into.set(
            centreX(element) - halfWidth, centreY(element) - halfHeight,
            centreX(element) + halfWidth, centreY(element) + halfHeight,
        )
    }

    private fun hit(element: ControlElement, x: Float, y: Float): Boolean {
        if (element.kind == ControlKind.LOOK) {
            rectOf(element, box)
            return box.contains(x, y)
        }
        val slack = TOUCH_SLACK_DP * density
        return hypot(x - centreX(element), y - centreY(element)) <= radius(element) + slack
    }

    private fun elementAt(x: Float, y: Float, includeHidden: Boolean = false): ControlElement? {
        var best: ControlElement? = null
        var bestReach = Float.MAX_VALUE
        for (element in layout.elements) {
            if (element.kind == ControlKind.LOOK) continue
            if (!element.visible && !includeHidden) continue
            val reach = touchShare(element, x, y) ?: continue
            if (reach < bestReach) {
                bestReach = reach
                best = element
            }
        }
        if (best != null) return best
        for (element in layout.elements) {
            if (element.kind != ControlKind.LOOK) continue
            if (!element.visible && !includeHidden) continue
            if (hit(element, x, y)) return element
        }
        return null
    }

    private fun touchShare(element: ControlElement, x: Float, y: Float): Float? {
        val reach = radius(element) + TOUCH_SLACK_DP * density
        val distance = hypot(x - centreX(element), y - centreY(element))
        if (distance > reach) return null
        return distance / reach
    }

    // ---- the state the guest sees -------------------------------------------

    private fun pushState() {
        if (menuActive) { pushMenu(); return }
        var buttons = 0
        var leftTrigger = 0
        var rightTrigger = 0
        var leftX = 0f
        var leftY = 0f
        var rightX = 0f
        var rightY = 0f

        for (element in layout.elements) {
            if (!element.visible) continue
            val on = held.contains(element.id) || toggled.contains(element.id)
            when (element.kind) {
                ControlKind.BUTTON -> if (on) {
                    buttons = buttons or bitsFor(element)
                    if (footballPad && element.id == "b" && !autoDefending && swipedDown.contains("b")) {
                        rightTrigger = 255
                    }
                }
                ControlKind.TRIGGER -> if (on) {
                    if (element.value == 0) leftTrigger = 255 else rightTrigger = 255
                }
                ControlKind.STICK -> {
                    val position = stickPositions[element.id]
                    if (position != null) {
                        if (element.value == 0) {
                            leftX += position[0]
                            leftY += position[1]
                        } else {
                            rightX += position[0]
                            rightY += position[1]
                        }
                    }
                }
                ControlKind.LOOK -> Unit
                ControlKind.DPAD -> buttons = buttons or (dpadBits[element.id] ?: 0)
            }
        }
        buttons = buttons or padPulse
        if (skillSteps != null) {
            skillRs?.let { rightX = it[0]; rightY = it[1] }
            skillLs?.let { leftX = it[0]; leftY = it[1] }
            buttons = (buttons and NativeBridge.RB.inv()) or skillBtn
        }
        if (swapShootPass) {
            val a = buttons and NativeBridge.A != 0
            val x = buttons and NativeBridge.X != 0
            buttons = buttons and (NativeBridge.A or NativeBridge.X).inv()
            if (a) buttons = buttons or NativeBridge.X
            if (x) buttons = buttons or NativeBridge.A
        }
        if (Macro.playing) {
            pendingPush = true
            scheduleMacroFlush()
            return
        }
        pendingPush = false
        val lx = leftX.coerceIn(-1f, 1f); val ly = leftY.coerceIn(-1f, 1f)
        val rx = rightX.coerceIn(-1f, 1f); val ry = rightY.coerceIn(-1f, 1f)
        Macro.record(Macro.TOUCH, buttons, leftTrigger, rightTrigger, lx, ly, rx, ry)
        NativeBridge.nativeTouchState(buttons, leftTrigger, rightTrigger, lx, ly, rx, ry)
    }

    private fun scheduleMacroFlush() {
        if (macroFlushScheduled) return
        macroFlushScheduled = true
        postDelayed(macroFlush, MACRO_FLUSH_MS)
    }

    fun releaseEverything() {
        stopSkill()
        removeCallbacks(menuKeepAlive)
        swipedDown.clear()
        pressedAt.clear()
        padPulse = 0
        claims.clear()
        stickPositions.clear()
        stickTarget.clear()
        stickOrigin.clear()
        swiped.clear()
        downY.clear()
        easing = false
        menuHeld.clear()
        menuLatched.clear()
        menuPressedAt.clear()
        menuDragId = -1
        menuPulse = 0
        held.clear()
        clearDpad()
        if (editing) toggled.clear()
        lookPointer = -1
        if (NativeBridge.isLoaded()) {
            NativeBridge.nativeLookEnd()
            pushState()
        }
        invalidate()
    }

    // ---- touches --------------------------------------------------------------

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (editing) return editTouch(event)
        if (footballPad && (event.actionMasked == MotionEvent.ACTION_DOWN ||
                event.actionMasked == MotionEvent.ACTION_POINTER_DOWN)
        ) {
            val i = event.actionIndex
            val cx = event.getX(i); val cy = event.getY(i)
            chipRect()
            if (chip.contains(cx, cy)) {
                triggerHaptic()
                menuMode = !menuMode
                return true
            }
        }
        if (menuActive) return menuTouch(event)
        return playTouch(event)
    }

    private fun playTouch(event: MotionEvent): Boolean {
        var changed = false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                val index = event.actionIndex
                changed = press(event.getPointerId(index), event.getX(index), event.getY(index))
            }

            MotionEvent.ACTION_MOVE -> {
                for (index in 0 until event.pointerCount) {
                    val id = event.getPointerId(index)
                    val x = event.getX(index)
                    val y = event.getY(index)
                    if (id == lookPointer) {
                        for (h in 0 until event.historySize) {
                            sendLook(event.getHistoricalX(index, h), event.getHistoricalY(index, h))
                        }
                        sendLook(x, y)
                        continue
                    }
                    val element = claims[id] ?: continue
                    when (element.kind) {
                        ControlKind.STICK -> { moveStick(element, x, y); changed = true }
                        ControlKind.DPAD -> if (id == dpadPointer && moveDpad(element, x, y)) changed = true
                        ControlKind.BUTTON -> {
                            if (buttonSwipe(element, id, y)) changed = true
                            if (footballPad && id == dashPointer) {
                                for (h in 0 until event.historySize) {
                                    recognizer.move(event.getHistoricalX(index, h), event.getHistoricalY(index, h))
                                }
                                recognizer.move(x, y)
                            }
                        }
                        else -> Unit
                    }
                }
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                val index = event.actionIndex
                changed = release(event.getPointerId(index))
            }

            MotionEvent.ACTION_CANCEL -> {
                releaseEverything()
                return true
            }
        }
        if (changed) {
            pushState()
            invalidate()
        }
        return true
    }

    private fun triggerHaptic() {
        if (!prefs.vibration) return
        try {
            performHapticFeedback(
                HapticFeedbackConstants.VIRTUAL_KEY,
                HapticFeedbackConstants.FLAG_IGNORE_GLOBAL_SETTING,
            )
        } catch (_: Throwable) {}
    }

    private fun press(pointerId: Int, x: Float, y: Float): Boolean {
        var found = elementAt(x, y)
        val floater = if (footballPad) layout.elements.firstOrNull {
            it.kind == ControlKind.STICK && it.value == 0 && it.visible
        } else null
        if (floater != null) {
            val free = !claims.containsValue(floater)
            if (free && x < width * 0.5f && (found == null || found === floater || found.kind == ControlKind.LOOK)) {
                stickOrigin[floater.id] = floatArrayOf(x, y)
                stickPositions[floater.id] = floatArrayOf(0f, 0f)
                stickTarget[floater.id] = floatArrayOf(0f, 0f)
                found = floater
            } else if (!free && found === floater) {
                return false
            }
        }
        val element = found ?: return false
        if (element.kind == ControlKind.LOOK) {
            lookPointer = pointerId
            lookLastX = x
            lookLastY = y
            return false
        }
        if (element.kind == ControlKind.DPAD && dpadPointer != -1) return false
        triggerHaptic()
        claims[pointerId] = element
        downY[pointerId] = y
        pressedAt[pointerId] = SystemClock.uptimeMillis()
        if (footballPad && element.kind == ControlKind.BUTTON) {
            if (element.id == "rb") {
                dashPointer = pointerId
                recognizer.down(x, y)
            } else if (element.id == "start" || element.id == "back") {
                startMenuKeepAlive()
            }
        }
        if (element.kind == ControlKind.STICK) {
            stickDownT = SystemClock.uptimeMillis(); stickDownX = x; stickDownY = y; stickMaxMove = 0f
        }
        when (element.kind) {
            ControlKind.STICK -> moveStick(element, x, y)
            ControlKind.BUTTON, ControlKind.TRIGGER -> {
                if (element.toggle) {
                    if (!toggled.remove(element.id)) toggled.add(element.id)
                } else {
                    held.add(element.id)
                }
            }
            ControlKind.DPAD -> {
                dpadPointer = pointerId
                cancelDpadClear()
                moveDpad(element, x, y)
            }
            ControlKind.LOOK -> Unit
        }
        return true
    }

    private fun release(pointerId: Int): Boolean {
        if (pointerId == lookPointer) {
            lookPointer = -1
            NativeBridge.nativeLookEnd()
            return false
        }
        val element = claims.remove(pointerId) ?: return false
        downY.remove(pointerId)
        when (element.kind) {
            ControlKind.STICK -> {
                if (stickTarget.containsKey(element.id)) {
                    if (footballPad && !menuActive &&
                        SystemClock.uptimeMillis() - stickDownT < 220L && stickMaxMove < 18f * density
                    ) {
                        pulsePad(NativeBridge.LB, 140L)
                        autoDefending = true
                    }
                    stickTarget[element.id] = floatArrayOf(0f, 0f)
                    startEase()
                } else {
                    stickPositions.remove(element.id)
                }
            }
            ControlKind.DPAD -> return releaseDpad(element)
            else -> {
                if (footballPad && pointerId == dashPointer) { dashPointer = -1; recognizer.up() }
                val since = SystemClock.uptimeMillis() - (pressedAt.remove(pointerId) ?: 0L)
                // Auto-context inference from completed button gestures.
                if (footballPad) updateAutoContextOnRelease(element, since)

                val minHold = if (element.id == "start" || element.id == "back") 480L else 95L
                if (footballPad && element.kind == ControlKind.BUTTON && since < minHold) {
                    val id = element.id
                    postDelayed({
                        if (claims.values.none { it.id == id }) {
                            held.remove(id)
                            swiped.remove(id)
                            swipedDown.remove(id)
                            pushState()
                            invalidate()
                        }
                    }, minHold - since)
                } else {
                    swiped.remove(element.id)
                    swipedDown.remove(element.id)
                    held.remove(element.id)
                }
            }
        }
        return true
    }

    private fun updateAutoContextOnRelease(e: ControlElement, holdMs: Long) {
        val up = swiped.contains(e.id)
        val dn = swipedDown.contains(e.id)
        when (e.id) {
            "b" -> {
                if (!autoDefending) {
                    // Shoot / Chip / Finesse keeps Attack context.
                    autoDefending = false
                } else {
                    // In Defense: Swipe up = Shoot (switches to ATK), Tap = Slide (stays DEF).
                    if (up) autoDefending = false
                }
            }
            "y" -> {
                if (!autoDefending) {
                    // In Attack: Swipe down = Switch (switches to DEF).
                    if (dn) autoDefending = true
                } else {
                    // In Defense: Swipe up = Through (switches to ATK).
                    if (up) autoDefending = false
                }
            }
            "a" -> {
                if (!autoDefending) {
                    // Holding Press for > 280ms indicates defending.
                    if (!up && !dn && holdMs >= 280L) autoDefending = true
                } else {
                    // In Defense: Swipe down = Pass (switches to ATK).
                    if (dn) autoDefending = false
                }
            }
        }
    }

    private fun moveDpad(element: ControlElement, x: Float, y: Float): Boolean {
        val dx = x - centreX(element)
        val dy = y - centreY(element)
        if (hypot(dx, dy) > radius(element)) return false
        val bit = dpadBitFor(dx, dy, radius(element))
        if (bit == (dpadBits[element.id] ?: 0)) return false
        if (bit == 0) dpadBits.remove(element.id) else dpadBits[element.id] = bit
        return true
    }

    private fun releaseDpad(element: ControlElement): Boolean {
        dpadPointer = -1
        if (dpadBits[element.id] == null) return false
        cancelDpadClear()
        val clear = Runnable {
            dpadBits.remove(element.id)
            dpadClear = null
            if (NativeBridge.isLoaded()) pushState()
            invalidate()
        }
        dpadClear = clear
        postDelayed(clear, DPAD_HOLD_MS)
        return true
    }

    private fun clearDpad() {
        cancelDpadClear()
        dpadBits.clear()
        dpadPointer = -1
    }

    private fun cancelDpadClear() {
        dpadClear?.let { removeCallbacks(it) }
        dpadClear = null
    }

    private fun sendLook(x: Float, y: Float) {
        val dx = x - lookLastX
        val dy = y - lookLastY
        lookLastX = x
        lookLastY = y
        if (dx != 0f || dy != 0f) NativeBridge.nativeLookDelta(dx, dy)
    }

    // ---- football pad: dynamic button variants, pulses, skills ----------------

    private fun useDef(e: ControlElement) = autoDefending && e.defCaption.isNotEmpty()

    private fun upBits(e: ControlElement) = if (useDef(e)) e.defSwipeValue else e.swipeValue

    private fun downBits(e: ControlElement) = if (useDef(e)) e.defSwipeDownValue else e.swipeDownValue

    private fun bitsFor(e: ControlElement): Int {
        if (swiped.contains(e.id)) {
            val v = upBits(e)
            if (v != 0) return v
        }
        if (swipedDown.contains(e.id)) {
            val v = downBits(e)
            if (v != 0) return v
        }
        return if (useDef(e) && e.defValue != 0) e.defValue else e.value
    }

    private fun buttonSwipe(e: ControlElement, pointerId: Int, y: Float): Boolean {
        if (swiped.contains(e.id) || swipedDown.contains(e.id)) return false
        val from = downY[pointerId] ?: return false
        val limit = SWIPE_DP * density
        if (upBits(e) != 0 && from - y > limit) { swiped.add(e.id); triggerHaptic(); return true }
        if (downBits(e) != 0 && y - from > limit) { swipedDown.add(e.id); triggerHaptic(); return true }
        return false
    }

    private fun pulsePad(bit: Int, ms: Long) {
        padPulse = padPulse or bit
        pushState()
        postDelayed({ padPulse = padPulse and bit.inv(); pushState() }, ms)
    }

    private fun skillVector(octant: Int): FloatArray {
        val f = Rel.FWD[octant]; val r = Rel.RGT[octant]
        val hx = skillHeading[0]; val hy = skillHeading[1]
        return floatArrayOf((hx * f + hy * r).coerceIn(-1f, 1f), (hy * f - hx * r).coerceIn(-1f, 1f))
    }

    private fun playSkill(skill: Skill) {
        if (menuActive || editing) return
        autoDefending = false
        removeCallbacks(skillAdvance)
        skillHeading = heading.copyOf()
        skillSteps = skill.steps
        skillIdx = -1
        skillFlashText = skill.name
        skillFlashUntil = SystemClock.uptimeMillis() + 1200L
        triggerHaptic()
        nextSkillStep()
        postInvalidateDelayed(1250L)
        invalidate()
    }

    private fun nextSkillStep() {
        val steps = skillSteps ?: return
        skillIdx++
        if (skillIdx >= steps.size) {
            skillSteps = null; skillRs = null; skillLs = null; skillBtn = 0
            pushState()
            return
        }
        val s = steps[skillIdx]
        skillRs = if (s.rs == Rel.NONE) null else skillVector(s.rs)
        skillLs = when (s.ls) {
            Rel.KEEP -> null
            Rel.NONE -> floatArrayOf(0f, 0f)
            else -> skillVector(s.ls)
        }
        skillBtn = s.btn
        pushState()
        postDelayed(skillAdvance, s.ms)
    }

    private fun stopSkill() {
        removeCallbacks(skillAdvance)
        skillSteps = null; skillRs = null; skillLs = null; skillBtn = 0
        recognizer.cancel()
        dashPointer = -1
    }

    private fun moveStick(element: ControlElement, x: Float, y: Float) {
        val r = radius(element)
        if (!stickTarget.containsKey(element.id)) {
            var dx = (x - centreX(element)) / r
            var dy = -(y - centreY(element)) / r
            val length = hypot(dx, dy)
            if (length > 1f) { dx /= length; dy /= length }
            stickPositions[element.id] = floatArrayOf(dx, dy)
            return
        }
        var dx = x - centreX(element)
        var dy = y - centreY(element)
        var dist = hypot(dx, dy)
        val tether = r * TETHER
        if (dist > tether) {
            val origin = stickOrigin[element.id]
            if (origin != null) {
                val k = (dist - tether) / dist
                origin[0] += dx * k
                origin[1] += dy * k
                dx = x - origin[0]
                dy = y - origin[1]
                dist = hypot(dx, dy)
            }
        }
        var nx = dx / r
        var ny = -dy / r
        val len = min(1f, hypot(nx, ny))
        stickMaxMove = max(stickMaxMove, hypot(x - stickDownX, y - stickDownY))
        if (len >= 0.30f) {
            val m = hypot(nx, ny)
            heading[0] = nx / m
            heading[1] = ny / m
        }
        if (len < STICK_DEAD) {
            nx = 0f; ny = 0f
        } else {
            val scaled = ((len - STICK_DEAD) / (1f - STICK_DEAD)).pow(STICK_CURVE)
            val norm = hypot(nx, ny)
            nx = nx / norm * scaled
            ny = ny / norm * scaled
        }
        stickTarget[element.id] = floatArrayOf(nx, ny)
        if (footballPad) recognizer.onStickMove(nx, ny)
        startEase()
    }

    private fun startEase() {
        if (easing) return
        easing = true
        lastEaseMs = SystemClock.uptimeMillis()
        postOnAnimation(easeTick)
    }

    private val easeTick = object : Runnable {
        override fun run() {
            val now = SystemClock.uptimeMillis()
            val dt = ((now - lastEaseMs).coerceIn(4L, 50L)) / 1000f
            lastEaseMs = now
            val alpha = 1f - exp(-dt * 28f)

            var moving = false
            val finished = ArrayList<String>()
            for ((id, target) in stickTarget) {
                val current = stickPositions.getOrPut(id) { floatArrayOf(0f, 0f) }
                current[0] += (target[0] - current[0]) * alpha
                current[1] += (target[1] - current[1]) * alpha
                if (abs(target[0] - current[0]) < 0.004f && abs(target[1] - current[1]) < 0.004f) {
                    current[0] = target[0]
                    current[1] = target[1]
                    if (target[0] == 0f && target[1] == 0f && claims.values.none { it.id == id }) finished.add(id)
                } else {
                    moving = true
                }
            }
            for (id in finished) {
                stickTarget.remove(id)
                stickPositions.remove(id)
                stickOrigin.remove(id)
            }
            pushState()
            invalidate()
            if (moving || stickTarget.isNotEmpty()) {
                postOnAnimation(this)
            } else {
                easing = false
            }
        }
    }

    // ---- football pad: menu mode ----------------------------------------------

    private fun chipRect() {
        val halfW = 62f * density
        chip.set(width / 2f - halfW, 4f * density, width / 2f + halfW, 30f * density)
    }

    private fun menuKeyAt(x: Float, y: Float): MenuKey? {
        var best: MenuKey? = null
        var bestShare = Float.MAX_VALUE
        for (key in menuKeys) {
            val reach = key.sizeDp * density * 0.5f + TOUCH_SLACK_DP * density
            val d = hypot(x - key.xFrac * width, y - key.yFrac * height)
            if (d <= reach && d / reach < bestShare) { bestShare = d / reach; best = key }
        }
        return best
    }

    private fun menuTouch(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                val i = event.actionIndex
                val id = event.getPointerId(i)
                val x = event.getX(i)
                val y = event.getY(i)
                val key = menuKeyAt(x, y)
                if (key != null) {
                    triggerHaptic()
                    menuHeld[id] = key
                    menuPressedAt[id] = SystemClock.uptimeMillis()
                    if (key.bit == NativeBridge.START || key.bit == NativeBridge.BACK) {
                        startMenuKeepAlive()
                    }
                } else if (menuDragId == -1) {
                    menuDragId = id
                    menuAnchorX = x
                    menuAnchorY = y
                    menuDownTime = SystemClock.uptimeMillis()
                    menuMoved = false
                }
            }
            MotionEvent.ACTION_MOVE -> for (i in 0 until event.pointerCount) {
                if (event.getPointerId(i) != menuDragId) continue
                val dx = event.getX(i) - menuAnchorX
                val dy = event.getY(i) - menuAnchorY
                if (hypot(dx, dy) > 12f * density) menuMoved = true
                val step = MENU_STEP_DP * density
                if (abs(dx) > step || abs(dy) > step) {
                    val bit = if (abs(dx) > abs(dy)) {
                        if (dx > 0) NativeBridge.RIGHT else NativeBridge.LEFT
                    } else {
                        if (dy > 0) NativeBridge.DOWN else NativeBridge.UP
                    }
                    pulseMenu(bit, 55L)
                    menuAnchorX = event.getX(i)
                    menuAnchorY = event.getY(i)
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                val id = event.getPointerId(event.actionIndex)
                val key = menuHeld.remove(id)
                val downAt = menuPressedAt.remove(id) ?: 0L
                if (key != null) {
                    val since = SystemClock.uptimeMillis() - downAt
                    val minHold = if (key.bit == NativeBridge.START || key.bit == NativeBridge.BACK) 480L else 100L
                    if (since < minHold) {
                        menuLatched.add(key)
                        if (key.bit == NativeBridge.START || key.bit == NativeBridge.BACK) startMenuKeepAlive()
                        postDelayed({
                            menuLatched.remove(key)
                            pushMenu()
                            invalidate()
                        }, minHold - since)
                    }
                } else if (id == menuDragId) {
                    menuDragId = -1
                    if (!menuMoved && SystemClock.uptimeMillis() - menuDownTime < 280L) {
                        triggerHaptic()
                        pulseMenu(NativeBridge.A, 90L)
                    }
                }
            }
            MotionEvent.ACTION_CANCEL -> { releaseEverything(); return true }
        }
        pushMenu()
        invalidate()
        return true
    }

    private fun pulseMenu(bit: Int, ms: Long) {
        menuPulse = menuPulse or bit
        pushMenu()
        postDelayed({ menuPulse = menuPulse and bit.inv(); pushMenu() }, ms)
    }

    private fun pushMenu() {
        if (!NativeBridge.isLoaded()) return
        var buttons = menuPulse
        for (key in menuHeld.values) buttons = buttons or key.bit
        for (key in menuLatched) buttons = buttons or key.bit
        NativeBridge.nativeTouchState(buttons, 0, 0, 0f, 0f, 0f, 0f)
    }

    // ---- editing ----------------------------------------------------------------

    fun select(element: ControlElement?) {
        selected = element
        onSelectionChanged?.invoke(element)
        invalidate()
    }

    private fun editTouch(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val x = event.x
                val y = event.y
                val element = elementAt(x, y, includeHidden = true)
                if (element != null) {
                    select(element)
                    dragPointer = event.getPointerId(0)
                    dragElement = element
                    dragOffsetX = centreX(element) - x
                    dragOffsetY = centreY(element) - y
                    dragMoved = false
                } else {
                    select(null)
                    dragElement = null
                    dragPointer = -1
                }
            }

            MotionEvent.ACTION_POINTER_DOWN -> {
                val element = dragElement ?: selected
                if (element != null && event.pointerCount == 2 && bothOn(element, event)) {
                    pinching = true
                    pinchStartDistance = max(1f, spread(event))
                    pinchStartSize = element.sizeDp
                }
            }

            MotionEvent.ACTION_MOVE -> {
                val element = dragElement ?: selected ?: return true
                if (pinching && event.pointerCount >= 2) {
                    val scale = spread(event) / pinchStartDistance
                    element.sizeDp = (pinchStartSize * scale)
                        .coerceIn(minimumSize(element), maximumSize(element))
                    dragMoved = true
                    onSelectionChanged?.invoke(element)
                    invalidate()
                    return true
                }
                val index = event.findPointerIndex(dragPointer)
                if (index < 0) return true
                var x = event.getX(index) + dragOffsetX
                var y = event.getY(index) + dragOffsetY
                if (snapToGrid) {
                    val step = 24f * density
                    x = (x / step).roundToInt() * step
                    y = (y / step).roundToInt() * step
                }
                val margin = 8f * density
                element.xFrac = (x.coerceIn(margin, width - margin)) / max(1, width)
                element.yFrac = (y.coerceIn(margin, height - margin)) / max(1, height)
                dragMoved = true
                invalidate()
            }

            MotionEvent.ACTION_POINTER_UP -> {
                if (event.pointerCount <= 2) pinching = false
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (dragMoved) {
                    (dragElement ?: selected)?.let { keepApart(it) }
                    onLayoutEdited?.invoke()
                }
                dragPointer = -1
                dragElement = null
                pinching = false
                dragMoved = false
            }
        }
        return true
    }

    fun keepApart(element: ControlElement) {
        if (width == 0 || height == 0 || element.kind == ControlKind.LOOK) return
        val gap = 14f * density
        val margin = 8f * density
        repeat(24) {
            var moved = false
            for (other in layout.elements) {
                if (other === element || !other.visible || other.kind == ControlKind.LOOK) continue
                val dx = centreX(element) - centreX(other)
                val dy = centreY(element) - centreY(other)
                val distance = hypot(dx, dy)
                val needed = radius(element) + radius(other) + gap
                if (distance >= needed) continue
                val ux = if (distance > 0.5f) dx / distance else if (centreX(element) > width / 2f) -1f else 1f
                val uy = if (distance > 0.5f) dy / distance else 0f
                val push = needed - distance
                val r = radius(element) + margin
                val x = (centreX(element) + ux * push).coerceIn(r, max(r, width - r))
                val y = (centreY(element) + uy * push).coerceIn(r, max(r, height - r))
                element.xFrac = x / width
                element.yFrac = y / height
                moved = true
            }
            if (!moved) {
                invalidate()
                return
            }
        }
        invalidate()
    }

    private fun minimumSize(element: ControlElement): Float = ControlLayout.sizeRange(element.kind).first
    private fun maximumSize(element: ControlElement): Float = ControlLayout.sizeRange(element.kind).second

    private fun bothOn(element: ControlElement, event: MotionEvent): Boolean {
        if (event.pointerCount < 2) return false
        for (index in 0 until 2) {
            if (!hit(element, event.getX(index), event.getY(index))) return false
        }
        return true
    }

    private fun spread(event: MotionEvent): Float {
        if (event.pointerCount < 2) return 1f
        return hypot(event.getX(0) - event.getX(1), event.getY(0) - event.getY(1))
    }

    // ---- drawing ------------------------------------------------------------------

    override fun onDraw(canvas: Canvas) {
        if (menuActive) {
            drawMenuKeys(canvas)
            drawChip(canvas)
            return
        }
        for (element in layout.elements) {
            if (!element.visible && !editing) continue
            val faded = editing && !element.visible
            val alpha = if (editing) max(0.28f, element.alpha) else element.alpha
            when (element.kind) {
                ControlKind.LOOK -> drawLook(canvas, element, faded)
                ControlKind.STICK -> drawStick(canvas, element, alpha, faded)
                ControlKind.DPAD -> drawDpad(canvas, element, alpha, faded)
                ControlKind.BUTTON, ControlKind.TRIGGER -> drawButton(canvas, element, alpha, faded)
            }
            if (editing && element === selected && element.kind != ControlKind.DPAD) {
                drawSelection(canvas, element)
            }
        }
        if (footballPad && !editing) drawChip(canvas)
    }

    private fun drawChip(canvas: Canvas) {
        chipRect()
        fill.color = if (menuMode) Color.argb(200, 29, 78, 216) else Color.argb(170, 22, 101, 52)
        canvas.drawRoundRect(chip, chip.height() / 2f, chip.height() / 2f, fill)
        text.color = Color.WHITE
        text.textSize = 10.5f * density
        canvas.drawText(
            if (menuMode) "MENU MODE" else "MATCH MODE",
            chip.centerX(), chip.centerY() - (text.descent() + text.ascent()) * 0.5f, text,
        )
        if (!menuMode) {
            val left = skillFlashUntil - SystemClock.uptimeMillis()
            if (left > 0 && skillFlashText.isNotEmpty()) {
                text.color = Color.argb(minOf(255L, left / 2).toInt().coerceIn(0, 255), 255, 255, 255)
                text.textSize = 15f * density
                canvas.drawText(skillFlashText, width / 2f, 54f * density, text)
            }
        }
    }

    private fun drawMenuKeys(canvas: Canvas) {
        for (key in menuKeys) {
            val r = key.sizeDp * density * 0.5f
            val cx = key.xFrac * width
            val cy = key.yFrac * height
            val down = menuHeld.values.any { it === key } || menuLatched.contains(key)
            fill.color = Color.argb(if (down) 230 else 150, 30, 64, 140)
            canvas.drawCircle(cx, cy, if (down) r * 0.94f else r, fill)
            stroke.color = Color.argb(190, 255, 255, 255)
            stroke.strokeWidth = max(1.5f, 2f * density)
            canvas.drawCircle(cx, cy, r - stroke.strokeWidth * 0.5f, stroke)
            text.color = Color.WHITE
            text.textSize = r * (if (key.label.length > 3) 0.32f else 0.46f)
            canvas.drawText(key.label, cx, cy - (text.descent() + text.ascent()) * 0.5f, text)
        }
        subText.color = Color.argb(170, 255, 255, 255)
        subText.textSize = 11f * density
        canvas.drawText("Drag to move  \u2022  Tap to select", width / 2f, height * 0.5f, subText)
    }

    private fun drawCaptionButton(canvas: Canvas, element: ControlElement, alpha: Float, faded: Boolean) {
        val on = isOn(element)
        val r = radius(element) * (if (on) 0.94f else 1f)
        val cx = centreX(element)
        val cy = centreY(element)
        val fade = if (faded) 0.45f else 1f
        val def = useDef(element)
        val up = swiped.contains(element.id) && upBits(element) != 0
        val dn = swipedDown.contains(element.id) && downBits(element) != 0
        fill.color = Color.argb(
            ((if (on) alpha + 0.25f else alpha) * fade * 255).toInt().coerceIn(0, 255),
            if (def) 135 else 30, if (def) 42 else 110, if (def) 42 else 45,
        )
        canvas.drawCircle(cx, cy, r, fill)
        stroke.color = Color.argb((fade * 200).toInt().coerceIn(0, 255), 255, 255, 255)
        stroke.strokeWidth = max(1.5f, 2f * density)
        canvas.drawCircle(cx, cy, r - stroke.strokeWidth * 0.5f, stroke)

        val main = when {
            up -> if (def) element.defSwipeCaption else element.swipeCaption
            dn -> if (def) element.defSwipeDownCaption else element.swipeDownCaption
            def -> element.defCaption
            else -> element.caption
        }
        text.color = Color.argb((fade * 255).toInt().coerceIn(0, 255), 255, 255, 255)
        text.textSize = r * (if (main.length > 6) 0.26f else 0.34f)
        canvas.drawText(main, cx, cy - (text.descent() + text.ascent()) * 0.5f, text)
        subText.textSize = r * 0.2f
        subText.color = Color.argb((fade * 200).toInt().coerceIn(0, 255), 255, 255, 255)
        if (upBits(element) != 0) canvas.drawText("\u25B2", cx, cy - r * 0.62f, subText)
        if (downBits(element) != 0) canvas.drawText("\u25BC", cx, cy + r * 0.78f, subText)
    }

    private fun shade(alpha: Float, pressed: Boolean, faded: Boolean): Int {
        val a = (alpha * (if (faded) 0.45f else 1f) * 255).toInt().coerceIn(0, 255)
        return if (pressed) Color.argb(min(255, a + 70), 255, 255, 255)
        else Color.argb(a, 235, 238, 242)
    }

    private fun isOn(element: ControlElement): Boolean =
        held.contains(element.id) || toggled.contains(element.id)

    companion object {
        private const val DPAD_HOLD_MS = 50L
        private const val MACRO_FLUSH_MS = 50L
        private const val TOUCH_SLACK_DP = 6f

        private const val STICK_DEAD = 0.04f
        private const val STICK_CURVE = 1.25f
        private const val TETHER = 1.08f
        private const val SWIPE_DP = 32f
        private const val MENU_STEP_DP = 46f

        private val DPAD_KEYS = intArrayOf(
            NativeBridge.UP, NativeBridge.DOWN, NativeBridge.LEFT, NativeBridge.RIGHT,
        )

        private val DPAD_BITS =
            NativeBridge.UP or NativeBridge.DOWN or NativeBridge.LEFT or NativeBridge.RIGHT

        private const val COLOR_A = 0xFF107C10.toInt()
        private const val COLOR_A_GLOW = 0xFF22C55E.toInt()
        private const val COLOR_B = 0xFFB91C1C.toInt()
        private const val COLOR_B_GLOW = 0xFFEF4444.toInt()
        private const val COLOR_X = 0xFF1D4ED8.toInt()
        private const val COLOR_X_GLOW = 0xFF3B82F6.toInt()
        private const val COLOR_Y = 0xFFD97706.toInt()
        private const val COLOR_Y_GLOW = 0xFFF59E0B.toInt()
        private const val COLOR_RT = 0xFFE11D48.toInt()
        private const val COLOR_RT_GLOW = 0xFFFB7185.toInt()
        private const val COLOR_LT = 0xFF0EA5E9.toInt()
        private const val COLOR_LT_GLOW = 0xFF38BDF8.toInt()
        private const val COLOR_BUMPER_GLOW = 0xFF94A3B8.toInt()

        private const val PS_CROSS = 0xFF3B5BA9.toInt()
        private const val PS_CROSS_GLOW = 0xFF7DA2F0.toInt()
        private const val PS_CIRCLE = 0xFFB4232F.toInt()
        private const val PS_CIRCLE_GLOW = 0xFFF0626C.toInt()
        private const val PS_SQUARE = 0xFF9D3F8C.toInt()
        private const val PS_SQUARE_GLOW = 0xFFE58FD2.toInt()
        private const val PS_TRIANGLE = 0xFF1E8C6B.toInt()
        private const val PS_TRIANGLE_GLOW = 0xFF4FD1A5.toInt()
    }

    private fun drawButton(canvas: Canvas, element: ControlElement, alpha: Float, faded: Boolean) {
        if (element.caption.isNotEmpty()) {
            drawCaptionButton(canvas, element, alpha, faded)
            return
        }
        val r = radius(element)
        val cx = centreX(element)
        val cy = centreY(element)
        val pressed = isOn(element)
        val fadeFactor = if (faded) 0.45f else 1f

        val id = element.id.lowercase()
        val isA = id == "a"
        val isB = id == "b"
        val isX = id == "x"
        val isY = id == "y"
        val isFaceButton = isA || isB || isX || isY
        val isRT = id == "rt"
        val isLT = id == "lt"
        val isBumper = id == "lb" || id == "rb"
        val isThumbClick = id == "l3" || id == "r3"
        val isMenu = id == "start" || id == "back"

        val label = ControlLayout.labelFor(element, playStation)
        val coreColor = when {
            isA -> if (playStation) PS_CROSS else COLOR_A
            isB -> if (playStation) PS_CIRCLE else COLOR_B
            isX -> if (playStation) PS_SQUARE else COLOR_X
            isY -> if (playStation) PS_TRIANGLE else COLOR_Y
            isRT -> COLOR_RT
            isLT -> COLOR_LT
            isBumper -> 0xFF334155.toInt()
            else -> 0xFF1E242C.toInt()
        }

        val glowColor = when {
            isA -> if (playStation) PS_CROSS_GLOW else COLOR_A_GLOW
            isB -> if (playStation) PS_CIRCLE_GLOW else COLOR_B_GLOW
            isX -> if (playStation) PS_SQUARE_GLOW else COLOR_X_GLOW
            isY -> if (playStation) PS_TRIANGLE_GLOW else COLOR_Y_GLOW
            isRT -> COLOR_RT_GLOW
            isLT -> COLOR_LT_GLOW
            isBumper -> COLOR_BUMPER_GLOW
            else -> 0xFF94A3B8.toInt()
        }

        if (pressed) {
            fill.color = Color.argb(
                (alpha * fadeFactor * 130).toInt().coerceIn(0, 255),
                Color.red(glowColor), Color.green(glowColor), Color.blue(glowColor),
            )
            canvas.drawCircle(cx, cy, r * 1.15f, fill)
        }

        if (isFaceButton) {
            fill.color = Color.argb((alpha * fadeFactor * 140).toInt().coerceIn(0, 255), 18, 22, 28)
            canvas.drawCircle(cx, cy, r, fill)

            stroke.color = Color.argb((alpha * fadeFactor * 180).toInt().coerceIn(0, 255), 48, 56, 70)
            stroke.strokeWidth = max(1.5f, r * 0.05f)
            canvas.drawCircle(cx, cy, r - stroke.strokeWidth * 0.5f, stroke)

            val jewelR = r * 0.84f
            val domeAlpha = if (pressed) 230 else 125
            fill.color = Color.argb(
                (alpha * fadeFactor * domeAlpha).toInt().coerceIn(0, 255),
                Color.red(coreColor), Color.green(coreColor), Color.blue(coreColor),
            )
            canvas.drawCircle(cx, cy, jewelR, fill)

            stroke.color = Color.argb(
                (alpha * fadeFactor * (if (pressed) 255 else 180)).toInt().coerceIn(0, 255),
                Color.red(glowColor), Color.green(glowColor), Color.blue(glowColor),
            )
            stroke.strokeWidth = max(1.5f, jewelR * 0.08f)
            canvas.drawCircle(cx, cy, jewelR - stroke.strokeWidth * 0.5f, stroke)

            highlightPaint.color = Color.argb((alpha * fadeFactor * 150).toInt().coerceIn(0, 255), 255, 255, 255)
            highlightPaint.strokeWidth = max(1.5f, jewelR * 0.07f)
            val arcInset = jewelR * 0.22f
            tempRect.set(cx - jewelR + arcInset, cy - jewelR + arcInset * 0.6f, cx + jewelR - arcInset, cy + jewelR - arcInset * 1.4f)
            canvas.drawArc(tempRect, -145f, 110f, false, highlightPaint)

            val ink = Color.argb((alpha * fadeFactor * 255).toInt().coerceIn(0, 255), 255, 255, 255)
            val shadow = Color.argb((alpha * fadeFactor * 140).toInt().coerceIn(0, 255), 0, 0, 0)
            if (playStation) {
                val size = jewelR * 0.40f
                drawPsSymbol(canvas, id, cx, cy + 1.2f * density, size, shadow)
                drawPsSymbol(canvas, id, cx, cy, size, ink)
            } else {
                text.textSize = jewelR * 0.95f
                val letterY = cy - (text.descent() + text.ascent()) * 0.5f
                text.color = shadow
                canvas.drawText(label, cx, letterY + 1.2f * density, text)
                text.color = ink
                canvas.drawText(label, cx, letterY, text)
            }
        } else if (isRT || isLT) {
            val fillA = (alpha * fadeFactor * (if (pressed) 190 else 95)).toInt().coerceIn(0, 255)
            fill.color = Color.argb(fillA, Color.red(coreColor), Color.green(coreColor), Color.blue(coreColor))
            canvas.drawCircle(cx, cy, r, fill)

            stroke.color = Color.argb(
                (alpha * fadeFactor * (if (pressed) 255 else 170)).toInt().coerceIn(0, 255),
                Color.red(glowColor), Color.green(glowColor), Color.blue(glowColor),
            )
            stroke.strokeWidth = max(2f, r * 0.065f)
            canvas.drawCircle(cx, cy, r - stroke.strokeWidth * 0.5f, stroke)

            text.textSize = r * 0.58f
            text.color = Color.WHITE
            canvas.drawText(label, cx, cy - (text.descent() + text.ascent()) * 0.5f, text)

            if (element.toggle && toggled.contains(element.id)) {
                fill.color = Color.argb(255, 56, 189, 248)
                canvas.drawCircle(cx, cy - r * 0.55f, 3.5f * density, fill)
            }
        } else if (isBumper) {
            val fillA = (alpha * fadeFactor * (if (pressed) 180 else 85)).toInt().coerceIn(0, 255)
            fill.color = Color.argb(fillA, 30, 38, 48)
            canvas.drawCircle(cx, cy, r, fill)

            stroke.color = Color.argb(
                (alpha * fadeFactor * (if (pressed) 240 else 140)).toInt().coerceIn(0, 255),
                Color.red(glowColor), Color.green(glowColor), Color.blue(glowColor),
            )
            stroke.strokeWidth = max(1.5f, r * 0.055f)
            canvas.drawCircle(cx, cy, r - stroke.strokeWidth * 0.5f, stroke)

            text.textSize = r * (if (element.sub.isEmpty()) 0.52f else 0.46f)
            text.color = Color.WHITE
            val labelY = if (element.sub.isEmpty()) cy - (text.descent() + text.ascent()) * 0.5f else cy - r * 0.06f
            canvas.drawText(label, cx, labelY, text)
            if (element.sub.isNotEmpty()) {
                subText.textSize = r * 0.27f
                subText.color = Color.argb((alpha * fadeFactor * 220).toInt().coerceIn(0, 255), 226, 232, 240)
                canvas.drawText(element.sub, cx, cy + r * 0.44f, subText)
            }
        } else if (isThumbClick) {
            val fillA = (alpha * fadeFactor * (if (pressed) 180 else 80)).toInt().coerceIn(0, 255)
            fill.color = Color.argb(fillA, 24, 30, 38)
            canvas.drawCircle(cx, cy, r, fill)

            stroke.color = Color.argb((alpha * fadeFactor * (if (pressed) 230 else 130)).toInt().coerceIn(0, 255), 100, 116, 139)
            stroke.strokeWidth = max(1.5f, r * 0.05f)
            canvas.drawCircle(cx, cy, r - stroke.strokeWidth * 0.5f, stroke)

            text.textSize = r * 0.50f
            text.color = Color.WHITE
            canvas.drawText(element.label, cx, cy - (text.descent() + text.ascent()) * 0.5f, text)
        } else if (isMenu) {
            val fillA = (alpha * fadeFactor * (if (pressed) 180 else 75)).toInt().coerceIn(0, 255)
            fill.color = Color.argb(fillA, 22, 27, 34)
            canvas.drawCircle(cx, cy, r, fill)

            stroke.color = Color.argb((alpha * fadeFactor * (if (pressed) 230 else 120)).toInt().coerceIn(0, 255), 100, 116, 139)
            stroke.strokeWidth = max(1.5f, r * 0.045f)
            canvas.drawCircle(cx, cy, r - stroke.strokeWidth * 0.5f, stroke)

            text.textSize = r * (if (label.length > 5) 0.26f else 0.32f)
            text.color = Color.WHITE
            canvas.drawText(label, cx, cy - (text.descent() + text.ascent()) * (if (element.sub.isEmpty()) 0.5f else 1.1f), text)
            if (element.sub.isNotEmpty()) {
                subText.textSize = r * 0.24f
                subText.color = Color.argb((alpha * fadeFactor * 200).toInt().coerceIn(0, 255), 148, 163, 184)
                canvas.drawText(element.sub, cx, cy + r * 0.45f, subText)
            }
        } else {
            fill.color = Color.argb((alpha * fadeFactor * (if (pressed) 160 else 75)).toInt().coerceIn(0, 255), 18, 22, 28)
            canvas.drawCircle(cx, cy, r, fill)
            stroke.color = shade(alpha, pressed, faded)
            stroke.strokeWidth = max(1.5f, r * 0.055f)
            canvas.drawCircle(cx, cy, r - stroke.strokeWidth * 0.5f, stroke)
            text.color = shade(alpha, pressed, faded)
            text.textSize = r * (if (element.label.length > 2) 0.52f else 0.8f)
            canvas.drawText(element.label, cx, cy - (text.descent() + text.ascent()) * 0.5f, text)
        }
    }

    private fun drawPsSymbol(canvas: Canvas, id: String, cx: Float, cy: Float, size: Float, color: Int) {
        highlightPaint.color = color
        highlightPaint.strokeWidth = max(1.5f, size * 0.32f)
        when (id) {
            "a" -> {
                canvas.drawLine(cx - size, cy - size, cx + size, cy + size, highlightPaint)
                canvas.drawLine(cx - size, cy + size, cx + size, cy - size, highlightPaint)
            }
            "b" -> canvas.drawCircle(cx, cy, size, highlightPaint)
            "x" -> canvas.drawRect(cx - size * 0.9f, cy - size * 0.9f, cx + size * 0.9f, cy + size * 0.9f, highlightPaint)
            "y" -> {
                path.reset()
                path.moveTo(cx, cy - size * 1.05f)
                path.lineTo(cx + size * 1.1f, cy + size * 0.85f)
                path.lineTo(cx - size * 1.1f, cy + size * 0.85f)
                path.close()
                canvas.drawPath(path, highlightPaint)
            }
        }
    }

    private fun drawStick(canvas: Canvas, element: ControlElement, alpha: Float, faded: Boolean) {
        val r = radius(element)
        val cx = centreX(element)
        val cy = centreY(element)
        val fadeFactor = if (faded) 0.45f else 1f
        val position = stickPositions[element.id]
        val isDeflected = position != null

        fill.color = Color.argb((alpha * fadeFactor * 75).toInt().coerceIn(0, 255), 16, 20, 26)
        canvas.drawCircle(cx, cy, r, fill)

        stroke.color = Color.argb((alpha * fadeFactor * 130).toInt().coerceIn(0, 255), 45, 55, 70)
        stroke.strokeWidth = max(1.5f, r * 0.035f)
        canvas.drawCircle(cx, cy, r - stroke.strokeWidth * 0.5f, stroke)

        val notchLen = r * 0.10f
        notchPaint.color = Color.argb((alpha * fadeFactor * 160).toInt().coerceIn(0, 255), 70, 85, 105)
        notchPaint.strokeWidth = max(1.5f, 2f * density)
        canvas.drawLine(cx, cy - r, cx, cy - r + notchLen, notchPaint)
        canvas.drawLine(cx, cy + r - notchLen, cx, cy + r, notchPaint)
        canvas.drawLine(cx - r, cy, cx - r + notchLen, cy, notchPaint)
        canvas.drawLine(cx + r - notchLen, cy, cx + r, cy, notchPaint)

        val knobX = cx + (position?.get(0) ?: 0f) * r * 0.62f
        val knobY = cy - (position?.get(1) ?: 0f) * r * 0.62f

        if (isDeflected) {
            val stickDx = knobX - cx
            val stickDy = knobY - cy
            val dist = hypot(stickDx, stickDy)
            if (dist > 4f * density) {
                notchPaint.color = Color.argb((alpha * fadeFactor * 100).toInt().coerceIn(0, 255), 16, 124, 16)
                notchPaint.strokeWidth = max(2f, 3f * density)
                canvas.drawLine(cx, cy, knobX, knobY, notchPaint)
            }
        }

        val knobR = r * 0.38f
        fill.color = Color.argb((alpha * fadeFactor * (if (isDeflected) 240 else 210)).toInt().coerceIn(0, 255), 36, 42, 52)
        canvas.drawCircle(knobX, knobY, knobR, fill)

        stroke.color = Color.argb((alpha * fadeFactor * (if (isDeflected) 220 else 160)).toInt().coerceIn(0, 255), 68, 78, 94)
        stroke.strokeWidth = max(1.5f, knobR * 0.08f)
        canvas.drawCircle(knobX, knobY, knobR - stroke.strokeWidth * 0.5f, stroke)

        val dishR = knobR * 0.72f
        fill.color = Color.argb((alpha * fadeFactor * 240).toInt().coerceIn(0, 255), 20, 24, 30)
        canvas.drawCircle(knobX, knobY, dishR, fill)

        stroke.color = Color.argb((alpha * fadeFactor * 100).toInt().coerceIn(0, 255), 12, 14, 18)
        stroke.strokeWidth = max(1f, 1.5f * density)
        canvas.drawCircle(knobX, knobY, dishR, stroke)

        if (!isDeflected) {
            subText.textSize = dishR * 0.34f
            subText.color = Color.argb((alpha * fadeFactor * 130).toInt().coerceIn(0, 255), 148, 163, 184)
            canvas.drawText(ControlLayout.labelFor(element, playStation), knobX, knobY - (subText.descent() + subText.ascent()) * 0.5f, subText)
        }

        val dotOffset = knobR * 0.44f
        val dotRadius = max(2f, 2.8f * density)
        dimplePaint.style = Paint.Style.FILL
        dimplePaint.color = Color.argb((alpha * fadeFactor * (if (isDeflected) 230 else 170)).toInt().coerceIn(0, 255), 88, 100, 118)
        canvas.drawCircle(knobX, knobY - dotOffset, dotRadius, dimplePaint)
        canvas.drawCircle(knobX, knobY + dotOffset, dotRadius, dimplePaint)
        canvas.drawCircle(knobX - dotOffset, knobY, dotRadius, dimplePaint)
        canvas.drawCircle(knobX + dotOffset, knobY, dotRadius, dimplePaint)
    }

    private fun drawDpad(canvas: Canvas, element: ControlElement, alpha: Float, faded: Boolean) {
        val size = element.sizeDp * density
        val half = size * 0.5f
        val cx = centreX(element)
        val cy = centreY(element)
        val left = cx - half
        val top = cy - half
        val fadeFactor = if (faded) 0.45f else 1f
        val pressed = (dpadBits[element.id] ?: 0) and DPAD_BITS

        for (bit in DPAD_KEYS) {
            if (bit != pressed) drawDpadKey(canvas, left, top, size, bit, false, alpha, fadeFactor)
        }
        if (pressed != 0) {
            drawDpadKey(canvas, left, top, size, pressed, true, alpha, fadeFactor)
        }

        if (!editing) return
        if (element === selected) {
            stroke.color = Color.argb(230, 120, 200, 120)
            stroke.strokeWidth = 2.5f * density
            box.set(left, top, cx + half, cy + half)
            canvas.drawRoundRect(box, 16f * density, 16f * density, stroke)
        }
        text.textSize = 11f * density
        text.color = Color.argb((alpha * fadeFactor * 240).toInt().coerceIn(0, 255), 203, 213, 225)
        canvas.drawText(element.label, cx, cy + half + 15f * density, text)
    }

    private fun drawDpadKey(
        canvas: Canvas, left: Float, top: Float, size: Float,
        bit: Int, pressed: Boolean, alpha: Float, fadeFactor: Float,
    ) {
        val key = size * DpadGeometry.KEY
        val corner = key * DpadGeometry.CORNER
        val x = when (bit) {
            NativeBridge.UP, NativeBridge.DOWN -> left + size * DpadGeometry.OFFSET
            NativeBridge.LEFT -> left + size * DpadGeometry.EDGE
            else -> left + size * (1f - DpadGeometry.EDGE - DpadGeometry.KEY)
        }
        val y = when (bit) {
            NativeBridge.UP -> top + size * DpadGeometry.EDGE
            NativeBridge.DOWN -> top + size * (1f - DpadGeometry.EDGE - DpadGeometry.KEY)
            else -> top + size * DpadGeometry.OFFSET
        }
        box.set(x, y, x + key, y + key)
        fill.color = if (pressed) {
            Color.argb((alpha * fadeFactor * 220).toInt().coerceIn(0, 255), 71, 85, 105)
        } else {
            Color.argb((alpha * fadeFactor * 140).toInt().coerceIn(0, 255), 24, 30, 38)
        }
        canvas.drawRoundRect(box, corner, corner, fill)

        stroke.color = if (pressed) {
            Color.argb((alpha * fadeFactor * 255).toInt().coerceIn(0, 255), 255, 255, 255)
        } else {
            Color.argb((alpha * fadeFactor * 128).toInt().coerceIn(0, 255), 148, 163, 184)
        }
        stroke.strokeWidth = max(1f, 1.5f * density)
        canvas.drawRoundRect(box, corner, corner, stroke)

        val arrow = key * 0.42f
        val ax = x + key * 0.5f
        val ay = y + key * 0.5f
        path.reset()
        when (bit) {
            NativeBridge.UP -> {
                path.moveTo(ax, ay - arrow * 0.45f)
                path.lineTo(ax + arrow * 0.5f, ay + arrow * 0.35f)
                path.lineTo(ax - arrow * 0.5f, ay + arrow * 0.35f)
            }
            NativeBridge.DOWN -> {
                path.moveTo(ax, ay + arrow * 0.45f)
                path.lineTo(ax + arrow * 0.5f, ay - arrow * 0.35f)
                path.lineTo(ax - arrow * 0.5f, ay - arrow * 0.35f)
            }
            NativeBridge.LEFT -> {
                path.moveTo(ax - arrow * 0.45f, ay)
                path.lineTo(ax + arrow * 0.35f, ay + arrow * 0.5f)
                path.lineTo(ax + arrow * 0.35f, ay - arrow * 0.5f)
            }
            else -> {
                path.moveTo(ax + arrow * 0.45f, ay)
                path.lineTo(ax - arrow * 0.35f, ay + arrow * 0.5f)
                path.lineTo(ax - arrow * 0.35f, ay - arrow * 0.5f)
            }
        }
        path.close()
        fill.color = if (pressed) {
            Color.argb((alpha * fadeFactor * 255).toInt().coerceIn(0, 255), 255, 255, 255)
        } else {
            Color.argb((alpha * fadeFactor * 230).toInt().coerceIn(0, 255), 203, 213, 225)
        }
        canvas.drawPath(path, fill)
    }

    private fun drawLook(canvas: Canvas, element: ControlElement, faded: Boolean) {
        if (!editing) return
        rectOf(element, box)
        dashed.color = if (faded) Color.argb(90, 120, 170, 255) else Color.argb(170, 120, 170, 255)
        canvas.drawRoundRect(box, 14f * density, 14f * density, dashed)
        text.color = dashed.color
        text.textSize = 15f * density
        canvas.drawText(element.label, box.centerX(), box.centerY(), text)
    }

    private fun drawSelection(canvas: Canvas, element: ControlElement) {
        stroke.color = Color.argb(230, 120, 200, 120)
        stroke.strokeWidth = 2.5f * density
        if (element.kind == ControlKind.LOOK) {
            rectOf(element, box)
            box.inset(-6f * density, -6f * density)
            canvas.drawRoundRect(box, 16f * density, 16f * density, stroke)
        } else {
            canvas.drawCircle(centreX(element), centreY(element), radius(element) + 7f * density, stroke)
        }
    }

    fun refresh() = invalidate()
}
