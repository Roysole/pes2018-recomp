package com.pes2017.recomp

import android.os.SystemClock
import android.view.View
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Dribbling skills for the football pad: no extra button. Every skill is a gesture on the
 * DASH button (taps, slides, zig-zags, arcs, circles), read relative to the way the player
 * is running, and played into the game as the stick moves its own skill commands expect.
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

    private fun circle(order: IntArray, ls: Int) = order.map { Step(45, rs = it, ls = ls) } + Step(50, ls = ls)
    private val cw = intArrayOf(Rel.F, Rel.FR, Rel.R, Rel.BR, Rel.B, Rel.BL, Rel.L, Rel.FL)
    private val ccw = intArrayOf(Rel.F, Rel.FL, Rel.L, Rel.BL, Rel.B, Rel.BR, Rel.R, Rel.FR)

    // The skill commands follow the PES 2016-2019 command lists (right stick + left stick,
    // R3 for the flicks); the gestures follow the eFootball mobile idea of sliding on Dash.
    val ALL: List<Skill> = listOf(
        // ---- speed ----
        Skill("slide:F", "Speed", "Knock On", "Slide forward on DASH.",
            "Pushes the ball ahead and chases it.", listOf(Step(280, ls = Rel.F, btn = RB))),
        Skill("hold:F", "Speed", "Speed Burst", "Slide forward on DASH and keep your finger down.",
            "Controlled acceleration with the ball close.", listOf(Step(550, ls = Rel.F, btn = RB))),
        // ---- turns ----
        Skill("slide:R", "Turns", "Marseille Turn (right)", "Slide to your right on DASH.",
            "Drags the ball back and spins away to the right.", listOf(Step(260, rs = Rel.R, ls = Rel.R))),
        Skill("slide:L", "Turns", "Marseille Turn (left)", "Slide to your left on DASH.",
            "Drags the ball back and spins away to the left.", listOf(Step(260, rs = Rel.L, ls = Rel.L))),
        Skill("cw360", "Turns", "Roulette (clockwise)", "Draw a full circle clockwise on DASH.",
            "A full spin around the ball, clockwise.", circle(cw, Rel.R)),
        Skill("ccw360", "Turns", "Roulette (anti-clockwise)", "Draw a full circle anti-clockwise on DASH.",
            "A full spin around the ball, anti-clockwise.", circle(ccw, Rel.L)),
        Skill("hold:R", "Turns", "Double Touch (right)", "Slide to your right on DASH and keep your finger down.",
            "Two quick touches to get round a defender on the right.", listOf(Step(260, rs = Rel.B, ls = Rel.R))),
        Skill("hold:L", "Turns", "Double Touch (left)", "Slide to your left on DASH and keep your finger down.",
            "Two quick touches to get round a defender on the left.", listOf(Step(260, rs = Rel.F, ls = Rel.L))),
        Skill("slide:BR", "Turns", "Cross Over Turn (right)", "Slide back and to the right on DASH.",
            "A sharp chop turn to the right.", listOf(Step(240, rs = Rel.R, ls = Rel.FR))),
        Skill("slide:BL", "Turns", "Cross Over Turn (left)", "Slide back and to the left on DASH.",
            "A sharp chop turn to the left.", listOf(Step(240, rs = Rel.L, ls = Rel.FL))),
        Skill("slide:B", "Turns", "Cut Behind & Turn", "Slide backwards on DASH.",
            "Drags the ball behind the standing leg and turns.", listOf(Step(260, rs = Rel.B, ls = Rel.B))),
        // ---- feints ----
        Skill("slide:FR", "Feints", "Flip Flap", "Slide forward-right on DASH.",
            "Knocks the ball out then back with the same foot (elastico).", listOf(Step(240, rs = Rel.BR, ls = Rel.FR))),
        Skill("slide:FL", "Feints", "Reverse Flip Flap", "Slide forward-left on DASH.",
            "Knocks the ball in then out with the same foot.", listOf(Step(240, rs = Rel.FR, ls = Rel.BR))),
        Skill("hold:B", "Feints", "Scotch Move", "Slide backwards on DASH and keep your finger down.",
            "Rolls the ball under the foot to shake off a marker.", listOf(Step(250, rs = Rel.L, ls = Rel.B))),
        Skill("pair:R>L", "Feints", "Scissors Feint", "Slide right, then straight back left without lifting.",
            "Shows the ball one way, then goes the other.", listOf(Step(110, rs = Rel.R), Step(110, rs = Rel.L))),
        Skill("pair:L>R", "Feints", "Reverse Scissors", "Slide left, then straight back right without lifting.",
            "The same feint, starting on the left.", listOf(Step(110, rs = Rel.L), Step(110, rs = Rel.R))),
        Skill("pair:FR>FL", "Feints", "Step Over", "Slide forward-right, then forward-left without lifting.",
            "Steps over the ball to bluff the defender.", listOf(Step(110, rs = Rel.FR), Step(110, rs = Rel.FL))),
        Skill("pair:FL>FR", "Feints", "Reverse Step Over", "Slide forward-left, then forward-right without lifting.",
            "Step over starting on the other foot.", listOf(Step(110, rs = Rel.FL), Step(110, rs = Rel.FR))),
        Skill("pair:B>R", "Feints", "Draw & Open (right)", "Slide backwards, then to the right without lifting.",
            "Pulls the ball back, then opens up to the right.", listOf(Step(120, rs = Rel.B), Step(220, rs = Rel.R, ls = Rel.R))),
        Skill("pair:B>L", "Feints", "Draw & Open (left)", "Slide backwards, then to the left without lifting.",
            "Pulls the ball back, then opens up to the left.", listOf(Step(120, rs = Rel.B), Step(220, rs = Rel.L, ls = Rel.L))),
        Skill("pair:F>B", "Feints", "Step On & Slide", "Slide forward, then straight back without lifting.",
            "Stops the ball dead under the sole.", listOf(Step(120, rs = Rel.F))),
        Skill("pair:B>F", "Feints", "Pull Back & Go", "Slide backwards, then forward without lifting.",
            "A quick drag back, then away again.", listOf(Step(130, rs = Rel.B, ls = Rel.B), Step(260, ls = Rel.F, btn = RB))),
        Skill("cw180", "Feints", "Quick Body Feint (right)", "Draw a half-circle clockwise on DASH.",
            "A shoulder drop to the right that wrong-foots the marker.", listOf(Step(140, rs = Rel.R))),
        Skill("ccw180", "Feints", "Quick Body Feint (left)", "Draw a half-circle anti-clockwise on DASH.",
            "A shoulder drop to the left that wrong-foots the marker.", listOf(Step(140, rs = Rel.L))),
        Skill("pair:F>R", "Feints", "Body Swerve (right)", "Slide forward, then to the right without lifting.",
            "Fakes to go straight, then swerves right at pace.", listOf(Step(120, rs = Rel.R), Step(240, ls = Rel.FR, btn = RB))),
        // ---- flicks and tricks ----
        Skill("tap3", "Tricks", "Rainbow Flick", "Tap DASH three times quickly.",
            "Flicks the ball up and over the defender's head.", listOf(Step(70, btn = R3), Step(60), Step(70, btn = R3))),
        Skill("tap2", "Tricks", "Sombrero Flick", "Tap DASH twice quickly.",
            "Lifts the ball over a close opponent (ball must be off the ground).", listOf(Step(320, ls = Rel.F, btn = R3))),
        Skill("taphold", "Tricks", "Fake Dive", "Tap DASH, then press again and hold.",
            "Throws yourself down to try and win a free kick (experimental).", listOf(Step(500, btn = LB or RB))),
    )

    private val byKey = ALL.associateBy { it.key }
    fun find(key: String): Skill? = byKey[key]
    val GROUPS = listOf("Speed", "Turns", "Feints", "Tricks")
}

