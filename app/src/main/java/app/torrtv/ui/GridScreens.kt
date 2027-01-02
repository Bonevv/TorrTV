package app.torrtv.ui

import app.torrtv.data.MediaType
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import kotlinx.coroutines.flow.first
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.activity.compose.BackHandler
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.torrtv.data.Genres
import app.torrtv.state.PlatformCatalog
import app.torrtv.data.Media
import app.torrtv.data.TimeBudget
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
        // Зарежда още близо до края - и докато екранът се напълни: ако зареждане не донесе нищо ново (при „БГ аудио“
        // проверените заглавия често отпадат), опитва пак. След 3 празни поред спира - тогава остава „Зареди още“.
        var empty = 0
        var seen = -1
        snapshotFlow {
            val li = gridState.layoutInfo
            minOf(li.visibleItemsInfo.lastOrNull()?.index ?: -1,paged.items.size-1) to paged.items.size
        }.collect { (last, total) ->
            if (total != seen) { seen = total; empty = 0 }
            if (total > 0 && last < total - 8) return@collect
            while (paged.error == null && !paged.exhausted && empty < 3) {
                val before = paged.items.size
                if (paged.loading) snapshotFlow { paged.loading }.first { !it } else paged.loadNext()
                if (paged.items.size > before) break
                empty++
            }
        }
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

/**
 * Филми, Сериали и Аниме: горе жанровете (червен е избраният), под тях филтрите и подредбата, отдолу плакатите.
 * Нагоре от първия ред плакати се стига до филтрите, а оттам до жанровете и менюто.
 */
