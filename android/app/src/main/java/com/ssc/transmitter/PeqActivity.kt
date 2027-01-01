package com.ssc.transmitter

import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.content.res.ColorStateList
import android.view.View
import android.widget.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import java.util.Locale
import kotlin.math.roundToInt

/** Clean graphic EQ editor plus the existing parametric preset importer. */
class PeqActivity : AppCompatActivity() {
    private val app get() = applicationContext as SscApp
    private lateinit var list: LinearLayout
    private lateinit var status: TextView
    private val picker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) importPreset(uri)
    }

    private val bg = 0xFF0D0F12.toInt()
    private val surface = 0xFF171A20.toInt()
    private val raised = 0xFF222630.toInt()
    private val accent = 0xFFB8F36B.toInt()
    private val text = 0xFFF2F3F5.toInt()
    private val muted = 0xFF9AA1AD.toInt()
    private val frequencies = doubleArrayOf(31.5, 63.0, 125.0, 250.0, 500.0,
        1000.0, 2000.0, 4000.0, 8000.0, 16000.0)
    private val frequencyLabels = arrayOf("31", "63", "125", "250", "500",
        "1k", "2k", "4k", "8k", "16k")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = bg
        window.navigationBarColor = bg
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(16), dp(20), dp(16))
            setBackgroundColor(bg)
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
        }
        val heading = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        heading.addView(label("AUDIO PROCESSING", 10f, accent, true))
        heading.addView(label("Equaliser", 25f, text, true).apply {
            setPadding(0, dp(3), 0, 0)
        })
        header.addView(heading, LinearLayout.LayoutParams(0, -2, 1f))
        header.addView(actionButton("Close", false) { finish() })
        root.addView(header)

        root.addView(label(
            "Shape your sound with a simple 10-band graphic EQ, or import an existing parametric profile.",
            13f, muted, false
        ).apply { setPadding(0, dp(8), 0, dp(14)) })

        val toggleCard = card()
        val toggleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
        }
        val toggleText = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        toggleText.addView(label("Enable equalisation", 15f, text, true))
        toggleText.addView(label("Apply the active profile to NSSC audio", 11f, muted, false)
            .apply { setPadding(0, dp(3), 0, 0) })
        toggleRow.addView(toggleText, LinearLayout.LayoutParams(0, -2, 1f))
        val enable = Switch(this).apply {
            isChecked = PeqStore.enabled(this@PeqActivity)
            thumbTintList = ColorStateList.valueOf(accent)
            trackTintList = ColorStateList.valueOf(0xFF59634B.toInt())
            setOnCheckedChangeListener { _, checked ->
                PeqStore.setEnabled(this@PeqActivity, checked)
                applyActive()
            }
        }
        toggleRow.addView(enable)
        toggleCard.addView(toggleRow)
        root.addView(toggleCard, marginBottom(10))

        root.addView(actionButton("Create graphic EQ", true) {
            editGraphicPreset(null)
        }, marginBottom(8))
        root.addView(actionButton("Import parametric preset", false) {
            picker.launch(arrayOf("*/*"))
        }.apply { contentDescription = "Import a Poweramp JSON or Equalizer APO text preset" },
            marginBottom(8))

        status = label("", 12f, muted, false).apply {
            setPadding(dp(2), dp(4), dp(2), dp(8))
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        root.addView(status)

        val scroll = ScrollView(this)
        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(list)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
        refresh()
    }

    private fun importPreset(uri: Uri) {
        try {
            val name = displayName(uri)
            val ext = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
            if (ext !in setOf("json", "txt"))
                throw IllegalArgumentException("Choose a Poweramp .json or Equalizer APO .txt preset.")
            val body = contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
                ?: throw IllegalArgumentException("Could not read the selected file.")
            val imported = PeqParser.parse(name, body)
            val profiles = PeqStore.profiles(this).toMutableList()
            val names = ArrayList<String>()
            imported.forEach { p ->
                var unique = p.name
                var suffix = 2
                while (profiles.any { it.name.equals(unique, true) }) {
                    unique = "${p.name} (${suffix++})"
                }
                profiles.add(p.copy(name = unique))
                names.add(unique)
            }
            PeqStore.saveProfiles(this, profiles)
            if (PeqStore.activeName(this) == null && names.isNotEmpty())
                PeqStore.setActive(this, names.first())
            applyActive()
            status.text = "Imported: ${names.joinToString(", ")}"
            Toast.makeText(this, "Imported ${names.size} preset(s)", Toast.LENGTH_LONG).show()
            refresh()
        } catch (e: Exception) {
            status.text = "Import failed: ${e.message ?: e.javaClass.simpleName}"
            Toast.makeText(this, status.text, Toast.LENGTH_LONG).show()
        }
    }

    private fun displayName(uri: Uri): String =
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            val i = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (i >= 0 && c.moveToFirst()) c.getString(i) else null
        } ?: (uri.lastPathSegment ?: "preset")

    private fun editGraphicPreset(existing: PeqProfile?) {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(8), dp(18), dp(4))
        }
        val nameInput = EditText(this).apply {
            setSingleLine(true)
            hint = "Preset name"
            setTextColor(this@PeqActivity.text)
            setHintTextColor(this@PeqActivity.muted)
            setText(existing?.name ?: "")
        }
        root.addView(nameInput, LinearLayout.LayoutParams(-1, dp(48)))
        root.addView(label("Adjust each band from -12 to +12 dB", 12f, muted, false)
            .apply { setPadding(0, dp(4), 0, dp(8)) })
        val gains = frequencies.indices.map { i ->
            existing?.filters?.minByOrNull { kotlin.math.abs(it.frequencyHz - frequencies[i]) }?.gainDb?.toFloat() ?: 0f
        }.toMutableList()
        frequencies.indices.forEach { i ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, dp(2), 0, dp(3))
            }
            val heading = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
            }
            heading.addView(label("${frequencyLabels[i]} Hz", 12f, text, true),
                LinearLayout.LayoutParams(0, -2, 1f))
            val value = label("%.1f dB".format(Locale.US, gains[i]), 11f, accent, true)
            heading.addView(value)
            row.addView(heading)
            val seek = SeekBar(this).apply {
                max = 48
                progress = ((gains[i] + 12f) * 2f).roundToInt().coerceIn(0, 48)
                progressTintList = ColorStateList.valueOf(accent)
                thumbTintList = ColorStateList.valueOf(accent)
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(bar: SeekBar?, progress: Int, fromUser: Boolean) {
                        gains[i] = progress / 2f - 12f
                        value.text = "%.1f dB".format(Locale.US, gains[i])
                    }
                    override fun onStartTrackingTouch(bar: SeekBar?) {}
                    override fun onStopTrackingTouch(bar: SeekBar?) {}
                })
            }
            row.addView(seek)
            root.addView(row)
        }
        val scroll = ScrollView(this).apply {
            addView(root)
            layoutParams = LinearLayout.LayoutParams(-1, dp(500))
        }
        androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle(if (existing == null) "New graphic EQ" else "Edit graphic EQ")
            .setView(scroll)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Save", null)
            .create().also { dialog ->
                dialog.setOnShowListener {
                    dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                        val name = nameInput.text.toString().trim()
                        if (name.isBlank()) {
                            nameInput.error = "Enter a preset name"
                            return@setOnClickListener
                        }
                        val profiles = PeqStore.profiles(this).toMutableList()
                        if (profiles.any { it.name.equals(name, true) && it.name != existing?.name }) {
                            nameInput.error = "A preset with this name already exists"
                            return@setOnClickListener
                        }
                        val filters = frequencies.indices.map { i ->
                            PeqFilter(PeqFilter.Kind.PEAK, frequencies[i],
                                gains[i].toDouble(), 1.414, 0)
                        }
                        // Automatic headroom prevents positive EQ boosts from clipping.
                        val preamp = -(gains.maxOrNull() ?: 0f).coerceAtLeast(0f).toDouble()
                        val profile = PeqProfile(name, preamp, filters, graphic = true)
                        val updated = if (existing == null) profiles + profile
                            else profiles.map { if (it.name == existing.name) profile else it }
                        PeqStore.saveProfiles(this, updated)
                        if (PeqStore.activeName(this) == existing?.name || PeqStore.activeName(this) == null) {
                            PeqStore.setActive(this, name)
                        }
                        applyActive()
                        dialog.dismiss()
                        refresh()
                    }
                }
                dialog.show()
            }
    }

    private fun refresh() {
        list.removeAllViews()
        val profiles = PeqStore.profiles(this)
        val active = PeqStore.activeName(this)
        status.text = if (profiles.isEmpty()) "No presets yet."
            else "${profiles.size} preset(s) · Active: ${active ?: "none"}"
        if (profiles.isEmpty()) {
            val empty = card()
            empty.addView(label("No presets yet", 16f, text, true))
            empty.addView(label("Create a graphic EQ or import a parametric preset.", 12f, muted, false)
                .apply { setPadding(0, dp(5), 0, 0) })
            list.addView(empty, marginBottom(8))
        }
        profiles.forEach { p ->
            val isActive = p.name == active
            val item = card().apply {
                background = rounded(if (isActive) 0xFF202A1B.toInt() else surface, 18)
            }
            val titleRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
            }
            titleRow.addView(label(p.name, 15f, text, true),
                LinearLayout.LayoutParams(0, -2, 1f))
            if (isActive) titleRow.addView(label("ACTIVE", 9f, accent, true))
            item.addView(titleRow)
            val kind = if (p.graphic) "Graphic EQ · 10 bands" else "Parametric EQ · ${p.filters.size} filters"
            item.addView(label(
                "$kind  ·  ${"%.1f".format(Locale.US, p.preampDb)} dB preamp",
                11f, muted, false
            ).apply { setPadding(0, dp(5), 0, dp(10)) })
            val buttons = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            buttons.addView(actionButton(if (isActive) "Active" else "Activate", !isActive) {
                PeqStore.setActive(this@PeqActivity, p.name)
                applyActive()
                refresh()
            }, LinearLayout.LayoutParams(0, dp(44), 1f).apply { marginEnd = dp(7) })
            if (p.graphic) {
                buttons.addView(actionButton("Edit", false) {
                    editGraphicPreset(p)
                }, LinearLayout.LayoutParams(0, dp(44), 1f).apply { marginEnd = dp(7) })
            }
            buttons.addView(actionButton("Delete", false) {
                androidx.appcompat.app.AlertDialog.Builder(this@PeqActivity)
                    .setTitle("Delete preset?")
                    .setMessage("Delete '${p.name}'?")
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Delete") { _, _ ->
                        PeqStore.saveProfiles(this@PeqActivity, profiles.filterNot { it.name == p.name })
                        if (active == p.name) PeqStore.setActive(this@PeqActivity, null)
                        applyActive()
                        refresh()
                    }.show()
            }, LinearLayout.LayoutParams(0, dp(44), 1f))
            item.addView(buttons)
            list.addView(item, marginBottom(8))
        }
    }

    private fun applyActive() {
        app.player.peqProcessor = PeqStore.loadActiveProcessor(this, app.player.targetRate)
        app.logBus.log("PEQ: ${if (app.player.peqProcessor == null) "disabled" else "active preset '${PeqStore.activeName(this)}'"}")
    }

    private fun card() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(14), dp(13), dp(14), dp(13))
        background = rounded(surface, 18)
    }

    private fun label(value: String, size: Float, color: Int, bold: Boolean) =
        TextView(this).apply {
            text = value
            textSize = size
            setTextColor(color)
            if (bold) setTypeface(typeface, Typeface.BOLD)
        }

    private fun actionButton(title: String, primary: Boolean, action: () -> Unit) =
        Button(this).apply {
            text = title
            isAllCaps = false
            textSize = 13f
            minHeight = dp(44)
            setPadding(dp(14), 0, dp(14), 0)
            background = rounded(if (primary) accent else raised, 14)
            setTextColor(if (primary) 0xFF17200D.toInt() else 0xFFF2F3F5.toInt())
            setOnClickListener { action() }
        }

    private fun rounded(color: Int, radius: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radius).toFloat()
    }

    private fun marginBottom(value: Int) =
        LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(value) }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
