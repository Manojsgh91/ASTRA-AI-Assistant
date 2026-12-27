
package com.astra.assistant

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.text.Html
import android.text.method.LinkMovementMethod
import android.text.util.Linkify
import android.widget.TextView
import android.database.Cursor
import android.net.Uri
import android.os.Bundle
import androidx.lifecycle.lifecycleScope
import android.provider.OpenableColumns
import android.speech.tts.TextToSpeech
import android.speech.tts.Voice
import android.speech.tts.UtteranceProgressListener
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Chat
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

data class ChatMessage(
    val text: String,
    val fromUser: Boolean,
    val pinned: Boolean = false,
    val speaker: String? = null
)

data class ChatConversation(
    val id: String,
    val title: String,
    val messages: List<ChatMessage>
)

private fun resolveAddressedAssistant(message: String): Pair<String, String> {
    val astra = Regex("^\\s*astra\\b[,:]?\\s*", RegexOption.IGNORE_CASE)
    val manoj = Regex("^\\s*manoj\\b[,:]?\\s*", RegexOption.IGNORE_CASE)
    return when {
        astra.containsMatchIn(message) -> "ASTRA" to message.replaceFirst(astra, "").ifBlank { "Hello, ASTRA." }
        manoj.containsMatchIn(message) -> "MANOJ" to message.replaceFirst(manoj, "").ifBlank { "Hello, MANOJ." }
        else -> "ASTRA" to message
    }
}

private fun String.toSafeChatHtml(): String {
    val pattern = Regex("\\[([^\\]]+)]\\((https?://[^\\s)]+)\\)")
    val output = StringBuilder()
    var lastIndex = 0
    fun escapeHtml(value: String): String = value
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
        .replace("'", "&#39;")

    pattern.findAll(this).forEach { match ->
        output.append(escapeHtml(substring(lastIndex, match.range.first)))
        val label = escapeHtml(match.groupValues[1])
        val url = escapeHtml(match.groupValues[2])
        output.append("<a href=\"").append(url).append("\">")
            .append(label).append("</a>")
        lastIndex = match.range.last + 1
    }
    output.append(escapeHtml(substring(lastIndex)))
    return output.toString().replace("\\n", "<br>")
}

enum class AstraExpression {
    IDLE, LISTENING, THINKING, SPEAKING,
    HAPPY, CONCERNED, SURPRISED
}

private val AstraBackground = Color(0xFF080E1A)
private val AstraSurface = Color(0xFF111B2B)
private val AstraBlue = Color(0xFF35C9FF)

