package com.mahmoudadel.masbrowser.tv

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import org.json.JSONObject
import java.io.File
import java.util.Locale

/**
 * What the phone sends lands here: a picture or an animated GIF full screen, a video in the
 * player, a song with its name on a calm screen. The phone drives play and pause; the remote
 * can do the same, and back leaves for the browser instead of closing the app.
 */
class CastActivity : Activity() {

    companion object {
        @Volatile
        var current: CastActivity? = null

        const val EXTRA_KIND = "kind"
        const val EXTRA_PATH = "path"
        const val EXTRA_URL = "url"
        const val EXTRA_TITLE = "title"
    }

    private var kind = Cast.KIND_VIDEO
    private var path = ""
    private var url = ""
    private var title = ""

    private var player: ExoPlayer? = null
    private lateinit var stage: FrameLayout
    private lateinit var image: ImageView
    private lateinit var video: PlayerView
    private lateinit var audioBox: FrameLayout
    private lateinit var audioTitle: TextView
    private lateinit var chip: TextView
    private lateinit var note: TextView
    private var anim: Drawable? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        current = this
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        buildUi()
        take(intent)
    }

    override fun onNewIntent(intent: android.content.Intent?) {
        super.onNewIntent(intent)
        if (intent == null) return
        setIntent(intent)
        stopEverything()
        take(intent)
    }

    override fun onResume() {
        super.onResume()
        current = this
        if (anim is AnimatedImageDrawable && Build.VERSION.SDK_INT >= 28) {
            try { (anim as AnimatedImageDrawable).start() } catch (t: Throwable) {}
        }
    }

    override fun onPause() {
        super.onPause()
        if (anim is AnimatedImageDrawable && Build.VERSION.SDK_INT >= 28) {
            try { (anim as AnimatedImageDrawable).stop() } catch (t: Throwable) {}
        }
    }

    override fun onStop() {
        player?.pause()
        super.onStop()
    }

    override fun onDestroy() {
        if (current === this) current = null
        stopEverything()
        super.onDestroy()
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        when (keyCode) {
            KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE -> {
                finish()
                return true
            }
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
            KeyEvent.KEYCODE_HEADSETHOOK -> {
                if (kind != Cast.KIND_IMAGE) toggle()
                else finish()
                return true
            }
            KeyEvent.KEYCODE_MEDIA_PLAY -> {
                if (kind != Cast.KIND_IMAGE) remotePlay()
                return true
            }
            KeyEvent.KEYCODE_MEDIA_PAUSE -> {
                if (kind != Cast.KIND_IMAGE) remotePause()
                return true
            }
            KeyEvent.KEYCODE_DPAD_LEFT -> {
                if (kind != Cast.KIND_IMAGE) remoteSeek(-10_000L)
                return true
            }
            KeyEvent.KEYCODE_DPAD_RIGHT -> {
                if (kind != Cast.KIND_IMAGE) remoteSeek(10_000L)
                return true
            }
        }
        return super.onKeyDown(keyCode, event)
    }

    // region what the phone can ask for

    fun remotePlay() {
        runOnUiThread {
            player?.play()
            note.visibility = View.GONE
        }
    }

    fun remotePause() {
        runOnUiThread {
            player?.pause()
            if (kind != Cast.KIND_IMAGE) showNote("متوقف")
        }
    }

    fun remoteSeek(by: Long) {
        runOnUiThread {
            val p = player ?: return@runOnUiThread
            val target = (p.currentPosition + by).coerceAtLeast(0L)
            p.seekTo(target)
        }
    }

    fun remoteSeekTo(ms: Long) {
        runOnUiThread { player?.seekTo(ms.coerceAtLeast(0L)) }
    }

    fun remoteStop() {
        runOnUiThread { finish() }
    }

    fun snapshot(): JSONObject {
        val json = JSONObject()
        json.put("ok", true)
        json.put("active", true)
        json.put("kind", kind)
        json.put("title", title)
        val p = player
        if (p != null) {
            json.put("playing", p.isPlaying)
            json.put("position", p.currentPosition)
            json.put("duration", if (p.duration > 0) p.duration else 0L)
        } else {
            json.put("playing", false)
            json.put("position", 0L)
            json.put("duration", 0L)
        }
        return json
    }

    // endregion

    private fun take(intent: android.content.Intent) {
        kind = intent.getStringExtra(EXTRA_KIND) ?: Cast.KIND_VIDEO
        path = intent.getStringExtra(EXTRA_PATH) ?: ""
        url = intent.getStringExtra(EXTRA_URL) ?: ""
        title = intent.getStringExtra(EXTRA_TITLE) ?: ""
        if (title.isBlank()) title = if (path.isNotBlank()) File(path).name else url.substringAfterLast('/')
        chip.text = "\u2066" + title + "\u2069"
        chip.animate().alpha(1f).setDuration(160).start()
        chip.postDelayed({ chip.animate().alpha(0f).setDuration(400).start() }, 5000)
        show(kind)
    }

    private fun show(what: String) {
        kind = what
        image.visibility = View.GONE
        video.visibility = View.GONE
        audioBox.visibility = View.GONE
        note.visibility = View.GONE
        when (what) {
            Cast.KIND_IMAGE -> showImage()
            Cast.KIND_AUDIO -> showAudio()
            else -> playMedia()
        }
    }

    private fun source(): String? {
        if (path.isNotBlank()) return path
        if (url.isNotBlank()) return url
        return null
    }

    private fun showImage() {
        val src = source() ?: return
        image.visibility = View.VISIBLE
        try {
            if (path.isNotBlank()) {
                val file = File(path)
                val gif = path.lowercase(Locale.US).endsWith(".gif")
                if (gif && Build.VERSION.SDK_INT >= 28) {
                    val d = Drawable.createFromPath(file.absolutePath)
                    if (d is AnimatedImageDrawable) {
                        d.repeatCount = AnimatedImageDrawable.REPEAT_INFINITE
                        anim = d
                        image.setImageDrawable(d)
                        d.start()
                        return
                    }
                }
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(file.absolutePath, bounds)
                val options = BitmapFactory.Options()
                options.inSampleSize = sampleFor(bounds.outWidth, bounds.outHeight)
                val bitmap = BitmapFactory.decodeFile(file.absolutePath, options)
                if (bitmap != null) {
                    image.setImageBitmap(bitmap)
                } else {
                    failed("مش قادر أفتح الصورة")
                }
            } else {
                image.setImageURI(Uri.parse(src))
            }
        } catch (t: Throwable) {
            failed("مش قادر أفتح الصورة")
        }
    }

    private fun sampleFor(width: Int, height: Int): Int {
        var sample = 1
        var w = width
        var h = height
        while (w > 2560 || h > 1440) {
            sample *= 2
            w /= 2
            h /= 2
        }
        return sample
    }

    private fun showAudio() {
        val src = source() ?: return
        audioBox.visibility = View.VISIBLE
        audioTitle.text = title
        play(src, withVideo = false)
    }

    private fun playMedia() {
        val src = source() ?: return
        video.visibility = View.VISIBLE
        play(src, withVideo = true)
    }

    private fun play(src: String, withVideo: Boolean) {
        stopPlayer()
        val exo = ExoPlayer.Builder(this).build()
        // Taking the sound is what silences whatever the TV was playing, without anyone touching it.
        val audio = androidx.media3.common.AudioAttributes.Builder()
            .setUsage(androidx.media3.common.C.USAGE_MEDIA)
            .setContentType(
                if (kind == Cast.KIND_AUDIO) androidx.media3.common.C.AUDIO_CONTENT_TYPE_MUSIC
                else androidx.media3.common.C.AUDIO_CONTENT_TYPE_MOVIE
            )
            .build()
        exo.setAudioAttributes(audio, true)
        player = exo
        if (withVideo) video.player = exo
        exo.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                failed("مش قادر أشغل الملف ده")
            }
        })
        val uri = if (src.startsWith("http://") || src.startsWith("https://")) Uri.parse(src) else Uri.fromFile(File(src))
        exo.setMediaItem(MediaItem.fromUri(uri))
        exo.prepare()
        exo.playWhenReady = true
    }

    private fun failed(text: String) {
        note.text = text
        note.visibility = View.VISIBLE
    }

    private fun showNote(text: String) {
        note.text = text
        note.visibility = View.VISIBLE
    }

    private fun toggle() {
        val p = player ?: return
        if (p.isPlaying) {
            p.pause()
            showNote("متوقف")
        } else {
            p.play()
            note.visibility = View.GONE
        }
    }

    private fun stopPlayer() {
        try {
            video.player = null
            player?.release()
        } catch (t: Throwable) {
        }
        player = null
    }

    private fun stopEverything() {
        stopPlayer()
        anim = null
    }

    private fun buildUi() {
        stage = FrameLayout(this)
        stage.setBackgroundColor(Color.BLACK)

        video = PlayerView(this)
        video.useController = false
        video.visibility = View.GONE
        stage.addView(video, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        image = ImageView(this)
        image.scaleType = ImageView.ScaleType.FIT_CENTER
        image.visibility = View.GONE
        stage.addView(image, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        audioBox = FrameLayout(this)
        audioBox.setBackgroundColor(0xFF0A0E14.toInt())
        audioBox.visibility = View.GONE
        val audioColumn = android.widget.LinearLayout(this)
        audioColumn.orientation = android.widget.LinearLayout.VERTICAL
        audioColumn.gravity = Gravity.CENTER
        val glyph = TextView(this)
        glyph.text = "♪"
        glyph.setTextColor(Design.AMBER)
        glyph.setTextSize(TypedValue.COMPLEX_UNIT_SP, 96f)
        glyph.gravity = Gravity.CENTER
        audioColumn.addView(glyph)
        audioTitle = TextView(this)
        audioTitle.setTextColor(Design.TEXT)
        audioTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 30f)
        audioTitle.gravity = Gravity.CENTER
        audioTitle.setPadding(dp(40), dp(18), dp(40), 0)
        audioColumn.addView(audioTitle)
        audioBox.addView(audioColumn, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        stage.addView(audioBox, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        chip = TextView(this)
        chip.setTextColor(Design.TEXT)
        chip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
        chip.setBackgroundColor(0x99000000.toInt())
        chip.setPadding(dp(18), dp(9), dp(18), dp(9))
        chip.alpha = 0f
        val chipParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        chipParams.gravity = Gravity.TOP or Gravity.START
        chipParams.setMargins(dp(24), dp(24), 0, 0)
        stage.addView(chip, chipParams)

        note = TextView(this)
        note.setTextColor(Design.TEXT)
        note.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22f)
        note.setBackgroundColor(0xCC101418.toInt())
        note.setPadding(dp(24), dp(14), dp(24), dp(14))
        note.visibility = View.GONE
        val noteParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        noteParams.gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
        noteParams.setMargins(0, 0, 0, dp(36))
        stage.addView(note, noteParams)

        setContentView(stage)
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
