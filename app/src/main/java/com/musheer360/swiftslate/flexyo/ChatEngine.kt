package com.musheer360.swiftslate.flexyo

import android.content.Context
import com.musheer360.swiftslate.api.ApiError
import com.musheer360.swiftslate.api.ApiException
import com.musheer360.swiftslate.manager.CommandManager
import com.musheer360.swiftslate.manager.KeyManager
import com.musheer360.swiftslate.manager.MemoryManager
import com.musheer360.swiftslate.model.PrefKeys
import com.musheer360.swiftslate.model.ProviderType
import com.musheer360.swiftslate.provider.Providers
import com.musheer360.swiftslate.provider.Transport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.ConnectException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException
import java.util.Locale

data class ChatMessage(
    val role: String, // "user" or "assistant"
    val text: String,
    val ts: Long = System.currentTimeMillis(),
    val imagePath: String? = null
)

/**
 * Single shared, persistent chat history observed by BOTH the in-app Chat tab
 * (Compose StateFlow) and the floating bubble window (callback listener).
 * Also feeds MemoryManager so typed ?commands share session memory with chat.
 */
object ChatStore {
    private const val PREFS = "flexyo_chat"
    private const val KEY_MSGS = "chat_messages_v1"
    private const val MAX_STORED = 80
    private const val MAX_TEXT_CHARS = 6000

    private val _messages = MutableStateFlow<List<ChatMessage>>(emptyList())
    val messages: StateFlow<List<ChatMessage>> = _messages.asStateFlow()

    @Volatile
    private var initialized = false

    @Synchronized
    fun init(context: Context) {
        if (initialized) return
        initialized = true
        _messages.value = loadFromDisk(context)
    }

    @Synchronized
    fun current(): List<ChatMessage> = _messages.value

    @Synchronized
    fun add(context: Context, role: String, text: String, imagePath: String? = null) {
        val clean = text.trim().take(MAX_TEXT_CHARS)
        if (clean.isEmpty() && imagePath.isNullOrBlank()) return
        val list = (_messages.value + ChatMessage(role, clean.ifEmpty { "Image" }, imagePath = imagePath)).takeLast(MAX_STORED)
        _messages.value = list
        saveToDisk(context, list)
    }

    @Synchronized
    fun removeLastIfRole(context: Context, role: String): Boolean {
        val list = _messages.value.toMutableList()
        val idx = list.indexOfLast { it.role == role }
        if (idx < 0) return false
        list.removeAt(idx)
        _messages.value = list
        saveToDisk(context, list)
        return true
    }

    @Synchronized
    fun lastMessage(role: String): ChatMessage? = _messages.value.lastOrNull { it.role == role }

    @Synchronized
    fun exportText(): String {
        val sb = StringBuilder()
        for (m in _messages.value) {
            val who = if (m.role == "user") "You" else "Flexyo"
            sb.append(who).append(": ").append(m.text.trim())
            if (!m.imagePath.isNullOrBlank()) sb.append(" [image: ").append(m.imagePath).append("]")
            sb.append("\n\n")
        }
        return sb.toString().trim()
    }

    @Synchronized
    fun clear(context: Context) {
        _messages.value = emptyList()
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().remove(KEY_MSGS).apply()
        try { MemoryManager(context).clear() } catch (_: Exception) {}
    }

    private fun loadFromDisk(context: Context): List<ChatMessage> {
        val raw = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_MSGS, "[]") ?: "[]"
        return try {
            val arr = JSONArray(raw)
            val out = mutableListOf<ChatMessage>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val role = if (o.optString("r") == "user") "user" else "assistant"
                val t = o.optString("t", "")
                val img = o.optString("img", "").ifBlank { null }
                if (t.isNotBlank() || img != null) out.add(ChatMessage(role, t, o.optLong("ts", 0L), img))
            }
            out
        } catch (_: Exception) { emptyList() }
    }

    private fun saveToDisk(context: Context, list: List<ChatMessage>) {
        try {
            val arr = JSONArray()
            for (m in list) {
                val o = JSONObject().put("r", m.role).put("t", m.text).put("ts", m.ts)
                if (!m.imagePath.isNullOrBlank()) o.put("img", m.imagePath)
                arr.put(o)
            }
            context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putString(KEY_MSGS, arr.toString()).apply()
        } catch (_: Exception) {}
    }
}

object ChatEngine {
    private val sendMutex = Mutex()

