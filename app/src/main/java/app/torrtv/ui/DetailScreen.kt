package app.torrtv.ui

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import app.torrtv.core.StreamFit
import app.torrtv.core.Storage
import app.torrtv.core.formatSize
import app.torrtv.data.Detail
import app.torrtv.data.Media
import app.torrtv.data.MediaType
import app.torrtv.data.torrents.TorrentResult
import app.torrtv.data.torrents.PlaybackAdvisor
import app.torrtv.state.DetailState
import app.torrtv.state.Graph
import app.torrtv.state.Library
import app.torrtv.web.WebSources
import kotlinx.coroutines.launch
import java.util.Locale

fun seedColor(n: Int): Color = when {
    n < 0 -> C.dim
    n >= 20 -> C.green
    n >= 5 -> C.amber
    else -> C.red
}

// Разделите в карето „Откъде да гледаш?“ вдясно. Информацията и бутоните са вляво.
private const val TAB_EPS = "eps"
private const val TAB_TOR = "tor"
private const val TAB_WEB = "web"
private const val TAB_BG = "bg"

private val QUALITIES = listOf("all", "4K", "1080p", "720p", "480p", "SD")

/** Следващата стойност на филтъра по кръг; ако текущата я няма в списъка - първата. */
fun nextOption(options: List<String>, current: String): String =
    if (options.isEmpty()) current else options[(options.indexOf(current) + 1) % options.size]

/**
 * Страницата на филм или сериал. Вляво: заглавието, кратка информация, бутоните, сезоните (при сериал) и подобните
 * заглавия. Вдясно: карето „Откъде да гледаш?“ с торентите, уеб плеърите и българските сайтове (при сериал - и епизодите).
 */
