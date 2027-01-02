package app.torrtv.ui

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import coil.compose.AsyncImage
import coil.imageLoader
import coil.request.ImageRequest
import kotlinx.coroutines.async
import coil.request.SuccessResult
import kotlinx.coroutines.withTimeoutOrNull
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import app.torrtv.data.Media
import app.torrtv.data.MediaType
import app.torrtv.data.Tmdb
import app.torrtv.state.Graph
import app.torrtv.state.HomeState
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale

/** Картината на заглавието от банера (кадър, ако има, иначе плакат). */
private fun heroImage(m: Media?): String? = m?.let { Look.img(it.backdropPath ?: it.posterPath, "w780") }

/**
 * Фонът на Начало: картината на избраното заглавие е на целия екран, отдясно, и преминава в черно наляво и надолу -
 * надписите и редовете с плакати са върху нея. Новата картина е вече изтеглена (виж [HeroFollow]) и плавно се появява
 * върху старата - без празно място и без мигане. Преначертава се само този фон, не и редовете.
 */
@Composable
private fun HomeBackdrop(backdrop: State<String?>) {
    val url = backdrop.value
    Box(Modifier.fillMaxSize()) {
        Crossfade(
            targetState = url, animationSpec = tween(if (Look.lite) 0 else 450), label = "backdrop",
            modifier = Modifier.align(Alignment.TopEnd).fillMaxWidth(0.8f).fillMaxHeight(0.86f)
        ) { u -> if (u != null) BackdropImage(u) }
        // Отляво и отдолу картината преминава в черно - текстът и редовете се четат и върху светъл кадър.
        Box(Modifier.fillMaxSize().background(
            Brush.horizontalGradient(0f to C.bg, 0.22f to Color(0xF008090D), 0.5f to Color(0x8008090D), 0.78f to Color(0x1408090D))
        ))
        Box(Modifier.fillMaxSize().background(
            Brush.verticalGradient(0f to Color(0x6608090D), 0.16f to Color(0x0008090D), 0.5f to Color(0x4008090D), 0.74f to Color(0xE608090D), 1f to C.bg)
        ))
    }
}

