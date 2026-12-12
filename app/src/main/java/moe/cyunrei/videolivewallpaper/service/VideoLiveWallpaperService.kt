package moe.cyunrei.videolivewallpaper.service

import android.app.WallpaperManager
import android.content.*
import android.media.MediaPlayer
import android.preference.PreferenceManager
import android.service.wallpaper.WallpaperService
import android.view.SurfaceHolder
import java.io.File
import java.io.IOException

class VideoLiveWallpaperService : WallpaperService() {
    internal inner class VideoEngine : Engine() {
        private var mediaPlayer: MediaPlayer? = null
        private var broadcastReceiver: BroadcastReceiver? = null
        private var videoFilePath: String? = null
        private var videoScaleMode: Int = MediaPlayer.VIDEO_SCALING_MODE_SCALE_TO_FIT_WITH_CROPPING
        private var prefListener: SharedPreferences.OnSharedPreferenceChangeListener? = null

        override fun onCreate(surfaceHolder: SurfaceHolder) {
            super.onCreate(surfaceHolder)
            // Load the saved video path safely: a missing file on first run must not
            // crash the engine (fixes freeze/crash after standby on Android 12+).
            videoFilePath = loadVideoFilePath()
            // Load the user's preferred video scale type (fixes #4).
            videoScaleMode = loadVideoScaleType()
            val intentFilter = IntentFilter(VIDEO_PARAMS_CONTROL_ACTION)
            registerReceiver(object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) {
                    val action = intent.getBooleanExtra(KEY_ACTION, false)
                    // Safe call: avoid NPE when the player is not (yet) initialized.
                    mediaPlayer?.let {
                        if (action) {
                            it.setVolume(0f, 0f)
                        } else {
                            it.setVolume(1.0f, 1.0f)
                        }
                    }
                }
            }.also { broadcastReceiver = it }, intentFilter)

            // Listen for live scale-type changes so the wallpaper updates without
            // recreating the surface (fixes #4).
            val prefs = PreferenceManager.getDefaultSharedPreferences(this@VideoLiveWallpaperService)
            prefListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
                if (key == PREF_VIDEO_SCALE_TYPE) {
                    videoScaleMode = loadVideoScaleType()
                    mediaPlayer?.setVideoScalingMode(videoScaleMode)
                }
            }
            prefs.registerOnSharedPreferenceChangeListener(prefListener!!)
        }

        private fun loadVideoFilePath(): String? {
            return try {
                this@VideoLiveWallpaperService.openFileInput("video_live_wallpaper_file_path")
                    .bufferedReader().readText()
                    .takeIf { it.isNotEmpty() }
            } catch (e: java.io.FileNotFoundException) {
                // No video has been selected yet — not an error.
                null
            } catch (e: Exception) {
                e.printStackTrace()
                null
            }
        }

        private fun loadVideoScaleType(): Int {
            val prefs = PreferenceManager.getDefaultSharedPreferences(
                this@VideoLiveWallpaperService
            )
            return when (prefs.getString(PREF_VIDEO_SCALE_TYPE, "crop")) {
                "fit" -> MediaPlayer.VIDEO_SCALING_MODE_SCALE_TO_FIT
                else -> MediaPlayer.VIDEO_SCALING_MODE_SCALE_TO_FIT_WITH_CROPPING
            }
        }

        override fun onSurfaceCreated(holder: SurfaceHolder) {
            super.onSurfaceCreated(holder)
            // Release any previous player so repeated surface recreation does not leak
            // the native decoder / surface resources held by MediaPlayer.
            releaseMediaPlayer()

            // Nothing to play until the user picks a video.
            val path = videoFilePath ?: return

            mediaPlayer = MediaPlayer().apply {
                setSurface(holder.surface)
                setDataSource(path)
                isLooping = true
                setVideoScalingMode(videoScaleMode)
            }
            try {
                mediaPlayer?.prepare()
                mediaPlayer?.start()
            } catch (e: IOException) {
                e.printStackTrace()
                releaseMediaPlayer()
            } catch (e: IllegalStateException) {
                e.printStackTrace()
                releaseMediaPlayer()
            }

            try {
                val file = File("$filesDir/unmute")
                if (file.exists()) mediaPlayer?.setVolume(1.0f, 1.0f) else mediaPlayer?.setVolume(
                    0f,
                    0f
                )
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }

        private fun releaseMediaPlayer() {
            mediaPlayer?.let { if (it.isPlaying) it.stop() }
            mediaPlayer?.release()
            mediaPlayer = null
        }

        override fun onVisibilityChanged(visible: Boolean) {
            mediaPlayer?.let {
                if (visible) {
                    try {
                        it.start()
                    } catch (e: IllegalStateException) {
                        // Player not ready yet (e.g. surface recreate failed); ignore.
                        e.printStackTrace()
                    }
                } else {
                    it.pause()
                }
            }
        }

        override fun onSurfaceDestroyed(holder: SurfaceHolder) {
            super.onSurfaceDestroyed(holder)
            releaseMediaPlayer()
        }

        override fun onDestroy() {
            super.onDestroy()
            releaseMediaPlayer()
            prefListener?.let {
                PreferenceManager.getDefaultSharedPreferences(
                    this@VideoLiveWallpaperService
                ).unregisterOnSharedPreferenceChangeListener(it)
            }
            prefListener = null
            broadcastReceiver?.let { unregisterReceiver(it) }
            broadcastReceiver = null
        }
    }

    override fun onCreateEngine(): Engine {
        return VideoEngine()
    }

    companion object {
        const val VIDEO_PARAMS_CONTROL_ACTION = "moe.cyunrei.livewallpaper"
        private const val KEY_ACTION = "music"
        private const val ACTION_MUSIC_UNMUTE = false
        private const val ACTION_MUSIC_MUTE = true
        const val PREF_VIDEO_SCALE_TYPE = "video_scale_type"
        fun muteMusic(context: Context) {
            Intent(VIDEO_PARAMS_CONTROL_ACTION).apply {
                putExtra(KEY_ACTION, ACTION_MUSIC_MUTE)
            }.also { context.sendBroadcast(it) }
        }

        fun unmuteMusic(context: Context) {
            Intent(VIDEO_PARAMS_CONTROL_ACTION).apply {
                putExtra(KEY_ACTION, ACTION_MUSIC_UNMUTE)
            }.also {
                context.sendBroadcast(it)
            }
        }

        fun setToWallPaper(context: Context) {
            Intent(WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER).apply {
                putExtra(
                    WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT,
                    ComponentName(context, VideoLiveWallpaperService::class.java)
                )
            }.also {
                context.startActivity(it)
            }
            try {
                WallpaperManager.getInstance(context).clear()
            } catch (e: IOException) {
                e.printStackTrace()
            }
        }
    }
}
