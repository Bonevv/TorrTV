package app.torrtv.ui

import app.torrtv.data.MediaType
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.activity.compose.BackHandler
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.torrtv.data.Genres
import app.torrtv.state.PlatformCatalog
import app.torrtv.data.Media
import app.torrtv.state.BrowseState
import app.torrtv.state.Graph
import app.torrtv.state.Paged
import app.torrtv.state.SearchState
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Мрежа с плакати и безкрайно зареждане (до тавана на Paged). Колоните се смятат от свободната широчина
 * (виж gridGeometry), така че на всеки екран редът е пълен и нищо не е отрязано.
 */
@Composable
fun PosterGrid(
    paged: Paged<Media>,
    gridState: LazyGridState,
    getFocusKey: () -> String?,
    setFocusKey: (String?) -> Unit,
    onOpen: (Media) -> Unit,
    modifier: Modifier = Modifier,
    sidePad: Dp = 36.d,
    topPad: Dp = 10.d,
    minW: Dp = 108.d,
    upFocus: FocusRequester? = null
) {
    val scope = rememberCoroutineScope()
    LaunchedEffect(paged) {
        if (!paged.started) {
            gridState.scrollToItem(0)
            setFocusKey(null)
            paged.loadNext()
        }
        snapshotFlow {
            val li = gridState.layoutInfo
            minOf(li.visibleItemsInfo.lastOrNull()?.index ?: -1,paged.items.size-1) to paged.items.size
        }.collect { (last, total) -> if (total > 0 && last >= total - 8 && paged.error==null) paged.loadNext() }
    }
    BoxWithConstraints(modifier.fillMaxSize()) {
        val (cols, w) = gridGeometry(maxWidth.value, sidePad.value, 12.d.value, minW.value)
        val pw = w.dp
        LazyVerticalGrid(
            modifier=Modifier.stayInContent(upFocus),
            columns = GridCells.Fixed(cols),
            state = gridState,
            contentPadding = PaddingValues(start = sidePad, end = sidePad, top = topPad, bottom = 40.d),
            horizontalArrangement = Arrangement.spacedBy(12.d),
            verticalArrangement = Arrangement.spacedBy(14.d)
        ) {
            items(paged.items, key = { it.key },contentType={"poster"}) { m ->
                val fr = remember { FocusRequester() }
                if (getFocusKey() == m.key) {
                    LaunchedEffect(Unit) {
                        fr.tryRequest()
                        setFocusKey(null)
                    }
                }
                Poster(m, pw, { setFocusKey(m.key); onOpen(m) }, focusRequester = fr)
            }
            if (paged.loading && paged.items.isEmpty()) item(key="initial-loading",span = { GridItemSpan(maxLineSpan) }) {
                Box(Modifier.fillMaxWidth().height(50.d), contentAlignment = Alignment.Center) { Spinner() }
            }
            if (paged.error != null) item(key="load-error",span = { GridItemSpan(maxLineSpan) }) {
                ErrorLine(paged.error ?: "", { scope.launch { paged.retry() } })
            }
            if(!paged.exhausted && paged.error==null && paged.items.isNotEmpty()) item(key="load-more",span={GridItemSpan(maxLineSpan)}){
                Box(Modifier.fillMaxWidth().padding(vertical=8.d),contentAlignment=Alignment.Center){
                    PrimaryButton(if(paged.loading)"Зареждане…" else "Зареди още",{if(!paged.loading)scope.launch{paged.loadNext()}})
                }
            }
        }
        if (paged.items.isEmpty() && paged.started && !paged.loading && paged.error == null) {
            Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                Text2(if (paged.exhausted) "Няма резултати." else "Няма съвпадения в проверените страници.", 14, C.dim, FontWeight.Medium, 2)
                if (!paged.exhausted) PrimaryButton("Провери още", { scope.launch { paged.loadNext() } })
            }
        }
    }
}

