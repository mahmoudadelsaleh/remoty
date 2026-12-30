package com.mahmoudadel.masbrowser.mobile

import android.app.DownloadManager
import android.content.Intent
import android.net.Uri
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView

/** A sheet that rises from the bottom over the page. Everything else in the browser lives here. */
fun MainActivity.openSheet(title: String, tall: Boolean = true, build: (LinearLayout) -> Unit) {
    val scrim = FrameLayout(this)
    scrim.setBackgroundColor(0xAA000000.toInt())
    scrim.setOnClickListener { closeOverlay() }

    val sheet = Ui.col(this)
    sheet.setBackground(Ui.surface(this, Ui.SURFACE, 22))
    sheet.setPadding(Ui.dp(this, 16), Ui.dp(this, 14), Ui.dp(this, 16), Ui.dp(this, 14))

    val header = Ui.row(this)
    val heading = Ui.bold(Ui.text(this, title, 17f, Ui.TEXT))
    header.addView(heading, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
    header.addView(Ui.icon(this, "✕", 34, Ui.TEXT_DIM) { closeOverlay() })
    sheet.addView(header)
    sheet.addView(Ui.gap(this, 10))

    val content = Ui.col(this)
    build(content)

    val scroll = ScrollView(this)
    scroll.addView(content)
    scroll.isFillViewport = true
    sheet.addView(
        scroll,
        LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            0,
            1f
        )
    )

    val height = if (tall) (resources.displayMetrics.heightPixels * 0.86).toInt() else ViewGroup.LayoutParams.WRAP_CONTENT
    val params = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, height, Gravity.BOTTOM)
    scrim.addView(sheet, params)

    overlayHost.removeAllViews()
    overlayHost.addView(
        scrim,
        FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        )
    )
    overlayHost.visibility = View.VISIBLE
}

fun MainActivity.closeOverlay() {
    overlayHost.removeAllViews()
    overlayHost.visibility = View.GONE
}

fun MainActivity.sheetLine(text: String, sizeSp: Float = 13f, color: Int = Ui.TEXT_DIM): TextView {
    val view = Ui.text(this, text, sizeSp, color)
    view.setPadding(0, Ui.dp(this, 4), 0, Ui.dp(this, 4))
    return view
}

fun MainActivity.sheetButton(label: String, accent: Boolean = false, onTap: () -> Unit): TextView =
    Ui.pill(
        this,
        label,
        13f,
        if (accent) Ui.ACCENT_DEEP else Ui.SURFACE_HIGH,
        if (accent) 0xFFFFFFFF.toInt() else Ui.TEXT,
        if (accent) Ui.ACCENT else Ui.STROKE
    ) { onTap() }

fun MainActivity.menuTile(glyph: String, label: String, onTap: () -> Unit): LinearLayout {
    val tile = Ui.col(this)
    tile.gravity = Gravity.CENTER
    tile.setPadding(Ui.dp(this, 4), Ui.dp(this, 10), Ui.dp(this, 4), Ui.dp(this, 10))
    val icon = Ui.text(this, glyph, 21f, Ui.ACCENT)
    icon.gravity = Gravity.CENTER
    tile.addView(icon)
    tile.addView(Ui.gap(this, 6))
    val name = Ui.text(this, label, 11.5f, Ui.TEXT)
    name.gravity = Gravity.CENTER
    name.maxLines = 1
    tile.addView(name)
    Ui.tappable(tile, this, Ui.SURFACE, 16)
    tile.setOnClickListener { onTap() }
    return tile
}