@Composable
fun DetailScreen(
    st: DetailState, onOpen: (Media) -> Unit, onPlay: (TorrentResult, Long) -> Unit,
    sheetOpen: Boolean = false, onBack: (() -> Unit)? = null
) {
    val d = st.detail
    val playFocus = remember { FocusRequester() }
    var quality by remember(st) { mutableStateOf("all") }
    var site by remember(st) { mutableStateOf("all") }
    var pickSite by remember(st) { mutableStateOf(false) }
    var pickQuality by remember(st) { mutableStateOf(false) }
    var pickSource by remember(st){mutableStateOf(false)}
    var showStatus by remember(st){mutableStateOf(false)}
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val leftScroll = remember(st) { ScrollState(0) }
    // „Избери версия“ праща фокуса тук: на избрания раздел в карето „Откъде да гледаш?“.
    val cardFocus = remember { FocusRequester() }
    val scope = rememberCoroutineScope()

    LaunchedEffect(st) { if (st.detail == null) st.start() }
    // Фокусът отива на главния бутон („Продължи“ или „Избери версия“) - при отваряне и когато се върнем тук (освен
    // ако се връщаме от подобно заглавие: тогава е на плаката, от който сме го отворили).
    LaunchedEffect(st, d != null) {
        if (d == null || st.recommendationFocusKey != null) return@LaunchedEffect
        // От Любими („Избери версия“): при филм фокусът е направо в карето „Откъде да гледаш?“.
        if (st.chooseOnOpen && st.type == MediaType.MOVIE) { st.chooseOnOpen = false; if (cardFocus.tryRequest()) return@LaunchedEffect }
        st.chooseOnOpen = false
        playFocus.tryRequest()
    }
    // При „Продължи“ търсенето на торенти е отложено: пуска се, щом диалогът за пускане не е отворен.
    LaunchedEffect(d != null, sheetOpen,st.episodeLoading) { if (d != null && !sheetOpen) st.ensureTorrents() }
    LaunchedEffect(st,st.selectedPane,st.season,st.episode,st.episodeLoading){
        val tab=st.selectedPane
        if(!st.episodeLoading){if(tab==TAB_WEB || tab==TAB_BG)st.ensureWeb() else if(tab==TAB_TOR)st.ensureTorrents(explicit=true)}
    }

    Box(Modifier.fillMaxSize().background(C.bg)) {
        // Фонът: кадърът е вдясно и преминава в черно към текста и към долния край.
        d?.media?.backdropPath?.let { Img(Look.img(it, "w780"), Modifier.align(Alignment.TopEnd).fillMaxWidth(0.78f).fillMaxHeight()) }
        Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(
            0f to C.bg, 0.3f to Color(0xF008090D), 0.62f to Color(0xA608090D), 1f to Color(0x7308090D))))
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.4f to Color(0x0008090D), 1f to C.bg)))

        if (d == null) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                if (st.error != null) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text2("${st.error}", 14, C.red, FontWeight.Medium, 4)
                        Spacer(Modifier.height(12.d))
                        PrimaryButton("Опитай пак", { st.error = null; st.start() })
                    }
                } else Spinner(40.d)
            }
            return@Box
        }

        // Сайтовете, от които има резултати (с брой), най-богатите първи. Един торент може да е на няколко сайта.
        val siteList = remember(st.torrents) {
            val m = LinkedHashMap<String, Int>()
            for (t in st.torrents) {
                m[t.source] = (m[t.source] ?: 0) + 1
                for (o in t.alsoOn) m[o] = (m[o] ?: 0) + 1
            }
            m.entries.sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key }).map { it.key to it.value }
        }
        val siteSel = if (site != "all" && siteList.none { it.first == site }) "all" else site
        val qOptions = remember(st.torrents) {
            val present = st.torrents.map { it.quality }.toSet()
            QUALITIES.filter { it == "all" || it in present }
        }
        val qSel = if (quality in qOptions) quality else "all"
        val shown = remember(st.torrents, qSel, siteSel) {
            st.torrents.filter { (qSel == "all" || it.quality == qSel) && (siteSel == "all" || it.onSite(siteSel)) }.take(60)
        }
        val web = remember(st.detail, st.season, st.episode, st.bgWebSources, st.apiWebSources) { st.webSources() }
        // Българските сайтове (с техния плеър) са отделно от другите уеб плеъри.
        val bgList = remember(web, st.bgWebSources) {
            val keys = st.bgWebSources.map { it.key }.toSet()
            web.filter { it.key in keys || it.originalPlayer }
        }
        val webList = remember(web, bgList) { web.filter { s -> bgList.none { it.key == s.key } } }
        val webOn = Graph.prefs.webEnabled
        // Свободно място на избраното място и измерени скорости - за етикетите „събира се“ и „гладко“.
        val place = remember { Storage.chosen(ctx, Graph.prefs.storageId) }
        val freeBytes = remember(place, st.torrents.size) { Storage.free(place) }
        val builtinPlayer = Graph.prefs.player == "builtin"
        val netMbps = Graph.prefs.netMbps.toDouble()
        val diskMBps = Graph.prefs.diskMBps.toDouble()
        val isTv = d.media.type == MediaType.TV
        val runtimeMin = if (isTv) st.episodes.firstOrNull { it.number == st.episode }?.runtime?.takeIf { it > 0 } ?: d.runtime else d.runtime
        val capacity=PlaybackAdvisor.Capacity(runtimeMin,freeBytes,netMbps,diskMBps,builtinPlayer)
        val rowFit: (TorrentResult) -> Pair<StreamFit.Level, StreamFit.Level> = { t ->
            PlaybackAdvisor.assess(t,capacity,Graph.transferRates.mbps(t.hash)).let{it.storage to it.smooth}
        }
        val best = PlaybackAdvisor.choose(st.torrents,capacity){Graph.transferRates.mbps(it)}
        // Започнато ли е вече? За сериал - само ако е избран същият епизод.
        val pr = Library.progressOf(d.media.key)?.takeIf {
            !it.nextUp && (d.media.type == MediaType.MOVIE || (it.season == st.season && it.episode == st.episode))
        }
        if(pickSource)SourcePicker(st,null,
            onTorrent={onPlay(it,0L)},
            onWeb={i->app.torrtv.web.WebPlay.open(ctx,st.webSources(),i,st.webRequest())},
            onDismiss={pickSource=false})
        if(showStatus)SourceStatusDialog(st){showStatus=false}

        if (pickSite) PickDialog(
            "Сайт",
            listOf(PickOption("all", "Всички сайтове", "${st.torrents.size}")) + siteList.map { PickOption(it.first, it.first, "${it.second}") },
            siteSel, { site = it; pickSite = false }, { pickSite = false }
        )
        if (pickQuality) PickDialog(
            "Качество",
            qOptions.map { q -> PickOption(q, if (q == "all") "Всички" else q, "${if (q == "all") st.torrents.size else st.torrents.count { it.quality == q }}") },
            qSel, { quality = it; pickQuality = false }, { pickQuality = false }
        )

        val tabs = buildList {
            if (isTv) add(Triple(TAB_EPS, "Епизоди", if (st.episodes.isNotEmpty()) "${st.episodes.size}" else ""))
            add(Triple(TAB_TOR, "Торенти", if (st.torrents.isNotEmpty()) "${st.torrents.size}" else if (st.searching) "…" else if (st.sourceOnly) "" else "0"))
            if (!st.sourceOnly || webList.isNotEmpty()) add(Triple(TAB_WEB, "Уеб плеъри", if (webOn && webList.isNotEmpty()) "${webList.size}" else ""))
            add(Triple(TAB_BG, "БГ сайтове",
                if (!webOn) "" else if (bgList.isNotEmpty()) "${bgList.size}" else if (st.webLoading) "…" else if (st.webCheckedOrRequested) "0" else ""))
        }
        val tab = st.selectedPane.takeIf { id -> tabs.any { it.first == id } } ?: tabs.first().first

        Row(Modifier.fillMaxSize().padding(start = 42.d, end = 42.d), horizontalArrangement = Arrangement.spacedBy(24.d)) {
            // Вляво: информацията и бутоните; плъзга се нагоре, когато фокусът слезе до подобните заглавия.
            Column(
                (if (isTv) Modifier.width(430.d) else Modifier.weight(1f)).fillMaxHeight().verticalScroll(leftScroll)
                    .padding(top = 16.d, bottom = 24.d)
            ) {
                if (onBack != null) BackLink(onBack) else Spacer(Modifier.height(26.d))
                Spacer(Modifier.height(10.d))
                DetailHeader(st, d, best, pr, playFocus, onPlay) {
                    if (isTv) pickSource = true
                    else {
                        // Няма торенти: направо сайтовете (БГ, ако има българска версия).
                        if (!st.searching && st.torrents.isEmpty()) st.selectedPane = if (Graph.bgWeb.has(d.media)) TAB_BG else TAB_WEB
                        else if (st.selectedPane == TAB_EPS) st.selectedPane = TAB_TOR
                        scope.launch { cardFocus.tryRequest() }
                    }
                }
                if (isTv && d.seasons.isNotEmpty()) SeasonList(st, d)
                if (!st.sourceOnly) SimilarRow(st, onOpen)
            }

            // Вдясно: откъде да се гледа (при сериал - и епизодите на избрания сезон).
            val cardShape = RoundedCornerShape(14.d)
            Column(
                (if (isTv) Modifier.weight(1f) else Modifier.width(340.d)).fillMaxHeight()
                    .padding(top = 52.d, bottom = 20.d)
                    .clip(cardShape).background(Color(0xE60E1016)).border(1.d, C.ghostLine, cardShape)
                    .padding(start = 14.d, end = 14.d, top = 12.d, bottom = 10.d)
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.d)) {
                    if (tab == TAB_EPS) {
                        val all = st.episodes.map { it.number }
                        val allSeen = all.isNotEmpty() && all.all { Library.isWatched(d.media, st.season, it) }
                        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                            Text2(if (st.season == 0) "Специални" else "Сезон ${st.season}", 15, C.text, FontWeight.Bold, 1)
                            if (all.isNotEmpty()) Text2("  ·  ${all.size} " + if (all.size == 1) "епизод" else "епизода", 13, C.dim, FontWeight.Medium, 1)
                        }
                        if (all.isNotEmpty()) Chip(if (allSeen) "✓ Сезонът е гледан" else "Отметни сезона като гледан", false,
                            { Library.setSeasonWatched(d.media, st.season, all, !allSeen) }, compact = true)
                    } else {
                        Text2("Откъде да гледаш?", 15, C.text, FontWeight.Bold, 1, Modifier.weight(1f))
                        if (st.searching || st.webLoading) Spinner(14.d)
                        Chip("↻ Обнови", false, { st.refreshSources() }, compact = true)
                    }
                }
                Spacer(Modifier.height(8.d))
                Row(horizontalArrangement = Arrangement.spacedBy(6.d)) {
                    tabs.forEach { (id, label, count) -> CardTab(label, count, tab == id, if (tab == id) cardFocus else null) { st.selectedPane = id } }
                }
                Box(Modifier.fillMaxWidth().height(1.d).background(C.line))
                Spacer(Modifier.height(8.d))
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    when (tab) {
                        TAB_EPS -> EpisodesList(st, d) { pickSource = true }
                        TAB_WEB -> WebList(st, webList, web, webOn, bg = false)
                        TAB_BG -> WebList(st, bgList, web, webOn, bg = true)
                        else -> TorrentsList(
                            st, shown,
                            if (qOptions.size > 1) qSel else null, if (siteList.size > 1) siteSel else null,
                            { pickQuality = true }, { pickSite = true }, rowFit, onPlay, qSel + "|" + siteSel
                        )
                    }
                }
                CardFooter(
                    st, tab,
                    "Свободно " + app.torrtv.core.CacheManager.fmt(freeBytes) + " (" + place.label.lowercase() + ")" +
                        (if (netMbps > 0) " · мрежа ${netMbps.toInt()} Mbit/s" else "")
                ) { showStatus = true }
            }
        }
    }
}