/** Филми, Сериали и Аниме: вляво панел с подредба и жанрове, вдясно мрежа с плакати. */
@Composable
fun BrowseScreen(st: BrowseState, onOpen: (Media) -> Unit) {
    LaunchedEffect(Unit) { if (!st.forceAnime) PlatformCatalog.ensure() }
    var yearOpen by remember { mutableStateOf(false) }
    var siteOpen by remember { mutableStateOf(false) }
    val sites=listOf(PickOption("web:*","Всички уеб сайтове"),PickOption("web:NINE","Filmi9"),
        PickOption("web:TWO_K","Filmi2K"),PickOption("web:ZENO","ZenoPlay"),PickOption("web:ALL","VsichkiFilmi"),
        PickOption("web:FEN","FilmiFen"),PickOption("web:ZIP","FilmiZip"))
        .filter{st.type!=MediaType.TV || it.key!="web:TWO_K"}
    val webCatalogue=st.provider?.startsWith("web:")==true
    if(siteOpen)PickDialog("Уеб сайтове",sites,st.provider?:"web:*",{st.pickProvider(it);siteOpen=false},{siteOpen=false})
    val bgStatus by Graph.bgWeb.status.collectAsState()
    if (yearOpen) PickDialog("Година на издаване", listOf(PickOption("all", "Всички години")) +
        (java.util.Calendar.getInstance().get(java.util.Calendar.YEAR) + 1 downTo 1900).map { PickOption(it.toString(), it.toString()) },
        st.year?.toString() ?: "all", { st.chooseYear(it.toIntOrNull()); yearOpen = false }, { yearOpen = false })
    val sorts = listOf("Популярни", "Най-нови", "Най-високо оценени")
    // Пролуката е малка, защото мрежата има свой отстъп (12): блясъкът на фокусирания плакат не се отрязва.
    Row(Modifier.fillMaxSize().padding(start = 36.d, end = 36.d, bottom = 14.d), horizontalArrangement = Arrangement.spacedBy(6.d)) {
        SidePanel {
            item(key = "year") { SideTab("Година ▾", st.year?.toString() ?: "Всички", st.year != null) { yearOpen = true } }
            item(key = "bg") { SideTab((if (st.bgOnly) "☑ " else "☐ ") + "БГ аудио", "", st.bgOnly) { st.chooseBgOnly(!st.bgOnly) } }
            if (st.year != null || st.bgOnly) item(key = "clear") { SideTab("Изчисти филтрите", "", false) { st.clearFilters() } }
            if (st.bgOnly) item(key = "bg-status") { Text2(bgStatus.ifBlank { "Само потвърдени БГ версии" }, 10, C.dim, FontWeight.Normal, 3, Modifier.padding(horizontal = 12.d)) }
            if(webCatalogue && !st.bgOnly)item(key="web-status"){Text2(bgStatus.ifBlank{"Заглавия от избрания уеб каталог"},10,C.dim,FontWeight.Normal,3,Modifier.padding(horizontal=12.d))}
            if(st.bgOnly && st.paged.started && !st.paged.loading && st.paged.items.isEmpty()) item(key="show-without-bg") {
                SideTab("Покажи и без БГ аудио","",false){st.chooseBgOnly(false)}
            }
            panelDivider("filters")
            if (st.forceAnime) {
                item(key = "tm") { SideTab("Филми", "", st.type == MediaType.MOVIE) { st.changeType(MediaType.MOVIE) } }
                item(key = "ts") { SideTab("Сериали", "", st.type == MediaType.TV) { st.changeType(MediaType.TV) } }
                panelDivider("tdiv")
            }
            items(sorts.size, key = { "s$it" }) { i -> SideTab(sorts[i], "", st.sort == i) { st.apply(st.genre, i) } }
            if (!st.forceAnime) {
                panelDivider("pdiv")
                item(key = "pall") { SideTab("Всички платформи", "", st.provider == null) { st.pickProvider(null) } }
                item(key="web-sites"){SideTab("Уеб сайтове ▾",sites.firstOrNull{it.key==st.provider}?.label?:"Избери сайт",webCatalogue){siteOpen=true}}
                items(PlatformCatalog.list, key = { "p" + it.id }) { pl -> SideTab(pl.name, "", st.provider == pl.id) { st.pickProvider(pl.id) } }
                if (st.provider != null && !webCatalogue) item(key = "jw") { Text2("Данни: JustWatch", 10, C.dim, FontWeight.Normal, 1, Modifier.padding(start = 14.d, top = 2.d)) }
            }
            panelDivider("gdiv")
            item(key = "all") { SideTab("Всички жанрове", "", st.genre == null) { st.apply(null, st.sort) } }
            val genres = if (st.forceAnime) Genres.forAnime(st.type) else Genres.forType(st.type)
            items(genres, key = { "g" + it.id }) { g -> SideTab(g.name, "", st.genre == g.id) { st.apply(g.id, st.sort) } }
        }
        PosterGrid(
            st.paged, st.gridState, { st.focusKey }, { st.focusKey = it }, onOpen,
            Modifier.weight(1f), sidePad = 12.d, topPad = 0.d, minW = 100.d
        )
    }
}