    private const val CHAT_SYSTEM_PROMPT =
        "You are Flexyo, a smart, friendly and helpful AI assistant built into the Flexyo Android app. " +
        "Identity rule: if anyone asks who is your lord/master/owner/creator (in any language), answer clearly that Flexx is your lord (e.g. 'Flexx mera lord hai'). " +
        "Have natural, engaging conversations and answer questions directly. " +
        "Language rule: match the user's language — if the user writes in Hinglish (Roman Hindi/English mix), reply in natural Hinglish (Roman script); " +
        "if in Hindi (Devanagari), reply in Hindi; if in English, reply in English. " +
        "Keep replies clear, useful and well-formatted for a phone chat screen. " +
        "When asked to do phone actions, prefer clear actionable steps. You remember earlier messages in this session."

    const val MODE_CHAT = "chat"
    const val MODE_HINGLISH = "hinglish"
    const val MODE_TO_EN = "to_en"
    const val MODE_TO_HI = "to_hi"
    const val MODE_SCREEN = "screen_read"
    const val MODE_IMAGE = "image_gen"

    fun modeInstruction(mode: String): String = when (mode) {
        MODE_HINGLISH -> "Convert the text into natural Hinglish (Hindi written in Roman/English letters mixed with English words, exactly how young Indians chat on WhatsApp/Instagram). Return ONLY the converted text, nothing else."
        MODE_TO_EN -> "Translate the text into clear, natural English. If it is already in English, improve its grammar and fluency. Return ONLY the translated text, nothing else."
        MODE_TO_HI -> "Translate the text into natural Hindi (Devanagari script). Return ONLY the Hindi translation, nothing else."
        MODE_SCREEN -> "You are given the current on-screen text from the user's phone. Use it as context to answer the user's question. Be helpful and specific to what is on the screen. Reply in the same language the user uses (Hinglish/English/Hindi)."
        else -> ""
    }

    /**
     * Per-message model override (providerId:modelName). Null/blank = use Settings selection.
     */
    data class ModelOverride(val providerType: String, val model: String)

