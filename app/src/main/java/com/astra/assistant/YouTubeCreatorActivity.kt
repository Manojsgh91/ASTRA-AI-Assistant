package com.astra.assistant

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.media.MediaMetadataRetriever
import android.os.Bundle
import android.util.Xml
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.media3.common.util.UnstableApi
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.StringReader
import java.util.Locale
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine
import java.util.concurrent.TimeUnit

class YouTubeCreatorActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { YouTubeCreatorScreen(onBack = { finish() }) }
    }
}


private suspend fun fetchAstraGoogleTrends(client: OkHttpClient, geo: String): List<Pair<String, String>> =
    withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url("https://trends.google.com/trending/rss?geo=$geo")
            .header("User-Agent", "Mozilla/5.0 ASTRA Android")
            .get()
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IllegalStateException("Google Trends returned HTTP ${response.code}")
            val xml = response.body?.string().orEmpty()
            if (xml.isBlank()) throw IllegalStateException("Google Trends returned an empty feed")
            val parser = Xml.newPullParser().apply {
                setFeature(org.xmlpull.v1.XmlPullParser.FEATURE_PROCESS_NAMESPACES, true)
                setInput(StringReader(xml))
            }
            val results = mutableListOf<Pair<String, String>>()
            var event = parser.eventType
            while (event != org.xmlpull.v1.XmlPullParser.END_DOCUMENT && results.size < 10) {
                if (event == org.xmlpull.v1.XmlPullParser.START_TAG && parser.name == "item") {
                    var title = ""
                    var traffic = ""
                    while (true) {
                        event = parser.next()
                        if (event == org.xmlpull.v1.XmlPullParser.END_TAG && parser.name == "item") break
                        if (event == org.xmlpull.v1.XmlPullParser.START_TAG) {
                            when (parser.name.substringAfter(':')) {
                                "title" -> if (title.isBlank()) title = parser.nextText().trim()
                                "approx_traffic" -> traffic = parser.nextText().trim()
                            }
                        }
                    }
                    if (title.isNotBlank()) results.add(title to traffic)
                }
                event = parser.next()
            }
            results
        }
    }