/** „‹ Назад“ горе вляво - за тези, които не помнят бутона на дистанционното. */
@Composable
private fun BackLink(onBack: () -> Unit) {
    Focusable(onBack, Modifier, RoundedCornerShape(8.d), 1.03f, ring = false) { f ->
        Text2("‹  Назад", 12, if (f) C.bg else C.soft, FontWeight.SemiBold, 1,
            Modifier.background(if (f) C.text else Color.Transparent).padding(horizontal = 8.d, vertical = 5.d))
    }
}

/** Рамкиран знак до заглавието (4K, БГ аудио, MAL 8.5...). */
@Composable
private fun Tag(text: String, color: Color = C.text, line: Color = Color(0x59FFFFFF)) {
    Box(Modifier.border(1.d, line, RoundedCornerShape(5.d)).padding(horizontal = 8.d, vertical = 3.d)) {
        Text2(text, 10, color, FontWeight.Bold, 1)
    }
}

/** Заглавието, кратка информация, описанието, бутоните и какво ще се пусне. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DetailHeader(
    st: DetailState, d: Detail, best: TorrentResult?, pr: Library.Progress?, playFocus: FocusRequester,
    onPlay: (TorrentResult, Long) -> Unit, onChoose: () -> Unit
) {
    val isTv = d.media.type == MediaType.TV
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val resumeScope = rememberCoroutineScope()
    // Когато фокусът е на бутон само със знак (♡, ✓), редът под бутоните казва какво прави.
    var iconHint by remember(st) { mutableStateOf<String?>(null) }
    Row(horizontalArrangement = Arrangement.spacedBy(18.d)) {
        if (!isTv) {
            Img(
                Look.img(d.media.posterPath, "w342"),
                Modifier.width(112.d).height(168.d).clip(RoundedCornerShape(10.d)).border(1.d, C.line, RoundedCornerShape(10.d))
            )
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.d)) {
            val big = d.media.title.length <= 24
            Text(
                d.media.title.uppercase(), color = C.text, fontFamily = TitleFont,
                fontSize = if (big) 32.t else 26.t, lineHeight = if (big) 33.t else 27.t,
                maxLines = 2, overflow = TextOverflow.Ellipsis
            )
            if (d.media.originalTitle.isNotBlank() && !d.media.originalTitle.equals(d.media.title, ignoreCase = true)) {
                Text2("Оригинално заглавие: " + d.media.originalTitle, 11, C.dim, FontWeight.Normal, 1)
            }
            val meta = listOf(
                d.media.year,
                d.genres.take(2).joinToString(", ") { it.name },
                if (!isTv && d.runtime > 0) runtimeText(d.runtime) else "",
                if (isTv && d.seasons.isNotEmpty()) d.seasons.count { it.number > 0 }.let { n -> if (n == 1) "1 сезон" else "$n сезона" } else "",
                if (isTv) d.status else ""
            ).filter { it.isNotBlank() }
            Text(
                buildAnnotatedString {
                    append(meta.joinToString("  ·  "))
                    if (d.media.rating > 0) {
                        if (meta.isNotEmpty()) append("  ·  ")
                        withStyle(SpanStyle(color = C.gold, fontWeight = FontWeight.Bold)) {
                            append("★ " + String.format(Locale.US, "%.1f", d.media.rating))
                        }
                    }
                },
                color = C.soft, fontSize = 12.t, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis
            )
            Row(horizontalArrangement = Arrangement.spacedBy(6.d)) {
                best?.quality?.takeIf { it == "4K" || it == "1080p" }?.let { q ->
                    if (q == "4K") Tag("4K", C.gold, C.gold) else Tag(q)
                }
                if (Graph.prefs.webEnabled && st.bgWebSources.any { it.bgAudio }) Tag("БГ аудио", C.green, C.green)
                if (st.subResults.any { it.lang == "bg" }) Tag("БГ субтитри")
                if (d.isAnime) {
                    // Оценката от MyAnimeList (за сериал - на избрания сезон); без мрежа просто не се показва.
                    val anime by androidx.compose.runtime.produceState<app.torrtv.data.AnimeInfo.Score?>(null, d.media.key, st.season) {
                        value = Graph.anime.target(d.media, d.imdbId, if (isTv) st.season else null, 1)?.let { Graph.anime.score(it) }
                    }
                    anime?.let { s ->
                        Tag(if (s.mal > 0) "MAL " + String.format(Locale.US, "%.2f", s.mal) else "AniList ${s.anilist}%", Color(0xFF9CB8FF), Color(0x999CB8FF))
                    }
                }
            }
            if (d.isAnime && isTv) {
                LaunchedEffect(d.media.key) { Graph.anime.loadAiring() }
                app.torrtv.data.AnimeInfo.airing[d.media.key]?.let { a ->
                    Text2("Следващ епизод: " + app.torrtv.data.AnimeInfo.airingLabel(a), 12, C.green, FontWeight.Bold, 1)
                }
            }
        }
    }
    Spacer(Modifier.height(10.d))
    Text2(d.media.overview.ifBlank { "Няма описание." }, 12, Color(0xFFB7BCC7), FontWeight.Normal, 3)
    Spacer(Modifier.height(12.d))
    val epLabel = if (isTv && st.season >= 0 && st.episode > 0) (if (st.season == 0) "  Спец. Е${st.episode}" else "  С${st.season} Е${st.episode}") else ""
    FlowRow(horizontalArrangement = Arrangement.spacedBy(9.d), verticalArrangement = Arrangement.spacedBy(9.d)) {
        if (pr != null) {
            PrimaryButton("▶  Продължи" + if (isTv) epLabel else " · " + Library.fmt(pr.posMs), {
                if (pr.web != null) resumeScope.launch { WebResume.open(ctx, st, pr) } else onPlay(pr.torrent(), pr.posMs)
            }, focusRequester = playFocus)
        }
        // Главният бутон: изборът откъде да се гледа (торент, уеб плеър или БГ сайт) - вдясно, а при сериал - за епизода.
        PrimaryButton(
            "☰  Избери версия" + epLabel,
            { st.webResume = null; onChoose() },
            primary = pr == null,
            focusRequester = if (pr == null) playFocus else null
        )
        val fav = Library.isFavorite(d.media.key)
        IconButton(if (fav) "♥" else "♡", fav, C.accent2, { iconHint = if (it) (if (fav) "Махни от любими" else "Добави в любими") else null }) {
            Library.toggleFavorite(d.media)
        }
        val seen = Library.isWatched(d.media, if (isTv) st.season else null, if (isTv) st.episode else null)
        IconButton("✓", seen, C.green, {
            iconHint = if (!it) null else when {
                seen -> "Махни отметката „гледан“"
                isTv -> "Отбележи епизода като гледан"
                else -> "Отбележи като гледан"
            }
        }) { Library.setWatched(d.media, if (isTv) st.season else null, if (isTv) st.episode else null, !seen) }
    }
    // Ред под бутоните: какво ще се пусне (или докъде е гледано).
    val few = pr == null && best != null && best.seeders in 0..4
    val left = pr?.let { ((it.durMs - it.posMs) / 60_000).toInt() }?.takeIf { it > 0 }
    val hint = iconHint ?: when {
        few -> "Най-добрият торент има само ${best!!.seeders} ${if (best.seeders == 1) "сийдър" else "сийдъра"} и може да буферира. Пробвай друг от списъка или „БГ сайтове“."
        pr != null -> listOf(
            if (isTv) epLabel.trim() + (st.episodes.firstOrNull { it.number == pr.episode }?.name?.takeIf { it.isNotBlank() }?.let { " „$it“" } ?: "")
            else "Спряно на " + Library.fmt(pr.posMs),
            left?.let { "остават $it мин" } ?: "",
            pr.web?.host ?: ""
        ).filter { it.isNotBlank() }.joinToString(" · ")
        best != null -> "Препоръчан: " + listOf(
            best.quality, formatSize(best.size), if (best.seeders >= 0) "${best.seeders} сийдъра" else "", best.source
        ).filter { it.isNotBlank() }.joinToString(" · ")
        else -> ""
    }
    if (hint.isNotBlank()) {
        Spacer(Modifier.height(7.d))
        Text2(hint, 11, if (few && iconHint == null) C.amber else C.dim, FontWeight.Medium, 2)
    }
    if (d.cast.isNotEmpty()) {
        Spacer(Modifier.height(10.d))
        Text(
            buildAnnotatedString {
                withStyle(SpanStyle(color = C.dim)) { append("В ролите: ") }
                append(d.cast.take(5).joinToString(", "))
            },
            color = C.soft, fontSize = 11.t, maxLines = 2, overflow = TextOverflow.Ellipsis
        )
    }
}

/** 128 -> „2 ч 08 мин“. */
private fun runtimeText(min: Int): String =
    if (min < 60) "$min мин" else "${min / 60} ч " + (min % 60).toString().padStart(2, '0') + " мин"

