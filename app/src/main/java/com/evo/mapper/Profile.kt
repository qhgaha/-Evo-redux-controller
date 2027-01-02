package com.evo.mapper
import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

class Binding(var x: Float, var y: Float, var r: Float = 150f) {
    fun copy() = Binding(x, y, r)
    fun same(o: Binding?) = o != null && x == o.x && y == o.y && r == o.r
}

// "Game" is a main profile, "Game/Variant" is its child: only differences are stored.
class Profile(val name: String, ctx: Context) {
    private val prefs = ctx.getSharedPreferences("profiles", Context.MODE_PRIVATE)
    val binds = LinkedHashMap<String, Binding>()
    var deadzone = 0.15f
    var speed = 35f
    var gain = 1f
    var alpha = 0.6f
    var vibrate = false
    var invertLeftY = false
    var invertRightY = false
    val parent: Profile? = if ('/' in name) Profile(name.substringBefore('/'), ctx) else null

    init {
        parent?.let { p ->
            deadzone = p.deadzone; speed = p.speed; gain = p.gain; alpha = p.alpha; vibrate = p.vibrate
            invertLeftY = p.invertLeftY; invertRightY = p.invertRightY
            p.binds.forEach { (k, v) -> binds[k] = v.copy() }
        }
        prefs.getString(name, null)?.let { s ->
            val j = JSONObject(s)
            fun num(k: String, d: Float) = j.optDouble(k, d.toDouble()).toFloat()
            deadzone = num("dz", deadzone); speed = num("speed", speed); gain = num("gain", gain); alpha = num("alpha", alpha)
            vibrate = j.optBoolean("vib", vibrate)
            invertLeftY = j.optBoolean("invL2", invertLeftY); invertRightY = j.optBoolean("invR2", invertRightY)
            j.optJSONArray("del")?.let { a -> for (i in 0 until a.length()) binds.remove(a.getString(i)) }
            val b = j.getJSONObject("b")
            b.keys().forEach { k ->
                val o = b.getJSONObject(k)
                binds[k] = Binding(o.getDouble("x").toFloat(), o.getDouble("y").toFloat(), o.getDouble("r").toFloat())
            }
        }
    }

    fun save() {
        val j = JSONObject()
        fun num(k: String, v: Float, base: Float?) { if (v != base) j.put(k, v.toDouble()) }
        num("dz", deadzone, parent?.deadzone); num("speed", speed, parent?.speed)
        num("gain", gain, parent?.gain); num("alpha", alpha, parent?.alpha)
        if (vibrate != parent?.vibrate) j.put("vib", vibrate)
        if (invertLeftY != parent?.invertLeftY) j.put("invL2", invertLeftY)
        if (invertRightY != parent?.invertRightY) j.put("invR2", invertRightY)
        val b = JSONObject()
        binds.filter { (k, v) -> !v.same(parent?.binds?.get(k)) }.forEach { (k, v) ->
            b.put(k, JSONObject().put("x", v.x.toDouble()).put("y", v.y.toDouble()).put("r", v.r.toDouble()))
        }
        parent?.let { p -> j.put("del", JSONArray((p.binds.keys - binds.keys).toList())) }
        prefs.edit().putString(name, j.put("b", b).toString()).apply()
    }

    fun inherit(key: String) { parent?.binds?.get(key)?.let { binds[key] = it.copy() } }
}
