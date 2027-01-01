package com.evo.mapper
import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
data class ButtonPoint(val x:Float,val y:Float)
data class GameProfile(val name:String,val points:Map<String,ButtonPoint>)
object ProfileStore {
 private const val P="evo_profiles"; private const val D="profiles"; private const val A="active"
 private fun prefs(c:Context)=c.getSharedPreferences(P,Context.MODE_PRIVATE)
 fun all(c:Context):List<GameProfile> { val a=JSONArray(prefs(c).getString(D,"[]")); return (0 until a.length()).map { i -> val o=a.getJSONObject(i); val po=o.optJSONObject("points")?:JSONObject(); val m=mutableMapOf<String,ButtonPoint>(); po.keys().forEach { k-> val q=po.getJSONObject(k); m[k]=ButtonPoint(q.optDouble("x",.8).toFloat(),q.optDouble("y",.8).toFloat()) }; GameProfile(o.optString("name","Default"),m) } }
 fun save(c:Context,ps:List<GameProfile>) { val a=JSONArray(); ps.forEach { p-> val q=JSONObject(); p.points.forEach { (k,v)->q.put(k,JSONObject().put("x",v.x).put("y",v.y)) }; a.put(JSONObject().put("name",p.name).put("points",q)) }; prefs(c).edit().putString(D,a.toString()).apply() }
 fun activeName(c:Context)=prefs(c).getString(A,"Default")?:"Default"
 fun setActive(c:Context,n:String){prefs(c).edit().putString(A,n).apply()}
 fun active(c:Context)=all(c).firstOrNull{it.name==activeName(c)} ?: GameProfile("Default",mapOf("A" to ButtonPoint(.82f,.82f),"B" to ButtonPoint(.91f,.70f),"X" to ButtonPoint(.72f,.70f),"Y" to ButtonPoint(.82f,.58f)))
}