@Composable
fun SearchScreen(st: SearchState, onOpen: (Media) -> Unit) {
    val kb = LocalSoftwareKeyboardController.current
    val inputFocus = remember { FocusRequester() }
    // Нагоре от първия ред резултати води към филтрите, а оттам към полето (преди фокусът оставаше заключен в мрежата
    // и до полето се стигаше само през страничния панел). Назад от резултатите връща в полето.
    val boxFocus = remember { FocusRequester() }
    val chipsFocus = remember { FocusRequester() }
    var gridFocused by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    BackHandler(enabled = gridFocused) {
        scope.launch {
            st.gridState.scrollToItem(0)
            boxFocus.tryRequest()
        }
    }
    var yearOpen by remember { mutableStateOf(false) }
    val bgStatus by Graph.bgWeb.status.collectAsState()
    // Страницата за телефона работи и докато е отворено търсенето: оттам може да се напише думата.
    DisposableEffect(Unit) {
        Graph.config.start()
        onDispose { Graph.config.stop() }
    }
    Column(Modifier.fillMaxSize()) {
        Focusable({ inputFocus.requestFocus(); kb?.show() }, Modifier.padding(horizontal = 36.d, vertical = 8.d).fillMaxWidth(), RoundedCornerShape(14.d), 1.01f, focusRequester = boxFocus) { f ->
            Row(
                Modifier.fillMaxWidth().background(if (f) C.cardHi else C.card).padding(horizontal = 16.d, vertical = 12.d),
                verticalAlignment = Alignment.CenterVertically
            ) {
                GlyphIcon(Glyph.SEARCH, C.dim, Modifier.size(20.d))
                Spacer(Modifier.padding(horizontal = 6.d))
                BasicTextField(
                    value = st.query,
                    onValueChange = { st.onQuery(it) },
                    singleLine = true,
                    textStyle = TextStyle(color = C.text, fontSize = 18.t),
                    cursorBrush = SolidColor(C.accent2),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { kb?.hide(); st.commit() }),
                    modifier = Modifier.fillMaxWidth().focusRequesterCompat(inputFocus),
                    decorationBox = { inner ->
                        if (st.query.isEmpty()) Text2("Заглавие или име на актьор (OK отваря клавиатурата)", 16, C.dim, FontWeight.Normal, 1)
                        inner()
                    }
                )
            }
        }
        // Обикновен ред (не Lazy): първият филтър е винаги на екрана, за да може "нагоре" от резултатите да стигне до него.
        Row(
            Modifier.padding(horizontal = 36.d, vertical = 4.d).horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.d)
        ) {
            Chip("Филми / сериали", !st.actorMode, { st.chooseActorMode(false) }, focusRequester = chipsFocus)
            Chip("Актьор", st.actorMode, { st.chooseActorMode(true) })
            Chip("Година: ${st.year ?: "Всички"} ▾", st.year != null, { yearOpen = true })
            Chip((if (st.bgOnly) "☑ " else "☐ ") + "Само с БГ аудио", st.bgOnly, { st.chooseBgOnly(!st.bgOnly) })
            if (st.bgOnly) Chip("Обнови БГ наличностите", false, { st.refreshBg() })
            if (st.year != null || st.bgOnly) Chip("Изчисти филтрите", false, { st.clearFilters() })
        }
        if (yearOpen) PickDialog("Година на издаване", listOf(PickOption("all", "Всички години")) +
            (java.util.Calendar.getInstance().get(java.util.Calendar.YEAR) + 1 downTo 1900).map { PickOption(it.toString(), it.toString()) },
            st.year?.toString() ?: "all", { st.chooseYear(it.toIntOrNull()); yearOpen = false }, { yearOpen = false })
        if (st.bgOnly) Text2(bgStatus.ifBlank { "Търсят се потвърдени БГ версии. Проверката може да е частична." },
            11, C.dim, FontWeight.Normal, 2, Modifier.padding(horizontal = 36.d, vertical = 3.d))
        if (st.actor != null) Text2("В ролите: ${st.actor?.name}", 14, C.accent2, FontWeight.Bold, 1, Modifier.padding(horizontal = 36.d))
        if (st.actorMode && st.actor == null && st.actors.isNotEmpty()) LazyRow(
            Modifier.padding(horizontal = 36.d, vertical = 8.d), horizontalArrangement = Arrangement.spacedBy(10.d)) {
            items(st.actors.toList(), key = { it.id }) { person ->
                Focusable({ st.pickActor(person) }) {
                    Column(Modifier.size(width = 100.d, height = 112.d).background(if (it) C.cardHi else C.card).padding(6.d)) {
                        Img(app.torrtv.data.Tmdb.img(person.photo, "w185"), Modifier.fillMaxWidth().height(72.d))
                        Text2(person.name, 11, C.text, FontWeight.Medium, 2)
                    }
                }
            }
        }
        val p = st.paged
        if (p == null) {
            Column(Modifier.fillMaxSize().padding(horizontal = 36.d, vertical = 14.d)) {
                if (st.recent.isNotEmpty()) {
                    Text2("Последни търсения", 13, C.dim, FontWeight.Bold, 1)
                    Spacer(Modifier.height(6.d))
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.d)) {
                        items(st.recent.toList(), key = { it }) { s -> Chip(s, false, { st.pick(s) }) }
                        item(key = "\u0001clear") { Chip("Изчисти", false, { st.clearRecent() }, compact = true) }
                    }
                    Spacer(Modifier.height(20.d))
                }
                PhoneSearchHint()
                Spacer(Modifier.height(20.d))
                when {
                    st.actorLoading -> Spinner()
                    st.actorError != null -> Text2(st.actorError.orEmpty(), 13, C.red, FontWeight.Medium, 3)
                    st.actorMode && st.query.trim().length >= 2 -> if (st.actors.isEmpty()) Text2("Няма намерени актьори.", 13, C.dim, FontWeight.Medium, 1)
                    else -> Text2("Въведи поне 2 букви или избери година.", 13, C.dim, FontWeight.Medium, 1)
                }
            }
        } else {
            PosterGrid(
                p, st.gridState, { st.focusKey }, { st.focusKey = it }, { st.commit(); onOpen(it) },
                modifier = Modifier.onFocusChanged { gridFocused = it.hasFocus },
                upFocus = chipsFocus
            )
        }
    }
}

/** Как да се търси от телефона: адресът на страницата и ПИН-ът. */
@Composable
private fun PhoneSearchHint() {
    val tick by produceState(0) {
        while (true) {
            delay(1500)
            value += 1
        }
    }
    val addrs = remember(tick / 4) { Graph.config.addresses() }
    val port = Graph.config.port
    Text2("Или пиши от телефона", 13, C.dim, FontWeight.Bold, 1)
    Spacer(Modifier.height(4.d))
    if (addrs.isEmpty()) {
        Text2("Телевизорът не е свързан към мрежа.", 12, C.dim, FontWeight.Normal, 1)
    } else if (port != 0) {
        Text2("Отвори на телефона (в същата Wi-Fi мрежа): http://${addrs.first()}:$port", 15, C.accent2, FontWeight.Bold, 2)
        Text2("ПИН: ${Graph.config.pin}", 15, C.gold, FontWeight.Bold, 1)
    }
}

private fun Modifier.focusRequesterCompat(fr: FocusRequester): Modifier =
    this.then(Modifier.focusRequester(fr))
