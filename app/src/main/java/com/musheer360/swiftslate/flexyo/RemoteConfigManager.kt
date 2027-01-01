package com.musheer360.swiftslate.flexyo

import android.content.Context
import android.os.Build
import android.provider.Settings
import android.util.Base64
import com.musheer360.swiftslate.BuildConfig
import com.musheer360.swiftslate.SwiftSlateApp
import com.musheer360.swiftslate.model.PrefKeys
import com.musheer360.swiftslate.model.ProviderType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

data class FlexyoConfig(
    val schemaVersion: Int = 1,
    val updatedAt: String = "",
    val appMode: String = "free", // "free" | "paid" | "maintenance"
    val priceLabel: String = "",
    val dialogTitle: String = "Flexyo Premium",
    val dialogMessage: String = "Is app ko unlock karne ke liye payment karna zaroori hai. Payment ke liye Telegram par personally contact karein.",
    val telegramUrl: String = "",
    val telegramLabel: String = "Telegram par contact karein",
    val showTelegramButton: Boolean = true,
    val maintenanceTitle: String = "Maintenance Chal Raha Hai",
    val maintenanceMessage: String = "Flexyo abhi update ho raha hai. Thoda wait karein — hum jald hi wapas aa rahe hain.",
    val latestVersionCode: Int = 1,
    val latestVersionName: String = "1.0",
    val apkUrl: String = "",
    val updateNotes: String = "",
    val forceUpdate: Boolean = false,
    val aiKeyMode: String = "user", // "user" | "owner"
    val aiProvider: String = "gemini",
    val aiModel: String = "gemini-3.5-flash-lite",
    val aiKeyEnc: String = ""
) {
    val isMaintenance: Boolean get() = appMode == "maintenance"
    val isPaid: Boolean get() = appMode == "paid"
    val hasUpdate: Boolean get() = latestVersionCode > BuildConfig.VERSION_CODE && apkUrl.isNotBlank()

    companion object {
        fun fromJson(json: JSONObject): FlexyoConfig = FlexyoConfig(
            schemaVersion = json.optInt("schemaVersion", 1),
            updatedAt = json.optString("updatedAt", ""),
            appMode = when (json.optString("appMode", "free")) {
                "paid", "maintenance" -> json.optString("appMode")
                else -> "free"
            },
            priceLabel = json.optString("priceLabel", ""),
            dialogTitle = json.optString("dialogTitle", "Flexyo Premium").ifBlank { "Flexyo Premium" },
            dialogMessage = json.optString("dialogMessage", ""),
            telegramUrl = json.optString("telegramUrl", ""),
            telegramLabel = json.optString("telegramLabel", "Telegram par contact karein").ifBlank { "Telegram par contact karein" },
            showTelegramButton = json.optBoolean("showTelegramButton", true),
            maintenanceTitle = json.optString("maintenanceTitle", "Maintenance Chal Raha Hai").ifBlank { "Maintenance Chal Raha Hai" },
            maintenanceMessage = json.optString("maintenanceMessage", ""),
            latestVersionCode = json.optInt("latestVersionCode", 1),
            latestVersionName = json.optString("latestVersionName", "1.0"),
            apkUrl = json.optString("apkUrl", ""),
            updateNotes = json.optString("updateNotes", ""),
            forceUpdate = json.optBoolean("forceUpdate", false),
            aiKeyMode = if (json.optString("aiKeyMode", "user") == "owner") "owner" else "user",
            aiProvider = if (json.optString("aiProvider", "gemini") == "openai") "openai" else "gemini",
            aiModel = json.optString("aiModel", "gemini-3.5-flash-lite"),
            aiKeyEnc = json.optString("aiKeyEnc", "")
        )
    }
}

class RemoteConfigManager(private val context: Context) {
    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val settingsPrefs = appContext.getSharedPreferences("settings", Context.MODE_PRIVATE)

