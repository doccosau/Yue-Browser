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
          hi.style.cssText='position:fixed;pointer-events:none;z-index:2147483647;border:2px solid #1E6F78;background:rgba(30,111,120,0.22);display:none;';
          document.documentElement.appendChild(hi);
          function safeSelector(el){
            if(!el||el.nodeType!==1)return '';
            if(el.id&&/^[A-Za-z_][A-Za-z0-9_-]{1,60}$/.test(el.id))return '#'+el.id;
            var tag=el.tagName.toLowerCase();
            if(el.classList&&el.classList.length){
              for(var i=0;i<el.classList.length;i++){
                var c=el.classList[i];
                if(/^[A-Za-z_][A-Za-z0-9_-]{2,60}$/.test(c))return tag+'.'+c;
              }
            }
            return '';
          }
          function cleanup(){
            window.__yuePickerActive=false;
            document.removeEventListener('click',onTap,true);
            if(hi&&hi.parentNode)hi.parentNode.removeChild(hi);
          }
          function onTap(ev){
            ev.preventDefault();ev.stopPropagation();ev.stopImmediatePropagation();
            var cur=ev.target, sel='';
            while(cur&&cur!==document.body&&cur!==document.documentElement){
              sel=safeSelector(cur);
              if(sel)break;
              cur=cur.parentElement;
            }
            if(sel&&cur){
              cur.style.setProperty('display','none','important');
              try{if(window.__yueChannel)window.__yueChannel.postMessage(JSON.stringify({type:'ELEMENT_PICKED',host:location.hostname,selector:sel}));}catch(_){}
            }
            cleanup();
          }
          document.addEventListener('click',onTap,true);
        })();
    """

    fun activate(wv: WebView) {
        wv.evaluateJavascript(PICKER_JS, null)
    }
}