fun MainActivity.showMenu() {
    openSheet("القائمة") { content ->
        val actions: List<Triple<String, String, () -> Unit>> = listOf(
            Triple("＋", "تبويب جديد") { closeOverlay(); openTab(null, false) },
            Triple("🕶", "نافذة خفية") { closeOverlay(); startActivity(Intent(this, IncognitoActivity::class.java)) },
            Triple("★", "المفضلة") { showBookmarks() },
            Triple("🕘", "السجل") { showHistory() },
            Triple("⤓", "التنزيلات") { showDownloads() },
            Triple("🧩", "الإضافات") { showExtensions() },
            Triple("🛡", "الإعلانات") { showAdControl() },
            Triple("🔎", "بحث في الصفحة") { showFind() },
            Triple("🖥", "موبايل/ديسكتوب") {
                store.desktop = !store.desktop
                closeOverlay()
                toast(if (store.desktop) "وضع الديسكتوب" else "وضع الموبايل")
                reload()
            },
            Triple("🌙", "الوضع الليلي") {
                store.night = !store.night
                Ui.applyTheme(store.night)
                closeOverlay()
                recreate()
            },
            Triple("🔒", "قفل التطبيق") { closeOverlay(); pinGate?.lock() },
            Triple("↗", "مشاركة") { shareCurrent() },
            Triple("✕", "إغلاق التبويب") {
                closeOverlay()
                activeTab()?.let { closeTab(it) }
            },
            Triple("🗄", "FTP") { closeOverlay(); FtpActivity.open(this, null) },
            Triple("⚙", "الإعدادات") { showSettings() }
        )
        var row: LinearLayout? = null
        actions.forEachIndexed { index, action ->
            if (index % 4 == 0) {
                row = Ui.row(this)
                content.addView(row)
            }
            val tile = menuTile(action.first, action.second, action.third)
            row?.addView(tile, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
        content.addView(Ui.gap(this, 12))
        content.addView(
            sheetLine(
                "الإضافات هي طريقة المتصفح في التوسيع: كود صغير تكتبه أنت وأنا ونركبه من هنا.",
                12f
            )
        )
    }
}

fun MainActivity.shareCurrent() {
    val tab = activeTab() ?: return
    if (tab.url.isEmpty() || tab.home) {
        toast("مفيش صفحة تشاركها")
        return
    }
    val intent = Intent(Intent.ACTION_SEND)
    intent.type = "text/plain"
    intent.putExtra(Intent.EXTRA_TEXT, tab.url)
    startActivity(Intent.createChooser(intent, "شارك الصفحة"))
}

fun MainActivity.showTabs() {
    openSheet("التبويبات") { content ->
        content.addView(sheetButton("＋ تبويب جديد", accent = true) { closeOverlay(); openTab(null, false) })
        content.addView(Ui.gap(this, 10))
        for (tab in tabs.toList()) {
            val row = Ui.row(this)
            row.setPadding(Ui.dp(this, 12), Ui.dp(this, 12), Ui.dp(this, 12), Ui.dp(this, 12))
            Ui.tappable(row, this, if (tab === activeTab()) Ui.SURFACE_HIGH else Ui.SURFACE, 14)
            val label = when {
                tab.home -> "صفحة جديدة"
                tab.title.isNotBlank() -> tab.title
                tab.url.isNotBlank() -> tab.url
                else -> "تبويب"
            }
            val name = Ui.medium(Ui.text(this, (if (tab.incognito) "🕶 " else "") + label, 13f, Ui.TEXT))
            name.maxLines = 1
            row.addView(name, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            row.addView(Ui.icon(this, "✕", 32, Ui.TEXT_DIM) {
                closeTab(tab)
                if (tabs.isNotEmpty()) showTabs() else closeOverlay()
            })
            row.setOnClickListener {
                selectTab(tab)
                closeOverlay()
            }
            content.addView(row)
            content.addView(Ui.gap(this, 8))
        }
    }
}

fun MainActivity.showHistory() {
    openSheet("السجل") { content ->
        val entries = store.history()
        if (entries.isEmpty()) {
            content.addView(sheetLine("لسه مفيش صفحات اتفتحت."))
        }
        content.addView(sheetButton("مسح السجل") {
            store.clearHistory()
            toast("اتمسح")
            showHistory()
        })
        content.addView(Ui.gap(this, 10))
        for (entry in entries) {
            val row = Ui.col(this)
            row.setPadding(Ui.dp(this, 12), Ui.dp(this, 10), Ui.dp(this, 12), Ui.dp(this, 10))
            Ui.tappable(row, this, Ui.SURFACE, 14)
            val title = Ui.medium(Ui.text(this, entry.title.ifBlank { entry.url }, 13f, Ui.TEXT))
            title.maxLines = 1
            row.addView(title)
            val url = Ui.text(this, entry.url, 11.5f, Ui.TEXT_DIM)
            url.maxLines = 1
            row.addView(url)
            row.setOnClickListener {
                closeOverlay()
                navigate(entry.url)
            }
            row.setOnLongClickListener {
                store.removeHistory(entry.url)
                toast("اتشال")
                showHistory()
                true
            }
            content.addView(row)
            content.addView(Ui.gap(this, 6))
        }
    }
}

fun MainActivity.showBookmarks() {
    openSheet("المفضلة") { content ->
        val entries = store.bookmarks()
        if (entries.isEmpty()) content.addView(sheetLine("مفيش صفحات محفوظة. اضغط ☆ تحت."))
        for (entry in entries) {
            val row = Ui.col(this)
            row.setPadding(Ui.dp(this, 12), Ui.dp(this, 10), Ui.dp(this, 12), Ui.dp(this, 10))
            Ui.tappable(row, this, Ui.SURFACE, 14)
            val title = Ui.medium(Ui.text(this, entry.title.ifBlank { entry.url }, 13f, Ui.TEXT))
            title.maxLines = 1
            row.addView(title)
            row.addView(Ui.text(this, entry.url, 11.5f, Ui.TEXT_DIM))
            row.setOnClickListener {
                closeOverlay()
                navigate(entry.url)
            }
            row.setOnLongClickListener {
                store.removeBookmark(entry.url)
                updateNav()
                showBookmarks()
                true
            }
            content.addView(row)
            content.addView(Ui.gap(this, 6))
        }
    }
}

fun MainActivity.showDownloads() {
    openSheet("التنزيلات") { content ->
        content.addView(
            sheetLine("الملفات بتنزل في مجلد Download/MasBrowser على الجهاز.", 12f)
        )
        content.addView(Ui.gap(this, 8))
        val manager = getSystemService(DownloadManager::class.java)
        val cursor = manager.query(DownloadManager.Query().setFilterByStatus(DownloadManager.STATUS_RUNNING or DownloadManager.STATUS_SUCCESSFUL or DownloadManager.STATUS_FAILED))
        if (cursor == null) {
            content.addView(sheetLine("مش قادر أقرأ قائمة التنزيلات."))
            return@openSheet
        }
        var shown = 0
        while (cursor.moveToNext() && shown < 40) {
            val id = cursor.getLong(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_ID))
            val title = cursor.getString(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_TITLE)) ?: "ملف"
            val status = cursor.getInt(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
            val row = Ui.row(this)
            row.setPadding(Ui.dp(this, 12), Ui.dp(this, 12), Ui.dp(this, 12), Ui.dp(this, 12))
            Ui.tappable(row, this, Ui.SURFACE, 14)
            val name = Ui.medium(Ui.text(this, title, 13f, Ui.TEXT))
            name.maxLines = 1
            row.addView(name, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            val state = when (status) {
                DownloadManager.STATUS_SUCCESSFUL -> "تم"
                DownloadManager.STATUS_RUNNING -> "بينزل"
                DownloadManager.STATUS_FAILED -> "فشل"
                else -> "في الانتظار"
            }
            row.addView(Ui.text(this, state, 11.5f, if (status == DownloadManager.STATUS_FAILED) Ui.DANGER else Ui.TEXT_DIM))
            row.setOnClickListener {
                if (status == DownloadManager.STATUS_SUCCESSFUL) {
                    val uri = manager.getUriForDownloadedFile(id)
                    if (uri != null) {
                        try {
                            startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "*/*").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
                        } catch (e: Exception) {
                            toast("مفيش تطبيق يفتح الملف ده")
                        }
                    }
                }
            }
            content.addView(row)
            content.addView(Ui.gap(this, 6))
            shown++
        }
        cursor.close()
        if (shown == 0) content.addView(sheetLine("مفيش تنزيلات لسه."))
    }
}

fun MainActivity.showPanel(title: String, body: String) {
    openSheet(title.ifBlank { "نتيجة الإضافة" }) { content ->
        content.addView(sheetLine(body.ifBlank { "الإضافة مرجعتش حاجة." }, 13f, Ui.TEXT))
        content.addView(Ui.gap(this, 12))
        val row = Ui.row(this)
        row.addView(sheetButton("نسخ") { copyToClipboard(body) })
        row.addView(Ui.gap(this, 8))
        row.addView(sheetButton("مشاركة") {
            val intent = Intent(Intent.ACTION_SEND)
            intent.type = "text/plain"
            intent.putExtra(Intent.EXTRA_TEXT, body)
            startActivity(Intent.createChooser(intent, title))
        })
        content.addView(row)
    }
}

fun MainActivity.showWelcome() {
    openSheet("أهلاً بيك في متصفح ماس") { content ->
        val lines = listOf(
            "• تبويبات، نافذة خفية، وسجل ومفضلة محفوظين على الجهاز.",
            "• درع الإعلانات بيشتغل قبل ما الإعلان يتحمل، والعداد فوق بيحسب اللي اتمنع.",
            "• مشغل مدمج: لما الصفحة فيها فيديو بيظهر زر «شغل في المشغل» وتقدر تحمّل من جواه.",
            "• الإضافات: كود صغير تكتبه بنفسك وتثبته من صفحة الإضافات، من غير متجر.",
            "• قفل برقم سري من الإعدادات، ويقفل تلقائي لما تسيب التطبيق."
        )
        for (line in lines) content.addView(sheetLine(line, 12.5f, Ui.TEXT))
        content.addView(Ui.gap(this, 12))
        content.addView(sheetButton("تمام", accent = true) { closeOverlay() })
    }
}

fun MainActivity.showAdControl() {
    openSheet("التحكم في الإعلانات") { content ->
        content.addView(
            sheetLine(
                "اتمنع " + blockedCount + " طلب من " + blockedHosts.size + " مصدر من آخر مرة فتحت المتصفح.",
                13f,
                Ui.TEXT
            )
        )
        content.addView(Ui.gap(this, 8))
        content.addView(switchRow("حجب الإعلانات", store.adBlock) { checked ->
            store.adBlock = checked
            toast(if (checked) "الحجب شغال" else "الحجب اتوقف")
            reload()
        })
        content.addView(Ui.gap(this, 10))

        if (blockedHosts.isNotEmpty()) {
            content.addView(Ui.medium(Ui.text(this, "أكتر المصادر اللي اتمنعت", 14f, Ui.TEXT)))
            content.addView(Ui.gap(this, 6))
            val entries = blockedHosts.entries.sortedByDescending { it.value }.take(12)
            for (entry in entries) {
                val row = Ui.row(this)
                row.setPadding(Ui.dp(this, 12), Ui.dp(this, 9), Ui.dp(this, 12), Ui.dp(this, 9))
                Ui.tappable(row, this, Ui.SURFACE, 12)
                val name = Ui.text(this, entry.key, 11.5f, Ui.TEXT)
                name.maxLines = 1
                row.addView(name, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                row.addView(Ui.text(this, entry.value.toString() + "×", 11f, Ui.TEXT_DIM))
                row.addView(Ui.gap(this, 8))
                row.addView(Ui.pill(this, "اسمح", 11f, Ui.SURFACE_HIGH, Ui.AMBER) {
                    store.allowSite(entry.key)
                    toast("الموقع ده مسموح دلوقتي")
                    showAdControl()
                })
                content.addView(row)
                content.addView(Ui.gap(this, 6))
            }
        }

        val allowed = store.allowSites.split(",").map { it.trim() }.filter { it.isNotEmpty() }
        if (allowed.isNotEmpty()) {
            content.addView(Ui.gap(this, 12))
            content.addView(Ui.medium(Ui.text(this, "مواقع مسموحة", 14f, Ui.TEXT)))
            content.addView(Ui.gap(this, 6))
            for (site in allowed) {
                val row = Ui.row(this)
                row.setPadding(Ui.dp(this, 12), Ui.dp(this, 9), Ui.dp(this, 12), Ui.dp(this, 9))
                Ui.tappable(row, this, Ui.SURFACE, 12)
                val name = Ui.text(this, site, 11.5f, Ui.TEXT)
                name.maxLines = 1
                row.addView(name, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                row.addView(Ui.pill(this, "ارجع للحجب", 11f, Ui.SURFACE_HIGH, Ui.TEXT) {
                    store.disallowSite(site)
                    showAdControl()
                })
                content.addView(row)
                content.addView(Ui.gap(this, 6))
            }
        }

        content.addView(Ui.gap(this, 12))
        content.addView(sheetButton("صفر العداد") {
            blockedCount = 0
            blockedHosts.clear()
            shield.text = "🛡 0"
            showAdControl()
        })
        content.addView(Ui.gap(this, 10))
        content.addView(
            sheetLine(
                "الحجب على مستوى الطلب: بيمنع سيرفرات الإعلان والتتبع قبل ما تنزل، بيخفي المساحات الفاضية، وبيقفل النوافذ اللي بتفتح لوحدها. لو موقع محتاجه، اسمحه من هنا وهو هيرجع يشتغل عادي.",
                11.5f
            )
        )
    }
}

fun MainActivity.showFind() {
    openSheet("بحث في الصفحة", tall = false) { content ->
        val field = EditText(this)
        field.hint = "اكتب كلمة"
        field.setTextColor(Ui.TEXT)
        field.setHintTextColor(Ui.TEXT_DIM)
        field.setBackground(Ui.surface(this, Ui.SURFACE_HIGH, 12))
        field.setPadding(Ui.dp(this, 12), Ui.dp(this, 10), Ui.dp(this, 12), Ui.dp(this, 10))
        content.addView(field)
        content.addView(Ui.gap(this, 10))
        val row = Ui.row(this)
        row.addView(sheetButton("ابحث", accent = true) {
            val web = activeTab()?.web ?: return@sheetButton
            val query = field.text.toString()
            if (query.isNotEmpty()) {
                web.findAllAsync(query)
                toast("لو موجودة هتلاقيها مظللة")
            }
        })
        row.addView(Ui.gap(this, 8))
        row.addView(sheetButton("التالي") { activeTab()?.web?.findNext(false) })
        row.addView(Ui.gap(this, 8))
        row.addView(sheetButton("اقفل") {
            activeTab()?.web?.clearMatches()
            closeOverlay()
        })
        content.addView(row)
    }
}

/** What the video extension found, one row per link, each with its own download. */
fun MainActivity.showMediaList(title: String, items: List<Triple<String, String, String>>) {
    openSheet(title) { content ->
        if (items.isEmpty()) {
            content.addView(
                sheetLine(
                    "مفيش رابط فيديو واضح في الصفحة دي. بعض الصفحات بتبني الفيديو جوه نفسها من غير رابط ملف، دي الحالة الوحيدة اللي مفيش فيها حاجة تتحمل.",
                    12f
                )
            )
        }
        for (item in items) {
            val card = Ui.row(this)
            card.setPadding(Ui.dp(this, 12), Ui.dp(this, 10), Ui.dp(this, 12), Ui.dp(this, 10))
            Ui.tappable(card, this, Ui.SURFACE, 14)

            val text = Ui.col(this)
            val head = Ui.medium(Ui.text(this, item.first, 13f, Ui.TEXT))
            head.maxLines = 1
            text.addView(head)
            val sub = Ui.text(this, item.second.ifBlank { item.third }, 11f, Ui.TEXT_DIM)
            sub.maxLines = 1
            text.addView(sub)
            card.addView(text, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

            card.addView(
                Ui.pill(this, "تحميل", 12f, Ui.ACCENT_DEEP, 0xFFFFFFFF.toInt(), Ui.ACCENT) {
                    val referer = activeTab()?.url
                    closeOverlay()
                    Downloader.enqueue(this, item.third, null, null, null, referer)
                }
            )
            card.setOnLongClickListener {
                copyToClipboard(item.third)
                true
            }
            content.addView(card)
            content.addView(Ui.gap(this, 8))
        }
        content.addView(Ui.gap(this, 8))
        content.addView(
            sheetLine(
                "الملفات بتنزل في Download/MasBrowser. البث m3u8 بينزل كملف واحد، والروابط المشفرة مش هتنزل.",
                11.5f
            )
        )
    }
}
