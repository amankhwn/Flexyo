package com.musheer360.swiftslate.flexyo

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.media.MediaPlayer
import android.net.Uri
import android.widget.Toast
import android.widget.VideoView
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.musheer360.swiftslate.BuildConfig
import com.musheer360.swiftslate.R
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.Locale

private val FlexyoRed = Color(0xFFEE1212)
private val BgBlack = Color(0xFF070708)
private val CardDark = Color(0xFF13131A)
private val BorderGrey = Color(0xFF2B2B36)
private val MutedText = Color(0xFF9B9BA8)

fun openTelegram(context: Context, raw: String) {
    val cleaned = raw.trim()
    if (cleaned.isEmpty()) return
    val url = when {
        cleaned.startsWith("http://", true) || cleaned.startsWith("https://", true) -> cleaned
        cleaned.startsWith("@") -> "https://t.me/" + cleaned.removePrefix("@")
        cleaned.startsWith("t.me/", true) -> "https://$cleaned"
        else -> "https://t.me/$cleaned"
    }
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    } catch (_: Exception) {
        try {
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("Telegram", url))
            Toast.makeText(context, "Telegram link copy ho gaya: $url", Toast.LENGTH_LONG).show()
        } catch (_: Exception) {}
    }
}

private fun formatMb(bytes: Long): String =
    String.format(Locale.US, "%.1f", bytes / (1024.0 * 1024.0))

