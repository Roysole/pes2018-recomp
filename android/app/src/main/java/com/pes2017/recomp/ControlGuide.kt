package com.pes2017.recomp

import android.app.AlertDialog
import android.content.Context
import android.graphics.Typeface
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/** The in-game help: how to shoot, pass, defend and dribble with the football pad. */
object ControlGuide {

    private val BASICS = listOf(
        "MOVE (Left Stick)" to "Touch anywhere on the left half and drag. The stick floats under your thumb " +
            "for smooth 360-degree turning. A quick tap on the left half switches player.",
        "SHOOT" to "Attack: Tap = Normal shot  •  Swipe up = Chip / Lob shot  •  Swipe down = Finesse (controlled) shot.\n" +
            "Defense: Tap = Call teammate to press.",
        "PASS" to "Attack: Tap = Short pass (hold slightly longer for power)  •  Swipe up = Lofted pass / Cross  •  Swipe down = 1-2 Pass (Give & Go).\n" +
            "Defense: Tap = Press / Close down  •  Swipe up = Sliding tackle.",
        "THROUGH" to "Attack: Tap = Through pass  •  Swipe up = Lobbed through ball.\n" +
            "Defense: Tap = GK Rush (hold)  •  Swipe down = Switch player (cursor change).",
        "DASH" to "Hold to sprint (Attack & Defense). Flicks, slides, zig-zags, circles and multi-taps on DASH " +
            "trigger dribbling skills listed below. Sprint is automatically released during skill feints so they trigger reliably.",
        "FAKE SHOT" to "Tap SHOOT, then quickly tap PASS before the kick to cancel into a fake shot.",
    )

    private val OTHER = listOf(
        "MATCH / MENU chip" to "Starts on MENU. In menus: drag to move the selection, tap to select, BACK goes back. " +
            "Tap the chip to switch to MATCH before kick-off, and back to MENU for pauses and substitutions.",
        "START / SELECT" to "At the top in MATCH MODE and bottom-center in MENU MODE. Held briefly automatically so " +
            "cutscenes, replays, pauses, and substitution screens always register them.",
    )

    fun show(ctx: Context) {
        val d = ctx.resources.displayMetrics.density
        val pad = (16 * d).toInt()
        val column = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad / 2, pad, pad)
        }

        fun heading(text: String) = column.addView(TextView(ctx).apply {
            this.text = text
            textSize = 17f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, (16 * d).toInt(), 0, (4 * d).toInt())
        })
        fun entry(title: String, body: String) = column.addView(TextView(ctx).apply {
            this.text = "$title\n$body"
            textSize = 14f
            setPadding(0, (4 * d).toInt(), 0, (6 * d).toInt())
        })

        heading("Unified match controls (Attack & Defense)")
        BASICS.forEach { entry(it.first, it.second) }
        heading("Menus and modes")
        OTHER.forEach { entry(it.first, it.second) }

        heading("Dribbling skills (on DASH)")
        column.addView(TextView(ctx).apply {
            text = "Every skill is a gesture on the DASH button. Directions are relative to the way your player " +
                "is running: forward is the way you are moving. A skill only triggers if the player has it in PES 2018."
            textSize = 13f
        })
        for (group in Skills.GROUPS) {
            heading(when (group) {
                "Speed" -> "Speed"
                "Turns" -> "Turns & eFootball Flicks"
                "Feints" -> "Feints"
                else -> "Flicks and tricks"
            })
            Skills.ALL.filter { it.group == group }.forEach { skill ->
                column.addView(TextView(ctx).apply {
                    text = "${skill.name}\nHow: ${skill.how}\nDoes: ${skill.does}"
                    textSize = 14f
                    setPadding(0, (4 * d).toInt(), 0, (8 * d).toInt())
                })
            }
        }

        val scroll = ScrollView(ctx).apply { addView(column) }
        AlertDialog.Builder(ctx)
            .setTitle("Control guide")
            .setView(scroll)
            .setPositiveButton("Close", null)
            .show()
    }
}