/** Квадратен бутон само със знак (♡ любими, ✓ гледан). [onFocus] казва кога е на фокус - за надписа под бутоните. */
@Composable
private fun IconButton(glyph: String, on: Boolean, onColor: Color, onFocus: (Boolean) -> Unit, onClick: () -> Unit) {
    val shape = RoundedCornerShape(10.d)
    Focusable(onClick, Modifier.onFocusChanged { onFocus(it.isFocused) }, shape, 1.06f, ring = false) { f ->
        Box(
            Modifier.size(40.d).background(if (f) C.white else C.flat).border(if (f) 3.d else 1.d, if (f) C.ring else C.ghostLine, shape),
            contentAlignment = Alignment.Center
        ) { Text(glyph, color = if (f) C.bg else if (on) onColor else C.text, fontSize = 17.t, fontWeight = FontWeight.Bold) }
    }
}

/** Сезоните един под друг, с колко е гледано от всеки. */
@Composable
private fun SeasonList(st: DetailState, d: Detail) {
    Spacer(Modifier.height(16.d))
    Text2("Сезони", 11, C.dim, FontWeight.Bold, 1)
    Spacer(Modifier.height(6.d))
    Column(Modifier.width(270.d), verticalArrangement = Arrangement.spacedBy(5.d)) {
        // Специалните епизоди са последни.
        d.seasons.sortedBy { if (it.number == 0) Int.MAX_VALUE else it.number }.forEach { s ->
            val seen = (1..s.episodes).count { Library.isWatched(d.media, s.number, it) }
            val sel = s.number == st.season
            Focusable({ st.selectSeason(s.number); st.selectedPane = TAB_EPS }, Modifier.fillMaxWidth(), RoundedCornerShape(9.d), 1.02f, ring = false) { f ->
                Row(
                    Modifier.fillMaxWidth().background(if (f) C.text else if (sel) Color(0x24FFFFFF) else C.card)
                        .padding(horizontal = 12.d, vertical = 9.d),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text2(if (s.number == 0) "Специални" else "Сезон ${s.number}", 13, if (f) C.bg else if (sel) C.text else C.soft,
                        if (sel) FontWeight.Bold else FontWeight.Medium, 1, Modifier.weight(1f))
                    val (txt, col) = when {
                        s.episodes > 0 && seen >= s.episodes -> "✓ гледан" to C.green
                        seen > 0 -> "$seen от ${s.episodes}" to C.soft
                        s.episodes > 0 -> "${s.episodes} еп." to C.dim
                        else -> "" to C.dim
                    }
                    if (txt.isNotBlank()) Text2(txt, 11, if (f) C.bg else col, FontWeight.SemiBold, 1)
                }
            }
        }
    }
}

