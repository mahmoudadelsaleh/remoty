package com.mahmoudadel.masbrowser.mobile

import android.app.AlertDialog
import android.view.Gravity
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.TextView
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

private val sampleExtension = """
{
  "id": "unlock-copy",
  "name": "فك النسخ واللصق",
  "version": "1.0",
  "about": "بيشيل منع تحديد النص والنسخ والقائمة اليمين",
  "matches": ["*"],
  "run": "start",
  "css": "* { -webkit-user-select: text !important; user-select: text !important; -webkit-touch-callout: default !important; }",
  "js": "['copy','cut','contextmenu','selectstart','mousedown'].forEach(function(ev){ document.addEventListener(ev, function(e){ e.stopPropagation(); }, true); }); Mas.toast('النسخ اتفتح في الصفحة دي');"
}
""".trimIndent()

fun MainActivity.showExtensions() {
    openSheet("الإضافات") { content ->
        content.addView(
            sheetLine(
                "الإضافة ملف JSON صغير: id و name و matches و css و js. بتتثبت من هنا وبتشتغل في الصفحات اللي تطابقها.",
                12f
            )
        )
        content.addView(Ui.gap(this, 8))
        content.addView(
            sheetLine(
                "جوه الـ js عندك: Mas.css و Mas.fetch و Mas.panel و Mas.copy و Mas.download و Mas.storage و Mas.toast.",
                12f
            )
        )
        content.addView(Ui.gap(this, 12))

        val box = EditText(this)
        box.hint = "الصق كود الإضافة هنا"
        box.setTextColor(Ui.TEXT)
        box.setHintTextColor(Ui.TEXT_DIM)
        box.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 11.5f)
        box.gravity = Gravity.TOP or Gravity.START
        box.setBackground(Ui.surface(this, Ui.SURFACE_HIGH, 14))
        box.setPadding(Ui.dp(this, 12), Ui.dp(this, 10), Ui.dp(this, 12), Ui.dp(this, 10))
        box.minLines = 5
        box.maxLines = 9
        box.setTypeface(android.graphics.Typeface.MONOSPACE)
        content.addView(box)
        content.addView(Ui.gap(this, 10))

        val row = Ui.row(this)
        row.addView(sheetButton("تثبيت", accent = true) {
            val raw = box.text.toString()
            try {
                val ext = ExtEngine.parse(raw)
                val list = ExtEngine.read(store.extensionsRaw())
                list.removeAll { it.id == ext.id }
                list.add(0, ext)
                store.saveExtensionsRaw(ExtEngine.write(list))
                toast("اتثبتت: " + ext.name)
                box.setText("")
                showExtensions()
            } catch (e: IllegalArgumentException) {
                toast(e.message ?: "الكود مش صالح")
            }
        })
        row.addView(Ui.gap(this, 8))
        row.addView(sheetButton("من رابط") { installFromUrl(box) })
        row.addView(Ui.gap(this, 8))
        row.addView(sheetButton("مثال") { box.setText(sampleExtension) })
        content.addView(row)

        content.addView(Ui.gap(this, 16))
        content.addView(Ui.medium(Ui.text(this, "المثبتة", 14f, Ui.TEXT)))
        content.addView(Ui.gap(this, 8))

        val installed = ExtEngine.read(store.extensionsRaw())
        if (installed.isEmpty()) {
            content.addView(sheetLine("مفيش إضافات لسه. اضغط «مثال» وجرب واحدة."))
        }
        for (ext in installed) {
            val card = Ui.col(this)
            card.setPadding(Ui.dp(this, 12), Ui.dp(this, 10), Ui.dp(this, 12), Ui.dp(this, 10))
            Ui.tappable(card, this, Ui.SURFACE, 14)

            val head = Ui.row(this)
            val name = Ui.medium(Ui.text(this, ext.name, 13.5f, Ui.TEXT))
            head.addView(name, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            val toggle = Switch(this)
            toggle.isChecked = ext.enabled
            toggle.setOnCheckedChangeListener { _, checked ->
                val list = ExtEngine.read(store.extensionsRaw())
                val updated = list.map { if (it.id == ext.id) it.copy(enabled = checked) else it }
                store.saveExtensionsRaw(ExtEngine.write(updated))
                toast(if (checked) "اتشغلت" else "اتوقفت")
                reload()
            }
            head.addView(toggle)
            card.addView(head)

            val meta = ext.id + " · " + ext.version + " · " + ext.matches.joinToString(", ")
            card.addView(Ui.text(this, meta, 11f, Ui.TEXT_DIM))
            if (ext.about.isNotBlank()) card.addView(Ui.text(this, ext.about, 11.5f, Ui.TEXT_DIM))

            val actions = Ui.row(this)
            actions.addView(Ui.pill(this, "نسخ الكود", 11.5f, Ui.SURFACE_HIGH, Ui.TEXT) {
                copyToClipboard(ExtEngine.toJson(ext).toString(2))
            })
            actions.addView(Ui.gap(this, 8))
            actions.addView(Ui.pill(this, "حذف", 11.5f, Ui.SURFACE_HIGH, Ui.DANGER) {
                val list = ExtEngine.read(store.extensionsRaw()).filter { it.id != ext.id }
                store.saveExtensionsRaw(ExtEngine.write(list))
                toast("اتشالت")
                showExtensions()
            })
            card.addView(Ui.gap(this, 6))
            card.addView(actions)

            content.addView(card)
            content.addView(Ui.gap(this, 8))
        }

        content.addView(Ui.gap(this, 12))
        content.addView(
            sheetLine(
                "ملاحظة صريحة: WebView مش بيشغل إضافات كروم من المتجر. اللي هنا هو محرك إضافات بتاعنا، بيدّي نفس النتيجة بكود بنكتبه سوا.",
                11.5f,
                Ui.AMBER
            )
        )
    }
}

