package com.mahmoudadel.masbrowser.tv

import android.app.Activity
import android.graphics.Color
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.TextView
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView

/**
 * Full screen IPTV player. ExoPlayer with HLS and progressive support, D-pad through the
 * standard controller, channel up/down to hop between channels, and a plain Arabic message
 * when a stream refuses to open.
 */
class PlayerActivity : Activity() {

    private var player: ExoPlayer? = null
    private lateinit var view: PlayerView
    private lateinit var errorView: TextView
    private lateinit var titleView: TextView
    private var channels: List<Iptv.Channel> = emptyList()
    private var index = -1

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        buildUi()

        val playlistIndex = intent.getIntExtra(EXTRA_PLAYLIST, -1)
        if (playlistIndex >= 0) {
            val playlist = Iptv.playlists(this).getOrNull(playlistIndex)
            if (playlist != null) channels = Iptv.channels(this, playlist)
        }
        val url = intent.getStringExtra(EXTRA_URL) ?: ""
        val name = intent.getStringExtra(EXTRA_NAME) ?: ""
        index = channels.indexOfFirst { it.url == url }
        titleView.text = name
        play(url)
    }

    override fun onStop() {
        player?.pause()
        super.onStop()
    }

    override fun onDestroy() {
        player?.release()
        player = null
        super.onDestroy()
    }

    private fun buildUi() {
        val root = FrameLayout(this)
        root.setBackgroundColor(Color.BLACK)

        view = PlayerView(this)
        view.useController = true
        view.controllerShowTimeoutMs = 6000
        view.setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
        root.addView(view, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        titleView = TextView(this)
        titleView.setTextColor(Color.WHITE)
        titleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
        titleView.setBackgroundColor(0x99000000.toInt())
        titleView.setPadding(dp(18), dp(10), dp(18), dp(10))
        val titleParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        titleParams.gravity = Gravity.TOP or Gravity.START
        titleParams.setMargins(dp(20), dp(20), 0, 0)
        root.addView(titleView, titleParams)

        errorView = TextView(this)
        errorView.setTextColor(Color.WHITE)
        errorView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22f)
        errorView.gravity = Gravity.CENTER
        errorView.setBackgroundColor(0xCC101418.toInt())
        errorView.setPadding(dp(28), dp(22), dp(28), dp(22))
        errorView.visibility = View.GONE
        val errorParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        errorParams.gravity = Gravity.CENTER
        root.addView(errorView, errorParams)

        setContentView(root)
    }

    private fun play(url: String) {
        hideError()
        if (url.isBlank()) {
            showError("مفيش رابط للقناة")
            return
        }
        if (player == null) {
            val built = ExoPlayer.Builder(this).build()
            player = built
            view.player = built
            built.addListener(object : Player.Listener {
                override fun onPlayerError(error: PlaybackException) {
                    showError(messageFor(error))
                }

                override fun onPlaybackStateChanged(playbackState: Int) {
                    if (playbackState == Player.STATE_READY) hideError()
                }
            })
        }
        val target = player ?: return
        target.setMediaItem(MediaItem.fromUri(url))
        target.prepare()
        target.playWhenReady = true
    }

    private fun messageFor(error: PlaybackException): String {
        val head = when (error.errorCode) {
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED -> "مفيش اتصال بالسيرفر"
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT -> "السيرفر مش بيرد (وقت زيادة)"
            PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS -> "السيرفر رفض الطلب — القناة وقفت أو محتاجة اشتراك"
            PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED -> "الرابط ده مش صيغة فيديو مفهومة"
            PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED -> "ملف القائمة تالف"
            else -> "القناة مش فتحت"
        }
        return head + "\n\nجرّب قناة تانية، أو اضغط رجوع للقائمة"
    }

    private fun showError(text: String) {
        errorView.text = text
        errorView.visibility = View.VISIBLE
    }

    private fun hideError() {
        errorView.visibility = View.GONE
    }

    private fun step(delta: Int) {
        if (channels.isEmpty() || index < 0) return
        var next = index + delta
        if (next < 0) next = channels.size - 1
        if (next >= channels.size) next = 0
        index = next
        val channel = channels[next]
        titleView.text = channel.name
        play(channel.url)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN) {
            when (event.keyCode) {
                KeyEvent.KEYCODE_CHANNEL_UP, KeyEvent.KEYCODE_MEDIA_NEXT -> {
                    step(1)
                    return true
                }
                KeyEvent.KEYCODE_CHANNEL_DOWN, KeyEvent.KEYCODE_MEDIA_PREVIOUS -> {
                    step(-1)
                    return true
                }
                KeyEvent.KEYCODE_BACK -> {
                    finish()
                    return true
                }
            }
        }
        return super.dispatchKeyEvent(event)
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    companion object {
        const val EXTRA_URL = "url"
        const val EXTRA_NAME = "name"
        const val EXTRA_PLAYLIST = "playlist"
    }
}
