package com.evo.mapper
import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.accessibilityservice.GestureDescription.StrokeDescription
import android.content.Intent
import android.graphics.*
import android.os.VibrationEffect
import android.os.Handler
import android.os.Looper
import android.view.*
import android.view.accessibility.AccessibilityEvent
import android.widget.*
import kotlin.math.*

class MapperService : AccessibilityService() {
    private val main = Handler(Looper.getMainLooper())
    private val wm by lazy { getSystemService(WindowManager::class.java) }
    private lateinit var profile: Profile
    private var pkg = ""
    private var inApp = false
    private var enabled = true
    private val state by lazy { getSharedPreferences("state", MODE_PRIVATE) }
    private var editor: View? = null
    private var fab: LinearLayout? = null

    private val keys = HashSet<String>()
    private val axes = HashSet<String>()
    private val taps = HashSet<String>()
    private var ls = PointF()
    private var rs = PointF()
    private var camera: PointF? = null
    private class Finger(val stroke: StrokeDescription, val end: PointF)
    private val fingers = HashMap<String, Finger>()
    private var busy = false
    private var calibrating = false
    private var noise = 0f

    override fun onServiceConnected() {
        profile = Profile("Общий", this)
        addPanel(); listenSticks()
    }

    private fun load(name: String) { profile = Profile(name, this); release(); listenSticks() }

