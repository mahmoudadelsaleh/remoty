package com.mahmoudadel.masbrowser.mobile

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView

/**
 * The embedded player. It takes a link the browser sniffed out of a page and plays it the way a
 * modern player should: gesture seeking, speed, fullscreen, picture in picture, and a download
 * button that works from inside the frame.
 */
class PlayerActivity : Activity() {

    private var player: ExoPlayer? = null
    private lateinit var playerView: PlayerView
    private lateinit var titleView: TextView
    private lateinit var speedView: TextView
    private lateinit var resizeView: TextView
    private var url: String = ""
    private var title: String = ""
    private var referer: String? = null
    private val speeds = floatArrayOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f)
    private var speedIndex = 2
    private var resizeIndex = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Ui.applyTheme(true)
        url = intent.getStringExtra("url") ?: ""
        title = intent.getStringExtra("title") ?: "فيديو"
        referer = intent.getStringExtra("referer")
        if (url.isEmpty()) {
            finish()
            return
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        val root = FrameLayout(this)
        root.setBackgroundColor(0xFF000000.toInt())

        playerView = PlayerView(this)
        playerView.setBackgroundColor(0xFF000000.toInt())
        playerView.useController = true
        playerView.controllerShowTimeoutMs = 4000
        playerView.setShowNextButton(false)
        playerView.setShowPreviousButton(false)
        root.addView(
            playerView,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )

        val bar = Ui.row(this)
        bar.setPadding(Ui.dp(this, 10), Ui.dp(this, 10), Ui.dp(this, 10), Ui.dp(this, 10))
        bar.setBackgroundColor(0x99000000.toInt())

        val close = Ui.icon(this, "✕", 38, Ui.TEXT) { finish() }
        bar.addView(close)

        titleView = Ui.medium(Ui.text(this, title, 14f, Ui.TEXT))
        titleView.maxLines = 1
        val titleParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        titleParams.marginStart = Ui.dp(this, 8)
        titleParams.marginEnd = Ui.dp(this, 8)
        bar.addView(titleView, titleParams)

        speedView = Ui.pill(this, "1×", 12f, 0x33FFFFFF, Ui.TEXT, 0x33FFFFFF) { cycleSpeed() }
        bar.addView(speedView)

        bar.addView(Ui.gap(this, 6))

        resizeView = Ui.icon(this, "⤢", 38, Ui.TEXT) { cycleResize() }
        bar.addView(resizeView)

        bar.addView(Ui.gap(this, 6))

        val download = Ui.icon(this, "⤓", 38, Ui.TEXT) { downloadCurrent() }
        bar.addView(download)

        if (Build.VERSION.SDK_INT >= 26) {
            bar.addView(Ui.gap(this, 6))
            bar.addView(Ui.icon(this, "⧉", 38, Ui.TEXT) { enterPip() })
        }

        val barParams = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.TOP
        )
        root.addView(bar, barParams)

        val arrow = Ui.text(this, "⬇", 20f, Color.WHITE)
        arrow.gravity = Gravity.CENTER
        arrow.background = Ui.round(this, 0xCC141A24.toInt(), 999)
        val arrowSize = Ui.dp(this, 46)
        val arrowParams = FrameLayout.LayoutParams(arrowSize, arrowSize, Gravity.BOTTOM or Gravity.START)
        arrowParams.leftMargin = Ui.dp(this, 16)
        arrowParams.bottomMargin = Ui.dp(this, 96)
        arrow.setOnClickListener {
            Toast.makeText(this, "بينزل الفيديو…", Toast.LENGTH_SHORT).show()
            downloadCurrent()
        }
        root.addView(arrow, arrowParams)

        setContentView(root)

        val exo = ExoPlayer.Builder(this).build()
        player = exo
        playerView.player = exo
        exo.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                Toast.makeText(
                    this@PlayerActivity,
                    "المشغل مش قادر يشغل الرابط ده: ${error.errorCodeName}",
                    Toast.LENGTH_LONG
                ).show()
            }
        })
        exo.setMediaItem(MediaItem.fromUri(url))
        exo.prepare()
        exo.playWhenReady = true
        titleView.text = title
    }

    private fun cycleSpeed() {
        speedIndex = (speedIndex + 1) % speeds.size
        val value = speeds[speedIndex]
        player?.setPlaybackSpeed(value)
        speedView.text = when (value) {
            0.5f -> "0.5×"
            0.75f -> "0.75×"
            1f -> "1×"
            1.25f -> "1.25×"
            1.5f -> "1.5×"
            else -> "2×"
        }
    }

    private fun cycleResize() {
        resizeIndex = (resizeIndex + 1) % 3
        playerView.resizeMode = when (resizeIndex) {
            0 -> AspectRatioFrameLayout.RESIZE_MODE_FIT
            1 -> AspectRatioFrameLayout.RESIZE_MODE_FILL
            else -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
        }
        resizeView.text = when (resizeIndex) {
            0 -> "⤢"
            1 -> "▣"
            else -> "⛶"
        }
    }

    private fun downloadCurrent() {
        Downloader.enqueue(this, url, null, null, null, referer)
    }

    private fun enterPip() {
        if (Build.VERSION.SDK_INT >= 24) {
            try {
                enterPictureInPictureMode()
            } catch (e: Exception) {
                Toast.makeText(this, "مش قادر أدخل وضع الصورة الصغيرة", Toast.LENGTH_SHORT).show()
            }
        }
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (Build.VERSION.SDK_INT >= 24 && player?.isPlaying == true) {
            try {
                enterPictureInPictureMode()
            } catch (ignored: Exception) {
            }
        }
    }

    override fun onStop() {
        super.onStop()
        player?.pause()
    }

    override fun onDestroy() {
        playerView.player = null
        player?.release()
        player = null
        super.onDestroy()
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        val next = intent?.getStringExtra("url") ?: return
        if (next == url) return
        url = next
        title = intent.getStringExtra("title") ?: "فيديو"
        referer = intent.getStringExtra("referer")
        titleView.text = title
        player?.setMediaItem(MediaItem.fromUri(url))
        player?.prepare()
        player?.play()
    }

    companion object {
        fun open(activity: Activity, url: String, title: String, referer: String?) {
            val intent = Intent(activity, PlayerActivity::class.java)
            intent.putExtra("url", url)
            intent.putExtra("title", title)
            intent.putExtra("referer", referer)
            activity.startActivity(intent)
        }
    }
}
