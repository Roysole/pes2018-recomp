package com.pes2017.recomp

import android.os.SystemClock
import android.view.View
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Dribbling skills for the football pad: no extra button.
 * Combines eFootball 27 Mobile gestures (Dash slide + Left Stick combos, forward/backward arcs,
 * and multi-taps on Dash) with exact PES 2018 right-stick + left-stick skill commands.
 */
object Rel {
    const val F = 0; const val FR = 1; const val R = 2; const val BR = 3
    const val B = 4; const val BL = 5; const val L = 6; const val FL = 7
    const val NONE = -1   // a stick left alone
    const val KEEP = -2   // the left stick keeps following the thumb
    val NAMES = arrayOf("F", "FR", "R", "BR", "B", "BL", "L", "FL")
    val FWD = floatArrayOf(1f, .7071f, 0f, -.7071f, -1f, -.7071f, 0f, .7071f)
    val RGT = floatArrayOf(0f, .7071f, 1f, .7071f, 0f, -.7071f, -1f, -.7071f)
}

/** One beat of a skill: for [ms], the right stick points [rs], the left stick [ls], with [btn] held. */
class Step(val ms: Long, val rs: Int = Rel.NONE, val ls: Int = Rel.KEEP, val btn: Int = 0)

class Skill(
    val key: String,
    val group: String,
    val name: String,
    val how: String,
    val does: String,
    val steps: List<Step>,
)

object Skills {
    private const val R3 = NativeBridge.R3
    private const val RB = NativeBridge.RB
    private const val LB = NativeBridge.LB

    private fun circle(order: IntArray, ls: Int) =
        order.map { Step(38, rs = it, ls = ls) } + Step(50, ls = ls)
    private val cw = intArrayOf(Rel.F, Rel.FR, Rel.R, Rel.BR, Rel.B, Rel.BL, Rel.L, Rel.FL)
    private val ccw = intArrayOf(Rel.F, Rel.FL, Rel.L, Rel.BL, Rel.B, Rel.BR, Rel.R, Rel.FR)

