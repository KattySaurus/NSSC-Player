package com.ssc.transmitter

import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.widget.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import java.util.Locale

/** Import-only PEQ manager. Individual filter editing is intentionally absent. */
class PeqActivity : AppCompatActivity() {
    private val app get() = applicationContext as SscApp
    private lateinit var list: LinearLayout
    private lateinit var status: TextView
    private val picker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) importPreset(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(14), dp(18), dp(20))
            setBackgroundColor(0xFF101318.toInt())
        }
        root.addView(TextView(this).apply {
            text = "Parametric EQ presets"
            textSize = 22f
            setTextColor(0xFFF2F3F5.toInt())
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        })
        root.addView(TextView(this).apply {
            text = "Import presets only. NSSC does not provide manual band sliders or filter editing."
            textSize = 13f; setTextColor(0xFFB0BEC5.toInt()); setPadding(0, dp(8), 0, dp(12))
        })
        root.addView(TextView(this).apply {
            text = "ACCEPTED FILE FORMATS\n• Poweramp Equalizer parametric presets — .json\n• Equalizer APO filter presets — .txt\n\nSupported filters: PK (peaking), LS/LSC (low shelf), HS/HSC (high shelf).\n\nPoweramp low-pass, high-pass and band-pass filters are not supported and will be rejected."
            textSize = 12f; setTextColor(0xFFCFD5DE.toInt()); setPadding(dp(12), dp(12), dp(12), dp(12))
            setBackgroundColor(0xFF1B2028.toInt())
        })
        val enable = CheckBox(this).apply {
            text = "Enable active preset"; setTextColor(0xFFF2F3F5.toInt())
            isChecked = PeqStore.enabled(this@PeqActivity)
            setOnCheckedChangeListener { _, checked ->
                PeqStore.setEnabled(this@PeqActivity, checked); applyActive()
            }
        }
        root.addView(enable)
        root.addView(Button(this).apply {
            text = "Import preset file"; isAllCaps = false
            setOnClickListener { picker.launch(arrayOf("*/*")) }
        })
        status = TextView(this).apply {
            textSize = 12f; setTextColor(0xFFB0BEC5.toInt()); setPadding(0, dp(8), 0, dp(8))
        }
        root.addView(status)
        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(ScrollView(this).apply { addView(list) },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        root.addView(Button(this).apply { text = "Close"; isAllCaps = false; setOnClickListener { finish() } })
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
                var unique = p.name; var suffix = 2
                while (profiles.any { it.name.equals(unique, true) }) { unique = "${p.name} ($suffix)"; suffix++ }
                profiles.add(p.copy(name = unique)); names.add(unique)
            }
            PeqStore.saveProfiles(this, profiles)
            if (PeqStore.activeName(this) == null && names.isNotEmpty()) PeqStore.setActive(this, names.first())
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

    private fun refresh() {
        list.removeAllViews()
        val profiles = PeqStore.profiles(this)
        val active = PeqStore.activeName(this)
        status.text = if (profiles.isEmpty()) "No presets imported yet." else "Active: ${active ?: "none"}"
        profiles.forEach { p ->
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; setPadding(dp(12), dp(10), dp(12), dp(10))
                setBackgroundColor(if (p.name == active) 0xFF202A1B.toInt() else 0xFF1B2028.toInt())
            }
            card.addView(TextView(this).apply {
                text = p.name + if (p.name == active) "  ✓ ACTIVE" else ""
                textSize = 14f; setTextColor(0xFFF2F3F5.toInt()); setTypeface(typeface, android.graphics.Typeface.BOLD)
            })
            card.addView(TextView(this).apply {
                text = "%.1f dB preamp  ·  ${p.filters.size} filters".format(p.preampDb)
                textSize = 11f; setTextColor(0xFFB0BEC5.toInt())
            })
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            row.addView(Button(this@PeqActivity).apply {
                text = if (p.name == active) "Active" else "Activate"; isEnabled = p.name != active; isAllCaps = false
                setOnClickListener { PeqStore.setActive(this@PeqActivity, p.name); applyActive(); refresh() }
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            row.addView(Button(this@PeqActivity).apply {
                text = "Delete"; isAllCaps = false
                setOnClickListener {
                    androidx.appcompat.app.AlertDialog.Builder(this@PeqActivity)
                        .setTitle("Delete preset?").setMessage("Delete '${p.name}'?")
                        .setNegativeButton("Cancel", null)
                        .setPositiveButton("Delete") { _, _ ->
                            PeqStore.saveProfiles(this@PeqActivity, profiles.filterNot { it.name == p.name })
                            if (active == p.name) PeqStore.setActive(this@PeqActivity, null)
                            applyActive(); refresh()
                        }.show()
                }
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            card.addView(row)
            list.addView(card, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
        }
    }

    private fun applyActive() {
        app.player.peqProcessor = PeqStore.loadActiveProcessor(this, app.player.targetRate)
        app.logBus.log("PEQ: ${if (app.player.peqProcessor == null) "disabled" else "active preset '${PeqStore.activeName(this)}'"}")
    }
    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
}
