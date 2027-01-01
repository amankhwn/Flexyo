package com.musheer360.swiftslate.flexyo

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.musheer360.swiftslate.SwiftSlateApp
import com.musheer360.swiftslate.manager.MemoryManager
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

/**
 * Debug-only, non-exported self-test runner. Invoked explicitly by root `am broadcast`
 * during verification; never packaged in release APKs. Writes results to filesDir/selftest_result.json.
 */
class FlexyoSelfTestReceiver : BroadcastReceiver() {

    private fun sha256Hex(f: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        f.inputStream().use { ins ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = ins.read(buf)
                if (n == -1) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != "com.flexyo.app.SELFTEST") return
        val appContext = context.applicationContext
        val expectedDevCode = intent.getStringExtra("expectedDevCode") ?: ""
        val expectedUniCode = intent.getStringExtra("expectedUniCode") ?: ""
        val testXored = intent.getStringExtra("xorSampleB64") ?: ""
        val expectedPlain = intent.getStringExtra("xorExpectedPlain") ?: ""
        val otaTestUrl = intent.getStringExtra("otaTestUrl") ?: ""

        val pending = goAsync()
        Thread {
            if (intent.getBooleanExtra("fetchOnly", false)) {
                val fetchFile = File(appContext.filesDir, "fetch_test_result.json")
                try { fetchFile.delete() } catch (_: Exception) {}
                val result = JSONObject()
                val t0 = System.currentTimeMillis()
                try {
                    val rm = RemoteConfigManager(appContext)
                    val cfg = runBlocking { rm.fetchConfig(force = true) }
                    result.put("appMode", cfg.appMode)
                    result.put("updatedAt", cfg.updatedAt)
                    result.put("priceLabel", cfg.priceLabel)
                    result.put("latestVersionCode", cfg.latestVersionCode)
                    result.put("sourceUrl", rm.lastSourceUrl())
                    result.put("elapsedMs", System.currentTimeMillis() - t0)
                    result.put("ok", true)
                } catch (e: Exception) {
                    result.put("ok", false)
                    result.put("error", e.message ?: e.toString())
                }
                try { fetchFile.writeText(result.toString(2)) } catch (_: Exception) {}
                pending.finish()
                return@Thread
            }
            if (intent.getBooleanExtra("bubbleOnly", false)) {
                val f = File(appContext.filesDir, "bubble_test_result.json")
                try { f.delete() } catch (_: Exception) {}
                val res = JSONObject()
                val t = JSONObject()
                res.put("tests", t)
                val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())
                fun onMain(block: () -> Unit) {
                    val latch = java.util.concurrent.CountDownLatch(1)
                    var err: Throwable? = null
                    mainHandler.post {
                        try { block() } catch (e: Throwable) { err = e } finally { latch.countDown() }
                    }
                    latch.await(5, java.util.concurrent.TimeUnit.SECONDS)
                    err?.let { throw it }
                }
                val prefsSettings = appContext.getSharedPreferences("settings", Context.MODE_PRIVATE)
                val wasEnabled = prefsSettings.getBoolean("flexyo_bubble_enabled", false)
                val posPrefs = appContext.getSharedPreferences("flexyo_remote", Context.MODE_PRIVATE)
                val hadBx = posPrefs.contains("bubble_x")
                val origBx = posPrefs.getInt("bubble_x", 0)
                val hadBy = posPrefs.contains("bubble_y")
                val origBy = posPrefs.getInt("bubble_y", 0)
                try {
                    // Service is started externally via shell `am` first (bypasses bg FGS limits)
                    onMain {
                        prefsSettings.edit().putBoolean("flexyo_bubble_enabled", true).apply()
                    }
                    val deadline = System.currentTimeMillis() + 4000
                    while (System.currentTimeMillis() < deadline) {
                        if (FloatingBubbleService.activeInstance != null) break
                        Thread.sleep(100)
                    }
                    val svc = FloatingBubbleService.activeInstance
                    t.put("serviceCreated", svc != null)
                    if (svc == null) throw IllegalStateException("FloatingBubbleService instance not created")
                    val cls = FloatingBubbleService::class.java
                    val bf = cls.getDeclaredField("bubbleView").apply { isAccessible = true }
                    val cf = cls.getDeclaredField("chatView").apply { isAccessible = true }
                    val mcF = cls.getDeclaredField("messagesContainer").apply { isAccessible = true }

                    var origLpX = 0
                    var origLpY = 0
                    var bubbleRef: android.view.View? = null

                    onMain {
                        val bv = bf.get(svc) as? android.view.View
                        bubbleRef = bv
                        t.put("bubbleAdded", bv != null)
                        t.put("bubbleAttachedToWindow", bv?.isAttachedToWindow == true)
                        val lp = bv?.layoutParams as? android.view.WindowManager.LayoutParams
                        t.put("bubbleIsOverlayType", lp?.type == android.view.WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY)
                        t.put("bubbleNotFocusable", lp != null && (lp.flags and android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE) != 0)
                        if (lp != null) { origLpX = lp.x; origLpY = lp.y }
                        res.put("bubbleSizePx", "${lp?.width}x${lp?.height}")
                    }

                    // 1. Real tap on bubble (DOWN + UP at same spot) opens mini chat window
                    onMain {
                        val bv = bf.get(svc) as android.view.View
                        val now = android.os.SystemClock.uptimeMillis()
                        val down = android.view.MotionEvent.obtain(now, now, android.view.MotionEvent.ACTION_DOWN, 60f, 60f, 0)
                        val up = android.view.MotionEvent.obtain(now, now + 80, android.view.MotionEvent.ACTION_UP, 60f, 60f, 0)
                        bv.dispatchTouchEvent(down)
                        bv.dispatchTouchEvent(up)
                        down.recycle(); up.recycle()
                    }
                    onMain {
                        val cv = cf.get(svc) as? android.view.View
                        val mc = mcF.get(svc) as? android.widget.LinearLayout
                        val list = ChatStore.current()
                        val expectedChildren = if (list.isEmpty()) 1 else kotlin.math.min(list.size, 40)
                        t.put("tapBubbleOpensMiniChat", cv != null && cv.isAttachedToWindow)
                        t.put("miniChatSharedStoreRendered", mc != null && mc.childCount == expectedChildren)
                        res.put("sharedStoreCountAtOpen", list.size)
                        res.put("miniChatRenderedChildren", mc?.childCount ?: -1)
                    }

                    // 2. Outside touch (ACTION_OUTSIDE) minimizes mini chat back to bubble
                    onMain {
                        val cv = cf.get(svc) as android.view.View
                        val now = android.os.SystemClock.uptimeMillis()
                        val outEv = android.view.MotionEvent.obtain(now, now, android.view.MotionEvent.ACTION_OUTSIDE, 8f, 1400f, 0)
                        cv.dispatchTouchEvent(outEv)
                        outEv.recycle()
                    }
                    onMain {
                        val cv = cf.get(svc)
                        val bv = bf.get(svc) as? android.view.View
                        t.put("outsideTouchMinimizesChat", cv == null)
                        t.put("bubbleStillVisibleAfterMinimize", bv != null && bv.isAttachedToWindow)
                    }

                    // 3. Reopen via bubble tap, then test header minimize ("—") button
                    onMain {
                        val bv = bf.get(svc) as android.view.View
                        val now = android.os.SystemClock.uptimeMillis()
                        bv.dispatchTouchEvent(android.view.MotionEvent.obtain(now, now, android.view.MotionEvent.ACTION_DOWN, 60f, 60f, 0))
                        bv.dispatchTouchEvent(android.view.MotionEvent.obtain(now, now + 60, android.view.MotionEvent.ACTION_UP, 60f, 60f, 0))
                    }
                    var reopened = false
                    onMain { reopened = cf.get(svc) != null }
                    t.put("secondTapReopensChat", reopened)
                    onMain {
                        val cv = cf.get(svc) as? android.view.ViewGroup
                        // root children: [header(LinearLayout), chipScroll, scroll, inputRow]; header buttons have text ⤢ and —
                        val header = cv?.getChildAt(0) as? android.view.ViewGroup
                        var minusBtn: android.view.View? = null
                        if (header != null) {
                            for (i in 0 until header.childCount) {
                                val ch = header.getChildAt(i)
                                if (ch is android.widget.TextView && ch.text.toString() == "—") minusBtn = ch
                            }
                        }
                        val clicked = minusBtn?.performClick() ?: false
                        t.put("headerMinimizeButtonWorks", clicked && cf.get(svc) == null)
                    }

                    // 4. Drag bubble to left side -> should snap to left edge (dp(8) = 16px)
                    onMain {
                        val bv = bf.get(svc) as android.view.View
                        val now = android.os.SystemClock.uptimeMillis()
                        bv.dispatchTouchEvent(android.view.MotionEvent.obtain(now, now, android.view.MotionEvent.ACTION_DOWN, 640f, 620f, 0))
                        bv.dispatchTouchEvent(android.view.MotionEvent.obtain(now, now + 40, android.view.MotionEvent.ACTION_MOVE, 540f, 640f, 0))
                        bv.dispatchTouchEvent(android.view.MotionEvent.obtain(now, now + 80, android.view.MotionEvent.ACTION_MOVE, 140f, 700f, 0))
                        bv.dispatchTouchEvent(android.view.MotionEvent.obtain(now, now + 120, android.view.MotionEvent.ACTION_UP, 140f, 700f, 0))
                    }
                    Thread.sleep(450)
                    onMain {
                        val bv = bf.get(svc) as android.view.View
                        val lp = bv.layoutParams as android.view.WindowManager.LayoutParams
                        res.put("snappedX", lp.x)
                        t.put("dragSnapsToNearestEdge", lp.x <= 24)
                        // Restore original position
                        lp.x = origLpX
                        lp.y = origLpY
                        (appContext.getSystemService(Context.WINDOW_SERVICE) as android.view.WindowManager).updateViewLayout(bv, lp)
                    }

                    // 5. Long-press on bubble disables bubble (product requirement)
                    onMain {
                        val bv = bf.get(svc) as android.view.View
                        bv.performLongClick()
                    }
                    Thread.sleep(500)
                    onMain {
                        t.put("longPressDisablesBubble", bf.get(svc) == null && !FloatingBubbleService.isEnabled(appContext))
                    }
                } catch (e: Exception) {
                    res.put("fatalError", e.stackTraceToString())
                } finally {
                    // Always clean up bubble window and restore exact pre-test enabled state & position prefs
                    try {
                        onMain {
                            try { FloatingBubbleService.setEnabled(appContext, false) } catch (_: Exception) {}
                            val e2 = posPrefs.edit()
                            if (hadBx) e2.putInt("bubble_x", origBx) else e2.remove("bubble_x")
                            if (hadBy) e2.putInt("bubble_y", origBy) else e2.remove("bubble_y")
                            e2.apply()
                            prefsSettings.edit().putBoolean("flexyo_bubble_enabled", wasEnabled).apply()
                        }
                        Thread.sleep(500)
                        res.put("cleanedUp", FloatingBubbleService.activeInstance == null || !FloatingBubbleService.activeInstance!!.let {
                            try { val f2 = it.javaClass.getDeclaredField("bubbleView").apply { isAccessible = true }; f2.get(it) != null } catch (_: Exception) { false }
                        })
                    } catch (_: Exception) {}
                    t.put("cleanupRestoresState", res.optBoolean("cleanedUp", false) && prefsSettings.getBoolean("flexyo_bubble_enabled", false) == wasEnabled)
                    res.put("allPassed", t.length() > 0 && t.keys().asSequence().all { t.optBoolean(it) })
                    try { f.writeText(res.toString(2)) } catch (_: Exception) {}
                }
                pending.finish()
                return@Thread
            }
            val out = JSONObject()
            val tests = JSONObject()
            out.put("tests", tests)
            try {
                val rm = RemoteConfigManager(appContext)
                val km = (appContext as SwiftSlateApp).keyManager

                // 1. Crypto device code exact match with JS/Node vector
                val devVec = "8F3K2M9Q"
                val computedDev = RemoteConfigManager.computeDeviceCodeFor(FlexyoSecrets.MASTER_SECRET_HEX, devVec)
                tests.put("devCodeExact", computedDev == expectedDevCode)
                out.put("computedDevSample", computedDev)
                out.put("expectedDevSample", expectedDevCode)

                // Real device code check
                val realDevId = rm.getDeviceId()
                out.put("deviceId", realDevId)

                // 2. Universal code (with lowercasing + spaces through verifyCodeAgainst)
                val uniLowerSpaced = expectedUniCode.lowercase().toCharArray().joinToString(" ")
                tests.put("uniCodeValid", RemoteConfigManager.verifyCodeAgainst(FlexyoSecrets.MASTER_SECRET_HEX, realDevId, expectedUniCode))
                tests.put("uniCodeLowerSpaced", RemoteConfigManager.verifyCodeAgainst(FlexyoSecrets.MASTER_SECRET_HEX, realDevId, uniLowerSpaced))
                val badUni = if (expectedUniCode.last() == 'A') expectedUniCode.dropLast(1) + "B" else expectedUniCode.dropLast(1) + "A"
                tests.put("uniCodeTamperRejected", !RemoteConfigManager.verifyCodeAgainst(FlexyoSecrets.MASTER_SECRET_HEX, realDevId, badUni))

                // 3. XOR deobfuscation exact match with JS xorObfuscate
                val decoded = RemoteConfigManager.xorDeobfuscate(testXored, FlexyoSecrets.XOR_KEY_HEX)
                tests.put("xorExact", decoded == expectedPlain)

                // 4. Owner key injection + dedup + restore user keys/provider/model
                val prevProv = appContext.getSharedPreferences("settings", Context.MODE_PRIVATE)
                    .getString("provider_type", "gemini") ?: "gemini"
                val prevGeminiCount = km.getKeys("gemini").size
                val ownerKeyFake = "sk-test-owner-1234567890abcd"
                val ownerEnc = testXored // ignore; compute below via helper
                val fakeEncB64 = run {
                    // Build XOR with same 16-byte key
                    val kh = FlexyoSecrets.XOR_KEY_HEX
                    val k = ByteArray(kh.length / 2) { kh.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
                    val pb = ownerKeyFake.toByteArray(Charsets.UTF_8)
                    val ob = ByteArray(pb.size) { i -> (pb[i].toInt() xor k[i % k.size].toInt()).toByte() }
                    android.util.Base64.encodeToString(ob, android.util.Base64.DEFAULT)
                }
                val ownerCfg = FlexyoConfig(aiKeyMode = "owner", aiProvider = "openai", aiModel = "gpt-4o-mini", aiKeyEnc = fakeEncB64)
                rm.applySharedKey(ownerCfg)
                val openAiKeys1 = km.getKeys("openai")
                val injectedOnce = openAiKeys1.contains(ownerKeyFake) && openAiKeys1.count { it == ownerKeyFake } == 1
                val provSwitched = appContext.getSharedPreferences("settings", Context.MODE_PRIVATE).getString("provider_type", "") == "openai"

                // re-apply twice -> must NOT duplicate
                rm.applySharedKey(ownerCfg)
                rm.applySharedKey(ownerCfg)
                val openAiKeys2 = km.getKeys("openai")
                tests.put("ownerKeyInjected", injectedOnce)
                tests.put("ownerKeyProviderSwitched", provSwitched)
                tests.put("ownerKeyNoDuplicate", openAiKeys2.count { it == ownerKeyFake } == 1)

                // Switch back to user
                rm.applySharedKey(FlexyoConfig(aiKeyMode = "user"))
                val afterUserKeysOpenAi = km.getKeys("openai")
                val afterUserKeysGemini = km.getKeys("gemini")
                val provRestored = appContext.getSharedPreferences("settings", Context.MODE_PRIVATE).getString("provider_type", "") ?: ""
                tests.put("ownerKeyRemovedOnUserMode", !afterUserKeysOpenAi.contains(ownerKeyFake))
                tests.put("userGeminiKeyPreserved", afterUserKeysGemini.size == prevGeminiCount && prevGeminiCount > 0)
                tests.put("userProviderRestored", provRestored == prevProv)
                out.put("restoredProvider", provRestored)
                out.put("geminiKeyCount", afterUserKeysGemini.size)

                // 5. Real ChatEngine test with user's own Gemini key
                ChatStore.init(appContext)
                val mmBefore = MemoryManager(appContext).count()
                val t0 = System.currentTimeMillis()
                runBlocking {
                    ChatEngine.sendUserMessage(appContext, km, "Reply with exactly one word: PONG", ChatEngine.MODE_CHAT)
                }
                val dt = System.currentTimeMillis() - t0
                val lastAssistant = ChatStore.current().lastOrNull { it.role == "assistant" }?.text ?: ""
                out.put("chatLatencyMs", dt)
                out.put("chatReply", lastAssistant.take(500))
                tests.put("chatRealReplyOk", lastAssistant.isNotBlank() && !lastAssistant.startsWith("⚠️"))

                val mmAfterChat = MemoryManager(appContext).count()
                tests.put("chatMemoryRecorded", mmAfterChat == mmBefore + 1)

                // ?hinglish command transform test
                runBlocking {
                    ChatEngine.sendUserMessage(appContext, km, "?hinglish Mera naam Rahul hai", ChatEngine.MODE_CHAT)
                }
                val lastTransform = ChatStore.current().lastOrNull { it.role == "assistant" }?.text ?: ""
                out.put("hinglishReply", lastTransform.take(500))
                tests.put("hinglishTransformOk", lastTransform.isNotBlank() && !lastTransform.startsWith("⚠️"))
                val mmAfterTransform = MemoryManager(appContext).count()
                tests.put("transformDoesNotPolluteMemory", mmAfterTransform == mmAfterChat)

                // Persistence across fresh manager instances (disk-backed)
                val freshHist = MemoryManager(appContext).getHistory(20)
                tests.put("memoryPersistedOnDisk", freshHist.isNotEmpty())

                // Clean test chat & memory back to pre-test state for user
                ChatStore.clear(appContext)

                // 6. OTA download byte-exact test
                if (otaTestUrl.isNotBlank()) {
                    var lastPct = -1
                    val file = runBlocking {
                        OtaInstaller.downloadApk(appContext, otaTestUrl, 3) { p -> lastPct = p.percent }
                    }
                    out.put("otaDownloadedBytes", file.length())
                    out.put("otaLastPct", lastPct)
                    val archiveInfo = appContext.packageManager.getPackageArchiveInfo(file.absolutePath, 0)
                    out.put("otaParsedPkg", archiveInfo?.packageName ?: "")
                    tests.put("otaDownloadOk", file.exists() && file.length() > 1_000_000L)
                    tests.put("otaValidApkPackage", archiveInfo?.packageName == "com.flexyo.app")
                    out.put("otaSha256", sha256Hex(file))
                }

                out.put("allPassed", tests.keys().asSequence().all { tests.optBoolean(it) })
            } catch (e: Exception) {
                out.put("fatalError", e.stackTraceToString())
            } finally {
                try {
                    File(appContext.filesDir, "selftest_result.json").writeText(out.toString(2))
                } catch (_: Exception) {}
                pending.finish()
            }
        }.start()
    }
}