    companion object {
        const val PREFS_NAME = "flexyo_remote"
        private const val KEY_CACHED_JSON = "cached_config_json"
        private const val KEY_LAST_FETCH_AT = "last_fetch_at"
        private const val KEY_UNLOCKED = "activation_unlocked"
        private const val KEY_DEVICE_ID = "device_id"
        const val KEY_CONFIG_URL = "config_url"
        private const val KEY_LAST_SOURCE_URL = "last_source_url"
        private const val KEY_INJECTED_KEY = "injected_owner_key"
        private const val KEY_INJECTED_PROVIDER = "injected_owner_provider"
        private const val KEY_INJECTED_MODEL = "injected_owner_model"
        private const val KEY_USER_PREV_PROVIDER = "user_prev_provider"
        private const val KEY_USER_PREV_MODEL = "user_prev_model"
        private const val B32_ALPHA = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"

        fun normalizeCode(input: String): String =
            input.uppercase().filter { (it in 'A'..'Z') || (it in '0'..'9') }

        fun normalizeDeviceId(input: String): String =
            input.uppercase().filter { (it in 'A'..'Z') || (it in '0'..'9') }

        private fun hexToBytes(hex: String): ByteArray {
            val out = ByteArray(hex.length / 2)
            for (i in out.indices) {
                out[i] = hex.substring(i * 2, i * 2 + 2).toInt(16).toByte()
            }
            return out
        }

        private fun b32Encode(bytes: ByteArray): String {
            val sb = StringBuilder()
            var buf = 0
            var bits = 0
            for (b in bytes) {
                buf = ((buf shl 8) or (b.toInt() and 0xff)) and 0xffff
                bits += 8
                while (bits >= 5) {
                    bits -= 5
                    sb.append(B32_ALPHA[(buf ushr bits) and 31])
                }
            }
            if (bits > 0) {
                sb.append(B32_ALPHA[(buf shl (5 - bits)) and 31])
            }
            return sb.toString()
        }

        private fun hmacSha256(keyBytes: ByteArray, msg: String): ByteArray {
            val mac = Mac.getInstance("HmacSHA256")
            mac.init(SecretKeySpec(keyBytes, "HmacSHA256"))
            return mac.doFinal(msg.toByteArray(Charsets.UTF_8))
        }

        private fun normalizeDeviceIdForCode(deviceId: String): String {
            val norm = normalizeDeviceId(deviceId)
            return if (norm.startsWith("FX") && norm.length == 10) norm.substring(2) else norm
        }

        fun computeDeviceCodeFor(secretHex: String, deviceId: String): String {
            val norm = normalizeDeviceIdForCode(deviceId)
            val mac = hmacSha256(hexToBytes(secretHex), "flexyo-dev-v1|$norm")
            val part = b32Encode(mac.copyOfRange(0, 5))
            return "FX-${part.substring(0, 4)}-${part.substring(4, 8)}"
        }

        private fun extractCodeCandidates(input: String): List<String> {
            val out = LinkedHashSet<String>()
            val raw = input.uppercase()
            Regex("FXU[\\s-]?[A-Z2-9]{8}[\\s-]?[A-Z2-9]{8}").findAll(raw).forEach { out.add(normalizeCode(it.value)) }
            Regex("(?:^|[^A-Z0-9])(FX[\\s-]?[A-Z2-9]{4}[\\s-]?[A-Z2-9]{4})(?![A-Z0-9])").findAll(raw).forEach {
                out.add(normalizeCode(it.groupValues[1]))
            }
            val direct = normalizeCode(input)
            if (direct.isNotEmpty()) out.add(direct)
            return out.toList()
        }

        fun verifyCodeAgainst(secretHex: String, deviceId: String, input: String): Boolean {
            if (secretHex.isBlank()) return false
            val expectedDev = normalizeCode(computeDeviceCodeFor(secretHex, deviceId))
            for (norm in extractCodeCandidates(input)) {
                if (norm.isEmpty()) continue
                if (norm == expectedDev) return true
                // Universal: FXU + 8-char salt + 8-char mac = 19 chars after dash/space removal
                if (norm.length == 19 && norm.startsWith("FXU")) {
                    val salt = norm.substring(3, 11)
                    val macStr = norm.substring(11)
                    val mac = hmacSha256(hexToBytes(secretHex), "flexyo-uni-v1|$salt")
                    val expectedMac = b32Encode(mac.copyOfRange(0, 5))
                    if (expectedMac == macStr) return true
                }
            }
            return false
        }

        fun xorDeobfuscate(b64: String, xorKeyHex: String): String {
            if (b64.isBlank()) return ""
            return try {
                val key = hexToBytes(xorKeyHex)
                val data = Base64.decode(b64, Base64.DEFAULT)
                val out = ByteArray(data.size)
                for (i in data.indices) out[i] = (data[i].toInt() xor key[i % key.size].toInt()).toByte()
                String(out, Charsets.UTF_8)
            } catch (_: Exception) { "" }
        }
    }

    fun getDeviceId(): String {
        val existing = prefs.getString(KEY_DEVICE_ID, null)
        if (!existing.isNullOrBlank()) return existing
        val androidId = try {
            Settings.Secure.getString(appContext.contentResolver, Settings.Secure.ANDROID_ID) ?: ""
        } catch (_: Exception) { "" }
        val digest = MessageDigest.getInstance("SHA-256")
            .digest("$androidId|flexyo-device".toByteArray(Charsets.UTF_8))
        val id = b32Encode(digest.copyOfRange(0, 5))
        prefs.edit().putString(KEY_DEVICE_ID, id).apply()
        return id
    }

