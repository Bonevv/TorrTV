package app.torrtv

import android.content.Intent
import android.app.AlertDialog
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.PlayerView
import androidx.media3.ui.SubtitleView
import app.torrtv.core.AppLog
import app.torrtv.core.endsAtText
import app.torrtv.core.formatSpeed
import app.torrtv.data.subs.Fit
import app.torrtv.data.subs.Langs
import app.torrtv.data.subs.LineSync
import app.torrtv.data.subs.SubCheck
import app.torrtv.data.subs.SubRank
import app.torrtv.data.subs.SubShift
import app.torrtv.data.subs.AutoSync
import app.torrtv.data.subs.SpeechLog
import app.torrtv.data.subs.SpeechSync
import app.torrtv.data.subs.SubtitleResult
import app.torrtv.state.Graph
import app.torrtv.state.Library
import app.torrtv.torrent.ExternalPlayers
import app.torrtv.torrent.StreamController
import app.torrtv.torrent.LocalSub
import app.torrtv.web.PlayerRemote
import app.torrtv.web.SiteSubs
import app.torrtv.web.WebHealth
import app.torrtv.web.WebPlay
import app.torrtv.web.WebSourceActivity
import kotlin.concurrent.thread
import kotlinx.coroutines.launch

/** Колко чака вграденият плеър локалния торент сървър: свързване и всяко четене. */
private const val TORRENT_CONNECT_MS = 10_000
private const val TORRENT_READ_MS = 30_000

/** Изтекло време при връзка или четене. */
private val TIMEOUT_CODES = setOf(
    PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
    PlaybackException.ERROR_CODE_TIMEOUT,
)

@androidx.annotation.OptIn(UnstableApi::class)
/** Вграденият плеър: ExoPlayer, който чете от локалния HTTP сървър на торент стрийма. */
class PlayerActivity : AppCompatActivity() {

    private var player: ExoPlayer? = null
    private lateinit var view: PlayerView
    private lateinit var stats: TextView
    private lateinit var syncBar: LinearLayout
    private lateinit var syncValue: TextView
    private var offsetMs = 0L
    /** Наместване по говора: какво е чуто досега и решенията за избрания субтитър. */
    private val speech = SpeechLog()
    private var auto = AutoSync()
    private var autoUid: String? = null
    private var autoBusy = false
    private var autoAt = 0L
    @Volatile
    private var autoCues: Pair<String, List<Pair<Long, Long>>>? = null
    private var pbUrl = ""
    private var req: StreamController.Req? = null
    private var tickN = 0
    private var bufferingSince = 0L
    private lateinit var syncPart: LinearLayout
    private lateinit var sleepBtn: TextView
    private lateinit var subsBtn: TextView
    private lateinit var subWarn: TextView
    private lateinit var nextBtn: TextView
    /** „Прескочи интрото“ (аниме, времената са от AniSkip). */
    private lateinit var skipBtn: TextView
    private var skips: List<app.torrtv.data.AnimeInfo.Skip> = emptyList()
    private var skipAsked = false
    private var skipShown: app.torrtv.data.AnimeInfo.Skip? = null
    private lateinit var nextInfo: TextView
    private lateinit var seekInfo: TextView
    private lateinit var popInfo: TextView
    private lateinit var popBtn: TextView
    /** Докога трае „Пауза за пуканки“ (elapsedRealtime); 0 = няма пауза. */
    private var popcornUntil = 0L
    private var swallowKey = -1
    private var visible = false
    /** Кой стрийм е бил пуснат при отварянето на този плеър (виж onDestroy). */
    private var myToken = 0
    private var nextLeft = -1 // секунди до автоматичното пускане на следващия епизод; -1 = не тече
    private var nextStarted = false
    private var seekTarget = -1L // натрупана цел при превъртане с ←/→ (-1 = няма)
    private var lastSeekEvent = 0L
    /** Кога свършва последният ред на всеки зареден субтитър (мс, без синхрона) - за проверката по дължина. */
    private val ends = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val warned = HashSet<String>()
    private var sleepIdx = 0
    private var sleepAt = 0L // кога изтича таймера (elapsedRealtime), 0 = изключен
    private var sleepWarned = false
    private val applyOffset = Runnable { applyOffsetNow() }
    private val applySeek = Runnable { applySeekNow() }
    private val hideSeek = Runnable { seekInfo.visibility = View.GONE }
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var phoneInfo: TextView
    private var remoteOn = false
    @Volatile private var snapshot = PlayerRemote.Snap("", 0L, 0L, false, 0L, true)

    /** Дистанционното от телефона: чете се последният снимък, командите се изпълняват на главната нишка. */
    private val remote = object : PlayerRemote {
        override fun snap() = snapshot
        override fun act(cmd: String, arg: Long) {
            handler.post { runRemote(cmd, arg) }
        }
    }

    private fun cacheSnap() {
        val p = player ?: return
        val dur = if (p.duration != C.TIME_UNSET && p.duration > 0) p.duration else 0L
        val title = req?.title.orEmpty()
        val subsOn = !p.trackSelectionParameters.disabledTrackTypes.contains(C.TRACK_TYPE_TEXT)
        snapshot = PlayerRemote.Snap(title, p.currentPosition, dur, p.playWhenReady && p.playbackState != Player.STATE_ENDED, offsetMs, subsOn)
    }