/** Подобни заглавия: зареждат се с отварянето и дописват още при края на реда. */
@Composable
private fun SimilarRow(st: DetailState, onOpen: (Media) -> Unit) {
    val recs = st.recs
    val scope = rememberCoroutineScope()
    val rowState = st.recommendationListState
    LaunchedEffect(st) { if (!recs.started) recs.loadNext() }
    LaunchedEffect(st) {
        snapshotFlow {
            val li = rowState.layoutInfo
            minOf(li.visibleItemsInfo.lastOrNull()?.index ?: -1,recs.items.size-1) to recs.items.size
        }.collect { (last, total) -> if (total>0 && recs.error==null && last >= total - 4) recs.loadNext() }
    }
    if (recs.started && recs.exhausted && recs.items.isEmpty() && recs.error == null) return
    Spacer(Modifier.height(18.d))
    Text2("Подобни заглавия", 15, C.text, FontWeight.Bold, 1)
    if (recs.items.isEmpty()) {
        if (recs.error != null) {
            Row(Modifier.padding(top = 8.d), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.d)) {
                Text2(recs.error ?: "", 12, C.red, FontWeight.Normal, 3, Modifier.weight(1f))
                PrimaryButton("Опитай пак", { scope.launch { recs.retry() } }, primary = false)
            }
        } else Box(Modifier.height(100.d).fillMaxWidth(), contentAlignment = Alignment.Center) { Spinner(22.d) }
        return
    }
    LazyRow(
        state = rowState,
        contentPadding = PaddingValues(vertical = 10.d),
        horizontalArrangement = Arrangement.spacedBy(10.d)
    ) {
        items(recs.items, key = { it.key },contentType={"poster"}) { m ->
            val fr=remember{FocusRequester()}
            if(st.recommendationFocusKey==m.key)LaunchedEffect(Unit){fr.tryRequest();st.recommendationFocusKey=null}
            Poster(m,96.d,{st.recommendationFocusKey=m.key;onOpen(m)},focusRequester=fr)
        }
        if (recs.loading) item { Box(Modifier.width(50.d).height(144.d), contentAlignment = Alignment.Center) { Spinner(20.d) } }
    }
}

/** Раздел в карето: избраният е бял с червена черта отдолу; минаването с фокуса го избира. */
@Composable
private fun CardTab(label: String, count: String, selected: Boolean, focusRequester: FocusRequester? = null, onSelect: () -> Unit) {
    Focusable(onSelect, Modifier, RoundedCornerShape(8.d), 1.03f, ring = false, onFocus = onSelect, focusRequester = focusRequester) { f ->
        Column(Modifier.width(IntrinsicSize.Max).background(if (f) C.text else Color.Transparent).padding(start = 7.d, end = 7.d, top = 6.d)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                val c = if (f) C.bg else if (selected) C.text else C.dim
                Text2(label, 12, c, if (selected) FontWeight.Bold else FontWeight.Medium, 1)
                if (count.isNotBlank()) Text2(" $count", 12, c, if (selected) FontWeight.Bold else FontWeight.Medium, 1)
            }
            Spacer(Modifier.height(6.d))
            Box(Modifier.fillMaxWidth().height(2.d).background(if (selected && !f) C.accent else Color.Transparent))
        }
    }
}

