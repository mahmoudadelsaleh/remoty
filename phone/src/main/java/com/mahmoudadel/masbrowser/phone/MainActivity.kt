package com.mahmoudadel.masbrowser.phone

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.json.JSONObject
import java.util.concurrent.Executors

/** The phone half: find the TV, then type, navigate and open pages on it. */
class MainActivity : Activity() {

    private lateinit var prefs: SharedPreferences
    private lateinit var ipField: EditText
    private lateinit var portField: EditText
    private lateinit var statusView: TextView
    private lateinit var textField: EditText
    private lateinit var smartField: EditText
    private lateinit var castStatusView: TextView
    private lateinit var castLinkField: EditText
    private var castHost = ""
    private var castBusy = false

    private val worker = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private var remote: Remote? = null
    private var sending = false
    private lateinit var pager: HorizontalScrollView
    private lateinit var pagerContent: LinearLayout
    private lateinit var quickPageBox: LinearLayout
    private val pills = ArrayList<TextView>()
    private var currentPage = 0
    private var pageWidth = 0
    private var dragFrom = 0f
    private val padRepeat = Handler(Looper.getMainLooper())
    private var repeatTask: Runnable? = null
    private val pageTitles = listOf("التحكم", "مواقع سريعة", "الإرسال")
    private val scanRequest = 21
    private val fileRequest = 22
    private val castRequest = 23
    private val dlnaRequest = 24

    private val sendText = Runnable {
        val target = remote
        val value = textField.text.toString()
        if (target != null && !sending) {
            sending = true
            worker.execute {
                val result = target.control("/text?v=" + Remote.encode(value))
                main.post { sending = false; noteResult(result, "الكتابة") }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = getSharedPreferences("masbrowser_remote", MODE_PRIVATE)
        buildUi()
        val verdict = LicenseHooks.entitlement.check(this)
        if (!verdict.licensed) {
            statusView.text = "التطبيق مش مفعّل: " + verdict.detail
        }
        restore()
        connect(true)
        main.postDelayed(pollState, 800)
        main.postDelayed(castPoll, 2500)
    }

    override fun onDestroy() {
        main.removeCallbacks(pollState)
        main.removeCallbacks(castPoll)
        worker.shutdownNow()
        super.onDestroy()
    }

    // region UI

    private fun buildUi() {
        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setBackgroundColor(Design.BG)
        root.setPadding(dp(18), dp(18), dp(18), 0)

        val header = LinearLayout(this)
        header.orientation = LinearLayout.HORIZONTAL
        header.gravity = Gravity.CENTER_VERTICAL
        header.setPadding(0, 0, 0, dp(12))
        val mark = TextView(this)
        mark.text = "M"
        mark.setTextColor(0xFF06111F.toInt())
        mark.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
        mark.gravity = Gravity.CENTER
        mark.background = Design.surface(this, Design.ACCENT, 12, Design.ACCENT)
        header.addView(mark, LinearLayout.LayoutParams(dp(42), dp(42)))
        val titles = LinearLayout(this)
        titles.orientation = LinearLayout.VERTICAL
        titles.setPadding(dp(12), 0, 0, 0)
        val title = TextView(this)
        title.text = "MasCast"
        title.setTextColor(Design.TEXT)
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 24f)
        titles.addView(title)
        val subtitle = TextView(this)
        subtitle.text = "ماس كاست · ريموت وإرسال للتلفزيون"
        subtitle.setTextColor(Design.TEXT_DIM)
        subtitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        titles.addView(subtitle)
        header.addView(titles, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        root.addView(header)

        statusView = TextView(this)
        statusView.text = "مش متصل"
        statusView.setTextColor(Design.TEXT_DIM)
        statusView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        statusView.setPadding(dp(12), dp(8), dp(12), dp(8))
        statusView.background = Design.surface(this, Design.SURFACE, Design.RADIUS_PILL)
        val statusParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        statusParams.bottomMargin = dp(10)
        root.addView(statusView, statusParams)

        val strip = LinearLayout(this)
        strip.orientation = LinearLayout.HORIZONTAL
        strip.setPadding(0, 0, 0, dp(10))
        pageTitles.forEachIndexed { index, name ->
            val pill = TextView(this)
            pill.text = name
            pill.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            pill.gravity = Gravity.CENTER
            pill.setPadding(dp(10), dp(10), dp(10), dp(10))
            pill.isClickable = true
            pill.setOnClickListener { goToPage(index, true) }
            val params = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            params.marginEnd = dp(8)
            strip.addView(pill, params)
            pills.add(pill)
        }
        root.addView(strip)

        pager = HorizontalScrollView(this)
        pager.isHorizontalScrollBarEnabled = false
        pager.isFillViewport = false
        pagerContent = LinearLayout(this)
        pagerContent.orientation = LinearLayout.HORIZONTAL
        pager.addView(pagerContent, ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT)
        root.addView(pager, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        // Pages sit side by side in the same order as the pills. The content follows the
        // finger, so a pull to the right drags the page that sits on the left into view.
        pagerContent.addView(page(controlPage()))
        pagerContent.addView(page(quickPage()))
        pagerContent.addView(page(filesPage()))

        pager.post { sizePages() }
        pager.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    dragFrom = event.x
                    false
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    val drag = event.x - dragFrom
                    pager.post { settle() }
                    pager.postDelayed({ settle() }, 450)
                    // Endless: a pull past the first or last tab wraps to the other end.
                    if (drag > dp(60) && currentPage == 0) {
                        pager.postDelayed({ goToPage(pageTitles.size - 1, true) }, 60)
                    } else if (drag < -dp(60) && currentPage == pageTitles.size - 1) {
                        pager.postDelayed({ goToPage(0, true) }, 60)
                    }
                    false
                }
                else -> false
            }
        }
        pager.setOnScrollChangeListener { _, scrollX, _, _, _ -> followScroll(scrollX) }
        paintPills()
        setContentView(root)
    }

