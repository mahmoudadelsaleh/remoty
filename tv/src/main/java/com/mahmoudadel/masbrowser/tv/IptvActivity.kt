package com.mahmoudadel.masbrowser.tv

import java.util.Locale

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.util.concurrent.Executors

/** The IPTV section: playlists, channels grouped by group-title, search, favourites, play. */
class IptvActivity : Activity() {

    private lateinit var root: FrameLayout
    private lateinit var groupsBox: LinearLayout
    private lateinit var channelsBox: LinearLayout
    private lateinit var statusView: TextView
    private lateinit var searchField: EditText
    private lateinit var playlistLabel: TextView

    private var playlists: List<Iptv.Playlist> = emptyList()
    private var playlistIndex = 0
    private var channels: List<Iptv.Channel> = emptyList()
    private var selectedGroup = ALL
    private var dialog: View? = null

    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    private val rebuild = Runnable { refreshUi() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val verdict = LicenseHooks.entitlement.check(this)
        buildUi()
        if (!verdict.licensed) showStatus("التطبيق مش مفعّل: " + verdict.detail)
        loadPlaylists()
    }

    override fun onDestroy() {
        worker.shutdownNow()
        super.onDestroy()
    }

    // region ui

    private fun buildUi() {
        root = FrameLayout(this)
        root.setBackgroundColor(0xFF0B0F14.toInt())

        val column = LinearLayout(this)
        column.orientation = LinearLayout.VERTICAL

        val header = LinearLayout(this)
        header.orientation = LinearLayout.HORIZONTAL
        header.gravity = Gravity.CENTER_VERTICAL
        header.setBackgroundColor(0xF012161C.toInt())
        header.setPadding(dp(16), dp(8), dp(16), dp(8))

        playlistLabel = TextView(this)
        playlistLabel.text = "IPTV"
        playlistLabel.setTextColor(Color.WHITE)
        playlistLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
        playlistLabel.setPadding(0, 0, dp(14), 0)
        header.addView(playlistLabel)

        searchField = EditText(this)
        searchField.setSingleLine(true)
        searchField.hint = "بحث في القنوات"
        searchField.setTextColor(Color.WHITE)
        searchField.setHintTextColor(0xFF8A93A3.toInt())
        searchField.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
        searchField.setBackgroundColor(0xFF1B2230.toInt())
        searchField.setPadding(dp(12), dp(6), dp(12), dp(6))
        searchField.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                main.removeCallbacks(rebuild)
                main.postDelayed(rebuild, 220)
            }
        })
        header.addView(searchField, LinearLayout.LayoutParams(0, dp(44), 1f))

        header.addView(chip("قوائم التشغيل") { showPlaylists() })
        header.addView(chip("تحديث") { refresh(true) })
        header.addView(chip("رجوع") { finish() })

        column.addView(header, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        val body = LinearLayout(this)
        body.orientation = LinearLayout.HORIZONTAL
        body.setPadding(dp(12), dp(12), dp(12), dp(12))

        val groupsScroll = ScrollView(this)
        groupsBox = LinearLayout(this)
        groupsBox.orientation = LinearLayout.VERTICAL
        groupsScroll.addView(groupsBox)
        body.addView(groupsScroll, LinearLayout.LayoutParams(dp(300), ViewGroup.LayoutParams.MATCH_PARENT))

        val channelsScroll = ScrollView(this)
        channelsBox = LinearLayout(this)
        channelsBox.orientation = LinearLayout.VERTICAL
        channelsScroll.addView(channelsBox)
        body.addView(channelsScroll, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))

        column.addView(body, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        statusView = TextView(this)
        statusView.setTextColor(0xFFB9C4D4.toInt())
        statusView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
        statusView.setBackgroundColor(0xCC101418.toInt())
        statusView.setPadding(dp(16), dp(8), dp(16), dp(8))
        column.addView(statusView, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        root.addView(column, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        setContentView(root)
    }

    private fun chip(label: String, onClick: () -> Unit): TextView {
        val view = TextView(this)
        view.text = label
        view.setTextColor(Color.WHITE)
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
        view.gravity = Gravity.CENTER
        view.isFocusable = true
        view.isClickable = true
        view.setBackgroundColor(0xFF1B2230.toInt())
        view.setOnClickListener { onClick() }
        view.setOnFocusChangeListener { v, hasFocus ->
            v.setBackgroundColor(if (hasFocus) 0xFF2F6FEB.toInt() else 0xFF1B2230.toInt())
        }
        val params = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(44))
        params.marginStart = dp(8)
        view.layoutParams = params
        view.minWidth = dp(56)
        view.setPadding(dp(14), 0, dp(14), 0)
        return view
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    // endregion

    // region data

    private fun loadPlaylists() {
        playlists = Iptv.playlists(this)
        if (playlistIndex >= playlists.size) playlistIndex = 0
        if (playlists.isEmpty()) {
            channels = emptyList()
            selectedGroup = ALL
            refreshUi()
            showStatus("مفيش قائمة تشغيل. اضغط «قوائم التشغيل» وزوّد واحدة: لينك m3u أو Xtream.")
            return
        }
        playlistLabel.text = playlists[playlistIndex].name.ifBlank { "IPTV" }
        channels = Iptv.channels(this, playlists[playlistIndex])
        refreshUi()
        if (channels.isEmpty()) refresh(false)
    }

    private fun refresh(loud: Boolean) {
        val playlist = playlists.getOrNull(playlistIndex) ?: return
        showStatus("بجيب القنوات…")
        worker.execute {
            val result = Iptv.refresh(this, playlist)
            main.post {
                if (isFinishing || isDestroyed) return@post
                if (result.first) {
                    channels = Iptv.channels(this, playlist)
                    refreshUi()
                    showStatus("تم — " + result.second + " قناة في «" + playlist.name + "»")
                } else {
                    showStatus(result.second)
                    if (loud && channels.isEmpty()) refreshUi()
                }
            }
        }
    }

    private fun refreshUi() {
        groupsBox.removeAllViews()
        val groups = ArrayList<String>()
        groups.add(ALL)
        groups.add(FAV)
        for (channel in channels) if (!groups.contains(channel.group)) groups.add(channel.group)
        for (group in groups) groupsBox.addView(groupRow(group))

        channelsBox.removeAllViews()
        val query = Digits.latin(searchField.text.toString().trim()).lowercase(Locale.US)
        val favourites = Iptv.favourites(this)
        var shown = 0
        for (channel in channels) {
            if (selectedGroup == FAV && !favourites.contains(channel.url)) continue
            if (selectedGroup != ALL && selectedGroup != FAV && channel.group != selectedGroup) continue
            if (query.isNotEmpty() && !channel.name.lowercase(Locale.US).contains(query)) continue
            channelsBox.addView(channelRow(channel, favourites.contains(channel.url)))
            shown++
            if (shown >= 400) break
        }
        if (shown == 0) {
            val empty = TextView(this)
            empty.text = if (channels.isEmpty()) "مفيش قنوات — اضغط تحديث" else "مفيش نتائج في القسم ده"
            empty.setTextColor(0xFF8A93A3.toInt())
            empty.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            empty.setPadding(dp(16), dp(16), dp(16), dp(16))
            channelsBox.addView(empty)
        }
    }

    private fun groupRow(label: String): TextView {
        val view = TextView(this)
        view.text = label
        view.setTextColor(Color.WHITE)
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
        view.setPadding(dp(16), dp(12), dp(16), dp(12))
        view.isFocusable = true
        view.isClickable = true
        view.setBackgroundColor(if (label == selectedGroup) 0xFF2F6FEB.toInt() else 0xFF141A23.toInt())
        view.setOnClickListener {
            selectedGroup = label
            refreshUi()
        }
        view.setOnFocusChangeListener { v, hasFocus ->
            if (label != selectedGroup) v.setBackgroundColor(if (hasFocus) 0xFF22304A.toInt() else 0xFF141A23.toInt())
        }
        val params = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        params.bottomMargin = dp(6)
        view.layoutParams = params
        return view
    }

    private fun channelRow(channel: Iptv.Channel, favourite: Boolean): LinearLayout {
        val holder = LinearLayout(this)
        holder.orientation = LinearLayout.HORIZONTAL
        holder.gravity = Gravity.CENTER_VERTICAL
        holder.setBackgroundColor(0xFF141A23.toInt())

        val label = TextView(this)
        label.text = channel.name
        label.setTextColor(Color.WHITE)
        label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
        label.setPadding(dp(16), dp(12), dp(16), dp(12))
        label.isFocusable = true
        label.isClickable = true
        label.setOnClickListener { play(channel) }
        label.setOnFocusChangeListener { v, hasFocus ->
            v.setBackgroundColor(if (hasFocus) 0xFF2F6FEB.toInt() else 0xFF141A23.toInt())
        }
        holder.addView(label, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        val star = TextView(this)
        star.text = if (favourite) "★" else "☆"
        star.setTextColor(if (favourite) 0xFFF5C451.toInt() else 0xFF8A93A3.toInt())
        star.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
        star.gravity = Gravity.CENTER
        star.isFocusable = true
        star.isClickable = true
        star.setPadding(dp(10), dp(10), dp(10), dp(10))
        star.setOnClickListener {
            Iptv.toggleFavourite(this, channel.url)
            refreshUi()
        }
        star.setOnFocusChangeListener { v, hasFocus ->
            v.setBackgroundColor(if (hasFocus) 0xFF2F6FEB.toInt() else 0xFF141A23.toInt())
        }
        holder.addView(star, LinearLayout.LayoutParams(dp(56), dp(46)))

        val params = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        params.bottomMargin = dp(4)
        holder.layoutParams = params
        return holder
    }

    private fun play(channel: Iptv.Channel) {
        val intent = Intent(this, PlayerActivity::class.java)
        intent.putExtra(PlayerActivity.EXTRA_URL, channel.url)
        intent.putExtra(PlayerActivity.EXTRA_NAME, channel.name)
        intent.putExtra(PlayerActivity.EXTRA_PLAYLIST, playlistIndex)
        startActivity(intent)
    }

    // endregion

    // region playlists ui

    private fun showPlaylists() {
        closeDialog()
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        box.setBackgroundColor(0xFF0E131A.toInt())
        box.setPadding(dp(36), dp(24), dp(36), dp(24))

        val heading = TextView(this)
        heading.text = "قوائم التشغيل"
        heading.setTextColor(Color.WHITE)
        heading.setTextSize(TypedValue.COMPLEX_UNIT_SP, 24f)
        heading.setPadding(0, 0, 0, dp(12))
        box.addView(heading)

        box.addView(dialogRow("+ إضافة قائمة") { editPlaylist(-1, null) })

        playlists.forEachIndexed { index, playlist ->
            val row = LinearLayout(this)
            row.orientation = LinearLayout.HORIZONTAL
            row.gravity = Gravity.CENTER_VERTICAL

            val label = TextView(this)
            label.text = playlist.name.ifBlank { playlist.url }
            label.setTextColor(Color.WHITE)
            label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 19f)
            label.setPadding(dp(14), dp(12), dp(14), dp(12))
            label.isFocusable = true
            label.isClickable = true
            label.setOnClickListener {
                playlistIndex = index
                selectedGroup = ALL
                playlistLabel.text = playlists[index].name.ifBlank { "IPTV" }
                channels = Iptv.channels(this, playlists[index])
                refreshUi()
                closeDialog()
                if (channels.isEmpty()) refresh(false)
            }
            label.setOnFocusChangeListener { v, hasFocus ->
                v.setBackgroundColor(if (hasFocus) 0xFF2F6FEB.toInt() else 0xFF141A23.toInt())
            }
            row.addView(label, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

            val edit = TextView(this)
            edit.text = "✎"
            edit.setTextColor(Color.WHITE)
            edit.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            edit.gravity = Gravity.CENTER
            edit.isFocusable = true
            edit.isClickable = true
            edit.setPadding(dp(10), dp(10), dp(10), dp(10))
            edit.setOnClickListener { editPlaylist(index, playlists[index]) }
            row.addView(edit, LinearLayout.LayoutParams(dp(52), dp(46)))

            val remove = TextView(this)
            remove.text = "✕"
            remove.setTextColor(Color.WHITE)
            remove.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            remove.gravity = Gravity.CENTER
            remove.isFocusable = true
            remove.isClickable = true
            remove.setPadding(dp(10), dp(10), dp(10), dp(10))
            remove.setOnClickListener {
                Iptv.removePlaylist(this, index)
                loadPlaylists()
                closeDialog()
            }
            row.addView(remove, LinearLayout.LayoutParams(dp(52), dp(46)))

            val params = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            params.bottomMargin = dp(6)
            box.addView(row, params)
        }

        val hint = TextView(this)
        hint.text = "لينك m3u أو m3u8 لوحده، أو host:port مع يوزر وباسورد (Xtream)."
        hint.setTextColor(0xFF8A93A3.toInt())
        hint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        hint.setPadding(0, dp(12), 0, 0)
        box.addView(hint)

        val overlay = FrameLayout(this)
        overlay.setBackgroundColor(0xE6000000.toInt())
        overlay.addView(box, FrameLayout.LayoutParams(dp(720), ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        root.addView(overlay, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        dialog = overlay
        box.getChildAt(1).requestFocus()
    }

    private fun editPlaylist(index: Int, playlist: Iptv.Playlist?) {
        closeDialog()
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        box.setBackgroundColor(0xFF0E131A.toInt())
        box.setPadding(dp(36), dp(24), dp(36), dp(24))

        val heading = TextView(this)
        heading.text = if (playlist == null) "إضافة قائمة" else "تعديل القائمة"
        heading.setTextColor(Color.WHITE)
        heading.setTextSize(TypedValue.COMPLEX_UNIT_SP, 24f)
        box.addView(heading)

        val nameField = field("الاسم", playlist?.name ?: "")
        val urlField = field("الرابط أو host:port", playlist?.url ?: "")
        val userField = field("اسم المستخدم (اختياري)", playlist?.user ?: "")
        val passField = field("كلمة السر (اختياري)", playlist?.pass ?: "")
        box.addView(nameField)
        box.addView(urlField)
        box.addView(userField)
        box.addView(passField)

        val actions = LinearLayout(this)
        actions.orientation = LinearLayout.HORIZONTAL
        actions.setPadding(0, dp(14), 0, 0)
        actions.addView(chip("حفظ") {
            val entry = Iptv.Playlist(
                nameField.text.toString().trim(),
                Digits.latin(urlField.text.toString().trim()),
                userField.text.toString().trim(),
                passField.text.toString().trim()
            )
            if (entry.url.isNotEmpty()) {
                Iptv.savePlaylist(this, index, entry)
                if (index < 0) playlistIndex = playlists.size
                loadPlaylists()
                refresh(true)
            }
            closeDialog()
        })
        actions.addView(chip("إلغاء") { closeDialog() })
        box.addView(actions)

        val overlay = FrameLayout(this)
        overlay.setBackgroundColor(0xE6000000.toInt())
        overlay.addView(box, FrameLayout.LayoutParams(dp(760), ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        root.addView(overlay, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        dialog = overlay
        nameField.requestFocus()
    }

    private fun field(hint: String, value: String): EditText {
        val view = EditText(this)
        view.hint = hint
        view.setSingleLine(true)
        view.setText(value)
        view.setTextColor(Color.WHITE)
        view.setHintTextColor(0xFF8A93A3.toInt())
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
        view.setBackgroundColor(0xFF1B2230.toInt())
        view.setPadding(dp(12), dp(10), dp(12), dp(10))
        val params = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        params.topMargin = dp(10)
        view.layoutParams = params
        return view
    }

    private fun dialogRow(label: String, onClick: () -> Unit): TextView {
        val view = TextView(this)
        view.text = label
        view.setTextColor(Color.WHITE)
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, 19f)
        view.setPadding(dp(14), dp(12), dp(14), dp(12))
        view.isFocusable = true
        view.isClickable = true
        view.setBackgroundColor(0xFF1B2230.toInt())
        view.setOnClickListener { onClick() }
        view.setOnFocusChangeListener { v, hasFocus ->
            v.setBackgroundColor(if (hasFocus) 0xFF2F6FEB.toInt() else 0xFF1B2230.toInt())
        }
        val params = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        params.bottomMargin = dp(8)
        view.layoutParams = params
        return view
    }

    private fun closeDialog() {
        val view = dialog ?: return
        root.removeView(view)
        dialog = null
    }

    // endregion

    private fun showStatus(text: String) {
        statusView.text = text
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN && event.keyCode == KeyEvent.KEYCODE_BACK) {
            if (dialog != null) {
                closeDialog()
                return true
            }
        }
        return super.dispatchKeyEvent(event)
    }

    private companion object {
        const val ALL = "كل القنوات"
        const val FAV = "★ المفضلة"
    }
}
