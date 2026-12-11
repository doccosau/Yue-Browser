package vn.tp.yue.shields

import android.webkit.WebView

/**
 * Via-style Visual Element Blocker (Ad Mark):
 * Lets the user tap any annoying banner/overlay on the webpage; generates a safe CSS cosmetic rule
 * `host##selector`, hides it immediately, and reports it over `__yueChannel` (`ELEMENT_PICKED`)
 * to save into Custom Rules.
 */
object ElementBlocker {
    private const val PICKER_JS = """
        (function(){
          if(window.__yuePickerActive)return;
          window.__yuePickerActive=true;
          var hi=document.createElement('div');
          hi.style.cssText='position:fixed;pointer-events:none;z-index:2147483646;border:2px solid #DC2626;background:rgba(220,38,38,0.22);border-radius:4px;display:none;transition:all 80ms ease;';
          (document.body||document.documentElement).appendChild(hi);
          var bar=document.createElement('div');
          bar.style.cssText='position:fixed;bottom:18px;left:50%;transform:translateX(-50%);z-index:2147483647;background:#1C1F26;color:#fff;padding:8px 14px;border-radius:20px;font:500 13px/1.2 sans-serif;box-shadow:0 4px 16px rgba(0,0,0,0.35);display:flex;align-items:center;gap:10px;';
          var lbl=document.createElement('span');
          lbl.textContent=__HINT__;
          var cancelBtn=document.createElement('button');
          cancelBtn.type='button';
          cancelBtn.textContent=__CANCEL__;
          cancelBtn.style.cssText='background:rgba(255,255,255,0.16);color:#fff;border:0;border-radius:12px;padding:4px 10px;font-size:12px;';
          bar.appendChild(lbl);
          bar.appendChild(cancelBtn);
          (document.body||document.documentElement).appendChild(bar);
          var lastTarget=null;
          function safeSelector(el){
            if(!el||el.nodeType!==1)return '';
            if(el===bar||bar.contains(el))return '';
            if(el.id&&/^[A-Za-z_][A-Za-z0-9_-]{0,60}$/.test(el.id))return '#'+el.id;
            var tag=el.tagName.toLowerCase();
            if(el.classList&&el.classList.length){
              for(var i=0;i<el.classList.length;i++){
                var c=el.classList[i];
                if(/^[A-Za-z_][A-Za-z0-9_-]{1,60}$/.test(c)&&!/^(flex|grid|block|inline|hidden|relative|absolute|fixed|w-|h-|p-|m-|px-|py-|mx-|my-|text-|bg-)/.test(c)){
                  return tag+'.'+c;
                }
              }
            }
            return '';
          }
          function findCandidate(el){
            var cur=el;
            while(cur&&cur!==document.body&&cur!==document.documentElement){
              var sel=safeSelector(cur);
              if(sel)return {el:cur,sel:sel};
              cur=cur.parentElement;
            }
            return null;
          }
          function showHighlight(target){
            var found=findCandidate(target);
            if(!found){hi.style.display='none';lastTarget=null;return;}
            lastTarget=found;
            var r=found.el.getBoundingClientRect();
            hi.style.left=r.left+'px';
            hi.style.top=r.top+'px';
            hi.style.width=Math.max(8,r.width)+'px';
            hi.style.height=Math.max(8,r.height)+'px';
            hi.style.display='block';
            lbl.textContent=found.sel.slice(0,28);
          }
          function cleanup(){
            window.__yuePickerActive=false;
            document.removeEventListener('pointerdown',onHover,true);
            document.removeEventListener('touchstart',onHover,true);
            document.removeEventListener('touchmove',onHover,true);
            document.removeEventListener('click',onTap,true);
            if(hi&&hi.parentNode)hi.parentNode.removeChild(hi);
            if(bar&&bar.parentNode)bar.parentNode.removeChild(bar);
          }
          cancelBtn.addEventListener('click',function(e){e.preventDefault();e.stopPropagation();cleanup();},true);
          function onHover(ev){
            if(ev.target===bar||bar.contains(ev.target))return;
            var pt=(ev.touches&&ev.touches[0])?ev.touches[0]:ev;
            var el=document.elementFromPoint(pt.clientX,pt.clientY)||ev.target;
            showHighlight(el);
          }
          function onTap(ev){
            if(ev.target===bar||bar.contains(ev.target))return;
            ev.preventDefault();ev.stopPropagation();ev.stopImmediatePropagation();
            var found=findCandidate(ev.target)||lastTarget;
            if(found&&found.sel){
              try{
                var matches=document.querySelectorAll(found.sel);
                for(var i=0;i<matches.length;i++){
                  matches[i].style.setProperty('display','none','important');
                }
              }catch(_){
                found.el.style.setProperty('display','none','important');
              }
              try{if(window.__yueChannel)window.__yueChannel.postMessage(JSON.stringify({type:'ELEMENT_PICKED',host:location.hostname,selector:found.sel}));}catch(_){}
            }
            cleanup();
          }
          document.addEventListener('pointerdown',onHover,true);
          document.addEventListener('touchstart',onHover,true);
          document.addEventListener('touchmove',onHover,true);
          document.addEventListener('click',onTap,true);
        })();
    """

    fun activate(wv: WebView) {
        val ctx = wv.context
        val hintJson = org.json.JSONObject.quote(ctx.getString(vn.tp.yue.R.string.blocker_tap_hint))
        val cancelJson = org.json.JSONObject.quote(ctx.getString(vn.tp.yue.R.string.cancel))
        val js = PICKER_JS.replace("__HINT__", hintJson).replace("__CANCEL__", cancelJson)
        wv.evaluateJavascript(js, null)
    }
}