@Composable
fun FlexyoAppHost(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val appContext = context.applicationContext
    val remote = remember { RemoteConfigManager(appContext) }
    val scope = rememberCoroutineScope()

    var splashDone by remember { mutableStateOf(false) }
    var cfg by remember { mutableStateOf(remote.loadCachedConfig()) }
    var unlocked by remember { mutableStateOf(remote.isUnlocked()) }
    var dismissedUpdateCode by rememberSaveable { mutableIntStateOf(0) }
    var activeDownload by remember { mutableStateOf(false) }
    var checkingAccess by remember { mutableStateOf(false) }

    val lifecycleOwner = LocalLifecycleOwner.current

    // Splash with logo animation + concurrent config fetch (never blocks on slow network)
    LaunchedEffect(Unit) {
        ChatStore.init(appContext)
        val fetchJob = async {
            withTimeoutOrNull(6500) { remote.fetchConfig(force = true) }
        }
        delay(1650)
        val fetched = fetchJob.await() ?: remote.loadCachedConfig()
        cfg = fetched
        unlocked = remote.isUnlocked()
        splashDone = true
    }

    // Refresh config when app comes back to foreground + light periodic refresh every 45s
    DisposableEffect(lifecycleOwner) {
        val obs = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                unlocked = remote.isUnlocked()
                scope.launch {
                    val fresh = remote.fetchConfig(force = false)
                    cfg = fresh
                    unlocked = remote.isUnlocked()
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
    }

    LaunchedEffect(Unit) {
        while (true) {
            delay(45_000)
            if (lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                val fresh = remote.fetchConfig(force = false)
                cfg = fresh
                unlocked = remote.isUnlocked()
            }
        }
    }

    LaunchedEffect(cfg.updatedAt, cfg.appMode) {
        unlocked = remote.isUnlocked()
    }

    if (!splashDone) {
        FlexyoSplashScreen()
        return
    }

    // Full-screen OTA update download screen (with Instagram video)
    if (activeDownload) {
        UpdateDownloadScreen(
            cfg = cfg,
            onClose = { activeDownload = false },
            onUpdatedConfig = { cfg = it }
        )
        return
    }

    // Maintenance mode blocks all app screens
    if (cfg.isMaintenance) {
        MaintenanceScreen(
            cfg = cfg,
            checking = checkingAccess,
            onCheckAgain = {
                checkingAccess = true
                scope.launch {
                    cfg = remote.fetchConfig(force = true)
                    unlocked = remote.isUnlocked()
                    checkingAccess = false
                }
            },
            onDownloadUpdate = if (cfg.hasUpdate) ({ activeDownload = true }) else null
        )
        return
    }

    // Main app content (chat, commands, keys, settings) over live video wallpaper
    Box(modifier = Modifier.fillMaxSize().background(BgBlack)) {
        FlexyoVideoWallpaper(modifier = Modifier.fillMaxSize())
        content()
        // Small sound toggle for the wallpaper (top-right overlay)
        FlexyoWallpaperSoundToggle(modifier = Modifier.align(Alignment.TopEnd))
    }

    // Paid mode activation dialog (when not unlocked)
    if (cfg.isPaid && !unlocked) {
        PaidActivationDialog(
            cfg = cfg,
            deviceId = remote.getDeviceId(),
            checking = checkingAccess,
            onUnlockAttempt = { code ->
                val ok = remote.unlockWithCode(code)
                if (ok) unlocked = true
                ok
            },
            onRefresh = {
                checkingAccess = true
                scope.launch {
                    cfg = remote.fetchConfig(force = true)
                    unlocked = remote.isUnlocked()
                    checkingAccess = false
                }
            }
        )
        return
    }

    // OTA update prompt
    if (cfg.hasUpdate && dismissedUpdateCode != cfg.latestVersionCode) {
        UpdatePromptDialog(
            cfg = cfg,
            onUpdateNow = { activeDownload = true },
            onLater = {
                if (!cfg.forceUpdate) dismissedUpdateCode = cfg.latestVersionCode
            }
        )
    }
}

@Composable
private fun FlexyoSplashScreen() {
    val infiniteTransition = rememberInfiniteTransition(label = "splash_inf")
    val angle by infiniteTransition.animateFloat(
        initialValue = 0f, targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(1800, easing = LinearEasing)),
        label = "ring_angle"
    )
    val pulse by infiniteTransition.animateFloat(
        initialValue = 0.97f, targetValue = 1.05f,
        animationSpec = infiniteRepeatable(tween(850, easing = LinearEasing), RepeatMode.Reverse),
        label = "logo_pulse"
    )
    var started by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { started = true }
    val scale by animateFloatAsState(
        targetValue = if (started) 1f else 0.45f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessLow),
        label = "logo_scale"
    )
    val alpha by animateFloatAsState(
        targetValue = if (started) 1f else 0f,
        animationSpec = tween(550),
        label = "logo_alpha"
    )

    Box(
        modifier = Modifier.fillMaxSize().background(BgBlack),
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Box(contentAlignment = Alignment.Center, modifier = Modifier.size(176.dp)) {
                // Rotating red light ring behind logo
                Box(
                    modifier = Modifier
                        .size(168.dp)
                        .graphicsLayer { rotationZ = angle }
                        .background(
                            Brush.sweepGradient(
                                listOf(Color.Transparent, FlexyoRed.copy(alpha = 0.85f), Color.Transparent)
                            ),
                            shape = CircleShape
                        )
                )
                Box(
                    modifier = Modifier.size(156.dp).background(BgBlack, CircleShape)
                )
                Image(
                    painter = painterResource(id = R.drawable.flexyo_logo_full),
                    contentDescription = "Flexyo Logo",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(136.dp)
                        .graphicsLayer {
                            scaleX = scale * pulse
                            scaleY = scale * pulse
                            this.alpha = alpha
                        }
                        .clip(RoundedCornerShape(30.dp))
                )
            }
            Spacer(modifier = Modifier.height(18.dp))
            Text(
                "Flexyo", color = Color.White, fontSize = 38.sp, fontWeight = FontWeight.ExtraBold,
                letterSpacing = 1.sp, modifier = Modifier.graphicsLayer { this.alpha = alpha }
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                "AI ASSISTANT  •  HINGLISH",
                color = FlexyoRed, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.5.sp
            )
            Spacer(modifier = Modifier.height(26.dp))
            Text("Starting...", color = MutedText, fontSize = 12.sp)
        }
    }
}

