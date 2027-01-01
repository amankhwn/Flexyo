package com.musheer360.swiftslate.flexyo

import android.content.Context
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.media.MediaPlayer
import android.net.Uri
import android.view.Surface
import android.view.TextureView
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.musheer360.swiftslate.R
import kotlinx.coroutines.delay

private const val WALLPAPER_PREFS = "flexyo_wallpaper"

/**
 * Shared wallpaper playback state so:
 *  - playback position survives tab/folder switches (video never restarts from 0)
 *  - playback position + mute survive process death (saved to SharedPreferences)
 *  - the sound toggle (in FlexyoAppHost overlay) can control the active MediaPlayer
 */
internal object FlexyoWallpaperState {
    var player: MediaPlayer? = null
    var position: Int = 0
    var muted: Boolean = false // false = sound ON by default
    var loaded: Boolean = false
}

/**
 * Live video wallpaper using TextureView (draws inside normal Compose layer so
 * translucent glass cards composite cleanly over the moving video).
 *
 * - Sound ON by default; small toggle button lives in FlexyoAppHost overlay.
 * - Playback position is remembered (in-memory + SharedPreferences) so switching
 *   tabs/folders or coming back after background continues from the same spot.
 * - Pauses when app leaves foreground, resumes on return.
 */
@Composable
fun FlexyoVideoWallpaper(modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val prefs = remember { ctx.applicationContext.getSharedPreferences(WALLPAPER_PREFS, Context.MODE_PRIVATE) }

    // Load persisted position + mute once per process
    if (!FlexyoWallpaperState.loaded) {
        FlexyoWallpaperState.loaded = true
        FlexyoWallpaperState.position = prefs.getInt("position", 0)
        FlexyoWallpaperState.muted = prefs.getBoolean("muted", false)
    }

    var playerHolder by remember { mutableStateOf<MediaPlayer?>(null) }
    var videoReady by remember { mutableStateOf(false) }

    // Save playback position + mute periodically so process death never restarts from 0
    LaunchedEffect(Unit) {
        while (true) {
            delay(900)
            try {
                val mp = playerHolder
                if (mp != null) {
                    prefs.edit()
                        .putInt("position", mp.currentPosition)
                        .putBoolean("muted", FlexyoWallpaperState.muted)
                        .apply()
                }
            } catch (_: Exception) {}
        }
    }

    DisposableEffect(lifecycleOwner) {
        val obs = LifecycleEventObserver { _, event ->
            val mp = playerHolder ?: return@LifecycleEventObserver
            when (event) {
                Lifecycle.Event.ON_RESUME -> {
                    try {
                        if (!mp.isPlaying) {
                            val saved = FlexyoWallpaperState.position
                            if (saved > 0 && saved != mp.currentPosition) {
                                mp.seekTo(saved)
                            }
                            mp.start()
                            try { prefs.edit().putInt("position", mp.currentPosition).apply() } catch (_: Exception) {}
                        }
                    } catch (_: Exception) {}
                }
                Lifecycle.Event.ON_PAUSE -> {
                    try {
                        FlexyoWallpaperState.position = mp.currentPosition
                        try {
                            prefs.edit()
                                .putInt("position", mp.currentPosition)
                                .putBoolean("muted", FlexyoWallpaperState.muted)
                                .apply()
                        } catch (_: Exception) {}
                        if (mp.isPlaying) mp.pause()
                    } catch (_: Exception) {}
                }
                else -> {}
            }
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(obs)
            try {
                playerHolder?.let {
                    FlexyoWallpaperState.position = it.currentPosition
                    try {
                        prefs.edit()
                            .putInt("position", it.currentPosition)
                            .putBoolean("muted", FlexyoWallpaperState.muted)
                            .apply()
                    } catch (_: Exception) {}
                    if (it.isPlaying) it.pause()
                    it.release()
                }
            } catch (_: Exception) {}
            try {
                if (FlexyoWallpaperState.player === playerHolder) FlexyoWallpaperState.player = null
            } catch (_: Exception) {}
            playerHolder = null
        }
    }

    Box(modifier = modifier.fillMaxSize().background(Color(0xFF070708))) {
        // Poster stays underneath until the first video frame is ready (no black flash)
        Image(
            painter = painterResource(id = R.drawable.loading_poster),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            alpha = if (videoReady) 0f else 1f,
            modifier = Modifier.fillMaxSize()
        )

        AndroidView(
            factory = { viewCtx: Context ->
                TextureView(viewCtx).apply {
                    isOpaque = false
                    val holder = MediaPlayerHolder()
                    val applyCrop: () -> Unit = {
                        val vw = videoWidthOf(holder)
                        val vh = videoHeightOf(holder)
                        if (width > 0 && height > 0 && vw > 0 && vh > 0) {
                            val viewW = width.toFloat()
                            val viewH = height.toFloat()
                            val scale = maxOf(viewW / vw, viewH / vh)
                            val scaledW = vw * scale
                            val scaledH = vh * scale
                            val m = Matrix()
                            m.setScale(scaledW / viewW, scaledH / viewH, viewW / 2f, viewH / 2f)
                            setTransform(m)
                        }
                    }

                    surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                        private fun startPlayer(st: SurfaceTexture) {
                            if (holder.mp != null) return
                            try {
                                val surface = Surface(st)
                                holder.surface = surface
                                val mp = MediaPlayer()
                                holder.mp = mp
                                playerHolder = mp
                                FlexyoWallpaperState.player = mp
                                mp.setDataSource(
                                    viewCtx,
                                    Uri.parse("android.resource://${viewCtx.packageName}/${R.raw.loading_wallpaper}")
                                )
                                mp.setSurface(surface)
                                mp.isLooping = true
                                val vol = if (FlexyoWallpaperState.muted) 0f else 1f
                                mp.setVolume(vol, vol)
                                mp.setOnVideoSizeChangedListener { _, w, h ->
                                    holder.vw = w
                                    holder.vh = h
                                    applyCrop()
                                }
                                mp.setOnPreparedListener {
                                    applyCrop()
                                    // Resume from saved position (so switching tab/folder/process never restarts)
                                    try {
                                        val saved = FlexyoWallpaperState.position
                                        if (saved > 0 && saved < it.duration) it.seekTo(saved)
                                    } catch (_: Exception) {}
                                    val v = if (FlexyoWallpaperState.muted) 0f else 1f
                                    try { it.setVolume(v, v) } catch (_: Exception) {}
                                    try {
                                        if (lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                                            it.start()
                                            videoReady = true
                                        }
                                    } catch (_: Exception) {}
                                }
                                mp.prepareAsync()
                            } catch (_: Exception) {
                                // Keep poster visible if anything fails — never crash the app.
                            }
                        }

                        override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) {
                            startPlayer(st)
                        }

                        override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) {
                            applyCrop()
                        }

                        override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                            return true
                        }

                        override fun onSurfaceTextureUpdated(st: SurfaceTexture) {}
                    }
                }
            },
            onRelease = { tv ->
                try {
                    tv.surfaceTextureListener = null
                } catch (_: Exception) {}
            },
            modifier = Modifier.fillMaxSize()
        )

        // Very light scrim — keeps reel bright and clearly alive while text stays crisp
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        listOf(
                            Color(0x38070708),
                            Color(0x14070708),
                            Color(0x2E070708)
                        )
                    )
                )
        )
    }
}

