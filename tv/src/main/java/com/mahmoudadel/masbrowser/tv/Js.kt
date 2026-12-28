package com.mahmoudadel.masbrowser.tv

/** The JavaScript the TV injects into pages: the pointer cursor and text typing. */
object Js {

    val INSTALL: String = """
(function(){
  function draw(){var s=window.__masCur;if(!s){return;}s.el.style.left=s.x+'px';s.el.style.top=s.y+'px';}
  window.__masCurDraw=draw;
  if(window.__masCur){draw();return 'exists';}
  var c=document.createElement('div');
  c.style.cssText='position:fixed;left:0;top:0;width:0;height:0;z-index:2147483647;pointer-events:none;';
  var d=document.createElement('div');
  d.style.cssText='position:absolute;left:-12px;top:-12px;width:24px;height:24px;border-radius:50%;border:2px solid #ff3b30;background:rgba(255,59,48,0.35);box-shadow:0 0 8px rgba(0,0,0,0.7);';
  c.appendChild(d);
  var host=document.body||document.documentElement;
  host.appendChild(c);
  window.__masCur={x:Math.round(window.innerWidth/2),y:Math.round(window.innerHeight/2),el:c};
  draw();
  return 'ok';
})()
""".trimIndent()

    fun move(dx: Int, dy: Int): String = """
(function(){
  var s=window.__masCur;if(!s){return 'none';}
  s.x=Math.max(0,Math.min(window.innerWidth-2,s.x+($dx)));
  s.y=Math.max(0,Math.min(window.innerHeight-2,s.y+($dy)));
  window.__masCurDraw();
  return s.x+','+s.y;
})()
""".trimIndent()

    val CLICK: String = """
(function(){
  var s=window.__masCur;if(!s){return 'none';}
  var el=document.elementFromPoint(s.x,s.y);
  if(!el){return 'none';}
  var o={bubbles:true,cancelable:true,view:window,clientX:s.x,clientY:s.y,button:0};
  el.dispatchEvent(new MouseEvent('mouseover',o));
  el.dispatchEvent(new MouseEvent('mousemove',o));
  el.dispatchEvent(new MouseEvent('mousedown',o));
  el.dispatchEvent(new MouseEvent('mouseup',o));
  el.dispatchEvent(new MouseEvent('click',o));
  return el.tagName||'?';
})()
""".trimIndent()

    val HIDE: String = """
(function(){var s=window.__masCur;if(s){s.el.style.display='none';}return 'hidden';})()
""".trimIndent()

    val SHOW: String = """
(function(){var s=window.__masCur;if(s){s.el.style.display='block';return 'shown';}return 'none';})()
""".trimIndent()

    /** quoted is a JSON string literal, produced with JSONObject.quote(). */
    fun setText(quoted: String): String = """
(function(t){
  var el=document.activeElement;
  if(!el||el===document.body||el===document.documentElement){return 'nofocus';}
  try{
    if(el.isContentEditable){el.textContent=t;}
    else{
      var proto=null;
      if(el.tagName==='TEXTAREA'){proto=window.HTMLTextAreaElement.prototype;}
      else if(el.tagName==='INPUT'){proto=window.HTMLInputElement.prototype;}
      if(proto){var d=Object.getOwnPropertyDescriptor(proto,'value');if(d&&d.set){d.set.call(el,t);}else{el.value=t;}}
      else{el.value=t;}
    }
  }catch(e){
    try{el.value=t;}catch(e2){return 'fail';}
  }
  try{el.dispatchEvent(new Event('input',{bubbles:true}));}catch(e3){}
  try{el.dispatchEvent(new Event('change',{bubbles:true}));}catch(e4){}
  return 'ok';
})($quoted)
""".trimIndent()

    /** Enter inside a field: send the form the field belongs to, or fire a real Enter key. */
    val SUBMIT: String = """
(function(){
  var el=document.activeElement;
  if(!el||el===document.body||el===document.documentElement){return 'nofocus';}
  try{
    var form=el.form||(el.closest?el.closest('form'):null);
    if(form){
      if(form.requestSubmit){form.requestSubmit();return 'submitted';}
      var btn=form.querySelector('button[type=submit],input[type=submit]');
      if(btn){btn.click();return 'clicked';}
      form.submit();return 'native';
    }
    var key={bubbles:true,cancelable:true,key:'Enter',code:'Enter',keyCode:13,which:13};
    el.dispatchEvent(new KeyboardEvent('keydown',key));
    el.dispatchEvent(new KeyboardEvent('keypress',key));
    el.dispatchEvent(new KeyboardEvent('keyup',key));
    return 'key';
  }catch(e){return 'fail';}
})()
""".trimIndent()
}