@Composable
private fun BackdropImage(url: String) {
    val ctx = LocalContext.current
    // Без преливане от Coil: смяната я прави Crossfade, а картината идва от паметта.
    val req = remember(url) { ImageRequest.Builder(ctx).data(url).allowRgb565(true).crossfade(false).build() }
    AsyncImage(model = req, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
}

/**
 * Надписите на банера горе вляво: вид, заглавие с главни тесни букви, кратка информация, описание и бутоните
 * „Гледай“ и „Любими“. Показва заглавието, на което е фокусът отдолу.
 */
@Composable
private fun HeroInfo(
    home: HomeState, shown: State<Media?>, modifier: Modifier,
    onWatch: (Media) -> Unit, watchFocus: FocusRequester
) {
    val cur = shown.value
    Box(modifier.fillMaxWidth()) {
        if (cur == null) return@Box
        val (kicker, isPick) = kickerOf(home, cur)
        Column(
            Modifier.align(Alignment.TopStart).padding(start = 36.d, top = NavHeight + 6.d).fillMaxWidth(0.5f),
            verticalArrangement = Arrangement.spacedBy(7.d)
        ) {
            if (kicker.isNotBlank()) {
                Text(kicker, color = C.accent2, fontSize = 10.t, fontWeight = FontWeight.Bold, letterSpacing = 2.t, maxLines = 1)
            }
            Text(
                cur.title.uppercase(), color = C.text, fontSize = 36.t, fontFamily = TitleFont, lineHeight = 37.t,
                maxLines = 2, overflow = TextOverflow.Ellipsis
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                val parts = ArrayList<Pair<String, Color>>()
                if (cur.year.isNotBlank()) parts.add(cur.year to C.soft)
                if (isPick) parts.add((if (cur.type == MediaType.TV) "Сериал" else "Филм") to C.soft)
                val g = genreLine(cur, 2)
                if (g.isNotBlank()) parts.add(g to C.soft)
                if (cur.rating > 0) parts.add("★ " + String.format(Locale.US, "%.1f", cur.rating) to C.gold)
                parts.forEachIndexed { i, (t, c) ->
                    if (i > 0) Text2("  ·  ", 12, C.dim, FontWeight.Medium, 1)
                    Text2(t, 12, c, if (c == C.gold) FontWeight.Bold else FontWeight.Medium, 1)
                }
            }
            Tags(heroTags(cur))
            Text2(cur.overview.ifBlank { "Няма описание." }, 12, Color(0xFFC3C7D0), FontWeight.Normal, 2)
            Row(horizontalArrangement = Arrangement.spacedBy(9.d), modifier = Modifier.padding(top = 3.d)) {
                PrimaryButton("▶  Гледай", { onWatch(cur) }, focusRequester = watchFocus)
                val fav = app.torrtv.state.Library.isFavorite(cur.key)
                PrimaryButton(if (fav) "♥  В любими" else "+  Любими", { app.torrtv.state.Library.toggleFavorite(cur) }, primary = false)
            }
        }
    }
}

/**
 * Следи на кое заглавие е фокусът и го подава на банера, щом фокусът се задържи. Картината се сменя чак когато е
 * изтеглена (дотогава стои старата), а надписите - заедно с нея или най-късно след 0,7 с. При бързо прескачане
 * по плакатите нищо не се тегли.
 */
@Composable
private fun HeroFollow(home: HomeState, shown: MutableState<Media?>, backdrop: MutableState<String?>) {
    val target = home.heroTarget
    val ctx = LocalContext.current
    LaunchedEffect(target) {
        if (target == null) return@LaunchedEffect
        val url = heroImage(target)
        if (shown.value == null) {
            shown.value = target
            backdrop.value = url
            return@LaunchedEffect
        }
        delay(180)
        if (url == null) {
            shown.value = target
            backdrop.value = null
            return@LaunchedEffect
        }
        val load = async { ctx.imageLoader.execute(ImageRequest.Builder(ctx).data(url).allowRgb565(true).build()) }
        val early = withTimeoutOrNull(700) { load.await() }
        shown.value = target
        val result = early ?: load.await()
        backdrop.value = if (result is SuccessResult) url else null
    }
}

/** Знаците под заглавието: каквото се знае без да се пита мрежата. */
private fun heroTags(m: Media): List<String> = buildList {
    if (m.type == MediaType.TV) add("СЕРИАЛ")
    if (Graph.prefs.webEnabled && Graph.bgWeb.has(m)) add("БГ аудио")
    app.torrtv.data.AnimeInfo.airing[m.key]?.let { add(app.torrtv.data.AnimeInfo.airingLabel(it)) }
}

/** Рамкирани знаци (4K, БГ аудио...): златните са за качеството. */
@Composable
fun Tags(tags: List<String>) {
    if (tags.isEmpty()) return
    Row(horizontalArrangement = Arrangement.spacedBy(6.d)) {
        tags.forEach { t ->
            val gold = t == "4K" || t.startsWith("4K ")
            Box(
                Modifier.border(1.d, if (gold) C.gold else Color(0x59FFFFFF), RoundedCornerShape(5.d))
                    .padding(horizontal = 8.d, vertical = 3.d)
            ) { Text2(t, 10, if (gold) C.gold else C.text, FontWeight.Bold, 1) }
        }
    }
}

@Composable
fun Text2(text: String, size: Int, color: Color, weight: FontWeight, lines: Int, modifier: Modifier = Modifier) {
    androidx.compose.material3.Text(
        text, color = color, fontSize = size.t, fontWeight = weight, maxLines = lines,
        overflow = TextOverflow.Ellipsis, modifier = modifier, lineHeight = (size * 13 / 10).t
    )
}

/** Надпис над банера: за избор на седмицата - класирането, иначе видът на заглавието. Вторият резултат: дали е избор. */
private fun kickerOf(home: HomeState, m: Media?): Pair<String, Boolean> {
    if (m == null) return "" to false
    for (r in home.picks) {
        val i = r.items.indexOfFirst { it.key == m.key }
        if (i >= 0) return "ИЗБОР НА СЕДМИЦАТА · №${i + 1}" to true
    }
    return (if (m.type == MediaType.TV) "СЕРИАЛ" else "ФИЛМ") to false
}

@Composable
fun HomeScreen(
    home: HomeState, onOpen: (Media) -> Unit, onResume: (app.torrtv.state.Library.Progress) -> Unit,
    entry: FocusRequester? = null
) {
    // Кое заглавие показва банерът. Четат го само банерът и фонът - редовете с плакати не се преначертават при смяна.
    val shown = remember { mutableStateOf(home.heroTarget) }
    val backdrop = remember { mutableStateOf(heroImage(home.heroTarget)) }
    HeroFollow(home, shown, backdrop)
    // Докато се гледа един ред, тези под него се зареждат отнапред (виж HomeState.warm).
    LaunchedEffect(Unit) {
        snapshotFlow {
            home.listState.layoutInfo.visibleItemsInfo.maxOfOrNull { v -> home.rows.indexOfFirst { it.id == v.key } } ?: -1
        }.collect { home.warm(it) }
    }
    // „Гледай“ в банера; същият се ползва и от менюто горе (надолу от менюто идва тук).
    val watchFocus = entry ?: remember { FocusRequester() }
    // Първото влизане: фокусът е на „Гледай“ в банера (при връщане от заглавие - на плаката, от който е отворено).
    val hasHero by remember { derivedStateOf { shown.value != null } }
    LaunchedEffect(hasHero) { if (hasHero && home.focusKey == null && !home.heroFocused) { home.heroFocused = true; watchFocus.tryRequest() } }
    Box(Modifier.fillMaxSize()) {
    HomeBackdrop(backdrop)
    Column(Modifier.fillMaxSize()) {
        HeroInfo(home, shown, Modifier.height(292.d), onOpen, watchFocus)
        LazyColumn(Modifier.fillMaxWidth().weight(1f), state = home.listState) {
            if (app.torrtv.state.Library.progress.isNotEmpty()) {
                item(key = "continue") { ContinueRow(onResume, { home.heroTarget = it },home.continueListState,{home.focusKey},{home.focusKey=it}) }
            }
            items(home.picks, key = { "pick-" + it.type.path }) { row ->
                PicksRow(home, row, onOpen)
            }
            if (app.torrtv.state.Library.favorites.isNotEmpty()) {
                item(key = "favs") {
                    MediaRow("Любими", app.torrtv.state.Library.favorites.take(20), onOpen, { home.heroTarget = it },home.favoriteListState,{home.focusKey},{home.focusKey=it})
                }
            }
            items(home.rows, key = { it.id }) { row ->
                HomeRow(home, row, onOpen)
            }
            item { Spacer(Modifier.height(30.d)) }
        }
    }
    }
}

@Composable
private fun HomeRow(home: HomeState, row: HomeState.Row, onOpen: (Media) -> Unit) {
    val data = row.data
    val scope = rememberCoroutineScope()
    LaunchedEffect(row) {
        if (data.items.isEmpty() && !data.loading && data.error == null) data.loadNext()
        snapshotFlow {
            val li = row.listState.layoutInfo
            minOf(li.visibleItemsInfo.lastOrNull()?.index ?: -1,data.items.size-1) to data.items.size
        }.collect { (last, total) ->
            if (total > 0 && last >= total - 4 && data.error==null) data.loadNext()
        }
    }
    LaunchedEffect(data.items.size) {
        if (home.heroTarget == null && data.items.isNotEmpty() && row.id == "trend") home.heroTarget = data.items[0]
    }
    Column(Modifier.fillMaxWidth()) {
        SectionTitle(row.title)
        if (data.items.isEmpty()) {
            if (data.error != null) {
                ErrorLine(data.error ?: "", { scope.launch { data.retry() } })
            } else if (data.exhausted) {
                Text2("Няма заглавия.", 12, C.dim, FontWeight.Normal, 1, Modifier.padding(horizontal = 36.d, vertical = 12.d))
            } else {
                Box(Modifier.fillMaxWidth().height(168.d), contentAlignment = Alignment.CenterStart) {
                    Box(Modifier.padding(start = 36.d)) { Spinner() }
                }
            }
        } else {
            LazyRow(
                state = row.listState,
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 36.d, vertical = 8.d),
                horizontalArrangement = Arrangement.spacedBy(12.d)
            ) {
                items(data.items, key = { it.key },contentType={"poster"}) { m ->
                    val fr = remember { FocusRequester() }
                    val fk = "${row.id}|${m.key}"
                    if (home.focusKey == fk) {
                        LaunchedEffect(Unit) {
                            fr.tryRequest()
                            home.focusKey = null
                        }
                    }
                    Poster(
                        m, 112.d,
                        onClick = {
                            home.focusKey = fk
                            onOpen(m)
                        },
                        onFocus = { home.heroTarget = m },
                        focusRequester = fr
                    )
                }
                if (data.loading) item(key="loading") { Box(Modifier.width(60.d).height(168.d), contentAlignment = Alignment.Center) { Spinner(22.d) } }
                if(data.error!=null)item(key="retry"){
                    Box(Modifier.width(150.d).height(168.d),contentAlignment=Alignment.Center){
                        PrimaryButton("Опитай пак",{scope.launch{data.retry()}},primary=false)
                    }
                }
            }
        }
    }
}
