package vn.tp.yue.userscripts

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import vn.tp.yue.data.YuePrefsClient
import vn.tp.yue.nativecore.YueNative

/**
 * In-memory cache & sandboxed GM_* shim builder for user extensions (.user.js).
 * Matching runs inside native core (Match Pattern + Wildcard + Regex).
 */
object YueUserscriptEngine {

    @Volatile
    private var cachedScripts: List<YuePrefsClient.UserscriptEntry> = emptyList()

    @Volatile
    private var cacheLoadedAtMs: Long = 0L

    fun invalidate() {
        cacheLoadedAtMs = 0L
    }

    private fun ensureLoaded(ctx: Context): List<YuePrefsClient.UserscriptEntry> {
        val now = System.currentTimeMillis()
        if (cacheLoadedAtMs == 0L || now - cacheLoadedAtMs > 5_000L) {
            cachedScripts = YuePrefsClient.loadUserscripts(ctx)
            cacheLoadedAtMs = now
        }
        return cachedScripts
    }

    fun matchingScripts(ctx: Context, url: String, runAt: String? = null): List<YuePrefsClient.UserscriptEntry> {
        if (!url.startsWith("http://") && !url.startsWith("https://")) return emptyList()
        val all = ensureLoaded(ctx)
        if (all.isEmpty()) return emptyList()
        return all.filter { s ->
            s.enabled &&
                (runAt == null || s.runAt.equals(runAt, ignoreCase = true)) &&
                YueNative.nativeUserscriptMatchUrl(url, s.matchRules, s.includeRules, s.excludeRules)
        }
    }

    fun buildDocumentStartPayload(ctx: Context, url: String): JSONArray {
        val arr = JSONArray()
        for (s in matchingScripts(ctx, url, "document-start")) {
            arr.put(wrapScriptJs(s))
        }
        return arr
    }

    fun buildDocumentEndJs(ctx: Context, url: String): String {
        val list = matchingScripts(ctx, url, "document-end")
        if (list.isEmpty()) return ""
        return buildString {
            for (s in list) {
                append(wrapScriptJs(s)).append('\n')
            }
        }
    }

    fun wrapScriptJs(script: YuePrefsClient.UserscriptEntry): String {
        val nameJson = JSONObject.quote(script.name)
        val verJson = JSONObject.quote(script.version)
        val prefixJson = JSONObject.quote("__yue_gm_${script.id}_")
        return """
            (function(){
              var __k='__yue_us_ran_' + ${script.id};
              if(window[__k])return;
              window[__k]=true;
              try{
                var __pfx=$prefixJson;
                var GM_info={script:{name:$nameJson,version:$verJson},scriptHandler:'Yue'};
                var GM_addStyle=function(css){
                  try{
                    var st=document.createElement('style');
                    st.textContent=css||'';
                    (document.head||document.documentElement).appendChild(st);
                  }catch(_){}
                };
                var GM_getValue=function(k,def){
                  try{
                    var raw=localStorage.getItem(__pfx+k);
                    return raw===null?def:JSON.parse(raw);
                  }catch(_){return def;}
                };
                var GM_setValue=function(k,v){
                  try{localStorage.setItem(__pfx+k,JSON.stringify(v));}catch(_){}
                };
                var GM_deleteValue=function(k){
                  try{localStorage.removeItem(__pfx+k);}catch(_){}
                };
                var GM_openInTab=function(u){
                  try{window.open(u,'_blank');}catch(_){}
                };
                var unsafeWindow=window;
                ${script.code}
              }catch(e){}
            })();
        """.trimIndent()
    }
}