    private fun runRemote(cmd: String, arg: Long) {
        val p = player ?: return
        when (cmd) {
            "toggle" -> p.playWhenReady = !p.playWhenReady
            "seek" -> if (p.isCurrentMediaItemSeekable) {
                val max = if (p.duration != C.TIME_UNSET && p.duration > 0) (p.duration - 2_000).coerceAtLeast(0L) else Long.MAX_VALUE
                p.seekTo((p.currentPosition + arg).coerceIn(0L, max))
            }
            "suboff" -> changeOffset(arg)
            "suboff0" -> changeOffset(-offsetMs)
            "subtoggle" -> {
                val off = p.trackSelectionParameters.disabledTrackTypes.contains(C.TRACK_TYPE_TEXT)
                p.trackSelectionParameters = p.trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_TEXT, !off).build()
            }
            "stop" -> finish()
        }
        cacheSnap()
    }

    /** Дали дистанционното е позволено: по избор от Настройки, а „само на силни“ изключва слабите кутии. */
    private fun remoteAllowed(): Boolean = when (Graph.prefs.remoteCtl) {
        1 -> true
        2 -> false
        else -> !app.torrtv.core.Device.isWeak(this)
    }

    private val tick = object : Runnable {
        override fun run() {
            cacheSnap()
            updateStats()
            if (++tickN % 10 == 0) saveProgress()
            checkSleep()
            checkPopcorn()
            updateNext()
            updateSkip()
            checkAutoSync()
            checkLateSubs()
            handler.postDelayed(this, 1000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pb = Graph.stream.playback
        if (pb == null) {
            finish()
            return
        }
        myToken = Graph.stream.token
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        // Запомнен синхрон за този филм (вече приложен върху субтитрите от контролера).
        offsetMs = Graph.stream.subOffsetMs
        if (offsetMs != 0L) Toast.makeText(this, String.format("Субтитрите са наместени с %+.1f с (запомнено за този филм)", offsetMs / 1000.0), Toast.LENGTH_LONG).show()

        val root = FrameLayout(this)
        root.setBackgroundColor(0xFF000000.toInt())
        view = PlayerView(this).apply {
            setShowSubtitleButton(true)
            setShowBuffering(PlayerView.SHOW_BUFFERING_ALWAYS)
            controllerShowTimeoutMs = 4000
            keepScreenOn = true
        }
        root.addView(view, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        // Лентата за времето в цветовете на приложението: изгледаното е червено.
        view.findViewById<androidx.media3.ui.DefaultTimeBar?>(androidx.media3.ui.R.id.exo_progress)?.apply {
            setPlayedColor(0xFFE50914.toInt())
            setScrubberColor(0xFFFFFFFF.toInt())
            setBufferedColor(0x99FFFFFF.toInt())
            setUnplayedColor(0x40FFFFFF.toInt())
        }
        applySubStyle()
        stats = TextView(this).apply {
            setTextColor(0xFFFFFFFF.toInt())
            setBackgroundColor(0x99000000.toInt())
            textSize = 12f
            setPadding(px(24), px(12), px(24), px(12))
            visibility = View.GONE
        }
        root.addView(stats, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.START).apply {
            setMargins(px(32), px(32), 0, 0)
        })
        nextInfo = overlayText(14f).apply { gravity = Gravity.CENTER }
        root.addView(nextInfo, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
            setMargins(0, 0, 0, px(150))
        })
        seekInfo = overlayText(22f).apply { gravity = Gravity.CENTER }
        root.addView(seekInfo, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        skipBtn = TextView(this).apply {
            textSize = 16f
            gravity = Gravity.CENTER
            setPadding(px(30), px(14), px(30), px(14))
            isFocusable = true
            visibility = View.GONE
            background = accentBg(false)
            setTextColor(0xFFFFFFFF.toInt())
            setOnClickListener { doSkip() }
            setOnFocusChangeListener { v, f ->
                v.background = accentBg(f)
                (v as TextView).setTextColor(if (f) 0xFF080B12.toInt() else 0xFFFFFFFF.toInt())
            }
        }
        root.addView(skipBtn, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.END).apply {
            setMargins(0, 0, px(56), px(150))
        })
        popInfo = overlayText(24f).apply { gravity = Gravity.CENTER }
        root.addView(popInfo, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        phoneInfo = TextView(this).apply {
            setTextColor(0xFFF2C14E.toInt())
            setBackgroundColor(0x99000000.toInt())
            textSize = 12f
            setPadding(px(24), px(8), px(24), px(8))
            visibility = View.GONE
        }
        root.addView(phoneInfo, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.START).apply {
            setMargins(px(32), px(110), 0, 0)
        })
        buildSyncBar()
        root.addView(syncBar, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.END).apply {
            setMargins(0, px(32), px(32), 0)
        })
        setContentView(root)
        hideBars()

        val load = DefaultLoadControl.Builder()
            .setBufferDurationsMs(15_000, 50_000, 2_500, 5_000)
            .setTargetBufferBytes(48 * 1024 * 1024)
            .setPrioritizeTimeOverSizeThresholds(false)
            .build()
        // С включено „Наместване по говора“ звукът минава през „ухо“, което само мери кога се говори.
        val renderers = (if (Graph.prefs.subAutoSync) SpeechTap.Renderers(this, speech) else DefaultRenderersFactory(this))
            .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_OFF)
            .setEnableDecoderFallback(true)
        val builder = ExoPlayer.Builder(this, renderers).setLoadControl(load)
        if (pb.headers.isNotEmpty()) {
            // Поток от уеб страница: тегли се със същите заглавки (Referer, Origin, бисквитки), както от самата страница.
            val props = HashMap(pb.headers)
            val ua = props.remove("User-Agent")
            val http = DefaultHttpDataSource.Factory()
                .setAllowCrossProtocolRedirects(true)
                .setConnectTimeoutMs(15_000)
                .setReadTimeoutMs(15_000)
                .setDefaultRequestProperties(props)
            if (ua != null) http.setUserAgent(ua)
            builder.setMediaSourceFactory(DefaultMediaSourceFactory(this).setDataSourceFactory(http))
        } else if (pb.url.startsWith("http://127.0.0.1")) {
            // Торент поток: локалният сървър чака, докато парчето се изтегли. Плеърът чака до 30 сек.
            // (вместо стандартните 8), така че при бавен торент показва „Зареждане“, а не прекъсва и дава грешка.
            val http = DefaultHttpDataSource.Factory()
                .setConnectTimeoutMs(TORRENT_CONNECT_MS)
                .setReadTimeoutMs(TORRENT_READ_MS)
            builder.setMediaSourceFactory(DefaultMediaSourceFactory(this).setDataSourceFactory(DefaultDataSource.Factory(this, http)))
        }
        val p = builder.build()
        player = p
        view.player = p

        pbUrl = pb.url
        pbMime = pb.mime
        req = Graph.stream.ui.req
        val item = buildItem(pb.url, pb.subs, 0)
        var tsp = p.trackSelectionParameters.buildUpon()
        audioPref()?.let { tsp = tsp.setPreferredAudioLanguage(it) }
        if (pb.subs.isNotEmpty()) {
            tsp = tsp.setPreferredTextLanguage(pb.subs[0].lang).setSelectUndeterminedTextLanguage(true)
        } else if (pb.headers.isNotEmpty() && Graph.prefs.subAuto) {
            // Уеб поток без наши субтитри: вградените в самия поток (точни за видеото) - български, иначе английски.
            tsp = tsp.setPreferredTextLanguages("bg", "en")
        }
        p.trackSelectionParameters = tsp.build()
        p.addListener(object : Player.Listener {
            override fun onTracksChanged(tracks: Tracks) {
                refreshWarn()
                hintSubs()
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (!isPlaying || played) return
                played = true
                // Уеб поток, който тръгна във вградения плеър: сайтът е добър (за подредбата и знака „вграден плеър ✓“).
                val pbNow = Graph.stream.playback
                if (pbNow != null && pbNow.webHost.isNotBlank() && pbNow.headers.isNotEmpty()) {
                    val m = req?.media
                    WebHealth.played(pbNow.webHost, m?.let { WebHealth.titleKey(it.type == app.torrtv.data.MediaType.TV, it.id) }, native = true)
                }
            }

            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_READY) checkSubs()
                if (state == Player.STATE_ENDED) {
                    // Изгледано до края: отбелязва се като гледано, а за сериал в "Продължи гледане" остава следващият епизод.
                    Graph.stream.resumeFrom = 0L
                    req?.let { Library.completed(it) }
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                showPlayError(error)
            }
        })
        view.setControllerVisibilityListener(PlayerView.ControllerVisibilityListener { vis ->
            updateStats()
            val shown = vis == View.VISIBLE
            val hasSubs = Graph.stream.playback?.subs?.isNotEmpty() == true
            if (!shown && syncBar.hasFocus()) view.requestFocus()
            syncPart.visibility = if (hasSubs) View.VISIBLE else View.GONE
            subsBtn.visibility = if (allSubs().isNotEmpty() || embeddedSubs().isNotEmpty()) View.VISIBLE else View.GONE
            nextBtn.visibility = if (req?.next != null) View.VISIBLE else View.GONE
            syncBar.visibility = if (shown) View.VISIBLE else View.GONE
        })
        // Продължаване от запазеното място (с 5 секунди назад, за да се влезе в сцената).
        val from = Graph.stream.resumeFrom
        if (from > 10_000) {
            p.setMediaItem(item, (from - 5_000).coerceAtLeast(0))
            Toast.makeText(this, "Продължава от ${Library.fmt(from)}", Toast.LENGTH_SHORT).show()
        } else {
            p.setMediaItem(item)
        }
        p.prepare()
        p.playWhenReady = true
        remoteOn = remoteAllowed()
        if (remoteOn) {
            Graph.config.remote = remote
            Graph.config.start()
        }
        handler.post(tick)
    }


    // ---- Грешка във вградения плеър ----

    private var errorShown = false

    /** Потокът е предаден на външен плеър: той още чете от нашия сървър, затова при излизане не се затваря. */
    private var handedOff = false
    /** Видеото тръгна поне веднъж (за връщането към сайта при грешка още в началото). */
    private var played = false
    private var pbMime = ""
    private var subsHinted = false

    /**
     * Казва каква е вероятната причина и предлага изход: плеъра на сайта (за видео от уеб сайт) или външен плеър.
     * В дневника отиват кодът на грешката, HTTP кодът и сайтът, за да се знае точно какво е станало.
     */
    private fun showPlayError(e: PlaybackException) {
        if (isFinishing || isDestroyed || errorShown) return
        errorShown = true
        val pb = Graph.stream.playback
        val host = pb?.webHost.orEmpty()
        val http = httpCode(e)
        AppLog.d("player", "грешка в плеъра: ${e.errorCodeName}" + (if (http != null) " · HTTP $http" else "") +
            (if (host.isNotBlank()) " · $host" else "") + (e.cause?.let { " · ${it.javaClass.simpleName}: ${it.message}" } ?: ""))
        // Видео от сайт, което изобщо не тръгна тук: направо в плеъра на сайта, без въпроси.
        if (!played && host.isNotBlank() && siteReopen()) {
            WebHealth.nativeFailed(host)
            Toast.makeText(this, "Вграденият плеър не успя - пускам видеото в плеъра на сайта…", Toast.LENGTH_LONG).show()
            openOnSite()
            return
        }
        // Кодове 3xxx-5xxx: файлът или кодекът (най-често звукът); 2xxx: връзката.
        val codec = e.errorCode in 3000..5999
        val ext = ExternalPlayers.installed(this)
        val site = siteReopen()
        val torrent = pb?.url?.startsWith("http://127.0.0.1") == true
        val text = if (codec) {
            "Вграденият плеър не може да пусне този файл. Най-често причината е звукът (DTS или TrueHD). " +
                if (ext.isNotEmpty()) "Във външен плеър обикновено работи."
                else "На това устройство няма външен плеър. VLC или MX Player се вземат от магазина за приложения."
        } else {
            val why = when {
                torrent && e.errorCode in TIMEOUT_CODES ->
                    "Торентът не се тегли достатъчно бързо - вероятно има малко сийдъри. Пробвай друг торент."
                http == 401 || http == 403 ->
                    "Сайтът${at(host)} отказа видеото (код $http). Линкът най-вероятно е вързан за страницата на сайта или е изтекъл."
                http == 404 || http == 410 ->
                    "Видеото вече го няма на сайта${at(host)} (код $http). Линкът е изтекъл или файлът е махнат."
                http != null ->
                    "Сървърът${at(host)} върна грешка (код $http)."
                e.errorCode in TIMEOUT_CODES || e.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED ->
                    "Няма връзка със сървъра на видеото${at(host)} или е твърде бавен. Провери интернета и опитай пак."
                else -> "Възпроизвеждането спря. Провери връзката и опитай пак."
            }
            why + when {
                site -> " Пробвай „Гледай в сайта“: там видеото върви в плеъра на самия сайт."
                ext.isNotEmpty() -> " Може да пробваш и външен плеър."
                else -> ""
            }
        }
        val b = AlertDialog.Builder(this)
            .setTitle("Видеото не се пуска")
            .setMessage(text)
            .setNegativeButton("Затвори") { _, _ -> finish() }
            .setNeutralButton("Опитай пак") { _, _ ->
                errorShown = false
                player?.prepare()
            }
            .setOnCancelListener { errorShown = false }
        if (!codec && site) b.setPositiveButton("Гледай в сайта") { _, _ -> openOnSite() }
        else if (ext.isNotEmpty()) b.setPositiveButton("Външен плеър") { _, _ -> chooseExternal(ext) }
        b.show()
    }

    private fun at(host: String) = if (host.isBlank()) "" else " ($host)"

    private fun httpCode(e: PlaybackException): Int? {
        var c: Throwable? = e.cause
        while (c != null) {
            if (c is HttpDataSource.InvalidResponseCodeException) return c.responseCode
            c = c.cause
        }
        return null
    }

    /** Видеото е от уеб страница и тя още е в списъка на филма: може да се отвори пак и да се гледа в нейния плеър. */
    private fun siteReopen(): Boolean = siteIndex() != null

    private fun siteIndex(): Int? {
        val pb = Graph.stream.playback ?: return null
        val p = WebPlay.pending ?: return null
        val r = req ?: return null
        if (pb.webHost.isBlank() || pb.headers.isEmpty()) return null
        // Списъкът трябва да е за същото заглавие (WebPlay.pending остава от последното отваряне на уеб сайт).
        if (p.req.title != r.title || p.req.subtitle != r.subtitle || p.req.season != r.season || p.req.episode != r.episode) return null
        // Само обикновените уеб плеъри: БГ сайтовете (playerOnly) винаги минават през вградения плеър.
        val i = p.sources.indexOfFirst { it.host == pb.webHost && !it.direct && !it.playerOnly }
        return i.takeIf { it >= 0 }
    }

    /** Отваря пак страницата, от която беше видеото, и оставя видеото в плеъра на сайта (нов линк, жива страница). */
    private fun openOnSite() {
        val i = siteIndex()
        val p = WebPlay.pending
        if (i == null || p == null) {
            errorShown = false
            return
        }
        val at = (player?.currentPosition ?: 0L).coerceAtLeast(0L)
        WebPlay.pending = WebPlay.Pending(p.sources, i, p.req.copy(resumeMs = if (at > 10_000) at else p.req.resumeMs), stayOnSite = true)
        AppLog.d("player", "отварям пак сайта: ${p.sources[i].host}")
        startActivity(Intent(this, WebSourceActivity::class.java))
        finish()
    }

    private fun chooseExternal(list: List<ExternalPlayers.P>) {
        if (list.size == 1) {
            openExternal(list[0])
            return
        }
        AlertDialog.Builder(this)
            .setTitle("Избери плеър")
            .setItems(list.map { it.label }.toTypedArray()) { _, i -> openExternal(list[i]) }
            .setOnCancelListener { errorShown = false }
            .show()
    }

    /** Подава същия поток на външния плеър, от мястото докъдето е стигнато, и затваря вградения плеър. */
    private fun openExternal(p: ExternalPlayers.P) {
        val pb = Graph.stream.playback
        val pos = (player?.currentPosition ?: 0L).coerceAtLeast(0L)
        val ok = pb != null && try {
            ExternalPlayers.launch(this, p.id, pb, if (pos > 10_000) pos else 0L)
        } catch (e: Exception) {
            false
        }
        if (ok) {
            Graph.stream.resumeFrom = pos
            handedOff = true
            finish()
        } else {
            errorShown = false
            Toast.makeText(this, "${p.label} не се отвори.", Toast.LENGTH_LONG).show()
        }
    }

    private fun buildItem(url: String, subsList: List<LocalSub>, defaultIdx: Int, mime: String = pbMime): MediaItem {
        val subs = subsList.mapIndexed { i, s ->
            MediaItem.SubtitleConfiguration.Builder(Uri.parse(s.url))
                .setMimeType(
                    when {
                        s.mime.contains("vtt") -> MimeTypes.TEXT_VTT
                        s.mime.contains("ssa") -> MimeTypes.TEXT_SSA
                        else -> MimeTypes.APPLICATION_SUBRIP
                    }
                )
                .setLanguage(s.lang)
                .setLabel(s.label)
                .setSelectionFlags(if (i == defaultIdx) C.SELECTION_FLAG_DEFAULT else 0)
                .build()
        }
        val b = MediaItem.Builder().setUri(Uri.parse(url)).setSubtitleConfigurations(subs)
        val low = url.lowercase()
        // Видът от уеб страницата (плейлист без .m3u8 в адреса) е по-сигурен от адреса.
        if (mime.isNotBlank()) b.setMimeType(mime)
        else if (low.contains(".m3u8")) b.setMimeType(MimeTypes.APPLICATION_M3U8)
        else if (low.contains(".mpd")) b.setMimeType(MimeTypes.APPLICATION_MPD)
        return b.build()
    }

    // ---- Външен вид на субтитрите и език на звука (от Настройки) ----

    /** Размер, оформление и позиция на субтитрите. */
    private fun applySubStyle() {
        val sv = view.subtitleView ?: return
        val pr = Graph.prefs
        val size = floatArrayOf(0.8f, 1f, 1.25f, 1.5f)[pr.subSize]
        sv.setFractionalTextSize(SubtitleView.DEFAULT_TEXT_SIZE_FRACTION * size)
        sv.setApplyEmbeddedFontSizes(false)
        sv.setBottomPaddingFraction(floatArrayOf(0.04f, SubtitleView.DEFAULT_BOTTOM_PADDING_FRACTION, 0.16f)[pr.subLift])
        when (pr.subEdge) {
            1 -> sv.setStyle(CaptionStyleCompat(Color.WHITE, Color.TRANSPARENT, Color.TRANSPARENT, CaptionStyleCompat.EDGE_TYPE_OUTLINE, Color.BLACK, null))
            2 -> sv.setStyle(CaptionStyleCompat(Color.WHITE, 0xB3000000.toInt(), Color.TRANSPARENT, CaptionStyleCompat.EDGE_TYPE_NONE, Color.BLACK, null))
            3 -> sv.setStyle(CaptionStyleCompat(Color.WHITE, Color.TRANSPARENT, Color.TRANSPARENT, CaptionStyleCompat.EDGE_TYPE_DROP_SHADOW, Color.BLACK, null))
            else -> sv.setUserDefaultStyle()
        }
    }

    /** Предпочитан език на звука или null (както е във файла). "orig" е оригиналният език на филма от TMDB. */
    private fun audioPref(): String? = when (val a = Graph.prefs.audioLang) {
        "bg", "en" -> a
        "orig" -> Graph.stream.ui.req?.media?.originalLanguage?.takeIf { it.isNotBlank() }
        else -> null
    }

    /**
     * Размерите на наслагванията (отстъпи, ъгли) са зададени за екран с плътност 2 (1080p телевизор); тук се
     * пренасят към действителната плътност, за да остане съотношението към текста (който е в sp) на всеки телевизор.
     */
    private fun px(v: Int): Int = (v * resources.displayMetrics.density / 2f).toInt()

    private fun overlayText(sp: Float): TextView = TextView(this).apply {
        setTextColor(0xFFFFFFFF.toInt())
        setBackgroundColor(0xB3000000.toInt())
        textSize = sp
        setPadding(px(32), px(16), px(32), px(16))
        visibility = View.GONE
    }

    // ---- Следващ епизод ----

    /**
     * Аниме: щом се знае дължината на видеото, се питат времената на интрото и края; докато тече такова парче,
     * вдясно долу стои бутон (с фокус, когато контролите са скрити - OK го натиска).
     */
    private fun updateSkip() {
        val p = player ?: return
        if (!skipAsked) {
            val r = req
            val m = r?.media
            if (m == null || r.season == null || r.episode == null || !Graph.anime.knows(m)) {
                skipAsked = true
                return
            }
            if (p.duration == C.TIME_UNSET || p.duration <= 0) return
            skipAsked = true
            val len = (p.duration / 1000).toInt()
            Graph.scope.launch {
                val t = Graph.anime.target(m, null, r.season, r.episode) ?: return@launch
                val list = Graph.anime.skips(t, len)
                if (!isDestroyed) skips = list
            }
            return
        }
        if (skips.isEmpty()) return
        val pos = p.currentPosition
        val s = skips.firstOrNull { pos >= it.startMs && pos < it.endMs - 1_500 }
        if (s == skipShown) return
        skipShown = s
        if (s == null) {
            if (skipBtn.hasFocus()) view.requestFocus()
            skipBtn.visibility = View.GONE
        } else {
            skipBtn.text = app.torrtv.data.AnimeInfo.skipLabel(s.type, endsEpisode(s))
            skipBtn.visibility = View.VISIBLE
            if (!view.isControllerFullyVisible) skipBtn.requestFocus()
        }
    }

    /** Краят на епизода и има следващ: бутонът направо го пуска. */
    private fun endsEpisode(s: app.torrtv.data.AnimeInfo.Skip): Boolean {
        val d = player?.duration ?: return false
        return (s.type == "ed" || s.type == "mixed-ed") && req?.next != null && d > 0 && s.endMs >= d - 20_000
    }

    private fun doSkip() {
        val s = skipShown ?: return
        if (endsEpisode(s)) {
            goNext()
            return
        }
        player?.seekTo(s.endMs)
        skipShown = null
        skipBtn.visibility = View.GONE
        view.requestFocus()
    }

    /** Пуска следващия епизод и затваря плеъра; потокът не се затваря, а се сменя (виж StreamController.playNext). */
    private fun goNext() {
        if (nextStarted) return
        nextStarted = true
        saveProgress()
        if (Graph.stream.playNext()) finish() else nextStarted = false
    }

    /** Когато епизодът свърши: обратно броене и автоматично пускане на следващия (ако е позволено в Настройки). */
    private fun updateNext() {
        val n = req?.next
        val p = player
        if (n == null || p == null || p.playbackState != Player.STATE_ENDED || !Graph.prefs.autoNext) {
            if (nextLeft >= 0) nextLeft = -1
            if (nextInfo.visibility != View.GONE) nextInfo.visibility = View.GONE
            return
        }
        if (nextLeft < 0) nextLeft = 6
        nextInfo.text = "Следва ${n.label}\nПуска се след $nextLeft с  ·  Назад за отказ"
        nextInfo.visibility = View.VISIBLE
        if (nextLeft == 0) goNext() else nextLeft--
    }

    // ---- Превъртане с ←/→ при скрити контроли ----

    /**
     * При скрити контроли ←/→ превърта директно: натискане = 10 с, задържане = все по-бързо.
     * Реалното превъртане става чак след кратка пауза, за да не се препуска потокът на всяка стъпка.
     * Когато контролите се виждат, всичко си работи както досега.
     */
    private fun handleSeekKey(event: KeyEvent): Boolean {
        val code = event.keyCode
        if (code != KeyEvent.KEYCODE_DPAD_LEFT && code != KeyEvent.KEYCODE_DPAD_RIGHT) return false
        val p = player ?: return false
        if (view.isControllerFullyVisible || syncBar.hasFocus()) return false
        if (p.duration == C.TIME_UNSET || p.duration <= 0 || !p.isCurrentMediaItemSeekable) return false
        if (event.action != KeyEvent.ACTION_DOWN) return true // отпускането се поглъща, иначе показва контролите
        val dir = if (code == KeyEvent.KEYCODE_DPAD_RIGHT) 1 else -1
        val stepMs = if (event.repeatCount == 0) {
            10_000L
        } else {
            val held = event.eventTime - event.downTime
            val rate = when { // секунди филм за секунда задържане
                held < 1_500 -> 30
                held < 3_000 -> 60
                held < 5_000 -> 120
                else -> 240
            }
            val dt = (event.eventTime - lastSeekEvent).coerceIn(0L, 200L)
            rate * dt
        }
        lastSeekEvent = event.eventTime
        val base = if (seekTarget >= 0) seekTarget else p.currentPosition
        seekTarget = (base + dir * stepMs).coerceIn(0L, (p.duration - 2_000).coerceAtLeast(0L))
        seekInfo.text = (if (dir > 0) "⏩  " else "⏪  ") + Library.fmt(seekTarget) + " / " + Library.fmt(p.duration)
        seekInfo.visibility = View.VISIBLE
        handler.removeCallbacks(hideSeek)
        handler.removeCallbacks(applySeek)
        handler.postDelayed(applySeek, 400)
        return true
    }

    private fun applySeekNow() {
        val t = seekTarget
        seekTarget = -1L
        if (t >= 0) player?.seekTo(t)
        handler.removeCallbacks(hideSeek)
        handler.postDelayed(hideSeek, 1_200)
    }

    // ---- Синхрон на субтитрите ----

    /** Червеният бутон („Прескочи интрото“): на фокус е бял, като останалите. */
    private fun accentBg(focused: Boolean) = GradientDrawable().apply {
        cornerRadius = px(60).toFloat()
        setColor(if (focused) 0xFFFFFFFF.toInt() else 0xFFE50914.toInt())
    }

    private fun pillBg(focused: Boolean) = GradientDrawable().apply {
        cornerRadius = px(60).toFloat()
        setColor(if (focused) 0xFFFFFFFF.toInt() else 0xB314161D.toInt())
    }

    private fun pill(label: String, onClick: () -> Unit): TextView = TextView(this).apply {
        text = label
        textSize = 14f
        gravity = Gravity.CENTER
        setTextColor(0xFFFFFFFF.toInt())
        setPadding(px(26), px(12), px(26), px(12))
        background = pillBg(false)
        isFocusable = true
        setOnClickListener {
            onClick()
            view.showController()
        }
        setOnFocusChangeListener { v, f ->
            v.background = pillBg(f)
            (v as TextView).setTextColor(if (f) 0xFF080B12.toInt() else 0xFFFFFFFF.toInt())
            if (f) view.showController()
        }
    }

    private fun syncButton(label: String, delta: Long): TextView = pill(label) { changeOffset(delta) }

    private fun buildSyncBar() {
        syncBar = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.END
            visibility = View.GONE
        }
        val topRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        // Следващ епизод (само за сериал, пуснат от торент).
        nextBtn = pill("Следващ епизод") { goNext() }
        nextBtn.visibility = View.GONE
        topRow.addView(nextBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            rightMargin = px(16)
        })
        // Избор на друг субтитър от всички намерени.
        subsBtn = pill("Субтитри") { openSubPicker() }
        subsBtn.visibility = View.GONE
        topRow.addView(subsBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            rightMargin = px(16)
        })
        // Пауза за пуканки: 5 минути, после филмът продължава сам (или по-рано с произволен бутон).
        popBtn = pill("Пауза за пуканки") { startPopcorn() }
        topRow.addView(popBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            rightMargin = px(16)
        })
        // Таймер за заспиване: натискане сменя 30 → 60 → 90 → 120 мин → изключен.
        sleepBtn = pill("") { cycleSleep() }
        showSleep()
        topRow.addView(sleepBtn)
        syncBar.addView(topRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = px(10)
        })
        // Предупреждение, когато субтитрите не пасват по дължина на филма.
        subWarn = TextView(this).apply {
            setTextColor(0xFFFFB020.toInt())
            textSize = 12f
            gravity = Gravity.END
            maxWidth = (resources.displayMetrics.widthPixels * 0.55f).toInt()
            setPadding(0, 0, 0, px(10))
            visibility = View.GONE
        }
        syncBar.addView(subWarn)
        // Синхронът на субтитрите се вижда само ако има субтитри.
        syncPart = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.END
        }
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val title = TextView(this).apply {
            text = "Синхрон  "
            textSize = 13f
            setTextColor(0xFFFFFFFF.toInt())
        }
        syncValue = TextView(this).apply {
            textSize = 14f
            setTextColor(0xFFF2C14E.toInt())
            setPadding(px(24), 0, px(24), 0)
        }
        row.addView(title)
        row.addView(syncButton("−0,5", -500))
        row.addView(syncButton("−0,1", -100))
        row.addView(syncValue)
        row.addView(syncButton("+0,1", 100))
        row.addView(syncButton("+0,5", 500))
        val hint = TextView(this).apply {
            text = "+ закъснява субтитрите, − ги избързва. Запомня се за този филм."
            textSize = 11f
            setTextColor(0xCCFFFFFF.toInt())
            setPadding(0, px(6), 0, 0)
        }
        syncPart.addView(row)
        syncPart.addView(pill("Намести по реплика") { openLineSync() }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = px(8)
        })
        syncPart.addView(hint)
        syncBar.addView(syncPart)
        showOffset()
    }

    // ---- Пауза за пуканки ----

    private val popcornMs = 5 * 60_000L

    private fun startPopcorn() {
        val p = player ?: return
        p.pause()
        popcornUntil = SystemClock.elapsedRealtime() + popcornMs
        showPopcorn()
        // След клика на бутона лентата с контролите се показва пак - махаме я, за да остане само надписът.
        handler.post { view.hideController() }
    }

    private fun showPopcorn() {
        val left = ((popcornUntil - SystemClock.elapsedRealtime() + 999) / 1000).coerceAtLeast(0)
        popInfo.text = "Пауза за пуканки\nФилмът продължава след ${left / 60}:${String.format("%02d", left % 60)}\nНатисни произволен бутон, за да продължи веднага"
        popInfo.visibility = View.VISIBLE
    }

    /** Приключва паузата. [resume] - дали филмът да продължи (не, ако приложението е излязло от екрана). */
    private fun endPopcorn(resume: Boolean) {
        popcornUntil = 0L
        popInfo.visibility = View.GONE
        if (resume) player?.play()
    }

    private fun checkPopcorn() {
        if (popcornUntil == 0L) return
        if (SystemClock.elapsedRealtime() >= popcornUntil) endPopcorn(visible) else showPopcorn()
    }

    // ---- Таймер за заспиване ----

    private val sleepSteps = intArrayOf(0, 30, 60, 90, 120)

    private fun cycleSleep() {
        sleepIdx = (sleepIdx + 1) % sleepSteps.size
        val m = sleepSteps[sleepIdx]
        sleepAt = if (m == 0) 0L else SystemClock.elapsedRealtime() + m * 60_000L
        sleepWarned = false
        showSleep()
        Toast.makeText(
            this,
            if (m == 0) "Таймерът за заспиване е изключен" else "Ще спре след $m мин",
            Toast.LENGTH_SHORT
        ).show()
    }

    private fun showSleep() {
        if (sleepAt == 0L) {
            sleepBtn.text = "Таймер за заспиване: изключен"
            return
        }
        val left = ((sleepAt - SystemClock.elapsedRealtime()) / 60_000L + 1).coerceAtLeast(0)
        sleepBtn.text = "Спира след $left мин"
    }

    private fun checkSleep() {
        if (sleepAt == 0L) return
        val left = sleepAt - SystemClock.elapsedRealtime()
        if (left <= 0) {
            // Времето изтече: пауза, запис на мястото и излизане от приложението, за да може телевизорът да заспи.
            saveProgress()
            player?.pause()
            Toast.makeText(this, "Лека нощ", Toast.LENGTH_LONG).show()
            finishAffinity()
            return
        }
        if (left <= 60_000L && !sleepWarned) {
            sleepWarned = true
            Toast.makeText(this, "Спира след 1 минута. Натисни произволен бутон, за да продължи.", Toast.LENGTH_LONG).show()
        }
        if (tickN % 15 == 0 || left <= 60_000L) showSleep()
    }

    /** Всеки бутон в последната минута удължава таймера с 30 минути. */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        // Докато трае паузата за пуканки, първият бутон само я прекратява (и не прави нищо друго).
        if (popcornUntil != 0L && event.action == KeyEvent.ACTION_DOWN) {
            swallowKey = event.keyCode
            endPopcorn(true)
            return true
        }
        if (event.action == KeyEvent.ACTION_UP && event.keyCode == swallowKey) {
            swallowKey = -1
            return true
        }
        if (event.action == KeyEvent.ACTION_DOWN && sleepAt != 0L && event.repeatCount == 0) {
            val left = sleepAt - SystemClock.elapsedRealtime()
            if (left in 1..60_000L) {
                sleepAt = SystemClock.elapsedRealtime() + 30 * 60_000L
                sleepWarned = false
                showSleep()
                Toast.makeText(this, "Таймерът е удължен с 30 минути", Toast.LENGTH_SHORT).show()
                return true
            }
        }
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0 && event.keyCode == KeyEvent.KEYCODE_MEDIA_NEXT && req?.next != null) {
            goNext()
            return true
        }
        if (handleSeekKey(event)) return true
        return super.dispatchKeyEvent(event)
    }

    private fun showOffset() {
        syncValue.text = String.format("%+.1f с", offsetMs / 1000.0)
    }

    private fun changeOffset(delta: Long) {
        // Наместено ръчно: наместването по говора спира за този субтитър.
        auto.off = true
        offsetMs = (offsetMs + delta).coerceIn(-LineSync.MAX_OFFSET_MS, LineSync.MAX_OFFSET_MS)
        showOffset()
        // Няколко натискания подред се събират в едно презареждане.
        handler.removeCallbacks(applyOffset)
        handler.postDelayed(applyOffset, 700)
    }

    private fun applyOffsetNow() {
        val ms = offsetMs
        val uid = selectedSub()?.uid
        thread(isDaemon = true) {
            val subs = try {
                Graph.stream.shiftSubs(ms)
            } catch (e: Exception) {
                emptyList()
            }
            // Следващия път със същия субтитър за този филм синхронът се прилага сам.
            if (uid != null) Graph.stream.rememberOffset(uid, ms)
            runOnUiThread { reloadSubs(subs) }
        }
    }

    /** Спира на текущото място и пита коя реплика е чута току-що; по нея се смята изместването. */
    private fun openLineSync() {
        val p = player ?: return
        val sub = selectedSub()
        if (sub == null) {
            Toast.makeText(this, "Първо включи субтитри.", Toast.LENGTH_LONG).show()
            return
        }
        val cues = try {
            SubShift.cues(sub.file.readText(), sub.file.extension)
        } catch (e: Exception) {
            emptyList()
        }
        val pos = p.currentPosition
        val found = LineSync.candidates(cues, offsetMs, pos)
        if (found.cues.isEmpty()) {
            Toast.makeText(this, "Близо до това място няма реплики. Пробвай на друго място във филма.", Toast.LENGTH_LONG).show()
            return
        }
        val wasPlaying = p.playWhenReady
        p.pause()
        val items = found.cues.map { c ->
            String.format(java.util.Locale.US, "%+.0f с   %s", (c.startMs + offsetMs - pos) / 1000.0, c.text.take(80))
        }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Коя реплика чу току-що?")
            .setSingleChoiceItems(items, found.nearest) { d, which ->
                d.dismiss()
                auto.off = true
                offsetMs = LineSync.newOffset(found.cues[which], pos)
                showOffset()
                handler.removeCallbacks(applyOffset)
                player?.playWhenReady = wasPlaying
                applyOffsetNow()
            }
            .setNegativeButton("Затвори") { _, _ -> player?.playWhenReady = wasPlaying }
            .setOnCancelListener { player?.playWhenReady = wasPlaying }
            .show()
    }

    /**
     * Наместване по говора: на всеки 30 с (след като е наместено - на 2 мин) сравнява кога се говори в последните
     * 8 минути с репликите на избрания субтитър. Смята на заден план; мести само при ясно и потвърдено съвпадение.
     */
    private fun checkAutoSync() {
        if (!Graph.prefs.subAutoSync || autoBusy) return
        val p = player ?: return
        if (!p.isPlaying) return
        val sub = selectedSub() ?: return
        if (sub.uid != autoUid) {
            autoUid = sub.uid
            auto = AutoSync()
            autoAt = 0L
        }
        if (auto.off) return
        val now = android.os.SystemClock.elapsedRealtime()
        if (now < autoAt) return
        autoAt = now + if (auto.settled) 120_000L else 30_000L
        val pos = p.currentPosition
        val from = (pos - 8 * 60_000L).coerceAtLeast(0L)
        val off = offsetMs
        val uid = sub.uid
        val state = auto
        autoBusy = true
        thread(isDaemon = true, priority = Thread.MIN_PRIORITY) {
            val est = try {
                val cues = autoCues?.takeIf { it.first == uid }?.second
                    ?: SubShift.cues(sub.file.readText(), sub.file.extension).map { it.startMs to it.endMs }.also { autoCues = uid to it }
                SpeechSync.estimate(speech.snapshot(from, pos), from, cues.map { (s, e) -> s + off to e + off })
            } catch (e: Throwable) {
                null
            }
            runOnUiThread {
                autoBusy = false
                // Докато се е смятало, субтитрите са сменени или наместени ръчно - оценката вече не важи.
                if (isFinishing || isDestroyed || state !== auto || off != offsetMs || uid != autoUid) return@runOnUiThread
                val d = state.next(est?.shiftMs)
                if (est != null) AppLog.d("subs", "по говора: ${est.shiftMs} ms, z=${"%.1f".format(est.z)}, ${est.cues} реплики, ${est.seconds} с")
                if (d == 0L) return@runOnUiThread
                offsetMs = (offsetMs + d).coerceIn(-LineSync.MAX_OFFSET_MS, LineSync.MAX_OFFSET_MS)
                showOffset()
                handler.removeCallbacks(applyOffset)
                applyOffsetNow()
                Toast.makeText(this, String.format("Субтитрите са наместени по говора: %+.1f с", d / 1000.0), Toast.LENGTH_LONG).show()
            }
        }
    }

    // ---- Избор на субтитър и проверка по дължина ----

    /** Кой от заредените субтитри е включен сега (null - субтитрите са изключени). */
    private fun selectedSub(): LocalSub? {
        val p = player ?: return null
        val subs = Graph.stream.playback?.subs ?: return null
        var label: String? = null
        for (g in p.currentTracks.groups) {
            if (g.type != C.TRACK_TYPE_TEXT) continue
            for (i in 0 until g.length) if (g.isTrackSelected(i)) label = g.getTrackFormat(i).label
        }
        return subs.firstOrNull { it.label == label }
    }

    /** Чете докъде стигат субтитрите (на заден план) и после проверява избрания. */
    private fun checkSubs() {
        val subs = Graph.stream.playback?.subs ?: return
        val todo = subs.filter { !ends.containsKey(it.uid) }
        if (todo.isEmpty()) {
            refreshWarn()
            return
        }
        thread(isDaemon = true) {
            for (s in todo) {
                ends[s.uid] = try {
                    SubShift.lastEndMs(s.file.readText(), s.file.extension)
                } catch (e: Exception) {
                    0L
                }
            }
            runOnUiThread { refreshWarn() }
        }
    }

    private fun refreshWarn() {
        val p = player
        val sub = selectedSub()
        val dur = p?.duration ?: C.TIME_UNSET
        val end = if (sub != null) ends[sub.uid] else null
        if (sub == null || end == null || dur == C.TIME_UNSET || dur <= 0) {
            subWarn.visibility = View.GONE
            return
        }
        val res = SubCheck.check(end + offsetMs, dur)
        val msg = res.message()
        if (msg.isEmpty()) {
            subWarn.visibility = View.GONE
            return
        }
        subWarn.text = "$msg\nМоже да са за друга версия. Пробвай други от „Субтитри“ или ги намести със „Синхрон“."
        subWarn.visibility = View.VISIBLE
        if (warned.add(sub.uid)) {
            Toast.makeText(this, "$msg Може да са за друга версия - пробвай други от „Субтитри“.", Toast.LENGTH_LONG).show()
        }
    }

    private fun subLine(s: SubtitleResult, fitTitle: String?, loaded: Boolean): CharSequence {
        val (word, color) = if (fitTitle == null) "" to 0 else when (SubRank.fit(s, fitTitle)) {
            Fit.EXACT -> "вероятно пасват" to 0xFF2E9E5B.toInt()
            Fit.SIMILAR -> "подобно издание" to 0xFFC77D00.toInt()
            Fit.OTHER -> "друго издание" to 0xFFD64545.toInt()
            Fit.UNKNOWN -> "неясно" to 0xFF8A8A8A.toInt()
        }
        val tags = ArrayList<String>()
        if (s.trusted) tags.add("доверен")
        if (s.hearing) tags.add("за глухи")
        if (loaded) tags.add("зареден")
        val sb = android.text.SpannableStringBuilder()
        fun add(t: String, vararg spans: Any) {
            val from = sb.length
            sb.append(t)
            for (sp in spans) sb.setSpan(sp, from, sb.length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        val bold = android.text.style.StyleSpan(android.graphics.Typeface.BOLD)
        add(Langs.short(s.lang), bold)
        if (word.isNotEmpty()) {
            add("   ")
            add(word, android.text.style.ForegroundColorSpan(color), android.text.style.StyleSpan(android.graphics.Typeface.BOLD))
        }
        add("\n")
        add(s.displayName)
        add("\n")
        val dim = listOf(s.providerName) + tags
        add(dim.joinToString("  ·  "), android.text.style.ForegroundColorSpan(0xFF8A8A8A.toInt()), android.text.style.RelativeSizeSpan(0.85f))
        return sb
    }

    /** Субтитри вътре в самия поток (от плейлиста на сайта): точни за видеото, без сваляне. */
    private class Embedded(val group: Tracks.Group, val index: Int, val lang: String, val label: String, val selected: Boolean)

    private fun embeddedSubs(): List<Embedded> {
        val p = player ?: return emptyList()
        val loaded = Graph.stream.playback?.subs.orEmpty().map { it.label }.toSet()
        val out = ArrayList<Embedded>()
        for (g in p.currentTracks.groups) {
            if (g.type != C.TRACK_TYPE_TEXT) continue
            for (i in 0 until g.length) {
                val f = g.getTrackFormat(i)
                if (f.label != null && f.label in loaded) continue
                if (!g.isTrackSupported(i)) continue
                out.add(Embedded(g, i, SiteSubs.normLang(f.language), f.label.orEmpty(), g.isTrackSelected(i)))
            }
        }
        return out
    }

    private fun embeddedLine(e: Embedded): CharSequence {
        val sb = android.text.SpannableStringBuilder()
        val from = sb.length
        sb.append(if (e.lang.isBlank()) "?" else Langs.short(e.lang))
        sb.setSpan(android.text.style.StyleSpan(android.graphics.Typeface.BOLD), from, sb.length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        sb.append("\n").append("Вградени в потока - точни за това видео").append(if (e.label.isNotBlank()) " · ${e.label}" else "")
        return sb
    }

    private fun selectEmbedded(e: Embedded) {
        val p = player ?: return
        p.trackSelectionParameters = p.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
            .setOverrideForType(TrackSelectionOverride(e.group.mediaTrackGroup, e.index))
            .build()
        Toast.makeText(this, "Субтитри: вградени" + (if (e.lang.isNotBlank()) " (${Langs.label(e.lang)})" else ""), Toast.LENGTH_SHORT).show()
    }

    /** Веднъж: има точни субтитри (от сайта или в самия поток), а не са включени - подсказка къде са. */
    private fun hintSubs() {
        if (subsHinted) return
        val pb = Graph.stream.playback ?: return
        if (pb.headers.isEmpty() || pb.subs.isNotEmpty()) return
        val emb = embeddedSubs()
        if (emb.any { it.selected }) {
            subsHinted = true
            return
        }
        val site = req?.allSubs.orEmpty().filter { it.provider == "web_track" }
        val lang = (emb.map { it.lang } + site.map { it.lang }).firstOrNull { it == "bg" } ?: (emb.map { it.lang } + site.map { it.lang }).firstOrNull { it == "en" }
        if (lang == null) return
        subsHinted = true
        val where = if (site.any { it.lang == lang }) "от сайта" else "в самото видео"
        Toast.makeText(this, "Има ${if (lang == "bg") "български" else "английски"} субтитри $where - бутон „Субтитри“.", Toast.LENGTH_LONG).show()
    }

    /**
     * Всички субтитри за бутона „Субтитри“: от сайта, намерените до пускането и тези, намерени после
     * (търсенето продължава и докато се гледа - важно при „Продължи гледане“, когато се пуска веднага).
     */
    private fun allSubs(): List<SubtitleResult> {
        val r = req ?: return emptyList()
        val live = r.feed?.results.orEmpty()
        if (live.isEmpty()) return r.allSubs
        return (r.allSubs.filter { it.provider == "web_track" } + live + r.allSubs).distinctBy { it.uid }.take(40)
    }

    private var lateDone = false
    private var lateFirstAt = 0L
    private var lateCheckAt = 0L

    /**
     * При пускане още нямаше субтитри (например „Продължи“ веднага): щом търсенето ги намери, най-добрият се зарежда
     * сам - както при обикновено пускане. Изборът не се запомня; помни се само наместването на всеки субтитър.
     */
    private fun checkLateSubs() {
        val r = req ?: return
        if (!r.subsLater || lateDone || isFinishing) return
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - lateCheckAt < 2000) return
        lateCheckAt = now
        val p = player ?: return
        if (Graph.stream.playback?.subs?.isNotEmpty() == true || embeddedSubs().any { it.selected }) { lateDone = true; return }
        val feed = r.feed ?: run { lateDone = true; return }
        val list = feed.results
        if (list.isEmpty()) {
            if (!feed.searching) lateDone = true
            return
        }
        if (view.isControllerFullyVisible) subsBtn.visibility = View.VISIBLE
        if (lateFirstAt == 0L) lateFirstAt = now
        // Изчаква се търсенето да свърши (най-много 8 секунди след първия резултат), за да се вземе най-добрият.
        if (feed.searching && now - lateFirstAt < 8000) return
        if (p.playbackState == Player.STATE_IDLE) return
        lateDone = true
        chooseSub(list.first(), manual = false)
    }

    private fun openSubPicker() {
        val r = req
        val all = allSubs()
        val emb = embeddedSubs()
        if (all.isEmpty() && emb.isEmpty()) {
            val still = r?.feed?.searching == true
            Toast.makeText(this, if (still) "Субтитрите още се търсят - опитай след малко." else "Няма намерени субтитри за този филм.", Toast.LENGTH_LONG).show()
            return
        }
        // Избира се на ръка: самото зареждане на най-добрия вече не се прави.
        lateDone = true
        val loaded = Graph.stream.playback?.subs.orEmpty()
        val cur = selectedSub()?.uid
        val items: Array<CharSequence> = (emb.map { embeddedLine(it) } +
            all.map { subLine(it, r?.fitTitle, loaded.any { l -> l.uid == it.uid }) }).toTypedArray()
        val title = if (r?.fitTitle != null) "Субтитри   (✓ вероятно пасват · ~ подобно · ? неясно)" else "Субтитри"
        val checked = emb.indexOfFirst { it.selected }.takeIf { it >= 0 }
            ?: all.indexOfFirst { it.uid == cur }.let { if (it >= 0) it + emb.size else -1 }
        AlertDialog.Builder(this)
            .setTitle(title)
            .setSingleChoiceItems(items, checked) { d, pick ->
                d.dismiss()
                if (pick < emb.size) {
                    selectEmbedded(emb[pick])
                    return@setSingleChoiceItems
                }
                val which = pick - emb.size
                val sub = all[which]
                val details = sub.names.joinToString("\n\n").ifBlank { "(без име на издание)" } +
                    "\n\n${sub.providerName} · ${Langs.label(sub.lang)}\n\n" + SubRank.reason(sub, r?.fitTitle) +
                    "\n\nПрегледът не сваля файл. При потвърждение се използва кешът или се сваля само този субтитър."
                AlertDialog.Builder(this)
                    .setTitle("Издание на субтитрите")
                    .setMessage(details)
                    .setPositiveButton("Използвай") { _, _ -> chooseSub(sub) }
                    .setNegativeButton("Назад") { _, _ -> openSubPicker() }
                    .show()
            }
            .setNegativeButton("Затвори", null)
            .show()
    }

    /**
     * Сваля избрания субтитър, прилага запомнения му синхрон и презарежда видеото от същото място.
     * [manual] - избран на ръка (тогава подобен се предлага първи и за следващите епизоди).
     */
    private fun chooseSub(r: SubtitleResult, manual: Boolean = true) {
        Toast.makeText(this, "Сваляне на субтитрите…", Toast.LENGTH_SHORT).show()
        thread(isDaemon = true) {
            val added = try {
                Graph.stream.addSub(r)
            } catch (e: Exception) {
                null
            }
            if (added == null) {
                runOnUiThread { Toast.makeText(this, "Субтитрите не се свалиха" + Graph.stream.lastSubError.let { if (it.isBlank()) "" else " ($it)" } + ". Пробвай друг.", Toast.LENGTH_LONG).show() }
                return@thread
            }
            if (manual) Graph.stream.rememberSubChoice(r)
            val off = Graph.stream.recallOffset(r.uid)
            val list = if (off != Graph.stream.subOffsetMs) Graph.stream.shiftSubs(off) else added
            runOnUiThread {
                offsetMs = off
                showOffset()
                reloadSubs(list, r.uid)
                Toast.makeText(this, "Субтитри: " + (list.firstOrNull { it.uid == r.uid }?.label ?: ""), Toast.LENGTH_SHORT).show()
            }
        }
    }

    /** Презарежда видеото със същите субтитри, но с новото изместване - от същото място. */
    private fun reloadSubs(subs: List<LocalSub>, pickUid: String? = null) {
        val p = player ?: return
        if (subs.isEmpty() || isFinishing) return
        val pos = p.currentPosition
        val play = p.playWhenReady
        // Кой субтитър е включен сега - него запазваме.
        var label: String? = null
        for (g in p.currentTracks.groups) {
            if (g.type != C.TRACK_TYPE_TEXT) continue
            for (i in 0 until g.length) if (g.isTrackSelected(i)) label = g.getTrackFormat(i).label
        }
        val idx = (if (pickUid != null) subs.indexOfFirst { it.uid == pickUid } else subs.indexOfFirst { it.label == label })
            .let { if (it < 0) 0 else it }
        p.trackSelectionParameters = p.trackSelectionParameters.buildUpon()
            .clearOverridesOfType(C.TRACK_TYPE_TEXT)
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
            .setPreferredTextLanguage(subs[idx].lang)
            .build()
        p.setMediaItem(buildItem(pbUrl, subs, idx), pos)
        p.prepare()
        p.playWhenReady = play
    }

    /** Записва докъде е стигнато гледането (за "Продължи гледане"). */
    private fun saveProgress() {
        val p = player ?: return
        val r = req ?: return
        if (p.playbackState == Player.STATE_IDLE || p.playbackState == Player.STATE_ENDED) return
        val pos = p.currentPosition
        val dur = if (p.duration != C.TIME_UNSET && p.duration > 0) p.duration else 0L
        Graph.stream.resumeFrom = pos
        Library.saveProgress(r, pos, dur)
    }

    private fun hideBars() {
        val c = WindowInsetsControllerCompat(window, window.decorView)
        c.hide(WindowInsetsCompat.Type.systemBars())
        c.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
    }

    private fun updatePhoneInfo() {
        if (!remoteOn || !view.isControllerFullyVisible) {
            phoneInfo.visibility = View.GONE
            return
        }
        val ip = Graph.config.addresses().firstOrNull()
        val port = Graph.config.port
        if (ip == null || port == 0) {
            phoneInfo.visibility = View.GONE
            return
        }
        phoneInfo.text = "Телефон: http://$ip:$port · ПИН ${Graph.config.pin}"
        phoneInfo.visibility = View.VISIBLE
    }

    private fun updateStats() {
        updatePhoneInfo()
        val p = player ?: return
        val buffering = p.playbackState == Player.STATE_BUFFERING
        val now = SystemClock.elapsedRealtime()
        if (!buffering) bufferingSince = 0L else if (bufferingSince == 0L) bufferingSince = now
        if (!view.isControllerFullyVisible && !buffering) {
            stats.visibility = View.GONE
            return
        }
        // Кога ще свърши филмът (само докато се вижда лентата с контролите).
        val endsLine = if (p.duration != C.TIME_UNSET && p.duration > 0 && view.isControllerFullyVisible)
            endsAtText(System.currentTimeMillis(), p.duration - p.currentPosition) else ""
        val web = Graph.stream.playback?.webHost.orEmpty()
        if (web.isNotEmpty()) {
            // Поток от уеб сайт: няма пиъри и сийдъри - показваме откъде идва.
            stats.text = "Сайт: $web" + (if (buffering) " · буферира…" else "") + (if (endsLine.isNotEmpty()) "\n$endsLine" else "")
            stats.visibility = View.VISIBLE
            return
        }
        val s = Graph.stream.stats()
        if (s == null) {
            if (endsLine.isNotEmpty()) {
                stats.text = endsLine
                stats.visibility = View.VISIBLE
            } else stats.visibility = View.GONE
            return
        }
        var t = "Пиъри ${s.peers} · сийдъри ${s.seeds} · ↓ ${formatSpeed(s.speed)}"
        val req=Graph.stream.ui.req
        if(buffering)req?.torrent?.let{torrent->
            Graph.transferRates.observe(torrent.hash,s.speed)
            if(!torrent.pack){
                val need=app.torrtv.core.StreamFit.bitrateMbps(torrent.size,req.runtimeMin)
                if(need>0)t+=" · нужно средно ~${formatSpeed((need*1_000_000/8).toLong())}"
            }
        }
        // Дълго буфериране при малко сийдъри: подсказка какво да се направи.
        if (buffering && now - bufferingSince > 10_000 && (s.seeds < 3 || s.speed < 150_000)) {
            t += "\nТекущото теглене не осигурява достатъчно буфер. Натисни Назад и избери друг източник или по-малка версия."
        }
        if (endsLine.isNotEmpty()) t += "\n$endsLine"
        stats.text = t
        stats.visibility = View.VISIBLE
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        // Бутоните за пауза/възпроизвеждане на дистанционното
        val p = player
        if (p != null) {
            when (keyCode) {
                KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> { if (p.isPlaying) p.pause() else p.play(); return true }
                KeyEvent.KEYCODE_MEDIA_PLAY -> { p.play(); return true }
                KeyEvent.KEYCODE_MEDIA_PAUSE -> { p.pause(); return true }
                KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> { p.seekTo(p.currentPosition + 30_000); return true }
                KeyEvent.KEYCODE_MEDIA_REWIND -> { p.seekTo((p.currentPosition - 15_000).coerceAtLeast(0)); return true }
            }
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onStart() {
        super.onStart()
        visible = true
    }

    override fun onStop() {
        super.onStop()
        visible = false
        saveProgress()
        player?.pause()
    }

    override fun onDestroy() {
        if (remoteOn) {
            if (Graph.config.remote === remote) Graph.config.remote = null
            Graph.config.stop()
            remoteOn = false
        }
        handler.removeCallbacks(tick)
        handler.removeCallbacks(applyOffset)
        handler.removeCallbacks(applySeek)
        handler.removeCallbacks(hideSeek)
        player?.release()
        player = null
        super.onDestroy()
        // Потокът се затваря само ако не е сменен със следващия епизод (или вече не е пуснат нов).
        if (isFinishing && !handedOff && !Graph.stream.switching && Graph.stream.token == myToken) Graph.stream.close()
    }
}
