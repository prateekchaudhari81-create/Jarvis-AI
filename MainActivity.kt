package com.jarvisai.assistant

import android.content.Intent
import android.os.Bundle
import android.speech.RecognizerIntent
import android.speech.tts.TextToSpeech
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

data class Msg(val role: String, val text: String)

fun ask(base: String, token: String, msgs: List<Msg>): String {
    val arr = JSONArray()
    msgs.takeLast(19).forEach { arr.put(JSONObject().put("role", it.role).put("text", it.text.take(20000))) }
    val c = URL(base.trimEnd('/') + "/chat").openConnection() as HttpURLConnection
    try {
        c.requestMethod = "POST"; c.doOutput = true
        c.connectTimeout = 60000; c.readTimeout = 60000
        c.setRequestProperty("Content-Type", "application/json")
        c.setRequestProperty("x-app-token", token)
        c.outputStream.use { it.write(JSONObject().put("messages", arr).toString().toByteArray()) }
        val ok = c.responseCode == 200
        val body = (if (ok) c.inputStream else c.errorStream)?.bufferedReader()?.readText().orEmpty()
        val json = runCatching { JSONObject(body) }.getOrDefault(JSONObject())
        if (!ok) error(json.optString("error", "Server error ${c.responseCode}"))
        return json.getString("reply")
    } finally { c.disconnect() }
}

class MainActivity : ComponentActivity() {
    private var tts: TextToSpeech? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        tts = TextToSpeech(this) { tts?.language = Locale("hi", "IN") }
        val prefs = getSharedPreferences("jarvis", MODE_PRIVATE)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(primary = Color(0xFF4FD8EB), background = Color(0xFF071521), surface = Color(0xFF0E2233))) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { Chat(prefs) }
            }
        }
    }

    @Composable
    private fun Chat(prefs: android.content.SharedPreferences) {
        val msgs = remember {
            mutableStateListOf<Msg>().apply {
                val a = JSONArray(prefs.getString("history", "[]"))
                for (i in 0 until a.length()) a.getJSONObject(i).let { add(Msg(it.getString("r"), it.getString("t"))) }
            }
        }
        var input by remember { mutableStateOf("") }
        var status by remember { mutableStateOf("") }
        var job by remember { mutableStateOf<Job?>(null) }
        var url by remember { mutableStateOf(prefs.getString("url", "")!!) }
        var token by remember { mutableStateOf(prefs.getString("token", "")!!) }
        var settings by remember { mutableStateOf(url.isBlank()) }
        var speak by remember { mutableStateOf(false) }
        val scope = rememberCoroutineScope()
        val list = rememberLazyListState()
        val mic = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
            r.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.let { input = it }
        }
        fun save() {
            val a = JSONArray()
            msgs.forEach { a.put(JSONObject().put("r", it.role).put("t", it.text)) }
            prefs.edit().putString("history", a.toString()).apply()
        }
        fun send() {
            val q = input.trim()
            if (q.isEmpty() || job != null) return
            status = "Jarvis soch raha hai…"
            job = scope.launch {
                try {
                    val history = msgs.toList() + Msg("user", q)
                    val reply = withContext(Dispatchers.IO) { ask(url, token, history) }
                    msgs.add(Msg("user", q)); msgs.add(Msg("model", reply)); save()
                    if (input.trim() == q) input = ""
                    status = ""
                    if (speak) tts?.speak(reply.take(3500), TextToSpeech.QUEUE_FLUSH, null, "r")
                } catch (e: CancellationException) { throw e
                } catch (e: Exception) { status = e.message ?: "Network error"
                } finally { job = null }
            }
        }
        LaunchedEffect(msgs.size) { if (msgs.isNotEmpty()) list.animateScrollToItem(msgs.lastIndex) }

        Column(Modifier.fillMaxSize().imePadding().padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Jarvis AI", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                TextButton({ job?.cancel(); job = null; msgs.clear(); save(); status = "" }) { Text("New chat") }
                TextButton({ settings = true }) { Text("Settings") }
            }
            LazyColumn(Modifier.weight(1f), state = list, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (msgs.isEmpty()) item { Text("Kuch bhi poochiye, ya Bolo dabakar boliye.") }
                items(msgs) { m ->
                    Card(Modifier.fillMaxWidth().padding(start = if (m.role == "user") 40.dp else 0.dp)) {
                        SelectionContainer { Text(m.text, Modifier.padding(12.dp)) }
                    }
                }
            }
            Text(status)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Switch(speak, { speak = it; if (!it) tts?.stop() })
                Text(" Jawab sunao", Modifier.weight(1f))
                TextButton({
                    val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                        .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                        .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "hi-IN")
                    runCatching { mic.launch(i) }.onFailure { status = "Speech service nahi mili" }
                }) { Text("Bolo") }
                TextButton({ job?.cancel(); job = null; tts?.stop(); status = "" }) { Text("Stop") }
            }
            OutlinedTextField(input, { input = it }, Modifier.fillMaxWidth(), placeholder = { Text("Message likhiye") }, maxLines = 4)
            Button({ send() }, Modifier.fillMaxWidth(), enabled = job == null) { Text("Send") }
        }
        if (settings) AlertDialog(
            onDismissRequest = { settings = false },
            title = { Text("Server settings") },
            text = {
                Column {
                    OutlinedTextField(url, { url = it }, label = { Text("Backend URL (https)") })
                    OutlinedTextField(token, { token = it }, label = { Text("App token") })
                }
            },
            confirmButton = { TextButton({ prefs.edit().putString("url", url.trim()).putString("token", token.trim()).apply(); url = url.trim(); token = token.trim(); settings = false }) { Text("Save") } }
        )
    }

    override fun onDestroy() { tts?.shutdown(); super.onDestroy() }
}