@Composable
private fun PaidActivationDialog(
    cfg: FlexyoConfig,
    deviceId: String,
    checking: Boolean,
    onUnlockAttempt: (String) -> Boolean,
    onRefresh: () -> Unit
) {
    val context = LocalContext.current
    var code by rememberSaveable { mutableStateOf("") }
    var errorText by remember { mutableStateOf("") }

    Dialog(
        onDismissRequest = { (context as? Activity)?.finish() },
        properties = DialogProperties(dismissOnBackPress = true, dismissOnClickOutside = false)
    ) {
        Surface(
            shape = RoundedCornerShape(22.dp),
            color = CardDark,
            border = BorderStroke(1.2.dp, FlexyoRed.copy(alpha = 0.5f)),
            modifier = Modifier.fillMaxWidth().imePadding()
        ) {
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(20.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Image(
                    painter = painterResource(id = R.drawable.flexyo_logo_full),
                    contentDescription = null,
                    modifier = Modifier.size(62.dp).clip(RoundedCornerShape(15.dp))
                )
                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    cfg.dialogTitle, color = Color.White, fontSize = 20.sp,
                    fontWeight = FontWeight.ExtraBold, textAlign = TextAlign.Center
                )
                if (cfg.priceLabel.isNotBlank()) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = FlexyoRed.copy(alpha = 0.14f)
                    ) {
                        Text(
                            cfg.priceLabel, color = Color(0xFFFF5A5A), fontSize = 14.sp,
                            fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 14.dp, vertical = 5.dp)
                        )
                    }
                }
                if (cfg.dialogMessage.isNotBlank()) {
                    Spacer(modifier = Modifier.height(12.dp))
                    Text(
                        cfg.dialogMessage, color = Color(0xFFC9C9D4), fontSize = 13.5.sp,
                        lineHeight = 20.sp, textAlign = TextAlign.Center
                    )
                }

                Spacer(modifier = Modifier.height(14.dp))
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = Color(0xFF0B0B10),
                    border = BorderStroke(1.dp, BorderGrey),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Aapka Device ID (Telegram par bhejein)", color = MutedText, fontSize = 11.sp)
                            Text(
                                deviceId, color = Color.White, fontSize = 18.sp,
                                fontWeight = FontWeight.ExtraBold, letterSpacing = 1.5.sp
                            )
                        }
                        Button(
                            onClick = {
                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                cm.setPrimaryClip(ClipData.newPlainText("Device ID", deviceId))
                                Toast.makeText(context, "Device ID copy ho gaya — Telegram par bhejein", Toast.LENGTH_SHORT).show()
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = FlexyoRed.copy(alpha = 0.2f)),
                            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            shape = RoundedCornerShape(9.dp)
                        ) { Text("Copy", color = Color(0xFFFF8080), fontSize = 12.sp, fontWeight = FontWeight.Bold) }
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))
                OutlinedTextField(
                    value = code,
                    onValueChange = { code = it; errorText = "" },
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text("Activation Code (FX-... ya FXU-...)", color = Color(0xFF6D6D7A), fontSize = 13.sp) },
                    singleLine = false,
                    maxLines = 3,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters),
                    shape = RoundedCornerShape(12.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = Color.White, unfocusedTextColor = Color.White,
                        focusedBorderColor = FlexyoRed, unfocusedBorderColor = BorderGrey,
                        focusedContainerColor = Color(0xFF0B0B10), unfocusedContainerColor = Color(0xFF0B0B10),
                        cursorColor = FlexyoRed
                    )
                )
                if (errorText.isNotEmpty()) {
                    Text(errorText, color = Color(0xFFFF5252), fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
                }

                Spacer(modifier = Modifier.height(12.dp))
                Button(
                    onClick = {
                        val ok = onUnlockAttempt(code)
                        if (ok) {
                            Toast.makeText(context, "Flexyo unlock ho gaya!", Toast.LENGTH_LONG).show()
                        } else {
                            errorText = "Code match nahi hua. Device-Locked code ke liye upar wala Device ID hi bhejein, ya Universal code (FXU-...) use karein. Poora message paste kar sakte hain."
                        }
                    },
                    enabled = code.isNotBlank(),
                    modifier = Modifier.fillMaxWidth().height(48.dp),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = FlexyoRed, disabledContainerColor = Color(0xFF551212))
                ) {
                    Text("Unlock Flexyo", fontWeight = FontWeight.Bold, fontSize = 14.5.sp, color = Color.White)
                }

                if (cfg.showTelegramButton && cfg.telegramUrl.isNotBlank()) {
                    Spacer(modifier = Modifier.height(10.dp))
                    OutlinedButton(
                        onClick = { openTelegram(context, cfg.telegramUrl) },
                        modifier = Modifier.fillMaxWidth().height(46.dp),
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, Color(0xFF2AABEE).copy(alpha = 0.55f)),
                        colors = ButtonDefaults.outlinedButtonColors(containerColor = Color(0xFF2AABEE).copy(alpha = 0.12f))
                    ) {
                        Text("${cfg.telegramLabel}", color = Color(0xFF5BC0FF), fontWeight = FontWeight.Bold, fontSize = 13.5.sp)
                    }
                }

                Spacer(modifier = Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = onRefresh, enabled = !checking) {
                        Text(if (checking) "Checking..." else "Refresh Access", color = MutedText, fontSize = 12.sp)
                    }
                    TextButton(onClick = { (context as? Activity)?.finish() }) {
                        Text("Close App", color = Color(0xFF777784), fontSize = 12.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun MaintenanceScreen(
    cfg: FlexyoConfig,
    checking: Boolean,
    onCheckAgain: () -> Unit,
    onDownloadUpdate: (() -> Unit)?
) {
    val context = LocalContext.current
    Box(
        modifier = Modifier.fillMaxSize().background(BgBlack).verticalScroll(rememberScrollState()),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier.padding(28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Image(
                painter = painterResource(id = R.drawable.flexyo_logo_full),
                contentDescription = "Flexyo",
                modifier = Modifier.size(96.dp).clip(RoundedCornerShape(22.dp))
            )
            Spacer(modifier = Modifier.height(24.dp))
            Text("!", fontSize = 36.sp, fontWeight = FontWeight.ExtraBold, color = FlexyoRed)
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                cfg.maintenanceTitle, color = Color.White, fontSize = 22.sp,
                fontWeight = FontWeight.ExtraBold, textAlign = TextAlign.Center
            )
            Spacer(modifier = Modifier.height(12.dp))
            Text(
                cfg.maintenanceMessage, color = Color(0xFFC0C0CC), fontSize = 14.5.sp,
                lineHeight = 22.sp, textAlign = TextAlign.Center
            )

            if (onDownloadUpdate != null) {
                Spacer(modifier = Modifier.height(20.dp))
                Button(
                    onClick = onDownloadUpdate,
                    modifier = Modifier.fillMaxWidth().height(48.dp),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = FlexyoRed)
                ) { Text("⬆️ Update Available — Download Now", color = Color.White, fontWeight = FontWeight.Bold) }
            }

            if (cfg.showTelegramButton && cfg.telegramUrl.isNotBlank()) {
                Spacer(modifier = Modifier.height(14.dp))
                OutlinedButton(
                    onClick = { openTelegram(context, cfg.telegramUrl) },
                    modifier = Modifier.fillMaxWidth().height(48.dp),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, Color(0xFF2AABEE).copy(alpha = 0.5f))
                ) { Text("${cfg.telegramLabel}", color = Color(0xFF5BC0FF), fontWeight = FontWeight.Bold) }
            }

            Spacer(modifier = Modifier.height(14.dp))
            Button(
                onClick = onCheckAgain,
                enabled = !checking,
                modifier = Modifier.fillMaxWidth().height(46.dp),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF23232E))
            ) { Text(if (checking) "Checking..." else "Check Again", color = Color.White) }
        }
    }
}