/** Епизодите на избрания сезон един под друг. OK на епизод отваря „Откъде да гледаш?“ за него. */
@Composable
private fun EpisodesList(st: DetailState, d: Detail, onPick: () -> Unit) {
    val list = remember(st, st.season) { LazyListState() }
    // При отваряне се вижда избраният епизод (например този от „Продължи гледане“).
    LaunchedEffect(st, st.season, st.episodes.size) {
        val i = st.episodes.indexOfFirst { it.number == st.episode }
        if (i > 0) list.scrollToItem(i)
    }
    Column(Modifier.fillMaxSize()) {
        if(st.episodeLoading)Row(Modifier.padding(vertical = 4.d), verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.d)){
            Spinner(16.d);Text2("Зареждат се епизодите…",12,C.dim,FontWeight.Medium,1)
        }
        if(st.episodeError!=null)ErrorLine(st.episodeError.orEmpty(),{st.retryEpisodes()})
        if(!st.episodeLoading && st.episodeError==null && st.episodes.isEmpty())
            Text2("Няма данни за епизодите на този сезон. Виж „БГ сайтове“ и „Уеб плеъри“.",12,C.dim,FontWeight.Medium,3)
        val prog = Library.progressOf(d.media.key)?.takeIf { !it.nextUp && it.season == st.season && it.durMs > 0 }
        LazyColumn(
            Modifier.fillMaxWidth().weight(1f), state = list,
            contentPadding = PaddingValues(vertical = 4.d, horizontal = 2.d), verticalArrangement = Arrangement.spacedBy(6.d)
        ) {
            items(st.episodes, key = { it.number }) { e ->
                val sel = e.number == st.episode
                val seen = Library.isWatched(d.media, st.season, e.number)
                // OK на епизод: веднага „Откъде да гледаш?“ за него (торент, уеб сайт или БГ сайт).
                Focusable({ st.selectEpisode(e.number); onPick() }, Modifier.fillMaxWidth(), RoundedCornerShape(10.d), 1.012f) { f ->
                    Row(
                        Modifier.fillMaxWidth().background(if (f) C.cardHi else if (sel) Color(0x1FFFFFFF) else Color.Transparent).padding(6.d),
                        horizontalArrangement = Arrangement.spacedBy(12.d)
                    ) {
                        Box(Modifier.width(124.d).height(70.d).clip(RoundedCornerShape(8.d))) {
                            Img(Look.img(e.stillPath, "w300"), Modifier.fillMaxSize(), fade = false)
                            if (seen) Box(Modifier.align(Alignment.TopEnd).padding(5.d)) { Pill("✓", Color(0xCC000000), C.green) }
                            if (prog != null && prog.episode == e.number) {
                                Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(3.d).background(Color(0x66FFFFFF))) {
                                    Box(Modifier.fillMaxHeight().fillMaxWidth((prog.posMs.toFloat() / prog.durMs).coerceIn(0.02f, 1f)).background(C.accent))
                                }
                            }
                        }
                        Column(Modifier.weight(1f).padding(top = 2.d), verticalArrangement = Arrangement.spacedBy(3.d)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text2("${e.number}. " + e.name.ifBlank { "Епизод ${e.number}" }, 12, if (sel) C.accent2 else C.text, FontWeight.Bold, 1, Modifier.weight(1f))
                                if (e.runtime > 0) Text2("${e.runtime} мин", 10, C.dim, FontWeight.Medium, 1)
                            }
                            Text2(e.overview.ifBlank { e.airDate }, 10, C.dim, FontWeight.Normal, if (f) 3 else 2)
                        }
                    }
                }
            }
        }
    }
}

/** Торентите в карето: по желание с филтър по качество и по сайт. */
@Composable
private fun TorrentsList(
    st: DetailState, shown: List<TorrentResult>, quality: String?, site: String?,
    onQuality: () -> Unit, onSite: () -> Unit,
    rowFit: (TorrentResult) -> Pair<StreamFit.Level, StreamFit.Level>, onPlay: (TorrentResult, Long) -> Unit, resetKey: String
) {
    // Нов списък (и връщане най-горе) при смяна на филтъра.
    val rows = remember(st, resetKey) { LazyListState() }
    Column(Modifier.fillMaxSize()) {
        if (quality != null || site != null) {
            Row(Modifier.padding(bottom = 7.d), horizontalArrangement = Arrangement.spacedBy(6.d)) {
                if (quality != null) DropBox("Качество", quality.takeIf { it != "all" }, onQuality)
                if (site != null) DropBox("Сайт", site.takeIf { it != "all" }, onSite)
            }
        }
        LazyColumn(
            Modifier.fillMaxWidth().weight(1f), state = rows,
            contentPadding = PaddingValues(vertical = 2.d, horizontal = 2.d), verticalArrangement = Arrangement.spacedBy(5.d)
        ) {
            if (shown.isEmpty()) {
                item(key = "none") {
                    Text2(
                        when {
                            st.searching -> "Търсене в източниците…"
                            st.torrents.isNotEmpty() -> "Няма торенти с този избор. Смени качеството или сайта."
                            else -> "Няма намерени торенти. Пробвай „БГ сайтове“ или „Уеб плеъри“."
                        },
                        12, C.dim, FontWeight.Normal, 3, Modifier.padding(vertical = 6.d)
                    )
                }
            }
            items(shown, key = { it.hash + it.source }) { t ->
                val fit = remember(t.hash, st.subResults) { st.subFit(t) }
                val (sf, sm) = rowFit(t)
                TorrentRow(t, fit, sf, sm) { onPlay(t, 0L) }
            }
        }
    }
}

/** Уеб плеърите или българските сайтове ([bg]) за избрания филм или епизод. */
@Composable
private fun WebList(st: DetailState, list: List<WebSources.Source>, all: List<WebSources.Source>, webOn: Boolean, bg: Boolean) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    Column(Modifier.fillMaxSize()) {
        if (bg && st.type == MediaType.TV) st.detail?.let { WebEpisodeSelectors(st, it) }
        if (st.webLoading) Row(Modifier.padding(vertical = 4.d), verticalAlignment = Alignment.CenterVertically) {
            Spinner(14.d); Spacer(Modifier.width(8.d))
            Text2(if (bg) "Питат се българските сайтове…" else "Проверяват се плеърите…", 11, C.dim, FontWeight.Normal, 1)
        }
        if (st.webError != null) Text2(st.webError.orEmpty(), 11, C.amber, FontWeight.Medium, 3, Modifier.padding(vertical = 4.d))
        when {
            !webOn -> Text2("Уеб сайтовете са изключени. Включват се от Настройки → Уеб сайтове.", 12, C.dim, FontWeight.Normal, 3)
            list.isEmpty() -> Text2(
                when {
                    st.webLoading -> "Версиите още се проверяват…"
                    bg -> "Няма намерена версия в българските сайтове за това заглавие."
                    else -> "Няма намерени уеб плеъри. Опитай „Обнови“."
                }, 12, C.dim, FontWeight.Normal, 3, Modifier.padding(vertical = 6.d)
            )
            else -> LazyColumn(
                Modifier.fillMaxWidth().weight(1f),
                contentPadding = PaddingValues(vertical = 2.d, horizontal = 2.d), verticalArrangement = Arrangement.spacedBy(5.d)
            ) {
                items(list, key = { it.key }) { s ->
                    PickRow(
                        left = if (s.bgAudio) "🇧🇬" else if (bg) "BG" else "WEB", title = s.host,
                        sub = webLine(s, st), right = "▶", rightColor = C.accent
                    ) { app.torrtv.web.WebPlay.open(ctx, all, all.indexOfFirst { it.key == s.key }.coerceAtLeast(0), st.webRequest()) }
                }
            }
        }
    }
}

