package app.torrtv.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.LocalTextStyle
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.foundation.focusGroup
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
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

/** Горната част на Начало: с бутоните и без тях (когато фокусът е в редовете). Всичко в нея се събира и в двата. */
private const val HERO_TOP = 288
private const val HERO_ROWS = 236
/** Редът с фокуса застава толкова под горната част. */
private const val ROW_TOP = 20
/** Редът, който се качва нагоре, изчезва плавно, докато измине толкова - не се реже на права линия. */
private const val ROW_FADE = 36
/** Празно между редовете, малко повече от [ROW_TOP]: редът отгоре излиза целият, не остава и ивица от него. */
private const val ROW_GAP = ROW_TOP + 4

/**
 * Надписите на банера горе вляво: вид, заглавие с главни тесни букви, кратка информация, описание и бутоните
 * „Гледай“ и „Любими“. Показва заглавието, на което е фокусът отдолу. Всяко нещо е на едно и също място, колкото и
 * дълго да е заглавието (дългото е с по-малки букви), така че нищо не слиза върху редовете. Докато фокусът е в
 * редовете ([buttons] = false), бутоните изчезват, но остават на мястото си - нагоре от първия ред фокусът пак идва
 * на „Гледай“ и те се появяват.
 */
@Composable
private fun HeroInfo(
    home: HomeState, shown: State<Media?>, modifier: Modifier,
    onWatch: (Media) -> Unit, watchFocus: FocusRequester, buttons: Boolean
) {
    val cur = shown.value
    // Изчезват бързо, преди редовете да се качат; появяват се, след като редовете са слезли.
    val buttonsAlpha by animateFloatAsState(
        if (buttons) 1f else 0f,
        if (Look.lite) tween(0) else if (buttons) tween(160, delayMillis = 90) else tween(110),
        label = "heroButtons"
    )
    Box(modifier.fillMaxWidth()) {
        if (cur == null) return@Box
        val (kicker, isPick) = kickerOf(home, cur)
        Column(
            // Не се свива, когато горната част е по-ниска: бутоните не мърдат и не се смачкват.
            Modifier.align(Alignment.TopStart).wrapContentHeight(Alignment.Top, unbounded = true)
                .padding(start = 36.d, top = NavHeight + 6.d).fillMaxWidth(0.5f),
            verticalArrangement = Arrangement.spacedBy(6.d)
        ) {
            if (kicker.isNotBlank()) {
                Text(kicker, color = C.accent2, fontSize = 10.t, fontWeight = FontWeight.Bold, letterSpacing = 2.t, lineHeight = 14.t, maxLines = 1)
            }
            HeroTitle(cur.title)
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
            Row(horizontalArrangement = Arrangement.spacedBy(9.d), modifier = Modifier.padding(top = 3.d).graphicsLayer { alpha = buttonsAlpha }) {
                PrimaryButton("▶  Гледай", { onWatch(cur) }, focusRequester = watchFocus)
                val fav = app.torrtv.state.Library.isFavorite(cur.key)
                PrimaryButton(if (fav) "♥  В любими" else "+  Любими", { app.torrtv.state.Library.toggleFavorite(cur) }, primary = false)
            }
        }
    }
}