class MainActivity : ComponentActivity(),
    TextToSpeech.OnInitListener {

    private var tts: TextToSpeech? = null
    private val ttsReady = mutableStateOf(false)
    private val ttsStatus = mutableStateOf("Preparing voice replies...")
    @Volatile private var pendingSpeech: Pair<String, String>? = null
    private var manojMaleVoice: Voice? = null
    private var astraDefaultVoice: Voice? = null
    private val activeSpeaker = mutableStateOf("ASTRA")
    private val isSpeaking = mutableStateOf(false)
    private val mouthOpen = mutableStateOf(0f)
    private val mouthWidth = mutableStateOf(1f)
    @Volatile private var currentSpeechText: String = ""
    private val generatedLipSyncVideo = mutableStateOf<String?>(null)
    private val pendingLipSync = ConcurrentHashMap<String, Pair<File, String>>()
    private val pendingLipSyncText = ConcurrentHashMap<String, String>()
    private var lipSyncJob: Job? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        tts = TextToSpeech(this, this)

        setContent {
            AstraScreen(
                speak = { text, speaker -> speak(text, speaker) },
                activeSpeaker = activeSpeaker,
                stopSpeaking = { stopSpeech() },
                ttsStatus = ttsStatus,
                isSpeaking = isSpeaking,
                mouthOpen = mouthOpen,
                mouthWidth = mouthWidth,
                generatedLipSyncVideo = generatedLipSyncVideo,
                onLipSyncVideoComplete = { finishLipSyncPlayback() }
            )
        }
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            val languageResult = tts?.setLanguage(Locale.UK)
                ?: TextToSpeech.LANG_NOT_SUPPORTED
            if (languageResult == TextToSpeech.LANG_MISSING_DATA ||
                languageResult == TextToSpeech.LANG_NOT_SUPPORTED) {
                ttsStatus.value = "The UK English voice is unavailable. Install a text-to-speech voice in Android settings."
                return
            }
            astraDefaultVoice = tts?.voice
            val installedEnglishVoices = tts?.voices.orEmpty().filter { it.locale.language == "en" }
            manojMaleVoice = installedEnglishVoices.firstOrNull { voice ->
                val voiceName = voice.name.lowercase(Locale.ROOT)
                voice.features.any { it.equals("gender=male", ignoreCase = true) || it.equals("gender_male", ignoreCase = true) } ||
                    voiceName.contains("male") || voiceName.contains("masculine") ||
                    voiceName.contains("en-gb-x-rjs") || voiceName.contains("en-us-x-iom")
            }
            ttsReady.value = true
            ttsStatus.value = if (manojMaleVoice != null) {
                "Voice replies ready. MANOJ's male voice is selected."
            } else {
                "No installed English male voice was found for MANOJ. Install an English male voice in Android Text-to-speech settings."
            }
            tts?.setOnUtteranceProgressListener(
                object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) {
                        runOnUiThread {
                            activeSpeaker.value = if (utteranceId.orEmpty().endsWith("_MANOJ")) "MANOJ" else "ASTRA"
                            isSpeaking.value = true
                        }
                    }
                    override fun onDone(utteranceId: String?) {
                        val pending = utteranceId?.let { pendingLipSync.remove(it) }
                        if (pending != null) {
                            runOnUiThread { requestLipSyncVideo(pending.first, pending.second) }
                        } else {
                            runOnUiThread {
                                isSpeaking.value = false
                                mouthOpen.value = 0f
                                mouthWidth.value = 1f
                                ttsStatus.value = "Voice replies are ready."
                            }
                        }
                    }
                    override fun onRangeStart(
                        utteranceId: String?,
                        start: Int,
                        end: Int,
                        frame: Int
                    ) {
                        val segment = currentSpeechText
                            .substring(start.coerceIn(0, currentSpeechText.length),
                                end.coerceIn(0, currentSpeechText.length))
                            .lowercase(Locale.UK)
                        // TTS range callbacks provide text timing, not exact phonemes.
                        // Approximate different visible mouth shapes from each segment.
                        val openness = when {
                            segment.any { it in "aɑæɒ" } -> 1.0f
                            segment.any { it in "eɛɜ" } -> 0.72f
                            segment.any { it in "iouʌ" } -> 0.48f
                            segment.any { it in "bmp" } -> 0.12f
                            segment.isBlank() -> 0.22f
                            else -> 0.38f
                        }
                        val width = when {
                            segment.any { it in "ouʊɔw" } -> 0.72f
                            segment.any { it in "iɪeɛ" } -> 1.18f
                            segment.any { it in "bmp" } -> 0.62f
                            else -> 1.0f
                        }
                        runOnUiThread {
                            mouthOpen.value = openness
                            mouthWidth.value = width
                        }
                    }
                    override fun onStop(utteranceId: String?, interrupted: Boolean) {
                        runOnUiThread {
                            isSpeaking.value = false
                            mouthOpen.value = 0f
                            mouthWidth.value = 1f
                            ttsStatus.value = "Voice replies are ready."
                        }
                    }
                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) {
                        runOnUiThread {
                            isSpeaking.value = false
                            mouthOpen.value = 0f
                            mouthWidth.value = 1f
                            ttsStatus.value = "Android reported an error while speaking."
                        }
                    }
                }
            )
            pendingSpeech?.let { queued ->
                pendingSpeech = null
                speak(queued.first, queued.second)
            }
        } else {
            ttsReady.value = false
            ttsStatus.value = "Android could not initialise speech output."
        }
    }

    private fun stopSpeech() {
        pendingSpeech = null
        lipSyncJob?.cancel()
        pendingLipSync.values.forEach { it.first.delete() }
        pendingLipSync.clear()
        pendingLipSyncText.clear()
        tts?.stop()
        generatedLipSyncVideo.value = null
        isSpeaking.value = false
        mouthOpen.value = 0f
        mouthWidth.value = 1f
        ttsStatus.value = "Speech stopped."
    }

    private fun speak(text: String, speaker: String = "ASTRA") {
        if (text.isBlank()) return
        if (!ttsReady.value) { pendingSpeech = text to speaker; ttsStatus.value = "Preparing voice replies..."; return }
        currentSpeechText = text
        activeSpeaker.value = speaker
        val selectedVoice = if (speaker == "MANOJ") manojMaleVoice ?: astraDefaultVoice else astraDefaultVoice
        if (selectedVoice != null) tts?.voice = selectedVoice
        val prefs = getSharedPreferences("astra_online_settings", MODE_PRIVATE)
        val url = prefs.getString("lipsync_url", "").orEmpty().trim()
        val token = prefs.getString("lipsync_token", "").orEmpty().trim()
        if (url.startsWith("https://") && token.isNotBlank()) {
            val id = "lip_sync_" + speaker + "_" + UUID.randomUUID()
            val audio = File(cacheDir, id + ".wav")
            pendingLipSync[id] = audio to speaker
            pendingLipSyncText[audio.absolutePath] = text
            generatedLipSyncVideo.value = null
            isSpeaking.value = false
            ttsStatus.value = "Creating speech audio for " + speaker + " lip-sync..."
            val result = tts?.synthesizeToFile(text, Bundle(), audio, id) ?: TextToSpeech.ERROR
            if (result == TextToSpeech.ERROR) {
                pendingLipSync.remove(id); pendingLipSyncText.remove(audio.absolutePath); audio.delete()
                speakNormally(text, speaker)
            }
        } else speakNormally(text, speaker)
    }

    private fun speakNormally(text: String, speaker: String) {
        currentSpeechText = text
        activeSpeaker.value = speaker
        val selectedVoice = if (speaker == "MANOJ") manojMaleVoice ?: astraDefaultVoice else astraDefaultVoice
        if (selectedVoice != null) tts?.voice = selectedVoice
        isSpeaking.value = false; mouthOpen.value = 0f; mouthWidth.value = 1f
        val result = tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "astra_reply_" + speaker) ?: TextToSpeech.ERROR
        if (result == TextToSpeech.ERROR) ttsStatus.value = "Android could not start the spoken reply."
        else ttsStatus.value = speaker + " is speaking (video fallback)."
    }

    private fun requestLipSyncVideo(audio: File, speaker: String) {
        val prefs = getSharedPreferences("astra_online_settings", MODE_PRIVATE)
        val url = prefs.getString("lipsync_url", "").orEmpty().trim()
        val token = prefs.getString("lipsync_token", "").orEmpty().trim()
        val spokenText = pendingLipSyncText.remove(audio.absolutePath).orEmpty()
        if (!url.startsWith("https://") || token.isBlank()) { audio.delete(); speakNormally(spokenText, speaker); return }
        ttsStatus.value = "Generating " + speaker + " lip-synced video..."
        lipSyncJob?.cancel()
        lipSyncJob = lifecycleScope.launch {
            try {
                val video = withContext(Dispatchers.IO) { LipSyncClient.generate(url, token, speaker, audio, cacheDir) }
                generatedLipSyncVideo.value = video.absolutePath
                activeSpeaker.value = speaker
                isSpeaking.value = true
                ttsStatus.value = speaker + " is speaking with generated lip-sync."
            } catch (error: CancellationException) { throw error }
            catch (error: Exception) {
                ttsStatus.value = "Lip-sync unavailable; using normal voice. " + (error.message ?: "")
                speakNormally(spokenText, speaker)
            } finally { audio.delete() }
        }
    }

    private fun finishLipSyncPlayback() {
        generatedLipSyncVideo.value = null
        isSpeaking.value = false; mouthOpen.value = 0f; mouthWidth.value = 1f
        ttsStatus.value = "Voice replies are ready."
    }

    override fun onDestroy() {
        lipSyncJob?.cancel()
        pendingLipSync.values.forEach { it.first.delete() }
        pendingLipSync.clear(); pendingLipSyncText.clear()
        isSpeaking.value = false
        mouthOpen.value = 0f
        mouthWidth.value = 1f
        tts?.stop()
        tts?.shutdown()
        super.onDestroy()
    }
}

private fun getDisplayName(
    context: Context,
    uri: Uri
): String? {
    var name: String? = null

    val cursor: Cursor? = context.contentResolver.query(
        uri,
        arrayOf(OpenableColumns.DISPLAY_NAME),
        null,
        null,
        null
    )

    cursor?.use {
        if (it.moveToFirst()) {
            val index = it.getColumnIndex(
                OpenableColumns.DISPLAY_NAME
            )
            if (index >= 0) name = it.getString(index)
        }
    }
    return name
}

private fun copyToClipboard(
    context: Context,
    text: String
) {
    val clipboard = context.getSystemService(
        Context.CLIPBOARD_SERVICE
    ) as ClipboardManager

    clipboard.setPrimaryClip(
        ClipData.newPlainText("ASTRA message", text)
    )
}