@Composable
fun BrowseScreen(st: BrowseState, onOpen: (Media) -> Unit) {
    LaunchedEffect(Unit) { if (!st.forceAnime) PlatformCatalog.ensure() }
    var yearOpen by remember { mutableStateOf(false) }
    var siteOpen by remember { mutableStateOf(false) }
    var timeOpen by remember { mutableStateOf(false) }
    var platformOpen by remember { mutableStateOf(false) }
    val filtersFocus = remember { FocusRequester() }
    val genreFocus = remember { FocusRequester() }
    val genreRow = remember { LazyListState() }
    var gridFocused by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    // Назад от плакатите: най-горе, на жанровете. Второ Назад - в Начало.
    BackHandler(enabled = gridFocused) {
        scope.launch {
            st.gridState.scrollToItem(0)
            genreRow.scrollToItem(0)
            genreFocus.tryRequest()
        }
    }
    if (timeOpen) PickDialog("Колко време имаш?", listOf(PickOption("any", "Без значение")) +
        TimeBudget.forType(st.type).map { PickOption(it.key, it.label) },
        st.time ?: "any", { st.chooseTime(it.takeUnless { k -> k == "any" }); timeOpen = false }, { timeOpen = false })
    val sites=listOf(PickOption("web:*","Всички уеб сайтове"),PickOption("web:NINE","Filmi9"),
        PickOption("web:TWO_K","Filmi2K"),PickOption("web:ZENO","ZenoPlay"),PickOption("web:ALL","VsichkiFilmi"),
        PickOption("web:FEN","FilmiFen"),PickOption("web:ZIP","FilmiZip"))
        .filter{st.type!=MediaType.TV || it.key!="web:TWO_K"}
    val webCatalogue=st.provider?.startsWith("web:")==true
    if(siteOpen)PickDialog("Уеб сайтове",listOf(PickOption("none","Без уеб сайт (TMDB)"))+sites,st.provider?.takeIf{webCatalogue}?:"none",
        {st.pickProvider(it.takeUnless{k->k=="none"});siteOpen=false},{siteOpen=false})
    if(platformOpen)PickDialog("Платформи",listOf(PickOption("all","Всички платформи"))+PlatformCatalog.list.map{PickOption(it.id,it.name)},
        st.provider?.takeIf{!webCatalogue}?:"all",{st.pickProvider(it.takeUnless{k->k=="all"});platformOpen=false},{platformOpen=false})
    val bgStatus by Graph.bgWeb.status.collectAsState()
    if (yearOpen) PickDialog("Година на издаване", listOf(PickOption("all", "Всички години")) +
        (java.util.Calendar.getInstance().get(java.util.Calendar.YEAR) + 1 downTo 1900).map { PickOption(it.toString(), it.toString()) },
        st.year?.toString() ?: "all", { st.chooseYear(it.toIntOrNull()); yearOpen = false }, { yearOpen = false })
    val sorts = listOf("Популярни", "Най-нови", "Най-високо оценени") +
        if (st.forceAnime && st.type == MediaType.TV) listOf("Излиза сега") else emptyList()
    val genres = if (st.forceAnime) Genres.forAnime(st.type) else Genres.forType(st.type)
    Column(Modifier.fillMaxSize()) {
        // Жанрове: избират се по няколко (Екшън + Комедия = заглавия, които са и двете). „Всички“ ги маха.
        LazyRow(
            state = genreRow,
            contentPadding = PaddingValues(horizontal = 36.d, vertical = 4.d),
            horizontalArrangement = Arrangement.spacedBy(6.d)
        ) {
            item(key = "all") { Chip("Всички", st.genres.isEmpty(), { st.clearGenres() }, focusRequester = genreFocus) }
            items(genres, key = { "g" + it.id }) { g ->
                val on = g.id in st.genres
                Chip(if (on && st.genres.size > 1) "✓ " + g.name else g.name, on, { st.toggleGenre(g.id) })
            }
        }
        if (st.genres.size == 1) {
            Text2("Можеш да избереш още жанрове - ще излязат заглавията, които са във всички тях.", 10, C.dim, FontWeight.Normal, 1,
                Modifier.padding(start = 36.d, top = 2.d))
        } else if (st.genres.size > 1) {
            Text2(st.genres.mapNotNull { id -> genres.firstOrNull { it.id == id }?.name }.joinToString(" + "), 10, C.accent2, FontWeight.Bold, 1,
                Modifier.padding(start = 36.d, top = 2.d))
        }
        // Филтри и подредба
        Row(
            Modifier.fillMaxWidth().padding(start = 36.d, end = 36.d, top = 6.d, bottom = 8.d),
            horizontalArrangement = Arrangement.spacedBy(7.d), verticalAlignment = Alignment.CenterVertically
        ) {
            Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(7.d),
                verticalAlignment = Alignment.CenterVertically) {
                if (st.forceAnime) {
                    Chip("Сериали", st.type == MediaType.TV, { st.changeType(MediaType.TV) })
                    Chip("Филми", st.type == MediaType.MOVIE, { st.changeType(MediaType.MOVIE) })
                }
                DropBox("Година", st.year?.toString(), { yearOpen = true }, filtersFocus)
                DropBox("Колко време имаш?", st.timeOption?.label, { timeOpen = true })
                if (!st.forceAnime) {
                    DropBox("Платформи", PlatformCatalog.list.firstOrNull { it.id == st.provider }?.name, { platformOpen = true })
                    DropBox("Уеб сайтове", sites.firstOrNull { it.key == st.provider }?.label, { siteOpen = true })
                }
                Toggle("Само с БГ аудио", st.bgOnly) { st.chooseBgOnly(!st.bgOnly) }
                if (st.year != null || st.bgOnly || st.time != null) DropBox("Изчисти", null, { st.clearFilters() }, arrow = false)
            }
            Segmented(sorts, st.sort) { st.chooseSort(it) }
        }
        val note = when {
            st.bgOnly -> bgStatus.ifBlank { "Само потвърдени БГ версии" }
            webCatalogue -> bgStatus.ifBlank { "Заглавия от избрания уеб каталог" }
            st.provider != null -> "Данни за платформите: JustWatch"
            else -> ""
        }
        if (note.isNotBlank()) Text2(note, 10, C.dim, FontWeight.Normal, 1, Modifier.padding(start = 36.d, bottom = 4.d))
        if(st.bgOnly && st.paged.started && !st.paged.loading && st.paged.items.isEmpty())
            Box(Modifier.padding(start = 36.d, bottom = 6.d)) { PrimaryButton("Покажи и без БГ аудио", { st.chooseBgOnly(false) }, primary = false) }
        PosterGrid(
            st.paged, st.gridState, { st.focusKey }, { st.focusKey = it }, onOpen,
            Modifier.weight(1f).onFocusChanged { gridFocused = it.hasFocus }, sidePad = 36.d, topPad = 4.d, minW = 122.d, upFocus = filtersFocus
        )
    }
}