    val ALL: List<Skill> = listOf(
        // ---- Speed ----
        Skill(
            "slide:F", "Speed", "Knock On",
            "Slide DASH forward while moving forward.",
            "Pushes the ball ahead into space and sprints after it.",
            listOf(Step(240, ls = Rel.F, btn = RB)),
        ),
        Skill(
            "hold:F", "Speed", "Speed Burst",
            "Slide DASH forward and hold.",
            "Controlled sharp acceleration with the ball close.",
            listOf(Step(480, ls = Rel.F, btn = RB)),
        ),

        // ---- Turns & eFootball 27 Combos ----
        Skill(
            "combo:F+R", "Turns", "Marseille Turn (right)",
            "Slide DASH forward, then slide Left Stick 90° right.",
            "Drags the ball back and spins away to the right.",
            listOf(Step(100, rs = Rel.R), Step(100, rs = Rel.B), Step(150, ls = Rel.FR)),
        ),
        Skill(
            "combo:F+L", "Turns", "Marseille Turn (left)",
            "Slide DASH forward, then slide Left Stick 90° left.",
            "Drags the ball back and spins away to the left.",
            listOf(Step(100, rs = Rel.L), Step(100, rs = Rel.B), Step(150, ls = Rel.FL)),
        ),
        Skill(
            "slide:R", "Turns", "Double Touch (right)",
            "Slide DASH 90° right while moving forward.",
            "Two quick touches to beat a defender on your right.",
            listOf(Step(110, rs = Rel.R, ls = Rel.F), Step(170, ls = Rel.FR)),
        ),
        Skill(
            "slide:L", "Turns", "Double Touch (left)",
            "Slide DASH 90° left while moving forward.",
            "Two quick touches to beat a defender on your left.",
            listOf(Step(110, rs = Rel.L, ls = Rel.F), Step(170, ls = Rel.FL)),
        ),
        Skill(
            "combo:B+R", "Turns", "Draw & Open (L Feint right)",
            "Slide DASH backwards, then slide Left Stick 90° right.",
            "Pulls the ball back, then opens up to the right.",
            listOf(Step(110, rs = Rel.B), Step(190, rs = Rel.R, ls = Rel.R)),
        ),
        Skill(
            "combo:B+L", "Turns", "Draw & Open (L Feint left)",
            "Slide DASH backwards, then slide Left Stick 90° left.",
            "Pulls the ball back, then opens up to the left.",
            listOf(Step(110, rs = Rel.B), Step(190, rs = Rel.L, ls = Rel.L)),
        ),
        Skill(
            "combo:B+F", "Turns", "Draw & Close (Inside Bounce)",
            "Slide DASH backwards while sliding Left Stick forward.",
            "Pulls the ball back then taps it forward past a challenge.",
            listOf(Step(110, rs = Rel.B), Step(170, ls = Rel.F)),
        ),
        Skill(
            "slide:B", "Turns", "Cut Behind & Turn",
            "Slide DASH backwards while pulling Left Stick back.",
            "Drags the ball back and turns away from pressure.",
            listOf(Step(220, rs = Rel.B, ls = Rel.B)),
        ),
        Skill(
            "tap+L", "Turns", "Chop Turn (left)",
            "Tap DASH, then flick Left Stick 90° left (or flick DASH back-left).",
            "Sharp chop turn behind the standing leg to the left.",
            listOf(Step(110, rs = Rel.B), Step(170, ls = Rel.L)),
        ),
        Skill(
            "tap+R", "Turns", "Chop Turn (right)",
            "Tap DASH, then flick Left Stick 90° right (or flick DASH back-right).",
            "Sharp chop turn behind the standing leg to the right.",
            listOf(Step(110, rs = Rel.B), Step(170, ls = Rel.R)),
        ),
        Skill(
            "cw360", "Turns", "Roulette (clockwise)",
            "Draw a full circle clockwise on DASH.",
            "Full 360-degree spin around the ball, clockwise.",
            circle(cw, Rel.F),
        ),
        Skill(
            "ccw360", "Turns", "Roulette (anti-clockwise)",
            "Draw a full circle anti-clockwise on DASH.",
            "Full 360-degree spin around the ball, anti-clockwise.",
            circle(ccw, Rel.F),
        ),

        // ---- Feints ----
        Skill(
            "tap+FL", "Feints", "Out & In (Reverse Flip Flap)",
            "Tap DASH, then flick Left Stick 45° forward-left (or flick DASH forward-left).",
            "Knocks the ball in then snaps it out with the same foot.",
            listOf(Step(110, rs = Rel.L), Step(170, ls = Rel.FR)),
        ),
        Skill(
            "tap+FR", "Feints", "Out & In (Flip Flap)",
            "Tap DASH, then flick Left Stick 45° forward-right (or flick DASH forward-right).",
            "Knocks the ball out then snaps it back inside with the same foot.",
            listOf(Step(110, rs = Rel.R), Step(170, ls = Rel.FL)),
        ),
        Skill(
            "arcF:cw", "Feints", "Scissors Feint (right)",
            "Slide a forward arc around DASH from left to right.",
            "Fakes around the ball forward and bursts right.",
            listOf(Step(100, rs = Rel.L), Step(100, rs = Rel.R), Step(150, ls = Rel.FR)),
        ),
        Skill(
            "arcF:ccw", "Feints", "Scissors Feint (left)",
            "Slide a forward arc around DASH from right to left.",
            "Fakes around the ball forward and bursts left.",
            listOf(Step(100, rs = Rel.R), Step(100, rs = Rel.L), Step(150, ls = Rel.FL)),
        ),
        Skill(
            "arcB:cw", "Feints", "Body Feint (left)",
            "Slide a backward arc around DASH from right to left.",
            "Drops the shoulder behind the ball and bursts left.",
            listOf(Step(130, rs = Rel.L), Step(170, ls = Rel.FL)),
        ),
        Skill(
            "arcB:ccw", "Feints", "Body Feint (right)",
            "Slide a backward arc around DASH from left to right.",
            "Drops the shoulder behind the ball and bursts right.",
            listOf(Step(130, rs = Rel.R), Step(170, ls = Rel.FR)),
        ),
        Skill(
            "combo:F+BL", "Feints", "Step Over (left)",
            "Slide DASH forward, then slide Left Stick 135° back-left.",
            "Steps over the ball to turn back-left.",
            listOf(Step(100, rs = Rel.FR), Step(100, rs = Rel.FL), Step(160, ls = Rel.BL)),
        ),
        Skill(
            "combo:F+BR", "Feints", "Step Over (right)",
            "Slide DASH forward, then slide Left Stick 135° back-right.",
            "Steps over the ball to turn back-right.",
            listOf(Step(100, rs = Rel.FL), Step(100, rs = Rel.FR), Step(160, ls = Rel.BR)),
        ),
        Skill(
            "hold:B", "Feints", "Scotch Move",
            "Slide DASH backwards and hold briefly.",
            "Rolls the ball sideways under the sole to shake off a marker.",
            listOf(Step(120, rs = Rel.B), Step(170, ls = Rel.L)),
        ),
        Skill(
            "pair:F>B", "Feints", "Step On & Sole Control",
            "Slide DASH forward then straight back.",
            "Stops the ball dead under the sole.",
            listOf(Step(140, rs = Rel.B)),
        ),
        Skill(
            "pair:B>F", "Feints", "Pull Back & Go",
            "Slide DASH backwards then forward.",
            "Quick drag back, then bursts forward past the lunge.",
            listOf(Step(120, rs = Rel.B, ls = Rel.B), Step(230, ls = Rel.F, btn = RB)),
        ),

        // ---- Flicks and Tricks ----
        Skill(
            "tap3", "Tricks", "Rainbow Flick",
            "Triple tap the DASH button.",
            "Flicks the ball up and over the defender's head.",
            listOf(Step(75, btn = R3), Step(60), Step(75, btn = R3)),
        ),
        Skill(
            "tap2", "Tricks", "Sombrero Flick",
            "Double tap the DASH button.",
            "Lifts the ball over a close opponent (best when ball is bouncing).",
            listOf(Step(280, ls = Rel.F, btn = R3)),
        ),
        Skill(
            "taphold", "Tricks", "Fake Dive",
            "Tap DASH, then press again and hold.",
            "Drops to the turf to try and win a free kick (experimental).",
            listOf(Step(500, btn = LB or RB)),
        ),
    )

