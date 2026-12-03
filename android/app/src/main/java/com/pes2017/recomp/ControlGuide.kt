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
        "MOVE" to "Touch anywhere on the left half and drag. The stick appears under your thumb. " +
            "Push past its outer ring for a moment to lock sprint on. A quick tap on the left half changes player.",
        "SHOOT" to "Tap: normal shot.  Swipe down: finesse shot.  Swipe up: chip / lob shot.",
        "PASS" to "Tap: pass (hold a little longer for more power).  Swipe up: lobbed pass.",
        "THROUGH" to "Tap: through pass.  Swipe up: lobbed through ball.",
        "DASH" to "Hold to sprint. Taps, slides, zig-zags and circles on DASH are the dribbling skills, listed below.",
    )

    private val DEFENDING = listOf(
        "ATK / DEF chip" to "Tap the small ATK chip at the top to switch to DEF when you lose the ball, and back again when you win it.",
        "PRESS" to "Tap: close the player down.  Swipe up: call a teammate to press.",
        "SWITCH" to "Tap: change to the nearest player.  Swipe up: goalkeeper rush.",
        "SLIDE" to "Tap: slide tackle.",
    )

    private val OTHER = listOf(
        "MATCH / MENU chip" to "Starts on MENU. In menus: drag to move the selection, tap to select, BACK goes back. " +
            "Tap the chip to switch to MATCH before kick-off, and back to MENU for pauses and substitutions.",
        "START / SELECT" to "At the top of the screen in a match. They are held for a moment so cutscenes and menus register them.",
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

        heading("The basics")
        BASICS.forEach { entry(it.first, it.second) }
        heading("Defending")
        DEFENDING.forEach { entry(it.first, it.second) }
        heading("Menus and modes")
        OTHER.forEach { entry(it.first, it.second) }

        heading("Dribbling skills")
        column.addView(TextView(ctx).apply {
            text = "Every skill is a gesture on the DASH button. Directions are relative to the way your player " +
                "is running: forward is the way you are moving. \"Without lifting\" means one continuous zig-zag. " +
                "A skill only works if the player has it in the game."
            textSize = 13f
        })
        for (group in Skills.GROUPS) {
            heading(when (group) {
                "Speed" -> "Speed"
                "Turns" -> "Turns"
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