private fun MainActivity.installFromUrl(box: EditText) {
    val field = EditText(this)
    field.hint = "https://example.com/extension.json"
    field.setTextColor(Ui.TEXT)
    field.setHintTextColor(Ui.TEXT_DIM)
    field.setBackground(Ui.surface(this, Ui.SURFACE_HIGH, 12))
    field.setPadding(Ui.dp(this, 12), Ui.dp(this, 10), Ui.dp(this, 12), Ui.dp(this, 10))
    AlertDialog.Builder(this)
        .setTitle("إضافة من رابط")
        .setView(field)
        .setPositiveButton("هاتها") { _, _ ->
            val url = field.text.toString().trim()
            if (url.isEmpty()) return@setPositiveButton
            Thread {
                var conn: HttpURLConnection? = null
                val text = try {
                    conn = URL(url).openConnection() as HttpURLConnection
                    conn.connectTimeout = 15000
                    conn.readTimeout = 15000
                    conn.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
                } catch (e: Exception) {
                    null
                } finally {
                    conn?.disconnect()
                }
                runOnUiThread {
                    if (text == null) {
                        toast("مش قادر أجيب الملف من الرابط")
                    } else {
                        box.setText(text)
                        toast("الكود وصل، اضغط تثبيت")
                    }
                }
            }.start()
        }
        .setNegativeButton("إلغاء", null)
        .show()
}

