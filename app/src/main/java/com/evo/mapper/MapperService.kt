package com.evo.mapper
import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.accessibilityservice.GestureDescription.StrokeDescription
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.graphics.*
import kotlin.concurrent.thread
import android.os.VibrationEffect
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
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
    private val samples = ArrayList<FloatArray>()
    private var rawL = PointF()
    private var rawR = PointF()
    private var lastStep = 0L
    private var ticket = 0
    private var selectDown = false
    private var seen: Triple<IntArray, Int, List<FloatArray>>? = null
    private var seenScale = 1f
    private var selected: String? = null
    private var armed = false
    private var wizard = false

    override fun onServiceConnected() {
        profile = Profile("Общий", this)
        addPanel(); listenSticks()
    }

    private fun load(name: String) { profile = Profile(name, this); release(); listenSticks() }

    private fun profileNames() = getSharedPreferences("profiles", MODE_PRIVATE).all.keys

    private fun choose(n: String) {
        state.edit().putString("app:$pkg", n).apply(); load(n)
        (fab?.getChildAt(2) as? Button)?.text = n
    }

    private fun calibrate(): String {
        if (samples.isEmpty()) return "Нет данных от стиков, настройки не изменены"
        val mean = FloatArray(4) { i -> samples.map { it[i] }.average().toFloat() }
        fun noise(a: Int) = samples.maxOf { hypot(it[a] - mean[a], it[a + 1] - mean[a + 1]) }
        val l = noise(0); val r = noise(2)
        if (l > 0.15f || r > 0.15f || mean.any { abs(it) > 0.25f }) return "Стик двигался, настройки не изменены"
        profile.lx = mean[0]; profile.ly = mean[1]; profile.rx = mean[2]; profile.ry = mean[3]
        profile.deadzone = (l + 0.05f).coerceIn(0.06f, 0.3f); profile.deadR = (r + 0.05f).coerceIn(0.06f, 0.3f)
        return "Калибровка выполнена. Нажмите «Сохранить»"
    }

    // Hidden, collapsed and position survive restarts.
    private fun applyPanel() {
        val bar = fab ?: return
        val small = state.getBoolean("collapsed", true)
        bar.visibility = if (editor != null || state.getBoolean("hidden", false)) View.GONE else View.VISIBLE
        for (i in 1 until bar.childCount) bar.getChildAt(i).visibility = if (small) View.GONE else View.VISIBLE
        (bar.getChildAt(0) as Button).text = if (small) "🎮" else "🎮 ⠿"
    }

    private fun panelState(key: String, value: Boolean) { state.edit().putBoolean(key, value).apply(); applyPanel() }

    private fun addPanel() {
        val bar = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(0xF0000000.toInt()) }
        val lp = params(-2, -2).apply { gravity = Gravity.TOP or Gravity.START; x = state.getInt("x", 40); y = state.getInt("y", 0) }
        var size = state.getFloat("size", 14f)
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
        val handle = item("🎮 ⠿") { panelState("collapsed", false) }
        var sx = 0f; var sy = 0f; var moved = false
        handle.setOnTouchListener { v, e ->
            if (e.action == MotionEvent.ACTION_DOWN) { sx = e.rawX - lp.x; sy = e.rawY - lp.y; moved = false }
            if (e.action == MotionEvent.ACTION_MOVE && hypot(e.rawX - sx - lp.x, e.rawY - sy - lp.y) > 12) moved = true
            if (moved) { val m = resources.displayMetrics
                lp.x = (e.rawX - sx).toInt().coerceIn(0, max(0, m.widthPixels - bar.width)); lp.y = (e.rawY - sy).toInt().coerceIn(0, max(0, m.heightPixels - bar.height)); wm.updateViewLayout(bar, lp) }
            if (e.action == MotionEvent.ACTION_UP) {
                if (moved) state.edit().putInt("x", lp.x).putInt("y", lp.y).apply() else v.performClick()
            }
            true
        }
        item("Вкл") { enabled = !enabled; it.text = if (enabled) "Вкл" else "Выкл"; release(); listenSticks() }
        item("Профиль") {
            val names = (profileNames().map { n -> n.substringBefore('/') } + "Общий").distinct().sorted()
            choose(names[(names.indexOf(profile.name.substringBefore('/')) + 1) % names.size])
        }
        item("✎ Настроить кнопки") { panelState("collapsed", true); openEditor() }
        item("Вариант ▸") {
            val root = profile.name.substringBefore('/')
            val list = listOf(root) + profileNames().filter { n -> n.startsWith("$root/") }.sorted()
            choose(list[(list.indexOf(profile.name) + 1) % list.size])
        }
        item("Новый вариант") {
            val root = profile.name.substringBefore('/')
            var i = 1
            while ("$root/Вариант $i" in profileNames()) i++
            Profile("$root/Вариант $i", this).save(); choose("$root/Вариант $i")
        }
        item("Меньше") { resize(-1f) }
        item("Больше") { resize(1f) }
        item("Прозрачность") { bar.alpha = if (bar.alpha > 0.5f) bar.alpha - 0.25f else 1f; state.edit().putFloat("baralpha", bar.alpha).apply() }
        item("Приложение") { startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        item("Свернуть") { panelState("collapsed", true) }
        item("Скрыть (SELECT+START)") { panelState("hidden", true) }
        fab = bar
        bar.alpha = state.getFloat("baralpha", 1f)
        wm.addView(bar, lp)
        applyPanel()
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
        if (!inApp && !e.isFullScreen && !state.contains("app:$p")) return
        pkg = p; inApp = false; applyPanel()
        load(state.getString("app:$p", null) ?: "Общий")
        if (!state.contains("app:$p") && packageManager.getApplicationInfo(p, 0).category == ApplicationInfo.CATEGORY_GAME)
            Toast.makeText(this, "Новая игра: 🎮 → Настроить кнопки → Автопоиск", Toast.LENGTH_LONG).show()
        (fab?.getChildAt(2) as? Button)?.text = profile.name
    }

    private fun release() { keys.clear(); axes.clear(); taps.clear(); rawL = PointF(); rawR = PointF(); ls = PointF(); rs = PointF(); kick() }

    override fun onKeyEvent(e: KeyEvent): Boolean {
        if (!e.isFromSource(InputDevice.SOURCE_GAMEPAD)) return false
        if (name == "SELECT") selectDown = e.action == KeyEvent.ACTION_DOWN
        if (name == "START" && selectDown && e.action == KeyEvent.ACTION_DOWN && editor == null) {
            panelState("hidden", !state.getBoolean("hidden", false)); return true
        }
        if (inApp || !enabled && editor == null) return false
        val n = KeyEvent.keyCodeToString(e.keyCode).removePrefix("KEYCODE_").removePrefix("BUTTON_").removePrefix("DPAD_")
        val name = if (e.keyCode == 0) "SCAN${e.scanCode}" else when (n) { "L1" -> "LB"; "R1" -> "RB"; "L2" -> "LT"; "R2" -> "RT"; "THUMBL" -> "L3"; "THUMBR" -> "R3"; else -> n }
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
        val d = e.device ?: return
        val z = d.getMotionRange(MotionEvent.AXIS_Z)
        // Pads differ: right stick is on Z/RZ, or on RX/RY with triggers on Z/RZ.
        val rx = d.getMotionRange(MotionEvent.AXIS_RX) != null && d.getMotionRange(MotionEvent.AXIS_RY) != null &&
            (z == null || z.min >= 0f)
        val r = if (rx) PointF(a(MotionEvent.AXIS_RX), a(MotionEvent.AXIS_RY))
            else PointF(a(MotionEvent.AXIS_Z), a(MotionEvent.AXIS_RZ))
        if (calibrating) { samples.add(floatArrayOf(l.x, l.y, r.x, r.y)); return }
        fun t(i: Int) = d.getMotionRange(i)?.let { if (it.range > 0) (a(i) - it.min) / it.range else 0f } ?: 0f
        val now = HashSet<String>()
        if (maxOf(t(MotionEvent.AXIS_LTRIGGER), t(MotionEvent.AXIS_BRAKE), if (rx) t(MotionEvent.AXIS_Z) else 0f) > 0.3f) now.add("LT")
        if (maxOf(t(MotionEvent.AXIS_RTRIGGER), t(MotionEvent.AXIS_GAS), if (rx) t(MotionEvent.AXIS_RZ) else 0f) > 0.3f) now.add("RT")
        val hx = a(MotionEvent.AXIS_HAT_X); val hy = a(MotionEvent.AXIS_HAT_Y)
        if (hx < -0.5f) now.add("LEFT"); if (hx > 0.5f) now.add("RIGHT")
        if (hy < -0.5f) now.add("UP"); if (hy > 0.5f) now.add("DOWN")
        rawL = l; rawR = r
        if (editor != null) {
            now.forEach { add(it) }
            if (l.length() > 0.5f) add("LS"); if (r.length() > 0.5f) add("RS")
            return
        }
        taps.addAll(now - axes); axes.clear(); axes.addAll(now); kick()
    }

    private fun kick() { if (!busy) step() }

    // All fingers go into one gesture: a new dispatch would cancel separate ones.
    private fun step() {
        val want = LinkedHashMap<String, PointF>()
        val time = SystemClock.uptimeMillis()
        val dt = (time - lastStep).coerceIn(8L, 50L).toFloat()
        lastStep = time
        fun filter(cur: PointF, raw: PointF, cx: Float, cy: Float, dz: Float, s: Float, invert: Boolean): PointF {
            val t = Stick.shape(raw.x, raw.y, cx, cy, dz)
            return PointF(Stick.smooth(cur.x, t[0], dt, s), Stick.smooth(cur.y, if (invert) -t[1] else t[1], dt, s))
        }
        ls = filter(ls, rawL, profile.lx, profile.ly, profile.deadzone, profile.smoothL, profile.invertLeftY)
        rs = filter(rs, rawR, profile.rx, profile.ry, profile.deadR, profile.smoothR, profile.invertRightY)
        if (editor == null) {
            (keys + axes + taps).forEach { n -> profile.binds[n]?.let { want[n] = PointF(it.x, it.y) } }
            profile.binds["LS"]?.let { b -> if (ls.length() > 0) want["LS"] = PointF(b.x + (ls.x * profile.gain).coerceIn(-1f, 1f) * b.r, b.y + (ls.y * profile.gain).coerceIn(-1f, 1f) * b.r) }
            val b = profile.binds["RS"]
            if (b != null && rs.length() > 0) {
                val m = resources.displayMetrics
                val left = min(b.x, max(m.widthPixels * 0.45f, b.x - m.widthPixels * 0.18f))
                val right = min(m.widthPixels - 5f, b.x + m.widthPixels * 0.18f)
                val top = max(5f, b.y - m.heightPixels * 0.28f)
                val bottom = min(m.heightPixels - 5f, b.y + m.heightPixels * 0.28f)
                val c = camera
                val len = rs.length()
                // A new swipe starts on the side opposite to the movement, so it lasts as long as possible.
                val next = if (c == null) PointF(
                    (b.x - rs.x / len * (right - left) * 0.45f).coerceIn(min(left, right), right),
                    (b.y - rs.y / len * (bottom - top) * 0.45f).coerceIn(min(top, bottom), bottom))
                else PointF(c.x + rs.x * len * profile.speed * dt / 30f, c.y + rs.y * len * profile.speed * dt / 30f)
                if (c == null || next.x in left..right && next.y in top..bottom) { camera = next; want["RS"] = next }
                else camera = null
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
            val s = old?.stroke?.continueStroke(path, 0, 16, target != null)
                ?: StrokeDescription(path, 0, 16, true)
            gesture.addStroke(s); count++
            if (target != null) next[id] = Finger(s, to)
        }
        fingers.clear(); fingers.putAll(next)
        if (count == 0) { busy = false; return }
        val id = ++ticket
        main.postDelayed({ if (id == ticket && busy) { busy = false; fingers.clear(); camera = null; step() } }, 500)
        busy = dispatchGesture(gesture.build(), object : GestureResultCallback() {
            override fun onCompleted(g: GestureDescription) { if (id == ticket) step() }
            override fun onCancelled(g: GestureDescription) {
                if (id != ticket) return
                state.edit().putInt("drops", state.getInt("drops", 0) + 1).apply()
                fingers.clear(); camera = null; main.postDelayed({ step() }, 50)
            }
        }, main)
        if (!busy) fingers.clear()
    }

    private fun add(name: String) {
        if (wizard) return
        val m = resources.displayMetrics
        if (armed || name !in profile.binds) profile.binds[name] = Binding(m.widthPixels / 2f, m.heightPixels / 2f)
        armed = false; selected = name
        (editor as? ViewGroup)?.getChildAt(0)?.invalidate()
    }

    private fun openEditor() {
        if (editor != null) return
        val root = FrameLayout(this)
        selected = null; armed = false; seen = null
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 40f; textAlign = Paint.Align.CENTER }
        val canvas = object : View(this) {
            override fun onDraw(c: Canvas) {
                c.drawColor(0x88000000.toInt())
                profile.binds.forEach { (n, b) ->
                    paint.color = if (n == selected) 0xFFFF2D2D.toInt() else 0xFF667788.toInt()
                    paint.alpha = (profile.alpha * 255).toInt()
                    c.drawCircle(b.x, b.y, if (n == "LS" || n == "RS") b.r else b.r * 0.4f, paint)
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
        root.addView(canvas)
        val info = TextView(this).apply { setTextColor(Color.WHITE); maxWidth = 600; text = profile.name }
        fun floating(id: String, title: String, defY: Float, actions: List<Pair<String, () -> Unit>>): LinearLayout {
            val panel = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; setBackgroundColor(0xF0140000.toInt()); setPadding(16, 8, 16, 8)
                pivotX = 0f; pivotY = 0f
                x = state.getFloat("${id}x", 40f); y = state.getFloat("${id}y", defY)
                scaleX = state.getFloat("${id}s", 1f); scaleY = scaleX
                alpha = state.getFloat("${id}a", 1f)
            }
            fun keep() = state.edit().putFloat("${id}x", panel.x).putFloat("${id}y", panel.y)
                .putFloat("${id}s", panel.scaleX).putFloat("${id}a", panel.alpha).apply()
            fun small(t: String, act: () -> Unit) = Button(this).apply {
                text = t; textSize = 12f; isAllCaps = false; setTextColor(Color.WHITE)
                setBackgroundColor(0xFF7A0C12.toInt())
                setOnClickListener { act(); keep(); canvas.invalidate() }
            }
            fun scale(d: Float) { panel.scaleX = (panel.scaleX + d).coerceIn(0.6f, 1.6f); panel.scaleY = panel.scaleX }
            val handle = TextView(this).apply { text = "⠿ $title   "; textSize = 16f; setTextColor(0xFFFF3B3B.toInt()) }
            var dx = 0f; var dy = 0f
            handle.setOnTouchListener { _, e ->
                if (e.action == MotionEvent.ACTION_DOWN) { dx = e.rawX - panel.x; dy = e.rawY - panel.y }
                if (e.action == MotionEvent.ACTION_MOVE) {
                    panel.x = (e.rawX - dx).coerceIn(0f, max(0f, root.width - 150f))
                    panel.y = (e.rawY - dy).coerceIn(0f, max(0f, root.height - 100f))
                }
                if (e.action == MotionEvent.ACTION_UP) keep()
                true
            }
            panel.addView(LinearLayout(this).apply {
                addView(handle)
                addView(small("−") { scale(-0.1f) }, 100, 100); addView(small("+") { scale(0.1f) }, 100, 100)
                addView(small("◐") { panel.alpha = if (panel.alpha > 0.5f) panel.alpha - 0.2f else 1f }, 100, 100)
            })
            panel.addView(GridLayout(this).apply {
                columnCount = 3
                actions.forEach { (t, act) -> addView(small(t, act)) }
            })
            root.addView(panel, FrameLayout.LayoutParams(-2, -2))
            return panel
        }
        fun show() { info.text = "%s\nЗона %.2f · камера %.0f · стик %.1f · вибро %s\nИнверсия Y: левый %s, правый %s\nЗона R %.2f · плавность %.1f / %.1f".format(
            profile.name, profile.deadzone, profile.speed, profile.gain, if (profile.vibrate) "вкл" else "выкл",
            if (profile.invertLeftY) "да" else "нет", if (profile.invertRightY) "да" else "нет", profile.deadR, profile.smoothL, profile.smoothR) }
        fun change(act: () -> Unit): () -> Unit = { act(); show() }
        fun bind() = selected?.let { profile.binds[it] }
        floating("main", "Редактор", 60f, listOf(
            "Сохранить" to { learn(); profile.save(); state.edit().putString("app:$pkg", profile.name).apply(); (fab?.getChildAt(2) as? Button)?.text = profile.name; closeEditor() },
            "Отмена" to { profile = Profile(state.getString("app:$pkg", null) ?: "Общий", this); closeEditor() },
            "Автопоиск" to { autoDetect(info) },
            "Добавить кнопку" to { armed = true; info.text = "Нажмите кнопку, триггер или отклоните стик" },
            "Удалить" to { selected?.let { profile.binds.remove(it) }; Unit },
            "Как в основном" to { selected?.let { profile.inherit(it) }; Unit }
        )).addView(info)
        floating("cfg", "Настройки", 500f, listOf(
            "Размер −" to { bind()?.let { it.r = max(60f, it.r - 20) }; Unit },
            "Размер +" to { bind()?.let { it.r += 20 }; Unit },
            "Прозрачность" to { profile.alpha = if (profile.alpha > 0.3f) profile.alpha - 0.2f else 1f },
            "Камера −" to change { profile.speed = max(5f, profile.speed - 5) },
            "Камера +" to change { profile.speed += 5 },
            "Вибрация" to change { profile.vibrate = !profile.vibrate },
            "Стик −" to change { profile.gain = max(0.5f, profile.gain - 0.1f) },
            "Стик +" to change { profile.gain = min(2f, profile.gain + 0.1f) },
            "Зона −" to change { profile.deadzone = max(0.05f, profile.deadzone - 0.02f) },
            "Зона +" to change { profile.deadzone = min(0.5f, profile.deadzone + 0.02f) },
            "Левый Y" to change { profile.invertLeftY = !profile.invertLeftY },
            "Правый Y" to change { profile.invertRightY = !profile.invertRightY },
            "Мастер Evo Redux" to { closeEditor(); evoWizard() },
            "Зона R −" to change { profile.deadR = max(0.05f, profile.deadR - 0.02f) },
            "Зона R +" to change { profile.deadR = min(0.5f, profile.deadR + 0.02f) },
            "Плавность L −" to change { profile.smoothL = max(0f, profile.smoothL - 0.1f) },
            "Плавность L +" to change { profile.smoothL = min(1f, profile.smoothL + 0.1f) },
            "Плавность R −" to change { profile.smoothR = max(0f, profile.smoothR - 0.1f) },
            "Плавность R +" to change { profile.smoothR = min(1f, profile.smoothR + 0.1f) },
            "Калибровка" to {
                calibrating = true; samples.clear(); info.text = "Не трогайте стики, лишь слегка постучите по ним (3 с)"
                main.postDelayed({ calibrating = false; info.text = calibrate() }, 3000)
                Unit
            }
        ))
        show()
        editor = root
        wm.addView(root, params(-1, -1))
        fab?.visibility = View.GONE
        release(); listenSticks()
    }

    // One screenshot with the editor hidden; nothing is stored or sent anywhere.
    private fun autoDetect(info: TextView) {
        val root = editor ?: return
        root.visibility = View.INVISIBLE
        fun done(text: String) { root.visibility = View.VISIBLE; info.text = text }
        main.postDelayed({
            takeScreenshot(Display.DEFAULT_DISPLAY, mainExecutor, object : TakeScreenshotCallback {
                override fun onSuccess(result: ScreenshotResult) {
                    val hard = Bitmap.wrapHardwareBuffer(result.hardwareBuffer, result.colorSpace)
                    val soft = hard?.copy(Bitmap.Config.ARGB_8888, false)
                    result.hardwareBuffer.close()
                    if (soft == null) return done("Не удалось прочитать снимок")
                    thread {
                        val w = 640
                        val h = soft.height * w / soft.width
                        val px = IntArray(w * h)
                        Bitmap.createScaledBitmap(soft, w, h, true).getPixels(px, 0, w, 0, 0, w, h)
                        val circles = Detector.find(px, w, h)
                        val icons = state.all.filterKeys { it.startsWith("icon:") }.map { (k, v) ->
                            k.removePrefix("icon:") to (v as String).split(",").map { it.toFloat() }.toFloatArray()
                        }.toMap()
                        val found = Detector.recognize(px, w, h, circles, icons)
                        seen = Triple(px, h, circles); seenScale = soft.width.toFloat() / w
                        main.post { if (editor === root) done(place(found, soft.width.toFloat() / w, soft.width, soft.height)) }
                    }
                }
                override fun onFailure(errorCode: Int) = done("Снимок запрещён или не удался (код $errorCode)")
            })
        }, 400)
    }

    private fun place(found: Map<String, FloatArray>, k: Float, w: Int, h: Int): String {
        if (found.isEmpty()) return "Кнопки не найдены. Повторите во время игры"
        if (profile.name == "Общий" && pkg.isNotEmpty()) profile = Profile(
            packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString().replace('/', ' '), this)
        found.forEach { (n, c) ->
            val radius = c[2] * k
            profile.binds[n] = Binding(c[0] * k, c[1] * k, if (n == "LS") radius else radius / 0.4f)
        }
        if ("RS" !in profile.binds) profile.binds["RS"] = Binding(w * 0.7f, h * 0.4f, h * 0.15f)
        (editor as? ViewGroup)?.getChildAt(0)?.invalidate()
        return "Найдено: ${found.keys.joinToString()}. Проверьте роли и нажмите «Сохранить»"
    }

    // The user taps each real HUD button once; the gamepad layout follows console shooter conventions.
    private fun evoWizard() {
        val steps = listOf("LS" to "центр джойстика движения", "RS" to "пустое место справа для камеры",
            "RT" to "огонь / удар", "LT" to "прицел", "A" to "прыжок", "B" to "присесть", "X" to "перезарядка",
            "Y" to "подобрать / действие", "L3" to "бег", "RB" to "быстрое лечение", "LEFT" to "оружие 1",
            "RIGHT" to "оружие 2", "SELECT" to "рюкзак", "UP" to "карта")
        val draft = Profile("Evo Redux", this)
        draft.invertLeftY = false; draft.invertRightY = false
        var i = 0
        val text = TextView(this).apply { textSize = 18f; setTextColor(Color.WHITE) }
        fun show() { text.text = "${i + 1}/${steps.size}  Коснитесь: ${steps[i].second}  →  ${steps[i].first}" }
        fun next() {
            if (++i < steps.size) return show()
            draft.save(); state.edit().putString("app:$pkg", draft.name).apply()
            closeEditor(); choose(draft.name)
        }
        val root = FrameLayout(this)
        root.setOnTouchListener { _, e ->
            if (e.action == MotionEvent.ACTION_UP) {
                val h = root.height.toFloat()
                val key = steps[i].first
                draft.binds[key] = Binding(e.rawX, e.rawY, if (key == "LS") h * 0.13f else if (key == "RS") h * 0.2f else 150f)
                next()
            }
            true
        }
        val bar = LinearLayout(this).apply {
            setBackgroundColor(0xE0000000.toInt()); setPadding(20, 10, 20, 10)
            addView(text)
            addView(Button(context).apply { this.text = "Пропустить"; setOnClickListener { draft.binds.remove(steps[i].first); next() } })
            addView(Button(context).apply { this.text = "Отмена"; setOnClickListener { closeEditor() } })
        }
        root.addView(bar, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL))
        show()
        editor = root; wizard = true
        wm.addView(root, params(-1, -1))
        fab?.visibility = View.GONE
        release(); listenSticks()
    }

    // Remember the icon under each saved marker, so the next search names buttons by picture.
    private fun learn() {
        val (px, h, circles) = seen ?: return
        val edit = state.edit()
        profile.binds.filterKeys { it != "RS" && it != "LS" }.forEach { (n, b) ->
            circles.firstOrNull { hypot(it[0] * seenScale - b.x, it[1] * seenScale - b.y) < it[2] * seenScale }?.let { c ->
                Detector.signature(px, 640, h, c[0], c[1], c[2])?.let { edit.putString("icon:$n", it.joinToString(",")) }
            }
        }
        edit.apply()
    }

    private fun closeEditor() {
        editor?.let { wm.removeView(it) }
        editor = null; calibrating = false; wizard = false; applyPanel()
        release(); listenSticks()
    }

    override fun onInterrupt() = release()
    override fun onDestroy() {
        main.removeCallbacksAndMessages(null)
        editor?.let { wm.removeView(it) }; fab?.let { wm.removeView(it) }
        super.onDestroy()
    }
}