    fun isUnlocked(): Boolean = prefs.getBoolean(KEY_UNLOCKED, false)

    fun unlockWithCode(input: String): Boolean {
        if (!verifyCodeAgainst(FlexyoSecrets.MASTER_SECRET_HEX, getDeviceId(), input)) return false
        prefs.edit().putBoolean(KEY_UNLOCKED, true).apply()
        return true
    }

    fun getConfigUrl(): String {
        val custom = prefs.getString(KEY_CONFIG_URL, null)?.trim()
        if (!custom.isNullOrBlank()) return custom
        return FlexyoSecrets.DEFAULT_CONFIG_URL
    }

    fun isRemoteConfigured(): Boolean {
        val u = getConfigUrl()
        val schemeOk = u.startsWith("https://") || u.startsWith("http://127.0.0.1") || u.startsWith("http://localhost")
        return schemeOk && !u.contains("YOUR_GITHUB_USERNAME")
    }

    fun loadCachedConfig(): FlexyoConfig {
        val raw = prefs.getString(KEY_CACHED_JSON, null) ?: return FlexyoConfig()
        return try { FlexyoConfig.fromJson(JSONObject(raw)) } catch (_: Exception) { FlexyoConfig() }
    }

    fun lastFetchAt(): Long = prefs.getLong(KEY_LAST_FETCH_AT, 0L)

    fun lastSourceUrl(): String = prefs.getString(KEY_LAST_SOURCE_URL, "") ?: ""