fun MainActivity.showSettings() {
    openSheet("الإعدادات") { content ->
        content.addView(Ui.medium(Ui.text(this, "محرك البحث", 14f, Ui.TEXT)))
        content.addView(Ui.gap(this, 6))
        val engines = Ui.row(this)
        for (pair in listOf("google" to "جوجل", "bing" to "بينج", "duck" to "دك دك جو")) {
            engines.addView(
                Ui.pill(
                    this,
                    pair.second,
                    12f,
                    if (store.engine == pair.first) Ui.ACCENT_DEEP else Ui.SURFACE_HIGH,
                    if (store.engine == pair.first) 0xFFFFFFFF.toInt() else Ui.TEXT
                ) {
                    store.engine = pair.first
                    showSettings()
                }
            )
            engines.addView(Ui.gap(this, 6))
        }
        content.addView(engines)
        content.addView(Ui.gap(this, 14))

        content.addView(switchRow("الوضع الليلي", store.night) { checked ->
            store.night = checked
            Ui.applyTheme(checked)
            recreate()
        })
        content.addView(switchRow("وضع سطح المكتب", store.desktop) { checked ->
            store.desktop = checked
            reload()
        })
        content.addView(switchRow("قفل عند الخروج من التطبيق", store.lockOnLeave) { checked ->
            store.lockOnLeave = checked
        })
        content.addView(switchRow("افتح الروابط في تطبيق تاني", store.openExternal) { checked ->
            store.openExternal = checked
        })
        content.addView(switchRow("حجب الإعلانات", store.adBlock) { checked ->
            store.adBlock = checked
            reload()
        })
        content.addView(Ui.gap(this, 14))

        content.addView(Ui.medium(Ui.text(this, "حجم الخط", 14f, Ui.TEXT)))
        content.addView(Ui.gap(this, 6))
        val zoom = Ui.row(this)
        for (value in listOf(100, 115, 130)) {
            zoom.addView(
                Ui.pill(
                    this,
                    value.toString() + "%",
                    12f,
                    if (store.textZoom == value) Ui.ACCENT_DEEP else Ui.SURFACE_HIGH,
                    if (store.textZoom == value) 0xFFFFFFFF.toInt() else Ui.TEXT
                ) {
                    store.textZoom = value
                    activeTab()?.web?.settings?.textZoom = value
                    toast("حجم الخط " + value + "%")
                    showSettings()
                }
            )
            zoom.addView(Ui.gap(this, 6))
        }
        content.addView(zoom)
        content.addView(Ui.gap(this, 16))

        content.addView(Ui.medium(Ui.text(this, "القفل برقم سري", 14f, Ui.TEXT)))
        content.addView(Ui.gap(this, 6))
        val pinRow = Ui.row(this)
        if (store.pinSet()) {
            pinRow.addView(sheetButton("تغيير الرقم") { closeOverlay(); pinGate?.setup { } })
            pinRow.addView(Ui.gap(this, 8))
            pinRow.addView(sheetButton("إزالة القفل") {
                pinGate?.showUnlock {
                    store.clearPin()
                    toast("القفل اتشال")
                    showSettings()
                }
            })
        } else {
            pinRow.addView(sheetButton("ضع رقم سري", accent = true) {
                closeOverlay()
                pinGate?.setup { toast("من دلوقتي المتصفح بيتقفل بالرقم") }
            })
        }
        content.addView(pinRow)
        content.addView(Ui.gap(this, 16))

        content.addView(Ui.medium(Ui.text(this, "البيانات", 14f, Ui.TEXT)))
        content.addView(Ui.gap(this, 6))
        content.addView(sheetButton("امسح السجل والكوكيز والكاش") {
            store.clearHistory()
            android.webkit.CookieManager.getInstance().removeAllCookies(null)
            android.webkit.WebStorage.getInstance().deleteAllData()
            for (tab in tabs) tab.web?.clearCache(true)
            toast("اتمسح")
            closeOverlay()
        })
        content.addView(Ui.gap(this, 16))
        content.addView(
            sheetLine(
                "Mas Browser Mobile 1.0.0 · محرك العرض هو WebView بتاع الجهاز، فجودة الفيديو والتوافق بتتحسن مع تحديثات أندرويد.",
                11f
            )
        )
    }
}

fun MainActivity.switchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit): LinearLayout {
    val row = Ui.row(this)
    row.setPadding(0, Ui.dp(this, 8), 0, Ui.dp(this, 8))
    val name = Ui.text(this, label, 13.5f, Ui.TEXT)
    row.addView(name, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
    val toggle = Switch(this)
    toggle.isChecked = checked
    toggle.setOnCheckedChangeListener { _, value -> onChange(value) }
    row.addView(toggle)
    return row
}
