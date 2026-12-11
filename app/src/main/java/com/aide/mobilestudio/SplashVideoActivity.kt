package com.aide.mobilestudio

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Color
import android.media.MediaPlayer
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.VideoView
import androidx.appcompat.app.AppCompatActivity

/**
 * Video splash shown on a cold launch.
 *
 * Plays [R.raw.splash_preview] once, then hands over to [BuildBootActivity]
 * (which still owns the language step / IDE hand-off). A tap anywhere or the
 * skip button jumps straight to the IDE; a broken/unsupported video or a
 * 15-second watchdog also falls through, so the app can never get stuck on
 * the splash screen.
 */
class SplashVideoActivity : AppCompatActivity() {

    private val handler = Handler(Looper.getMainLooper())
    private val watchdog = Runnable { launch() }
    private var fadeRunnable: Runnable? = null
    private var launched = false
    private var videoView: VideoView? = null

    @SuppressLint("MissingInflatedId")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // The splash starts before MainActivity, which normally binds the
        // JSON language packs. Bind here too so all 35 languages are ready.
        AppLanguage.bindAssets(applicationContext)
        window.addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN)
        supportActionBar?.hide()

        val root = FrameLayout(this).apply {
            setBackgroundColor(Color.rgb(20, 15, 38))
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
        }

        val video = VideoView(this).apply {
            val uri = Uri.parse("android.resource://$packageName/${R.raw.splash_preview}")
            setVideoURI(uri)
            setOnPreparedListener { mp ->
                mp.setVideoScalingMode(MediaPlayer.VIDEO_SCALING_MODE_SCALE_TO_FIT)
                mp.isLooping = false
                // Start fading before the video ends so the hand-off to
                // the IDE feels continuous instead of a hard cut.
                val fadeAt = mp.duration - FADE_LEAD_MS
                if (fadeAt > 0) {
                    val fade = Runnable {
                        root.animate()
                            .alpha(0f)
                            .setDuration(FADE_LEAD_MS)
                            .setInterpolator(android.view.animation.LinearInterpolator())
                            .start()
                    }
                    fadeRunnable = fade
                    handler.postDelayed(fade, fadeAt)
                }
            }
            setOnCompletionListener { launch() }
            setOnErrorListener { _, _, _ ->
                launch()
                true
            }
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
        }
        videoView = video
        root.addView(video)

        val density = resources.displayMetrics.density
        val skip = TextView(this).apply {
            text = localizedSkip()
            setTextColor(Color.WHITE)
            textSize = 13f
            setPadding((20 * density).toInt(), (12 * density).toInt(), (20 * density).toInt(), (12 * density).toInt())
            minimumHeight = (48 * density).toInt()
            setBackgroundColor(Color.argb(90, 0, 0, 0))
            contentDescription = localizedSkip()
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                gravity = Gravity.BOTTOM or Gravity.END
                setMargins(0, 0, (20 * density).toInt(), (32 * density).toInt())
            }
            setOnClickListener { launch() }
        }
        root.addView(skip)

        // Tapping the video itself skips too.
        root.setOnClickListener { launch() }
        setContentView(root)

        handler.postDelayed(watchdog, WATCHDOG_MS)
        runCatching { video.start() }.onFailure { launch() }
    }

    override fun onPause() {
        super.onPause()
        if (!launched) runCatching { videoView?.pause() }
    }

    override fun onResume() {
        super.onResume()
        if (!launched && videoView?.isPlaying == false) {
            runCatching { videoView?.start() }
        }
    }

    override fun onBackPressed() {
        launch()
    }

    override fun onDestroy() {
        handler.removeCallbacks(watchdog)
        fadeRunnable?.let { handler.removeCallbacks(it) }
        runCatching { videoView?.stopPlayback() }
        super.onDestroy()
    }

    /** 35 shipped language packs first, then resources, then live translation. */
    private fun localizedSkip(): String {
        val keyed = AppLanguage.text(this, "splash_skip")
        if (keyed != "Skip" || AppLanguage.current(this).code == "en") return keyed
        val fromResources = AppLanguage.string(this, R.string.splash_skip)
        if (fromResources != "Skip") return fromResources
        return AppLanguage.literal(this, "Skip")
    }

    private fun launch() {
        if (launched || isFinishing || isDestroyed) return
        launched = true
        handler.removeCallbacks(watchdog)
        fadeRunnable?.let { handler.removeCallbacks(it) }

        val next = Intent(this, BuildBootActivity::class.java)
        // Keep deep-link extras (project_dir, diagnostics) working.
        intent.extras?.let { next.putExtras(it) }
        next.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        startActivity(next)
        finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
    }

    private companion object {
        const val WATCHDOG_MS = 15_000L
        /** Fade duration, started this many ms before the video ends. */
        const val FADE_LEAD_MS = 260L
    }
}
