
package com.astra.assistant

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.database.Cursor
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.speech.RecognizerIntent
import android.speech.tts.TextToSpeech
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Send
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.File
import java.util.Locale

data class ChatMessage(
    val text: String,
    val fromUser: Boolean
)

class MainActivity : ComponentActivity(), TextToSpeech.OnInitListener {

    private var tts: TextToSpeech? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        tts = TextToSpeech(this, this)

        setContent {
            AstraScreen(
                speak = { speak(it) }
            )
        }
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            tts?.language = Locale.UK
        }
    }

    private fun speak(text: String) {
        tts?.speak(
            text,
            TextToSpeech.QUEUE_FLUSH,
            null,
            "astra_reply"
        )
    }

    override fun onDestroy() {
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

            if (index >= 0) {
                name = it.getString(index)
            }
        }
    }

    return name
}

@Composable
fun AstraScreen(speak: (String) -> Unit) {

    val context =
        androidx.compose.ui.platform.LocalContext.current

    val messages = remember {
        mutableStateListOf(
            ChatMessage(
                "Hello. I am ASTRA, your personal AI companion. " +
                    "How can I help you today?",
                false
            )
        )
    }

    var input by remember { mutableStateOf("") }
    var apiKey by remember { mutableStateOf("") }

    var model by remember {
        mutableStateOf("gpt-4o-mini")
    }

    var endpoint by remember {
        mutableStateOf(
            "https://api.openai.com/v1/chat/completions"
        )
    }

    var listening by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }

    var localReady by remember { mutableStateOf(false) }
    var initializing by remember { mutableStateOf(false) }
    var copyingModel by remember { mutableStateOf(false) }

    var avatarExpression by remember {
        mutableStateOf(AstraExpression.IDLE)
    }

    var backendName by remember {
        mutableStateOf("Not initialised")
    }

    var modelStatus by remember {
        mutableStateOf("Checking for installed Gemma model...")
    }

    val scope = rememberCoroutineScope()
    val client = remember { OkHttpClient() }

    val installedModel = remember {
        File(
            context.filesDir,
            "gemma-4-E2B-it.litertlm"
        )
    }

    suspend fun initialiseGemma(file: File) {

        initializing = true
        localReady = false
        modelStatus = "Initialising Gemma. Please wait..."

        try {
            val backend = LocalGemmaEngine.initialize(
                file,
                context.cacheDir
            )

            backendName = backend
            localReady = true

            modelStatus =
                "Gemma is ready. Running on $backend."

        } catch (error: Exception) {

            localReady = false

            modelStatus =
                "Gemma initialisation failed: ${error.message}"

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
                "No installed Gemma model found. Select your model."
        }
    }

    LaunchedEffect(avatarExpression) {
        if (avatarExpression == AstraExpression.SPEAKING) {
            delay(5000)
            if (avatarExpression == AstraExpression.SPEAKING) {
                avatarExpression = AstraExpression.IDLE
            }
        }
    }

    val modelPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->

        if (uri != null) {

            val fileName = getDisplayName(context, uri)

            if (
                fileName.isNullOrBlank() ||
                !fileName.lowercase(Locale.ROOT)
                    .endsWith(".litertlm")
            ) {

                modelStatus =
                    "Please select a .litertlm model file."

            } else {

                copyingModel = true
                modelStatus = "Copying Gemma model..."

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

    val permissionLauncher =
        rememberLauncherForActivityResult(
            ActivityResultContracts.RequestPermission()
        ) { granted ->

            if (granted) {
                listening = true
            }
        }

    fun startListening() {

        if (
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.RECORD_AUDIO
            ) == PackageManager.PERMISSION_GRANTED
        ) {

            listening = true

        } else {

            permissionLauncher.launch(
                Manifest.permission.RECORD_AUDIO
            )
        }
    }

    val speechLauncher =
        rememberLauncherForActivityResult(
            ActivityResultContracts.StartActivityForResult()
        ) { result ->

            if (
                result.resultCode ==
                android.app.Activity.RESULT_OK
            ) {

                val spoken = result.data
                    ?.getStringArrayListExtra(
                        RecognizerIntent.EXTRA_RESULTS
                    )
                    ?.firstOrNull()

                if (!spoken.isNullOrBlank()) {
                    input = spoken
                }
            }

            listening = false
            avatarExpression = AstraExpression.IDLE
        }

    LaunchedEffect(listening) {

        if (listening) {

            avatarExpression = AstraExpression.LISTENING

            val intent = Intent(
                RecognizerIntent.ACTION_RECOGNIZE_SPEECH
            ).apply {

                putExtra(
                    RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                    RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
                )

                putExtra(
                    RecognizerIntent.EXTRA_LANGUAGE,
                    Locale.UK
                )
            }

            speechLauncher.launch(intent)
        }
    }

    fun sendMessage() {

        val question = input.trim()

        if (question.isEmpty() || busy) return

        messages.add(
            ChatMessage(question, true)
        )

        input = ""
        busy = true
        avatarExpression = AstraExpression.THINKING

        val historyMessages = messages
            .toList()
            .takeLast(20)

        scope.launch {

            try {

                val answer = if (localReady) {

                    LocalGemmaEngine.generate(question)

                } else if (apiKey.isNotBlank()) {

                    withContext(Dispatchers.IO) {

                        val history = org.json.JSONArray()

                        history.put(
                            JSONObject()
                                .put("role", "system")
                                .put(
                                    "content",
                                    "You are ASTRA, a warm, helpful " +
                                        "and intelligent personal AI " +
                                        "companion. Be supportive, " +
                                        "respectful and honest."
                                )
                        )

                        historyMessages.forEach {

                            history.put(
                                JSONObject()
                                    .put(
                                        "role",
                                        if (it.fromUser)
                                            "user"
                                        else
                                            "assistant"
                                    )
                                    .put("content", it.text)
                            )
                        }

                        val payload = JSONObject()
                            .put("model", model)
                            .put("messages", history)

                        val body = payload.toString()
                            .toRequestBody(
                                "application/json".toMediaType()
                            )

                        val request = Request.Builder()
                            .url(endpoint)
                            .addHeader(
                                "Authorization",
                                "Bearer $apiKey"
                            )
                            .post(body)
                            .build()

                        client.newCall(request)
                            .execute()
                            .use { response ->

                                val result =
                                    response.body?.string().orEmpty()

                                if (!response.isSuccessful) {
                                    throw Exception(
                                        "API error ${response.code}: $result"
                                    )
                                }

                                JSONObject(result)
                                    .getJSONArray("choices")
                                    .getJSONObject(0)
                                    .getJSONObject("message")
                                    .getString("content")
                            }
                    }

                } else {

                    throw Exception(
                        if (initializing) {
                            "Gemma is still loading. Please wait."
                        } else {
                            "Local Gemma is not ready. " +
                                "Check the model installation status."
                        }
                    )
                }

                if (answer.isBlank()) {
                    throw Exception(
                        "The AI returned an empty response."
                    )
                }

                messages.add(
                    ChatMessage(answer, false)
                )

                avatarExpression = AstraExpression.SPEAKING
                speak(answer)

                delay((answer.length * 45L).coerceIn(5000L, 20000L))

                if (avatarExpression == AstraExpression.SPEAKING) {
                    avatarExpression = AstraExpression.IDLE
                }

            } catch (error: Exception) {

                avatarExpression = AstraExpression.CONCERNED

                messages.add(
                    ChatMessage(
                        "ASTRA encountered a problem: ${error.message}",
                        false
                    )
                )

                delay(1800)
                avatarExpression = AstraExpression.IDLE

            } finally {
                busy = false
            }
        }
    }

    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Color(0xFF35C9FF),
            background = Color(0xFF080E1A),
            surface = Color(0xFF111B2B)
        )
    ) {

        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0xFF080E1A))
                .padding(16.dp)
        ) {

            Text(
                "ASTRA",
                style = MaterialTheme.typography.headlineLarge,
                color = Color(0xFF35C9FF)
            )

            Text(
                "YOUR PERSONAL AI COMPANION",
                color = Color.LightGray,
                style = MaterialTheme.typography.labelMedium
            )

            Spacer(Modifier.height(8.dp))

            // Animated avatar
            Box(
                modifier = Modifier.fillMaxWidth(),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    AstraAvatar(
                        expression = avatarExpression,
                        modifier = Modifier.size(190.dp)
                    )

                    Text(
                        when (avatarExpression) {
                            AstraExpression.IDLE -> "ASTRA is here"
                            AstraExpression.LISTENING -> "Listening to you..."
                            AstraExpression.THINKING -> "Thinking..."
                            AstraExpression.SPEAKING -> "Speaking..."
                            AstraExpression.HAPPY -> "Happy"
                            AstraExpression.CONCERNED -> "I'm here with you"
                            AstraExpression.SURPRISED -> "Oh!"
                        },
                        color = Color(0xFF35C9FF),
                        style = MaterialTheme.typography.labelLarge
                    )
                }
            }

            Spacer(Modifier.height(8.dp))

            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                color = Color(0xFF111B2B)
            ) {

                Column(
                    modifier = Modifier.padding(12.dp)
                ) {

                    Text(
                        "LOCAL GEMMA AI",
                        color = Color(0xFF35C9FF)
                    )

                    Spacer(Modifier.height(6.dp))

                    Text(
                        modelStatus,
                        color = Color.White
                    )

                    Text(
                        "Backend: $backendName",
                        color = Color.LightGray
                    )

                    Spacer(Modifier.height(8.dp))

                    Button(
                        onClick = {
                            modelPicker.launch(arrayOf("*/*"))
                        },
                        enabled = !copyingModel && !initializing,
                        modifier = Modifier.fillMaxWidth()
                    ) {

                        Text(
                            if (copyingModel) {
                                "Copying model..."
                            } else if (initializing) {
                                "Initialising Gemma..."
                            } else {
                                "Select Gemma model"
                            }
                        )
                    }

                    if (copyingModel || initializing) {
                        LinearProgressIndicator(
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }

            Spacer(Modifier.height(10.dp))

            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                color = Color(0xFF111B2B)
            ) {

                Column(
                    modifier = Modifier.padding(12.dp)
                ) {

                    Text(
                        "OPTIONAL ONLINE AI",
                        color = Color(0xFF35C9FF)
                    )

                    OutlinedTextField(
                        value = apiKey,
                        onValueChange = { apiKey = it },
                        label = { Text("API key") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true
                    )

                    OutlinedTextField(
                        value = endpoint,
                        onValueChange = { endpoint = it },
                        label = { Text("API endpoint") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true
                    )

                    OutlinedTextField(
                        value = model,
                        onValueChange = { model = it },
                        label = { Text("Online AI model") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true
                    )
                }
            }

            Spacer(Modifier.height(10.dp))

            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {

                items(messages) { message ->

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement =
                            if (message.fromUser)
                                Arrangement.End
                            else
                                Arrangement.Start
                    ) {

                        Surface(
                            color =
                                if (message.fromUser)
                                    Color(0xFF164A69)
                                else
                                    Color(0xFF172438),
                            shape = RoundedCornerShape(16.dp)
                        ) {

                            SelectionContainer {
                                Text(
                                    message.text,
                                    modifier = Modifier.padding(12.dp),
                                    color = Color.White
                                )
                            }
                        }
                    }
                }

                if (busy) {
                    item {
                        Text(
                            "ASTRA is thinking...",
                            color = Color(0xFF35C9FF)
                        )
                    }
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {

                IconButton(
                    onClick = { startListening() },
                    modifier = Modifier.background(
                        Color(0xFF164A69),
                        CircleShape
                    )
                ) {

                    Icon(
                        Icons.Default.Mic,
                        contentDescription = "Speak",
                        tint = Color.White
                    )
                }

                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it },
                    modifier = Modifier.weight(1f),
                    placeholder = {
                        Text("Talk to ASTRA...")
                    },
                    maxLines = 3
                )

                IconButton(
                    onClick = { sendMessage() },
                    enabled = !busy
                ) {

                    Icon(
                        Icons.Default.Send,
                        contentDescription = "Send",
                        tint = Color(0xFF35C9FF)
                    )
                }
            }
        }
    }
}
