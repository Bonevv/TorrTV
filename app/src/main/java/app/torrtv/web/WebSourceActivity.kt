package app.torrtv.web

import android.annotation.SuppressLint
import android.app.AlertDialog
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.CookieManager
import android.webkit.JsResult
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import app.torrtv.core.AppLog
import app.torrtv.state.Graph
import app.torrtv.state.Library
import java.io.ByteArrayInputStream
import kotlin.concurrent.thread

/**
 * Гледане от уеб сайт: страницата се отваря в WebView, реклами и изскачащи прозорци се блокират, а курсорът се
 * движи с дистанционното. Щом страницата поиска видео поток (m3u8 / mpd / mp4), той се предава на вградения плеър -
 * без реклами, със същите заглавки и с нашите субтитри. Ако потокът не се улови, видеото си върви в самата страница.
 *
 * Отделен екран, който нищо не споделя с торентите: ако нещо тук се счупи, торентите не се пипат.
 */
class WebSourceActivity : AppCompatActivity() {

    /** Намерено видео: адрес, заглавките на страницата и вид (плейлист HLS/DASH или файл). */
    private class Cap(val url: String, val headers: Map<String, String>, val kind: Int) {
        val playlist: Boolean get() = kind != StreamCheck.FILE
    }

    private val ui = Handler(Looper.getMainLooper())
    private lateinit var root: FrameLayout
    private var web: WebView? = null
    private lateinit var cursor: CursorView
    private lateinit var bar: TextView
    private lateinit var banner: TextView
    private lateinit var playerLoading: TextView
    private var playerReady = false
    private var discoveringCatalog = false
    private val failedPlayers = HashSet<String>()
    private val playerOnly get() = sources.getOrNull(idx)?.playerOnly == true
    private val originalPlayer get() = sources.getOrNull(idx)?.originalPlayer == true
    private val stayOnSite get() = pending?.stayOnSite == true
    private val playerScript by lazy { assets.open("bg-player.js").bufferedReader().use { it.readText() } }
    private val mediaScript by lazy { assets.open("web-media.js").bufferedReader().use { it.readText() } }

    private var sources: List<WebSources.Source> = emptyList()
    private var idx = 0
    private var pageUrl: String? = null
    private var pageDone = false
    private var captured: Cap? = null
    private val siteSubtitles = LinkedHashMap<String, app.torrtv.data.subs.SubtitleResult>()
    private var countdown = 0
    private var handedOff = false
    private var asked = false
    private var hinted = false
    private var switchHinted = false
    private var pending: WebPlay.Pending? = null
    private var ownBases: Set<String> = emptySet()
    /** Домейнът, на който плеърът на текущия сайт се премести още при зареждане (сървърно пренасочване). */
    private var movedBase: String? = null
    private var blockedCount = 0

