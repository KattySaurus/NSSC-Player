package com.ssc.transmitter

import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

class AudioDspActivity : AppCompatActivity() {
    private val app get() = application as SscApp
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val initial = AudioDspStore.activeId(this)
        setContent {
            val lime = Color(0xFFB8F36B)
            MaterialTheme(colorScheme = darkColorScheme(primary = lime, background = Color(0xFF0D0F12), surface = Color(0xFF171A20))) {
                var active by remember { mutableStateOf(initial) }
                Column(Modifier.fillMaxSize().background(Color(0xFF0D0F12)).verticalScroll(rememberScrollState()).padding(18.dp)) {
                    Text("NSSC AUDIO ENGINE", color = lime, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.4.sp)
                    Text("Audio effects", color = Color(0xFFF2F3F5), fontSize = 27.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(8.dp))
                    Text("Optional real-time stereo processing. Off bypasses the stage entirely. These presets are lightweight DSP effects, not HRTF or virtual-speaker convolution.", color = Color(0xFF9AA1AD), fontSize = 12.sp, lineHeight = 17.sp)
                    Spacer(Modifier.height(16.dp))
                    AudioDspPresets.all.forEach { preset ->
                        val selected = active == preset.id
                        Surface(
                            color = if (selected) Color(0xFF202A1B) else Color(0xFF171A20),
                            shape = RoundedCornerShape(14.dp),
                            border = if (selected) androidx.compose.foundation.BorderStroke(1.dp, lime.copy(alpha = 0.7f)) else null,
                            modifier = Modifier.fillMaxWidth().padding(bottom = 9.dp).clickable {
                                active = preset.id
                                AudioDspStore.setActive(this@AudioDspActivity, preset.id)
                                app.player.dspProcessor = AudioDspStore.load(this@AudioDspActivity, app.player.targetRate)
                                app.player.dspProcessor?.reset()
                                app.logBus.log("Audio DSP preset: ${preset.title}")
                            }
                        ) {
                            Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(preset.title, color = Color(0xFFF2F3F5), fontWeight = FontWeight.SemiBold)
                                    Text(preset.description, color = Color(0xFF9AA1AD), fontSize = 11.sp, lineHeight = 15.sp)
                                }
                                if (selected) Text("ACTIVE", color = lime, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                    Text("Processing runs on decoded PCM before SSC encoding. Head tracking and HRTF convolution are deliberately not included in this first pass.", color = Color(0xFF7D8794), fontSize = 11.sp)
                    TextButton(onClick = { finish() }, modifier = Modifier.align(Alignment.End)) { Text("Done") }
                }
            }
        }
    }
}
