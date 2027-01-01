package com.musheer360.swiftslate.flexyo

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

object OtaInstaller {

    data class Progress(
        val percent: Int,
        val downloadedBytes: Long,
        val totalBytes: Long,
        val bytesPerSecond: Long
    )

    fun updatesDir(context: Context): File = File(context.cacheDir, "updates").apply { if (!exists()) mkdirs() }

    fun apkFileFor(context: Context, versionCode: Int): File = File(updatesDir(context), "Flexyo-v$versionCode.apk")

    suspend fun downloadApk(
        context: Context,
        apkUrl: String,
        versionCode: Int,
        onProgress: suspend (Progress) -> Unit
    ): File = withContext(Dispatchers.IO) {
        val outFile = apkFileFor(context, versionCode)
        val tmpFile = File(outFile.parentFile, outFile.name + ".part")
        if (tmpFile.exists()) tmpFile.delete()

        var conn: HttpURLConnection? = null
        try {
            val url = URL(apkUrl)
            var currentConn = url.openConnection() as HttpURLConnection
            currentConn.connectTimeout = 20_000
            currentConn.readTimeout = 30_000
            currentConn.setRequestProperty("User-Agent", "Flexyo-OTA")
            currentConn.instanceFollowRedirects = true
            currentConn.connect()

            // Manually follow redirects across protocols too (http<->https safe handling)
            var hops = 0
            while (currentConn.responseCode in 301..308 && hops < 5) {
                val loc = currentConn.getHeaderField("Location")
                currentConn.disconnect()
                if (loc.isNullOrBlank()) throw Exception("Redirect URL missing")
                currentConn = URL(loc).openConnection() as HttpURLConnection
                currentConn.connectTimeout = 20_000
                currentConn.readTimeout = 30_000
                currentConn.setRequestProperty("User-Agent", "Flexyo-OTA")
                currentConn.connect()
                hops++
            }
            conn = currentConn

            val code = conn.responseCode
            if (code !in 200..299) throw Exception("Download failed (HTTP $code)")
            val total = conn.contentLengthLong

            conn.inputStream.use { input ->
                tmpFile.outputStream().use { output ->
                    val buf = ByteArray(64 * 1024)
                    var readTotal = 0L
                    var lastReport = 0L
                    val startTime = System.currentTimeMillis()
                    while (true) {
                        val n = input.read(buf)
                        if (n == -1) break
                        output.write(buf, 0, n)
                        readTotal += n
                        val now = System.currentTimeMillis()
                        if (now - lastReport > 250) {
                            lastReport = now
                            val elapsedSec = ((now - startTime).coerceAtLeast(1L)).toDouble() / 1000.0
                            val speed = (readTotal / elapsedSec).toLong()
                            val pct = if (total > 0) ((readTotal * 100) / total).toInt().coerceIn(0, 100) else 0
                            onProgress(Progress(pct, readTotal, total, speed))
                        }
                    }
                    output.flush()
                }
            }

            if (tmpFile.length() < 50_000L) {
                tmpFile.delete()
                throw Exception("Downloaded file incomplete lagti hai (size chhota hai).")
            }
            if (outFile.exists()) outFile.delete()
            if (!tmpFile.renameTo(outFile)) {
                tmpFile.copyTo(outFile, overwrite = true)
                tmpFile.delete()
            }
            onProgress(Progress(100, outFile.length(), outFile.length(), 0))
            outFile
        } finally {
            conn?.disconnect()
        }
    }

    fun canInstallPackages(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.packageManager.canRequestPackageInstalls()
        } else true
    }

    fun openUnknownSourcesSettings(context: Context) {
        try {
            val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
            } else {
                Intent(Settings.ACTION_SECURITY_SETTINGS)
            }.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        } catch (_: Exception) {}
    }

    fun launchInstall(context: Context, apk: File): Boolean {
        return try {
            val uri: Uri = FileProvider.getUriForFile(
                context, "${context.packageName}.fileprovider", apk
            )
            val baseIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                clipData = android.content.ClipData.newRawUri("Flexyo APK", uri)
            }

            // Go straight to the system package installer so ColorOS/AOSP never shows an
            // "Open with" chooser containing MT Manager, text editors or file managers.
            val preferredPkgs = listOf(
                "com.android.packageinstaller",
                "com.google.android.packageinstaller",
                "com.coloros.packageinstaller",
                "com.oppo.packageinstaller",
                "com.samsung.android.packageinstaller",
                "com.miui.packageinstaller"
            )
            val pm = context.packageManager
            val handlers = try {
                pm.queryIntentActivities(baseIntent, android.content.pm.PackageManager.MATCH_DEFAULT_ONLY)
            } catch (_: Exception) { emptyList() }

            val target = handlers.firstOrNull { preferredPkgs.contains(it.activityInfo.packageName) }
                ?: handlers.firstOrNull { it.activityInfo.packageName.contains("packageinstaller", ignoreCase = true) }

            if (target != null) {
                try {
                    val explicit = Intent(baseIntent).apply {
                        component = android.content.ComponentName(
                            target.activityInfo.packageName, target.activityInfo.name
                        )
                    }
                    context.startActivity(explicit)
                    return true
                } catch (_: Exception) { /* try fallback below */ }
            }

            // Fallback: force package installer package without component
            for (pkg in preferredPkgs) {
                try {
                    val pkgIntent = Intent(baseIntent).apply { setPackage(pkg) }
                    context.startActivity(pkgIntent)
                    return true
                } catch (_: Exception) {}
            }

            context.startActivity(baseIntent)
            true
        } catch (_: Exception) {
            false
        }
    }
}