    /** Брояч на зарежданията: закъснели отговори от предишния сайт не пипат следващия. */
    @Volatile
    private var loadGen = 0
    private var loadStarted = 0L
    private var lastProgress = 0
    private var jsErrors = 0
    /** Видео над 5 минути тръгна в самата страница (за подредбата на сайтовете). */
    private var playedHere = false
    /** Проверка на намереното видео: реклама ли е, защитено ли е. */
    private var checking = false
    private val capQueue = ArrayDeque<Cap>()
    private val capSeen = HashSet<String>()
    /** Последното намерено видео, дори да не е минало проверката (за ръчно пускане от менюто). */
    private var lastCandidate: Cap? = null
    private var lockedNote: String? = null
    private var lockedHinted = false
    /** Заглавките на последните заявки на страницата: с тях се тегли видеото, намерено по съдържание. */
    private val seenHeaders = object : LinkedHashMap<String, Map<String, String>>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Map<String, String>>?) = size > 300
    }
    private val subSeen = HashSet<String>()
    private var subChecks = 0
    private var subWaits = 0
    private var netScript: androidx.webkit.ScriptHandler? = null
    /** Скриптът, който пази мястото на гледане в плеъра на сайта и продължава оттам (виж [POS_JS]). */
    private var posScript: androidx.webkit.ScriptHandler? = null
    /** Докъде е стигнато в плеъра на сайта (мс); 0 = видеото още не е тръгнало. */
    private var lastPosMs = 0L
    private val titleKey by lazy {
        pending?.req?.media?.let { WebHealth.titleKey(it.type == app.torrtv.data.MediaType.TV, it.id) }
    }
    /** Обикновен уеб плеър (не БГ сайт и не директно видео): само той се следи и подрежда. */
    private val tracked: Boolean
        get() = sources.getOrNull(idx)?.let { !it.playerOnly && !it.originalPlayer && !it.direct && !it.bgAudio } == true

    // курсор
    private var cx = 0f
    private var cy = 0f
    private var hovering = false
    private var okLong = false
    private var customView: View? = null
    private var customCallback: WebChromeClient.CustomViewCallback? = null

    private val density get() = resources.displayMetrics.density

    /** Размери за екран с плътност 2 (1080p телевизор), пренесени към действителната плътност - като текста (sp). */
    private fun px(v: Int): Int = (v * density / 2f).toInt()

    private val loadTimeout = object : Runnable {
        override fun run() {
            if (pageDone) return
            val waited = SystemClock.uptimeMillis() - loadStarted
            // Страницата се зарежда, но бавно (слаб телевизор, тежка страница): още време, най-много 25 секунди общо.
            if (lastProgress >= 40 && waited < 25_000) {
                ui.postDelayed(this, 25_000 - waited)
                return
            }
            AppLog.d("web", "${sources[idx].host}: не се зареди за ${waited / 1000} секунди")
            nextSource("не се зареди")
        }
    }
    private val hideCursor = Runnable { cursor.visibility = View.GONE }
    private val playerTimeout = Runnable {
        if (playerOnly && !playerReady) nextSource("Не е намерен работещ плеър")
    }
    private val tickCountdown = object : Runnable {
        override fun run() {
            if (countdown <= 0) return
            countdown--
            if (countdown == 0) handOff() else {
                showCountdown()
                ui.postDelayed(this, 1000)
            }
        }
    }
    private val mp4Wait = Runnable {
        // Само видео файл (без плейлист) за 8 секунди: най-вероятно е истинското видео.
        val c = captured
        if (c != null && !c.playlist && !handedOff) onCaptured()
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val p = WebPlay.pending
        if (p == null) {
            finish()
            return
        }
        pending = p
        sources = p.sources
        idx = p.start
        ownBases = sources.map { AdBlock.baseOf(it.host) }.toSet()

        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        root = FrameLayout(this)
        root.setBackgroundColor(Color.BLACK)
        setContentView(root)
        WindowInsetsControllerCompat(window, window.decorView).hide(WindowInsetsCompat.Type.systemBars())

        val w = try {
            WebView(this)
        } catch (e: Throwable) {
            AppLog.e("web", "няма WebView", e)
            Toast.makeText(this, "Този телевизор няма WebView, затова уеб сайтовете не могат да се отворят.", Toast.LENGTH_LONG).show()
            finish()
            return
        }
        web = w
        w.setBackgroundColor(Color.BLACK)
        w.isVerticalScrollBarEnabled = false
        w.isHorizontalScrollBarEnabled = false
        w.overScrollMode = View.OVER_SCROLL_NEVER
        // WebView не взима фокус: стрелките движат нашия курсор, а не фокуса в страницата.
        w.isFocusable = false
        w.isFocusableInTouchMode = false
        val s = w.settings
        s.javaScriptEnabled = true
        s.domStorageEnabled = true
        s.setGeolocationEnabled(false)
        s.allowFileAccess = false
        s.allowContentAccess = false
        s.mediaPlaybackRequiresUserGesture = false
        s.loadWithOverviewMode = true
        s.useWideViewPort = true
        s.setSupportMultipleWindows(false)
        s.javaScriptCanOpenWindowsAutomatically = false
        s.mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
        s.userAgentString = DESKTOP_UA
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(w, true)
        w.webViewClient = client
        w.webChromeClient = chrome
        if (androidx.webkit.WebViewFeature.isFeatureSupported(androidx.webkit.WebViewFeature.DOCUMENT_START_SCRIPT)) {
            // По-малко работа за телевизора: съобщенията на страницата за отстраняване на грешки не се пращат никъде.
            androidx.webkit.WebViewCompat.addDocumentStartJavaScript(w, QUIET_JS, setOf("*"))
            androidx.webkit.WebViewCompat.addDocumentStartJavaScript(w, WebSubtitleProvider.probeScript, setOf("*"))
            androidx.webkit.WebViewCompat.addDocumentStartJavaScript(w,
                "window.__torrtvPlayerOnly=" + playerOnly + ";window.__torrtvOriginalPlayer=" + originalPlayer + ";" + playerScript, setOf("*"))
        }
        root.addView(w, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        cursor = CursorView(this)
        val cs = (34 * density).toInt()
        root.addView(cursor, FrameLayout.LayoutParams(cs, cs))
        bar = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 12f
            setPadding(px(24), px(10), px(24), px(10))
            background = GradientDrawable().apply { cornerRadius = px(40).toFloat(); setColor(0xB3101521.toInt()) }
        }
        root.addView(bar, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.START).apply {
            setMargins(px(28), px(24), 0, 0)
        })
        banner = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 15f
            gravity = Gravity.CENTER
            setPadding(px(36), px(18), px(36), px(18))
            background = GradientDrawable().apply { cornerRadius = px(50).toFloat(); setColor(0xE6101521.toInt()) }
            visibility = View.GONE
        }
        root.addView(banner, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
            setMargins(0, 0, 0, px(48))
        })
        // Opaque from the first frame: catalogue discovery must never flash on screen.
        playerLoading = TextView(this).apply {
            setBackgroundColor(Color.BLACK); setTextColor(Color.WHITE); textSize = 18f
            gravity = Gravity.CENTER; text = "Зареждане на плеъра…"
            visibility = View.GONE
        }
        root.addView(playerLoading, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        root.post {
            cx = root.width / 2f
            cy = root.height / 2f
            placeCursor()
            pokeCursor()
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when {
                    customView != null -> chrome.onHideCustomView()
                    countdown > 0 -> {
                        cancelCountdown()
                        showBanner("Остани в страницата. Задръж OK за менюто и избери „Пусни във вградения плеър“.", 5000)
                    }
                    else -> finish()
                }
            }
        })

        load()
        if (!playerOnly) showBanner("Стрелките движат курсора, OK е клик. Задръж OK за меню (друг сайт, вграден плеър). Назад затваря.", 7000)
    }

    // ---------- Зареждане и смяна на сайт ----------

    private fun load() {
        val w = web ?: return
        val src = sources[idx]
        updatePosScript()
        playerReady = false
        discoveringCatalog = src.discoveryPage.isNotBlank()
        w.settings.loadsImagesAutomatically = !discoveringCatalog
        w.settings.blockNetworkImage = discoveringCatalog
        playerLoading.visibility = if (playerOnly) View.VISIBLE else View.GONE
        bar.visibility = if (playerOnly) View.GONE else View.VISIBLE
        pageDone = false
        movedBase = null
        captured = null
        siteSubtitles.clear()
        pageUrl = null
        asked = false
        hinted = false
        loadGen++
        loadStarted = SystemClock.uptimeMillis()
        lastProgress = 0
        jsErrors = 0
        playedHere = false
        checking = false
        capQueue.clear()
        capSeen.clear()
        lastCandidate = null
        lockedNote = null
        lockedHinted = false
        synchronized(seenHeaders) { seenHeaders.clear() }
        subSeen.clear()
        subChecks = 0
        subWaits = 0
        updateNetScript()
        cancelCountdown()
        ui.removeCallbacks(mp4Wait)
        ui.removeCallbacks(loadTimeout)
        ui.removeCallbacks(playerTimeout)
        // Мъртъв сайт се прескача за 12 секунди (БГ плеърите имат повече стъпки - 25).
        ui.postDelayed(loadTimeout, if (playerOnly) 25_000 else 12_000)
        if (playerOnly) ui.postDelayed(playerTimeout, 25_000)
        updateBar("зарежда…")
        AppLog.d("web", "зареждам ${src.label} (${idx + 1}/${sources.size})")
        if (playerOnly && !discoveringCatalog) loadPlayerFrame(src.url, src.headers["Referer"] ?: src.url)
        else w.loadUrl(src.discoveryPage.ifBlank { src.url }, src.headers)
    }

    private fun loadPlayerFrame(url: String, referer: String) {
        if (!WebSubtitleProvider.publicUrl(url) || BgPlayerPresentation.catalogue(url) || AdBlock.isBlocked(Uri.parse(url).host)) return
        discoveringCatalog = false
        web?.settings?.loadsImagesAutomatically = true
        web?.settings?.blockNetworkImage = false
        web?.loadDataWithBaseURL(referer.substringBefore('#'), BgPlayerPresentation.shell(url), "text/html", "utf-8", null)
    }

    /** Търсенето на видео по съдържание е само за обикновените сайтове; БГ сайтовете остават както са. */
    private fun updateNetScript() {
        val w = web ?: return
        if (!androidx.webkit.WebViewFeature.isFeatureSupported(androidx.webkit.WebViewFeature.DOCUMENT_START_SCRIPT)) return
        if (originalPlayer) {
            netScript?.remove()
            netScript = null
        } else if (netScript == null) {
            netScript = try {
                androidx.webkit.WebViewCompat.addDocumentStartJavaScript(w, mediaScript, setOf("*"))
            } catch (e: Exception) {
                AppLog.w("web", "скриптът за видео не се сложи", e)
                null
            }
        }
    }

    /**
     * Излизане от сайта към друг: ако не е тръгнало видео, за подредбата това е неуспех. Само изрична причина
     * (грешка, не се зареди) или ръчна смяна след заредена страница; „Назад“ не се брои.
     */
    private fun leaving(why: String) {
        if (!tracked || playedHere || handedOff) return
        if (why.isNotBlank()) WebHealth.failed(sources[idx].host, why)
        else if (pageDone) WebHealth.failed(sources[idx].host, "сменен без видео")
    }

    private fun nextSource(why: String) {
        leaving(why)
        if (playerOnly) {
            if (why.isNotBlank()) failedPlayers.add(sources[idx].key)
            val next = (1 until sources.size).map { (idx + it) % sources.size }
                .firstOrNull { sources[it].playerOnly && sources[it].key !in failedPlayers }
            if (next == null) {
                Toast.makeText(this, why.ifBlank { "Няма друг плеър" }, Toast.LENGTH_LONG).show()
                if (why.isNotBlank()) finish()
                return
            }
            idx = next
            Toast.makeText(this, (if (why.isNotBlank()) "$why → " else "") + "плеър ${idx + 1}/${sources.size}: ${sources[idx].label}", Toast.LENGTH_SHORT).show()
            load()
            return
        }
        if (sources.size < 2) {
            if (why.isNotBlank()) Toast.makeText(this, "Няма друг сайт. $why", Toast.LENGTH_LONG).show()
            return
        }
        idx = (idx + 1) % sources.size
        Toast.makeText(this, (if (why.isNotBlank()) "$why → " else "") + "сайт ${idx + 1}/${sources.size}: ${sources[idx].host}", Toast.LENGTH_SHORT).show()
        load()
    }

    private fun updateBar(state: String) {
        bar.text = "${sources[idx].host}  (${idx + 1}/${sources.size})  ·  $state"
    }

    // ---------- Клиент на страницата ----------

    /** Грешките от предишен сайт, които идват със закъснение, не бива да прескачат следващия. */
    private fun isCurrent(r: WebResourceRequest): Boolean {
        val base = AdBlock.baseOf(r.url.host)
        return base == AdBlock.baseOf(Uri.parse(sources[idx].key).host) || base == movedBase
    }

    private val client = object : WebViewClient() {
        override fun shouldInterceptRequest(view: WebView, r: WebResourceRequest): WebResourceResponse? {
            val host = r.url.host
            // Допълнителният списък важи само за оригиналните плеъри на БГ сайтовете; другите източници са без промяна.
            if (AdBlock.isBlocked(host) || originalPlayer && AdBlock.isBlockedInBgPlayer(host)) {
                blockedCount++
                return WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
            }
            if (!originalPlayer && !handedOff) {
                remember(r)
                maybeRecord(r)
                maybeSub(r)
            }
            return null
        }

        override fun shouldOverrideUrlLoading(view: WebView, r: WebResourceRequest): Boolean {
            if (playerOnly && BgPlayerPresentation.catalogue(r.url.toString())) return true
            if (!r.isForMainFrame) return false
            val host = r.url.host ?: return true
            val base = AdBlock.baseOf(host)
            // Главната страница не може да бъде пренасочена към чужд сайт (реклами). Други огледала на източниците са позволени.
            val ok = base in ownBases || AdBlock.baseOf(Uri.parse(pageUrl ?: sources[idx].url).host) == base
            if (!ok && r.isRedirect && !pageDone && !AdBlock.isBlocked(host)) {
                // Сървърът на самия плеър го премества на друг свой адрес още при зареждане (напр. 2embed.cc → 2embed.stream).
                // Без това страницата оставаше черна. Пренасочванията след зареждане (реклами при клик) остават блокирани.
                AppLog.d("web", "плеърът се премести на $host - разрешено")
                ownBases = ownBases + base
                movedBase = base
                return false
            }
            if (!ok) AppLog.d("web", "блокирано пренасочване към $host")
            return !ok
        }

        override fun onPageStarted(view: WebView, url: String?, favicon: android.graphics.Bitmap?) {
            pageUrl = url
        }

        override fun onPageFinished(view: WebView, url: String?) {
            if (url == null || !url.startsWith("http")) return
            view.evaluateJavascript(WebSubtitleProvider.probeScript, null)
            if (playerOnly) view.evaluateJavascript("window.__torrtvPlayerOnly=true;window.__torrtvOriginalPlayer="+originalPlayer+";" + playerScript, null)
            if (posScript == null) view.evaluateJavascript(posJs(), null)
            pageDone = true
            ui.removeCallbacks(loadTimeout)
            updateBar("готово · блокирани реклами: $blockedCount")
        }

        override fun onReceivedError(view: WebView, r: WebResourceRequest, e: WebResourceError) {
            if (r.isForMainFrame && isCurrent(r)) {
                AppLog.d("web", "${sources[idx].host}: грешка ${e.errorCode} ${e.description}")
                ui.post { nextSource("не се отвори") }
            }
        }

        override fun onReceivedHttpError(view: WebView, r: WebResourceRequest, e: WebResourceResponse) {
            if (r.isForMainFrame && e.statusCode >= 400 && isCurrent(r)) {
                AppLog.d("web", "${sources[idx].host}: HTTP ${e.statusCode}")
                ui.post { nextSource("сайтът върна грешка ${e.statusCode}") }
            }
        }

        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
            AppLog.d("web", "страницата беше спряна от системата (малко памет)")
            Toast.makeText(this@WebSourceActivity, "Страницата беше спряна от системата (малко памет).", Toast.LENGTH_LONG).show()
            finish()
            return true
        }
    }

    private val chrome = object : WebChromeClient() {
        override fun onConsoleMessage(message: android.webkit.ConsoleMessage): Boolean {
            val text = message.message()
            if (playerOnly && text.startsWith("TORRTV_PLAYER:")) {
                try {
                    val data = org.json.JSONObject(text.removePrefix("TORRTV_PLAYER:"))
                    if (data.optBoolean("ready")) {
                        playerReady = true
                        playerLoading.visibility = View.GONE
                        ui.removeCallbacks(playerTimeout)
                        // A frame that loads can still hold a dead video; switching must be obvious on a remote.
                        if (!switchHinted && sources.count { it.playerOnly } > 1) {
                            switchHinted = true
                            showBanner("Ако видеото не тръгне: CH+/CH− или задръж OK → „Следващ плеър“.", 7000)
                        }
                    } else if (discoveringCatalog && data.has("url")) {
                        loadPlayerFrame(data.getString("url"), data.optString("page", sources[idx].discoveryPage))
                    }
                } catch (ex: Exception) { AppLog.w("web", "съобщение от плеъра", ex) }
                return true
            }
            if (text.startsWith("TORRTV_SUB:")) {
                WebSubtitleProvider.candidate(text.removePrefix("TORRTV_SUB:"))?.let { c ->
                    offerSub(c.url, c.page, headersFor(c.url, c.page), c.lang, c.label)
                }
                return true
            }
            if (text.startsWith("TORRTV_MEDIA:")) {
                onMediaMessage(text.removePrefix("TORRTV_MEDIA:"))
                return true
            }
            if (text.startsWith("TORRTV_PLAYING:")) {
                onPagePlaying()
                return true
            }
            if (text.startsWith("TORRTV_POS:")) {
                onPagePosition(text.removePrefix("TORRTV_POS:"))
                return true
            }
            // Грешките на страницата (счупен плеър, стар браузър): първите няколко отиват в дневника.
            if (message.messageLevel() == android.webkit.ConsoleMessage.MessageLevel.ERROR && jsErrors < 6) {
                jsErrors++
                AppLog.d("web", "грешка в страницата: ${text.take(160)} (${message.sourceId().substringAfterLast('/').take(40)}:${message.lineNumber()})")
            }
            // Останалото от страницата не отива в системния дневник: по-малко работа за телевизора.
            return true
        }
        override fun onCreateWindow(view: WebView, isDialog: Boolean, isUserGesture: Boolean, resultMsg: android.os.Message): Boolean = false // без изскачащи прозорци

        override fun onJsAlert(view: WebView, url: String, message: String, result: JsResult): Boolean {
            result.cancel()
            return true
        }

        override fun onJsConfirm(view: WebView, url: String, message: String, result: JsResult): Boolean {
            result.cancel()
            return true
        }

        override fun onJsPrompt(view: WebView, url: String, message: String, defaultValue: String?, result: android.webkit.JsPromptResult): Boolean {
            result.cancel()
            return true
        }

        override fun onProgressChanged(view: WebView, newProgress: Int) {
            if (!pageDone && newProgress >= 85) {
                // Достатъчно е заредена - не чакаме реклами и проследяване да „довършат“.
                pageDone = true
                ui.removeCallbacks(loadTimeout)
                updateBar("готово · блокирани реклами: $blockedCount")
            } else if (!pageDone) updateBar("зарежда $newProgress%")
            lastProgress = newProgress
        }

        // Видео на цял екран от страницата
        override fun onShowCustomView(v: View, cb: CustomViewCallback) {
            if (customView != null) {
                cb.onCustomViewHidden()
                return
            }
            customView = v
            customCallback = cb
            web?.visibility = View.INVISIBLE
            root.addView(v, 1, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        }

        override fun onHideCustomView() {
            val v = customView ?: return
            root.removeView(v)
            customView = null
            customCallback?.onCustomViewHidden()
            customCallback = null
            web?.visibility = View.VISIBLE
        }
    }

    // ---------- Прихващане на видео поток ----------

    /** Referer, Origin и User-Agent на заявката - същите заглавки трябват и на вградения плеър. */
    private fun pickHeaders(r: WebResourceRequest): Map<String, String> {
        val h = HashMap<String, String>()
        r.requestHeaders?.forEach { (k, v) ->
            when {
                k.equals("Referer", true) -> h["Referer"] = v
                k.equals("Origin", true) -> h["Origin"] = v
                k.equals("User-Agent", true) -> h["User-Agent"] = v
            }
        }
        val pu = pageUrl
        if (!h.containsKey("Referer") && pu != null) h["Referer"] = pu
        return h
    }

    private fun remember(r: WebResourceRequest) {
        val u = r.url.toString()
        if (!u.startsWith("http")) return
        val h = pickHeaders(r)
        synchronized(seenHeaders) { seenHeaders[u] = h }
    }

    /** Заглавките за адрес, съобщен от страницата: от самата заявка, иначе от рамката, която го е поискала. */
    private fun headersFor(url: String, page: String): Map<String, String> {
        synchronized(seenHeaders) { seenHeaders[url] }?.let { return it }
        val h = HashMap<String, String>()
        val ref = page.ifBlank { pageUrl.orEmpty() }
        if (ref.startsWith("http")) {
            h["Referer"] = ref
            val o = originOf(ref)
            if (o != null && o != originOf(url)) h["Origin"] = o
        }
        return h
    }

    private fun originOf(u: String): String? = try {
        val x = Uri.parse(u)
        if (x.scheme == null || x.host == null) null else x.scheme + "://" + x.host + (if (x.port > 0) ":" + x.port else "")
    } catch (_: Exception) {
        null
    }

    private fun maybeRecord(r: WebResourceRequest) {
        val url = r.url.toString()
        val kind = streamKind(url)
        if (kind == 0) return
        val low = url.lowercase()
        if (SKIP_HINTS.any { low.contains(it) }) return
        val h = pickHeaders(r)
        val gen = loadGen
        ui.post { if (gen == loadGen) offer(Cap(url, h, kind)) }
    }

    /** Файл със субтитри, поискан от плеъра на страницата (.vtt, .srt, .ass). */
    private fun maybeSub(r: WebResourceRequest) {
        val url = r.url.toString()
        if (!SiteSubs.isSubUrl(url)) return
        val h = pickHeaders(r)
        val page = h["Referer"] ?: pageUrl ?: return
        val gen = loadGen
        ui.post { if (gen == loadGen) offerSub(url, page, h, SiteSubs.langFromName(url), "") }
    }

    /** Видео, познато в страницата по съдържанието (плейлист без .m3u8 в адреса) или по дълъг <video>. */
    private fun onMediaMessage(json: String) {
        if (originalPlayer || handedOff) return
        val j = try {
            org.json.JSONObject(json)
        } catch (_: Exception) {
            return
        }
        val url = j.optString("url")
        if (!WebSubtitleProvider.publicUrl(url) || AdBlock.isBlocked(Uri.parse(url).host)) return
        val low = url.lowercase()
        if (SKIP_HINTS.any { low.contains(it) }) return
        val kind = when (j.optInt("kind")) {
            1 -> StreamCheck.HLS
            3 -> StreamCheck.DASH
            2 -> StreamCheck.FILE
            else -> return
        }
        offer(Cap(url, headersFor(url, j.optString("page")), kind))
    }

    /** Скриптът за мястото: от къде да продължи (сек) и колко най-малко трябва да е дълго видеото, за да не е реклама. */
    private fun posJs(): String {
        val r = pending?.req
        val from = maxOf(lastPosMs, r?.resumeMs ?: 0L) / 1000
        val min = maxOf(240, (r?.runtimeMin ?: 0) * 30)
        return "window.__torrtvResume=$from;window.__torrtvMinDur=$min;$POS_JS"
    }

    /** Слага наново скрипта за мястото (при всеки сайт): продължава от последното място, не от първото. */
    private fun updatePosScript() {
        val w = web ?: return
        if (!androidx.webkit.WebViewFeature.isFeatureSupported(androidx.webkit.WebViewFeature.DOCUMENT_START_SCRIPT)) return
        try {
            posScript?.remove()
            posScript = androidx.webkit.WebViewCompat.addDocumentStartJavaScript(w, posJs(), setOf("*"))
        } catch (e: Exception) {
            AppLog.w("web", "скриптът за мястото не се сложи", e)
            posScript = null
        }
    }

    /** Съобщение от плеъра на сайта: докъде е стигнато (за „Продължи гледане“) или че е продължил от запазеното място. */
    private fun onPagePosition(json: String) {
        val p = pending ?: return
        if (handedOff) return
        try {
            val j = org.json.JSONObject(json)
            if (j.has("seek")) {
                showBanner("Продължава от " + Library.fmt(j.optLong("seek") * 1000), 3500)
                return
            }
            val pos = (j.optDouble("t", 0.0) * 1000).toLong()
            val dur = (j.optDouble("d", 0.0) * 1000).toLong()
            if (pos <= 0 || dur <= 0) return
            lastPosMs = pos
            Library.saveProgress(p.req.copy(webOrigin = WebSources.point(sources[idx])), pos, dur)
        } catch (_: Exception) {
        }
    }

    /** Видеото тръгна в самата страница: сайтът работи (за подредбата). */
    private fun onPagePlaying() {
        if (playedHere || originalPlayer) return
        playedHere = true
        if (tracked) WebHealth.played(sources[idx].host, titleKey, native = false)
    }

    /** Ново видео от страницата: първо се проверява (реклама ли е, защитено ли е) и тогава се предлага. */
    private fun offer(c: Cap) {
        if (handedOff || originalPlayer) return
        if (capSeen.size >= 60 || !capSeen.add(c.url)) return
        if (lastCandidate?.playlist != true || c.playlist) lastCandidate = c
        AppLog.d("web", "поток: ${kindName(c.kind)} от ${Uri.parse(c.url).host}")
        pageDone = true
        ui.removeCallbacks(loadTimeout)
        if (c.playlist) capQueue.addFirst(c) else capQueue.addLast(c)
        pump()
    }

    private fun pump() {
        if (checking || handedOff) return
        val have = captured
        // Плейлистът е по-добър от видео файл; първият проверен плейлист се пази.
        if (have != null && have.playlist) {
            capQueue.clear()
            return
        }
        var next = capQueue.removeFirstOrNull() ?: return
        while (have != null && !next.playlist) next = capQueue.removeFirstOrNull() ?: return
        checking = true
        val gen = loadGen
        val headers = streamHeaders(next)
        thread(isDaemon = true, name = "stream-check") {
            val v = StreamCheck.check(next.url, next.kind, headers)
            ui.post {
                if (gen != loadGen || isFinishing || isDestroyed) return@post
                checking = false
                onVerdict(next, v)
                pump()
            }
        }
    }

    private fun onVerdict(c: Cap, v: StreamCheck.Verdict) {
        AppLog.d("web", "проверка на видеото (${kindName(c.kind)}): ${v.note}")
        when {
            v.ok -> {
                val found = if (v.kind != 0 && v.kind != c.kind) Cap(c.url, c.headers, v.kind) else c
                captured = found
                ui.removeCallbacks(mp4Wait)
                if (found.playlist) onCaptured() else ui.postDelayed(mp4Wait, 8000)
            }
            v.locked -> {
                lockedNote = v.note
                if (tracked) WebHealth.nativeFailed(sources[idx].host)
                if (!lockedHinted && !stayOnSite) {
                    lockedHinted = true
                    showBanner("Това видео се гледа само в плеъра на сайта (${v.note}).", 6000)
                }
            }
            // Реклама, трейлър или откъс: чака се следващото видео от страницата.
            else -> Unit
        }
    }

    /** Субтитри от страницата: свалят се, проверява се дали са цели и на какъв език са, и влизат най-отгоре. */
    private fun offerSub(url: String, page: String, headers: Map<String, String>, lang: String, label: String) {
        if (handedOff || originalPlayer || !WebSubtitleProvider.publicUrl(url)) return
        if (lang.isNotBlank() && lang !in SiteSubs.WANTED) return
        if (subSeen.size >= 24 || !subSeen.add(url)) return
        subChecks++
        val gen = loadGen
        val host = sources[idx].host
        val h = HashMap(headers)
        if (!h.containsKey("User-Agent")) h["User-Agent"] = DESKTOP_UA
        thread(isDaemon = true, name = "site-subs") {
            val a = try {
                SiteSubs.inspect(url, h, lang)
            } catch (_: Exception) {
                null
            }
            ui.post {
                if (gen != loadGen) return@post
                subChecks--
                if (a == null || !a.ok) {
                    AppLog.d("web", "субтитри от сайта - прескочени: ${a?.note ?: "не се отвориха"}")
                    return@post
                }
                // Езикът от самия текст е по-сигурен от етикета на сайта.
                val final = a.lang.ifBlank { lang }
                if (final !in SiteSubs.WANTED || siteSubtitles.size >= 16) return@post
                val r = SiteSubs.result(url, page, final, host, label)
                siteSubtitles[r.uid] = r
                AppLog.d("web", "субтитри от сайта: $final (${a.note})")
                WebHealth.subs(host, final)
            }
        }
    }

    /** Заглавките за вградения плеър: тези на страницата плюс бисквитките ѝ. */
    private fun streamHeaders(c: Cap): Map<String, String> {
        val headers = HashMap(c.headers)
        val cookie = try {
            CookieManager.getInstance().getCookie(c.url)
        } catch (_: Exception) {
            null
        }
        if (!cookie.isNullOrBlank() && !headers.containsKey("Cookie")) headers["Cookie"] = cookie
        if (!headers.containsKey("User-Agent")) headers["User-Agent"] = DESKTOP_UA
        return headers
    }

    private fun kindName(kind: Int) = when (kind) {
        StreamCheck.HLS -> "плейлист"
        StreamCheck.DASH -> "DASH"
        else -> "видео файл"
    }

    /** Страницата пусна видео: според настройката питаме, прехвърляме сами или само подсказваме. */
    private fun onCaptured() {
        if (originalPlayer) return
        if (stayOnSite) {
            // Отворено пак след грешка във вградения плеър: видеото остава тук, в плеъра на сайта.
            if (!hinted) {
                hinted = true
                showBanner("Видеото върви в плеъра на сайта. Ако спре, задръж OK за друг сайт.", 6000)
            }
            return
        }
        web?.evaluateJavascript("window.__torrtvScanSubs && window.__torrtvScanSubs()", null)
        if (playerOnly) {
            ui.postDelayed({ if (!handedOff && captured != null) handOff() }, 400)
            return
        }
        when (Graph.prefs.webHandoff) {
            1 -> startCountdown()
            2 -> if (!hinted) {
                hinted = true
                showBanner("Видеото е намерено. За вградения плеър задръж OK и избери „Пусни във вградения плеър“.", 6000)
            }
            else -> ask()
        }
    }

    private fun ask() {
        if (asked || handedOff) return
        asked = true
        val stay = {
            showBanner("Оставаш на сайта. Когато поискаш, задръж OK и избери „Пусни във вградения плеър“.", 6000)
        }
        AlertDialog.Builder(this)
            .setTitle("Видеото е намерено")
            .setMessage(
                "От ${sources[idx].host}.\n\nДа се пусне ли във вградения плеър? Там няма реклами, има твоите субтитри " +
                    "(с избор и синхрон) и таймер за заспиване." +
                    (if (siteSubtitles.isNotEmpty()) " Субтитрите от сайта също идват." else "")
            )
            .setPositiveButton("Вграден плеър") { _, _ -> handOff() }
            .setNegativeButton("Остани на сайта") { _, _ -> stay() }
            .setOnCancelListener { stay() }
            .show()
    }

    private fun startCountdown() {
        if (countdown > 0 || handedOff) return
        countdown = 4
        showCountdown()
        ui.removeCallbacks(tickCountdown)
        ui.postDelayed(tickCountdown, 1000)
    }

    private fun showCountdown() {
        showBanner("Видеото е намерено. Пуска се във вградения плеър след $countdown с  ·  Назад - остани в страницата", 0)
    }

    private fun cancelCountdown() {
        countdown = 0
        ui.removeCallbacks(tickCountdown)
        banner.visibility = View.GONE
    }

    /**
     * Предава потока на вградения плеър (със субтитри и със заглавките на страницата) и затваря тази страница.
     * [manual] - избрано от менюто: тогава може и видео, което проверката не е потвърдила.
     */
    private fun handOff(manual: Boolean = false) {
        if (originalPlayer || handedOff) return
        val c = captured ?: lastCandidate?.takeIf { manual }
        val p = pending
        if (c == null || p == null) {
            Toast.makeText(this, "Още не е намерено видео - пусни го в самата страница.", Toast.LENGTH_LONG).show()
            return
        }
        // Субтитрите от сайта още се проверяват: малко изчакване (най-много около 2 секунди).
        if (subChecks > 0 && subWaits < 7) {
            subWaits++
            if (subWaits == 1) showBanner("Взимам субтитрите от сайта…", 2500)
            ui.postDelayed({ handOff(manual) }, 300)
            return
        }
        handedOff = true
        cancelCountdown()
        val headers = streamHeaders(c)
        AppLog.d("web", "предавам на вградения плеър: ${Uri.parse(c.url).host}" + if (c === captured) "" else " (непроверено)")
        val captions = siteSubtitles.values.sortedBy { if (it.lang == "bg") 0 else 1 }
        // Субтитрите, намерени, докато страницата се зареждаше (при отварянето ѝ още ги нямаше).
        val found = p.req.feed?.results.orEmpty()
        val ours = if (p.req.subsLater && p.req.subs.isEmpty()) found.distinctBy { it.lang }.take(2) else p.req.subs
        val subs = if (Graph.prefs.subAuto) SiteSubs.pick(captions, ours) else p.req.subs
        val req = p.req.copy(
            allSubs = (captions + found + p.req.allSubs).distinctBy { it.uid },
            subs = subs,
            subsLater = p.req.subsLater && subs.isEmpty(),
            // „Продължи гледане“: вграденият плеър тръгва оттам, докъдето се е стигнало (и в страницата).
            resumeMs = maxOf(lastPosMs, p.req.resumeMs),
            webOrigin = WebSources.point(sources[idx])
        )
        Graph.stream.playWeb(c.url, headers, req, sources[idx].host, StreamCheck.mime(c.kind))
        finish()
    }

    // ---------- Меню (задръж OK) ----------

    private fun showMenu() {
        val items = ArrayList<String>()
        if (!originalPlayer) items.add(when {
            captured != null -> "Пусни във вградения плеър"
            lockedNote != null -> "Пусни във вградения плеър (защитено - може да не тръгне)"
            lastCandidate != null -> "Пусни във вградения плеър (непроверено)"
            else -> "Вграден плеър (още няма намерено видео)"
        })
        items.add(if (playerOnly) "Следващ плеър" else "Следващ сайт")
        items.add("Презареди")
        sources.forEachIndexed { i, s -> items.add((if (i == idx) "●  " else "○  ") + s.label) }
        items.add("Затвори")
        AlertDialog.Builder(this)
            .setTitle(if (playerOnly) "Плеър" else "Уеб сайт")
            .setItems(items.toTypedArray()) { _, which ->
                val offset = if (originalPlayer) 0 else 1
                when {
                    !originalPlayer && which == 0 -> handOff(manual = true)
                    which == offset -> nextSource("")
                    which == offset + 1 -> load()
                    which == items.size - 1 -> finish()
                    else -> {
                        val to = which - offset - 2
                        if (to != idx) leaving("")
                        idx = to
                        load()
                    }
                }
            }
            .show()
    }

    // ---------- Курсор ----------

    private class CursorView(ctx: Context) : View(ctx) {
        private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = Color.WHITE }
        private val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFE9B44C.toInt() }
        private val shade = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x66000000 }
        override fun onDraw(c: Canvas) {
            val m = width / 2f
            ring.strokeWidth = width / 12f
            c.drawCircle(m, m, m - ring.strokeWidth, shade)
            c.drawCircle(m, m, m - ring.strokeWidth, ring)
            c.drawCircle(m, m, width / 7f, dot)
        }
    }

    private fun placeCursor() {
        cursor.x = cx - cursor.width.coerceAtLeast((34 * density).toInt()) / 2f
        cursor.y = cy - cursor.height.coerceAtLeast((34 * density).toInt()) / 2f
    }

    private fun pokeCursor() {
        cursor.visibility = View.VISIBLE
        ui.removeCallbacks(hideCursor)
        ui.postDelayed(hideCursor, 6000)
    }

    private fun target(): View? = customView ?: web

    private fun moveCursor(code: Int, repeat: Int) {
        val w = root.width
        val h = root.height
        if (w <= 0 || h <= 0) return
        // Колкото по-дълго държиш бутона, толкова по-бързо върви.
        val step = (24 + minOf(repeat, 15) * 8) * maxOf(1f, w / 1280f)
        var nx = cx
        var ny = cy
        when (code) {
            KeyEvent.KEYCODE_DPAD_UP -> ny -= step
            KeyEvent.KEYCODE_DPAD_DOWN -> ny += step
            KeyEvent.KEYCODE_DPAD_LEFT -> nx -= step
            KeyEvent.KEYCODE_DPAD_RIGHT -> nx += step
            else -> return
        }
        // На края на екрана страницата се превърта.
        val wv = web
        if (customView == null && wv != null) {
            if (ny < 0) { wv.scrollBy(0, ny.toInt()); ny = 0f }
            if (ny > h - 1) { wv.scrollBy(0, (ny - (h - 1)).toInt()); ny = (h - 1).toFloat() }
            if (nx < 0) { wv.scrollBy(nx.toInt(), 0); nx = 0f }
            if (nx > w - 1) { wv.scrollBy((nx - (w - 1)).toInt(), 0); nx = (w - 1).toFloat() }
        }
        cx = nx.coerceIn(0f, (w - 1).toFloat())
        cy = ny.coerceIn(0f, (h - 1).toFloat())
        placeCursor()
        hover(cx, cy)
        pokeCursor()
    }

    /** Истинско движение на мишка: плеърите в страницата показват лентата си. */
    private fun hover(x: Float, y: Float) {
        val t = target() ?: return
        val now = SystemClock.uptimeMillis()
        val pp = MotionEvent.PointerProperties().apply { id = 0; toolType = MotionEvent.TOOL_TYPE_MOUSE }
        val pc = MotionEvent.PointerCoords().apply { this.x = x; this.y = y }
        val ev = MotionEvent.obtain(
            now, now, if (hovering) MotionEvent.ACTION_HOVER_MOVE else MotionEvent.ACTION_HOVER_ENTER,
            1, arrayOf(pp), arrayOf(pc), 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_MOUSE, 0
        )
        t.dispatchGenericMotionEvent(ev)
        ev.recycle()
        hovering = true
    }

    /** Клик (допир) на мястото на курсора. */
    private fun tapAt(x: Float, y: Float) {
        val t = target() ?: return
        val now = SystemClock.uptimeMillis()
        val down = MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN, x, y, 0)
        down.source = InputDevice.SOURCE_TOUCHSCREEN
        t.dispatchTouchEvent(down)
        down.recycle()
        t.postDelayed({
            val up = MotionEvent.obtain(now, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP, x, y, 0)
            up.source = InputDevice.SOURCE_TOUCHSCREEN
            t.dispatchTouchEvent(up)
            up.recycle()
        }, 60)
        pokeCursor()
    }

    private fun togglePlayback() {
        web?.evaluateJavascript(TOGGLE_JS) { v ->
            // Ако няма <video> в самата страница (плеърът е в рамка), чукаме в средата.
            if (v != null && v.contains("none")) {
                val t = target()
                if (t != null) tapAt(t.width / 2f, t.height / 2f)
            }
        }
    }

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        val code = e.keyCode
        val down = e.action == KeyEvent.ACTION_DOWN
        when (code) {
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> {
                if (down) moveCursor(code, e.repeatCount)
                return true
            }
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                if (down) {
                    if (e.repeatCount == 0) okLong = false
                    else if (e.repeatCount == 6 && !okLong) {
                        okLong = true
                        showMenu()
                    }
                } else if (!okLong) {
                    tapAt(cx, cy)
                }
                return true
            }
            KeyEvent.KEYCODE_MENU -> {
                if (down && e.repeatCount == 0) showMenu()
                return true
            }
            KeyEvent.KEYCODE_CHANNEL_UP, KeyEvent.KEYCODE_CHANNEL_DOWN -> {
                if (down && e.repeatCount == 0) nextSource("")
                return true
            }
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PAUSE -> {
                if (down && e.repeatCount == 0) togglePlayback()
                return true
            }
        }
        return super.dispatchKeyEvent(e)
    }

    private fun showBanner(text: String, ms: Long) {
        banner.text = text
        banner.visibility = View.VISIBLE
        ui.removeCallbacks(hideBanner)
        if (ms > 0) ui.postDelayed(hideBanner, ms)
    }

    private val hideBanner = Runnable { if (countdown == 0) banner.visibility = View.GONE }

    override fun onStop() {
        super.onStop()
        web?.onPause()
    }

    override fun onStart() {
        super.onStart()
        web?.onResume()
    }

    override fun onDestroy() {
        ui.removeCallbacksAndMessages(null)
        val w = web
        web = null
        netScript = null
        posScript = null
        if (w != null) {
            try {
                w.stopLoading()
                w.loadUrl("about:blank")
                root.removeView(w)
                w.destroy()
            } catch (_: Throwable) {
            }
        }
        try {
            CookieManager.getInstance().flush()
        } catch (_: Throwable) {
        }
        // Затворена без предаване на поток - нищо не е останало отворено в стрийм контролера.
        super.onDestroy()
    }

    companion object {
        private const val DESKTOP_UA =
            "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"

        /**
         * Мястото на гледане в плеъра на сайта: на 10 секунди (и при пауза и край) казва докъде е стигнато; веднъж,
         * щом видеото е готово, го премества на запазеното място. Рекламите (кратки видеа) не се броят.
         */
        private const val POS_JS = "(function(){if(window.__torrtvPos)return;window.__torrtvPos=true;" +
            "var R=window.__torrtvResume||0,MIN=window.__torrtvMinDur||240,last=0;" +
            "function ok(v){return v&&v.tagName==='VIDEO'&&isFinite(v.duration)&&v.duration>=MIN;}" +
            "function send(v){try{console.info('TORRTV_POS:'+JSON.stringify({t:v.currentTime,d:v.duration}));}catch(e){}}" +
            "function main(){var b=null;document.querySelectorAll('video').forEach(function(v){if(ok(v)&&(!b||v.duration>b.duration))b=v;});return b;}" +
            "function tick(){var v=main();if(!v)return;var k=v.__torrtvTries||0;" +
            // Някои плеъри връщат видеото в началото, докато се зареждат: до 4 опита, докато мястото се задържи.
            "if(R>30&&!v.__torrtvDone&&v.readyState>=1){if(v.currentTime>=R-30){v.__torrtvDone=true;" +
            "if(k)console.info('TORRTV_POS:'+JSON.stringify({seek:R}));}" +
            "else if(k<4){v.__torrtvTries=k+1;try{v.currentTime=Math.max(0,R-5);}catch(e){}}else v.__torrtvDone=true;}" +
            "var n=Date.now();if(!v.paused&&(R<=30||v.__torrtvDone)&&n-last>=10000){last=n;send(v);}}" +
            "setInterval(tick,2000);" +
            "['pause','ended'].forEach(function(k){document.addEventListener(k,function(e){if(ok(e.target))send(e.target);},true);});" +
            "})();"

        // Пуска или спира първото видео в страницата.
        private const val TOGGLE_JS =
            "(function(){var v=document.querySelector('video');" +
                "if(v){if(v.paused){v.play();}else{v.pause();}return 'ok';}return 'none';})()"

        // Адреси, които приличат на реклами, субтитри или миниатюри, а не на самото видео.
        private val SKIP_HINTS = listOf("/ads/", "/ad/", "preroll", "adserver", "vast", "tracking", "/subtitle", "thumbnail", "/thumb", "sprite", "preview", "trailer")

        // Тихата конзола: страницата не праща съобщения за отстраняване на грешки (info и error остават).
        private const val QUIET_JS = "(function(){try{var c=window.console;if(!c||c.__torrtvQuiet)return;c.__torrtvQuiet=true;var n=function(){};" +
            "['log','debug','table','dir','dirxml','clear','trace','group','groupCollapsed','groupEnd','count','countReset','time','timeEnd','timeLog','profile','profileEnd','warn']" +
            ".forEach(function(k){try{c[k]=n}catch(e){}});}catch(e){}})();"

        /** Видът по адреса: HLS (.m3u8), DASH (.mpd), видео файл (.mp4) или 0. */
        fun streamKind(url: String): Int {
            var kind = 0
            var i = url.indexOf('.')
            while (i >= 0) {
                if (url.regionMatches(i, ".m3u8", 0, 5, ignoreCase = true)) return StreamCheck.HLS
                if (url.regionMatches(i, ".mpd", 0, 4, ignoreCase = true)) return StreamCheck.DASH
                if (url.regionMatches(i, ".mp4", 0, 4, ignoreCase = true)) kind = StreamCheck.FILE
                i = url.indexOf('.', i + 1)
            }
            return kind
        }

        /** 1 = плейлист (.m3u8, .mpd), 2 = видео файл (.mp4), 0 = друго. */
        fun mediaKind(url: String): Int {
            var kind = 0
            var i = url.indexOf('.')
            while (i >= 0) {
                if (url.regionMatches(i, ".m3u8", 0, 5, ignoreCase = true) || url.regionMatches(i, ".mpd", 0, 4, ignoreCase = true)) return 1
                if (url.regionMatches(i, ".mp4", 0, 4, ignoreCase = true)) kind = 2
                i = url.indexOf('.', i + 1)
            }
            return kind
        }
    }
}