    private fun addPanel() {
        val bar = LinearLayout(this).apply { setBackgroundColor(0xF0000000.toInt()) }
        val lp = params(-2, -2).apply { gravity = Gravity.TOP or Gravity.START; x = state.getInt("x", 40); y = state.getInt("y", 0) }
        var size = state.getFloat("size", 12f)
        fun item(t: String, act: (Button) -> Unit) = Button(this).apply {
            text = t; textSize = size; setTextColor(0xFFFF3B3B.toInt()); background = null
            minWidth = 0; minimumWidth = 0; isAllCaps = false
            setOnClickListener { act(this) }
            bar.addView(this)
        }
        fun resize(d: Float) {
            size = (size + d).coerceIn(9f, 20f); state.edit().putFloat("size", size).apply()
            for (i in 0 until bar.childCount) (bar.getChildAt(i) as Button).textSize = size
        }
        val handle = item("🎮 ⠿") { for (i in 1 until bar.childCount) bar.getChildAt(i).visibility = View.VISIBLE }
        var sx = 0f; var sy = 0f; var moved = false
        handle.setOnTouchListener { v, e ->
            if (e.action == MotionEvent.ACTION_DOWN) { sx = e.rawX - lp.x; sy = e.rawY - lp.y; moved = false }
            if (e.action == MotionEvent.ACTION_MOVE && hypot(e.rawX - sx - lp.x, e.rawY - sy - lp.y) > 12) moved = true
            if (moved) { lp.x = (e.rawX - sx).toInt(); lp.y = (e.rawY - sy).toInt(); wm.updateViewLayout(bar, lp) }
            if (e.action == MotionEvent.ACTION_UP) {
                if (moved) state.edit().putInt("x", lp.x).putInt("y", lp.y).apply() else v.performClick()
            }
            true
        }
        item("Вкл") { enabled = !enabled; it.text = if (enabled) "Вкл" else "Выкл"; release(); listenSticks() }
        item("Профиль") {
            val names = (getSharedPreferences("profiles", MODE_PRIVATE).all.keys + "Общий").sorted()
            val n = names[(names.indexOf(profile.name) + 1) % names.size]
            state.edit().putString("app:$pkg", n).apply(); load(n); it.text = n
        }
        item("✎") { openEditor() }
        item("A−") { resize(-1f) }
        item("A+") { resize(1f) }
        item("◐") { bar.alpha = if (bar.alpha > 0.5f) bar.alpha - 0.25f else 1f }
        item("⚙") { startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        item("▲") { for (i in 1 until bar.childCount) bar.getChildAt(i).visibility = View.GONE }
        fab = bar
        wm.addView(bar, lp)
        bar.translationY = -100f; bar.animate().translationY(0f).setDuration(250)
    }

    private fun params(w: Int, h: Int) = WindowManager.LayoutParams(w, h,
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
        PixelFormat.TRANSLUCENT).apply {
        layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        fitInsetsTypes = 0
    }

    // Joystick events are consumed by us, so take them only when needed.
    private fun listenSticks() {
        val info = serviceInfo ?: return
        info.motionEventSources = if (!inApp && (editor != null || enabled && profile.binds.isNotEmpty())) InputDevice.SOURCE_JOYSTICK else 0
        serviceInfo = info
    }

    override fun onAccessibilityEvent(e: AccessibilityEvent) {
        val p = e.packageName?.toString() ?: return
        if (p == packageName) {
            if (e.className?.toString() == MainActivity::class.java.name) { inApp = true; closeEditor() }
            return
        }
        if (editor != null || packageManager.getLaunchIntentForPackage(p) == null || (p == pkg && !inApp)) return
        pkg = p; inApp = false
        load(state.getString("app:$p", null) ?: "Общий")
        (fab?.getChildAt(2) as? Button)?.text = profile.name
    }

    private fun release() { keys.clear(); axes.clear(); taps.clear(); ls = PointF(); rs = PointF(); kick() }

    override fun onKeyEvent(e: KeyEvent): Boolean {
        if (!e.isFromSource(InputDevice.SOURCE_GAMEPAD)) return false
        if (inApp || !enabled && editor == null) return false
        val n = KeyEvent.keyCodeToString(e.keyCode).removePrefix("KEYCODE_").removePrefix("BUTTON_").removePrefix("DPAD_")
        val name = when (n) { "L2" -> "LT"; "R2" -> "RT"; "THUMBL" -> "L3"; "THUMBR" -> "R3"; else -> n }
        if (editor != null) { if (e.action == KeyEvent.ACTION_DOWN) add(name); return true }
        if (e.action == KeyEvent.ACTION_UP) { val had = keys.remove(name); kick(); return had }
        if (name !in profile.binds) return false
        if (keys.add(name)) {
            taps.add(name); kick()
            if (profile.vibrate) e.device?.vibratorManager?.defaultVibrator?.takeIf { it.hasVibrator() }
                ?.vibrate(VibrationEffect.createOneShot(25, VibrationEffect.DEFAULT_AMPLITUDE))
        }
        return true
    }

    override fun onMotionEvent(e: MotionEvent) {
        fun a(i: Int) = e.getAxisValue(i)
        val l = PointF(a(MotionEvent.AXIS_X), a(MotionEvent.AXIS_Y))
        val r = PointF(a(MotionEvent.AXIS_Z), a(MotionEvent.AXIS_RZ))
        if (calibrating) { noise = maxOf(noise, hypot(l.x, l.y), hypot(r.x, r.y)); return }
        val now = HashSet<String>()
        if (max(a(MotionEvent.AXIS_LTRIGGER), a(MotionEvent.AXIS_BRAKE)) > 0.3f) now.add("LT")
        if (max(a(MotionEvent.AXIS_RTRIGGER), a(MotionEvent.AXIS_GAS)) > 0.3f) now.add("RT")
        val hx = a(MotionEvent.AXIS_HAT_X); val hy = a(MotionEvent.AXIS_HAT_Y)
        if (hx < -0.5f) now.add("LEFT"); if (hx > 0.5f) now.add("RIGHT")
        if (hy < -0.5f) now.add("UP"); if (hy > 0.5f) now.add("DOWN")
        ls = dead(l); rs = dead(r)
        if (editor != null) {
            now.forEach { add(it) }
            if (ls.length() > 0.5f) add("LS"); if (rs.length() > 0.5f) add("RS")
            return
        }
        taps.addAll(now - axes); axes.clear(); axes.addAll(now); kick()
    }

    // Radial deadzone, rescaled so movement starts from zero.
    private fun dead(p: PointF): PointF {
        val m = p.length(); val d = profile.deadzone
        if (m <= d) return PointF()
        val k = min(1f, (m - d) / (1f - d)) / m
        return PointF(p.x * k, p.y * k)
    }

    private fun kick() { if (!busy) step() }

    // All fingers go into one gesture: a new dispatch would cancel separate ones.
    private fun step() {
        val want = LinkedHashMap<String, PointF>()
        if (editor == null) {
            (keys + axes + taps).forEach { n -> profile.binds[n]?.let { want[n] = PointF(it.x, it.y) } }
            profile.binds["LS"]?.let { b -> if (ls.length() > 0) want["LS"] = PointF(b.x + (ls.x * profile.gain).coerceIn(-1f, 1f) * b.r, b.y + (ls.y * profile.gain).coerceIn(-1f, 1f) * b.r) }
            val b = profile.binds["RS"]
            if (b != null && rs.length() > 0) {
                val c = camera
                val next = if (c == null) PointF(b.x, b.y) else PointF(c.x + rs.x * profile.speed, c.y + rs.y * profile.speed)
                if (hypot(next.x - b.x, next.y - b.y) <= b.r * 2) { camera = next; want["RS"] = next } else camera = null
            } else camera = null
        }
        taps.clear()
        val gesture = GestureDescription.Builder()
        val next = HashMap<String, Finger>()
        var count = 0
        for (id in (fingers.keys + want.keys).take(GestureDescription.getMaxStrokeCount())) {
            val old = fingers[id]
            val target = want[id]
            val b = profile.binds[id]
            val from = old?.end ?: if (id == "LS" && b != null) PointF(b.x, b.y) else target!!
            val to = PointF(max(0f, target?.x ?: from.x), max(0f, target?.y ?: from.y))
            if (to == from) to.x += 1f
            val path = Path().apply { moveTo(max(0f, from.x), max(0f, from.y)); lineTo(to.x, to.y) }
            val s = old?.stroke?.continueStroke(path, 0, 30, target != null)
                ?: StrokeDescription(path, 0, 30, true)
            gesture.addStroke(s); count++
            if (target != null) next[id] = Finger(s, to)
        }
        fingers.clear(); fingers.putAll(next)
        if (count == 0) { busy = false; return }
        busy = dispatchGesture(gesture.build(), object : GestureResultCallback() {
            override fun onCompleted(g: GestureDescription) = step()
            override fun onCancelled(g: GestureDescription) {
                fingers.clear(); camera = null; main.postDelayed({ step() }, 50)
            }
        }, main)
        if (!busy) fingers.clear()
    }

    private fun add(name: String) {
        val m = resources.displayMetrics
        if (name !in profile.binds) {
            profile.binds[name] = Binding(m.widthPixels / 2f, m.heightPixels / 2f)
            editor?.invalidate()
            (editor as? ViewGroup)?.getChildAt(0)?.invalidate()
        }
    }

    private fun openEditor() {
        if (editor != null) return
        val root = FrameLayout(this)
        var selected: String? = null
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 40f; textAlign = Paint.Align.CENTER }
        val canvas = object : View(this) {
            override fun onDraw(c: Canvas) {
                c.drawColor(0x88101820.toInt())
                profile.binds.forEach { (n, b) ->
                    paint.color = if (n == selected) 0xCCFF2D2D.toInt() else 0x99667788.toInt()
                    paint.alpha = (profile.alpha * 255).toInt()
                    c.drawCircle(b.x, b.y, if (n == "LS" || n == "RS") b.r else 60f, paint)
                    paint.color = Color.WHITE; c.drawText(n, b.x, b.y + 14, paint)
                }
            }
            override fun onTouchEvent(e: MotionEvent): Boolean {
                if (e.action == MotionEvent.ACTION_DOWN)
                    selected = profile.binds.entries.minByOrNull { hypot(it.value.x - e.x, it.value.y - e.y) }
                        ?.takeIf { hypot(it.value.x - e.x, it.value.y - e.y) < it.value.r }?.key
                selected?.let { profile.binds[it] }?.let { it.x = e.x; it.y = e.y }
                invalidate(); return true
            }
        }
        val info = TextView(this).apply { setTextColor(Color.WHITE); text = "Нажмите кнопку или отклоните стик, затем перетащите метку. ${profile.name}" }
        val bar = LinearLayout(this)
        fun button(t: String, act: () -> Unit) = bar.addView(Button(this).apply {
            text = t
            setOnClickListener {
                act(); canvas.invalidate()
            }
        })
        fun show() { info.text = "Мёртвая зона %.2f · камера %.0f".format(profile.deadzone, profile.speed) }
        button("Сохранить") { profile.save(); state.edit().putString("app:$pkg", profile.name).apply(); closeEditor() }
        button("Отмена") { profile = Profile(profile.name, this); closeEditor() }
        button("Удалить") { selected?.let { profile.binds.remove(it) } }
        button("Радиус −") { selected?.let { profile.binds[it] }?.let { it.r = max(60f, it.r - 20) } }
        button("Радиус +") { selected?.let { profile.binds[it] }?.let { it.r += 20 } }
        button("Камера −") { profile.speed = max(5f, profile.speed - 5); show() }
        button("Камера +") { profile.speed += 5; show() }
        button("Прозрачность") { profile.alpha = if (profile.alpha > 0.3f) profile.alpha - 0.2f else 1f }
        button("Левый стик −") { profile.gain = max(0.5f, profile.gain - 0.1f); info.text = "Левый стик %.1f".format(profile.gain) }
        button("Левый стик +") { profile.gain = min(2f, profile.gain + 0.1f); info.text = "Левый стик %.1f".format(profile.gain) }
        button("Мёртвая зона −") { profile.deadzone = max(0.05f, profile.deadzone - 0.02f); show() }
        button("Мёртвая зона +") { profile.deadzone = min(0.5f, profile.deadzone + 0.02f); show() }
        button("Вибрация") { profile.vibrate = !profile.vibrate; info.text = "Вибрация: ${if (profile.vibrate) "вкл" else "выкл"}" }
        button("Калибровка") {
            calibrating = true; noise = 0f; info.text = "Отпустите стики и слегка коснитесь их (3 с)"
            main.postDelayed({ calibrating = false; profile.deadzone = (noise + 0.05f).coerceIn(0.08f, 0.4f); show() }, 3000)
        }
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setBackgroundColor(0xEE171D25.toInt()); setPadding(24, 60, 24, 8)
            addView(info); addView(HorizontalScrollView(context).apply { addView(bar) })
        }
        root.addView(canvas)
        root.addView(panel, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
        editor = root
        wm.addView(root, params(-1, -1))
        fab?.visibility = View.GONE
        release(); listenSticks()
    }

    private fun closeEditor() {
        editor?.let { wm.removeView(it) }
        editor = null; calibrating = false; fab?.visibility = View.VISIBLE
        release(); listenSticks()
    }

    override fun onInterrupt() = release()
    override fun onDestroy() {
        main.removeCallbacksAndMessages(null)
        editor?.let { wm.removeView(it) }; fab?.let { wm.removeView(it) }
        super.onDestroy()
    }
}
