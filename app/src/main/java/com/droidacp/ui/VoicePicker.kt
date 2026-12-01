package com.droidacp.ui

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import java.util.Locale
import kotlin.math.roundToInt

/**
 * The reader's voice and speed, for every agent on this device: a voice's name in Android's
 * text-to-speech ([voice], null for Android's default) with its label as the list showed it,
 * and the speed (1 is normal).
 */
object ReadAloudPrefs {
    private const val FILE = "read_aloud"
    private const val KEY_VOICE = "voice"
    private const val KEY_LABEL = "voice_label"
    private const val KEY_SPEED = "speed"

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun voice(context: Context): String? = prefs(context).getString(KEY_VOICE, null)

    fun voiceLabel(context: Context): String? = prefs(context).getString(KEY_LABEL, null)

    fun setVoice(context: Context, name: String?, label: String?) {
        prefs(context).edit().putString(KEY_VOICE, name).putString(KEY_LABEL, label).apply()
    }

    fun speed(context: Context): Float = prefs(context).getFloat(KEY_SPEED, 1f)

    fun setSpeed(context: Context, speed: Float) {
        prefs(context).edit().putFloat(KEY_SPEED, speed).apply()
    }

    /** Sets [engine] to the chosen voice (or the default, if it's gone) and speed. */
    fun apply(context: Context, engine: TextToSpeech, name: String? = voice(context), speed: Float = speed(context)) {
        val chosen = name?.let { n -> runCatching { engine.voices }.getOrNull()?.firstOrNull { it.name == n } }
        val voice = chosen ?: runCatching { engine.defaultVoice }.getOrNull()
        if (voice != null) engine.voice = voice
        engine.setSpeechRate(speed)
    }
}

/** One voice in the list: Android's [name] for it, the accent it belongs to ([group]), and how it's shown. */
data class VoiceChoice(val name: String, val group: String, val label: String, val detail: String)

/**
 * A text-to-speech voice of its own, for the settings: the voices there are ([voices], null
 * until it has started; [failed] if there's none) and a sample of any of them.
 */
class VoiceSampler(context: Context) {
    private val main = Handler(Looper.getMainLooper())
    private val context = context.applicationContext
    private var ready = false
    private var closed = false
    private var waiting: Pair<String?, Float>? = null // a sample asked for while it started
    private lateinit var tts: TextToSpeech

    var voices by mutableStateOf<List<VoiceChoice>?>(null)
        private set
    var failed by mutableStateOf(false)
        private set

    init {
        tts = TextToSpeech(this.context) { status ->
            main.post {
                if (closed) return@post // the sheet closed while it started
                if (status == TextToSpeech.SUCCESS) {
                    ready = true
                    voices = choices(tts)
                    waiting?.let { (name, speed) -> sample(name, speed) }
                } else {
                    failed = true
                }
                waiting = null
            }
        }
    }

    fun sample(name: String?, speed: Float) {
        if (!ready) {
            waiting = name to speed
            return
        }
        ReadAloudPrefs.apply(context, tts, name, speed)
        tts.speak(SAMPLE, TextToSpeech.QUEUE_FLUSH, null, "sample")
    }

    fun shutdown() {
        closed = true
        tts.stop()
        tts.shutdown()
    }

    companion object {
        private const val SAMPLE = "Hello! This is how I'll read the agent's messages to you."

        /**
         * The voices in the device's language, by accent (its own country's first), installed
         * ones only. Google's comes as "en-us-x-iob-local" and "en-us-x-iob-network", the same
         * voice on the device or over the internet: one row each, the device's when there is one.
         */
        fun choices(engine: TextToSpeech): List<VoiceChoice> {
            val here = Locale.getDefault()
            val voices = runCatching { engine.voices }.getOrNull().orEmpty()
                .filter { it.locale.language == here.language }
                .filter { TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in it.features.orEmpty() }
                .filterNot { it.name.endsWith("-language") } // the language's default, already a choice
            val byVoice = voices.groupBy { it.name.removeSuffix("-local").removeSuffix("-network") }
                .map { (_, same) -> same.firstOrNull { !it.isNetworkConnectionRequired } ?: same.first() }
            return byVoice.groupBy { it.locale }
                .toList()
                .sortedWith(compareBy({ it.first.country != here.country }, { it.first.getDisplayName(here) }))
                .flatMap { (locale, list) ->
                    list.sortedBy { it.name }.mapIndexed { i, v ->
                        VoiceChoice(
                            name = v.name,
                            group = locale.getDisplayName(here),
                            label = "Voice ${i + 1}",
                            detail = if (v.isNetworkConnectionRequired) "Needs the internet" else "On this device",
                        )
                    }
                }
        }
    }
}