/** Бутон с падащ избор: „Година ▾“, а при избрана стойност - „Година: 2024 ▾“ (червен). */
@Composable
internal fun DropBox(label: String, value: String?, onClick: () -> Unit, focusRequester: FocusRequester? = null, arrow: Boolean = true) {
    val shape = RoundedCornerShape(9.d)
    Focusable(onClick, Modifier, shape, 1.03f, ring = false, focusRequester = focusRequester) { f ->
        Box(
            Modifier.background(if (f) C.text else if (value != null) C.accent else C.card)
                .border(1.d, if (f || value != null) androidx.compose.ui.graphics.Color.Transparent else C.ghostLine, shape)
                .padding(horizontal = 11.d, vertical = 8.d)
        ) {
            Text2(
                (if (value != null) "$label: $value" else label) + if (arrow) " ▾" else "",
                11, if (f) C.bg else C.text, FontWeight.Medium, 1
            )
        }
    }
}

/** Превключвател с надпис („Само с БГ аудио“). */
@Composable
internal fun Toggle(label: String, on: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(9.d)
    Focusable(onClick, Modifier, shape, 1.03f, ring = false) { f ->
        Row(
            Modifier.background(if (f) C.text else C.card).border(1.d, if (f) androidx.compose.ui.graphics.Color.Transparent else C.ghostLine, shape)
                .padding(start = 8.d, end = 11.d, top = 7.d, bottom = 7.d),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                Modifier.size(width = 26.d, height = 15.d).background(if (on) C.accent else androidx.compose.ui.graphics.Color(0xFF3A3E49), RoundedCornerShape(50)),
                contentAlignment = if (on) Alignment.CenterEnd else Alignment.CenterStart
            ) { Box(Modifier.padding(2.d).size(11.d).background(if (on) C.onAccent else C.soft, RoundedCornerShape(50))) }
            Spacer(Modifier.size(7.d))
            Text2(label, 11, if (f) C.bg else C.text, FontWeight.Medium, 1)
        }
    }
}

/** Подредбата: няколко бутона в една рамка, избраният е светъл. */
@Composable
internal fun Segmented(options: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    val shape = RoundedCornerShape(10.d)
    Row(Modifier.background(C.card, shape).border(1.d, C.ghostLine, shape).padding(3.d), horizontalArrangement = Arrangement.spacedBy(2.d)) {
        options.forEachIndexed { i, o ->
            Focusable({ onSelect(i) }, Modifier, RoundedCornerShape(8.d), 1.03f, ring = false) { f ->
                Box(
                    Modifier.background(if (f) C.text else if (i == selected) androidx.compose.ui.graphics.Color(0x1FFFFFFF) else androidx.compose.ui.graphics.Color.Transparent)
                        .padding(horizontal = 10.d, vertical = 6.d)
                ) { Text2(o, 11, if (f) C.bg else if (i == selected) C.text else C.dim, if (i == selected) FontWeight.SemiBold else FontWeight.Medium, 1) }
            }
        }
    }
}

/**
 * Търсене: горе полето - OK отваря клавиатурата на бокса, а „Търси“ на нея пуска търсенето; под него последните
 * търсения и как се пише от телефона, отдолу резултатите. Клавиатура на екрана има само при нужда (бутон горе вдясно).
 */