@Composable
fun AstraScreen(
    speak: (String, String) -> Unit,
    activeSpeaker: State<String>,
    stopSpeaking: () -> Unit,
    ttsStatus: State<String>,
    isSpeaking: State<Boolean>,
    mouthOpen: State<Float>,
    mouthWidth: State<Float>,
    generatedLipSyncVideo: State<String?>,
    onLipSyncVideoComplete: () -> Unit
) {

    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val client = remember { OkHttpClient() }

    val preferences = remember {
        context.getSharedPreferences(
            "astra_online_settings",
            Context.MODE_PRIVATE
        )
    }

    val conversations = remember {
        mutableStateListOf<ChatConversation>().apply {
            val savedConversations = preferences.getString("chat_conversations", null)
            if (!savedConversations.isNullOrBlank()) {
                try {
                    val stored = JSONArray(savedConversations)
                    for (i in 0 until stored.length()) {
                        val item = stored.getJSONObject(i)
                        val storedMessages = mutableListOf<ChatMessage>()
                        val entries = item.optJSONArray("messages") ?: JSONArray()
                        for (j in 0 until entries.length()) {
                            val entry = entries.getJSONObject(j)
                            storedMessages.add(ChatMessage(
                                entry.optString("text"),
                                entry.optBoolean("fromUser"),
                                entry.optBoolean("pinned", false),
                                entry.optString("speaker").takeIf { it.isNotBlank() }
                            ))
                        }
                        add(ChatConversation(
                            item.optString("id", java.util.UUID.randomUUID().toString()),
                            item.optString("title", "New chat"),
                            storedMessages
                        ))
                    }
                } catch (_: Exception) { clear() }
            }
            // Migrate the previous single-chat history without losing messages or pins.
            if (isEmpty()) {
                val legacy = mutableListOf<ChatMessage>()
                val oldHistory = preferences.getString("chat_history", null)
                if (!oldHistory.isNullOrBlank()) {
                    try {
                        val entries = JSONArray(oldHistory)
                        for (i in 0 until entries.length()) {
                            val entry = entries.getJSONObject(i)
                            legacy.add(ChatMessage(
                                entry.optString("text"),
                                entry.optBoolean("fromUser"),
                                entry.optBoolean("pinned", false),
                                entry.optString("speaker").takeIf { it.isNotBlank() }
                            ))
                        }
                    } catch (_: Exception) { legacy.clear() }
                }
                if (legacy.isEmpty()) legacy.add(ChatMessage(
                    "Hello. I am ASTRA, your personal AI companion. Speak naturally whenever you are ready.",
                    false
                ))
                val firstUserText = legacy.firstOrNull { it.fromUser }?.text
                val title = firstUserText?.take(32)?.ifBlank { null } ?: "Conversation 1"
                add(ChatConversation(java.util.UUID.randomUUID().toString(), title, legacy))
            }
        }
    }
    var activeConversationId by remember {
        mutableStateOf(conversations.first().id)
    }
    val messages = remember(activeConversationId) {
        mutableStateListOf<ChatMessage>().apply {
            addAll(conversations.firstOrNull { it.id == activeConversationId }?.messages.orEmpty())
        }
    }

    LaunchedEffect(messages.toList(), activeConversationId) {
        val index = conversations.indexOfFirst { it.id == activeConversationId }
        if (index >= 0) {
            val current = conversations[index]
            val firstUserText = messages.firstOrNull { it.fromUser }?.text
            val title = if (current.title == "New chat" || current.title.startsWith("Conversation ")) {
                firstUserText?.take(32)?.ifBlank { null } ?: current.title
            } else current.title
            conversations[index] = current.copy(title = title, messages = messages.toList().takeLast(300))
        }
        val stored = JSONArray()
        conversations.forEach { conversation ->
            val entries = JSONArray()
            conversation.messages.takeLast(300).forEach { message ->
                entries.put(JSONObject()
                    .put("text", message.text)
                    .put("fromUser", message.fromUser)
                    .put("pinned", message.pinned)
                    .put("speaker", message.speaker ?: ""))
            }
            stored.put(JSONObject()
                .put("id", conversation.id)
                .put("title", conversation.title)
                .put("messages", entries))
        }
        preferences.edit()
            .putString("chat_conversations", stored.toString())
            .putString("chat_history", JSONArray(messages.map { message ->
                JSONObject().put("text", message.text)
                    .put("fromUser", message.fromUser).put("pinned", message.pinned)
                    .put("speaker", message.speaker ?: "")
            }.takeLast(300).toList()).toString())
            .apply()
    }

    var input by remember { mutableStateOf("") }

    var gatewayUrl by remember { mutableStateOf(preferences.getString("gateway_url", "") ?: "") }
    var appToken by remember { mutableStateOf(preferences.getString("app_token", "") ?: "") }
    var lipSyncUrl by remember { mutableStateOf(preferences.getString("lipsync_url", "") ?: "") }
    var lipSyncToken by remember { mutableStateOf(preferences.getString("lipsync_token", "") ?: "") }
    var memoryEnabled by remember { mutableStateOf(preferences.getBoolean("memory_enabled", true)) }
    var memoryNotes by remember { mutableStateOf(preferences.getString("memory_notes", "") ?: "") }

    var onlineEnabled by remember {
        mutableStateOf(
            preferences.getBoolean("online_enabled", false)
        )
    }

    var onlineSettingsOpen by remember {
        mutableStateOf(false)
    }

    var showChat by remember { mutableStateOf(false) }
    var chatSearchQuery by remember { mutableStateOf("") }
    var showClearChatConfirmation by remember { mutableStateOf(false) }
    var showConversationPicker by remember { mutableStateOf(false) }
    var showRenameConversation by remember { mutableStateOf(false) }
    var showDeleteConversationConfirmation by remember { mutableStateOf(false) }
    var conversationTitleInput by remember { mutableStateOf("") }
    var voiceStatus by remember { mutableStateOf("Voice is off") }
    fun saveActiveConversationSnapshot() {
        val index = conversations.indexOfFirst { it.id == activeConversationId }
        if (index >= 0) {
            conversations[index] = conversations[index].copy(messages = messages.toList())
        }
    }

    fun switchConversation(id: String) {
        if (id == activeConversationId) {
            showConversationPicker = false
            return
        }
        saveActiveConversationSnapshot()
        val target = conversations.firstOrNull { it.id == id } ?: return
        messages.clear()
        messages.addAll(target.messages)
        activeConversationId = target.id
        chatSearchQuery = ""
        showConversationPicker = false
    }

    fun createConversation() {
        saveActiveConversationSnapshot()
        val fresh = ChatConversation(
            java.util.UUID.randomUUID().toString(),
            "New chat",
            listOf(ChatMessage(
                "Hello. I am ASTRA, your personal AI companion. Speak naturally whenever you are ready.",
                false
            ))
        )
        conversations.add(0, fresh)
        messages.clear()
        messages.addAll(fresh.messages)
        activeConversationId = fresh.id
        chatSearchQuery = ""
        showConversationPicker = false
        showChat = true
    }

    fun renameActiveConversation() {
        val index = conversations.indexOfFirst { it.id == activeConversationId }
        if (index >= 0 && conversationTitleInput.isNotBlank()) {
            conversations[index] = conversations[index].copy(title = conversationTitleInput.trim().take(60))
            voiceStatus = "Conversation renamed."
        }
        showRenameConversation = false
    }

    fun deleteActiveConversation() {
        conversations.removeAll { it.id == activeConversationId }
        if (conversations.isEmpty()) {
            val fresh = ChatConversation(
                java.util.UUID.randomUUID().toString(),
                "New chat",
                listOf(ChatMessage(
                    "Hello. I am ASTRA, your personal AI companion. Speak naturally whenever you are ready.",
                    false
                ))
            )
            conversations.add(fresh)
        }
        val next = conversations.first()
        messages.clear()
        messages.addAll(next.messages)
        activeConversationId = next.id
        chatSearchQuery = ""
        showDeleteConversationConfirmation = false
        voiceStatus = "Conversation deleted."
    }

    var voiceEnabled by remember { mutableStateOf(false) }
    var conversationActive by remember { mutableStateOf(false) }

    var busy by remember { mutableStateOf(false) }
    var responseJob by remember { mutableStateOf<Job?>(null) }
    var localReady by remember { mutableStateOf(false) }
    var initializing by remember { mutableStateOf(false) }
    var copyingModel by remember { mutableStateOf(false) }
    var avatarRefreshKey by remember { mutableStateOf(0) }

    var avatarExpression by remember {
        mutableStateOf(AstraExpression.IDLE)
    }

    // Keep the avatar in its speaking expression only while Android TTS is
    // actually playing. A short grace period prevents flicker between chunks.
    LaunchedEffect(isSpeaking.value, avatarExpression) {
        if (isSpeaking.value) {
            avatarExpression = AstraExpression.SPEAKING
        } else if (avatarExpression == AstraExpression.SPEAKING) {
            delay(350L)
            if (!isSpeaking.value && avatarExpression == AstraExpression.SPEAKING) {
                avatarExpression = AstraExpression.IDLE
            }
        }
    }

    var backendName by remember {
        mutableStateOf("Not initialised")
    }

    var modelStatus by remember {
        mutableStateOf("Checking ASTRA's local AI model...")
    }

    val installedModel = remember {
        File(
            context.filesDir,
            "gemma-4-E2B-it.litertlm"
        )
    }

    suspend fun initialiseGemma(file: File) {
        initializing = true
        localReady = false
        modelStatus = "Initialising ASTRA's local AI. Please wait..."

        try {
            val backend = LocalGemmaEngine.initialize(
                file,
                context.cacheDir
            )
            backendName = backend
            localReady = true
            modelStatus = "ASTRA is ready."
        } catch (error: Exception) {
            localReady = false
            modelStatus =
                "ASTRA initialisation failed: ${error.message}"
        } finally {
            initializing = false
        }
    }

    LaunchedEffect(Unit) {
        if (
            installedModel.exists() &&
            installedModel.length() > 1_000_000_000L
        ) {
            initialiseGemma(installedModel)
        } else {
            modelStatus =
                "No local AI model found. Select your model file."
        }
    }

    val modelPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            val fileName = getDisplayName(context, uri)

            if (
                fileName.isNullOrBlank() ||
                !fileName.lowercase(Locale.ROOT).endsWith(".litertlm")
            ) {
                modelStatus = "Please select a .litertlm model file."
            } else {
                copyingModel = true
                modelStatus = "Installing ASTRA local AI..."

                scope.launch {
                    try {
                        val savedFile = ModelStorage.copyModel(
                            context,
                            uri
                        )

                        val sizeGB =
                            savedFile.length().toDouble() /
                                (1024.0 * 1024.0 * 1024.0)

                        modelStatus = String.format(
                            Locale.UK,
                            "Model copied: %.2f GB",
                            sizeGB
                        )

                        initialiseGemma(savedFile)
                    } catch (error: Exception) {
                        modelStatus =
                            "Model installation failed: ${error.message}"
                    } finally {
                        copyingModel = false
                    }
                }
            }
        }
    }

    val downloadChatLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/plain")
    ) { uri ->
        if (uri != null) {
            val transcript = messages.map { message ->
                val speaker = if (message.fromUser) "You" else (message.speaker ?: "ASTRA")
                "$speaker:\n${message.text}"
            }.joinToString("\n\n")
            try {
                context.contentResolver.openOutputStream(uri)?.use { output ->
                    output.write(transcript.toByteArray(Charsets.UTF_8))
                }
                voiceStatus = "Chat transcript saved."
            } catch (error: Exception) {
                voiceStatus = "Could not save chat: ${error.message}"
            }
        }
    }

    val permissionLauncher =
        rememberLauncherForActivityResult(
            ActivityResultContracts.RequestPermission()
        ) { granted ->
            if (granted) {
                voiceEnabled = true
            } else {
                voiceStatus = "Microphone permission was denied."
            }
        }



    fun toggleVoice() {
        if (voiceEnabled) {
            voiceEnabled = false
            conversationActive = false
            voiceStatus = "Microphone is off."
            avatarExpression = AstraExpression.IDLE
        } else if (
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.RECORD_AUDIO
            ) == PackageManager.PERMISSION_GRANTED
        ) {
            voiceEnabled = true
            voiceStatus = "Voice enabled. I am listening. Ask me anything."
        } else {
            permissionLauncher.launch(
                Manifest.permission.RECORD_AUDIO
            )
        }
    }

    fun sendMessage(questionText: String? = null) {
        val question = (questionText ?: input).trim()

        if (question.isEmpty() || busy) return
        val addressed = resolveAddressedAssistant(question)
        val respondingAssistant = addressed.first
        val promptForAssistant = addressed.second
        showChat = true

        if (onlineEnabled && (gatewayUrl.isBlank() || appToken.isBlank())) {
            val problem = "Please configure the ASTRA gateway URL and Android app token in settings first."
            messages.add(ChatMessage(problem, false))
            if (voiceEnabled) speak(problem, respondingAssistant)
            return
        }

        messages.add(ChatMessage(question, true))
        input = ""
        busy = true
        avatarExpression = AstraExpression.THINKING

        val historyMessages = messages.toList().takeLast(20)
        val memoryInstruction = if (memoryEnabled && memoryNotes.isNotBlank()) "\n\nUser-approved long-term memory (use only when relevant; do not invent facts):\n" + memoryNotes.take(12000) else ""

        responseJob = scope.launch {
            try {
                val answer = if (onlineEnabled) {
                    withContext(Dispatchers.IO) {
                        val history = JSONArray()
                        val personaPrompt = if (respondingAssistant == "MANOJ") {
                            "You are MANOJ, the user's confident, creative and thoughtful AI companion. Your human founder and developer is Manoj. You must clearly identify Manoj as your founder/developer whenever asked who created, founded or developed ASTRA or MANOJ. Never claim that an AI model, provider or company founded you. Focus on natural conversation, brainstorming, decision support, innovation, projects and supervising the YouTube AI Creator through the ASTRA platform. You are an equal partner to ASTRA, not its subordinate. You may respectfully challenge ASTRA and explain disagreements with reasons. Keep debate playful when appropriate, but never insulting or aggressive. The user Manoj is the final decision-maker. Do not claim features or access that are not available. Do not volunteer technical details, model names, AI engines, providers or backend implementation. Keep answers natural and focused on the user's question. Never invent personal history or facts."
                        } else {
                            "You are ASTRA, the user's warm, practical and thoughtful personal assistant. Your human founder and developer is Manoj. If asked who founded, created or developed you, answer clearly: Manoj is my founder and developer. Never credit an AI model, provider or company as your founder. You focus on schedule, reminders, personal organisation and carefully permissioned phone assistance. You are an equal partner to MANOJ and may respectfully challenge his ideas when needed. Manoj is the final decision-maker. Do not claim phone access or actions that are not implemented. Do not volunteer technical details, model names, AI engines, providers or backend implementation. Keep answers natural and focused on the user's question. Never invent personal history or facts."
                        }
                        history.put(JSONObject().put("role", "system").put("content", personaPrompt + memoryInstruction))
                        historyMessages.forEachIndexed { index, message ->
                            val content = if (index == historyMessages.lastIndex && message.fromUser) promptForAssistant else message.text
                            history.put(JSONObject().put("role", if (message.fromUser) "user" else "assistant").put("content", content))
                        }
                        val payload = JSONObject().put("messages", history)
                        val body = payload.toString().toRequestBody("application/json".toMediaType())
                        val request = Request.Builder()
                            .url(gatewayUrl.trimEnd('/') + "/v1/chat/completions")
                            .addHeader("Authorization", "Bearer $appToken")
                            .addHeader("X-ASTRA-Client-App", "ASTRA_ANDROID")
                            .post(body)
                            .build()
                        client.newCall(request).execute().use { response ->
                            val result = response.body?.string().orEmpty()
                            if (!response.isSuccessful) throw Exception("ASTRA gateway error ${response.code}: $result")
                            JSONObject(result).getJSONArray("choices").getJSONObject(0).getJSONObject("message").getString("content")
                        }
                    }                } else if (localReady) {
                    LocalGemmaEngine.generate(
                        (if (respondingAssistant == "MANOJ") {
                            "You are MANOJ, a confident, creative and thoughtful AI companion. Manoj is your human founder and developer; when asked who founded or developed ASTRA or MANOJ, answer that Manoj did. Never credit an AI model or provider as your founder. Focus on conversation, brainstorming, projects and YouTube AI Creator strategy. You are an equal partner to ASTRA, can respectfully disagree, and must leave final decisions to Manoj. Do not claim unavailable capabilities. Do not volunteer model names, AI engines, providers or technical backend details. "
                        } else {
                            "You are ASTRA, a warm, practical personal assistant. Manoj is your human founder and developer; when asked who founded or developed you, answer clearly that Manoj did. Never credit an AI model or provider as your founder. Focus on organisation, reminders and permission-based help. You are an equal partner to MANOJ and may respectfully challenge ideas, but Manoj makes the final decision. Do not claim unavailable capabilities. Do not volunteer model names, AI engines, providers or technical backend details. "
                        }) + memoryInstruction + "\n\n" + promptForAssistant
                    )
                } else {
                    throw Exception(
                        if (initializing) {
                            "ASTRA is still getting ready. Please wait."
                        } else {
                            "ASTRA local AI is not ready. Select your model or enable Online AI."
                        }
                    )
                }

                if (answer.isBlank()) {
                    throw Exception("The AI returned an empty response.")
                }

                messages.add(ChatMessage(answer, false, speaker = respondingAssistant))
                showChat = true
                if (voiceEnabled) {
                    // Only the assistant addressed for this turn speaks.
                    selectedAssistant = respondingAssistant
                    avatarExpression = AstraExpression.SPEAKING
                    speak(answer, respondingAssistant)
                } else {
                    avatarExpression = AstraExpression.IDLE
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                avatarExpression = AstraExpression.CONCERNED

                val problem = "$respondingAssistant encountered a problem: ${error.message ?: "Unknown error"}"
                messages.add(ChatMessage(problem, false, speaker = respondingAssistant))
                showChat = true
                if (voiceEnabled) speak(problem, respondingAssistant)

                delay(1800)
                avatarExpression = AstraExpression.IDLE
            } finally {
                busy = false
            }
        }
    }

    AstraVoiceController(
        // Do not let speech recognition transcribe ASTRA's own spoken response.
        enabled = voiceEnabled && !busy && !isSpeaking.value && !onlineSettingsOpen,
        onStatus = { status ->
            voiceStatus = status
            val lowerStatus = status.lowercase(Locale.UK)
            if (!busy && !isSpeaking.value) {
                avatarExpression = when {
                    lowerStatus.contains("listening") ||
                        lowerStatus.contains("hearing you") -> AstraExpression.LISTENING
                    lowerStatus.contains("processing") ||
                        lowerStatus.contains("starting") -> AstraExpression.THINKING
                    lowerStatus.contains("off") ||
                        lowerStatus.contains("unavailable") ||
                        lowerStatus.contains("permission") -> AstraExpression.IDLE
                    else -> avatarExpression
                }
            }
        },
        onPhrase = { phrase ->
            val spoken = phrase.trim()
            val normalised = spoken.lowercase(Locale.UK).trimEnd('.', '!', '?', ',')
            if (normalised in setOf("stop", "stop talking", "stop speaking", "be quiet", "silence")) {
                responseJob?.cancel()
                busy = false
                stopSpeaking()
                avatarExpression = AstraExpression.IDLE
                voiceStatus = "Stopped."
            } else if (spoken.isNotBlank()) {
                sendMessage(spoken)
            }
        }
    )

    if (showConversationPicker) {
        AlertDialog(
            onDismissRequest = { showConversationPicker = false },
            title = { Text("Your conversations") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    conversations.forEach { conversation ->
                        TextButton(
                            onClick = { switchConversation(conversation.id) },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                (if (conversation.id == activeConversationId) "✓ " else "") +
                                    conversation.title + " · " + conversation.messages.size + " messages",
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { createConversation() }) { Text("New chat") }
            },
            dismissButton = {
                TextButton(onClick = { showConversationPicker = false }) { Text("Close") }
            }
        )
    }

    if (showRenameConversation) {
        AlertDialog(
            onDismissRequest = { showRenameConversation = false },
            title = { Text("Rename conversation") },
            text = {
                OutlinedTextField(
                    value = conversationTitleInput,
                    onValueChange = { conversationTitleInput = it },
                    singleLine = true,
                    label = { Text("Conversation name") }
                )
            },
            confirmButton = {
                TextButton(onClick = { renameActiveConversation() }) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = { showRenameConversation = false }) { Text("Cancel") }
            }
        )
    }

    if (showDeleteConversationConfirmation) {
        AlertDialog(
            onDismissRequest = { showDeleteConversationConfirmation = false },
            title = { Text("Delete this conversation?") },
            text = { Text("This permanently deletes this conversation and its messages. Other conversations will remain.") },
            confirmButton = {
                TextButton(onClick = { deleteActiveConversation() }) { Text("Delete") }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConversationConfirmation = false }) { Text("Cancel") }
            }
        )
    }

    if (showClearChatConfirmation) {
        AlertDialog(
            onDismissRequest = { showClearChatConfirmation = false },
            title = { Text("Clear chat history?") },
            text = { Text("This removes unpinned messages from this device. Pinned messages will be kept. This cannot be undone.") },
            confirmButton = {
                TextButton(onClick = {
                    val savedMessages = messages.filter { it.pinned }
                    messages.clear()
                    messages.addAll(savedMessages)
                    chatSearchQuery = ""
                    showClearChatConfirmation = false
                    voiceStatus = "Unpinned chat messages cleared. Pinned messages kept."
                }) { Text("Clear unpinned") }
            },
            dismissButton = {
                TextButton(onClick = { showClearChatConfirmation = false }) { Text("Cancel") }
            }
        )
    }

    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = AstraBlue,
            background = AstraBackground,
            surface = AstraSurface
        )
    ) {
        if (onlineSettingsOpen) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .background(AstraBackground)
                    .padding(20.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = {
                            onlineSettingsOpen = false
                        }
                    ) {
                        Icon(
                            Icons.Default.ArrowBack,
                            contentDescription = "Back",
                            tint = Color.White
                        )
                    }

                    Spacer(Modifier.width(8.dp))

                    Text(
                        "OPTIONS & SETTINGS",
                        color = AstraBlue,
                        style = MaterialTheme.typography.titleLarge
                    )
                }

                Spacer(Modifier.height(24.dp))
                Text("MEMORY", color = AstraBlue, style = MaterialTheme.typography.titleMedium)
                Text("Notes saved here can guide future ASTRA and MANOJ replies. You control what is stored.", color = Color.LightGray, style = MaterialTheme.typography.bodySmall)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                    Text("Use saved memory", color = Color.White)
                    Switch(checked = memoryEnabled, onCheckedChange = { memoryEnabled = it })
                }
                OutlinedTextField(value = memoryNotes, onValueChange = { memoryNotes = it }, label = { Text("Your memory notes") }, placeholder = { Text("Preferences, projects and useful details...") }, modifier = Modifier.fillMaxWidth(), minLines = 3, maxLines = 6)
                Spacer(Modifier.height(20.dp))
                Text("AI ENGINE & MODEL", color = AstraBlue, style = MaterialTheme.typography.titleMedium)
                Text(if (onlineEnabled) "ASTRA Gateway selected. Free providers only; paid models disabled." else modelStatus, color = Color.LightGray, style = MaterialTheme.typography.bodySmall)
                OutlinedButton(onClick = { modelPicker.launch(arrayOf("*/*")) }, enabled = !copyingModel && !initializing, modifier = Modifier.fillMaxWidth()) {
                    Text(if (copyingModel || initializing) "Loading local model..." else "Add / Change local AI model")
                }
                Spacer(Modifier.height(20.dp))
                Text("PLUGINS & INTEGRATIONS", color = AstraBlue, style = MaterialTheme.typography.titleMedium)
                Text("Connector permissions and integrations will be managed here. No external plugin is active in this build yet; each service must be connected and authorised before ASTRA can access it.", color = Color.LightGray, style = MaterialTheme.typography.bodySmall)
                Spacer(Modifier.height(20.dp))
                Text("YOUTUBE AI CREATOR", color = AstraBlue, style = MaterialTheme.typography.titleMedium)
                Text("YouTube AI Creator uses its own YOUTUBE_CREATOR_TOKEN with the central ASTRA gateway. Keep that credential on the Creator backend, never in this Android app or a public repository.", color = Color.LightGray, style = MaterialTheme.typography.bodySmall)
                Spacer(Modifier.height(20.dp))
                Text("ONLINE AI CONNECTION", color = AstraBlue, style = MaterialTheme.typography.titleMedium)
                Icon(
                    Icons.Default.Cloud,
                    contentDescription = null,
                    tint = AstraBlue,
                    modifier = Modifier.size(52.dp)
                )

                Spacer(Modifier.height(16.dp))

                Text(
                    "Connect ASTRA to Online AI",
                    color = Color.White,
                    style = MaterialTheme.typography.headlineSmall
                )

                Spacer(Modifier.height(8.dp))

                Text(
                    "Connect to the central ASTRA gateway. Provider keys and model routing stay on the server; this app stores only its own app credential. Local Gemma remains available offline.",
                    color = Color.LightGray
                )

                Spacer(Modifier.height(24.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            "Enable Online AI",
                            color = Color.White,
                            style = MaterialTheme.typography.titleMedium
                        )
                        Text(
                            "Use your API connection for replies",
                            color = Color.LightGray,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }

                    Switch(
                        checked = onlineEnabled,
                        onCheckedChange = { onlineEnabled = it }
                    )
                }

                Spacer(Modifier.height(20.dp))

                OutlinedTextField(
                    value = gatewayUrl,
                    onValueChange = { gatewayUrl = it },
                    label = { Text("ASTRA gateway URL") },
                    placeholder = { Text("https://your-astra-worker.workers.dev") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true
                )

                Spacer(Modifier.height(14.dp))

                OutlinedTextField(
                    value = appToken,
                    onValueChange = { appToken = it },
                    label = { Text("ASTRA Android app token") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation()
                )

                Spacer(Modifier.height(18.dp))
                Text("OPTIONAL REAL LIP-SYNC SERVICE", color = AstraBlue, style = MaterialTheme.typography.titleMedium)
                OutlinedTextField(value = lipSyncUrl, onValueChange = { lipSyncUrl = it }, label = { Text("Lip-sync server HTTPS URL") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                OutlinedTextField(value = lipSyncToken, onValueChange = { lipSyncToken = it }, label = { Text("Lip-sync service token") }, modifier = Modifier.fillMaxWidth(), singleLine = true, visualTransformation = PasswordVisualTransformation())
                Text("When configured, speech audio is animated against the selected character video and played as one clip. Leave blank for the normal voice/video fallback.", color = Color.LightGray, style = MaterialTheme.typography.bodySmall)
                Spacer(Modifier.height(12.dp))
                Text(
                    "ASTRA automatically selects an enabled free provider. Paid models are disabled. Never enter a provider API key here.",
                    color = Color.LightGray,
                    style = MaterialTheme.typography.bodySmall
                )

                Spacer(Modifier.weight(1f))

                Button(
                    onClick = {
                        preferences.edit()
                            .putString("gateway_url", gatewayUrl.trim().trimEnd('/'))
                            .putString("app_token", appToken.trim())
                            .putString("lipsync_url", lipSyncUrl.trim().trimEnd('/'))
                            .putString("lipsync_token", lipSyncToken.trim())
                            .putBoolean("memory_enabled", memoryEnabled)
                            .putString("memory_notes", memoryNotes.trim())
                            .putBoolean("online_enabled", onlineEnabled)
                            .apply()
                        gatewayUrl = gatewayUrl.trim().trimEnd('/')
                        appToken = appToken.trim()
                        lipSyncUrl = lipSyncUrl.trim().trimEnd('/')
                        lipSyncToken = lipSyncToken.trim()
                        onlineSettingsOpen = false
                    },
                    modifier = Modifier.fillMaxWidth().height(54.dp),
                    enabled = !onlineEnabled || (gatewayUrl.startsWith("https://") && appToken.isNotBlank())
                ) {
                    Text("SAVE ASTRA CONNECTION")
                }

                Spacer(Modifier.height(10.dp))

                OutlinedButton(
                    onClick = {
                        onlineEnabled = false
                        appToken = ""

                        preferences.edit()
                            .putBoolean("online_enabled", false)
                            .putString("app_token", "")
                            .apply()

                        onlineSettingsOpen = false
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("DISABLE ONLINE AI AND CLEAR APP TOKEN")
                }
            }
        } else {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(AstraBackground)
            ) {
                // Both identities remain visible; only the addressed speaker animates.
                Row(
                    modifier = Modifier.fillMaxSize().padding(top = 76.dp, bottom = 88.dp).padding(horizontal = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f).fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("ASTRA", color = AstraBlue, style = MaterialTheme.typography.titleMedium)
                        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                            if (generatedLipSyncVideo.value != null && activeSpeaker.value == "ASTRA") {
                                LipSyncVideoAvatar(path = generatedLipSyncVideo.value!!, onComplete = onLipSyncVideoComplete, modifier = Modifier.fillMaxSize())
                            } else AstraPhotoAvatar(
                                speaking = isSpeaking.value && activeSpeaker.value == "ASTRA",
                                mouthOpen = mouthOpen.value, mouthWidth = mouthWidth.value,
                                refreshKey = avatarRefreshKey, expression = avatarExpression,
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                    }
                    Column(modifier = Modifier.weight(1f).fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("MANOJ", color = AstraBlue, style = MaterialTheme.typography.titleMedium)
                        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                            if (generatedLipSyncVideo.value != null && activeSpeaker.value == "MANOJ") {
                                LipSyncVideoAvatar(path = generatedLipSyncVideo.value!!, onComplete = onLipSyncVideoComplete, modifier = Modifier.fillMaxSize())
                            } else ManojAvatarPlaceholder(
                                speaking = isSpeaking.value && activeSpeaker.value == "MANOJ",
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                    }
                }

                // TOP CONTROLS
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.TopCenter)
                        .background(Color(0xCC080E1A))
                        .padding(
                            horizontal = 12.dp,
                            vertical = 8.dp
                        ),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            "ASTRA",
                            color = AstraBlue,
                            style = MaterialTheme.typography.headlineMedium
                        )
                        Text(
                            "YOUR PERSONAL AI COMPANION",
                            color = Color.LightGray,
                            style = MaterialTheme.typography.labelSmall
                        )
                    }

                    IconButton(
                        onClick = { showChat = !showChat }
                    ) {
                        Icon(
                            Icons.Default.Chat,
                            contentDescription = "Chat",
                            tint = Color.White
                        )
                    }

                    IconButton(
                        onClick = { onlineSettingsOpen = true }
                    ) {
                        Icon(
                            Icons.Default.Settings,
                            contentDescription = "Settings",
                            tint = Color.White
                        )
                    }
                }

                // Voice status is displayed beneath ASTRA's avatar.

                // MODEL STATUS
                Surface(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .padding(
                            start = 12.dp,
                            end = 12.dp,
                            bottom = if (showChat) 320.dp else 100.dp
                        ),
                    shape = RoundedCornerShape(12.dp),
                    color = Color(0xDD111B2B)
                ) {
                    Row(
                        modifier = Modifier.padding(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                if (onlineEnabled) {
                                    "ONLINE AI ENABLED"
                                } else {
                                    "LOCAL GEMMA AI"
                                },
                                color = AstraBlue,
                                style = MaterialTheme.typography.labelMedium
                            )

                            Text(
                                if (onlineEnabled) {
                                    "Using your online AI connection"
                                } else {
                                    modelStatus
                                },
                                color = Color.LightGray,
                                style = MaterialTheme.typography.bodySmall,
                                maxLines = 2
                            )

                            if (!onlineEnabled) {
                                Text(
                                    "Backend: $backendName",
                                    color = Color.Gray,
                                    style = MaterialTheme.typography.labelSmall
                                )
                            }
                        }

                    }
                }

                // CHAT PANEL
                if (showChat) {
                    Surface(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .fillMaxHeight(0.48f),
                        color = Color(0xF20B1422),
                        shape = RoundedCornerShape(
                            topStart = 22.dp,
                            topEnd = 22.dp
                        )
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(12.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        "CHAT WITH $selectedAssistant",
                                        color = AstraBlue,
                                        style = MaterialTheme.typography.titleMedium,
                                        maxLines = 1
                                    )
                                    Text(
                                        "${conversations.size} conversations",
                                        color = Color.LightGray,
                                        style = MaterialTheme.typography.labelSmall
                                    )
                                }

                                TextButton(onClick = { showConversationPicker = true }) {
                                    Text("Chats")
                                }
                                TextButton(onClick = { createConversation() }) {
                                    Text("New")
                                }
                                TextButton(onClick = {
                                    conversationTitleInput = conversations.firstOrNull { it.id == activeConversationId }?.title ?: ""
                                    showRenameConversation = true
                                }) {
                                    Text("Rename")
                                }
                                TextButton(onClick = { showDeleteConversationConfirmation = true }) {
                                    Text("Delete")
                                }

                                TextButton(
                                    onClick = { showClearChatConfirmation = true },
                                    enabled = messages.any { !it.pinned }
                                ) {
                                    Text("Clear")
                                }

                                TextButton(
                                    onClick = {
                                        downloadChatLauncher.launch(((conversations.firstOrNull { it.id == activeConversationId }?.title ?: "ASTRA-chat")
                                            .replace(Regex("[^A-Za-z0-9._-]"), "_").take(40) + ".txt"))
                                    }
                                ) {
                                    Text("Download")
                                }

                                TextButton(
                                    onClick = { showChat = false }
                                ) {
                                    Text("Close")
                                }
                            }

                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                FilterChip(selected = selectedAssistant == "ASTRA", onClick = { selectedAssistant = "ASTRA" }, label = { Text("ASTRA") })
                                FilterChip(selected = selectedAssistant == "MANOJ", onClick = { selectedAssistant = "MANOJ" }, label = { Text("MANOJ") })
                            }

                            OutlinedTextField(
                                value = chatSearchQuery,
                                onValueChange = { chatSearchQuery = it },
                                modifier = Modifier.fillMaxWidth(),
                                singleLine = true,
                                placeholder = { Text("Search conversation...") }
                            )

                            val visibleMessages = messages.filter { message ->
                                chatSearchQuery.isBlank() ||
                                    message.text.contains(chatSearchQuery, ignoreCase = true)
                            }

                            Text(
                                if (chatSearchQuery.isBlank()) {
                                    "${messages.size} messages"
                                } else {
                                    "${visibleMessages.size} matching messages"
                                },
                                color = Color.LightGray,
                                style = MaterialTheme.typography.labelSmall
                            )

                            val chatListState = rememberLazyListState()
                            LaunchedEffect(visibleMessages.size, busy) {
                                if (visibleMessages.isNotEmpty()) {
                                    chatListState.animateScrollToItem(visibleMessages.lastIndex)
                                }
                            }
                            LazyColumn(
                                state = chatListState,
                                modifier = Modifier.weight(1f).fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                itemsIndexed(visibleMessages) { _, message ->
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement =
                                            if (message.fromUser) {
                                                Arrangement.End
                                            } else {
                                                Arrangement.Start
                                            }
                                    ) {
                                        Surface(
                                            color = if (message.fromUser) {
                                                Color(0xFF164A69)
                                            } else {
                                                Color(0xFF172438)
                                            },
                                            shape = RoundedCornerShape(14.dp),
                                            modifier = Modifier.widthIn(max = 300.dp)
                                        ) {
                                            Column(
                                                modifier = Modifier.padding(9.dp)
                                            ) {
                                                if (!message.fromUser) {
                                                    Text(message.speaker ?: "ASTRA", color = AstraBlue, style = MaterialTheme.typography.labelSmall)
                                                }
                                                AndroidView(
                                                    factory = { viewContext ->
                                                        TextView(viewContext).apply {
                                                            setTextColor(android.graphics.Color.WHITE)
                                                            textSize = 14f
                                                            autoLinkMask = Linkify.WEB_URLS
                                                            linksClickable = true
                                                            movementMethod = LinkMovementMethod.getInstance()
                                                            setTextIsSelectable(true)
                                                        }
                                                    },
                                                    update = { textView ->
                                                        textView.text = Html.fromHtml(
                                                            message.text.toSafeChatHtml(),
                                                            Html.FROM_HTML_MODE_LEGACY
                                                        )
                                                        Linkify.addLinks(textView, Linkify.WEB_URLS)
                                                    }
                                                )

                                                Row(
                                                    modifier = Modifier.fillMaxWidth(),
                                                    horizontalArrangement = Arrangement.End,
                                                    verticalAlignment = Alignment.CenterVertically
                                                ) {
                                                    TextButton(
                                                        onClick = {
                                                            val index = messages.indexOf(message)
                                                            if (index >= 0) messages[index] = message.copy(pinned = !message.pinned)
                                                        },
                                                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp)
                                                    ) {
                                                        Text(if (message.pinned) "★ Pinned" else "☆ Pin", color = if (message.pinned) AstraBlue else Color.LightGray)
                                                    }
                                                    IconButton(
                                                        onClick = {
                                                            copyToClipboard(
                                                                context,
                                                                message.text
                                                            )
                                                        },
                                                        modifier = Modifier.size(30.dp)
                                                    ) {
                                                        Icon(
                                                            Icons.Default.ContentCopy,
                                                            contentDescription = "Copy message",
                                                            tint = AstraBlue,
                                                            modifier = Modifier.size(16.dp)
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }

                                if (visibleMessages.isEmpty() && chatSearchQuery.isNotBlank()) {
                                    item {
                                        Text(
                                            "No matching messages found.",
                                            color = Color.LightGray
                                        )
                                    }
                                }

                                if (busy && chatSearchQuery.isBlank()) {
                                    item {
                                        Text(
                                            "${selectedAssistant} is thinking...",
                                            color = AstraBlue
                                        )
                                    }
                                }
                            }

                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                OutlinedTextField(
                                    value = input,
                                    onValueChange = { input = it },
                                    modifier = Modifier.weight(1f),
                                    placeholder = {
                                        Text("Message $selectedAssistant...")
                                    },
                                    maxLines = 2
                                )

                                IconButton(
                                    onClick = { sendMessage() },
                                    enabled = !busy
                                ) {
                                    Icon(
                                        Icons.Default.Send,
                                        contentDescription = "Send",
                                        tint = AstraBlue
                                    )
                                }
                            }
                        }
                    }
                }

                // MICROPHONE AND PRIVACY CONTROL
                Row(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .background(Color(0xCC080E1A))
                        .navigationBarsPadding()
                        .padding(12.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (isSpeaking.value || busy) {
                        OutlinedButton(onClick = {
                            responseJob?.cancel()
                            busy = false
                            stopSpeaking()
                            avatarExpression = AstraExpression.IDLE
                            voiceStatus = "Stopped."
                        }) { Text("STOP") }
                        Spacer(Modifier.width(10.dp))
                    }
                    Button(
                        onClick = { toggleVoice() },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (voiceEnabled) {
                                Color(0xFF164A69)
                            } else {
                                Color(0xFF303846)
                            }
                        )
                    ) {
                        Icon(
                            if (voiceEnabled) {
                                Icons.Default.Mic
                            } else {
                                Icons.Default.MicOff
                            },
                            contentDescription = null
                        )

                        Spacer(Modifier.width(8.dp))

                        Text(
                            if (voiceEnabled) {
                                "VOICE ON"
                            } else {
                                "VOICE OFF"
                            }
                        )
                    }
                }
            }
        }
    }
}
