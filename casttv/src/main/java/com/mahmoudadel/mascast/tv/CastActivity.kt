package com.mahmoudadel.mascast.tv

import android.app.Activity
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
import android.widget.LinearLayout
import android.widget.TextView
import java.io.File
import java.util.Locale

/**
 * A picture the phone sent, full screen. Video and sound are not shown here: they go to the
 * player already installed on the TV, which keeps MasCast small. If no player exists, this same
 * screen says so plainly instead of pretending.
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

    private var kind = Cast.KIND_IMAGE
    private var path = ""
    private var url = ""
    private var title = ""

    private lateinit var image: ImageView
    private lateinit var card: LinearLayout
    private lateinit var cardTitle: TextView
    private lateinit var chip: TextView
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
        take(intent)
    }

    override fun onResume() {
        super.onResume()
        current = this
        if (Build.VERSION.SDK_INT >= 28) {
            val d = anim
            if (d is AnimatedImageDrawable) {
                try { d.start() } catch (t: Throwable) {}
            }
        }
    }

    override fun onPause() {
        super.onPause()
        if (Build.VERSION.SDK_INT >= 28) {
            val d = anim
            if (d is AnimatedImageDrawable) {
                try { d.stop() } catch (t: Throwable) {}
            }
        }
    }

    override fun onDestroy() {
        if (current === this) current = null
        super.onDestroy()
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode == KeyEvent.KEYCODE_BACK || keyCode == KeyEvent.KEYCODE_ESCAPE ||
            keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER
        ) {
            finish()
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    fun titleText(): String = title

    private fun take(intent: android.content.Intent) {
        kind = intent.getStringExtra(EXTRA_KIND) ?: Cast.KIND_IMAGE
        path = intent.getStringExtra(EXTRA_PATH) ?: ""
        url = intent.getStringExtra(EXTRA_URL) ?: ""
        title = intent.getStringExtra(EXTRA_TITLE) ?: ""
        if (title.isBlank()) title = if (path.isNotBlank()) File(path).name else url.substringAfterLast('/')
        chip.text = "من الموبايل · " + "\u2066" + title + "\u2069"
        if (kind == Cast.KIND_IMAGE && path.isNotBlank()) {
            showImage()
        } else {
            showCard(
                "مفيش مشغل على التلفزيون",
                "ثبّت VLC أو أي مشغل فيديو على التلفزيون، وبعدها ابعت تاني من الموبايل."
            )
        }
    }

    private fun showImage() {
        image.visibility = View.VISIBLE
        card.visibility = View.GONE
        try {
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
            if (bitmap != null) image.setImageBitmap(bitmap) else showCard("مش قادر أفتح الصورة", "")
        } catch (t: Throwable) {
            showCard("مش قادر أفتح الصورة", "")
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

    private fun showCard(heading: String, detail: String) {
        image.visibility = View.GONE
        card.visibility = View.VISIBLE
        cardTitle.text = heading
        val note = card.getChildAt(1) as TextView
        note.text = detail
        note.visibility = if (detail.isBlank()) View.GONE else View.VISIBLE
    }

    private fun buildUi() {
        val stage = FrameLayout(this)
        stage.setBackgroundColor(Color.BLACK)

        image = ImageView(this)
        image.scaleType = ImageView.ScaleType.FIT_CENTER
        image.visibility = View.GONE
        stage.addView(image, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        card = LinearLayout(this)
        card.orientation = LinearLayout.VERTICAL
        card.gravity = Gravity.CENTER
        card.setPadding(dp(56), dp(40), dp(56), dp(40))
        cardTitle = TextView(this)
        cardTitle.setTextColor(Design.TEXT)
        cardTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 30f)
        cardTitle.gravity = Gravity.CENTER
        card.addView(cardTitle)
        val note = TextView(this)
        note.setTextColor(Design.TEXT_DIM)
        note.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
        note.gravity = Gravity.CENTER
        note.setPadding(0, dp(14), 0, 0)
        card.addView(note)
        card.visibility = View.GONE
        stage.addView(card, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        chip = TextView(this)
        chip.setTextColor(Design.TEXT)
        chip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
        chip.setBackgroundColor(0x99000000.toInt())
        chip.setPadding(dp(18), dp(9), dp(18), dp(9))
        val chipParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        chipParams.gravity = Gravity.TOP or Gravity.START
        chipParams.setMargins(dp(24), dp(24), 0, 0)
        stage.addView(chip, chipParams)

        setContentView(stage)
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