/** Долу в карето: субтитрите, кои източници не са отговорили и подробното състояние. */
@Composable
private fun CardFooter(st: DetailState, tab: String, freeText: String, onStatus: () -> Unit) {
    val failedSubs = st.subStatus.entries.filter { it.value.startsWith("✗") }.map { it.key }.sorted()
    val failedTor = st.torrentStatus.entries.filter { it.value.startsWith("✗") }.map { it.key }.sorted()
    Spacer(Modifier.height(6.d))
    Box(Modifier.fillMaxWidth().height(1.d).background(C.line))
    Row(Modifier.fillMaxWidth().padding(top = 7.d), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.d)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.d)) {
            val found = st.subResults
            Text2(
                when {
                    st.subSearching -> "Субтитри: търсят се…"
                    found.isNotEmpty() -> "✓ Субтитри: " + subsSummary(found.map { it.lang })
                    else -> "Субтитри: не са намерени"
                },
                10, if (found.isNotEmpty()) C.soft else C.dim, FontWeight.Medium, 1
            )
            val line = when {
                tab == TAB_TOR && failedTor.isNotEmpty() -> "Не отговориха: " + failedTor.joinToString(", ")
                tab == TAB_TOR -> freeText
                (tab == TAB_BG || tab == TAB_WEB) && st.bgSilent.isNotEmpty() -> "Не отговарят: ${st.bgSilent.joinToString(", ")}. „Обнови“ ги пита пак."
                failedSubs.isNotEmpty() -> "Субтитри не дадоха: " + failedSubs.joinToString(", ")
                else -> ""
            }
            if (line.isNotBlank()) Text2(line, 10, if (line.startsWith("Не ")) C.amber else C.dim, FontWeight.Normal, 2)
        }
        Chip("Състояние", false, onStatus, compact = true)
    }
}

/** [„bg“, „bg“, „en“] -> „2 български, 1 английски“. */
internal fun subsSummary(langs: List<String>): String {
    val names = mapOf("bg" to "български", "en" to "английски")
    val counts = langs.groupingBy { it.lowercase(Locale.ROOT) }.eachCount()
    val main = listOf("bg", "en").mapNotNull { l -> counts[l]?.let { "$it ${names[l]}" } }
    val other = counts.filterKeys { it !in names }.values.sum()
    return (main + if (other > 0) listOf("$other други") else emptyList()).joinToString(", ")
}

/** Ред от менюто вляво: избраният раздел има златна чертичка, фокусираният е светъл. */
@Composable
internal fun SideTab(label: String, count: String, selected: Boolean, onClick: () -> Unit) {
    Focusable(onClick, Modifier.fillMaxWidth(), RoundedCornerShape(10.d), 1f, ring = false) { f ->
        Row(
            Modifier.fillMaxWidth()
                .background(if (f) C.text else if (selected) Color(0x2EFFFFFF) else C.card)
                .padding(start = 8.d, end = 10.d, top = 8.d, bottom = 8.d),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                Modifier.width(3.d).height(16.d).clip(RoundedCornerShape(2.d))
                    .background(if (!selected) Color.Transparent else if (f) C.bg else C.accent)
            )
            Spacer(Modifier.width(9.d))
            Text2(
                label, 14, if (f) C.bg else if (selected) C.text else Color(0xFFB9C0D0),
                if (selected) FontWeight.Bold else FontWeight.SemiBold, 1, Modifier.weight(1f)
            )
            if (count.isNotBlank()) Text2(count, 12, if (f) C.bg else if (selected) C.accent2 else C.dim, FontWeight.Bold, 1)
        }
    }
}

/** Филтър с една стойност: OK превключва към следващата. */
@Composable
internal fun FilterButton(label: String, value: String, onClick: () -> Unit) {
    Focusable(onClick, Modifier.fillMaxWidth(), RoundedCornerShape(10.d), 1f, ring = false) { f ->
        Row(
            Modifier.fillMaxWidth()
                .background(if (f) C.text else C.card)
                .then(if (f) Modifier else Modifier.border(1.d, C.line, RoundedCornerShape(10.d)))
                .padding(horizontal = 10.d, vertical = 8.d),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text2(label, 11, if (f) C.bg else C.dim, FontWeight.Medium, 1)
            Spacer(Modifier.width(8.d))
            Text2(value, 13, if (f) C.bg else C.text, FontWeight.SemiBold, 1, Modifier.weight(1f))
            Text2("›", 16, if (f) C.bg else C.accent, FontWeight.ExtraBold, 1)
        }
    }
}

@Composable
internal fun PaneTitle(text: String, sub: String = "") {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text2(text, 16, C.text, FontWeight.Bold, 1)
        if (sub.isNotBlank()) {
            Spacer(Modifier.width(10.d))
            Text2(sub, 12, C.dim, FontWeight.Medium, 1)
        }
    }
}