@OptIn(ExperimentalMaterial3Api::class, UnstableApi::class)
@Composable
private fun YouTubeCreatorScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs = remember { context.getSharedPreferences("astra_online_settings", Context.MODE_PRIVATE) }
    val draftPrefs = remember { context.getSharedPreferences("astra_youtube_creator_draft", Context.MODE_PRIVATE) }
    val gatewayUrl = remember { prefs.getString("gateway_url", "").orEmpty().trim() }
    val appToken = remember { runCatching { AstraSecureVault.get(context, "app_token", "app_token") }.getOrNull().orEmpty() }
    val onlineEnabled = remember { prefs.getBoolean("online_enabled", false) }
    val client = remember { OkHttpClient.Builder().callTimeout(180, TimeUnit.SECONDS).build() }

    var topic by remember { mutableStateOf(draftPrefs.getString("topic", "").orEmpty()) }
    var characterName by remember { mutableStateOf(draftPrefs.getString("character_name", "").orEmpty()) }
    var language by remember { mutableStateOf(draftPrefs.getString("language", "English") ?: "English") }
    var format by remember { mutableStateOf(draftPrefs.getString("format", "Long video") ?: "Long video") }
    var duration by remember { mutableStateOf(draftPrefs.getString("duration", "8–10 minutes") ?: "8–10 minutes") }
    var script by remember { mutableStateOf(draftPrefs.getString("script", "").orEmpty()) }
    var trends by remember { mutableStateOf<List<Pair<String, String>>>(emptyList()) }
    var trendsBusy by remember { mutableStateOf(false) }

    LaunchedEffect(topic, characterName, language, format, duration, script) {
        draftPrefs.edit()
            .putString("topic", topic)
            .putString("character_name", characterName)
            .putString("language", language)
            .putString("format", format)
            .putString("duration", duration)
            .putString("script", script)
            .apply()
    }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("Ready. Choose a topic or let ASTRA develop one.") }
    var error by remember { mutableStateOf(false) }
    var voiceBusy by remember { mutableStateOf(false) }
    var voiceoverFile by remember { mutableStateOf<File?>(null) }
    var videoBusy by remember { mutableStateOf(false) }
    var videoFile by remember { mutableStateOf<File?>(null) }
    var selectedPhotos by remember { mutableStateOf(draftPrefs.getStringSet("photo_uris", emptySet()).orEmpty().mapNotNull { value -> runCatching { Uri.parse(value) }.getOrNull() }) }
    var subtitleFile by remember { mutableStateOf<File?>(null) }
    var thumbnailFile by remember { mutableStateOf<File?>(null) }
    var productionPackageFile by remember { mutableStateOf<File?>(null) }

    val saveVideo = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("video/mp4")) { uri: Uri? ->
        val source = videoFile
        if (uri != null && source != null) {
            runCatching {
                context.contentResolver.openOutputStream(uri)?.use { output -> source.inputStream().use { it.copyTo(output) } }
                    ?: throw IllegalStateException("Could not open the selected video location.")
            }.onSuccess {
                    status = "MP4 video saved. Opening your video player…"
                    runCatching {
                        context.startActivity(
                            Intent(Intent.ACTION_VIEW).apply {
                                setDataAndType(uri, "video/mp4")
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                        )
                    }.onFailure {
                        status = "MP4 saved successfully. Open it from the folder you selected."
                    }
                }
                .onFailure { status = "Video save failed: ${it.message}" }
        }
    }

    val photoPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(12)) { uris ->
        val accepted = uris.take(12).onEach { uri ->
            runCatching {
                context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        }
        selectedPhotos = accepted
        draftPrefs.edit().putStringSet("photo_uris", accepted.map { it.toString() }.toSet()).apply()
        status = if (accepted.isEmpty()) "No photos selected." else "${accepted.size} photos added and saved with this draft."
    }

    val saveVoiceover = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("audio/wav")) { uri: Uri? ->
        val source = voiceoverFile
        if (uri != null && source != null) {
            runCatching {
                context.contentResolver.openOutputStream(uri)?.use { output -> source.inputStream().use { it.copyTo(output) } }
                    ?: throw IllegalStateException("Could not open the selected file.")
            }.onSuccess { status = "Voice-over audio saved to your selected location." }
                .onFailure { status = "Audio save failed: ${it.message}" }
        }
    }

    val saveThumbnail = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/jpeg")) { uri: Uri? ->
        val source = thumbnailFile
        if (uri != null && source != null) {
            runCatching {
                context.contentResolver.openOutputStream(uri)?.use { output -> source.inputStream().use { it.copyTo(output) } }
                    ?: throw IllegalStateException("Could not open the selected thumbnail location.")
            }.onSuccess { status = "Video thumbnail saved as a JPEG image." }
                .onFailure { status = "Thumbnail save failed: ${it.message}" }
        }
    }

    val saveSubtitles = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/x-subrip")) { uri: Uri? ->
        val source = subtitleFile
        if (uri != null && source != null) {
            runCatching {
                context.contentResolver.openOutputStream(uri)?.use { output -> source.inputStream().use { it.copyTo(output) } }
                    ?: throw IllegalStateException("Could not open the selected subtitle location.")
            }.onSuccess { status = "SRT subtitles saved. Timings are estimated from narration length; review them before upload." }
                .onFailure { status = "Subtitle save failed: ${it.message}" }
        }
    }

    val saveScript = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri: Uri? ->
        if (uri != null) {
            runCatching {
                context.contentResolver.openOutputStream(uri)?.bufferedWriter()?.use { it.write(script) }
                    ?: throw IllegalStateException("Could not open the selected file.")
            }.onSuccess { status = "Script saved to your selected location." }
                .onFailure { status = "Save failed: ${it.message}" }
        }
    }

    val saveProductionPackage = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri: Uri? ->
        val source = productionPackageFile
        if (uri != null && source != null) {
            runCatching {
                context.contentResolver.openOutputStream(uri)?.use { output -> source.inputStream().use { it.copyTo(output) } }
                    ?: throw IllegalStateException("Could not open the selected ZIP location.")
            }.onSuccess { status = "3D production package saved. Upload this single ZIP in the Colab notebook." }
                .onFailure { status = "Package save failed: ${it.message}" }
        }
    }

    suspend fun generateScript() {
        if (busy) return
        busy = true
        error = false
        script = ""
        status = "ASTRA is preparing your video script…"
        val prompt = """
You are generating a STORYBOARD PACKAGE that will be used by a video-production pipeline. A narration-only answer is INVALID.
Language: $language
Format: $format
Target duration: $duration
Story title or idea: ${topic.ifBlank { "Invent an original, engaging animated story and give it a title." }}
Main character name: ${characterName.ifBlank { "Choose one original main-character name and keep it unchanged." }}
NAME LOCK: If the user supplied a name, reproduce that exact spelling everywhere. Never rename, shorten, translate or replace it. If blank, choose one name and use it consistently.
Write the complete answer using ALL of these headings, in this exact order:
1. STORY TITLE AND HOOK
2. CHARACTER BIBLE
3. VISUAL STYLE GUIDE
4. SCENE-BY-SCENE STORYBOARD
5. FULL VOICEOVER AND DIALOGUE
6. CONTINUITY CHECKLIST

MANDATORY STORYBOARD RULES:
- The storyboard is the most important section. Do not skip it, summarise it, or replace it with paragraphs of narration.
- For a YouTube Short, create at least 5 numbered scenes. For a long video, create at least 10 numbered scenes and pace them to the requested duration.
- Every scene MUST use this exact field layout:
SCENE [number] — [short scene title]
Duration:
Location and environment:
Time, weather and lighting:
Characters visible:
Character appearance (repeat exact face, hair, body, outfit and colours for each visible character):
Visual action (specific physical actions, gestures and facial expressions):
Background and props:
Camera shot and movement:
Animation instructions:
Dialogue / narration: [NARRATION]Speaker: exact spoken words[/NARRATION]
On-screen text:
Sound effects:
Background music:
Transition to next scene:
- Give concrete image/animation directions that a visual-generation system could render. State subject placement, environment, mood, colour palette and important objects. Avoid vague phrases such as "show the story".
- Character bible must specify each character's name, role, age range, face, hair, body shape, clothes, colours, voice and personality. Lock these details across every scene unless the plot explicitly changes them.
- Include a visual style guide covering animation style, aspect ratio, lighting, colour palette and consistency rules.
- The full voiceover section must contain the spoken lines in scene order, but do not omit the scene-by-scene spoken lines.
- Keep production directions outside [NARRATION] markers. Put only words to be spoken inside those markers.
- Give each scene a clear beginning-to-end action, not just a static description. Keep physical movement coherent.
- The story must have a beginning, middle, rising conflict, climax and satisfying ending.
- For Telugu, write natural Telugu dialogue and narration, not transliterated English.
- Do not use copyrighted characters, franchise settings or copied plots.
- End with a checklist confirming names, faces, hairstyles, outfits, voices, props and scene order remain consistent.
Before responding, verify that all six headings exist and the storyboard has the required number of fully detailed scenes. If not, complete the missing sections. Never return only a narrative script or a short summary.
""".trimIndent()

        try {
            val answer = if (onlineEnabled && gatewayUrl.startsWith("https://") && appToken.isNotBlank()) {
                withContext(Dispatchers.IO) {
                    val messages = JSONArray()
                        .put(JSONObject().put("role", "system").put("content", "You are ASTRA's film-storyboard director. Always return all six requested sections and every fully specified numbered scene. A narration-only answer is invalid."))
                        .put(JSONObject().put("role", "user").put("content", prompt))
                    val body = JSONObject().put("messages", messages).toString()
                        .toRequestBody("application/json".toMediaType())
                    val request = Request.Builder()
                        .url(gatewayUrl.trimEnd('/') + "/v1/chat/completions")
                        .addHeader("Authorization", "Bearer $appToken")
                        .addHeader("X-ASTRA-Client-App", "ASTRA_ANDROID")
                        .post(body).build()
                    client.newCall(request).execute().use { response ->
                        val raw = response.body?.string().orEmpty()
                        if (!response.isSuccessful) throw IllegalStateException("ASTRA gateway error ${response.code}: ${raw.take(240)}")
                        JSONObject(raw).getJSONArray("choices").getJSONObject(0)
                            .getJSONObject("message").getString("content")
                    }
                }
            } else {
                withContext(Dispatchers.IO) {
                    LocalGemmaEngine.generate(prompt, "You are ASTRA's film-storyboard director. Always return all six requested sections and every fully specified numbered scene. A narration-only answer is invalid.")
                }
            }
            script = answer
            status = "Script created. Review it carefully before production."
        } catch (e: Exception) {
            error = true
            status = "Could not create the script: ${e.message ?: "AI request failed"}. Check ASTRA's online connection or local Gemma model."
        } finally {
            busy = false
        }
    }

    MaterialTheme(colorScheme = darkColorScheme(
        primary = Color(0xFF35C9FF),
        background = Color(0xFF080E1A),
        surface = Color(0xFF111B2B)
    )) {
        Scaffold(
            containerColor = Color(0xFF080E1A),
            topBar = {
                TopAppBar(
                    title = { Text("ASTRA YouTube Creator", color = Color.White) },
                    navigationIcon = {
                        IconButton(onClick = onBack) {
                            Icon(Icons.Default.ArrowBack, contentDescription = "Back", tint = Color.White)
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = Color(0xFF080E1A))
                )
            }
        ) { padding ->
            Column(
                Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Surface(color = Color(0xFF11283A), shape = RoundedCornerShape(18.dp)) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(Icons.Default.Movie, contentDescription = null, tint = Color(0xFF35C9FF))
                        Text("Create videos with ASTRA", style = MaterialTheme.typography.titleLarge, color = Color.White)
                        Text("Build a script and visual production plan in English or Telugu. Your work stays on this device until you choose to save or share it.", color = Color.LightGray)
                    }
                }
                OutlinedTextField(
                    value = topic, onValueChange = { topic = it }, modifier = Modifier.fillMaxWidth(),
                    label = { Text("Story title or idea (optional)") },
                    placeholder = { Text("Example: The Lost Kingdom — or leave blank for ASTRA to invent a story") },
                    minLines = 2
                )
                OutlinedTextField(
                    value = characterName,
                    onValueChange = { characterName = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Main character name (optional)") },
                    placeholder = { Text("Enter a name, or leave blank for ASTRA to choose") },
                    singleLine = true
                )
                OutlinedButton(
                    onClick = {
                        if (!trendsBusy) scope.launch {
                            trendsBusy = true
                            status = "Checking current Google Trends signals for the UK and India…"
                            error = false
                            try {
                                val uk = fetchAstraGoogleTrends(client, "GB").map { Triple("UK", it.first, it.second) }
                                val india = fetchAstraGoogleTrends(client, "IN").map { Triple("India", it.first, it.second) }
                                trends = (uk + india).map { "${it.first} • ${it.second}" to it.third }
                                status = "Loaded ${trends.size} current Google search trends. These are search-interest signals, not YouTube view counts."
                            } catch (e: Exception) {
                                error = true
                                status = "Trend research unavailable: ${e.message ?: "Network error"}. You can still enter a topic manually."
                            } finally {
                                trendsBusy = false
                            }
                        }
                    },
                    enabled = !trendsBusy,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    if (trendsBusy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(8.dp))
                    Text(if (trendsBusy) "Researching trends…" else "Find current trending topics")
                }
                if (trends.isNotEmpty()) {
                    Text("Current search trends — tap one to use it", color = Color.White, style = MaterialTheme.typography.titleSmall)
                    trends.forEach { (label, traffic) ->
                        TextButton(
                            onClick = {
                                topic = label.substringAfter(" • ")
                                status = "Selected trend: ${topic}. Create your script when ready."
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("$label  ·  $traffic searches", color = Color(0xFF9ADCF4))
                        }
                    }
                    Text("Google Trends reports approximate search traffic. It does not guarantee that a topic is trending on YouTube or will get views.", color = Color(0xFFFFD180), style = MaterialTheme.typography.bodySmall)
                }
                Text("Language", color = Color.White)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = language == "English", onClick = { language = "English" }, label = { Text("English") })
                    FilterChip(selected = language == "Telugu", onClick = { language = "Telugu" }, label = { Text("తెలుగు") })
                }
                Text("Video format", color = Color.White)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = format == "Long video", onClick = { format = "Long video"; duration = "8–10 minutes" }, label = { Text("Long video") })
                    FilterChip(selected = format == "YouTube Short", onClick = { format = "YouTube Short"; duration = "45–60 seconds" }, label = { Text("Short") })
                }
                OutlinedTextField(value = duration, onValueChange = { duration = it }, label = { Text("Target duration") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                Button(
                    onClick = { scope.launch { generateScript() } },
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    if (busy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    else Icon(Icons.Default.Movie, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text(if (busy) "Creating…" else "Create story & scene plan")
                }
                Text(status, color = if (error) Color(0xFFFF8A80) else Color(0xFF9ADCF4))
                if (script.isNotBlank()) {
                    HorizontalDivider(color = Color(0xFF34475A))
                    Text("Your production script", style = MaterialTheme.typography.titleLarge, color = Color.White)
                    OutlinedTextField(
                        value = script,
                        onValueChange = { updated ->
                            if (updated != script) {
                                voiceoverFile?.delete()
                                videoFile?.delete()
                                subtitleFile?.delete()
                                voiceoverFile = null
                                videoFile = null
                                subtitleFile = null
                            }
                            script = updated
                        },
                        modifier = Modifier.fillMaxWidth(),
                        minLines = 12,
                        label = { Text("Edit your script") },
                        supportingText = { Text("Review and edit the narration and visual instructions before saving.") }
                    )
                    OutlinedButton(
                        onClick = {
                            runCatching {
                                thumbnailFile = createAstraThumbnail(context, script, format == "YouTube Short")
                                saveThumbnail.launch("ASTRA-YouTube-Thumbnail.jpg")
                            }.onFailure {
                                error = true
                                status = "Could not create thumbnail: ${it.message}"
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Create video thumbnail image")
                    }
                    OutlinedButton(
                        onClick = {
                            voiceoverFile?.delete()
                            videoFile?.delete()
                            subtitleFile?.delete()
                            thumbnailFile?.delete()
                            voiceoverFile = null
                            videoFile = null
                            subtitleFile = null
                            thumbnailFile = null
                            topic = ""
                            script = ""
                            selectedPhotos = emptyList()
                            draftPrefs.edit().clear().apply()
                            status = "New video project started. Your previous draft was cleared from this device."
                            error = false
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Start a new video project")
                    }
                    OutlinedButton(onClick = { saveScript.launch("ASTRA-YouTube-Script.txt") }, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Default.Download, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text("Save script to phone")
                    }
                    OutlinedButton(
                        onClick = {
                            val notebook = "https://colab.research.google.com/github/Manojsgh91/ASTRA-AI-Assistant/blob/main/production/ASTRA_3D_Story_Video_Renderer.ipynb"
                            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(notebook)))
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.Movie, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text("Create animated 3D video (free Colab)")
                    }
                    Text(
                        "The 3D renderer is an early procedural animation stage. Generate the voice-over, save the storyboard and narration together as one ZIP, then upload that ZIP in Colab. Realistic AI character modelling and phoneme-accurate lip-sync are not included yet.",
                        color = Color(0xFFFFD180), style = MaterialTheme.typography.bodySmall
                    )
                    Button(
                        onClick = {
                            if (!voiceBusy) scope.launch {
                                voiceBusy = true
                                status = "Preparing voice-over with your phone's speech engine…"
                                try {
                                    val audio = createAstraVoiceover(context, extractAstraNarration(script), language)
                                    voiceoverFile = audio
                                    status = "Voice-over created. Choose where to save the audio file."
                                    saveVoiceover.launch("ASTRA-YouTube-Voiceover.wav")
                                } catch (e: Exception) {
                                    error = true
                                    status = "Voice-over unavailable: ${e.message ?: "Text-to-speech failed"}. Check that a compatible voice is installed on your phone."
                                } finally {
                                    voiceBusy = false
                                }
                            }
                        },
                        enabled = !voiceBusy,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        if (voiceBusy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                        else Icon(Icons.Default.Movie, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text(if (voiceBusy) "Generating voice-over…" else "Generate voice-over audio")
                    }
                    if (voiceoverFile != null) {
                        OutlinedButton(
                            onClick = {
                                runCatching {
                                    productionPackageFile = createAstraProductionPackage(context, script, voiceoverFile!!)
                                    saveProductionPackage.launch("ASTRA-3D-Production-Package.zip")
                                }.onFailure {
                                    error = true
                                    status = "Could not package the storyboard and narration: ${it.message}"
                                }
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Default.Download, contentDescription = null)
                            Spacer(Modifier.width(8.dp))
                            Text("Save 3D production package (one ZIP)")
                        }
                    }
                    OutlinedButton(
                        onClick = {
                            photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(if (selectedPhotos.isEmpty()) "Add photos from phone (optional)" else "Change photos (${selectedPhotos.size} selected)")
                    }
                    if (voiceoverFile != null) {
                        OutlinedButton(
                            onClick = {
                                runCatching {
                                    subtitleFile = createAstraSrt(context, script, voiceoverFile!!)
                                    saveSubtitles.launch("ASTRA-YouTube-Captions.srt")
                                }.onFailure {
                                    error = true
                                    status = "Could not create captions: ${it.message}"
                                }
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Create timed subtitle file (.srt, estimated timing)")
                        }
                        Button(
                            onClick = {
                                if (!videoBusy) scope.launch {
                                    videoBusy = true
                                    error = false
                                    status = "Rendering your narrated MP4 slideshow on this phone…"
                                    try {
                                        val rendered = renderAstraScriptVideo(context, script, voiceoverFile!!, selectedPhotos, format == "YouTube Short")
                                        videoFile = rendered
                                        status = "MP4 created. Choose where to save your video."
                                        val baseName = (topic.ifBlank { "ASTRA-YouTube-Video" })
                                            .take(60)
                                            .replace(Regex("[^A-Za-z0-9_-]+"), "-")
                                            .trim('-')
                                            .ifBlank { "ASTRA-YouTube-Video" }
                                        saveVideo.launch("$baseName.mp4")
                                    } catch (e: Exception) {
                                        error = true
                                        status = "Video export failed: ${e.message ?: "Unknown rendering error"}"
                                    } finally {
                                        videoBusy = false
                                    }
                                }
                            },
                            enabled = !videoBusy,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            if (videoBusy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                            else Icon(Icons.Default.Movie, contentDescription = null)
                            Spacer(Modifier.width(8.dp))
                            Text(if (videoBusy) "Rendering MP4…" else "Create narrated MP4 video")
                        }
                        Text("The renderer exports 16:9 for long videos and vertical 9:16 for Shorts, using ASTRA title and narration cards, selected phone photos, and generated voice-over. It does not yet add stock footage or AI-generated scenes.", color = Color(0xFFFFD180), style = MaterialTheme.typography.bodySmall)
                    }
                    OutlinedButton(
                        onClick = {
                            val send = Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(Intent.EXTRA_SUBJECT, "ASTRA YouTube video script")
                                putExtra(Intent.EXTRA_TEXT, script)
                            }
                            context.startActivity(Intent.createChooser(send, "Share video script"))
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Share script")
                    }
                    Text("Current stage: editable script, storyboard, device-generated voice-over and a first narrated MP4 slideshow renderer. Real footage selection, AI-generated scenes and advanced editing are still future stages.", color = Color(0xFFFFD180), style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

 

private fun createAstraProductionPackage(context: Context, script: String, audioFile: File): File {
    require(script.isNotBlank()) { "Create a storyboard first." }
    require(audioFile.exists() && audioFile.length() > 0L) { "Generate the narration audio first." }
    val output = File(context.cacheDir, "astra-3d-production-${UUID.randomUUID()}.zip")
    ZipOutputStream(output.outputStream().buffered()).use { zip ->
        zip.putNextEntry(ZipEntry("storyboard.txt"))
        zip.write(script.toByteArray(Charsets.UTF_8))
        zip.closeEntry()
        zip.putNextEntry(ZipEntry("narration.wav"))
        audioFile.inputStream().use { it.copyTo(zip) }
        zip.closeEntry()
    }
    return output
}

private fun extractAstraNarration(script: String): String {
    val blocks = Regex("\\[NARRATION\\](.*?)\\[/NARRATION\\]", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
        .findAll(script)
        .map { it.groupValues[1].trim() }
        .filter { it.isNotBlank() }
        .toList()
    return if (blocks.isNotEmpty()) blocks.joinToString("\n\n") else script
}

private suspend fun createAstraVoiceover(context: Context, text: String, language: String): File =
    suspendCancellableCoroutine { continuation ->
        val output = File(context.cacheDir, "astra-voiceover-${UUID.randomUUID()}.wav")
        val utteranceId = "astra-${UUID.randomUUID()}"
        var engine: TextToSpeech? = null
        var finished = false

        fun fail(message: String) {
            if (!finished && continuation.isActive) {
                finished = true
                engine?.shutdown()
                continuation.resumeWithException(IllegalStateException(message))
            }
        }

        engine = TextToSpeech(context) { initStatus ->
            val tts = engine
            if (initStatus != TextToSpeech.SUCCESS || tts == null) {
                fail("Android text-to-speech could not start")
                return@TextToSpeech
            }
            val locale = if (language == "Telugu") Locale("te", "IN") else Locale.US
            if (tts.isLanguageAvailable(locale) < TextToSpeech.LANG_AVAILABLE) {
                fail("The ${if (language == "Telugu") "Telugu" else "English"} voice is not installed or supported")
                return@TextToSpeech
            }
            tts.language = locale
            tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(id: String?) = Unit
                override fun onDone(id: String?) {
                    if (id == utteranceId && !finished && continuation.isActive) {
                        finished = true
                        tts.shutdown()
                        continuation.resume(output)
                    }
                }
                @Deprecated("Deprecated in Android API")
                override fun onError(id: String?) {
                    if (id == utteranceId) fail("Android speech engine failed to create the audio")
                }
                override fun onError(id: String?, errorCode: Int) {
                    if (id == utteranceId) fail("Android speech engine error $errorCode")
                }
            })
            val result = tts.synthesizeToFile(text, Bundle(), output, utteranceId)
            if (result != TextToSpeech.SUCCESS) fail("Android speech engine rejected the audio request")
        }

        continuation.invokeOnCancellation {
            engine?.stop()
            engine?.shutdown()
            output.delete()
        }
    }


private fun createAstraSrt(context: Context, script: String, audioFile: File): File {
    val narration = extractAstraNarration(script)
    val sentences = narration.split(Regex("(?<=[.!?。！？])\\s+"))
        .map { it.trim() }.filter { it.isNotBlank() }
    val captionLines = sentences.flatMap { sentence ->
        sentence.split(Regex("\\s+")).chunked(10).map { it.joinToString(" ") }
    }
    require(captionLines.isNotEmpty()) { "There is no narration text to caption." }

    val retriever = MediaMetadataRetriever()
    val durationMs = try {
        retriever.setDataSource(audioFile.absolutePath)
        retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
            ?: throw IllegalStateException("Could not read voice-over duration.")
    } finally {
        retriever.release()
    }
    require(durationMs > 0L) { "Voice-over audio has no readable duration." }

    val totalWords = captionLines.sumOf { it.split(Regex("\\s+")).size }.coerceAtLeast(1)
    var cursor = 0L
    val entries = captionLines.mapIndexed { index, sentence ->
        val words = sentence.split(Regex("\\s+")).size
        val end = if (index == captionLines.lastIndex) durationMs else
            (cursor + (durationMs * words.toDouble() / totalWords).toLong()).coerceAtMost(durationMs)
        val entry = "${index + 1}\n${formatSrtTime(cursor)} --> ${formatSrtTime(end)}\n${sentence}\n"
        cursor = end
        entry
    }
    return File(context.cacheDir, "ASTRA-YouTube-Captions.srt").apply {
        writeText(entries.joinToString("\n"), Charsets.UTF_8)
    }
}

private fun formatSrtTime(milliseconds: Long): String {
    val hours = milliseconds / 3_600_000
    val minutes = (milliseconds % 3_600_000) / 60_000
    val seconds = (milliseconds % 60_000) / 1_000
    val millis = milliseconds % 1_000
    return "%02d:%02d:%02d,%03d".format(Locale.US, hours, minutes, seconds, millis)
}