/**
 * Small always-visible sound toggle placed on top of app content (below status bar).
 * Cycles the wallpaper's MediaPlayer volume between ON and muted, persisted.
 */
@Composable
fun FlexyoWallpaperSoundToggle(modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    var muted by remember { mutableStateOf(FlexyoWallpaperState.muted) }
    Box(
        modifier = modifier
            .padding(top = 42.dp, end = 10.dp)
            .size(38.dp)
            .clip(CircleShape)
            .background(Color(0x88000000))
            .clickable {
                muted = !muted
                FlexyoWallpaperState.muted = muted
                val v = if (muted) 0f else 1f
                try {
                    FlexyoWallpaperState.player?.setVolume(v, v)
                } catch (_: Exception) {}
                try {
                    ctx.applicationContext.getSharedPreferences(WALLPAPER_PREFS, Context.MODE_PRIVATE)
                        .edit().putBoolean("muted", muted).apply()
                } catch (_: Exception) {}
            },
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = if (muted) "\uD83D\uDD07" else "\uD83D\uDD0A",
            fontSize = 17.sp,
            color = Color.White
        )
    }
}

private class MediaPlayerHolder {
    var mp: MediaPlayer? = null
    var surface: Surface? = null
    var vw: Int = 0
    var vh: Int = 0
}

private fun videoWidthOf(h: MediaPlayerHolder): Int =
    if (h.vw > 0) h.vw else try { h.mp?.videoWidth ?: 0 } catch (_: Exception) { 0 }

private fun videoHeightOf(h: MediaPlayerHolder): Int =
    if (h.vh > 0) h.vh else try { h.mp?.videoHeight ?: 0 } catch (_: Exception) { 0 }
