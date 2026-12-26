
package com.astra.assistant

import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.Conversation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.collect
import java.io.File

object LocalGemmaEngine {

    private var engine: Engine? = null
    private var conversation: Conversation? = null
    private var activeBackend: String = "Not initialised"

    private val mutex = Mutex()

    suspend fun initialize(
        modelFile: File,
        cacheDirectory: File
    ): String = mutex.withLock {

        withContext(Dispatchers.IO) {

            if (engine != null && conversation != null) {
                return@withContext activeBackend
            }

            require(modelFile.exists()) {
                "Gemma model file was not found."
            }

            require(modelFile.length() > 1_000_000_000L) {
                "Gemma model file is incomplete."
            }

            var lastError: Exception? = null

            val backends = listOf(
                "GPU" to Backend.GPU(),
                "CPU" to Backend.CPU()
            )

            for ((name, backend) in backends) {

                var candidate: Engine? = null

                try {
                    val config = EngineConfig(
                        modelPath = modelFile.absolutePath,
                        backend = backend,
                        cacheDir = cacheDirectory.absolutePath
                    )

                    candidate = Engine(config)

                    candidate.initialize()

                    val newConversation =
                        candidate.createConversation()

                    engine = candidate
                    conversation = newConversation
                    activeBackend = name

                    return@withContext name

                } catch (error: Exception) {

                    lastError = error

                    try {
                        candidate?.close()
                    } catch (_: Exception) {
                    }
                }
            }

            throw Exception(
                "Gemma could not initialise on GPU or CPU. " +
                (lastError?.message ?: "Unknown engine error.")
            )
        }
    }

    suspend fun generate(prompt: String): String =
        mutex.withLock {

            withContext(Dispatchers.IO) {

                val activeConversation = conversation
                    ?: throw Exception(
                        "Gemma is not initialised. Install the model first."
                    )

                val astraIdentityPrompt = "You are ASTRA, the user's personal AI assistant. Your name and product identity are ASTRA. Do not introduce yourself as Gemma, Google, or any underlying model, and do not volunteer model/provider names. If explicitly asked which model powers you, answer truthfully that ASTRA currently uses a Gemma model developed by Google; ASTRA is the assistant and application. Be warm, useful, concise, supportive and truthful."
                val answer = StringBuilder()

                activeConversation
                    .sendMessageAsync("$astraIdentityPrompt\n\nUser: $prompt")
                    .collect { message ->
                        answer.append(message.toString())
                    }

                answer.toString().trim()
            }
        }

    fun backendName(): String {
        return activeBackend
    }

    suspend fun shutdown() = mutex.withLock {

        withContext(Dispatchers.IO) {

            try {
                conversation?.close()
            } finally {
                conversation = null

                try {
                    engine?.close()
                } finally {
                    engine = null
                    activeBackend = "Not initialised"
                }
            }
        }
    }
}