@Composable
fun SearchScreen(st: SearchState, onOpen: (Media) -> Unit) {
    val kb = LocalSoftwareKeyboardController.current
    val fm = LocalFocusManager.current
    val inputFocus = remember { FocusRequester() }
    val boxFocus = remember { FocusRequester() }
    val keysFocus = remember { FocusRequester() }
    val chipsFocus = remember { FocusRequester() }
    var gridFocused by remember { mutableStateOf(false) }
    // Пише се с клавиатурата на бокса (OK на полето) или от телефона. Тази на екрана е скрита - само при нужда.
    var showKeys by rememberSaveable { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    // Назад от резултатите връща на полето (или на клавиатурата на екрана, ако е показана).
    BackHandler(enabled = gridFocused) {
        scope.launch {
            st.gridState.scrollToItem(0)
            (if (showKeys) keysFocus else boxFocus).tryRequest()
        }
    }
    // При влизане: фокусът е на полето; ако е празно - направо се отваря клавиатурата на бокса.
    LaunchedEffect(Unit) {
        if (st.query.isBlank() && !showKeys) {
            if (inputFocus.tryRequest()) {
                delay(150)
                kb?.show()
            }
        } else boxFocus.tryRequest()
    }
    var yearOpen by remember { mutableStateOf(false) }
    val bgStatus by Graph.bgWeb.status.collectAsState()
    // Страницата за телефона работи и докато е отворено търсенето: оттам може да се напише думата.
    DisposableEffect(Unit) {
        Graph.config.start()
        onDispose { Graph.config.stop() }
    }
    if (yearOpen) PickDialog("Година на издаване", listOf(PickOption("all", "Всички години")) +
        (java.util.Calendar.getInstance().get(java.util.Calendar.YEAR) + 1 downTo 1900).map { PickOption(it.toString(), it.toString()) },
        st.year?.toString() ?: "all", { st.chooseYear(it.toIntOrNull()); yearOpen = false }, { yearOpen = false })

    // Полето: OK отваря клавиатурата на бокса; „Търси“ на нея пуска търсенето.
    val field: @Composable (Modifier) -> Unit = { m ->
        Focusable({ inputFocus.requestFocus(); kb?.show() }, m, RoundedCornerShape(12.d), 1.01f, ring = false, focusRequester = boxFocus) { f ->
            Row(
                Modifier.fillMaxWidth().background(C.card).border(if (f) 2.d else 1.d, if (f) C.ring else C.ghostLine, RoundedCornerShape(12.d))
                    .padding(start = 14.d, end = 8.d, top = 9.d, bottom = 9.d),
                verticalAlignment = Alignment.CenterVertically
            ) {
                GlyphIcon(Glyph.SEARCH, C.dim, Modifier.size(18.d))
                Spacer(Modifier.width(10.d))
                BasicTextField(
                    value = st.query,
                    onValueChange = { st.onQuery(it) },
                    singleLine = true,
                    textStyle = TextStyle(color = C.text, fontSize = 16.t),
                    cursorBrush = SolidColor(C.accent2),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = {
                        kb?.hide()
                        st.commit()
                        scope.launch { boxFocus.tryRequest() }
                    }),
                    modifier = Modifier.weight(1f).focusRequesterCompat(inputFocus)
                        // Горе/долу от полето: излиза се от него като от всеки друг бутон (наляво/надясно мести курсора).
                        .onPreviewKeyEvent { e ->
                            if (e.type == KeyEventType.KeyDown && (e.key == Key.DirectionDown || e.key == Key.DirectionUp)) {
                                kb?.hide()
                                fm.moveFocus(if (e.key == Key.DirectionDown) FocusDirection.Down else FocusDirection.Up)
                                true
                            } else false
                        },
                    decorationBox = { inner ->
                        if (st.query.isEmpty()) Text2(if (st.actorMode) "Име на актьор" else "Заглавие или актьор", 14, C.dim, FontWeight.Normal, 1)
                        inner()
                    }
                )
            }
        }
    }
    val recent: @Composable () -> Unit = {
        if (st.recent.isNotEmpty()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text2("Последни:", 11, C.dim, FontWeight.Bold, 1)
                Spacer(Modifier.width(8.d))
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.d)) {
                    items(st.recent.toList(), key = { it }) { s -> Chip(s, false, { st.pick(s) }, compact = true) }
                    item(key = "\u0001clear") { Chip("Изчисти", false, { st.clearRecent() }, compact = true) }
                }
            }
        }
    }
    val results: @Composable (Modifier) -> Unit = { m ->
        Column(m) {
            val q = st.query.trim()
            Text2(
                when {
                    st.actor != null -> "В ролите: ${st.actor?.name}"
                    q.isNotEmpty() -> "Резултати за „$q“"
                    else -> "Търсене"
                }, 16, if (st.actor != null) C.accent2 else C.text, FontWeight.Bold, 1
            )
            Spacer(Modifier.height(8.d))
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.d), verticalAlignment = Alignment.CenterVertically) {
                Chip("Заглавия", !st.actorMode, { st.chooseActorMode(false) }, focusRequester = chipsFocus, compact = true)
                Chip("Актьори", st.actorMode, { st.chooseActorMode(true) }, compact = true)
                DropBox("Година", st.year?.toString(), { yearOpen = true })
                Toggle("Само с БГ аудио", st.bgOnly) { st.chooseBgOnly(!st.bgOnly) }
                if (st.bgOnly) Chip("Обнови БГ", false, { st.refreshBg() }, compact = true)
                if (st.year != null || st.bgOnly) DropBox("Изчисти", null, { st.clearFilters() }, arrow = false)
            }
            if (st.bgOnly) Text2(bgStatus.ifBlank { "Търсят се потвърдени БГ версии. Проверката може да е частична." },
                10, C.dim, FontWeight.Normal, 2, Modifier.padding(top = 4.d))
            Spacer(Modifier.height(6.d))
            if (st.actorMode && st.actor == null && st.actors.isNotEmpty()) LazyRow(
                Modifier.padding(vertical = 6.d), horizontalArrangement = Arrangement.spacedBy(10.d)) {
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
                Box(Modifier.padding(top = 10.d)) {
                    when {
                        st.actorLoading -> Spinner()
                        st.actorError != null -> Text2(st.actorError.orEmpty(), 13, C.red, FontWeight.Medium, 3)
                        st.actorMode && q.length >= 2 -> if (st.actors.isEmpty()) Text2("Няма намерени актьори.", 13, C.dim, FontWeight.Medium, 1)
                        else -> Text2(
                            if (showKeys) "Напиши поне 2 букви с клавиатурата вляво или от телефона."
                            else "Натисни OK на полето горе и напиши поне 2 букви (или от телефона).",
                            13, C.dim, FontWeight.Medium, 2
                        )
                    }
                }
            } else {
                PosterGrid(
                    p, st.gridState, { st.focusKey }, { st.focusKey = it }, { st.commit(); onOpen(it) },
                    modifier = Modifier.weight(1f).onFocusChanged { gridFocused = it.hasFocus },
                    sidePad = 0.d, topPad = 4.d, minW = if (showKeys) 104.d else 118.d, upFocus = chipsFocus
                )
            }
        }
    }

    if (!showKeys) {
        // Обикновено: полето горе, отдолу резултатите на цялата ширина.
        Column(Modifier.fillMaxSize().padding(start = 36.d, end = 36.d, top = 8.d)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.d)) {
                field(Modifier.weight(1f))
                // Ново търсене: изчиства и отваря клавиатурата на бокса.
                if (st.query.isNotEmpty()) Chip("✕  Изчисти", false, {
                    st.onQuery("")
                    scope.launch { if (inputFocus.tryRequest()) { delay(120); kb?.show() } }
                }, compact = true)
                Chip("⌨  Клавиатура на екрана", false, { showKeys = true }, compact = true)
            }
            Spacer(Modifier.height(6.d))
            PhoneSearchHint(compact = true)
            if (st.recent.isNotEmpty()) {
                Spacer(Modifier.height(6.d))
                recent()
            }
            Spacer(Modifier.height(10.d))
            results(Modifier.weight(1f).fillMaxWidth())
        }
    } else {
        // С клавиатурата на екрана (ако клавиатурата на бокса не излиза): тя е вляво, резултатите - вдясно.
        Row(Modifier.fillMaxSize().padding(start = 36.d, end = 36.d, top = 8.d), horizontalArrangement = Arrangement.spacedBy(24.d)) {
            Column(Modifier.width(378.d).fillMaxHeight().verticalScroll(rememberScrollState())) {
                field(Modifier.fillMaxWidth())
                Spacer(Modifier.height(10.d))
                ScreenKeyboard(
                    keysFocus,
                    onKey = { st.onQuery(st.query + it) },
                    onBackspace = { st.onQuery(st.query.dropLast(1)) },
                    onClear = { st.onQuery("") },
                    onSearch = { st.commit() }
                )
                Spacer(Modifier.height(8.d))
                Chip("Скрий клавиатурата", false, { showKeys = false; scope.launch { boxFocus.tryRequest() } }, compact = true)
                Spacer(Modifier.height(12.d))
                PhoneSearchHint()
                if (st.recent.isNotEmpty()) {
                    Spacer(Modifier.height(12.d))
                    recent()
                }
                Spacer(Modifier.height(16.d))
            }
            results(Modifier.weight(1f).fillMaxHeight())
        }
        LaunchedEffect(Unit) { keysFocus.tryRequest() }
    }
}