/** Заглавието: на един ред с едри букви, а ако не се събира - на два реда с по-дребни. */
@Composable
private fun HeroTitle(title: String) {
    val text = title.uppercase()
    val base = LocalTextStyle.current.merge(TextStyle(color = C.text, fontFamily = TitleFont))
    val big = base.merge(TextStyle(fontSize = 36.t, lineHeight = 37.t))
    val small = base.merge(TextStyle(fontSize = 28.t, lineHeight = 30.t))
    val measurer = rememberTextMeasurer(cacheSize = 8)
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val width = constraints.maxWidth
        val oneLine = remember(text, width, big) {
            !measurer.measure(text, big, maxLines = 1, constraints = Constraints(maxWidth = width)).hasVisualOverflow
        }
        if (oneLine) Text(text, style = big, maxLines = 1)
        else Text(text, style = small, maxLines = 2, overflow = TextOverflow.Ellipsis)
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

/** Знаците под заглавието: каквото се знае без да се пита мрежата (че е сериал, вече пише над заглавието). */
private fun heroTags(m: Media): List<String> = buildList {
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

/** Списъкът с редовете не се мести сам при фокус: мести го [HomeScreen] (виж snap), за да застава редът на едно място. */
@OptIn(ExperimentalFoundationApi::class)
private val NoAutoScroll = object : BringIntoViewSpec {
    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float = 0f
}

/**
 * Един ред в Начало. Плакатите в него се местят встрани както обикновено ([spec]); щом фокусът влезе в реда - [snap].
 * Когато редът се качва над мястото си (към надписите горе), плавно изчезва, вместо да се реже на права линия.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun RowSlot(index: Int, list: LazyListState, spec: BringIntoViewSpec, snap: (Int) -> Unit, content: @Composable () -> Unit) {
    val fade = ROW_FADE.d
    val lite = Look.lite
    CompositionLocalProvider(LocalBringIntoViewSpec provides spec) {
        Box(
            Modifier.fillMaxWidth()
                .onFocusChanged { if (it.hasFocus) snap(index) }
                .then(if (lite) Modifier else Modifier.graphicsLayer {
                    // Чете се само при рисуване: при плъзгане не се преначертава нищо друго.
                    val offset = list.layoutInfo.visibleItemsInfo.firstOrNull { it.index == index }?.offset
                    alpha = if (offset == null || offset >= 0) 1f else (1f + offset / fade.toPx()).coerceIn(0f, 1f)
                })
        ) { content() }
    }
}

/** Отбелязва, че заглавието е отворено с „Гледай“ горе: при връщане фокусът пак е там. */
private const val HERO_KEY = "hero"

/**
 * Началото. Горе са надписите за заглавието, на което е фокусът, а отдолу - редовете с плакати. Редът, на който е
 * фокусът, винаги застава на едно и също място под надписите, а редът над него излиза целият. Докато фокусът е в
 * редовете, бутоните „Гледай“ и „Любими“ ги няма и редовете са по-нагоре. Назад от редовете качва най-горе.
 */
@OptIn(ExperimentalFoundationApi::class, ExperimentalComposeUiApi::class)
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
    val scope = rememberCoroutineScope()
    // Фокусът е в редовете. При връщане от заглавие, отворено от плакат, фокусът пак отива на плаката - затова
    // горната част е без бутоните още от първия кадър (иначе всичко би подскочило).
    var rowsFocused by remember { mutableStateOf(false) }
    var returning by remember { mutableStateOf(home.focusKey != null && home.focusKey != HERO_KEY) }
    val inRows = rowsFocused || returning
    // Първото влизане: фокусът е на „Гледай“ в банера (при връщане от заглавие - на плаката, от който е отворено).
    val hasHero by remember { derivedStateOf { shown.value != null } }
    LaunchedEffect(hasHero) {
        if (!hasHero) return@LaunchedEffect
        if (home.focusKey == HERO_KEY) {
            home.focusKey = null
            watchFocus.tryRequest()
        } else if (home.focusKey == null && !home.heroFocused) {
            home.heroFocused = true
            watchFocus.tryRequest()
        }
    }
    // Плакатът вече го няма (например догледан филм от „Продължи гледане“): фокусът отива горе на „Гледай“.
    LaunchedEffect(Unit) {
        if (!returning) return@LaunchedEffect
        delay(1500)
        if (returning && !rowsFocused) {
            returning = false
            home.focusKey = null
            home.listState.scrollToItem(0)
            watchFocus.tryRequest()
        }
    }
    // Назад от редовете: най-горе, на „Гледай“, и всички редове пак от първия плакат. Горе Назад пита за изход, както досега.
    BackHandler(enabled = rowsFocused) {
        scope.launch {
            watchFocus.tryRequest()
            home.listState.scrollToItem(0)
            for (st in home.rowStates()) {
                if (st.firstVisibleItemIndex > 0 || st.firstVisibleItemScrollOffset > 0) runCatching { st.scrollToItem(0) }
            }
        }
    }
    // Редът, в който влезе фокусът, застава горе на мястото си (редът отгоре излиза целият).
    val snap: (Int) -> Unit = remember(home) {
        { index ->
            scope.launch {
                val st = home.listState
                val item = st.layoutInfo.visibleItemsInfo.firstOrNull { it.index == index }
                when {
                    item == null -> if (Look.lite) st.scrollToItem(index) else st.animateScrollToItem(index)
                    item.offset == 0 -> Unit
                    Look.lite -> st.scrollBy(item.offset.toFloat())
                    else -> st.animateScrollBy(item.offset.toFloat(), tween(260, easing = FastOutSlowInEasing))
                }
            }
            Unit
        }
    }
    val heroHeight by animateDpAsState(
        (if (inRows) HERO_ROWS else HERO_TOP).d, tween(if (Look.lite) 0 else 240, easing = FastOutSlowInEasing), label = "hero"
    )
    // Плакатите в един ред се местят встрани както досега (на телевизора - с фокуса малко вляво от средата).
    val rowSpec = LocalBringIntoViewSpec.current
    Box(Modifier.fillMaxSize()) {
    HomeBackdrop(backdrop)
    Column(Modifier.fillMaxSize()) {
        HeroInfo(home, shown, Modifier.height(heroHeight), { m -> home.focusKey = HERO_KEY; onOpen(m) }, watchFocus, buttons = !inRows)
        CompositionLocalProvider(LocalBringIntoViewSpec provides NoAutoScroll) {
            LazyColumn(
                Modifier.fillMaxWidth().weight(1f)
                    .onFocusChanged {
                        rowsFocused = it.hasFocus
                        if (it.hasFocus) returning = false
                    }
                    // Нагоре от първия ред - винаги на „Гледай“ (не на „Любими“, колкото и вдясно да е плакатът).
                    .focusProperties { exit = { dir -> if (dir == FocusDirection.Up) watchFocus else FocusRequester.Default } }
                    .focusGroup(),
                state = home.listState,
                // Отдолу има място, за да застане горе и последният ред.
                contentPadding = PaddingValues(top = ROW_TOP.d, bottom = 120.d),
                verticalArrangement = Arrangement.spacedBy(ROW_GAP.d)
            ) {
                var n = 0
                if (app.torrtv.state.Library.progress.isNotEmpty()) {
                    val i = n++
                    item(key = "continue") {
                        RowSlot(i, home.listState, rowSpec, snap) {
                            ContinueRow(onResume, { home.heroTarget = it }, home.continueListState, { home.focusKey }, { home.focusKey = it })
                        }
                    }
                }
                val picksAt = n
                n += home.picks.size
                itemsIndexed(home.picks, key = { _, r -> "pick-" + r.type.path }) { j, row ->
                    RowSlot(picksAt + j, home.listState, rowSpec, snap) { PicksRow(home, row, onOpen) }
                }
                if (app.torrtv.state.Library.favorites.isNotEmpty()) {
                    val i = n++
                    item(key = "favs") {
                        RowSlot(i, home.listState, rowSpec, snap) {
                            MediaRow("Любими", app.torrtv.state.Library.favorites.take(20), onOpen, { home.heroTarget = it }, home.favoriteListState, { home.focusKey }, { home.focusKey = it })
                        }
                    }
                }
                val rowsAt = n
                itemsIndexed(home.rows, key = { _, r -> r.id }) { j, row ->
                    RowSlot(rowsAt + j, home.listState, rowSpec, snap) { HomeRow(home, row, onOpen) }
                }
            }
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
