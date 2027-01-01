
package com.evo.mapper

import android.app.*
import android.content.*
import android.hardware.input.InputManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.InputDevice
import android.widget.*

class MainActivity : Activity() {

    lateinit var status: TextView
    lateinit var spinner: Spinner

    val im by lazy {
        getSystemService(Context.INPUT_SERVICE) as InputManager
    }

    var ps = mutableListOf<GameProfile>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        ps = ProfileStore.all(this).toMutableList()

        if (ps.isEmpty()) {
            ps.add(ProfileStore.active(this))
            ProfileStore.save(this, ps)
        }

        val l = LinearLayout(this).apply {
            orientation = 1
            setPadding(24, 32, 24, 24)
        }

        l.addView(TextView(this).apply {
            text = "EVO CONTROLLER MAPPER 0.2"
            textSize = 23f
        })

        status = TextView(this)
        l.addView(status)

        l.addView(TextView(this).apply {
            text = "Active profile"
        })

        spinner = Spinner(this)
        l.addView(spinner)
        refresh()

        spinner.onItemSelectedListener =
            object : android.widget.AdapterView.OnItemSelectedListener {

                override fun onNothingSelected(
                    p: android.widget.AdapterView<*>?
                ) {}

                override fun onItemSelected(
                    p: android.widget.AdapterView<*>?,
                    v: android.view.View?,
                    i: Int,
                    id: Long
                ) {
                    ps.getOrNull(i)?.let {
                        ProfileStore.setActive(
                            this@MainActivity,
                            it.name
                        )
                    }
                }
            }

        l.addView(btn("Create profile") {
            dialog("New profile", "Game name") { n ->
                if (ps.none { it.name.equals(n, true) }) {
                    ps.add(
                        GameProfile(
                            n,
                            ProfileStore.active(this).points
                        )
                    )
                    ProfileStore.setActive(this, n)
                    save()
                }
            }
        })

        l.addView(btn("Rename active profile") {
            val old = ProfileStore.activeName(this)

            dialog("Rename profile", old) { n ->
                val i = ps.indexOfFirst { it.name == old }

                if (
                    i >= 0 &&
                    n.isNotBlank() &&
                    ps.none { it.name.equals(n, true) }
                ) {
                    ps[i] = ps[i].copy(name = n)
                    ProfileStore.setActive(this, n)
                    save()
                }
            }
        })

        l.addView(btn("Delete active profile") {
            val old = ProfileStore.activeName(this)

            if (ps.size > 1) {
                ps.removeAll { it.name == old }
                ProfileStore.setActive(this, ps.first().name)
                save()
            } else {
                Toast.makeText(
                    this,
                    "Keep at least one profile",
                    Toast.LENGTH_SHORT
                ).show()
            }
        })

        l.addView(btn("Refresh controller list") {
            refreshDevices()
        })

        l.addView(btn("Enable Accessibility service") {
            startActivity(
                Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
            )
        })

        l.addView(btn("Allow overlay") {
            startActivity(
                Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:$packageName")
                )
            )
        })

        l.addView(btn("Start overlay") {
            startService(
                Intent(this, OverlayService::class.java)
            )
        })

        l.addView(TextView(this).apply {
            text = "Profiles save locally. This version maps A/B/X/Y only; drag editor, analog sticks and triggers are not implemented yet."
        })

        setContentView(
            ScrollView(this).apply {
                addView(l)
            }
        )

        refreshDevices()
    }

    fun btn(s: String, f: () -> Unit) =
        Button(this).apply {
            text = s
            setOnClickListener { f() }
        }

    fun dialog(
        title: String,
        hint: String,
        done: (String) -> Unit
    ) {
        val e = EditText(this).apply {
            setText(if (title.startsWith("Rename")) hint else "")
            if (!title.startsWith("Rename")) {
                this.hint = hint
            }
        }

        AlertDialog.Builder(this)
            .setTitle(title)
            .setView(e)
            .setPositiveButton("Save") { _, _ ->
                val n = e.text.toString().trim()
                if (n.isNotEmpty()) done(n)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    fun refresh() {
        spinner.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            ps.map { it.name }
        )

        spinner.setSelection(
            ps.indexOfFirst {
                it.name == ProfileStore.activeName(this)
            }.coerceAtLeast(0)
        )
    }

    fun save() {
        ProfileStore.save(this, ps)
        refresh()
    }

    fun refreshDevices() {
        val d = im.inputDeviceIds
            .toList()
            .mapNotNull { id ->
                im.getInputDevice(id)
                    ?.takeIf { device ->
                        device.sources and (
                            InputDevice.SOURCE_GAMEPAD or
                            InputDevice.SOURCE_JOYSTICK
                        ) != 0
                    }
                    ?.name
            }

        status.text = "Controllers: " +
            d.joinToString().ifBlank {
                "not detected — pair Xbox over Bluetooth"
            }
    }
}
