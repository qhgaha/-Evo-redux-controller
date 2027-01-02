package com.evo.mapper
import android.content.Context
import android.graphics.*
import android.view.View

// Gamepad diagram: red = assigned in the profile, white = pressed now.
class PadView(ctx: Context) : View(ctx) {
    var assigned: Set<String> = emptySet()
    var held: Set<String> = emptySet()
    var stickL = 0f to 0f
    var stickR = 0f to 0f
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; textSize = 2.6f }

    override fun onDraw(c: Canvas) {
        c.scale(width / 100f, width / 100f)
        p.color = 0xFF1C1C22.toInt()
        c.drawRoundRect(8f, 11f, 92f, 55f, 20f, 20f, p)
        fun dot(id: String, x: Float, y: Float, r: Float = 3.4f, on: Boolean = id in held) {
            p.color = if (on) Color.WHITE else if (id in assigned) 0xFFD5202B.toInt() else 0xFF4A4A55.toInt()
            c.drawCircle(x, y, r, p)
            p.color = if (on) Color.BLACK else Color.WHITE
            c.drawText(id, x, y + 1f, p)
        }
        dot("LT", 20f, 5f); dot("LB", 30f, 9f); dot("RT", 80f, 5f); dot("RB", 70f, 9f)
        dot("LS", 24f + stickL.first * 3, 27f + stickL.second * 3, 7f, "L3" in held)
        dot("RS", 63f + stickR.first * 3, 43f + stickR.second * 3, 7f, "R3" in held)
        dot("UP", 37f, 37f); dot("DOWN", 37f, 49f); dot("LEFT", 31f, 43f); dot("RIGHT", 43f, 43f)
        dot("Y", 76f, 21f); dot("X", 69f, 28f); dot("B", 83f, 28f); dot("A", 76f, 35f)
        dot("SELECT", 43f, 24f, 4f); dot("START", 57f, 24f, 4f)
    }
}
