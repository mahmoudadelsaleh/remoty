package com.mahmoudadel.masbrowser.mobile

/**
 * Extensions that ship with the browser. They are ordinary packages on the same engine as the
 * ones we write by hand, so they can be turned off, edited or deleted from the extensions page.
 */
object Builtins {

    fun installIfMissing(store: Store) {
        val list = ExtEngine.read(store.extensionsRaw())
        if (list.any { it.id == videoGrabber.id }) return
        list.add(0, videoGrabber)
        store.saveExtensionsRaw(ExtEngine.write(list))
    }

    /** Pulls the video off the page the way the old UC Browser button did. */
    val videoGrabber = Ext(
        id = "video-grabber",
        name = "سحب الفيديو",
        version = "1.0",
        about = "بيلقط الفيديو من أي صفحة وينزّله، حتى لو مفيش مشغل ظاهر",
        matches = listOf("*"),
        run = "end",
        css = """
            #mas-grab{position:fixed;left:14px;bottom:96px;z-index:2147483647;
            background:#2F6FEB;color:#fff;font:600 13px system-ui,sans-serif;
            padding:9px 14px;border-radius:999px;box-shadow:0 6px 18px rgba(0,0,0,.35);
            cursor:pointer;direction:rtl;letter-spacing:.2px}
            #mas-grab:active{transform:scale(.97)}
        """.trimIndent(),
        js = """
            (function(){
              var KINDS = ['m3u8','mpd','mp4','webm','mkv','mov'];
              function kindOf(u){
                var p = String(u).split('?')[0].toLowerCase();
                for (var i = 0; i < KINDS.length; i++){
                  if (p.slice(-(KINDS[i].length + 1)) === '.' + KINDS[i]) return KINDS[i];
                }
                return '';
              }
              function add(list, url, note){
                if (!url) return;
                url = String(url);
                if (url.indexOf('//') === 0) url = location.protocol + url;
                if (url.indexOf('http') !== 0) return;
                if (!kindOf(url)) return;
                for (var i = 0; i < list.length; i++){ if (list[i].url === url) return; }
                list.push({url: url, kind: kindOf(url), note: note || ''});
              }
              function fromDom(list){
                var nodes = document.querySelectorAll('video, video source, audio source, [data-src], [data-video], [data-file], [data-url], [data-hls], [data-mp4]');
                for (var i = 0; i < nodes.length && i < 60; i++){
                  var n = nodes[i];
                  var q = '';
                  if (n.tagName === 'VIDEO' && n.videoHeight) q = n.videoHeight + 'p';
                  add(list, n.currentSrc, q);
                  add(list, n.src, q);
                  add(list, n.getAttribute('data-src'), q);
                  add(list, n.getAttribute('data-video'), q);
                  add(list, n.getAttribute('data-file'), q);
                  add(list, n.getAttribute('data-url'), q);
                  add(list, n.getAttribute('data-hls'), q);
                  add(list, n.getAttribute('data-mp4'), q);
                  var kids = n.querySelectorAll ? n.querySelectorAll('source') : [];
                  for (var k = 0; k < kids.length; k++){
                    add(list, kids[k].src || kids[k].getAttribute('src'), q);
                  }
                }
              }
              function fromScripts(list){
                var text = '';
                var scripts = document.querySelectorAll('script');
                for (var i = 0; i < scripts.length && i < 80; i++){
                  if (scripts[i].src) continue;
                  text += scripts[i].textContent || '';
                }
                var re = /https?:\/\/[^"'\s\\<>]+?\.(?:m3u8|mpd|mp4|webm|mkv|mov)(?:\?[^"'\s\\<>]*)?/gi;
                var m;
                var guard = 0;
                while ((m = re.exec(text)) !== null && guard < 40){
                  add(list, m[0], '');
                  guard++;
                }
              }
              function build(list){
                var old = document.getElementById('mas-grab');
                if (old) old.remove();
                if (!list.length) return;
                var btn = document.createElement('div');
                btn.id = 'mas-grab';
                btn.textContent = '⬇ فيديو (' + list.length + ')';
                btn.onclick = function(){
                  var items = list.map(function(it){
                    var label = it.kind.toUpperCase();
                    if (it.note) label = it.note + ' · ' + label;
                    var host = '';
                    try { host = new URL(it.url).hostname; } catch (e) {}
                    return {title: label, subtitle: host, url: it.url};
                  });
                  Mas.list('الفيديو اللي في الصفحة', items);
                };
                (document.body || document.documentElement).appendChild(btn);
              }
              function run(){
                try {
                  var list = [];
                  fromDom(list);
                  fromScripts(list);
                  Mas.media().then(function(found){
                    for (var i = 0; i < found.length; i++) add(list, found[i], '');
                    build(list);
                  }).catch(function(){
                    build(list);
                  });
                } catch (e) {
                  Mas.log('grabber: ' + e);
                }
              }
              if (document.readyState === 'complete' || document.readyState === 'interactive'){
                setTimeout(run, 800);
              } else {
                document.addEventListener('DOMContentLoaded', function(){ setTimeout(run, 1000); });
              }
            })();
        """.trimIndent(),
        enabled = true
    )
}