@Composable
private fun WebEpisodeSelectors(st:DetailState,d:Detail) {
    var seasonsOpen by remember(st){mutableStateOf(false)}
    var episodesOpen by remember(st){mutableStateOf(false)}
    val seasons=(d.seasons.map{it.number}+st.webSeries.seasons).filter{it>=0}.distinct().sorted()
    val webEpisodes=st.webSeries.episodes.filter{it.season==st.season}
    val numbers=(st.episodes.map{it.number}+webEpisodes.map{it.number}).distinct().sorted()
    if(seasons.isEmpty() && !st.episodeLoading && !st.webLoading){
        Text2("Сезоните и епизодите се избират от плеъра на сайта.",13,C.dim,FontWeight.Normal,2)
        return
    }
    Row(Modifier.padding(vertical=4.d),horizontalArrangement=Arrangement.spacedBy(8.d)) {
        if(seasons.isNotEmpty())Chip(if(st.season==0)"Специални ▾" else "Сезон ${st.season} ▾",true,{seasonsOpen=true})
        Chip(if(numbers.isEmpty() && (st.episodeLoading || st.webLoading))"Зареждат се епизоди…" else if(numbers.isEmpty())"Избор в плеъра" else "Епизод ${st.episode} ▾",true,{if(numbers.isNotEmpty())episodesOpen=true})
    }
    if(seasonsOpen)PickDialog("Сезон",seasons.map{n->PickOption(n.toString(),if(n==0)"Специални епизоди" else "Сезон $n",
        if(st.webSeries.episodes.any{it.season==n})"Уеб" else "")},st.season.toString(),{st.selectSeason(it.toInt());seasonsOpen=false},{seasonsOpen=false})
    if(episodesOpen)PickDialog("Епизод",numbers.map{n->
        val meta=st.episodes.firstOrNull{it.number==n};val available=webEpisodes.firstOrNull{it.number==n}
        PickOption(n.toString(),"Епизод $n"+(meta?.name?.takeIf{it.isNotBlank()}?.let{" · $it"}?:""),
            if(available?.bgAudio==true)"🇧🇬 БГ аудио · Уеб" else if(available!=null)"Уеб" else "")
    },st.episode.toString(),{st.selectEpisode(it.toInt());episodesOpen=false},{episodesOpen=false})
}

/** Описанието на уеб източника плюс какво се знае от този телевизор: работи ли, вграден плеър, субтитри от сайта. */
internal fun webLine(s: WebSources.Source, st: DetailState): String {
    val extra = app.torrtv.web.WebHealth.note(s, app.torrtv.web.WebHealth.titleKey(st.type == MediaType.TV, st.id))
    return if (extra.isBlank()) s.summary else s.summary + " · " + extra
}

/** Един торент: качество, име, размер и сайт, дали ще върви гладко и пасват ли субтитрите, сийдъри. */
@Composable
fun TorrentRow(
    t: TorrentResult, fit: app.torrtv.data.subs.Fit, storage: StreamFit.Level, smooth: StreamFit.Level, onClick: () -> Unit
) {
    val status: Pair<String, Color>? = when {
        storage == StreamFit.Level.BAD -> "няма място" to C.red
        smooth == StreamFit.Level.BAD -> "риск от буфериране" to C.red
        storage == StreamFit.Level.EDGE -> "малко място" to C.amber
        smooth == StreamFit.Level.EDGE -> "на ръба" to C.amber
        smooth == StreamFit.Level.GOOD -> "има запас" to C.green
        else -> null
    }
    // Звукът, който вграденият плеър не пуска, и записът от камера се виждат първи; обикновените белези са текст.
    val warn = t.tags.filter { it == "CAM" || it == "DTS" || it == "TrueHD" }.take(2)
    val plain = t.tags.filter { it !in warn }.take(2)
    val notes = buildList {
        status?.let { add(it) }
        warn.forEach { add(it to if (it == "CAM") C.red else C.amber) }
        if (t.pack) add("пакет" to C.amber)
        when (fit) {
            app.torrtv.data.subs.Fit.EXACT -> add("✓ субтитрите пасват" to C.green)
            app.torrtv.data.subs.Fit.SIMILAR -> add("~ подобни субтитри" to C.amber)
            else -> {}
        }
    }
    Focusable(onClick, Modifier.fillMaxWidth(), RoundedCornerShape(10.d), 1.012f) { f ->
        Row(
            Modifier.fillMaxWidth().background(if (f) C.cardHi else Color(0x0FFFFFFF)).padding(horizontal = 9.d, vertical = 7.d),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(9.d)
        ) {
            Box(
                Modifier.width(46.d).clip(RoundedCornerShape(6.d))
                    .background(if (t.quality == "4K") Color(0x33F2C14E) else if (t.quality == "1080p") Color(0x29FFFFFF) else Color(0x14FFFFFF))
                    .padding(vertical = 5.d),
                contentAlignment = Alignment.Center
            ) { Text2(t.quality, 11, if (t.quality == "4K") C.gold else C.text, FontWeight.Bold, 1) }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.d)) {
                Text2(t.title, 12, C.text, FontWeight.SemiBold, 1)
                Text2(
                    (listOf(formatSize(t.size), t.source + (if (t.via.isNotBlank()) " през " + t.via else "")) + plain).joinToString(" · "),
                    10, C.dim, FontWeight.Normal, 1
                )
                if (notes.isNotEmpty()) Text(
                    buildAnnotatedString {
                        notes.forEachIndexed { i, (s, c) ->
                            if (i > 0) append("   ")
                            withStyle(SpanStyle(color = c)) { append(s) }
                        }
                    },
                    fontSize = 10.t, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis
                )
            }
            Column(horizontalAlignment = Alignment.End) {
                Text2(if (t.seeders < 0) "?" else "${t.seeders}", 14, seedColor(t.seeders), FontWeight.ExtraBold, 1)
                Text2("сийд.", 8, C.dim, FontWeight.Normal, 1)
            }
        }
    }
}
