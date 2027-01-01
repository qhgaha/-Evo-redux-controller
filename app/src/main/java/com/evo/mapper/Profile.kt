package com.evo.mapper
import android.content.Context
import org.json.JSONObject

class Binding(var x: Float, var y: Float, var r: Float = 150f)

class Profile(val name: String, ctx: Context) {
    var gain = 1f
    var alpha = 0.6f
    var vibrate = false
    private val prefs = ctx.getSharedPreferences("profiles", Context.MODE_PRIVATE)
    val binds = LinkedHashMap<String, Binding>()
    var deadzone = 0.15f
    var speed = 35f
    init {
        prefs.getString(name, null)?.let { s ->
            val j = JSONObject(s)
            deadzone = j.optDouble("dz", 0.15).toFloat()
            speed = j.optDouble("speed", 35.0).toFloat()
            gain = j.optDouble("gain", 1.0).toFloat()
            alpha = j.optDouble("alpha", 0.6).toFloat()
            vibrate = j.optBoolean("vib")
            val b = j.getJSONObject("b")
            b.keys().forEach { k ->
                val o = b.getJSONObject(k)
                binds[k] = Binding(o.getDouble("x").toFloat(), o.getDouble("y").toFloat(), o.getDouble("r").toFloat())
            }
        }
    }
    fun save() {
        val b = JSONObject()
        binds.forEach { (k, v) -> b.put(k, JSONObject().put("x", v.x.toDouble()).put("y", v.y.toDouble()).put("r", v.r.toDouble())) }
        prefs.edit().putString(name, JSONObject().put("gain", gain.toDouble()).put("alpha", alpha.toDouble()).put("vib", vibrate).put("dz", deadzone.toDouble()).put("speed", speed.toDouble()).put("b", b).toString()).apply()
    }
}
