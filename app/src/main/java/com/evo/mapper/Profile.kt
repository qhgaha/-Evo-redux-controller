package com.evo.mapper
import android.content.Context
import org.json.JSONObject

class Binding(var x: Float, var y: Float, var r: Float = 150f)

class Profile(private val pkg: String, ctx: Context) {
    private val prefs = ctx.getSharedPreferences("profiles", Context.MODE_PRIVATE)
    val binds = LinkedHashMap<String, Binding>()
    var deadzone = 0.15f
    var speed = 35f
    init {
        prefs.getString(pkg, null)?.let { s ->
            val j = JSONObject(s)
            deadzone = j.optDouble("dz", 0.15).toFloat()
            speed = j.optDouble("speed", 35.0).toFloat()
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
        prefs.edit().putString(pkg, JSONObject().put("dz", deadzone.toDouble()).put("speed", speed.toDouble()).put("b", b).toString()).apply()
    }
}