/**
 * The settings sheet's "Read aloud": the voice (a list to pick from, each with a sample) and
 * the speed, for every agent on this device.
 */
@Composable
fun ReadAloudSection() {
    val context = LocalContext.current
    var voice by remember { mutableStateOf(ReadAloudPrefs.voice(context)) }
    var label by remember { mutableStateOf(ReadAloudPrefs.voiceLabel(context)) }
    var speed by remember { mutableFloatStateOf(ReadAloudPrefs.speed(context)) }
    var picking by remember { mutableStateOf(false) }
    // Started only when a sample or the list is wanted.
    val started = remember { mutableStateOf<VoiceSampler?>(null) }
    fun sampler(): VoiceSampler = started.value ?: VoiceSampler(context).also { started.value = it }
    DisposableEffect(Unit) { onDispose { started.value?.shutdown() } }

    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("Voice", style = MaterialTheme.typography.titleSmall)
            Text(label ?: "Android's default", style = MaterialTheme.typography.bodySmall)
        }
        TextButton(onClick = {
            sampler()
            picking = true
        }) { Text("Change") }
    }
    Text("Speed: ${speedText(speed)}", style = MaterialTheme.typography.titleSmall)
    Slider(
        value = speed,
        onValueChange = { speed = (it * 4).roundToInt() / 4f }, // its stops: 0.5, 0.75 … 2
        valueRange = 0.5f..2f,
        steps = 5,
        onValueChangeFinished = {
            ReadAloudPrefs.setSpeed(context, speed)
            sampler().sample(voice, speed)
        },
    )
    Text(
        "The speaker button at the end of each agent message reads it aloud, skipping code. For every agent on this device.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )

    if (picking) {
        VoicePickerDialog(
            sampler = sampler(),
            chosen = voice,
            onChoose = { choice ->
                voice = choice?.name
                label = choice?.let { "${it.group}, ${it.label.lowercase()} (${it.detail.lowercase()})" }
                ReadAloudPrefs.setVoice(context, voice, label)
                sampler().sample(voice, speed)
            },
            onDismiss = { picking = false },
        )
    }
}

private fun speedText(speed: Float): String =
    if (speed == 1f) "normal" else String.format(Locale.ROOT, "%.2f", speed).trimEnd('0').trimEnd('.') + "×"

/** The voices, by accent: a tap picks one and plays a sample of it. */
@Composable
private fun VoicePickerDialog(sampler: VoiceSampler, chosen: String?, onChoose: (VoiceChoice?) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } },
        title = { Text("Voice") },
        text = {
            val voices = sampler.voices
            when {
                sampler.failed -> Text("This device has no text-to-speech voice. Android's Settings › Text-to-speech output can add one.")
                voices == null -> Text("Finding the voices…")
                else -> LazyColumn(Modifier.heightIn(max = 440.dp)) {
                    item {
                        VoiceRow("Android's default", "As Android's Settings › Text-to-speech output has it", chosen == null) { onChoose(null) }
                    }
                    var group: String? = null
                    for (v in voices) {
                        if (v.group != group) {
                            group = v.group
                            val title = v.group
                            item(key = "group-$title") {
                                Text(
                                    title,
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.padding(top = 12.dp, bottom = 2.dp),
                                )
                            }
                        }
                        item(key = v.name) { VoiceRow(v.label, v.detail, chosen == v.name) { onChoose(v) } }
                    }
                    if (voices.isEmpty()) {
                        item { Text("No other voices for this language are installed.", style = MaterialTheme.typography.bodySmall) }
                    }
                }
            }
        },
    )
}

@Composable
private fun VoiceRow(title: String, detail: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Start,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(role = Role.RadioButton, onClickLabel = "Choose and hear it", onClick = onClick)
            .padding(vertical = 2.dp),
    ) {
        RadioButton(selected = selected, onClick = null)
        Spacer(Modifier.width(12.dp))
        Column {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
