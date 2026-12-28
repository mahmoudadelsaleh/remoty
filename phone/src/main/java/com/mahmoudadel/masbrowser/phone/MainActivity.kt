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
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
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

    private val worker = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private var remote: Remote? = null
    private var sending = false
    private val scanRequest = 21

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
    }

    override fun onDestroy() {
        main.removeCallbacks(pollState)
        worker.shutdownNow()
        super.onDestroy()
    }

    // region UI

    private fun buildUi() {
        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setBackgroundColor(0xFF0B0F14.toInt())
        root.setPadding(dp(18), dp(22), dp(18), dp(22))

        val title = TextView(this)
        title.text = "Mas Browser"
        title.setTextColor(Color.WHITE)
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 26f)
        root.addView(title)

        val subtitle = TextView(this)
        subtitle.text = "ريموت التلفزيون — نفس شبكة الواي فاي"
        subtitle.setTextColor(0xFF8A93A3.toInt())
        subtitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        subtitle.setPadding(0, 0, 0, dp(14))
        root.addView(subtitle)

        val connectRow = LinearLayout(this)
        connectRow.orientation = LinearLayout.HORIZONTAL
        ipField = field("IP التلفزيون", 0)
        portField = field("البورت", dp(96))
        connectRow.addView(ipField, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        connectRow.addView(portField, LinearLayout.LayoutParams(dp(96), ViewGroup.LayoutParams.WRAP_CONTENT))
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

        statusView = TextView(this)
        statusView.text = "مش متصل"
        statusView.setTextColor(0xFFB9C4D4.toInt())
        statusView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        statusView.setPadding(0, 0, 0, dp(14))
        root.addView(statusView)

        textField = EditText(this)
        textField.hint = "اكتب هنا… الكلام يظهر على التلفزيون"
        textField.setTextColor(Color.WHITE)
        textField.setHintTextColor(0xFF8A93A3.toInt())
        textField.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
        textField.setBackgroundColor(0xFF151C26.toInt())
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

        val upRow = LinearLayout(this)
        upRow.orientation = LinearLayout.HORIZONTAL
        upRow.gravity = Gravity.CENTER_HORIZONTAL
        upRow.addView(pad("▲") { key("up") }, padParams())
        root.addView(upRow)

        val midRow = LinearLayout(this)
        midRow.orientation = LinearLayout.HORIZONTAL
        midRow.gravity = Gravity.CENTER_HORIZONTAL
        midRow.addView(pad("◀") { key("left") }, padParams())
        midRow.addView(pad("OK") { key("enter") }, padParams())
        midRow.addView(pad("▶") { key("right") }, padParams())
        root.addView(midRow)

        val downRow = LinearLayout(this)
        downRow.orientation = LinearLayout.HORIZONTAL
        downRow.gravity = Gravity.CENTER_HORIZONTAL
        downRow.addView(pad("▼") { key("down") }, padParams())
        root.addView(downRow)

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

        val hint = TextView(this)
        hint.text = "لو الشاشة بتاعة التلفزيون بتقول \"اضغط على خانة الكتابة\"، اضغط عليها بالريموت الأول وبعدين اكتب من هنا."
        hint.setTextColor(0xFF6F7A8A.toInt())
        hint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        hint.setPadding(0, dp(14), 0, 0)
        root.addView(hint)

        val scroll = ScrollView(this)
        scroll.addView(root)
        setContentView(scroll)
    }

    private fun field(hint: String, width: Int): EditText {
        val view = EditText(this)
        view.hint = hint
        view.setSingleLine(true)
        view.setTextColor(Color.WHITE)
        view.setHintTextColor(0xFF8A93A3.toInt())
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
        view.setBackgroundColor(0xFF151C26.toInt())
        view.setPadding(dp(12), dp(10), dp(12), dp(10))
        if (width > 0) view.layoutParams = LinearLayout.LayoutParams(width, ViewGroup.LayoutParams.WRAP_CONTENT)
        return view
    }

    private fun button(label: String, onClick: () -> Unit): Button {
        val view = Button(this)
        view.text = label
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
        view.setOnClickListener { onClick() }
        return view
    }

    private fun pad(label: String, onClick: () -> Unit): TextView {
        val view = TextView(this)
        view.text = label
        view.setTextColor(Color.WHITE)
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22f)
        view.gravity = Gravity.CENTER
        view.setBackgroundColor(0xFF1B2230.toInt())
        view.isClickable = true
        view.setOnClickListener { onClick() }
        return view
    }

    private fun padParams(): LinearLayout.LayoutParams {
        val params = LinearLayout.LayoutParams(dp(88), dp(64))
        params.marginStart = dp(6)
        params.marginEnd = dp(6)
        return params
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
                    status("متصل · v" + state.optString("version") + " · " + (state.optString("title").ifBlank { state.optString("url") }))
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

    private fun status(text: String) {
        statusView.text = text
    }

    private val pollState = object : Runnable {
        override fun run() {
            val target = remote
            if (target != null) {
                worker.execute {
                    val state = target.control("/status")
                    if (state != null && state.optString("error") != "pin") {
                        val title = state.optString("title").ifBlank { state.optString("url") }
                        main.post { status("متصل · " + title) }
                    }
                }
            }
            main.postDelayed(this, 2500)
        }
    }

    // endregion
}