    /**
     * raw.githubusercontent.com branch URLs are cached at the CDN edge for ~5 minutes and
     * ignore query-string cache busters. Resolve the branch's current commit SHA via the
     * uncached git info/refs endpoint and fetch the immutable commit-SHA raw URL instead.
     * Falls back to direct URL fetch if info/refs is unreachable or URL isn't a GitHub raw URL.
     */
    private fun resolveFreshRawUrl(baseUrl: String): String {
        val m = Regex("^https://raw\\.githubusercontent\\.com/([^/]+)/([^/]+)/([^/]+)/(.+)$").find(baseUrl)
            ?: return "$baseUrl?t=${System.currentTimeMillis()}"
        val owner = m.groupValues[1]
        val repo = m.groupValues[2]
        val branch = m.groupValues[3]
        val filePath = m.groupValues[4]
        var infoConn: HttpURLConnection? = null
        try {
            val infoUrl = "https://github.com/$owner/$repo.git/info/refs?service=git-upload-pack"
            infoConn = URL(infoUrl).openConnection() as HttpURLConnection
            infoConn.connectTimeout = 5_000
            infoConn.readTimeout = 6_000
            infoConn.requestMethod = "GET"
            infoConn.setRequestProperty("User-Agent", "git/2.40.0")
            infoConn.setRequestProperty("Cache-Control", "no-cache")
            if (infoConn.responseCode in 200..299) {
                val body = infoConn.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
                    val sb = StringBuilder()
                    val buf = CharArray(8192)
                    while (sb.length < 524_288) {
                        val n = reader.read(buf)
                        if (n == -1) break
                        sb.append(buf, 0, n)
                    }
                    sb.toString()
                }
                val shaPattern = Regex("([0-9a-f]{40})\\s+refs/heads/" + Regex.escape(branch) + "(?=[\\s\\x00]|$)")
                val sha = shaPattern.find(body)?.groupValues?.get(1)
                if (!sha.isNullOrBlank()) {
                    return "https://raw.githubusercontent.com/$owner/$repo/$sha/$filePath"
                }
            }
        } catch (_: Exception) {
            // fall through to direct URL fetch
        } finally {
            infoConn?.disconnect()
        }
        return "$baseUrl?t=${System.currentTimeMillis()}"
    }

    suspend fun fetchConfig(force: Boolean = false): FlexyoConfig = withContext(Dispatchers.IO) {
        if (!isRemoteConfigured()) {
            val cached = loadCachedConfig()
            applySharedKey(cached)
            return@withContext cached
        }
        val last = lastFetchAt()
        if (!force && System.currentTimeMillis() - last < 20_000L) {
            val cached = loadCachedConfig()
            applySharedKey(cached)
            return@withContext cached
        }
        val baseUrl = getConfigUrl().substringBefore("?")
        val url = resolveFreshRawUrl(baseUrl)
        var conn: HttpURLConnection? = null
        try {
            conn = URL(url).openConnection() as HttpURLConnection
            conn.connectTimeout = 8_000
            conn.readTimeout = 10_000
            conn.requestMethod = "GET"
            conn.setRequestProperty("Cache-Control", "no-cache")
            conn.setRequestProperty("User-Agent", "Flexyo/${BuildConfig.VERSION_NAME}")
            val code = conn.responseCode
            if (code in 200..299) {
                val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                val cfg = FlexyoConfig.fromJson(JSONObject(body))
                prefs.edit()
                    .putString(KEY_CACHED_JSON, body)
                    .putLong(KEY_LAST_FETCH_AT, System.currentTimeMillis())
                    .putString(KEY_LAST_SOURCE_URL, url)
                    .apply()
                applySharedKey(cfg)
                cfg
            } else {
                val cached = loadCachedConfig()
                applySharedKey(cached)
                cached
            }
        } catch (_: Exception) {
            // Offline / timeout / carrier NAT failure -> never block app on network: use cached config
            val cached = loadCachedConfig()
            applySharedKey(cached)
            cached
        } finally {
            conn?.disconnect()
        }
    }

    /**
     * When admin sets aiKeyMode = "owner", owner's API key + provider + model are applied
     * to the app's KeyManager and settings so every command, bubble and chat uses it.
     * Switching back to "user" removes ONLY the owner-injected key, never user's own keys.
     */
    @Synchronized
    fun applySharedKey(cfg: FlexyoConfig) {
        val keyManager = (appContext as? SwiftSlateApp)?.keyManager ?: return
        val prevKey = prefs.getString(KEY_INJECTED_KEY, null)
        val prevProv = prefs.getString(KEY_INJECTED_PROVIDER, null) ?: ProviderType.GEMINI

        if (cfg.aiKeyMode == "owner") {
            val plainKey = xorDeobfuscate(cfg.aiKeyEnc, FlexyoSecrets.XOR_KEY_HEX).trim()
            if (plainKey.isBlank()) return
            val targetProv = if (cfg.aiProvider == "openai") ProviderType.OPENAI else ProviderType.GEMINI
            val targetModel = cfg.aiModel.trim()
            // Nothing changed since last application -> avoid redundant writes/keystore work
            if (prevKey == plainKey && prevProv == targetProv &&
                prefs.getString(KEY_INJECTED_MODEL, null) == targetModel
            ) return

            try {
                val editPrefs = prefs.edit()
                if (prevKey == null) {
                    // First time switching to owner mode: snapshot user's own provider/model
                    editPrefs.putString(KEY_USER_PREV_PROVIDER, settingsPrefs.getString(PrefKeys.PROVIDER_TYPE, ProviderType.GEMINI))
                    val curModel = settingsPrefs.getString(PrefKeys.GEMINI_MODEL, cfg.aiModel)
                    editPrefs.putString(KEY_USER_PREV_MODEL, curModel)
                }
                if (prevKey != null && (prevKey != plainKey || prevProv != targetProv)) {
                    keyManager.removeKey(prevKey, prevProv)
                }
                keyManager.addKey(plainKey, targetProv)
                editPrefs
                    .putString(KEY_INJECTED_KEY, plainKey)
                    .putString(KEY_INJECTED_PROVIDER, targetProv)
                    .putString(KEY_INJECTED_MODEL, targetModel)
                    .apply()

                val edit = settingsPrefs.edit().putString(PrefKeys.PROVIDER_TYPE, targetProv)
                if (targetModel.isNotBlank()) {
                    if (targetProv == ProviderType.OPENAI) edit.putString(PrefKeys.OPENAI_MODEL, targetModel)
                    else edit.putString(PrefKeys.GEMINI_MODEL, targetModel)
                }
                edit.apply()
            } catch (_: Exception) { /* Keystore hiccup -> keep prior working setup */ }
        } else {
            if (prevKey != null) {
                try { keyManager.removeKey(prevKey, prevProv) } catch (_: Exception) {}
                prefs.edit()
                    .remove(KEY_INJECTED_KEY)
                    .remove(KEY_INJECTED_PROVIDER)
                    .remove(KEY_INJECTED_MODEL)
                    .apply()
                // Restore user's own previous provider/model (their keys were never removed)
                val prevUserProv = prefs.getString(KEY_USER_PREV_PROVIDER, null)
                if (!prevUserProv.isNullOrBlank()) {
                    val edit = settingsPrefs.edit().putString(PrefKeys.PROVIDER_TYPE, prevUserProv)
                    val prevModel = prefs.getString(KEY_USER_PREV_MODEL, null)
                    if (!prevModel.isNullOrBlank()) {
                        if (prevUserProv == ProviderType.OPENAI) edit.putString(PrefKeys.OPENAI_MODEL, prevModel)
                        else edit.putString(PrefKeys.GEMINI_MODEL, prevModel)
                    }
                    edit.apply()
                    prefs.edit().remove(KEY_USER_PREV_PROVIDER).remove(KEY_USER_PREV_MODEL).apply()
                }
            }
        }
    }
}