    private val byKey = ALL.associateBy { it.key }
    fun find(key: String): Skill? = byKey[key]
    val GROUPS = listOf("Speed", "Turns", "Feints", "Tricks")
}

/**
 * Reads DASH gestures AND Left Stick combos (eFootball 27 Mobile style).
 */
class SkillRecognizer(
    private val view: View,
    private val dp: Float,
    private val heading: () -> FloatArray,
    private val lsState: () -> FloatArray?,
    private val onSkill: (Skill) -> Unit,
) {
    private val pts = ArrayList<FloatArray>()
    private var down = false
    private var downAt = 0L
    private var fired = false
    private var started = false
    private var anchorX = 0f
    private var anchorY = 0f
    private var tapCount = 0
    private var lastTapUp = 0L
    private var tapHoldArmed = false

    // Combo window after a Dash tap or Dash forward/back slide to read Left Stick follow-up.
    private var pendingCombo: String? = null
    private var pendingBaseHeading = floatArrayOf(1f, 0f)
    private var pendingUntil = 0L

    private val slideMin get() = 22f * dp

    private fun fire(key: String) {
        val skill = Skills.find(key) ?: return
        fired = true
        pendingCombo = null
        view.removeCallbacks(comboExpireRun)
        onSkill(skill)
    }

    private val comboExpireRun = Runnable {
        val p = pendingCombo ?: return@Runnable
        pendingCombo = null
        if (p == "F") fire("slide:F")
        else if (p == "B") {
            val ls = lsState()
            if (ls != null && hypot(ls[0], ls[1]) >= 0.35f) {
                val o = octantVec(ls[0], ls[1], pendingBaseHeading)
                when (o) {
                    Rel.F, Rel.FL, Rel.FR -> fire("combo:B+F")
                    Rel.R -> fire("combo:B+R")
                    Rel.L -> fire("combo:B+L")
                    else -> fire("slide:B")
                }
            } else {
                fire("slide:B")
            }
        }
    }

    private val tap2Run = Runnable { if (tapCount == 2) { tapCount = 0; fire("tap2") } }
    private val tapHoldRun = Runnable {
        if (down && !started && tapHoldArmed) {
            tapCount = 0
            view.removeCallbacks(tap2Run)
            fire("taphold")
        }
    }
    private val holdRun = Runnable {
        if (down && started && !fired) {
            val key = classify() ?: return@Runnable
            if (key.startsWith("slide:")) {
                val dir = key.substring(6)
                if (dir == "F" || dir == "B") fire("hold:$dir")
            }
        }
    }

    fun down(x: Float, y: Float) {
        val now = SystemClock.uptimeMillis()
        pts.clear()
        pts.add(floatArrayOf(x, y))
        down = true; downAt = now; fired = false; started = false
        anchorX = x; anchorY = y
        tapHoldArmed = tapCount == 1 && now - lastTapUp < 340L
        if (tapHoldArmed) view.postDelayed(tapHoldRun, 380L)
    }

    fun move(x: Float, y: Float) {
        if (!down) return
        pts.add(floatArrayOf(x, y))
        val first = pts[0]
        if (hypot(x - first[0], y - first[1]) >= slideMin && !started) {
            started = true; tapHoldArmed = false; tapCount = 0
            view.removeCallbacks(tap2Run)
        }
        if (started && hypot(x - anchorX, y - anchorY) > 6f * dp) {
            anchorX = x; anchorY = y
            view.removeCallbacks(holdRun)
            view.postDelayed(holdRun, 260L)
        }
    }

    fun onStickMove(nx: Float, ny: Float) {
        val p = pendingCombo ?: return
        if (SystemClock.uptimeMillis() > pendingUntil) {
            comboExpireRun.run()
            return
        }
        if (hypot(nx, ny) < 0.45f) return
        val o = octantVec(nx, ny, pendingBaseHeading)
        when (p) {
            "TAP" -> when (o) {
                Rel.FR -> fire("tap+FR")
                Rel.FL -> fire("tap+FL")
                Rel.R -> fire("tap+R")
                Rel.L -> fire("tap+L")
            }
            "F" -> when (o) {
                Rel.R -> fire("combo:F+R")
                Rel.L -> fire("combo:F+L")
                Rel.BR -> fire("combo:F+BR")
                Rel.BL -> fire("combo:F+BL")
            }
            "B" -> when (o) {
                Rel.R -> fire("combo:B+R")
                Rel.L -> fire("combo:B+L")
                Rel.F -> fire("combo:B+F")
            }
        }
    }

    fun up() {
        if (!down) return
        down = false
        view.removeCallbacks(holdRun)
        view.removeCallbacks(tapHoldRun)
        if (fired) return
        val now = SystemClock.uptimeMillis()
        if (!started) {
            if (now - downAt < 260L) {
                tapCount = if (now - lastTapUp < 340L) tapCount + 1 else 1
                lastTapUp = now
                if (tapCount == 3) {
                    view.removeCallbacks(tap2Run); tapCount = 0; fire("tap3")
                } else if (tapCount == 2) {
                    view.postDelayed(tap2Run, 270L)
                } else {
                    // Single tap arms Tap + Left Stick flick combo (Out & In / Chop Turn).
                    pendingCombo = "TAP"
                    pendingBaseHeading = heading().copyOf()
                    pendingUntil = now + 450L
                    view.removeCallbacks(comboExpireRun)
                    view.postDelayed(comboExpireRun, 450L)
                }
            } else {
                tapCount = 0
            }
            return
        }
        tapCount = 0
        if (now - downAt > 950L) return
        val key = classify() ?: return
        when (key) {
            "slide:F" -> {
                pendingCombo = "F"
                pendingBaseHeading = heading().copyOf()
                pendingUntil = now + 320L
                view.removeCallbacks(comboExpireRun)
                view.postDelayed(comboExpireRun, 320L)
            }
            "slide:B" -> {
                pendingCombo = "B"
                pendingBaseHeading = heading().copyOf()
                pendingUntil = now + 320L
                view.removeCallbacks(comboExpireRun)
                view.postDelayed(comboExpireRun, 320L)
            }
            "slide:FR" -> fire("tap+FR")
            "slide:FL" -> fire("tap+FL")
            "slide:BR" -> fire("tap+R")
            "slide:BL" -> fire("tap+L")
            "pair:R>L" -> fire("arcF:ccw")
            "pair:L>R" -> fire("arcF:cw")
            else -> fire(key)
        }
    }

    fun cancel() {
        down = false; tapCount = 0; pendingCombo = null
        view.removeCallbacks(holdRun); view.removeCallbacks(tapHoldRun)
        view.removeCallbacks(tap2Run); view.removeCallbacks(comboExpireRun)
    }

    private fun octant(dx: Float, dy: Float): Int = octantVec(dx, -dy, heading())

    private fun octantVec(vx: Float, vy: Float, h: FloatArray): Int {
        val move = Math.toDegrees(atan2(vy.toDouble(), vx.toDouble()))
        val face = Math.toDegrees(atan2(h[1].toDouble(), h[0].toDouble()))
        var rel = face - move
        while (rel > 180.0) rel -= 360.0
        while (rel <= -180.0) rel += 360.0
        return (((rel / 45.0).roundToInt() % 8) + 8) % 8
    }

    private fun classify(): String? {
        if (pts.size < 2) return null
        val start = pts.first()
        val end = pts.last()
        val segs = ArrayList<FloatArray>()
        var ax = start[0]; var ay = start[1]
        for (p in pts) {
            if (hypot(p[0] - ax, p[1] - ay) >= 7f * dp) {
                segs.add(floatArrayOf(p[0] - ax, p[1] - ay))
                ax = p[0]; ay = p[1]
            }
        }
        var total = 0.0
        var sharpest = 0.0
        for (i in 1 until segs.size) {
            val a = segs[i - 1]; val b = segs[i]
            val turn = atan2((a[0] * b[1] - a[1] * b[0]).toDouble(), (a[0] * b[0] + a[1] * b[1]).toDouble())
            total += turn
            sharpest = max(sharpest, abs(turn))
        }
        val deg = Math.toDegrees(total)
        val clockwise = deg > 0
        val sharpDeg = Math.toDegrees(sharpest)

        if (abs(deg) >= 240.0) return if (clockwise) "cw360" else "ccw360"

        // Forward vs Backward arc detection (Scissors Feint vs Body Feint).
        if (abs(deg) >= 95.0 && sharpDeg < 85.0) {
            val mid = pts[pts.size / 2]
            val mx = mid[0] - (start[0] + end[0]) * 0.5f
            val my = -((mid[1] - (start[1] + end[1]) * 0.5f))
            val h = heading()
            val forwardDot = mx * h[0] + my * h[1]
            return if (forwardDot >= 0f) {
                if (clockwise) "arcF:cw" else "arcF:ccw"
            } else {
                if (clockwise) "arcB:cw" else "arcB:ccw"
            }
        }

        var apex = pts[0]
        var far = 0f
        for (p in pts) {
            val d = hypot(p[0] - start[0], p[1] - start[1])
            if (d > far) { far = d; apex = p }
        }
        val back = hypot(end[0] - apex[0], end[1] - apex[1])
        if (sharpDeg >= 65.0 && far >= slideMin && back >= 18f * dp) {
            val l1x = apex[0] - start[0]; val l1y = apex[1] - start[1]
            val l2x = end[0] - apex[0]; val l2y = end[1] - apex[1]
            val between = Math.toDegrees(abs(atan2((l1x * l2y - l1y * l2x).toDouble(), (l1x * l2x + l1y * l2y).toDouble())))
            if (between >= 65.0) {
                return "pair:" + Rel.NAMES[octant(l1x, l1y)] + ">" + Rel.NAMES[octant(l2x, l2y)]
            }
        }

        val dx = end[0] - start[0]; val dy = end[1] - start[1]
        if (hypot(dx, dy) < slideMin) return null
        return "slide:" + Rel.NAMES[octant(dx, dy)]
    }
}