    private fun page(content: View): ScrollView {
        val scroll = ScrollView(this)
        scroll.isFillViewport = true
        scroll.addView(content, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        return scroll
    }

    private fun sizePages() {
        pageWidth = pager.width
        if (pageWidth <= 0) return
        for (i in 0 until pagerContent.childCount) {
            pagerContent.getChildAt(i).layoutParams = LinearLayout.LayoutParams(pageWidth, ViewGroup.LayoutParams.MATCH_PARENT)
        }
        pagerContent.requestLayout()
        goToPage(currentPage, false)
    }

    private fun settle() {
        if (pageWidth <= 0) return
        val slot = Math.round(pager.scrollX.toFloat() / pageWidth)
        goToPage(slotToTab(slot), true)
    }

    // RTL: the first page sits at the right end, so the scroll slot runs the other way.
    private fun slotToTab(slot: Int): Int =
        (pageTitles.size - 1 - slot).coerceIn(0, pageTitles.size - 1)

    private fun tabToSlot(tab: Int): Int = pageTitles.size - 1 - tab.coerceIn(0, pageTitles.size - 1)

    private fun goToPage(index: Int, smooth: Boolean) {
        currentPage = index.coerceIn(0, pageTitles.size - 1)
        if (pageWidth > 0) {
            val target = tabToSlot(currentPage) * pageWidth
            if (smooth) pager.smoothScrollTo(target, 0) else pager.scrollTo(target, 0)
        }
        paintPills()
        if (currentPage == 1) refreshQuickPage()
        if (currentPage == pageTitles.size - 1) findTv()
    }

    private fun followScroll(scrollX: Int) {
        if (pageWidth <= 0) return
        val tab = slotToTab(Math.round(scrollX.toFloat() / pageWidth))
        if (tab != currentPage) {
            currentPage = tab
            paintPills()
            if (currentPage == 1) refreshQuickPage()
            if (currentPage == pageTitles.size - 1) findTv()
        }
    }

    private fun paintPills() {
        pills.forEachIndexed { index, pill ->
            val active = index == currentPage
            pill.setTextColor(if (active) Color.WHITE else Design.TEXT_DIM)
            pill.background = if (active) Design.surface(this, Design.ACCENT_DEEP, Design.RADIUS_PILL, Design.ACCENT)
            else Design.surface(this, Design.SURFACE, Design.RADIUS_PILL, Design.STROKE)
        }
    }

    private fun controlPage(): View {
        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL

        val connectRow = LinearLayout(this)
        connectRow.orientation = LinearLayout.HORIZONTAL
        connectRow.setPadding(0, 0, 0, dp(4))

        val ipColumn = LinearLayout(this)
        ipColumn.orientation = LinearLayout.VERTICAL
        ipColumn.addView(caption("IP التلفزيون"))
        ipField = field("192.168.1.222", 0)
        ipColumn.addView(ipField, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        portField = field("", dp(96))
        connectRow.addView(ipColumn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        root.addView(connectRow)

        val actions = LinearLayout(this)
        actions.orientation = LinearLayout.HORIZONTAL
        actions.setPadding(0, dp(10), 0, dp(10))
        actions.addView(button("اتصال") { connect(false) }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        actions.addView(button("بحث في الشبكة") { discover() }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        actions.addView(button("امسح QR") { scan() }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        root.addView(actions)

        val favRow = LinearLayout(this)
        favRow.orientation = LinearLayout.HORIZONTAL
        favRow.addView(button("المفضلة على التلفزيون") { showFavorites() }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        favRow.addView(button("حول") { showAbout() }, LinearLayout.LayoutParams(dp(90), ViewGroup.LayoutParams.WRAP_CONTENT))
        root.addView(favRow)

        root.addView(spacer(dp(10)))

        textField = EditText(this)
        textField.hint = "اكتب هنا… الكلام يظهر على التلفزيون"
        textField.setTextColor(Color.WHITE)
        textField.setHintTextColor(0xFF8A93A3.toInt())
        textField.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
        textField.setBackground(Design.surface(this, Design.SURFACE_HIGH, Design.RADIUS_CARD, Design.STROKE))
        textField.setPadding(dp(14), dp(10), dp(14), dp(10))
        textField.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                main.removeCallbacks(sendText)
                main.postDelayed(sendText, 120)
            }
        })
        root.addView(textField, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        root.addView(spacer(dp(12)))

        val reversed = arrowsReversed()
        val upPad = repeatPad("▲") { key("up") }
        upPad.setOnTouchListener { v, event ->
            if (event.pointerCount >= 2) {
                stopPadRepeat()
                key("top")
                true
            } else {
                trackPadRelease(v, event)
                false
            }
        }
        val upRow = LinearLayout(this)
        upRow.orientation = LinearLayout.HORIZONTAL
        upRow.gravity = Gravity.CENTER_HORIZONTAL
        upRow.addView(upPad, padParams())
        root.addView(upRow)

        val midRow = LinearLayout(this)
        midRow.orientation = LinearLayout.HORIZONTAL
        midRow.gravity = Gravity.CENTER_HORIZONTAL
        // The row is forced left-to-right so the physical side of each key is fixed here and
        // does not depend on the app's RTL mirroring. Left key first, right key last.
        midRow.layoutDirection = View.LAYOUT_DIRECTION_LTR
        val leftAction = if (reversed) "right" else "left"
        val rightAction = if (reversed) "left" else "right"
        val leftGlyph = if (leftAction == "left") "\u25C0" else "\u25B6"
        val rightGlyph = if (rightAction == "left") "\u25C0" else "\u25B6"
        midRow.addView(pad(leftGlyph) { key(leftAction) }, padParams())
        midRow.addView(pad("OK") { key("enter") }, padParams())
        midRow.addView(pad(rightGlyph) { key(rightAction) }, padParams())
        root.addView(midRow)

        val downPad = repeatPad("▼") { key("down") }
        downPad.setOnTouchListener { v, event ->
            if (event.pointerCount >= 2) {
                stopPadRepeat()
                key("bottom")
                true
            } else {
                trackPadRelease(v, event)
                false
            }
        }
        val downRow = LinearLayout(this)
        downRow.orientation = LinearLayout.HORIZONTAL
        downRow.gravity = Gravity.CENTER_HORIZONTAL
        downRow.addView(downPad, padParams())
        root.addView(downRow)

        root.addView(spacer(dp(8)))

        val pageRow = LinearLayout(this)
        pageRow.orientation = LinearLayout.HORIZONTAL
        pageRow.gravity = Gravity.CENTER_HORIZONTAL
        pageRow.addView(pagePad("▲ صفحة", { key("pageup") }, { key("top") }))
        pageRow.addView(pagePad("▼ صفحة", { key("pagedown") }, { key("bottom") }))
        root.addView(pageRow)

        val messageRow = LinearLayout(this)
        messageRow.orientation = LinearLayout.HORIZONTAL
        messageRow.setPadding(0, dp(8), 0, 0)
        messageRow.addView(button("رسالة للتلفاز") { showMessageDialog() }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        root.addView(messageRow)

        val arrowsRow = LinearLayout(this)
        arrowsRow.orientation = LinearLayout.HORIZONTAL
        arrowsRow.setPadding(0, dp(8), 0, 0)
        arrowsRow.addView(button(if (reversed) "اتجاه الأسهم: معكوس ✓" else "اتجاه الأسهم: عادي") {
            prefs.edit().putBoolean("reverse_arrows", !reversed).apply()
            recreate()
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        root.addView(arrowsRow)

        root.addView(spacer(dp(10)))

        val navRow = LinearLayout(this)
        navRow.orientation = LinearLayout.HORIZONTAL
        navRow.addView(button("رجوع") { key("back") }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        navRow.addView(button("الرئيسية") { key("home") }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        navRow.addView(button("تحديث") { key("refresh") }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        navRow.addView(button("مؤشر") { key("pointer") }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        root.addView(navRow)

        root.addView(spacer(dp(12)))

        val smartRow = LinearLayout(this)
        smartRow.orientation = LinearLayout.HORIZONTAL
        smartField = field("عنوان موقع، IP:بورت، أو كلام تبحث عنه", 0)
        smartRow.addView(smartField, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        smartRow.addView(button("افتح") { smartOpen() }, LinearLayout.LayoutParams(dp(84), ViewGroup.LayoutParams.WRAP_CONTENT))
        root.addView(smartRow)

        val smartRow2 = LinearLayout(this)
        smartRow2.orientation = LinearLayout.HORIZONTAL
        smartRow2.addView(button("حفظ كرابط سريع") { saveQuickLink() }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        smartRow2.addView(button("خروج") { confirmExit() }, LinearLayout.LayoutParams(dp(84), ViewGroup.LayoutParams.WRAP_CONTENT))
        root.addView(smartRow2)

        root.addView(spacer(dp(18)))
        return root
    }

    private fun quickPage(): View {
        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        quickPageBox = LinearLayout(this)
        quickPageBox.orientation = LinearLayout.VERTICAL
        root.addView(quickPageBox)
        val refresh = button("تحديث من التلفزيون") { refreshQuickPage() }
        val params = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        params.topMargin = dp(10)
        root.addView(refresh, params)
        return root
    }

    private fun filesPage(): View {
        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL

        val title = TextView(this)
        title.text = "إرسال للتلفاز"
        title.setTextColor(Design.TEXT)
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
        root.addView(title)

        castStatusView = TextView(this)
        castStatusView.text = "بدور على التلفزيون على نفس الشبكة…"
        castStatusView.setTextColor(Design.TEXT_DIM)
        castStatusView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        castStatusView.setPadding(dp(4), dp(6), dp(4), dp(14))
        root.addView(castStatusView)

        root.addView(button("اختار صورة أو فيديو أو أغنية") { pickCastFile() },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        root.addView(spacer(dp(10)))

        val linkRow = LinearLayout(this)
        linkRow.orientation = LinearLayout.HORIZONTAL
        castLinkField = field("أو الصق لينك فيديو أو صورة", 0)
        linkRow.addView(castLinkField, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        linkRow.addView(button("اعرض") { sendLinkToTv() }, LinearLayout.LayoutParams(dp(84), ViewGroup.LayoutParams.WRAP_CONTENT))
        root.addView(linkRow)

        root.addView(spacer(dp(16)))
        root.addView(caption("اللي بيتشغل على التلفزيون"))
        val controls = LinearLayout(this)
        controls.orientation = LinearLayout.HORIZONTAL
        controls.addView(button("تشغيل") { castControl("play") }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        controls.addView(button("إيقاف") { castControl("pause") }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        controls.addView(button("اقفل") { castControl("stop") }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        root.addView(controls)

        root.addView(spacer(dp(10)))
        root.addView(button("شاشة تانية على الشبكة (DLNA)") { pickDlnaFile() },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        root.addView(spacer(dp(18)))
        root.addView(caption("تثبيت تطبيق على التلفزيون"))
        root.addView(button("إرسال ملف APK") { pickFile() },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        root.addView(spacer(dp(18)))
        return root
    }

    private fun caption(text: String): TextView {
        val view = TextView(this)
        view.text = text
        view.setTextColor(Design.TEXT_DIM)
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
        view.setPadding(dp(4), 0, dp(4), dp(4))
        return view
    }

    private fun field(hint: String, width: Int): EditText {
        val view = EditText(this)
        view.hint = hint
        view.setSingleLine(true)
        view.setTextColor(Color.WHITE)
        view.setHintTextColor(0xFF8A93A3.toInt())
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
        view.setBackground(Design.surface(this, Design.SURFACE_HIGH, Design.RADIUS_CARD, Design.STROKE))
        view.setPadding(dp(14), dp(10), dp(14), dp(10))
        if (width > 0) view.layoutParams = LinearLayout.LayoutParams(width, ViewGroup.LayoutParams.WRAP_CONTENT)
        return view
    }

    private fun button(label: String, onClick: () -> Unit): Button {
        val view = Button(this)
        view.text = label
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
        view.setTextColor(Design.TEXT)
        view.isAllCaps = false
        view.stateListAnimator = null
        view.background = Design.surface(this, Design.SURFACE, Design.RADIUS_CARD)
        view.setPadding(dp(8), dp(12), dp(8), dp(12))
        view.setOnClickListener { onClick() }
        return view
    }

    private fun pad(label: String, onClick: () -> Unit): TextView {
        val view = TextView(this)
        view.text = label
        view.setTextColor(Design.TEXT)
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, 21f)
        view.gravity = Gravity.CENTER
        view.background = Design.surface(this, Design.SURFACE_HIGH, Design.RADIUS_CARD)
        view.isClickable = true
        view.setOnClickListener { onClick() }
        return view
    }

    private fun padParams(): LinearLayout.LayoutParams {
        val params = LinearLayout.LayoutParams(dp(84), dp(62))
        params.marginStart = dp(5)
        params.marginEnd = dp(5)
        return params
    }

    private fun arrowsReversed(): Boolean = prefs.getBoolean("reverse_arrows", true)

    /** A short message that takes over the TV screen. */
    private fun showMessageDialog() {
        if (remote == null) {
            status("اتصل بالتلفزيون الأول")
            return
        }
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        box.setPadding(dp(16), dp(10), dp(16), dp(10))
        val field = EditText(this)
        field.setText(prefs.getString("last_message", ""))
        field.setHint("اكتب رسالة قصيرة للتلفاز")
        field.setTextColor(Design.TEXT)
        field.setHintTextColor(Design.TEXT_DIM)
        field.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
        field.minLines = 2
        field.background = Design.surface(this, Design.SURFACE_HIGH, Design.RADIUS_CARD, Design.STROKE)
        field.setPadding(dp(14), dp(12), dp(14), dp(12))
        box.addView(field, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        val actions = LinearLayout(this)
        actions.orientation = LinearLayout.HORIZONTAL
        actions.setPadding(0, dp(10), 0, 0)
        actions.addView(small("أرسل", Design.ACCENT) {
            val text = field.text.toString().trim()
            if (text.isEmpty()) {
                status("اكتب الرسالة الأول")
            } else {
                prefs.edit().putString("last_message", text).apply()
                sendMessage("/message?v=" + Remote.encode(text), "الرسالة وصلت التلفزيون")
            }
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        actions.addView(small("اقفل الشاشة", Design.TEXT) {
            sendMessage("/message/close", "قفلت الرسالة")
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        box.addView(actions)

        val dialog = AlertDialog.Builder(this)
            .setTitle("رسالة للتلفاز")
            .setView(box)
            .setNegativeButton("إلغاء", null)
            .create()
        dialog.show()
    }

    private fun sendMessage(path: String, done: String) {
        val target = remote
        if (target == null) {
            status("اتصل بالتلفزيون الأول")
            return
        }
        worker.execute {
            val result = target.control(path)
            main.post {
                if (result == null) status("التلفزيون مش واصل") else status(done)
            }
        }
    }

    /** A pad that repeats while held: one press, then 400ms, then every 80ms. */
    private fun repeatPad(label: String, action: () -> Unit): TextView {
        val view = pad(label, action)
        view.setOnLongClickListener {
            startPadRepeat(action)
            true
        }
        return view
    }

    private fun startPadRepeat(action: () -> Unit) {
        stopPadRepeat()
        val task = object : Runnable {
            override fun run() {
                action()
                padRepeat.postDelayed(this, 80)
            }
        }
        repeatTask = task
        padRepeat.postDelayed(task, 400)
    }

    private fun stopPadRepeat() {
        repeatTask?.let { padRepeat.removeCallbacks(it) }
        repeatTask = null
    }

    private fun trackPadRelease(view: View, event: MotionEvent) {
        if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
            stopPadRepeat()
        }
    }

    /** Page up / page down, with a long press for the very top or bottom. */
    private fun pagePad(label: String, action: () -> Unit, jump: () -> Unit): TextView {
        val view = pad(label, action)
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
        view.setOnLongClickListener {
            jump()
            true
        }
        val params = LinearLayout.LayoutParams(dp(150), dp(52))
        params.marginStart = dp(5)
        params.marginEnd = dp(5)
        view.layoutParams = params
        return view
    }

    private fun spacer(height: Int): View {
        val view = View(this)
        view.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, height)
        return view
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    // endregion

    // region actions

    private fun restore() {
        ipField.setText(prefs.getString("ip", ""))
        portField.setText(prefs.getString("port", Wire.CONTROL_PORT.toString()))
    }

    private fun connect(silent: Boolean) {
        val ip = Digits.latin(ipField.text.toString().trim())
        val port = Digits.digitsOnly(portField.text.toString()).toIntOrNull() ?: Wire.CONTROL_PORT
        // Write the Latin form back so what he sees is what the TV sees.
        if (ipField.text.toString() != ip) ipField.setText(ip)
        if (portField.text.toString() != port.toString()) portField.setText(port.toString())
        if (ip.isEmpty()) {
            if (!silent) status("اكتب IP التلفزيون أو اضغط بحث في الشبكة")
            return
        }
        val target = Remote(ip, port)
        remote = target
        prefs.edit().putString("ip", ip).putString("port", port.toString()).apply()
        worker.execute {
            val state = target.control("/status")
            main.post {
                if (state == null) {
                    status("مش لاقي التلفزيون على " + ip + ":" + port)
                } else if (state.optString("error") == "blocked") {
                    status("التلفزيون فصل التحكم. من القائمة على التلفزيون: «اسمح للكل تاني»")
                } else {
                    status("متصل بالتلفزيون")
                }
            }
        }
    }

    private fun scan() {
        startActivityForResult(Intent(this, ScanActivity::class.java), scanRequest)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == fileRequest && resultCode == RESULT_OK) {
            val uri = data?.data
            if (uri != null) askPasswordThenSend(uri)
            return
        }
        if (requestCode == dlnaRequest && resultCode == RESULT_OK) {
            val uri = data?.data
            if (uri != null) sendViaDlna(uri)
            return
        }
        if (requestCode == castRequest && resultCode == RESULT_OK) {
            val uri = data?.data
            if (uri != null) sendToTv(uri)
            return
        }
        if (requestCode == scanRequest && resultCode == RESULT_OK) {
            val payload = data?.getStringExtra(ScanActivity.EXTRA_PAYLOAD) ?: return
            applyPayload(payload)
        }
    }

    private fun applyPayload(payload: String) {
        val match = Regex("^(?:masbrowser|http)://([^:/\\s]+):(\\d+)").find(Digits.latin(payload.trim()))
        if (match == null) {
            status("الـ QR ده مش بتاع Mas Browser")
            return
        }
        ipField.setText(match.groupValues[1])
        portField.setText(match.groupValues[2])
        status("اتقري الـ QR — بجرب الاتصال…")
        connect(false)
    }

    private fun discover() {
        status("بيدوّر على التلفزيون…")
        Finder.browse(this) { host, port ->
            main.post {
                ipField.setText(host)
                portField.setText(port.toString())
                status("لقيت التلفزيون على " + host)
                connect(true)
            }
        }
        worker.execute {
            Finder.sweep { host, port ->
                main.post {
                    if (ipField.text.toString().trim().isEmpty()) {
                        ipField.setText(host)
                        portField.setText(port.toString())
                        status("لقيت التلفزيون على " + host)
                        connect(true)
                    }
                }
            }
        }
    }

    private fun key(name: String) {
        val target = remote ?: return
        worker.execute {
            val result = target.control("/key/" + name)
            main.post { noteResult(result, "الأمر") }
        }
    }

    private fun showAbout() {
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        box.gravity = Gravity.CENTER_HORIZONTAL
        box.setPadding(dp(20), dp(16), dp(20), dp(16))

        val avatar = ImageView(this)
        val bitmap = Avatar.circular(this, R.drawable.mas_about, dp(92))
        if (bitmap != null) avatar.setImageBitmap(bitmap)
        box.addView(avatar, LinearLayout.LayoutParams(dp(92), dp(92)))

        val name = TextView(this)
        name.text = "محمود عادل"
        name.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
        name.setPadding(0, dp(10), 0, 0)
        box.addView(name)

        val latin = TextView(this)
        latin.text = "Mahmoud Adel"
        latin.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        box.addView(latin)

        val version = TextView(this)
        version.text = "Mas Browser — الإصدار " + Wire.APP_VERSION
        version.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        version.setPadding(0, dp(8), 0, 0)
        box.addView(version)

        val line = TextView(this)
        line.text = "ريموت المتصفح: كتابة وأسهم وفتح المواقع على التلفزيون."
        line.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        line.setPadding(0, dp(6), 0, 0)
        box.addView(line)

        val code = TextView(this)
        code.text = "كود الجهاز: " + License.deviceCode(this)
        code.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        code.setPadding(0, dp(10), 0, 0)
        box.addView(code)

        AlertDialog.Builder(this)
            .setTitle("حول التطبيق")
            .setView(box)
            .setPositiveButton("قفل", null)
            .show()
    }

    private fun showFavorites() {
        val target = remote
        if (target == null) {
            status("اتصل بالتلفزيون الأول")
            return
        }
        status("بجيب المفضلة…")
        worker.execute {
            val json = target.control("/fav")
            val items = ArrayList<Pair<String, String>>()
            val array = json?.optJSONArray("items")
            if (array != null) {
                for (i in 0 until array.length()) {
                    val o = array.optJSONObject(i) ?: continue
                    val url = o.optString("u", "")
                    if (url.isEmpty()) continue
                    items.add(Pair(o.optString("t", url), url))
                }
            }
            main.post {
                if (items.isEmpty()) {
                    status("مفيش مفضلة على التلفزيون لسه")
                } else {
                    showFavDialog(items)
                }
            }
        }
    }

    private fun showFavDialog(items: List<Pair<String, String>>) {
        val labels = items.map { it.first }.toTypedArray()
        val dialog = AlertDialog.Builder(this)
            .setTitle("المفضلة — اضغط للفتح، اضغط مطوّل للتعديل")
            .setItems(labels) { _, which -> openOnTv(items[which].second) }
            .setNegativeButton("قفل", null)
            .create()
        dialog.setOnShowListener {
            dialog.listView.setOnItemLongClickListener { _, _, position, _ ->
                favActions(items[position])
                true
            }
        }
        dialog.show()
    }

    private fun favActions(item: Pair<String, String>) {
        val options = arrayOf("افتح على التلفزيون", "تعديل الاسم أو الرابط", "طلّعه فوق", "نزّله تحت", "احذفه")
        AlertDialog.Builder(this)
            .setTitle(item.first)
            .setItems(options) { _, which ->
                when (which) {
                    0 -> openOnTv(item.second)
                    1 -> editFavorite(item)
                    2 -> moveFavorite(item.second, -1)
                    3 -> moveFavorite(item.second, 1)
                    else -> removeFavorite(item.second)
                }
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    private fun openOnTv(url: String) {
        val target = remote ?: return
        worker.execute {
            val result = target.control("/url?v=" + Remote.encode(url))
            main.post { noteResult(result, "فتح الموقع") }
        }
    }

    private fun editFavorite(item: Pair<String, String>) {
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        box.setPadding(dp(16), dp(8), dp(16), dp(8))
        val titleField = EditText(this)
        titleField.setText(item.first)
        titleField.hint = "الاسم"
        val urlField = EditText(this)
        urlField.setText(item.second)
        urlField.hint = "الرابط"
        box.addView(titleField)
        box.addView(urlField)
        AlertDialog.Builder(this)
            .setTitle("تعديل المفضلة")
            .setView(box)
            .setPositiveButton("حفظ") { _, _ ->
                val target = remote
                val url = urlField.text.toString().trim()
                if (target != null && url.isNotEmpty()) {
                    val title = titleField.text.toString()
                    val old = item.second
                    worker.execute {
                        val result = target.control("/fav/save?old=" + Remote.encode(old) + "&t=" + Remote.encode(title) + "&u=" + Remote.encode(url))
                        main.post { noteResult(result, "حفظ المفضلة") }
                    }
                }
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    private fun removeFavorite(url: String) {
        val target = remote ?: return
        worker.execute {
            val result = target.control("/fav/delete?u=" + Remote.encode(url))
            main.post { noteResult(result, "حذف المفضلة") }
        }
    }

    private fun moveFavorite(url: String, delta: Int) {
        val target = remote ?: return
        worker.execute {
            val result = target.control("/fav/move?u=" + Remote.encode(url) + "&d=" + delta)
            main.post { noteResult(result, "ترتيب المفضلة") }
        }
    }

    private fun smartOpen() {
        val target = remote
        if (target == null) {
            status("اتصل بالتلفزيون الأول")
            return
        }
        val raw = Digits.latin(smartField.text.toString().trim())
        if (raw.isEmpty()) {
            status("اكتب عنوان أو كلام تبحث عنه")
            return
        }
        status(if (looksLikeAddress(raw)) "بفتح على التلفزيون…" else "ببحث على التلفزيون…")
        worker.execute {
            // The TV applies the same rule as its own address bar, so the two always agree.
            val result = target.control("/url?v=" + Remote.encode(raw))
            main.post { noteResult(result, "الأمر") }
        }
    }

    private fun looksLikeAddress(text: String): Boolean {
        if (text.contains(" ")) return false
        if (text.startsWith("http://") || text.startsWith("https://")) return true
        val hostPart = text.substringBefore('/')
        if (hostPart.isEmpty()) return false
        val host = hostPart.substringBefore(':')
        if (isIpAddress(host)) return true
        if (hostPart.contains(':') && hostPart.substringAfter(':').toIntOrNull() != null) return true
        return host.contains(".") && !host.startsWith(".") && !host.endsWith(".")
    }

    private fun isIpAddress(host: String): Boolean {
        val parts = host.split(".")
        if (parts.size != 4) return false
        for (part in parts) {
            val value = part.toIntOrNull() ?: return false
            if (value < 0 || value > 255) return false
        }
        return true
    }

    private fun saveQuickLink() {
        val target = remote
        if (target == null) {
            status("اتصل بالتلفزيون الأول")
            return
        }
        val raw = Digits.latin(smartField.text.toString().trim())
        if (raw.isEmpty()) {
            status("اكتب عنوان الأول وبعدين احفظه")
            return
        }
        worker.execute {
            val result = target.control("/quick/save?v=" + Remote.encode(raw) + "&t=" + Remote.encode(raw))
            main.post {
                if (result == null) {
                    status("مش واصل — التلفزيون مقفول أو الشبكة اتقطعت")
                } else if (result.optString("error") == "blocked") {
                    status("التلفزيون فصل التحكم. من القائمة على التلفزيون: «اسمح للكل تاني»")
                } else {
                    status("اتحفظ كرابط سريع على الرئيسية")
                }
            }
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        // Back never leaves the app: the exit button is the only way out.
        status("رجوع مش بيقفل التطبيق — للخروج استخدم زرار «خروج»")
    }

    private fun confirmExit() {
        AlertDialog.Builder(this)
            .setTitle("تقفل التطبيق؟")
            .setMessage("التحكم في التلفزيون هيقف لحد ما تفتحه تاني.")
            .setPositiveButton("خروج") { _, _ -> finish() }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    private fun noteResult(result: JSONObject?, what: String) {
        if (result == null) {
            status(what + " مش واصل — التلفزيون مقفول أو الشبكة اتقطعت")
        } else if (result.optString("error") == "blocked") {
            status("التلفزيون فصل التحكم. من القائمة على التلفزيون: «اسمح للكل تاني»")
        }
    }

    // region quick links editor (add, rename, reorder, delete)

    private fun refreshQuickPage() {
        val target = remote
        if (target == null) {
            quickPageBox.removeAllViews()
            val off = TextView(this)
            off.text = "اتصل بالتلفزيون الأول — الصفحة دي بتقرا المواقع السريعة من عليه."
            off.setTextColor(Design.TEXT_DIM)
            off.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            quickPageBox.addView(off)
            return
        }
        worker.execute {
            val json = target.control("/quick")
            val items = ArrayList<Pair<String, String>>()
            val array = json?.optJSONArray("items")
            if (array != null) {
                for (i in 0 until array.length()) {
                    val o = array.optJSONObject(i) ?: continue
                    val url = o.optString("u", "")
                    if (url.isEmpty()) continue
                    items.add(Pair(o.optString("t", url), url))
                }
            }
            main.post { fillQuickPage(items) }
        }
    }

    private fun fillQuickPage(items: List<Pair<String, String>>) {
        val box = quickPageBox
        box.removeAllViews()

        if (items.isEmpty()) {
            val empty = TextView(this)
            empty.text = "مفيش روابط سريعة لسه — ضيف واحد من تحت."
            empty.setTextColor(Design.TEXT_DIM)
            empty.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            empty.setPadding(0, 0, 0, dp(10))
            box.addView(empty)
        }

        items.forEachIndexed { index, pair ->
            val card = LinearLayout(this)
            card.orientation = LinearLayout.VERTICAL
            card.background = Design.surface(this, Design.SURFACE)
            card.setPadding(dp(12), dp(10), dp(12), dp(10))

            val name = TextView(this)
            name.text = (index + 1).toString() + " · " + pair.first
            name.setTextColor(Design.TEXT)
            name.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            card.addView(name)

            val url = TextView(this)
            url.text = pair.second
            url.setTextColor(Design.TEXT_DIM)
            url.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            card.addView(url)

            val actions = LinearLayout(this)
            actions.orientation = LinearLayout.HORIZONTAL
            actions.setPadding(0, dp(8), 0, 0)
            actions.addView(small("➡", Design.ACCENT) { quickOp("/quick/move?i=" + index + "&d=-1") }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            actions.addView(small("⬅", Design.ACCENT) { quickOp("/quick/move?i=" + index + "&d=1") }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            actions.addView(small("✎ تعديل", Design.TEXT) { editQuick(index, pair) }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            actions.addView(small("✕ حذف", Design.DANGER) { quickOp("/quick/delete?i=" + index) }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            card.addView(actions)

            val params = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            params.bottomMargin = dp(8)
            box.addView(card, params)
        }

        val addLabel = TextView(this)
        addLabel.text = "＋ إضافة رابط سريع"
        addLabel.setTextColor(Design.TEXT)
        addLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
        addLabel.setPadding(0, dp(12), 0, dp(6))
        box.addView(addLabel)

        val nameField = field("الاسم", 0)
        box.addView(nameField, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        val urlField = field("الرابط مثل google.com", 0)
        box.addView(urlField, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        val addRow = LinearLayout(this)
        addRow.orientation = LinearLayout.HORIZONTAL
        addRow.setPadding(0, dp(8), 0, 0)
        addRow.addView(button("إضافة للتلفزيون") {
            val url = urlField.text.toString().trim()
            if (url.isEmpty()) {
                status("اكتب الرابط الأول")
            } else {
                quickOp("/quick/save?t=" + Remote.encode(nameField.text.toString()) + "&u=" + Remote.encode(url))
            }
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        box.addView(addRow)
    }

    private fun small(label: String, color: Int, onClick: () -> Unit): TextView {
        val view = TextView(this)
        view.text = label
        view.setTextColor(color)
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        view.gravity = Gravity.CENTER
        view.setPadding(dp(4), dp(10), dp(4), dp(10))
        view.background = Design.surface(this, Design.SURFACE_HIGH, Design.RADIUS_CARD)
        view.isClickable = true
        view.setOnClickListener { onClick() }
        return view
    }

    private fun quickOp(path: String) {
        val target = remote
        if (target == null) {
            status("اتصل بالتلفزيون الأول")
            return
        }
        worker.execute {
            val result = target.control(path)
            main.post {
                if (result == null) status("التلفزيون مش واصل") else refreshQuickPage()
            }
        }
    }

    private fun editQuick(index: Int, pair: Pair<String, String>) {
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        box.setPadding(dp(16), dp(8), dp(16), dp(8))
        val nameField = field("الاسم", 0)
        nameField.setText(pair.first)
        box.addView(nameField, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        val urlField = field("الرابط", 0)
        urlField.setText(pair.second)
        box.addView(urlField, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        AlertDialog.Builder(this)
            .setTitle("تعديل " + (index + 1).toString())
            .setView(box)
            .setPositiveButton("حفظ") { _, _ ->
                val url = urlField.text.toString().trim()
                if (url.isEmpty()) {
                    status("الرابط فاضي")
                } else {
                    quickOp("/quick/save?i=" + index + "&t=" + Remote.encode(nameField.text.toString()) + "&u=" + Remote.encode(url))
                }
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    private fun status(text: String) {
        statusView.text = text
        statusView.setTextColor(
            when {
                text.startsWith("متصل") || text.startsWith("تم") -> Design.SUCCESS
                text.contains("غلط") || text.contains("مش واصل") -> Design.DANGER
                else -> Design.TEXT_DIM
            }
        )
    }

    // region sending to the TV

    /** A file name or a link stays in its own order inside an Arabic sentence. */
    private fun ltr(text: String): String = "\u2066" + text + "\u2069"

    private fun castStatus(text: String) {
        if (!::castStatusView.isInitialized) return
        castStatusView.text = text
        castStatusView.setTextColor(
            when {
                text.startsWith("✓") -> Design.SUCCESS
                text.contains("مش") || text.contains("لازم") || text.contains("رفض") -> Design.DANGER
                else -> Design.TEXT_DIM
            }
        )
    }

    /** The TV is found the same way the remote finds it: mDNS first, then the network itself. */
    private fun findTv(then: ((String) -> Unit)? = null) {
        val typed = Digits.latin(ipField.text.toString().trim())
        if (typed.isNotEmpty()) {
            castHost = typed
            castStatus("التلفزيون جاهز")
            then?.invoke(typed)
            return
        }
        val saved = prefs.getString("cast_host", "") ?: ""
        if (saved.isNotEmpty()) {
            castHost = saved
            castStatus("التلفزيون جاهز")
            then?.invoke(saved)
            return
        }
        castStatus("بدور على التلفزيون على نفس الشبكة…")
        Finder.browse(this) { host, _ ->
            main.post { if (castHost.isEmpty()) { useTv(host); then?.invoke(host) } }
        }
        worker.execute {
            Finder.sweep { host, _ ->
                main.post { if (castHost.isEmpty()) { useTv(host); then?.invoke(host) } }
            }
        }
    }

    private fun useTv(host: String) {
        castHost = host
        prefs.edit().putString("cast_host", host).apply()
        if (ipField.text.toString().trim().isEmpty()) {
            ipField.setText(host)
            connect(true)
        }
        castStatus("لقيت التلفزيون — جاهز للإرسال")
    }

    private fun tvHost(): String {
        if (castHost.isNotEmpty()) return castHost
        val typed = Digits.latin(ipField.text.toString().trim())
        if (typed.isNotEmpty()) castHost = typed
        return castHost
    }

    private fun pickCastFile() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT)
        intent.addCategory(Intent.CATEGORY_OPENABLE)
        intent.type = "*/*"
        startActivityForResult(intent, castRequest)
    }

    private fun sendToTv(uri: android.net.Uri) {
        val host = tvHost()
        if (host.isEmpty()) {
            castStatus("مش لاقي التلفزيون — بجرب أدوّر تاني")
            findTv { found -> sendToTv(uri) }
            return
        }
        val name = CastSender.nameOf(this, uri)
        val mime = contentResolver.getType(uri) ?: ""
        val kind = CastSender.kindOf(name, mime)
        castBusy = true
        castStatus("ببعت " + ltr(name) + "…")
        worker.execute {
            val reply = CastSender.sendFile(this, host, uri, name, kind) { percent ->
                main.post { castStatus("ببعت " + ltr(name) + " — " + percent + "%") }
            }
            main.post {
                castBusy = false
                reportCast(reply, name)
                main.postDelayed({ refreshCastState() }, 900)
            }
        }
    }

    private fun sendLinkToTv() {
        val raw = Digits.latin(castLinkField.text.toString().trim())
        if (raw.isEmpty()) {
            castStatus("الصق اللينك الأول")
            return
        }
        val url = if (raw.startsWith("http://") || raw.startsWith("https://")) raw else "https://" + raw
        val host = tvHost()
        if (host.isEmpty()) {
            castStatus("مش لاقي التلفزيون — بجرب أدوّر تاني")
            findTv { sendLinkToTv() }
            return
        }
        castBusy = true
        castStatus("ببعت اللينك للتلفزيون…")
        worker.execute {
            val reply = CastSender.sendLink(this, host, url, "")
            main.post {
                castBusy = false
                reportCast(reply, url.substringAfterLast('/').ifBlank { "اللينك" })
                main.postDelayed({ refreshCastState() }, 900)
            }
        }
    }

    private fun pickDlnaFile() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT)
        intent.addCategory(Intent.CATEGORY_OPENABLE)
        intent.type = "*/*"
        startActivityForResult(intent, dlnaRequest)
    }

    private fun sendViaDlna(uri: android.net.Uri) {
        castBusy = true
        castStatus("بدور على شاشات DLNA على الشبكة…")
        val name = CastSender.nameOf(this, uri)
        val mime = contentResolver.getType(uri) ?: "video/mp4"
        val size = CastSender.sizeOf(this, uri)
        worker.execute {
            val renderers = Dlna.discover(4000)
            main.post {
                castBusy = false
                when {
                    renderers.isEmpty() -> castStatus("مفيش شاشة DLNA على الشبكة")
                    renderers.size == 1 -> playDlna(renderers[0], uri, name, mime, size)
                    else -> {
                        val names = renderers.map { it.name }.toTypedArray()
                        AlertDialog.Builder(this)
                            .setTitle("اختار الشاشة")
                            .setItems(names) { _, which -> playDlna(renderers[which], uri, name, mime, size) }
                            .setNegativeButton("إلغاء", null)
                            .show()
                    }
                }
            }
        }
    }

    private fun playDlna(renderer: Dlna.Renderer, uri: android.net.Uri, name: String, mime: String, size: Long) {
        castBusy = true
        castStatus("ببعت لـ " + renderer.name + "…")
        worker.execute {
            val url = MediaServer.offer(this, uri, size, mime, name)
            val ok = if (url == null) false else Dlna.play(renderer, url, name, mime)
            main.post {
                castBusy = false
                if (ok) castStatus("✓ بيتعرض على: " + renderer.name)
                else castStatus("الشاشة دي مش قادرة تشغيل الملف ده")
            }
        }
    }

    private fun castControl(action: String) {
        val host = tvHost()
        if (host.isEmpty()) {
            castStatus("مش لاقي التلفزيون")
            return
        }
        worker.execute {
            val reply = CastSender.control(this, host, action)
            main.post {
                when {
                    reply.ok -> castStatus(
                        when (action) {
                            "pause" -> "وقفت التشغيل"
                            "stop" -> "قفلت شاشة التلفزيون"
                            else -> "شغلت"
                        }
                    )
                    reply.trust -> castStatus("التلفزيون لازم يوافق على التليفون الأول — افتح تطبيق التلفزيون واضغط «أسمح»")
                    else -> castStatus("التلفزيون مش مستجيب")
                }
                main.postDelayed({ refreshCastState() }, 700)
            }
        }
    }

    private fun askNotifications() {
        if (android.os.Build.VERSION.SDK_INT < 33) return
        try {
            if (checkSelfPermission("android.permission.POST_NOTIFICATIONS") != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                requestPermissions(arrayOf("android.permission.POST_NOTIFICATIONS"), 31)
            }
        } catch (t: Throwable) {
        }
    }

    private fun reportCast(reply: CastSender.Reply, name: String) {
        if (reply.ok) {
            CastNotification.show(this, name, tvHost(), CastSender.kindOf(name, ""))
            askNotifications()
        }
        when {
            reply.ok && reply.shown == "screen" -> castStatus("✓ بيتعرض على التلفزيون: " + ltr(name))
            reply.ok && reply.shown == "background" ->
                castStatus("وصل التلفزيون — هيتشغل أول ما تفتح تطبيق التلفزيون")
            reply.ok -> castStatus("✓ اتبعت للتلفزيون: " + ltr(name))
            reply.trust ->
                castStatus("أول مرة: التلفزيون بيسأل عن التليفون. افتح تطبيق التلفزيون واضغط «أسمح»، وبعدها ابعت تاني")
            reply.code == 413 -> castStatus("الملف كبير أوي على التلفزيون")
            reply.code == 0 -> castStatus("مش واصل للتلفزيون — اتأكد إن الاتنين على نفس الواي فاي")
            else -> castStatus("التلفزيون رفض الطلب (" + reply.code + ")")
        }
    }

    private fun refreshCastState() {
        val host = tvHost()
        if (host.isEmpty() || castBusy) return
        worker.execute {
            val state = CastSender.state(this, host)
            main.post {
                if (castBusy) return@post
                val active = state?.optBoolean("active") ?: false
                if (active) {
                    val title = state?.optString("title") ?: ""
                    val playing = state?.optBoolean("playing") ?: false
                    castStatus((if (playing) "شغال على التلفزيون: " else "متوقف على التلفزيون: ") + ltr(title))
                }
            }
        }
    }

    private val castPoll = object : Runnable {
        override fun run() {
            if (currentPage == pageTitles.size - 1) refreshCastState()
            main.postDelayed(this, 5000)
        }
    }

    // endregion

    // region send a file to the TV

    private fun pickFile() {
        if (remote == null) {
            status("اتصل بالتلفزيون الأول")
            return
        }
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT)
        intent.addCategory(Intent.CATEGORY_OPENABLE)
        intent.type = "*/*"
        startActivityForResult(intent, fileRequest)
    }

    private fun askPasswordThenSend(uri: android.net.Uri) {
        val name = displayName(uri)
        val box = EditText(this)
        box.hint = "باسورد النقل — موجود على شاشة التلفزيون"
        box.setSingleLine(true)
        box.setTextColor(Design.TEXT)
        box.setHintTextColor(Design.TEXT_DIM)
        box.inputType = android.text.InputType.TYPE_CLASS_NUMBER
        box.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
        AlertDialog.Builder(this)
            .setTitle("إرسال ملف للتلفزيون")
            .setMessage(name)
            .setView(box)
            .setPositiveButton("ارسل") { _, _ -> upload(uri, name, Digits.latin(box.text.toString()).trim()) }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    private fun displayName(uri: android.net.Uri): String {
        var name = ""
        try {
            contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                val index = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                if (index >= 0 && cursor.moveToFirst()) name = cursor.getString(index) ?: ""
            }
        } catch (ignored: Exception) {
        }
        val clean = name.trim()
        // Some pickers hand back a cut name like "d.apk"; the TV would then store junk.
        if (clean.length >= 6 && clean.contains('.')) return clean
        val stamp = java.text.SimpleDateFormat("yyyyMMdd-HHmm", java.util.Locale.US).format(java.util.Date())
        return "mas-app-" + stamp + ".apk"
    }

    private fun upload(uri: android.net.Uri, name: String, password: String) {
        val host = ipField.text.toString().trim()
        if (host.isEmpty()) {
            status("اكتب IP التلفزيون الأول")
            return
        }
        status("جاري إرسال " + name + "…")
        worker.execute {
            var message = "الإرسال فشل"
            try {
                val input = contentResolver.openInputStream(uri)
                if (input == null) {
                    main.post { status("مش قادر أقرا الملف") }
                    return@execute
                }
                val bytes = input.use { it.readBytes() }
                val url = java.net.URL("http://" + host + ":47821/install")
                val conn = url.openConnection() as java.net.HttpURLConnection
                conn.requestMethod = "POST"
                conn.doOutput = true
                conn.connectTimeout = 8000
                conn.readTimeout = 120000
                conn.setFixedLengthStreamingMode(bytes.size)
                conn.setRequestProperty("X-Password", password)
                conn.setRequestProperty("X-File-Name", java.net.URLEncoder.encode(name, "UTF-8"))
                conn.setRequestProperty("Content-Type", "application/octet-stream")
                conn.outputStream.use { it.write(bytes) }
                val code = conn.responseCode
                val body = (if (code in 200..299) conn.inputStream else conn.errorStream)?.bufferedReader()?.use { it.readText() } ?: ""
                message = when {
                    code in 200..299 -> "تم الإرسال — التلفزيون هيطلب تثبيت لو الملف APK"
                    code == 403 -> "الباسورد غلط — شوف الباسورد على شاشة التلفزيون"
                    code == 413 -> "الملف كبير أوي (الحد 300 ميجا)"
                    else -> "التلفزيون رفض الملف (" + code + ") " + body.take(80)
                }
                conn.disconnect()
            } catch (e: Exception) {
                message = "الإرسال فشل: " + (e.message ?: "خطأ شبكة")
            }
            main.post { status(message) }
        }
    }

    private val pollState = object : Runnable {
        override fun run() {
            val target = remote
            if (target != null) {
                worker.execute {
                    val state = target.control("/status")
                    if (state != null && state.optString("error") != "pin") {
                        val title = state.optString("title").ifBlank { state.optString("url") }
                        main.post { status("متصل بالتلفزيون") }
                    }
                }
            }
            main.postDelayed(this, 2500)
        }
    }

    // endregion
}
