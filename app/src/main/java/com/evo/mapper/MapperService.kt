package com.evo.mapper
import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.accessibilityservice.GestureDescription.StrokeDescription
import android.graphics.*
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
    private var pkg = "default"
    private var editor: View? = null
    private var fab: View? = null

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
        profile = Profile(pkg, this)
        fab = Button(this).apply { text = "🎮"; alpha = 0.5f; setOnClickListener { openEditor() } }
        wm.addView(fab, params(140, 140).apply { gravity = Gravity.TOP or Gravity.START; x = 20; y = 20 })
        listenSticks()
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
        info.motionEventSources = if (editor != null || profile.binds.isNotEmpty()) InputDevice.SOURCE_JOYSTICK else 0
        serviceInfo = info
    }

    override fun onAccessibilityEvent(e: AccessibilityEvent) {
        val p = e.packageName?.toString() ?: return
        if (editor != null || p == pkg || p == packageName || packageManager.getLaunchIntentForPackage(p) == null) return
        pkg = p; profile = Profile(p, this)
        release(); listenSticks()
    }

    private fun release() { keys.clear(); axes.clear(); taps.clear(); ls = PointF(); rs = PointF(); kick() }

    override fun onKeyEvent(e: KeyEvent): Boolean {
        if (!e.isFromSource(InputDevice.SOURCE_GAMEPAD)) return false
        val n = KeyEvent.keyCodeToString(e.keyCode).removePrefix("KEYCODE_").removePrefix("BUTTON_").removePrefix("DPAD_")
        val name = when (n) { "L2" -> "LT"; "R2" -> "RT"; "THUMBL" -> "L3"; "THUMBR" -> "R3"; else -> n }
        if (editor != null) { if (e.action == KeyEvent.ACTION_DOWN) add(name); return true }
        if (e.action == KeyEvent.ACTION_UP) { val had = keys.remove(name); kick(); return had }
        if (name !in profile.binds) return false
        if (keys.add(name)) { taps.add(name); kick() }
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
            profile.binds["LS"]?.let { b -> if (ls.length() > 0) want["LS"] = PointF(b.x + ls.x * b.r, b.y + ls.y * b.r) }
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
                    paint.color = if (n == selected) 0xCC1A9FFF.toInt() else 0x99667788.toInt()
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
        val info = TextView(this).apply { setTextColor(Color.WHITE); text = "Нажмите кнопку или отклоните стик, затем перетащите метку. $pkg" }
        val bar = LinearLayout(this)
        fun button(t: String, act: () -> Unit) = bar.addView(Button(this).apply {
            text = t
            setOnClickListener {
                act(); canvas.invalidate()
            }
        })
        fun show() { info.text = "Мёртвая зона %.2f · камера %.0f".format(profile.deadzone, profile.speed) }
        button("Сохранить") { profile.save(); closeEditor() }
        button("Отмена") { profile = Profile(pkg, this); closeEditor() }
        button("Удалить") { selected?.let { profile.binds.remove(it) } }
        button("Радиус −") { selected?.let { profile.binds[it] }?.let { it.r = max(60f, it.r - 20) } }
        button("Радиус +") { selected?.let { profile.binds[it] }?.let { it.r += 20 } }
        button("Камера −") { profile.speed = max(5f, profile.speed - 5); show() }
        button("Камера +") { profile.speed += 5; show() }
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