@Composable
private fun UpdatePromptDialog(
    cfg: FlexyoConfig,
    onUpdateNow: () -> Unit,
    onLater: () -> Unit
) {
    Dialog(
        onDismissRequest = onLater,
        properties = DialogProperties(dismissOnBackPress = !cfg.forceUpdate, dismissOnClickOutside = !cfg.forceUpdate)
    ) {
        Surface(
            shape = RoundedCornerShape(22.dp),
            color = CardDark,
            border = BorderStroke(1.dp, FlexyoRed.copy(alpha = 0.55f))
        ) {
            Column(modifier = Modifier.padding(20.dp)) {
                Text(
                    "New Update Available",
                    color = Color.White, fontSize = 19.sp, fontWeight = FontWeight.ExtraBold
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    "Version ${cfg.latestVersionName}  (Current: ${BuildConfig.VERSION_NAME})",
                    color = Color(0xFFFF8080), fontSize = 13.sp, fontWeight = FontWeight.Bold
                )
                if (cfg.updateNotes.isNotBlank()) {
                    Spacer(modifier = Modifier.height(12.dp))
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = Color(0xFF0B0B10),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            cfg.updateNotes,
                            color = Color(0xFFD4D4DE), fontSize = 13.5.sp, lineHeight = 20.sp,
                            modifier = Modifier.heightIn(max = 200.dp).verticalScroll(rememberScrollState()).padding(12.dp)
                        )
                    }
                }
                if (cfg.forceUpdate) {
                    Spacer(modifier = Modifier.height(10.dp))
                    Text("Ye update zaroori hai — app use karne ke liye update karein.", color = Color(0xFFFFB74D), fontSize = 12.sp)
                }
                Spacer(modifier = Modifier.height(18.dp))
                Button(
                    onClick = onUpdateNow,
                    modifier = Modifier.fillMaxWidth().height(48.dp),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = FlexyoRed)
                ) { Text("Update Now ⬇️", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp) }
                if (!cfg.forceUpdate) {
                    Spacer(modifier = Modifier.height(6.dp))
                    TextButton(onClick = onLater, modifier = Modifier.fillMaxWidth()) {
                        Text("Later", color = MutedText)
                    }
                }
            }
        }
    }
}

