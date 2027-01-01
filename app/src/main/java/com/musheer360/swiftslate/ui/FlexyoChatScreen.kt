package com.musheer360.swiftslate.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.compose.foundation.background
import androidx.compose.foundation.Image
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.FilledIconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.musheer360.swiftslate.SwiftSlateApp
import com.musheer360.swiftslate.flexyo.ChatEngine
import com.musheer360.swiftslate.flexyo.ChatStore
import com.musheer360.swiftslate.flexyo.FloatingBubbleService
import com.musheer360.swiftslate.model.PrefKeys
import com.musheer360.swiftslate.model.ProviderType
import com.musheer360.swiftslate.provider.Providers
import kotlinx.coroutines.launch

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun FlexyoChatScreen() {
    val context = LocalContext.current
    val appContext = context.applicationContext
    val keyManager = remember { (appContext as SwiftSlateApp).keyManager }
    remember { ChatStore.init(appContext); true }
    val messages by ChatStore.messages.collectAsState()
    val listState = rememberLazyListState()
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()

    var input by rememberSaveable { mutableStateOf("") }
    var currentMode by rememberSaveable { mutableStateOf(ChatEngine.MODE_CHAT) }
    var isSending by remember { mutableStateOf(false) }
    var showClearConfirm by remember { mutableStateOf(false) }

    var bubbleEnabled by remember { mutableStateOf(FloatingBubbleService.isEnabled(appContext)) }
    var overlayGranted by remember { mutableStateOf(Settings.canDrawOverlays(context)) }
    var pendingBubbleOn by remember { mutableStateOf(false) }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val obs = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                overlayGranted = Settings.canDrawOverlays(context)
                bubbleEnabled = FloatingBubbleService.isEnabled(appContext)
                if (pendingBubbleOn && overlayGranted) {
                    pendingBubbleOn = false
                    FloatingBubbleService.setEnabled(appContext, true)
                    bubbleEnabled = true
                    Toast.makeText(context, "Flexyo Bubble on ho gaya.", Toast.LENGTH_LONG).show()
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
    }

    LaunchedEffect(messages.size, isSending) {
        if (messages.isNotEmpty()) listState.animateScrollToItem(messages.size - 1)
    }

    fun startBubbleFlow() {
        if (!Settings.canDrawOverlays(context)) {
            pendingBubbleOn = true
            Toast.makeText(context, "'Display over other apps' mein Flexyo allow karein", Toast.LENGTH_LONG).show()
            try {
                context.startActivity(
                    Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}"))
                )
            } catch (_: Exception) {
                Toast.makeText(context, "Settings mein manually overlay permission on karein", Toast.LENGTH_LONG).show()
            }
        } else {
            FloatingBubbleService.setEnabled(appContext, true)
            bubbleEnabled = true
        }
    }

    // Model picker (per-chat). null = use Settings default.
    var modelOverride by remember { mutableStateOf<ChatEngine.ModelOverride?>(null) }
    var showModelPicker by remember { mutableStateOf(false) }
    val settingsPrefs = remember { appContext.getSharedPreferences("settings", Context.MODE_PRIVATE) }
    val activeProvider = ProviderType.sanitize(settingsPrefs.getString(PrefKeys.PROVIDER_TYPE, ProviderType.GEMINI))
    val activeProviderCfg = com.musheer360.swiftslate.provider.Providers.forType(activeProvider)
    val activeModel = modelOverride?.model ?: activeProviderCfg.sanitizeModel(settingsPrefs.getString(activeProviderCfg.modelPrefKey, activeProviderCfg.defaultModel))
    var isListening by remember { mutableStateOf(false) }
    var jarvisVoice by remember { mutableStateOf(settingsPrefs.getBoolean("jarvis_voice_reply", true)) }
    var liveJarvis by remember { mutableStateOf(false) }
    val sendNowRef = remember { mutableStateOf<(String, String) -> Unit>({ _, _ -> }) }
    val liveStateRef = remember { mutableStateOf(false) }
    val listeningRef = remember { mutableStateOf(false) }
    val sendingRef = remember { mutableStateOf(false) }
    val speechInput = remember {
        com.musheer360.swiftslate.flexyo.JarvisSpeechInput(
            context = appContext,
            onPartial = { input = it },
            onFinal = { t ->
                isListening = false
                listeningRef.value = false
                val heard = t.trim()
                if (heard.isNotEmpty()) {
                    input = heard
                    sendNowRef.value(heard, ChatEngine.MODE_CHAT)
                }
            },
            onError = { e ->
                isListening = false
                listeningRef.value = false
                val msg = when (e) {
                    "NO_MATCH", "TIMEOUT" -> "Aawaz clear nahi aayi."
                    "CLIENT" -> null
                    else -> e
                }
                if (msg != null) Toast.makeText(appContext, msg, Toast.LENGTH_SHORT).show()
            }
        )
    }
    val micPermissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            isListening = true
            listeningRef.value = true
            speechInput.start()
        } else {
            Toast.makeText(appContext, "Mic permission chahiye voice ke liye", Toast.LENGTH_SHORT).show()
        }
    }
    liveStateRef.value = liveJarvis
    listeningRef.value = isListening
    sendingRef.value = isSending

    DisposableEffect(Unit) {
        onDispose {
            try { speechInput.stop() } catch (_: Exception) {}
        }
    }

    fun sendNow(text: String, mode: String = currentMode) {
        val clean = text.trim()
        val isScreen = mode == ChatEngine.MODE_SCREEN
        if ((clean.isEmpty() && !isScreen) || isSending) return
        isSending = true
        sendingRef.value = true
        input = ""
        val screenCtx = if (isScreen) {
            try { com.musheer360.swiftslate.service.AssistantService.captureScreenText() } catch (_: Exception) { "" }
        } else null
        val messageToSend = when {
            clean.isNotEmpty() -> clean
            isScreen -> "Is screen ka summary do"
            else -> ""
        }
        scope.launch {
            try {
                ChatEngine.sendUserMessage(appContext, keyManager, messageToSend, mode, modelOverride, screenCtx)
            } finally {
                isSending = false
                sendingRef.value = false
            }
        }
    }
    sendNowRef.value = { t, m -> sendNow(t, m) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0x14070708))
            .padding(horizontal = 12.dp, vertical = 8.dp)
            .imePadding()
    ) {
        // Header
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("Flexyo Chat", fontSize = 22.sp, fontWeight = FontWeight.ExtraBold, color = MaterialTheme.colorScheme.onBackground)
                Text("Shared memory • ?hinglish & ?commands", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            androidx.compose.material3.IconButton(onClick = { showClearConfirm = true }) {
                Icon(
                    imageVector = Icons.Default.Delete,
                    contentDescription = "Clear memory",
                    tint = Color(0xFFFF6B6B),
                    modifier = Modifier.size(20.dp)
                )
            }
        }

        // Floating Bubble control card
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = Color(0xA613131A),
            border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFF2B2B38)),
            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier.size(9.dp).background(
                        if (bubbleEnabled && overlayGranted) Color(0xFF22C55E) else Color(0xFF666670),
                        CircleShape
                    )
                )
                Spacer(modifier = Modifier.width(8.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        if (bubbleEnabled) "Floating Bubble: ON" else "Side Floating Bubble",
                        fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Color.White
                    )
                    Text(
                        if (bubbleEnabled) "Har app ke upar bubble dikhega — tap karke chat" else "Dusre apps ke upar chhota chat bubble chahiye?",
                        fontSize = 11.sp, color = Color(0xFF9B9BA8)
                    )
                }
                Button(
                    onClick = {
                        if (bubbleEnabled) {
                            FloatingBubbleService.setEnabled(appContext, false)
                            bubbleEnabled = false
                        } else startBubbleFlow()
                    },
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (bubbleEnabled) Color(0xFF262632) else Color(0xFFEE1212)
                    ),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    Text(if (bubbleEnabled) "Turn OFF" else "Turn ON", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
            }
        }

        // Model picker row
        Row(
            modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Model:", fontSize = 11.sp, color = Color(0xFF9B9BA8))
            Spacer(Modifier.width(6.dp))
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = Color(0xA61B1B24),
                border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFF2D2D38)),
                onClick = { showModelPicker = true }
            ) {
                Text(
                    (modelOverride?.model ?: activeModel).ifBlank { "select model" } + "  ▾",
                    fontSize = 11.sp, color = Color.White,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                    maxLines = 1
                )
            }
            if (modelOverride != null) {
                Spacer(Modifier.width(6.dp))
                TextButton(onClick = { modelOverride = null }) {
                    Text("Reset", fontSize = 11.sp, color = Color(0xFFFF8080))
                }
            }
            Spacer(Modifier.weight(1f))
            Text(
                if (isListening) "Listening" else "Ready",
                fontSize = 11.sp,
                color = if (isListening) Color(0xFF4ADE80) else Color(0xFF8E8E9A)
            )
        }

        // Quick actions
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(bottom = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            val actions = listOf(
                "Screen summary" to { sendNow("Is screen ka summary do", ChatEngine.MODE_SCREEN) },
                "Read screen" to { sendNow("screen read karo", ChatEngine.MODE_CHAT) },
                "Make image" to { currentMode = ChatEngine.MODE_IMAGE; if (input.isBlank()) input = "/image " },
                "Fix text" to { if (input.isNotBlank()) sendNow("?fix $input", ChatEngine.MODE_CHAT) else { input = "?fix "; currentMode = ChatEngine.MODE_CHAT } },
                "Scroll down" to { sendNow("scroll down", ChatEngine.MODE_CHAT) },
                "Back" to { sendNow("back", ChatEngine.MODE_CHAT) },
                "Home" to { sendNow("home", ChatEngine.MODE_CHAT) }
            )
            for ((label, action) in actions) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = Color(0xCC1A1A22),
                    border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFF343442)),
                    onClick = { if (!isSending) action() }
                ) {
                    Text(label, fontSize = 11.sp, color = Color(0xFFE6E6EE), modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp))
                }
            }
        }

        // Mode chips
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            val modes = listOf(
                ChatEngine.MODE_CHAT to "Chat",
                ChatEngine.MODE_SCREEN to "Screen read",
                ChatEngine.MODE_IMAGE to "Image",
                ChatEngine.MODE_HINGLISH to "Hinglish",
                ChatEngine.MODE_TO_EN to "To English",
                ChatEngine.MODE_TO_HI to "To Hindi"
            )
            for ((m, label) in modes) {
                val sel = currentMode == m
                Surface(
                    shape = RoundedCornerShape(50),
                    color = if (sel) Color(0xFFEE1212) else Color(0xA61B1B24),
                    border = if (sel) null else androidx.compose.foundation.BorderStroke(1.dp, Color(0xFF2D2D38)),
                    onClick = { currentMode = if (sel && m != ChatEngine.MODE_CHAT) ChatEngine.MODE_CHAT else m }
                ) {
                    Text(
                        label, fontSize = 12.sp,
                        fontWeight = if (sel) FontWeight.Bold else FontWeight.Normal,
                        color = if (sel) Color.White else Color(0xFFD0D0DC),
                        modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp)
                    )
                }
            }
        }

        // Messages list
        LazyColumn(
            state = listState,
            modifier = Modifier.weight(1f).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(7.dp),
            contentPadding = PaddingValues(vertical = 6.dp)
        ) {
            if (messages.isEmpty()) {
                item {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = Color(0xA613131A),
                        border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFF2B2B38)),
                        modifier = Modifier.fillMaxWidth().padding(top = 6.dp)
                    ) {
                        Column(modifier = Modifier.padding(16.dp)) {
                            Text("Namaste, main Flexyo hoon.", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                "Aap mujhse baat kar sakte hain, screen read/control karwa sakte hain, image bana sakte hain, ya text translate/fix karwa sakte hain.\n\nTips: /screen, /image <prompt>, /undo, /help. Message ko long-press karke copy bhi kar sakte hain.",
                                color = Color(0xFFA5A5B4), fontSize = 12.5.sp, lineHeight = 18.sp
                            )
                        }
                    }
                }
            }
            items(messages) { m ->
                val isUser = m.role == "user"
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start) {
                    Surface(
                        shape = RoundedCornerShape(
                            topStart = 16.dp, topEnd = 16.dp,
                            bottomStart = if (isUser) 16.dp else 4.dp,
                            bottomEnd = if (isUser) 4.dp else 16.dp
                        ),
                        color = if (isUser) Color(0xD9EE1212) else Color(0xB31B1B24),
                        modifier = Modifier.widthIn(max = 320.dp).combinedClickable(
                            onClick = {},
                            onLongClick = {
                                val txt = m.text.trim()
                                if (txt.isNotEmpty()) {
                                    clipboard.setText(AnnotatedString(txt))
                                    Toast.makeText(appContext, "Message copy ho gaya", Toast.LENGTH_SHORT).show()
                                }
                            }
                        )
                    ) {
                        Column(modifier = Modifier.padding(horizontal = 11.dp, vertical = 9.dp)) {
                            val imgPath = m.imagePath
                            if (!imgPath.isNullOrBlank()) {
                                val bmp = remember(imgPath) {
                                    try { android.graphics.BitmapFactory.decodeFile(imgPath) } catch (_: Exception) { null }
                                }
                                if (bmp != null) {
                                    androidx.compose.foundation.Image(
                                        bitmap = bmp.asImageBitmap(),
                                        contentDescription = "generated image",
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .heightIn(min = 160.dp, max = 280.dp)
                                            .clip(RoundedCornerShape(10.dp))
                                    )
                                    Spacer(Modifier.height(6.dp))
                                } else {
                                    Text("Image unavailable", color = Color(0xFFFFC0C0), fontSize = 12.sp)
                                }
                            }
                            if (m.text.isNotBlank()) {
                                SelectionContainer {
                                    Text(
                                        m.text, color = Color.White, fontSize = 14.sp, lineHeight = 20.sp
                                    )
                                }
                            }
                            Text(if (isUser) "You" else "Flexyo", fontSize = 10.sp, color = Color(0x88FFFFFF), modifier = Modifier.padding(top = 4.dp))
                        }
                    }
                }
            }
            if (isSending) {
                item {
                    val pulse = rememberInfiniteTransition(label = "thinking")
                    val a1 by pulse.animateFloat(0.25f, 1f, infiniteRepeatable(tween(650, easing = LinearEasing), RepeatMode.Reverse), label = "a1")
                    val a2 by pulse.animateFloat(1f, 0.25f, infiniteRepeatable(tween(650, easing = LinearEasing), RepeatMode.Reverse), label = "a2")
                    Row(modifier = Modifier.padding(start = 8.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(6.dp).alpha(a1).background(Color(0xFFEE1212), CircleShape))
                        Spacer(Modifier.width(5.dp))
                        Box(Modifier.size(6.dp).alpha(a2).background(Color(0xFFEE1212), CircleShape))
                        Spacer(Modifier.width(8.dp))
                        Text("Flexyo soch raha hai...", color = Color(0xFFB8B8C6), fontSize = 12.sp)
                    }
                }
            }
        }

        // Input row
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
            verticalAlignment = Alignment.Bottom
        ) {
            OutlinedTextField(
                value = input,
                onValueChange = { input = it },
                modifier = Modifier.weight(1f),
                placeholder = { Text(if (isListening) "Listening..." else "Message likhein...", fontSize = 13.sp, color = Color(0xFF6D6D7A)) },
                maxLines = 4,
                shape = RoundedCornerShape(16.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = Color.White,
                    unfocusedTextColor = Color.White,
                    focusedContainerColor = Color(0xA613131A),
                    unfocusedContainerColor = Color(0xA613131A),
                    focusedBorderColor = Color(0xFFEE1212),
                    unfocusedBorderColor = Color(0xFF2D2D38),
                    cursorColor = Color(0xFFEE1212)
                )
            )
            Spacer(modifier = Modifier.width(6.dp))
            Surface(
                onClick = {
                    if (isListening) {
                        speechInput.stop(); isListening = false; listeningRef.value = false
                    } else {
                        val granted = ContextCompat.checkSelfPermission(appContext, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                        if (granted) { isListening = true; listeningRef.value = true; speechInput.start() } else { micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO) }
                    }
                },
                color = if (isListening) Color(0xFF2ECC71) else Color(0xFF23232C),
                shape = RoundedCornerShape(15.dp),
                border = androidx.compose.foundation.BorderStroke(1.dp, if (isListening) Color(0xFF4ADE80) else Color(0xFF343442))
            ) {
                Box(modifier = Modifier.size(50.dp), contentAlignment = Alignment.Center) {
                    Text(if (isListening) "Stop" else "Mic", fontSize = 12.sp, color = Color.White, fontWeight = FontWeight.SemiBold)
                }
            }
            Spacer(modifier = Modifier.width(6.dp))
            Button(
                onClick = { sendNow(input) },
                enabled = !isSending && (input.isNotBlank() || currentMode == ChatEngine.MODE_SCREEN),
                shape = RoundedCornerShape(15.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color(0xFFEE1212),
                    disabledContainerColor = Color(0xFF4A1414)
                ),
                modifier = Modifier.height(50.dp).width(54.dp),
                contentPadding = PaddingValues(0.dp)
            ) {
                if (isSending) CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = Color.White)
                else Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Send", tint = Color.White)
            }
        }
    }

    if (showClearConfirm) {
        AlertDialog(
            onDismissRequest = { showClearConfirm = false },
            containerColor = Color(0xFF16161D),
            title = { Text("Chat & Memory Clear?", color = Color.White) },
            text = { Text("Chat history aur AI session memory dono saaf ho jayengi (?reset).", color = Color(0xFFB5B5C0)) },
            confirmButton = {
                TextButton(onClick = {
                    ChatStore.clear(appContext)
                    showClearConfirm = false
                }) { Text("Clear", color = Color(0xFFFF5252)) }
            },
            dismissButton = {
                TextButton(onClick = { showClearConfirm = false }) { Text("Cancel", color = Color(0xFFB5B5C0)) }
            }
        )
    }

    if (showModelPicker) {
        val providers = listOf(ProviderType.GEMINI, ProviderType.OPENAI, ProviderType.GROQ, ProviderType.CUSTOM)
        var pickedProvider by remember { mutableStateOf(modelOverride?.providerType ?: activeProvider) }
        var modelText by remember { mutableStateOf(modelOverride?.model ?: activeModel) }
        var apiKeyInput by remember { mutableStateOf("") }
        var keyStatus by remember { mutableStateOf("") }
        val keyCount = remember(pickedProvider, keyStatus) { keyManager.getKeys(pickedProvider).size }
        AlertDialog(
            onDismissRequest = { showModelPicker = false },
            containerColor = Color(0xFF16161D),
            title = { Text("Model / API setup", color = Color.White) },
            text = {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    Text("Provider:", color = Color(0xFFB5B5C0), fontSize = 12.sp)
                    Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        for (p in providers) {
                            val sel = pickedProvider == p
                            Surface(
                                shape = RoundedCornerShape(50),
                                color = if (sel) Color(0xFFEE1212) else Color(0xA61B1B24),
                                onClick = {
                                    pickedProvider = p
                                    val cfg = Providers.forType(p)
                                    modelText = cfg.sanitizeModel(settingsPrefs.getString(cfg.modelPrefKey, cfg.defaultModel))
                                    keyStatus = ""
                                    apiKeyInput = ""
                                }
                            ) {
                                Text(p, fontSize = 11.sp, color = Color.White, modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp))
                            }
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    OutlinedTextField(
                        value = modelText,
                        onValueChange = { modelText = it },
                        label = { Text("Model name/id", color = Color(0xFF9B9BA8)) },
                        singleLine = true,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedTextColor = Color.White, unfocusedTextColor = Color.White,
                            focusedBorderColor = Color(0xFFEE1212), unfocusedBorderColor = Color(0xFF2D2D38),
                            cursorColor = Color(0xFFEE1212)
                        )
                    )
                    Spacer(Modifier.height(10.dp))
                    Text("API key ($pickedProvider) — saved: $keyCount", color = Color(0xFFB5B5C0), fontSize = 12.sp)
                    Spacer(Modifier.height(4.dp))
                    OutlinedTextField(
                        value = apiKeyInput,
                        onValueChange = { apiKeyInput = it },
                        label = { Text("Paste API key", color = Color(0xFF9B9BA8)) },
                        singleLine = true,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedTextColor = Color.White, unfocusedTextColor = Color.White,
                            focusedBorderColor = Color(0xFFEE1212), unfocusedBorderColor = Color(0xFF2D2D38),
                            cursorColor = Color(0xFFEE1212)
                        )
                    )
                    Spacer(Modifier.height(6.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Button(
                            onClick = {
                                val k = apiKeyInput.trim()
                                if (k.isEmpty()) {
                                    keyStatus = "Key khali hai"
                                } else {
                                    val ok = keyManager.addKey(k, pickedProvider)
                                    keyStatus = if (ok) "Key save ho gayi" else "Key save nahi hui"
                                    if (ok) apiKeyInput = ""
                                }
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2A2A34), contentColor = Color.White),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                        ) { Text("Save API key", fontSize = 12.sp) }
                        if (keyStatus.isNotEmpty()) {
                            Spacer(Modifier.width(8.dp))
                            Text(keyStatus, color = Color(0xFFB5B5C0), fontSize = 11.sp)
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Text("Jo model choose karoge, wahi generate/reply karega. API key isi provider ke liye safe local storage me save hogi. (Zyada keys ke liye Settings > API Keys bhi use kar sakte ho.)", color = Color(0xFF8A8A96), fontSize = 11.sp)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val m = modelText.trim()
                    if (m.isNotEmpty()) modelOverride = ChatEngine.ModelOverride(pickedProvider, m)
                    showModelPicker = false
                }) { Text("Use model", color = Color(0xFFEE1212)) }
            },
            dismissButton = {
                TextButton(onClick = { showModelPicker = false }) { Text("Cancel", color = Color(0xFFB5B5C0)) }
            }
        )
    }
}