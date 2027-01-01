package com.evo.mapper
import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.view.InputDevice
import android.widget.*

class MainActivity : Activity() {
    private lateinit var status: TextView
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        status = TextView(this).apply { textSize = 18f }
        val open = Button(this).apply {
            text = "Включить службу управления"
            setOnClickListener { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        }
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(48, 96, 48, 48)
            addView(status); addView(open)
        })
    }
    override fun onResume() {
        super.onResume()
        val pads = InputDevice.getDeviceIds().toList().mapNotNull { InputDevice.getDevice(it) }
            .filter { it.supportsSource(InputDevice.SOURCE_GAMEPAD) }.joinToString { it.name }
        status.text = "Геймпад: ${pads.ifEmpty { "не найден" }}\n\n1. Включите службу.\n2. Откройте игру.\n3. Нажмите 🎮 и расставьте кнопки.\n"
    }
}