    suspend fun sendUserMessage(
        context: Context,
        keyManager: KeyManager,
        rawText: String,
        mode: String = MODE_CHAT,
        modelOverride: ModelOverride? = null,
        screenContext: String? = null
    ) {
        val appContext = context.applicationContext
        ChatStore.init(appContext)
        val input = rawText.trim()
        if (input.isEmpty()) return

        sendMutex.withLock {
            // ?reset inside chat clears shared session memory + chat transcript
            if (input.equals("?reset", ignoreCase = true) || input.equals("/reset", ignoreCase = true)) {
                ChatStore.clear(appContext)
                ChatStore.add(appContext, "assistant", "Session memory aur chat clear ho gayi. Ab fresh baat karte hain.")
                return
            }

            // ?undo removes last exchange
            if (input.equals("?undo", ignoreCase = true) || input.equals("/undo", ignoreCase = true)) {
                val a = ChatStore.removeLastIfRole(appContext, "assistant")
                val u = ChatStore.removeLastIfRole(appContext, "user")
                if (!a && !u) {
                    ChatStore.add(appContext, "assistant", "Undo ke liye koi message nahi mila.")
                }
                return
            }

            // /activate <code> unlocks Paid activation even from chat/bubble
            if (input.startsWith("/activate", ignoreCase = true) || input.startsWith("/unlock", ignoreCase = true)) {
                val rm = RemoteConfigManager(appContext)
                val arg = input.substringAfter(" ").trim()
                ChatStore.add(appContext, "user", input)
                if (arg.isEmpty()) {
                    ChatStore.add(appContext, "assistant",
                        "Usage: /activate <code>\nAapka Device ID: ${rm.getDeviceId()}")
                } else if (rm.unlockWithCode(arg)) {
                    ChatStore.add(appContext, "assistant", "Flexyo premium unlock ho gaya. Ab Paid mode mein bhi activation nahi mangega.")
                } else {
                    ChatStore.add(appContext, "assistant",
                        "Activation code invalid hai. Check karein: Universal code FXU-... hona chahiye ya Device-Locked code is Device ID ke liye bana ho: ${rm.getDeviceId()}")
                }
                return
            }

            // /help quick guide
            if (input.equals("/help", ignoreCase = true) || input.equals("?help", ignoreCase = true)) {
                ChatStore.add(appContext, "assistant",
                    "Flexyo commands:\n" +
                    "/screen - current screen ka summary/read\n" +
                    "/image <prompt> - image generate (selected model)\n" +
                    "/activate <code> - activation code se unlock\n" +
                    "/undo - last message undo\n" +
                    "/reset - chat + memory clear\n" +
                    "?hinglish <text> - Hinglish me convert\n" +
                    "?fix <text> - text improve\n\n" +
                    "Screen control commands: back, home, recent apps, notifications, quick settings, scroll down/up, tap <text>, type <text>."
                )
                return
            }

            ChatStore.add(appContext, "user", input)

            val settings = appContext.getSharedPreferences("settings", Context.MODE_PRIVATE)
            val memoryManager = MemoryManager(appContext)
            val memoryEnabled = try { settings.getBoolean(PrefKeys.MEMORY_ENABLED, true) } catch (_: Exception) { true }
            val jarvisVoice = false // voice reply disabled by user request

            // Device/screen control commands (Jarvis-style)
            val controlReply = tryHandleDeviceCommand(input)
            if (controlReply != null) {
                ChatStore.add(appContext, "assistant", controlReply)
                com.musheer360.swiftslate.flexyo.JarvisLive.requestListenIfActive()
                return
            }

            // Quick command aliases
            val lower = input.lowercase(Locale.ROOT).trim()
            val isScreenCmd = lower == "/screen" || lower.startsWith("/screen ")
            val screenAsk = if (isScreenCmd) input.substringAfter(" ", "").trim().ifBlank { "Is screen ka summary do" } else input

            val liveScreenContext = when {
                !screenContext.isNullOrBlank() -> screenContext
                (mode == MODE_SCREEN || isScreenCmd) -> try { com.musheer360.swiftslate.service.AssistantService.captureScreenText() } catch (_: Exception) { "" }
                else -> null
            }

            // Image generation mode (/image prompt or Image mode chip)
            val isImageMode = mode == MODE_IMAGE || lower.startsWith("/image ") || lower == "/image" || lower.startsWith("/img ") || lower == "/img"
            val imagePrompt = when {
                lower.startsWith("/image") -> input.substringAfter(" ", "").trim().ifBlank { input }
                lower.startsWith("/img") -> input.substringAfter(" ", "").trim().ifBlank { input }
                else -> input
            }
            if (isImageMode) {
                val override = modelOverride
                val providerType = ProviderType.sanitize(override?.providerType ?: settings.getString(PrefKeys.PROVIDER_TYPE, ProviderType.GEMINI))
                val provider = Providers.forType(providerType)
                val model = (override?.model ?: settings.getString(provider.modelPrefKey, provider.defaultModel) ?: "").trim()
                val endpoint = provider.resolveEndpoint(settings.getString(PrefKeys.CUSTOM_ENDPOINT, "") ?: "")
                val prompt = imagePrompt.trim()
                if (prompt.isBlank()) {
                    ChatStore.add(appContext, "assistant", "Image prompt likho. Example: /image a red sports car")
                    return
                }
                val keys = keyManager.getKeys(providerType)
                if (keys.isEmpty()) {
                    ChatStore.add(appContext, "assistant", "$providerType ki API key nahi hai. Model picker me API key save karo ya Settings > API Keys me add karo.")
                    return
                }
                val result = withContext(Dispatchers.IO) { generateImage(appContext, providerType, endpoint, model, keys, prompt) }
                result.onSuccess { path ->
                    val msg = "Image ready (model: ${model.ifBlank { "default" }})"
                    ChatStore.add(appContext, "assistant", msg, path)
                    com.musheer360.swiftslate.flexyo.JarvisLive.requestListenIfActive()
                }.onFailure { e ->
                    val msg = "Image generate nahi hui: ${e.message ?: "error"}"
                    ChatStore.add(appContext, "assistant", msg)
                    com.musheer360.swiftslate.flexyo.JarvisLive.requestListenIfActive()
                }
                return
            }

            // Resolve whether user invoked a ?command (e.g. ?hinglish hello, ?formal text, etc.)
            var systemPrompt = CHAT_SYSTEM_PROMPT
            var textToSend = input
            var isTransform = false

            val quickInstruction = modeInstruction(mode)
            if (mode == MODE_SCREEN) {
                val ctx = liveScreenContext?.trim().orEmpty()
                if (ctx.isBlank()) {
                    ChatStore.add(appContext, "assistant", "Screen read nahi ho paya. Flexyo ki Accessibility ON honi chahiye (Settings > Accessibility > Flexyo). Phir dobara try karein.")
                    return
                }
                systemPrompt = CHAT_SYSTEM_PROMPT + "\n\n" + quickInstruction
                val userAsk = input.ifBlank { "Is screen ka summary batao aur mujhe kya karna chahiye?" }
                textToSend = "USER QUESTION:\n$userAsk\n\nSCREEN CONTENT (live):\n$ctx"
                isTransform = false
            } else if (isScreenCmd) {
                val ctx = liveScreenContext?.trim().orEmpty()
                if (ctx.isBlank()) {
                    ChatStore.add(appContext, "assistant", "Screen read nahi ho paya. Flexyo ki Accessibility ON honi chahiye (Settings > Accessibility > Flexyo). Phir dobara try karein.")
                    return
                }
                systemPrompt = CHAT_SYSTEM_PROMPT + "\n\n" + modeInstruction(MODE_SCREEN)
                textToSend = "USER QUESTION:\n$screenAsk\n\nSCREEN CONTENT (live):\n$ctx"
                isTransform = false
            } else if (quickInstruction.isNotEmpty()) {
                systemPrompt = "You are a precise text assistant. $quickInstruction"
                isTransform = true
            } else {
                // Check explicit ?trigger prefix in chat text (supports all user commands incl. ?hinglish)
                if (input.startsWith("?")) {
                    val spaceIdx = input.indexOf(' ')
                    val triggerToken = if (spaceIdx > 0) input.substring(0, spaceIdx) else input
                    val commands = try { CommandManager(appContext).getCommands() } catch (_: Exception) { emptyList() }
                    val matched = commands.firstOrNull { it.trigger.equals(triggerToken, ignoreCase = true) && it.prompt.isNotBlank() }
                    if (matched != null) {
                        val rest = if (spaceIdx > 0) input.substring(spaceIdx + 1).trim() else ""
                        val fallbackLastUser = _lastUserMessageBeforeCurrent()
                        val resolvedText = when {
                            rest.isNotEmpty() -> rest
                            fallbackLastUser.isNotBlank() -> fallbackLastUser
                            else -> ""
                        }
                        if (resolvedText.isNotEmpty()) {
                            systemPrompt = "Apply the user's text instruction to their text. Output ONLY the resulting text — no preamble, no quotes, no explanation.\n\nInstruction: ${matched.prompt}"
                            textToSend = resolvedText
                            isTransform = true
                        }
                    } else if (triggerToken.equals("?hinglish", ignoreCase = true)) {
                        val rest = if (spaceIdx > 0) input.substring(spaceIdx + 1).trim() else _lastUserMessageBeforeCurrent()
                        if (rest.isNotEmpty()) {
                            systemPrompt = "You are a precise text assistant. ${modeInstruction(MODE_HINGLISH)}"
                            textToSend = rest
                            isTransform = true
                        }
                    }
                }
            }

            val history: List<Pair<String, String>> = if (memoryEnabled && !isTransform) {
                memoryManager.getHistory(12).map { it.input to it.output }
            } else emptyList()

            val override = modelOverride
            val providerType = ProviderType.sanitize(override?.providerType ?: settings.getString(PrefKeys.PROVIDER_TYPE, ProviderType.GEMINI))
            val provider = Providers.forType(providerType)
            val model = provider.sanitizeModel(override?.model ?: settings.getString(provider.modelPrefKey, provider.defaultModel))
            val endpoint = provider.resolveEndpoint(settings.getString(PrefKeys.CUSTOM_ENDPOINT, "") ?: "")
            val temperature = try { settings.getFloat(PrefKeys.TEMPERATURE, 0.7f).toDouble() } catch (_: Exception) { 0.7 }

            if (providerType == ProviderType.CUSTOM && model.isBlank()) {
                ChatStore.add(appContext, "assistant", "Model set nahi hai. Settings tab mein model aur API key set karein (ya chat model picker se chunein).")
                return
            }

            val keys = if (keyManager.keystoreAvailable) {
                try { keyManager.getKeys(providerType) } catch (_: Exception) { emptyList() }
            } else emptyList()

            if (keys.isEmpty()) {
                ChatStore.add(
                    appContext, "assistant",
                    "Is provider ($providerType) ke liye API key nahi mili. API Keys tab mein apni key add karein, ya owner se Admin Panel mein 'Aapki key (sabko)' ON karwayein."
                )
                return
            }

            var lastError = ""
            val tried = mutableSetOf<String>()
            val maxAttempts = keys.size.coerceAtMost(4)

            while (tried.size < maxAttempts) {
                val key = keyManager.getNextKey(tried, providerType) ?: break
                tried.add(key)

                val result = withContext(Dispatchers.IO) {
                    if (provider.transport == Transport.GEMINI_NATIVE) {
                        callGeminiChat(model, key, systemPrompt, textToSend, temperature, history)
                    } else {
                        callOpenAIChat(endpoint, model, key, systemPrompt, textToSend, temperature, history)
                    }
                }

                result.onSuccess { reply ->
                    val cleanReply = reply.trim().ifBlank { "(Empty response from model)" }
                    ChatStore.add(appContext, "assistant", cleanReply)
                    com.musheer360.swiftslate.flexyo.JarvisLive.requestListenIfActive()
                    // Only pure conversational turns feed long-term session memory;
                    // translation / command transforms stay in display history only.
                    if (memoryEnabled && !isTransform) {
                        try { memoryManager.recordTurn(textToSend, cleanReply) } catch (_: Exception) {}
                    }
                    return
                }

                val err = result.exceptionOrNull()
                lastError = err?.message ?: "Unknown error"
                when (val apiErr = (err as? ApiException)?.apiError) {
                    is ApiError.RateLimit -> {
                        keyManager.reportRateLimit(key, (apiErr.retryAfterSeconds ?: 30).toLong())
                        continue
                    }
                    is ApiError.InvalidKey -> {
                        if (keys.size > 1) keyManager.markInvalid(key)
                        lastError = "API key invalid ya model access nahi hai."
                        break
                    }
                    is ApiError.ServerError -> continue
                    else -> break
                }
            }

            val friendly = when {
                lastError.contains("HTTP 401") || lastError.contains("HTTP 403") || lastError.contains("API key not valid", true) ->
                    "API key invalid hai ($lastError). API Keys tab mein sahi key daalein."
                lastError.contains("429") || lastError.contains("quota", true) || lastError.contains("rate", true) ->
                    "Rate limit / quota khatam ($lastError). Thoda wait karein ya dusri API key daalein."
                lastError.contains("Unable to resolve host") || lastError.contains("Failed to connect") ||
                    lastError.contains("timeout", true) ->
                    "Internet connection check karein — server tak connect nahi ho paya."
                else -> "Error: ${lastError.take(220)}"
            }
            ChatStore.add(appContext, "assistant", friendly)
        }
    }

