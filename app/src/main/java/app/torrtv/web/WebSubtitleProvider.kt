package app.torrtv.web

import app.torrtv.core.Http
import app.torrtv.core.Http.await
import app.torrtv.data.subs.*
import okhttp3.Request
import org.json.JSONObject
import java.io.IOException
import java.net.URI

/** Public subtitle tracks from the selected page; never searches or spends another provider's quota. */
class WebSubtitleProvider : SubtitleProvider {
    override val id = "web_track"
    override val name = "Субтитри от сайта"
    override fun configured() = false
    override suspend fun search(q: SubtitleQuery) = emptyList<SubtitleResult>()
    override suspend fun download(r: SubtitleResult, q: SubtitleQuery): List<SubFile> {
        val j = JSONObject(r.ref)
        val url = j.getString("url")
        val referer = j.getString("page")
        require(publicUrl(url) && publicUrl(referer)) { "Невалиден адрес на субтитрите" }
        val req = Request.Builder().url(url).header("Referer", referer).header("User-Agent", Http.BROWSER_UA).build()
        val bytes = Http.client.newCall(req).await().use { response ->
            if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
            val body = response.body ?: throw IOException("Празен субтитър")
            require(body.contentLength() <= 6 * 1024 * 1024) { "Прекалено голям файл" }
            body.byteStream().use { input ->
                val out = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                while (out.size() <= 6 * 1024 * 1024) {
                    val n = input.read(buffer); if (n < 0) break
                    out.write(buffer, 0, n)
                }
                out.toByteArray()
            }
        }
        require(bytes.size <= 6 * 1024 * 1024) { "Прекалено голям файл" }
        val text = SubText.decode(bytes, j.optString("lang").ifBlank { "bg" })
        val ext = when {
            text.trimStart().startsWith("WEBVTT") -> "vtt"
            text.contains("[Script Info]", ignoreCase = true) -> "ass"
            Regex("\\d{1,2}:\\d{2}:\\d{2}[,.]\\d{3}\\s*-->").containsMatchIn(text) -> "srt"
            else -> throw IOException("Отговорът не е файл със субтитри")
        }
        return listOf(SubFile("site.$ext", text.toByteArray(Charsets.UTF_8)))
    }
    companion object {
        fun publicUrl(s: String): Boolean = try {
            val u = URI(s)
            val h = u.host?.lowercase().orEmpty()
            u.scheme in setOf("https", "http") && u.rawUserInfo == null && h.contains('.') &&
                !h.startsWith("[") && !h.endsWith(".local") && h != "localhost" &&
                !h.matches(Regex("(?:\\d{1,3}\\.){3}\\d{1,3}"))
        } catch (_: Exception) { false }
        /** Субтитри, които страницата показва (етикет <track>, JW Player, PlayerJS): адрес, страница, език, етикет. */
        class Candidate(val url: String, val page: String, val lang: String, val label: String)

        /**
         * Съобщението от страницата → кандидат. Езикът е кодът от сайта или от етикета; "" значи, че ще се разбере
         * от текста. Само публични адреси (не 127.0.0.1, не file:).
         */
        fun candidate(json: String): Candidate? = try {
            val j = JSONObject(json)
            val url = j.optString("url")
            val page = j.optString("page")
            val label = j.optString("label").take(80)
            if (!publicUrl(url) || !publicUrl(page)) null
            else {
                val lang = SiteSubs.normLang(j.optString("lang")).ifBlank { SiteSubs.langFromName(label).ifBlank { SiteSubs.langFromName(url) } }
                Candidate(url, page, lang, label)
            }
        } catch (_: Exception) { null }

        val probeScript = """
            (function(){
              if(window.__torrtvSubs)return;window.__torrtvSubs=true;
              var seen={},count=0;
              function emit(url,lang,label){
                if(!url||!/^https?:/i.test(url)||seen[url]||count>=24)return;seen[url]=true;count++;
                console.info('TORRTV_SUB:'+JSON.stringify({url:url,page:location.href,lang:lang||'',label:label||''}));
              }
              function scan(){
                document.querySelectorAll('track[src]').forEach(function(t){if(!/^(metadata|chapters|descriptions)${'$'}/i.test(t.kind||''))emit(t.src,t.srclang,t.label);});
                try {
                  var raw = typeof playerjsSubtitle==='string' ? playerjsSubtitle : '';
                  raw.split(',').forEach(function(part){var m=part.match(/^\[([^\]]+)\](https?:\/\/.+)${'$'}/);if(m)emit(m[2],'',m[1]);});
                }catch(e){}
                try { if(typeof window.jwplayer==='function') {
                  var list=window.jwplayer().getPlaylist()||[];
                  list.forEach(function(item){(item.tracks||[]).forEach(function(t){
                    if(t.kind==='captions'||t.kind==='subtitles')emit(t.file,t.srclang||t.language,t.label);
                  });});
                }}catch(e){}
              }
              window.__torrtvScanSubs=scan;
              // Най-много веднъж в секунда и само първите 3 минути: страницата на плеъра се променя непрекъснато.
              var scheduled=false,mo=new MutationObserver(function(){if(scheduled)return;scheduled=true;setTimeout(function(){scheduled=false;scan();},1000);});
              mo.observe(document,{childList:true,subtree:true});
              var iv=setInterval(scan,3000);scan();
              setTimeout(function(){mo.disconnect();clearInterval(iv);},180000);
            })();
        """.trimIndent()
    }
}
