package com.musheer360.swiftslate.flexyo

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.musheer360.swiftslate.MainActivity
import com.musheer360.swiftslate.R
import com.musheer360.swiftslate.SwiftSlateApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.min

class FloatingBubbleService : Service() {

    companion object {
        const val PREF_BUBBLE_ENABLED = "flexyo_bubble_enabled"
        private const val CHANNEL_ID = "flexyo_bubble_channel"
        private const val NOTIF_ID = 7711

        @Volatile
        internal var activeInstance: FloatingBubbleService? = null

        fun isEnabled(context: Context): Boolean =
            context.getSharedPreferences("settings", Context.MODE_PRIVATE).getBoolean(PREF_BUBBLE_ENABLED, false)

        fun setEnabled(context: Context, enabled: Boolean) {
            context.getSharedPreferences("settings", Context.MODE_PRIVATE)
                .edit().putBoolean(PREF_BUBBLE_ENABLED, enabled).apply()
            if (enabled) start(context) else stop(context)
        }

        fun start(context: Context) {
            if (!Settings.canDrawOverlays(context)) return
            val intent = Intent(context, FloatingBubbleService::class.java)
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) context.startForegroundService(intent)
                else context.startService(intent)
            } catch (_: Exception) {
                try { context.startService(intent) } catch (_: Exception) {}
            }
        }

        fun stop(context: Context) {
            try { context.stopService(Intent(context, FloatingBubbleService::class.java)) } catch (_: Exception) {}
        }
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var wm: WindowManager
    private var bubbleView: View? = null
    private var chatView: View? = null
    private var messagesContainer: LinearLayout? = null
    private var messagesScroll: ScrollView? = null
    private var inputField: EditText? = null
    private var statusText: TextView? = null
    private var modeChipRow: LinearLayout? = null
    private var isSending = false
    private var currentMode = ChatEngine.MODE_CHAT
    private var lastRenderedCount = -1
    private var collectJob: Job? = null
    private val prefs by lazy { getSharedPreferences("flexyo_remote", Context.MODE_PRIVATE) }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density + 0.5f).toInt()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        startForegroundSafe()
        ChatStore.init(applicationContext)
        if (!Settings.canDrawOverlays(this)) {
            stopSelf()
            return
        }
        showBubble()
        observeChat()
        activeInstance = this
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.getStringExtra("action") == "stop") {
            stopSelf()
            return START_NOT_STICKY
        }
        if (!Settings.canDrawOverlays(this)) {
            stopSelf()
            return START_NOT_STICKY
        }
        startForegroundSafe()
        if (bubbleView == null) showBubble()
        return START_STICKY
    }

    private fun startForegroundSafe() {
        try {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val ch = NotificationChannel(CHANNEL_ID, "Flexyo Floating Chat", NotificationManager.IMPORTANCE_MIN)
                ch.setShowBadge(false)
                nm.createNotificationChannel(ch)
            }
            val pi = PendingIntent.getActivity(
                this, 0, Intent(this, MainActivity::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val notif = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                Notification.Builder(this, CHANNEL_ID)
            } else {
                Notification.Builder(this)
            }
                .setContentTitle("Flexyo Bubble Active")
                .setContentText("Side bubble se chat aur translate karein")
                .setSmallIcon(R.mipmap.ic_launcher)
                .setContentIntent(pi)
                .setOngoing(true)
                .build()
            startForeground(NOTIF_ID, notif)
        } catch (_: Exception) {}
    }

    private fun isAccessAllowed(): Boolean {
        val rm = RemoteConfigManager(this)
        val cfg = rm.loadCachedConfig()
        if (cfg.isMaintenance) return false
        if (cfg.isPaid && !rm.isUnlocked()) return false
        return true
    }

    private fun openMainApp() {
        try {
            val i = Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            startActivity(i)
        } catch (_: Exception) {}
    }

    private fun redGradient(radius: Float = 48f): GradientDrawable =
        GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(0xFFFF2424.toInt(), 0xFFB80707.toInt())).apply {
            cornerRadius = radius
        }

    private fun roundedBg(color: Int, radiusDp: Int, strokeColor: Int? = null, strokeWidthDp: Int = 1): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setColor(color)
            cornerRadius = dp(radiusDp).toFloat()
            if (strokeColor != null) setStroke(dp(strokeWidthDp), strokeColor)
        }

    private fun makeLogoView(sizeDp: Int): ImageView {
        return ImageView(this).apply {
            val s = dp(sizeDp)
            layoutParams = ViewGroup.LayoutParams(s, s)
            setImageResource(R.drawable.flexyo_logo_full)
            scaleType = ImageView.ScaleType.CENTER_CROP
        }
    }

    private fun bubbleSizeDp(): Int = prefs.getInt("bubble_size_dp", 54).coerceIn(40, 96)

    private fun applyBubbleSize(outer: FrameLayout, params: WindowManager.LayoutParams) {
        val size = dp(bubbleSizeDp())
        params.width = size
        params.height = size
        val logo = outer.getChildAt(0) as? ImageView
        val logoSize = (size * 0.78f).toInt()
        logo?.layoutParams = FrameLayout.LayoutParams(logoSize, logoSize, Gravity.CENTER)
        val dot = outer.getChildAt(1)
        val dotSize = (size * 0.20f).toInt().coerceAtLeast(dp(8))
        dot?.layoutParams = FrameLayout.LayoutParams(dotSize, dotSize, Gravity.TOP or Gravity.END).apply {
            topMargin = dp(2); marginEnd = dp(2)
        }
        try { wm.updateViewLayout(outer, params) } catch (_: Exception) {}
    }

    private fun showBubble() {
        if (bubbleView != null) return
        val outer = FrameLayout(this)
        val circle = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(0xFF111116.toInt())
            setStroke(dp(2), 0xFFEE1212.toInt())
        }
        outer.background = circle
        outer.elevation = dp(10).toFloat()
        outer.alpha = 0.94f

        val logo = makeLogoView(42)
        val lp = FrameLayout.LayoutParams(dp(42), dp(42), Gravity.CENTER)
        outer.addView(logo, lp)

        val dot = View(this).apply {
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0xFF22C55E.toInt()) }
        }
        outer.addView(dot, FrameLayout.LayoutParams(dp(11), dp(11), Gravity.TOP or Gravity.END).apply {
            topMargin = dp(3); marginEnd = dp(3)
        })

        val initialSize = dp(bubbleSizeDp())
        val bubbleParams = WindowManager.LayoutParams(
            initialSize, initialSize,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = prefs.getInt("bubble_x", resources.displayMetrics.widthPixels - initialSize - dp(10))
            y = prefs.getInt("bubble_y", (resources.displayMetrics.heightPixels * 0.38f).toInt())
        }

        var downX = 0f; var downY = 0f; var startX = 0; var startY = 0
        var moved = false; var downTime = 0L
        outer.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.rawX; downY = event.rawY
                    startX = bubbleParams.x; startY = bubbleParams.y
                    moved = false; downTime = System.currentTimeMillis()
                    outer.alpha = 1f
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - downX).toInt()
                    val dy = (event.rawY - downY).toInt()
                    if (abs(dx) > dp(6) || abs(dy) > dp(6)) moved = true
                    if (moved) {
                        bubbleParams.x = startX + dx
                        bubbleParams.y = startY + dy
                        try { wm.updateViewLayout(outer, bubbleParams) } catch (_: Exception) {}
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    outer.alpha = 0.94f
                    if (!moved && System.currentTimeMillis() - downTime < 450) {
                        toggleChatWindow()
                    } else {
                        val size = bubbleParams.width.coerceAtLeast(dp(40))
                        val maxX = (resources.displayMetrics.widthPixels - size).coerceAtLeast(0)
                        val maxY = (resources.displayMetrics.heightPixels - size).coerceAtLeast(0)
                        bubbleParams.x = bubbleParams.x.coerceIn(0, maxX)
                        bubbleParams.y = bubbleParams.y.coerceIn(0, maxY)
                        try { wm.updateViewLayout(outer, bubbleParams) } catch (_: Exception) {}
                        prefs.edit().putInt("bubble_x", bubbleParams.x).putInt("bubble_y", bubbleParams.y).apply()
                    }
                    true
                }
                else -> false
            }
        }
        outer.setOnLongClickListener {
            val options = arrayOf("Chhota", "Normal", "Bada", "Band karo")
            val current = bubbleSizeDp()
            android.app.AlertDialog.Builder(this)
                .setTitle("Bubble size / action")
                .setItems(options) { _, which ->
                    when (which) {
                        0 -> { prefs.edit().putInt("bubble_size_dp", 44).apply(); applyBubbleSize(outer, bubbleParams) }
                        1 -> { prefs.edit().putInt("bubble_size_dp", 58).apply(); applyBubbleSize(outer, bubbleParams) }
                        2 -> { prefs.edit().putInt("bubble_size_dp", 76).apply(); applyBubbleSize(outer, bubbleParams) }
                        3 -> {
                            Toast.makeText(this, "Bubble band ho gaya", Toast.LENGTH_SHORT).show()
                            setEnabled(applicationContext, false)
                        }
                    }
                }
                .setNegativeButton("Cancel", null)
                .create().apply {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        window?.setType(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY)
                    } else {
                        @Suppress("DEPRECATION")
                        window?.setType(WindowManager.LayoutParams.TYPE_PHONE)
                    }
                    show()
                }
            true
        }

        try {
            wm.addView(outer, bubbleParams)
            bubbleView = outer
            applyBubbleSize(outer, bubbleParams)
        } catch (_: Exception) {
            stopSelf()
        }
    }

    private fun toggleChatWindow() {
        if (chatView != null) {
            hideChatWindow()
            return
        }
        if (!isAccessAllowed()) {
            Toast.makeText(this, "Flexyo unlock karein", Toast.LENGTH_SHORT).show()
            openMainApp()
            return
        }
        showChatWindow()
    }

    private fun textView(text: String, sp: Float, color: Int, bold: Boolean = false): TextView =
        TextView(this).apply {
            this.text = text
            textSize = sp
            setTextColor(color)
            if (bold) setTypeface(null, Typeface.BOLD)
        }

    private fun showChatWindow() {
        if (chatView != null) return
        val screenW = resources.displayMetrics.widthPixels
        val screenH = resources.displayMetrics.heightPixels
        val panelW = min(screenW - dp(24), dp(400))

        val panelSizeMode = prefs.getInt("chat_size_mode", 1).coerceIn(0, 2)
        val panelWNow = when (panelSizeMode) { 0 -> min(screenW - dp(24), dp(330)); 2 -> min(screenW - dp(12), dp(440)); else -> panelW }
        val panelHNow = when (panelSizeMode) { 0 -> min(screenH - dp(240), dp(420)); 2 -> min(screenH - dp(110), dp(660)); else -> min(screenH - dp(180), dp(560)) }
        val savedX = prefs.getInt("chat_x", ((screenW - panelWNow) / 2).coerceAtLeast(dp(8)))
        val savedY = prefs.getInt("chat_y", dp(72))
        val chatParams = WindowManager.LayoutParams(
            panelWNow, panelHNow,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = savedX.coerceIn(0, (screenW - dp(80)).coerceAtLeast(0))
            y = savedY.coerceIn(0, (screenH - dp(120)).coerceAtLeast(0))
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedBg(0xFF101015.toInt(), 22, 0xFFEE1212.toInt(), 1)
            elevation = dp(18).toFloat()
        }

        // Header bar
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(10), dp(8), dp(8))
            background = roundedBg(0xFF17171E.toInt(), 22)
        }
        val hLogo = makeLogoView(30)
        header.addView(hLogo, LinearLayout.LayoutParams(dp(30), dp(30)))
        val titleCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8), 0, 0, 0)
        }
        titleCol.addView(textView("Flexyo Chat", 15f, Color.WHITE, true))
        val st = textView("Drag to move", 10.5f, 0xFF9B9BA8.toInt())
        statusText = st
        titleCol.addView(st)
        header.addView(titleCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        fun headerBtn(label: String, onClick: () -> Unit) {
            val b = textView(label, 11f, Color.WHITE, true).apply {
                gravity = Gravity.CENTER
                setPadding(dp(8), dp(6), dp(8), dp(6))
                background = roundedBg(0xFF262631.toInt(), 10)
                setOnClickListener { onClick() }
            }
            header.addView(b, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(32)).apply { marginStart = dp(6) })
        }
        headerBtn("Size") {
            val cur = prefs.getInt("chat_size_mode", 1).coerceIn(0, 2)
            val next = (cur + 1) % 3
            prefs.edit().putInt("chat_size_mode", next).apply()
            val sw = resources.displayMetrics.widthPixels
            val sh = resources.displayMetrics.heightPixels
            chatParams.width = when (next) { 0 -> min(sw - dp(24), dp(330)); 2 -> min(sw - dp(12), dp(440)); else -> min(sw - dp(24), dp(400)) }
            chatParams.height = when (next) { 0 -> min(sh - dp(240), dp(420)); 2 -> min(sh - dp(110), dp(660)); else -> min(sh - dp(180), dp(560)) }
            try { wm.updateViewLayout(root, chatParams) } catch (_: Exception) {}
        }
        headerBtn("App") { hideChatWindow(); openMainApp() }
        headerBtn("Close") { hideChatWindow() }
        root.addView(header, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        // Quick mode chips
        val chipScroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
        val chipRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(10), dp(6), dp(10), dp(2))
        }
        modeChipRow = chipRow
        chipScroll.addView(chipRow)
        root.addView(chipScroll)
        renderModeChips()

        // Messages list
        val scroll = ScrollView(this).apply {
            setPadding(dp(10), dp(4), dp(10), dp(4))
            isFillViewport = false
        }
        val mContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(mContainer)
        messagesContainer = mContainer
        messagesScroll = scroll
        root.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        // Input row
        val inputRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.BOTTOM
            setPadding(dp(10), dp(6), dp(10), dp(10))
        }
        val et = EditText(this).apply {
            hint = "Message likho..."
            setHintTextColor(0xFF6D6D7A.toInt())
            setTextColor(Color.WHITE)
            textSize = 14f
            minLines = 1
            maxLines = 6
            isSingleLine = false
            isVerticalScrollBarEnabled = true
            setHorizontallyScrolling(false)
            background = roundedBg(0xFF1B1B23.toInt(), 14, 0xFF343440.toInt())
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }
        inputField = et
        inputRow.addView(et, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        val sendBtn = textView("Send", 13f, Color.WHITE, true).apply {
            gravity = Gravity.CENTER
            background = redGradient(dp(14).toFloat())
            setOnClickListener { sendFromInput() }
        }
        inputRow.addView(sendBtn, LinearLayout.LayoutParams(dp(52), dp(46)).apply { marginStart = dp(8) })
        root.addView(inputRow)

        // Tap outside window minimizes back to bubble
        root.setOnTouchListener { _, ev ->
            if (ev.action == MotionEvent.ACTION_OUTSIDE) {
                hideChatWindow()
                return@setOnTouchListener true
            }
            false
        }

        // Drag chat panel by header/title
        var dragDownX = 0f; var dragDownY = 0f; var dragStartX = 0; var dragStartY = 0; var draggingPanel = false
        val dragListener = View.OnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    dragDownX = event.rawX; dragDownY = event.rawY
                    dragStartX = chatParams.x; dragStartY = chatParams.y
                    draggingPanel = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - dragDownX).toInt()
                    val dy = (event.rawY - dragDownY).toInt()
                    if (abs(dx) > dp(6) || abs(dy) > dp(6)) draggingPanel = true
                    if (draggingPanel) {
                        chatParams.x = dragStartX + dx
                        chatParams.y = dragStartY + dy
                        try { wm.updateViewLayout(root, chatParams) } catch (_: Exception) {}
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (draggingPanel) {
                        prefs.edit().putInt("chat_x", chatParams.x).putInt("chat_y", chatParams.y).apply()
                    }
                    draggingPanel = false
                    true
                }
                else -> false
            }
        }
        titleCol.setOnTouchListener(dragListener)
        hLogo.setOnTouchListener(dragListener)

        try {
            wm.addView(root, chatParams)
            chatView = root
            lastRenderedCount = -1
            renderMessages(force = true)
        } catch (_: Exception) {
            chatView = null
            Toast.makeText(this, "Chat window open nahi ho payi", Toast.LENGTH_SHORT).show()
        }
    }

    private fun renderModeChips() {
        val row = modeChipRow ?: return
        row.removeAllViews()
        val items = listOf(
            ChatEngine.MODE_CHAT to "Chat",
            ChatEngine.MODE_HINGLISH to "Hinglish",
            ChatEngine.MODE_TO_EN to "To English",
            ChatEngine.MODE_TO_HI to "To Hindi"
        )
        for ((mode, label) in items) {
            val selected = currentMode == mode
            val tv = textView(label, 12f, if (selected) Color.WHITE else 0xFFD0D0DC.toInt(), selected).apply {
                setPadding(dp(12), dp(7), dp(12), dp(7))
                background = if (selected) redGradient(dp(20).toFloat())
                else roundedBg(0xFF1E1E28.toInt(), 20, 0xFF343440.toInt())
                setOnClickListener {
                    if (currentMode == mode && mode != ChatEngine.MODE_CHAT) {
                        currentMode = ChatEngine.MODE_CHAT
                    } else {
                        currentMode = mode
                    }
                    renderModeChips()
                    // Quick translate convenience: if user already typed text, transform immediately
                    val txt = inputField?.text?.toString()?.trim().orEmpty()
                    if (txt.isNotEmpty() && currentMode != ChatEngine.MODE_CHAT) {
                        sendFromInput()
                    }
                }
            }
            row.addView(tv, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = dp(6)
            })
        }
        val resetChip = textView("Reset", 12f, 0xFFFFB0B0.toInt(), false).apply {
            setPadding(dp(12), dp(7), dp(12), dp(7))
            background = roundedBg(0xFF2A1518.toInt(), 20)
            setOnClickListener { sendText("?reset", ChatEngine.MODE_CHAT) }
        }
        row.addView(resetChip)
    }

    private fun sendFromInput() {
        val et = inputField ?: return
        val txt = et.text.toString().trim()
        if (txt.isEmpty() || isSending) return
        et.setText("")
        hideKeyboard(et)
        sendText(txt, currentMode)
    }

    private fun sendText(txt: String, mode: String) {
        if (isSending && txt != "?reset") return
        val keyManager = (applicationContext as SwiftSlateApp).keyManager
        isSending = true
        renderMessages(force = true)
        serviceScope.launch {
            try {
                ChatEngine.sendUserMessage(applicationContext, keyManager, txt, mode)
            } catch (e: Exception) {
                ChatStore.add(applicationContext, "assistant", "Error: ${e.message ?: "failed"}")
            } finally {
                isSending = false
                renderMessages(force = true)
            }
        }
    }

    private fun observeChat() {
        collectJob = serviceScope.launch {
            ChatStore.messages.collect {
                renderMessages()
            }
        }
    }

    private fun renderMessages(force: Boolean = false) {
        val container = messagesContainer ?: return
        val list = ChatStore.current()
        if (!force && list.size == lastRenderedCount && !isSending) return
        lastRenderedCount = list.size

        statusText?.text = if (isSending) "Soch raha hai..." else "Ready • ${MemoryManagerCount()} saved"

        container.removeAllViews()
        if (list.isEmpty()) {
            val empty = textView(
                "Namaste, main Flexyo hoon.\nYahan chat karein. Bubble drag karo, long-press se size badlo.",
                12.5f, 0xFF9B9BA8.toInt()
            ).apply {
                setPadding(dp(12), dp(14), dp(12), dp(14))
                background = roundedBg(0xFF17171F.toInt(), 14)
            }
            container.addView(empty, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(8)
            })
        }

        // Render last 40 messages to keep overlay light on RAM
        val visible = list.takeLast(40)
        for (m in visible) {
            val isUser = m.role == "user"
            val tv = TextView(this).apply {
                text = m.text
                textSize = 13.5f
                setTextColor(Color.WHITE)
                setLineSpacing(0f, 1.12f)
                setPadding(dp(12), dp(9), dp(12), dp(9))
                background = if (isUser) redGradient(dp(15).toFloat())
                else roundedBg(0xFF1E1E28.toInt(), 15, 0xFF2E2E3C.toInt())
                setTextIsSelectable(true)
                setOnLongClickListener {
                    val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("Flexyo", m.text))
                    Toast.makeText(this@FloatingBubbleService, "Copied", Toast.LENGTH_SHORT).show()
                    true
                }
            }
            val lp = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                gravity = if (isUser) Gravity.END else Gravity.START
                topMargin = dp(3); bottomMargin = dp(3)
                marginStart = if (isUser) dp(38) else 0
                marginEnd = if (isUser) 0 else dp(38)
            }
            tv.maxWidth = min(resources.displayMetrics.widthPixels - dp(110), dp(300))
            container.addView(tv, lp)
        }

        if (isSending) {
            val typing = textView("Typing...", 12f, 0xFFFFB0B0.toInt(), false).apply {
                setPadding(dp(12), dp(8), dp(12), dp(8))
                background = roundedBg(0xFF1E1E28.toInt(), 14)
            }
            container.addView(typing, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(4)
            })
        }

        messagesScroll?.post {
            messagesScroll?.fullScroll(View.FOCUS_DOWN)
        }
    }

    private fun MemoryManagerCount(): Int {
        return try { com.musheer360.swiftslate.manager.MemoryManager(applicationContext).count() } catch (_: Exception) { 0 }
    }

    private fun hideKeyboard(v: View) {
        try {
            val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
            imm.hideSoftInputFromWindow(v.windowToken, 0)
        } catch (_: Exception) {}
    }

    private fun hideChatWindow() {
        chatView?.let {
            try { hideKeyboard(it); wm.removeView(it) } catch (_: Exception) {}
        }
        chatView = null
        messagesContainer = null
        messagesScroll = null
        inputField = null
        modeChipRow = null
    }

    override fun onDestroy() {
        hideChatWindow()
        bubbleView?.let { try { wm.removeView(it) } catch (_: Exception) {} }
        bubbleView = null
        collectJob?.cancel()
        serviceScope.cancel()
        if (activeInstance === this) activeInstance = null
        super.onDestroy()
    }
}
