package com.mahmoudadel.masbrowser.mobile

/**
 * Extensions that ship with the browser. They are ordinary packages on the same engine as the
 * ones we write by hand, so they can be turned off, edited or deleted from the extensions page.
 */
object Builtins {

    fun installIfMissing(store: Store) {
        val list = ExtEngine.read(store.extensionsRaw())
        val existing = list.firstOrNull { it.id == videoGrabber.id }
        if (existing != null) {
            if (existing.version != videoGrabber.version) {
                val updated = list.map {
                    if (it.id == videoGrabber.id) videoGrabber.copy(enabled = it.enabled) else it
                }
                store.saveExtensionsRaw(ExtEngine.write(updated))
            }
            return
        }
        list.add(0, videoGrabber)
        store.saveExtensionsRaw(ExtEngine.write(list))
    }

    /** A down arrow on the video he is watching: one tap and that stream comes down. */
    val videoGrabber = Ext(
        id = "video-grabber",
        name = "سهم تحميل الفيديو",
        version = "2.0",
        about = "سهم نازل على الفيديو اللي شغال، بضغطة بينزّل نفس البث",
        matches = listOf("*"),
        run = "end",
        css = """
            .mas-arrow{position:fixed;z-index:2147483647;width:44px;height:44px;border-radius:999px;
            background:rgba(20,26,36,.86);color:#fff;display:flex;align-items:center;justify-content:center;
            font:700 20px system-ui,sans-serif;box-shadow:0 4px 14px rgba(0,0,0,.45);
            border:1px solid rgba(255,255,255,.25);cursor:pointer;backdrop-filter:blur(4px)}
            .mas-arrow:active{transform:scale(.94)}
            .mas-rec{position:fixed;z-index:2147483647;left:50%;transform:translateX(-50%);bottom:24px;
            background:#C62828;color:#fff;font:600 13px system-ui,sans-serif;padding:10px 16px;
            border-radius:999px;box-shadow:0 6px 18px rgba(0,0,0,.45);cursor:pointer;direction:rtl}
            .mas-note{position:fixed;z-index:2147483647;left:50%;transform:translateX(-50%);bottom:70px;
            background:rgba(20,26,36,.94);color:#fff;font:500 12px system-ui,sans-serif;padding:8px 14px;
            border-radius:12px;direction:rtl;max-width:82vw}
        """.trimIndent(),
        js = """
            (function(){
              var KINDS = ['m3u8','mpd','mp4','webm','mkv','mov','m4a','mp3'];
              var recording = {};
              function kindOf(u){
                var p = String(u).split('?')[0].toLowerCase();
                for (var i = 0; i < KINDS.length; i++){
                  if (p.slice(-(KINDS[i].length + 1)) === '.' + KINDS[i]) return KINDS[i];
                }
                return '';
              }
              function note(text){
                var old = document.getElementById('mas-note');
                if (old) old.remove();
                var n = document.createElement('div');
                n.id = 'mas-note';
                n.className = 'mas-note';
                n.textContent = text;
                (document.body || document.documentElement).appendChild(n);
                setTimeout(function(){ if (n.parentNode) n.remove(); }, 4200);
              }
              function items(found){
                return found.map(function(u){
                  var host = '';
                  try { host = new URL(u).hostname; } catch (e) {}
                  var kind = kindOf(u);
                  return {title: kind ? kind.toUpperCase() : 'ملف', subtitle: host, url: u};
                });
              }
              function startRecording(video){
                try {
                  var stream = video.captureStream ? video.captureStream() : null;
                  if (!stream || !window.MediaRecorder){
                    note('الفيديو ده جوه الصفحة ومش ممكن يتسجل من هنا');
                    return;
                  }
                  var mime = 'video/webm;codecs=vp8,opus';
                  if (!MediaRecorder.isTypeSupported(mime)) mime = 'video/webm';
                  var rec = new MediaRecorder(stream, {mimeType: mime, videoBitsPerSecond: 4000000});
                  var id = 'r' + Date.now();
                  Mas.recStart(id);
                  recording[id] = rec;
                  rec.ondataavailable = function(e){
                    if (!e.data || !e.data.size) return;
                    var fr = new FileReader();
                    fr.onload = function(){
                      var b64 = String(fr.result).split(',')[1] || '';
                      if (b64) Mas.recChunk(id, b64);
                    };
                    fr.readAsDataURL(e.data);
                  };
                  rec.onstop = function(){
                    delete recording[id];
                    Mas.recEnd(id);
                    var stop = document.getElementById('mas-stop');
                    if (stop) stop.remove();
                  };
                  rec.start(3000);
                  note('بيسجل من المشغل… سيب الفيديو شغال لحد ما توقف');
                  var stop = document.createElement('div');
                  stop.id = 'mas-stop';
                  stop.className = 'mas-rec';
                  stop.textContent = '■ إيقاف التسجيل وحفظه';
                  stop.onclick = function(){ try { rec.stop(); } catch (e) {} };
                  (document.body || document.documentElement).appendChild(stop);
                } catch (e) {
                  note('التسجيل مش متاح على الصفحة دي');
                }
              }
              function grab(video){
                var src = video.currentSrc || video.src || '';
                if (src.indexOf('http') === 0){
                  Mas.download(src, '');
                  note('بيتحمل…');
                  return;
                }
                Mas.media().then(function(found){
                  if (found && found.length){
                    Mas.list('الفيديو اللي في الصفحة', items(found));
                  } else {
                    startRecording(video);
                  }
                }).catch(function(){ startRecording(video); });
              }
              function place(btn, video){
                var r = video.getBoundingClientRect();
                if (r.width < 90 || r.height < 70 || r.bottom < 20 || r.top > window.innerHeight - 20){
                  btn.style.display = 'none';
                  return;
                }
                btn.style.display = 'flex';
                btn.style.left = Math.round(r.left + 12) + 'px';
                btn.style.top = Math.round(r.top + r.height - 58) + 'px';
              }
              function attach(video){
                if (video.dataset.masArrow === '1') return;
                video.dataset.masArrow = '1';
                var btn = document.createElement('div');
                btn.className = 'mas-arrow';
                btn.textContent = '⬇';
                btn.title = 'تحميل الفيديو';
                (document.body || document.documentElement).appendChild(btn);
                btn.onclick = function(ev){ ev.stopPropagation(); grab(video); };
                place(btn, video);
                setInterval(function(){ place(btn, video); }, 900);
                window.addEventListener('scroll', function(){ place(btn, video); }, true);
                window.addEventListener('resize', function(){ place(btn, video); });
              }
              function scan(){
                var nodes = document.querySelectorAll('video');
                for (var i = 0; i < nodes.length; i++) attach(nodes[i]);
              }
              if (document.readyState === 'complete' || document.readyState === 'interactive') setTimeout(scan, 600);
              else document.addEventListener('DOMContentLoaded', function(){ setTimeout(scan, 800); });
              document.addEventListener('play', function(ev){
                if (ev.target && ev.target.tagName === 'VIDEO') attach(ev.target);
              }, true);
              var ticks = 0;
              var timer = setInterval(function(){
                scan();
                ticks++;
                if (ticks > 20) clearInterval(timer);
              }, 2000);
            })();
        """.trimIndent(),
        enabled = true
    )
}