/**
 * Reads one finger on the DASH button and says which skill gesture it was. It works on the
 * path only; "forward" is whichever way [heading] points (a unit vector, y up).
 */
class SkillRecognizer(
    private val view: View,
    private val dp: Float,
    private val heading: () -> FloatArray,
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

    private val slideMin get() = 26f * dp

    private fun fire(key: String) {
        val skill = Skills.find(key) ?: return
        fired = true
        onSkill(skill)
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
                if (dir == "F" || dir == "R" || dir == "B" || dir == "L") fire("hold:$dir")
            }
        }
    }

    fun down(x: Float, y: Float) {
        val now = SystemClock.uptimeMillis()
        pts.clear()
        pts.add(floatArrayOf(x, y))
        down = true; downAt = now; fired = false; started = false
        anchorX = x; anchorY = y
        tapHoldArmed = tapCount == 1 && now - lastTapUp < 320L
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

    fun up() {
        if (!down) return
        down = false
        view.removeCallbacks(holdRun)
        view.removeCallbacks(tapHoldRun)
        if (fired) return
        val now = SystemClock.uptimeMillis()
        if (!started) {
            if (now - downAt < 260L) {
                tapCount = if (now - lastTapUp < 320L) tapCount + 1 else 1
                lastTapUp = now
                if (tapCount == 3) {
                    view.removeCallbacks(tap2Run); tapCount = 0; fire("tap3")
                } else if (tapCount == 2) {
                    view.postDelayed(tap2Run, 270L)
                }
            } else {
                tapCount = 0
            }
            return
        }
        tapCount = 0
        if (now - downAt > 700L) return          // a slow drag is not a flick
        classify()?.let { fire(it) }
    }

    fun cancel() {
        down = false; tapCount = 0
        view.removeCallbacks(holdRun); view.removeCallbacks(tapHoldRun); view.removeCallbacks(tap2Run)
    }

    /** 0..7 = F, FR, R, BR, B, BL, L, FL for a move of (dx, dy) on screen, relative to the heading. */
    private fun octant(dx: Float, dy: Float): Int {
        val h = heading()
        val move = Math.toDegrees(atan2((-dy).toDouble(), dx.toDouble()))     // y up
        val face = Math.toDegrees(atan2(h[1].toDouble(), h[0].toDouble()))
        var rel = face - move                                                   // clockwise is positive
        while (rel > 180.0) rel -= 360.0
        while (rel <= -180.0) rel += 360.0
        return (((rel / 45.0).roundToInt() % 8) + 8) % 8
    }

    private fun classify(): String? {
        if (pts.size < 2) return null
        val start = pts.first()
        val end = pts.last()
        // The path as steps of at least 8 dp, so jitter does not count as turning.
        val segs = ArrayList<FloatArray>()
        var ax = start[0]; var ay = start[1]
        for (p in pts) {
            if (hypot(p[0] - ax, p[1] - ay) >= 8f * dp) { segs.add(floatArrayOf(p[0] - ax, p[1] - ay)); ax = p[0]; ay = p[1] }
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
        val clockwise = deg > 0      // screen y points down, so a positive turn looks clockwise
        val sharpDeg = Math.toDegrees(sharpest)

        if (abs(deg) >= 300.0) return if (clockwise) "cw360" else "ccw360"

        // The farthest point is where a zig-zag turns round.
        var apex = pts[0]
        var far = 0f
        for (p in pts) {
            val d = hypot(p[0] - start[0], p[1] - start[1])
            if (d > far) { far = d; apex = p }
        }
        val back = hypot(end[0] - apex[0], end[1] - apex[1])
        if (sharpDeg >= 70.0 && far >= slideMin && back >= 22f * dp) {
            val l1x = apex[0] - start[0]; val l1y = apex[1] - start[1]
            val l2x = end[0] - apex[0]; val l2y = end[1] - apex[1]
            val between = Math.toDegrees(abs(atan2((l1x * l2y - l1y * l2x).toDouble(), (l1x * l2x + l1y * l2y).toDouble())))
            if (between >= 70.0) {
                return "pair:" + Rel.NAMES[octant(l1x, l1y)] + ">" + Rel.NAMES[octant(l2x, l2y)]
            }
        }
        if (abs(deg) >= 110.0 && sharpDeg < 70.0) return if (clockwise) "cw180" else "ccw180"

        val dx = end[0] - start[0]; val dy = end[1] - start[1]
        if (hypot(dx, dy) < slideMin) return null
        return "slide:" + Rel.NAMES[octant(dx, dy)]
    }
}