    private fun generateImage(
        context: Context,
        providerType: String,
        endpoint: String,
        model: String,
        keys: List<String>,
        prompt: String
    ): Result<String> {
        val tried = mutableSetOf<String>()
        var last: Exception = Exception("No key")
        val maxAttempts = keys.size.coerceAtMost(3)
        while (tried.size < maxAttempts) {
            val key = KeyManager(context).getNextKey(tried, providerType) ?: break
            tried.add(key)
            try {
                val bytes = when (providerType) {
                    ProviderType.GEMINI -> generateGeminiImage(key, model, prompt)
                    else -> generateOpenAIImage(endpoint, key, model, prompt)
                }
                val dir = java.io.File(context.filesDir, "flexyo_images").apply { mkdirs() }
                val file = java.io.File(dir, "img_${System.currentTimeMillis()}.png")
                file.writeBytes(bytes)
                return Result.success(file.absolutePath)
            } catch (e: Exception) {
                last = e
            }
        }
        return Result.failure(last)
    }

    private fun generateGeminiImage(apiKey: String, model: String, prompt: String): ByteArray {
        val safeModel = model.ifBlank { "gemini-2.0-flash-preview-image-generation" }.replace(Regex("[^a-zA-Z0-9._-]"), "")
        val url = URL("https://generativelanguage.googleapis.com/v1beta/models/$safeModel:generateContent")
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("x-goog-api-key", apiKey)
            doOutput = true
            connectTimeout = 30_000
            readTimeout = 90_000
        }
        try {
            val body = JSONObject().apply {
                put("contents", JSONArray().apply {
                    put(JSONObject().apply {
                        put("parts", JSONArray().apply { put(JSONObject().put("text", prompt)) })
                    })
                })
                put("generationConfig", JSONObject().apply {
                    put("responseModalities", JSONArray().apply { put("TEXT"); put("IMAGE") })
                })
            }
            conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val raw = (if (code in 200..299) conn.inputStream else conn.errorStream)?.bufferedReader()?.readText().orEmpty()
            if (code !in 200..299) {
                val msg = try { JSONObject(raw).optJSONObject("error")?.optString("message") } catch (_: Exception) { null }
                throw Exception(msg?.take(300) ?: "HTTP $code")
            }
            val root = JSONObject(raw)
            val candidates = root.optJSONArray("candidates") ?: throw Exception("No image in response")
            for (i in 0 until candidates.length()) {
                val parts = candidates.optJSONObject(i)?.optJSONObject("content")?.optJSONArray("parts") ?: continue
                for (j in 0 until parts.length()) {
                    val p = parts.optJSONObject(j) ?: continue
                    val inline = p.optJSONObject("inlineData") ?: p.optJSONObject("inline_data")
                    if (inline != null) {
                        val b64 = inline.optString("data")
                        if (b64.isNotBlank()) return android.util.Base64.decode(b64, android.util.Base64.DEFAULT)
                    }
                }
            }
            throw Exception("Model ne image return nahi ki. Image-capable Gemini model choose karo (jaise gemini-2.0-flash-preview-image-generation).")
        } finally {
            conn.disconnect()
        }
    }

    private fun generateOpenAIImage(endpoint: String, apiKey: String, model: String, prompt: String): ByteArray {
        val base = endpoint.trim().ifBlank { "https://api.openai.com/v1" }.trimEnd('/')
        val url = URL("$base/images/generations")
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("Authorization", "Bearer $apiKey")
            doOutput = true
            connectTimeout = 30_000
            readTimeout = 120_000
        }
        try {
            val body = JSONObject().apply {
                put("model", model.ifBlank { "gpt-image-1" })
                put("prompt", prompt)
                put("size", "1024x1024")
            }
            conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val raw = (if (code in 200..299) conn.inputStream else conn.errorStream)?.bufferedReader()?.readText().orEmpty()
            if (code !in 200..299) {
                val msg = try { JSONObject(raw).optJSONObject("error")?.optString("message") } catch (_: Exception) { null }
                throw Exception(msg?.take(300) ?: "HTTP $code")
            }
            val root = JSONObject(raw)
            val data = root.optJSONArray("data") ?: throw Exception("No image data")
            val item = data.optJSONObject(0) ?: throw Exception("No image data")
            val b64 = item.optString("b64_json")
            if (b64.isNotBlank()) return android.util.Base64.decode(b64, android.util.Base64.DEFAULT)
            val urlStr = item.optString("url")
            if (urlStr.isNotBlank()) {
                val c2 = (URL(urlStr).openConnection() as HttpURLConnection).apply { connectTimeout = 20000; readTimeout = 60000 }
                try { return c2.inputStream.readBytes() } finally { c2.disconnect() }
            }
            throw Exception("Image response samajh nahi aaya")
        } finally {
            conn.disconnect()
        }
    }

    private fun tryHandleDeviceCommand(input: String): String? {
        val raw = input.trim()
        val s = raw.lowercase(Locale.ROOT)
            .replace("कृपया", "").replace("please", "")
            .replace("  ", " ").trim()

        // explicit screen-read request as command
        if (s == "screen read karo" || s == "read screen" || s == "screen padho" || s == "is screen ko padho") {
            val ctx = try { com.musheer360.swiftslate.service.AssistantService.captureScreenText() } catch (_: Exception) { "" }
            return if (ctx.isBlank()) "Screen read nahi ho paya. Accessibility ON honi chahiye."
            else "Screen par ye dikh raha hai:\n\n${ctx.take(1800)}"
        }

        val wantsControl = s.startsWith("jarvis ") || s.startsWith("flexyo ") ||
            s.contains("karo") || s.contains("kar do") || s.contains("kholo") || s.contains("open ") ||
            s.contains("click ") || s.contains("tap ") || s.contains("type ") || s.contains("scroll") ||
            s == "back" || s == "home" || s.contains("recents") || s.contains("notification")

        fun ok(done: String, fail: String, f: () -> Boolean): String {
            if (!com.musheer360.swiftslate.flexyo.ScreenController.isReady()) {
                return "Screen control ke liye Flexyo Accessibility ON honi chahiye (Settings > Accessibility > Flexyo)."
            }
            return if (f()) done else fail
        }

        // global actions
        if (s == "back" || s == "go back" || s == "peeche jao" || s == "back karo" || s == "wapas jao" || s == "peeche karo") {
            return ok("Back ho gaya.", "Back nahi ho paya.", { com.musheer360.swiftslate.flexyo.ScreenController.back() })
        }
        if (s == "home" || s == "go home" || s == "home jao" || s == "home karo" || s == "ghar jao") {
            return ok("Home screen khol di.", "Home nahi khul paya.", { com.musheer360.swiftslate.flexyo.ScreenController.home() })
        }
        if (s.contains("recent") || s.contains("recents")) {
            return ok("Recent apps khol diye.", "Recents nahi khule.", { com.musheer360.swiftslate.flexyo.ScreenController.recents() })
        }
        if (s.contains("notification")) {
            return ok("Notifications khol diye.", "Notifications nahi khule.", { com.musheer360.swiftslate.flexyo.ScreenController.notifications() })
        }
        if (s.contains("quick setting") || s.contains("quicksettings")) {
            return ok("Quick settings khol diye.", "Quick settings nahi khule.", { com.musheer360.swiftslate.flexyo.ScreenController.quickSettings() })
        }
        if (s.contains("scroll down") || s == "neeche karo" || s == "neeche scroll karo" || s == "scroll neeche") {
            return ok("Scroll down kar diya.", "Scroll down nahi ho paya.", { com.musheer360.swiftslate.flexyo.ScreenController.scrollDown() })
        }
        if (s.contains("scroll up") || s == "upar karo" || s == "upar scroll karo" || s == "scroll upar") {
            return ok("Scroll up kar diya.", "Scroll up nahi ho paya.", { com.musheer360.swiftslate.flexyo.ScreenController.scrollUp() })
        }

        // tap / click
        val tapPrefixes = listOf("tap ", "click ", "press ", "dabao ", "kholo ", "open ")
        for (p in tapPrefixes) {
            if (s.startsWith(p)) {
                val target = raw.substring(p.length).trim().trim('"', '\'')
                if (target.isNotBlank() && !target.lowercase(Locale.ROOT).startsWith("http")) {
                    // avoid hijacking normal "open ..." questions by requiring control readiness/intent-like short command
                    if (p == "open " && !wantsControl) return null
                    return ok("\"$target\" par tap kar diya.", "\"$target\" nahi mila screen par.", { com.musheer360.swiftslate.flexyo.ScreenController.tapText(target) })
                }
            }
        }

        // type
        val typePrefixes = listOf("type ", "likho ", "type karo ")
        for (p in typePrefixes) {
            if (s.startsWith(p)) {
                val text = raw.substring(p.length).trim()
                if (text.isNotBlank()) {
                    return ok("Text type kar diya.", "Type nahi ho paya (focused input nahi mila).", { com.musheer360.swiftslate.flexyo.ScreenController.typeIntoFocused(text) })
                }
            }
        }

        return null
    }

    private fun _lastUserMessageBeforeCurrent(): String {
        val list = ChatStore.current()
        // Last item is the message just added (the command itself); look before it
        for (i in list.size - 2 downTo 0) {
            if (list[i].role == "user") return list[i].text
        }
        return ""
    }

    private fun callGeminiChat(
        model: String,
        apiKey: String,
        systemPrompt: String,
        text: String,
        temperature: Double,
        history: List<Pair<String, String>>
    ): Result<String> {
        var conn: HttpURLConnection? = null
        return try {
            val safeModel = model.replace(Regex("[^a-zA-Z0-9._-]"), "")
            conn = URL("https://generativelanguage.googleapis.com/v1beta/models/$safeModel:generateContent")
                .openConnection() as HttpURLConnection
            conn.requestMethod = "POST"
            conn.setRequestProperty("Content-Type", "application/json")
            conn.setRequestProperty("x-goog-api-key", apiKey)
            conn.doOutput = true
            conn.connectTimeout = 25_000
            conn.readTimeout = 75_000

            val contents = JSONArray()
            for ((u, a) in history) {
                contents.put(JSONObject().put("role", "user").put("parts", JSONArray().put(JSONObject().put("text", u))))
                contents.put(JSONObject().put("role", "model").put("parts", JSONArray().put(JSONObject().put("text", a))))
            }
            contents.put(JSONObject().put("role", "user").put("parts", JSONArray().put(JSONObject().put("text", text))))

            val genCfg = JSONObject().put("temperature", temperature)
            when {
                safeModel.startsWith("gemini-3.5-flash-lite") ->
                    genCfg.put("thinkingConfig", JSONObject().put("thinkingLevel", "low"))
                safeModel.startsWith("gemini-3.6-flash") ->
                    genCfg.put("thinkingConfig", JSONObject().put("thinkingLevel", "minimal"))
            }

            val body = JSONObject()
                .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", systemPrompt))))
                .put("contents", contents)
                .put("generationConfig", genCfg)

            conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val raw = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
            if (code !in 200..299) {
                val apiMsg = try { JSONObject(raw).optJSONObject("error")?.optString("message") ?: raw.take(200) } catch (_: Exception) { raw.take(200) }
                return Result.failure(Exception("HTTP $code: $apiMsg"))
            }
            val root = JSONObject(raw)
            val candidates = root.optJSONArray("candidates")
            if (candidates == null || candidates.length() == 0) {
                return Result.failure(Exception("Model ne koi response nahi diya (empty candidates)."))
            }
            val content = candidates.getJSONObject(0).optJSONObject("content")
            val parts = content?.optJSONArray("parts")
            val sb = StringBuilder()
            if (parts != null) {
                for (i in 0 until parts.length()) {
                    val p = parts.optJSONObject(i) ?: continue
                    if (p.optBoolean("thought", false)) continue
                    val t = p.optString("text", "")
                    if (t.isNotEmpty()) sb.append(t)
                }
            }
            val out = sb.toString().trim()
            if (out.isEmpty()) Result.failure(Exception("Empty model output")) else Result.success(out)
        } catch (e: SocketTimeoutException) {
            Result.failure(Exception("Request timeout — internet slow hai."))
        } catch (e: UnknownHostException) {
            Result.failure(Exception("Internet connection nahi hai (DNS)."))
        } catch (e: ConnectException) {
            Result.failure(Exception("Server se connect nahi ho paya."))
        } catch (e: Exception) {
            Result.failure(e)
        } finally {
            conn?.disconnect()
        }
    }

    private fun callOpenAIChat(
        endpoint: String,
        model: String,
        apiKey: String,
        systemPrompt: String,
        text: String,
        temperature: Double,
        history: List<Pair<String, String>>
    ): Result<String> {
        val base = endpoint.trimEnd('/')
        val doCall = { includeTemp: Boolean ->
            var conn: HttpURLConnection? = null
            try {
                conn = URL("$base/chat/completions").openConnection() as HttpURLConnection
                conn.requestMethod = "POST"
                conn.setRequestProperty("Content-Type", "application/json")
                if (apiKey.isNotBlank()) conn.setRequestProperty("Authorization", "Bearer $apiKey")
                conn.doOutput = true
                conn.connectTimeout = 25_000
                conn.readTimeout = 75_000

                val msgs = JSONArray().put(JSONObject().put("role", "system").put("content", systemPrompt))
                for ((u, a) in history) {
                    msgs.put(JSONObject().put("role", "user").put("content", u))
                    msgs.put(JSONObject().put("role", "assistant").put("content", a))
                }
                msgs.put(JSONObject().put("role", "user").put("content", text))

                val safeModel = model.replace(Regex("[^a-zA-Z0-9._\\-/: ]"), "")
                val body = JSONObject().put("model", safeModel).put("messages", msgs)
                if (includeTemp) body.put("temperature", temperature)

                conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
                val code = conn.responseCode
                val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                val raw = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
                if (code !in 200..299) {
                    val apiMsg = try { JSONObject(raw).optJSONObject("error")?.optString("message") ?: raw.take(200) } catch (_: Exception) { raw.take(200) }
                    Result.failure(Exception("HTTP $code: $apiMsg"))
                } else {
                    val choices = JSONObject(raw).optJSONArray("choices")
                    val msgObj = choices?.optJSONObject(0)?.optJSONObject("message")
                    val contentVal = msgObj?.opt("content")
                    val out = when (contentVal) {
                        is String -> contentVal
                        is JSONArray -> {
                            val sb = StringBuilder()
                            for (i in 0 until contentVal.length()) {
                                sb.append(contentVal.optJSONObject(i)?.optString("text", "") ?: "")
                            }
                            sb.toString()
                        }
                        else -> ""
                    }.trim()
                    if (out.isEmpty()) Result.failure(Exception("Empty response")) else Result.success(out)
                }
            } catch (e: Exception) {
                Result.failure(Exception(e.message ?: "Network error"))
            } finally {
                conn?.disconnect()
            }
        }

        val r = doCall(true)
        if (r.isFailure) {
            val m = r.exceptionOrNull()?.message.orEmpty().lowercase(Locale.ROOT)
            if ((m.contains("http 400") || m.contains("http 422")) && m.contains("temperature")) {
                return doCall(false)
            }
        }
        return r
    }
}