@Composable
private fun UpdateDownloadScreen(
    cfg: FlexyoConfig,
    onClose: () -> Unit,
    onUpdatedConfig: (FlexyoConfig) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var progressPct by remember { mutableIntStateOf(0) }
    var downloadedBytes by remember { mutableLongStateOf(0L) }
    var totalBytes by remember { mutableLongStateOf(0L) }
    var speedBps by remember { mutableLongStateOf(0L) }
    var statusText by remember { mutableStateOf("Preparing download...") }
    var errorMsg by remember { mutableStateOf("") }
    var apkFile by remember { mutableStateOf<File?>(null) }
    var isDownloading by remember { mutableStateOf(true) }
    var soundOn by remember { mutableStateOf(true) }
    var installHint by remember { mutableStateOf("") }
    var mediaPlayer by remember { mutableStateOf<MediaPlayer?>(null) }
    var downloadJob by remember { mutableStateOf<Job?>(null) }

    val remote = remember { RemoteConfigManager(context) }

    fun tryInstall(file: File) {
        if (!OtaInstaller.canInstallPackages(context)) {
            installHint = "Install karne ke liye 'Allow from this source' ON karein, phir wapas aayein — install khud start ho jayega."
            OtaInstaller.openUnknownSourcesSettings(context)
            return
        }
        installHint = ""
        val ok = OtaInstaller.launchInstall(context, file)
        if (ok) {
            statusText = "Install screen open ho gayi — Install dabayein"
        } else {
            errorMsg = "Install open nahi ho paya — 'Install Now' dobara dabayein."
        }
    }

    fun startDownload() {
        downloadJob?.cancel()
        isDownloading = true
        errorMsg = ""
        progressPct = 0
        downloadedBytes = 0L
        statusText = "Downloading Flexyo v${cfg.latestVersionName}..."
        downloadJob = scope.launch {
            try {
                val file = OtaInstaller.downloadApk(context, cfg.apkUrl, cfg.latestVersionCode) { p ->
                    progressPct = p.percent
                    downloadedBytes = p.downloadedBytes
                    totalBytes = p.totalBytes
                    speedBps = p.bytesPerSecond
                }
                apkFile = file
                isDownloading = false
                progressPct = 100
                statusText = "Download complete — update ke liye Install Now dabayein!"
            } catch (e: Exception) {
                isDownloading = false
                errorMsg = "Download ruk gaya: ${e.message ?: "network error"}"
                statusText = "Retry dabakar dobara koshish karein"
            }
        }
    }

    LaunchedEffect(Unit) { startDownload() }

    BackHandler(enabled = !cfg.forceUpdate) {
        downloadJob?.cancel()
        onClose()
    }

    DisposableEffect(Unit) {
        val obs = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> {
                    if (apkFile != null && OtaInstaller.canInstallPackages(context)) {
                        installHint = ""
                    }
                    try { mediaPlayer?.start() } catch (_: Exception) {}
                }
                Lifecycle.Event.ON_PAUSE -> {
                    try { mediaPlayer?.pause() } catch (_: Exception) {}
                }
                else -> {}
            }
        }
        val owner = (context as? androidx.lifecycle.LifecycleOwner)
        owner?.lifecycle?.addObserver(obs)
        onDispose {
            owner?.lifecycle?.removeObserver(obs)
            downloadJob?.cancel()
            try { mediaPlayer?.release() } catch (_: Exception) {}
            mediaPlayer = null
        }
    }

    LaunchedEffect(soundOn) {
        try {
            val v = if (soundOn) 1f else 0f
            mediaPlayer?.setVolume(v, v)
        } catch (_: Exception) {}
    }

    Box(modifier = Modifier.fillMaxSize().background(BgBlack)) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 22.dp, vertical = 36.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text("Flexyo Update", color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.ExtraBold)
            Text(
                if (isDownloading) "v${cfg.latestVersionName} • Downloading package" else "v${cfg.latestVersionName} • Ready to install",
                color = MutedText, fontSize = 13.sp
            )

            Spacer(modifier = Modifier.height(20.dp))

            Box(
                modifier = Modifier
                    .fillMaxWidth(0.78f)
                    .heightIn(max = 310.dp)
                    .aspectRatio(9f / 16f)
                    .clip(RoundedCornerShape(20.dp))
                    .background(Color.Black)
            ) {
                Image(
                    painter = painterResource(id = R.drawable.loading_poster),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
                AndroidView(
                    factory = { ctx ->
                        VideoView(ctx).apply {
                            val uri = Uri.parse("android.resource://${ctx.packageName}/${R.raw.loading_video}")
                            setVideoURI(uri)
                            setOnPreparedListener { mp ->
                                mp.isLooping = true
                                mediaPlayer = mp
                                val v = if (soundOn) 1f else 0f
                                mp.setVolume(v, v)
                                start()
                            }
                        }
                    },
                    modifier = Modifier.fillMaxSize()
                )
                TextButton(
                    onClick = { soundOn = !soundOn },
                    modifier = Modifier.align(Alignment.TopEnd).padding(6.dp),
                    colors = ButtonDefaults.textButtonColors(containerColor = Color(0xAA000000))
                ) {
                    Text(if (soundOn) "Sound ON" else "Sound OFF", fontSize = 11.sp, color = Color.White)
                }
            }

            Spacer(modifier = Modifier.height(24.dp))

            // Custom progress bar (version-proof material3)
            Surface(
                shape = RoundedCornerShape(50),
                color = Color(0xFF1F1F28),
                modifier = Modifier.fillMaxWidth().height(11.dp)
            ) {
                Box(modifier = Modifier.fillMaxSize()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(progressPct.coerceIn(0, 100) / 100f)
                            .height(11.dp)
                            .background(
                                Brush.horizontalGradient(listOf(Color(0xFFFF2424), Color(0xFFB80707)))
                            )
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("$progressPct%", color = FlexyoRed, fontSize = 24.sp, fontWeight = FontWeight.ExtraBold)
                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        if (totalBytes > 0) "${formatMb(downloadedBytes)} / ${formatMb(totalBytes)} MB" else "${formatMb(downloadedBytes)} MB",
                        color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold
                    )
                    if (isDownloading && speedBps > 0) {
                        Text("${formatMb(speedBps)} MB/s", color = MutedText, fontSize = 11.sp)
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))
            Text(statusText, color = Color(0xFFD4D4DE), fontSize = 13.5.sp, textAlign = TextAlign.Center)

            if (installHint.isNotBlank()) {
                Spacer(modifier = Modifier.height(8.dp))
                Text(installHint, color = Color(0xFFFFB74D), fontSize = 12.5.sp, textAlign = TextAlign.Center)
            }

            if (errorMsg.isNotBlank()) {
                Spacer(modifier = Modifier.height(8.dp))
                Text(errorMsg, color = Color(0xFFFF5252), fontSize = 12.5.sp, textAlign = TextAlign.Center)
            }

            Spacer(modifier = Modifier.height(20.dp))

            val downloaded = apkFile
            if (downloaded != null && !isDownloading) {
                Button(
                    onClick = {
                        if (OtaInstaller.canInstallPackages(context)) tryInstall(downloaded)
                        else {
                            OtaInstaller.openUnknownSourcesSettings(context)
                            installHint = "Allow ON karke wapas aayein."
                        }
                    },
                    modifier = Modifier.fillMaxWidth().height(50.dp),
                    shape = RoundedCornerShape(13.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = FlexyoRed)
                ) { Text("Install Now", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 15.sp) }
            }

            if (errorMsg.isNotBlank() && !isDownloading) {
                Button(
                    onClick = { startDownload() },
                    modifier = Modifier.fillMaxWidth().height(48.dp),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = FlexyoRed)
                ) { Text("Retry Download", color = Color.White, fontWeight = FontWeight.Bold) }
            }

            if (!cfg.forceUpdate) {
                Spacer(modifier = Modifier.height(8.dp))
                TextButton(onClick = {
                    downloadJob?.cancel()
                    onClose()
                }) {
                    Text("Later (Close)", color = MutedText)
                }
            } else {
                Spacer(modifier = Modifier.height(8.dp))
                Text("Force update ON hai — Install Now dabakar update poora karein.", color = MutedText, fontSize = 11.sp, textAlign = TextAlign.Center)
            }

        }
    }
}