/** Букви по азбучен ред (най-лесно за намиране с дистанционното), латиница и цифри. */
private val KEYS_BG = listOf("абвгдежзий", "клмнопрсту", "фхцчшщъьюя")
private val KEYS_EN = listOf("abcdefghij", "klmnopqrst", "uvwxyz-'.&")
private val KEYS_NUM = listOf("1234567890", "-'.,:!?&()", "")

/** Клавиатурата на екрана: 10 клавиша на ред и долу 123 / EN / Интервал / ⌫ / Търси. */
@Composable
private fun ScreenKeyboard(
    firstFocus: FocusRequester, onKey: (String) -> Unit, onBackspace: () -> Unit, onClear: () -> Unit, onSearch: () -> Unit
) {
    var layout by remember { mutableStateOf(0) } // 0 - кирилица, 1 - латиница, 2 - цифри
    val rows = when (layout) { 1 -> KEYS_EN; 2 -> KEYS_NUM; else -> KEYS_BG }
    Column(verticalArrangement = Arrangement.spacedBy(5.d)) {
        rows.filter { it.isNotEmpty() }.forEachIndexed { r, row ->
            Row(horizontalArrangement = Arrangement.spacedBy(5.d)) {
                row.forEachIndexed { c, ch ->
                    Key(ch.uppercase(), Modifier.width(33.d), if (r == 0 && c == 0) firstFocus else null) { onKey(ch.toString()) }
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(5.d)) {
            Key(if (layout == 2) "АБВ" else "123", Modifier.width(52.d)) { layout = if (layout == 2) 0 else 2 }
            Key(if (layout == 1) "БГ" else "EN", Modifier.width(52.d)) { layout = if (layout == 1) 0 else 1 }
            Key("Интервал", Modifier.width(110.d)) { onKey(" ") }
            Key("⌫", Modifier.width(52.d), onLongClick = onClear) { onBackspace() }
            Key("Търси", Modifier.width(77.d), primary = true) { onSearch() }
        }
    }
}

@Composable
private fun Key(
    label: String, modifier: Modifier, focusRequester: FocusRequester? = null, primary: Boolean = false,
    onLongClick: (() -> Unit)? = null, onClick: () -> Unit
) {
    Focusable(onClick, modifier, RoundedCornerShape(8.d), 1.08f, ring = false, focusRequester = focusRequester, onLongClick = onLongClick) { f ->
        Box(
            Modifier.fillMaxWidth().height(33.d).background(if (f) C.text else if (primary) C.accent else C.card),
            contentAlignment = Alignment.Center
        ) { Text2(label, if (label.length == 1) 14 else 12, if (f) C.bg else C.text, FontWeight.SemiBold, 1) }
    }
}

/** Как да се търси от телефона: адресът на страницата и ПИН-ът. */
@Composable
private fun PhoneSearchHint(compact: Boolean = false) {
    val tick by produceState(0) {
        while (true) {
            delay(1500)
            value += 1
        }
    }
    val addrs = remember(tick / 4) { Graph.config.addresses() }
    val port = Graph.config.port
    if (compact) {
        // Един ред под полето.
        Text2(
            when {
                addrs.isEmpty() -> "📱 Може и от телефона, когато телевизорът е в мрежа."
                port != 0 -> "📱 Или пиши от телефона: http://${addrs.first()}:$port  ·  ПИН ${Graph.config.pin}"
                else -> "📱 Може и от телефона."
            }, 11, C.dim, FontWeight.Medium, 1
        )
        return
    }
    Row(
        Modifier.fillMaxWidth().background(C.card, RoundedCornerShape(12.d)).padding(horizontal = 14.d, vertical = 10.d),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text2("📱", 18, C.soft, FontWeight.Normal, 1)
        Spacer(Modifier.width(12.d))
        Column {
            Text2("Или пиши от телефона", 12, C.text, FontWeight.Bold, 1)
            if (addrs.isEmpty()) {
                Text2("Телевизорът не е свързан към мрежа.", 10, C.dim, FontWeight.Normal, 1)
            } else if (port != 0) {
                Text2("В същата Wi-Fi мрежа отвори http://${addrs.first()}:$port", 10, C.accent2, FontWeight.Bold, 2)
                Text2("ПИН: ${Graph.config.pin}", 11, C.gold, FontWeight.Bold, 1)
            }
        }
    }
}

private fun Modifier.focusRequesterCompat(fr: FocusRequester): Modifier =
    this.then(Modifier.focusRequester(fr))
