package com.evo.mapper
import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.hardware.usb.UsbManager
import android.os.Bundle
import android.os.CombinedVibration
import android.os.VibrationEffect
import android.provider.Settings
import android.view.*
import android.widget.*
import org.json.JSONObject

class MainActivity : Activity() {
    private lateinit var status: TextView
    private lateinit var list: Spinner
    private val profiles by lazy { getSharedPreferences("profiles", MODE_PRIVATE) }
    private val pressed = LinkedHashSet<String>()
    private var axes = ""
    private val picture by lazy { PadView(this) }
    private var pad: InputDevice? = null

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(40, 100, 40, 40) }
        fun button(t: String, act: () -> Unit) = root.addView(Button(this).apply {
            text = t; setTextColor(Color.WHITE); setBackgroundColor(0xFFB3121B.toInt())
            setOnClickListener { act() }
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = 12 })
        status = TextView(this).apply { textSize = 16f; setTextColor(Color.WHITE) }
        list = Spinner(this)
        val name = EditText(this).apply { hint = "Имя нового профиля"; setTextColor(Color.WHITE); setHintTextColor(Color.GRAY) }
        root.addView(picture, LinearLayout.LayoutParams(-1, (resources.displayMetrics.widthPixels - 80) * 6 / 10))
        root.addView(status)
        list.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                picture.assigned = Profile(list.selectedItem.toString(), this@MainActivity).binds.keys; picture.invalidate()
            }
            override fun onNothingSelected(p: AdapterView<*>?) {}
        }
        button("Включить службу управления") { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        button("Вернуть плавающую панель") {
            getSharedPreferences("state", MODE_PRIVATE).edit().putBoolean("hidden", false).putBoolean("collapsed", false).apply()
            toast("Панель появится при возврате в игру")
        }
        button("Проверить вибрацию") {
            val v = pad?.vibratorManager
            if (v == null || v.vibratorIds.isEmpty()) toast("Вибрация недоступна")
            else v.vibrate(CombinedVibration.createParallel(VibrationEffect.createOneShot(300, 255)))
        }
        root.addView(list); root.addView(name)
        button("Создать профиль") {
            val n = name.text.toString().trim()
            if (n.isEmpty() || '/' in n || profiles.contains(n)) toast("Введите новое имя")
            else { Profile(n, this).save(); refresh() }
        }
        button("Создать дочерний от выбранного") {
            val n = name.text.toString().trim()
            val base = list.selectedItem?.toString()?.substringBefore('/')
            if (base == null || n.isEmpty() || '/' in n || profiles.contains("$base/$n")) toast("Выберите профиль и новое имя")
            else { Profile("$base/$n", this).save(); refresh() }
        }
        button("Удалить профиль") {
            list.selectedItem?.toString()?.let { s ->
                val edit = profiles.edit().remove(s)
                profiles.all.keys.filter { it.startsWith("$s/") }.forEach { edit.remove(it) }
                edit.apply(); refresh()
            }
        }
        button("Экспорт") { pick(Intent.ACTION_CREATE_DOCUMENT, 1) }
        button("Импорт") { pick(Intent.ACTION_OPEN_DOCUMENT, 2) }
        setContentView(ScrollView(this).apply { setBackgroundColor(Color.BLACK); addView(root) })
        root.alpha = 0f; root.animate().alpha(1f).setDuration(300)
        refresh()
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()
    private fun refresh() {
        list.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, profiles.all.keys.sorted())
    }
    private fun pick(action: String, code: Int) = startActivityForResult(
        Intent(action).setType("application/json").addCategory(Intent.CATEGORY_OPENABLE).putExtra(Intent.EXTRA_TITLE, "evo-profiles.json"), code)

    override fun onActivityResult(code: Int, result: Int, data: Intent?) {
        val uri = data?.data ?: return
        if (result != RESULT_OK) return
        try {
            if (code == 1) {
                val all = JSONObject()
                profiles.all.forEach { (k, v) -> all.put(k, JSONObject(v as String)) }
                contentResolver.openOutputStream(uri, "wt")!!.use { it.write(all.toString(2).toByteArray()) }
            } else {
                val all = JSONObject(contentResolver.openInputStream(uri)!!.use { it.readBytes().decodeToString() })
                val edit = profiles.edit()
                all.keys().forEach { k ->
                    val p = all.getJSONObject(k)
                    val b = p.getJSONObject("b")
                    b.keys().forEach { n -> b.getJSONObject(n).run { getDouble("x"); getDouble("y"); getDouble("r") } }
                    edit.putString(k, p.toString())
                }
                edit.apply(); refresh()
            }
            toast("Готово")
        } catch (e: Exception) { toast("Ошибка файла: ${e.message}") }
    }

    private fun show() {
        val d = pad ?: InputDevice.getDeviceIds().toList().mapNotNull { InputDevice.getDevice(it) }
            .firstOrNull { it.supportsSource(InputDevice.SOURCE_GAMEPAD) }.also { pad = it }
        if (d == null) { status.text = "Геймпад не найден. Подключите и нажмите кнопку."; return }
        picture.held = pressed.map { it.removePrefix("BUTTON_").removePrefix("DPAD_").replace("L1", "LB").replace("R1", "RB")
            .replace("L2", "LT").replace("R2", "RT").replace("THUMBL", "L3").replace("THUMBR", "R3") }.toSet()
        picture.invalidate()
        val usb = getSystemService(UsbManager::class.java).deviceList.values
            .any { it.vendorId == d.vendorId && it.productId == d.productId }
        val mode = when {
            d.vendorId == 0x045E -> "Xbox (или GameSir в режиме эмуляции Xbox)"
            d.vendorId == 0x3537 || d.name.contains("GameSir", true) -> "GameSir, Android/HID"
            else -> "HID-геймпад"
        }
        status.text = "${d.name}\nVID %04X PID %04X\nПодключение: %s\nРежим (по признакам): %s\nКнопки: %s\n%s"
            .plus("\nСрывов жестов: ${getSharedPreferences("state", MODE_PRIVATE).getInt("drops", 0)}")
            .format(d.vendorId, d.productId, if (usb) "USB" else "Bluetooth / приёмник", mode, pressed.joinToString(), axes)
    }

    override fun onResume() { super.onResume(); pad = null; show() }

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        if (!e.isFromSource(InputDevice.SOURCE_GAMEPAD)) return super.dispatchKeyEvent(e)
        pad = e.device
        val n = KeyEvent.keyCodeToString(e.keyCode).removePrefix("KEYCODE_")
        if (e.action == KeyEvent.ACTION_DOWN) pressed.add(n) else pressed.remove(n)
        show(); return true
    }

    override fun dispatchGenericMotionEvent(e: MotionEvent): Boolean {
        if (!e.isFromSource(InputDevice.SOURCE_JOYSTICK)) return super.dispatchGenericMotionEvent(e)
        pad = e.device
        picture.stickL = e.getAxisValue(MotionEvent.AXIS_X) to e.getAxisValue(MotionEvent.AXIS_Y)
        picture.stickR = e.getAxisValue(MotionEvent.AXIS_Z) to e.getAxisValue(MotionEvent.AXIS_RZ)
        axes = e.device.motionRanges.map { it.axis }.distinct()
            .joinToString("\n") { "${MotionEvent.axisToString(it)}: %.2f".format(e.getAxisValue(it)) }
        show(); return true
    }
}
