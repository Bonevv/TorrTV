package app.torrtv.ui

import java.io.File
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import app.torrtv.core.AppLog
import app.torrtv.core.CacheManager
import app.torrtv.core.Device
import app.torrtv.core.Magnets
import app.torrtv.core.Prefs
import app.torrtv.core.TrackerCheck
import app.torrtv.core.agoText
import app.torrtv.data.Remote
import app.torrtv.data.subs.Langs
import app.torrtv.state.Diagnostics
import app.torrtv.state.Graph
import app.torrtv.torrent.ExternalPlayers
import app.torrtv.update.Updater
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val fieldLabels = mapOf(
    "tmdb_key" to "TMDB ключ",
    "os_key" to "OpenSubtitles ключ",
    "os_user" to "OpenSubtitles потребител",
    "os_pass" to "OpenSubtitles парола",
    "subdl_key" to "Subdl ключ",
    "subsource_key" to "SubSource ключ"
)

/** Раздели на панела: основните първо, после "Разширени". Ключът е същият като в SettingsPane. */
private val BASIC_TABS = listOf(
    "phone" to "Телефон", "player" to "Плеър", "lang" to "Езици", "subs" to "Субтитри",
    "src" to "Откъде се гледа", "upd" to "Обновяване"
)
private val ADV_TABS = listOf(
    "disk" to "Диск и скорост", "mem" to "Памет и кеш", "lite" to "Лек режим", "engine" to "Торент режим",
    "trk" to "Тракери", "diag" to "Диагностика", "log" to "Дневник"
)

/** Основните раздели; „Профил“ има само когато приложението е свързано с услугата за настройки. */
private fun basicTabs(): List<Pair<String, String>> =
    if (app.torrtv.data.Remote.enabled) listOf(BASIC_TABS.first(), "sync" to "Профил") + BASIC_TABS.drop(1) else BASIC_TABS

/** Един раздел: заглавие и карта със съдържанието. Стои вдясно от панела, затова няма странични отстъпи. */
@Composable
private fun Group(title: String, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(bottom = 4.d)) {
        PaneTitle(title)
        Spacer(Modifier.height(8.d))
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(16.d)).background(C.bg2).border(1.d, C.line, RoundedCornerShape(16.d))
                .padding(horizontal = 16.d, vertical = 12.d)
        ) { content() }
    }
}

@Composable
fun SettingsScreen() {
    // Ако има нова версия, отваря се направо разделът за обновяване.
    var section by remember { mutableStateOf(if (Graph.home.update != null) "upd" else "phone") }
    Row(Modifier.fillMaxSize().padding(start = 36.d, end = 36.d, bottom = 14.d), horizontalArrangement = Arrangement.spacedBy(18.d)) {
        SidePanel {
            items(basicTabs(), key = { it.first }) { (id, label) ->
                SideTab(label, if (id == "upd" && Graph.home.update != null) "нова" else "", section == id) { section = id }
            }
            panelDivider("adiv")
            panelCaption("acap", "Разширени")
            items(ADV_TABS, key = { it.first }) { (id, label) -> SideTab(label, "", section == id) { section = id } }
        }
        SettingsPane(section, Modifier.weight(1f).fillMaxHeight())
    }
}

/** Съдържанието на избрания раздел. Състоянието на всички полета е тук, за да се пази при смяна на раздела. */
@Composable
private fun SettingsPane(section: String, modifier: Modifier) {
    val ctx = LocalContext.current
    val prefs = Graph.prefs
    val scope = rememberCoroutineScope()

    // Страницата за телефона работи само докато този екран е отворен
    DisposableEffect(Unit) {
        Graph.config.start()
        onDispose { Graph.config.stop() }
    }
    val tick by produceState(0) {
        while (true) { delay(1500); value += 1 }
    }

    var player by remember { mutableStateOf(prefs.player) }
    var metaLang by remember { mutableStateOf(prefs.metaLang) }
    var subLangs by remember { mutableStateOf(prefs.subLangs) }
    var subAuto by remember { mutableStateOf(prefs.subAuto) }
    var subAutoSync by remember { mutableStateOf(prefs.subAutoSync) }
    var subSize by remember { mutableStateOf(prefs.subSize) }
    var subEdge by remember { mutableStateOf(prefs.subEdge) }
    var subLift by remember { mutableStateOf(prefs.subLift) }
    var audioLang by remember { mutableStateOf(prefs.audioLang) }
    var autoNext by remember { mutableStateOf(prefs.autoNext) }
    var remoteCtl by remember { mutableStateOf(prefs.remoteCtl) }
    var release by remember { mutableStateOf<Updater.Release?>(Graph.home.update) }
    var updMsg by remember { mutableStateOf("") }
    var progress by remember { mutableStateOf(-1f) }
    var checking by remember { mutableStateOf(false) }
    var diagRunning by remember { mutableStateOf(false) }
    val diag = remember { mutableStateListOf<String>() }
    var cleared by remember { mutableStateOf(false) }
    var cacheHours by remember { mutableStateOf(prefs.cacheHours) }
    var cacheLimit by remember { mutableStateOf(prefs.cacheLimitMb) }
    var streamWindow by remember { mutableStateOf(prefs.streamWindowMb) }
    var engineMode by remember { mutableStateOf(prefs.engineProfile) }
    var liteChoice by remember { mutableStateOf(prefs.liteChoice) }
    var webOn by remember { mutableStateOf(prefs.webEnabled) }
    var webHandoff by remember { mutableStateOf(prefs.webHandoff) }
    var cacheTick by remember { mutableStateOf(0) }
    var trkTick by remember { mutableStateOf(0) }
    var logText by remember { mutableStateOf<String?>(null) }
    var syncBusy by remember { mutableStateOf(false) }
    var syncMsg by remember { mutableStateOf("") }
    var syncAsk by remember { mutableStateOf(false) }
    val srcState = remember { mutableStateListOf<Pair<String, Boolean>>().also { l -> Graph.torrents.sources.forEach { l.add(it.id to prefs.sourceEnabled(it.id)) } } }

    // Всеки раздел започва отгоре: скролът не се пренася от предишния.
    LazyColumn(modifier, state = remember(section) { LazyListState() }, contentPadding = PaddingValues(bottom = 30.d)) {
        if (section == "phone") item(key = "phone") {
            Group("Настройка от телефона") {
                val addrs = remember(tick / 4) { Graph.config.addresses() }
                val port = Graph.config.port
                Text2(
                    if (Remote.enabled) "Отвори адреса на телефона си (в същата Wi-Fi мрежа) и въведи ПИН-а. Оттам се търси филм и се управлява филмът."
                    else "Отвори адреса на телефона си (в същата Wi-Fi мрежа) и въведи ПИН-а. Оттам се въвеждат ключовете и може да се търси филм.",
                    13, C.dim, FontWeight.Normal, 3
                )
                Spacer(Modifier.height(6.d))
                if (addrs.isEmpty()) Text2("Телевизорът не е свързан към мрежа.", 13, C.red, FontWeight.Medium, 2)
                if (port != 0) addrs.forEach { Text2("http://$it:$port", 22, C.accent2, FontWeight.ExtraBold, 1) }
                Spacer(Modifier.height(4.d))
                Text2("ПИН: ${Graph.config.pin}", 22, C.gold, FontWeight.ExtraBold, 1)
                Spacer(Modifier.height(8.d))
                // tick се чете, за да се опреснява статусът след запис от телефона
                val ok = remember(tick) { Prefs.FIELD_NAMES.filter { fieldLabels.containsKey(it) } }
                Row(horizontalArrangement = Arrangement.spacedBy(6.d)) {
                    ok.take(3).forEach { StatusPill(fieldLabels[it] ?: it, prefs.isSet(it)) }
                }
                Spacer(Modifier.height(4.d))
                Row(horizontalArrangement = Arrangement.spacedBy(6.d)) {
                    ok.drop(3).forEach { StatusPill(fieldLabels[it] ?: it, prefs.isSet(it)) }
                }
            }
        }

        if (section == "sync") item(key = "sync") {
            Group("Профил") {
                val sync = Graph.sync
                val no = remember { FocusRequester() }
                LaunchedEffect(syncAsk) { if (syncAsk) no.tryRequest() }
                Text2("№ ${sync.number}" + if (sync.name.isNotBlank()) " · ${sync.name}" else "", 20, C.text, FontWeight.ExtraBold, 1)
                if (sync.lastAt > 0) {
                    Spacer(Modifier.height(2.d))
                    Text2("Настройките са взети ${agoText(System.currentTimeMillis() - sync.lastAt)}.", 13, C.dim, FontWeight.Medium, 1)
                }
                Spacer(Modifier.height(6.d))
                Text2("Ключовете и списъците идват от профила. Проверяват се сами веднъж в месеца, а тук може и веднага.", 12, C.dim, FontWeight.Normal, 3)
                Spacer(Modifier.height(10.d))
                Row(horizontalArrangement = Arrangement.spacedBy(10.d), verticalAlignment = Alignment.CenterVertically) {
                    PrimaryButton(if (syncBusy) "Проверка…" else "Обнови настройките", {
                        if (syncBusy) return@PrimaryButton
                        syncBusy = true
                        syncMsg = ""
                        scope.launch {
                            try {
                                val r = sync.refresh()
                                syncMsg = when {
                                    !r.ok -> Remote.message(r).orEmpty()
                                    r.changed -> "Настройките са обновени."
                                    else -> "Няма промени."
                                }
                            } catch (e: kotlinx.coroutines.CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                syncMsg = "Не се получи."
                            } finally { syncBusy = false }
                        }
                    })
                    PrimaryButton("Излез", { syncAsk = true }, primary = false)
                }
                if (syncMsg.isNotBlank()) {
                    Spacer(Modifier.height(6.d))
                    Text2(syncMsg, 13, C.accent2, FontWeight.Medium, 2)
                }
                if (syncAsk) {
                    Spacer(Modifier.height(12.d))
                    Text2("Сигурен ли си? После пак ще трябват номер и ПИН.", 13, C.gold, FontWeight.Medium, 2)
                    Spacer(Modifier.height(6.d))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.d)) {
                        PrimaryButton("Не", { syncAsk = false }, focusRequester = no)
                        PrimaryButton("Да, излез", {
                            syncAsk = false
                            sync.logout()
                        }, primary = false)
                    }
                }
            }
        }

        if (section == "player") item(key = "player") {
            Group("Плеър") {
                val installed = remember { ExternalPlayers.installed(ctx) }
                val opts = listOf("builtin") + installed.map { it.id } + "ask"
                Text2("Плеър по подразбиране", 13, C.dim, FontWeight.Bold, 1)
                Spacer(Modifier.height(4.d))
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.d)) {
                    items(opts, key = { it }) { id ->
                        Chip(ExternalPlayers.label(id), player == id, { player = id; prefs.player = id })
                    }
                }
                Spacer(Modifier.height(4.d))
                Text2(
                    if (installed.isEmpty()) "Няма инсталиран външен плеър (VLC, MX Player, Just Player). Нужен е, когато файлът е със звук DTS или TrueHD."
                    else "Намерени плеъри: " + installed.joinToString { it.label },
                    11, C.dim, FontWeight.Normal, 2
                )
                Spacer(Modifier.height(10.d))
                Text2("Следващ епизод", 13, C.dim, FontWeight.Bold, 1)
                Spacer(Modifier.height(4.d))
                Row(horizontalArrangement = Arrangement.spacedBy(8.d)) {
                    Chip("Автоматично", autoNext, { autoNext = true; prefs.autoNext = true })
                    Chip("Само с бутон", !autoNext, { autoNext = false; prefs.autoNext = false })
                }
                Spacer(Modifier.height(10.d))
                Text2("Дистанционно от телефона", 13, C.dim, FontWeight.Bold, 1)
                Spacer(Modifier.height(4.d))
                Row(horizontalArrangement = Arrangement.spacedBy(8.d)) {
                    Chip("Само на силни", remoteCtl == 0, { remoteCtl = 0; prefs.remoteCtl = 0 })
                    Chip("Включено", remoteCtl == 1, { remoteCtl = 1; prefs.remoteCtl = 1 })
                    Chip("Изключено", remoteCtl == 2, { remoteCtl = 2; prefs.remoteCtl = 2 })
                }
                Spacer(Modifier.height(4.d))
                Text2("Пауза, превъртане и субтитри от телефона по време на филм. Адресът и ПИН-ът се виждат в плеъра при показани контроли. На слаб бокс „Само на силни“ го държи изключено.", 11, C.dim, FontWeight.Normal, 3)
            }
        }

        if (section == "lang") item(key = "lang") {
            Group("Езици") {
                Text2("Описания на филмите", 13, C.dim, FontWeight.Bold, 1)
                Spacer(Modifier.height(4.d))
                Row(horizontalArrangement = Arrangement.spacedBy(8.d)) {
                    Chip("Български", metaLang == "bg", { metaLang = "bg"; prefs.metaLang = "bg" })
                    Chip("English", metaLang == "en", { metaLang = "en"; prefs.metaLang = "en" })
                }
                Spacer(Modifier.height(10.d))
                Text2("Звук във вградения плеър", 13, C.dim, FontWeight.Bold, 1)
                Spacer(Modifier.height(4.d))
                Row(horizontalArrangement = Arrangement.spacedBy(8.d)) {
                    listOf("auto" to "От файла", "orig" to "Оригинален", "bg" to "Български", "en" to "English").forEach { (code, name) ->
                        Chip(name, audioLang == code, { audioLang = code; prefs.audioLang = code })
                    }
                }
                Spacer(Modifier.height(4.d))
                Text2("Ако във файла няма такъв звук, пуска се стандартният.", 11, C.dim, FontWeight.Normal, 2)
                Spacer(Modifier.height(10.d))
                Text2("Субтитри (може няколко)", 13, C.dim, FontWeight.Bold, 1)
                Spacer(Modifier.height(4.d))
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.d)) {
                    items(Langs.choices, key = { it.first }) { (code, name) ->
                        Chip((if (code in subLangs) "✓ " else "") + name, code in subLangs, {
                            val n = if (code in subLangs) subLangs - code else subLangs + code
                            if (n.isNotEmpty()) {
                                subLangs = n
                                prefs.subLangs = n
                            }
                        })
                    }
                }
            }
        }

        if (section == "subs") item(key = "subs") {
            Group("Субтитри") {
                Text2("При пускане", 13, C.dim, FontWeight.Bold, 1)
                Spacer(Modifier.height(4.d))
                Row(horizontalArrangement = Arrangement.spacedBy(8.d)) {
                    Chip("Избирам сам", !subAuto, { subAuto = false; prefs.subAuto = false })
                    Chip("Свалят се сами", subAuto, { subAuto = true; prefs.subAuto = true })
                }
                Spacer(Modifier.height(4.d))
                Text2("Търсенето и сравнението не свалят файлове. Сами: избират се при пускане. При ръчен избор се теглят само потвърдените. Вече свалените се ползват от кеша (до 64 MB, пази се и след рестарт).", 11, C.dim, FontWeight.Normal, 4)
                Spacer(Modifier.height(10.d))
                Text2("Наместване по говора", 13, C.dim, FontWeight.Bold, 1)
                Spacer(Modifier.height(4.d))
                Row(horizontalArrangement = Arrangement.spacedBy(8.d)) {
                    Chip("Включено", subAutoSync, { subAutoSync = true; prefs.subAutoSync = true })
                    Chip("Изключено", !subAutoSync, { subAutoSync = false; prefs.subAutoSync = false })
                }
                Spacer(Modifier.height(4.d))
                Text2("Вграденият плеър слуша кога се говори и сам мести субтитрите, ако избързват или закъсняват (след около 3 минути гледане). Мести ги само когато е сигурен. Ако ги наместиш ръчно, спира за тях. Не работи, когато Dolby звукът отива направо към телевизора или саундбара (пряк изход).", 11, C.dim, FontWeight.Normal, 4)
                Spacer(Modifier.height(10.d))
                Text2("Размер", 13, C.dim, FontWeight.Bold, 1)
                Spacer(Modifier.height(4.d))
                Row(horizontalArrangement = Arrangement.spacedBy(8.d)) {
                    listOf("Малки", "Средни", "Големи", "Много големи").forEachIndexed { i, name ->
                        Chip(name, subSize == i, { subSize = i; prefs.subSize = i })
                    }
                }
                Spacer(Modifier.height(10.d))
                Text2("Стил", 13, C.dim, FontWeight.Bold, 1)
                Spacer(Modifier.height(4.d))
                Row(horizontalArrangement = Arrangement.spacedBy(8.d)) {
                    listOf("Като в системата", "Контур", "Фон", "Сянка").forEachIndexed { i, name ->
                        Chip(name, subEdge == i, { subEdge = i; prefs.subEdge = i })
                    }
                }
                Spacer(Modifier.height(10.d))
                Text2("Място", 13, C.dim, FontWeight.Bold, 1)
                Spacer(Modifier.height(4.d))
                Row(horizontalArrangement = Arrangement.spacedBy(8.d)) {
                    listOf("По-ниско", "Стандартно", "По-високо").forEachIndexed { i, name ->
                        Chip(name, subLift == i, { subLift = i; prefs.subLift = i })
                    }
                }
            }
        }

        if (section == "src") item(key = "src") {
            Group("Откъде се гледа") {
                Text2("Торент сайтове", 13, C.dim, FontWeight.Bold, 1)
                Spacer(Modifier.height(4.d))
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.d)) {
                    items(Graph.torrents.sources, key = { it.id }) { s ->
                        val on = srcState.firstOrNull { it.first == s.id }?.second ?: true
                        Chip((if (on) "✓ " else "✗ ") + s.name, on, {
                            val idx = srcState.indexOfFirst { it.first == s.id }
                            if (idx >= 0) srcState[idx] = s.id to !on
                            prefs.setSourceEnabled(s.id, !on)
                        })
                    }
                }
                Spacer(Modifier.height(10.d))
                Text2("Уеб сайтове", 13, C.dim, FontWeight.Bold, 1)
                Spacer(Modifier.height(4.d))
                Text2(
                    "Когато торентът няма сийдъри, филмът може да се гледа онлайн от сайт (бутонът е в страницата на филма). Рекламите се блокират.",
                    11, C.dim, FontWeight.Normal, 3
                )
                Spacer(Modifier.height(6.d))
                Row(horizontalArrangement = Arrangement.spacedBy(8.d)) {
                    Chip("Изключени", !webOn, { webOn = false; prefs.webEnabled = false })
                    Chip("Включени", webOn, { webOn = true; prefs.webEnabled = true })
                }
                Spacer(Modifier.height(8.d))
                Text2("Щом сайтът пусне видеото", 13, C.dim, FontWeight.Bold, 1)
                Spacer(Modifier.height(4.d))
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.d)) {
                    items(
                        listOf(0 to "Питай ме", 1 to "Във вградения плеър", 2 to "Остани на сайта"),
                        key = { it.first }
                    ) { (m, label) -> Chip(label, webHandoff == m, { webHandoff = m; prefs.webHandoff = m }) }
                }
                WebSitesList()
                Spacer(Modifier.height(6.d))
                Text2(
                    if (Remote.enabled) "Списъкът със сайтове идва от профила. Резултатът от проверката отива и там, за да се види кои не работят."
                    else "Списъкът със сайтове се сменя от телефона, на същата страница като ключовете. Ако някой сайт спре да работи, махни го оттам.",
                    11, C.dim, FontWeight.Normal, 3
                )
            }
        }

        if (section == "upd") item(key = "upd") {
            Group("Обновяване") {
                Text2("Версия: ${Graph.updater.currentVersion}", 13, C.dim, FontWeight.Medium, 1)
                Spacer(Modifier.height(6.d))
                val r = release
                if (r != null) {
                    Text2("Нова версия: ${r.name.ifBlank { r.tag }}", 15, C.green, FontWeight.Bold, 1)
                    if (r.notes.isNotBlank()) Text2(r.notes.take(300), 11, C.dim, FontWeight.Normal, 5)
                    Spacer(Modifier.height(6.d))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.d), verticalAlignment = Alignment.CenterVertically) {
                    PrimaryButton(if (checking) "Проверка…" else "Провери за обновление", {
                        if (checking) return@PrimaryButton
                        checking = true
                        updMsg = ""
                        scope.launch {
                            try {
                                val l = Graph.updater.latest()
                                if (l != null && Graph.updater.isNewer(l.tag)) { release = l } else { release = null; updMsg = "Имаш най-новата версия." }
                            } catch (e: kotlinx.coroutines.CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                updMsg = "Не се получи: ${e.message}"
                            } finally { checking = false }
                        }
                    }, primary = release == null)
                    if (r != null) {
                        PrimaryButton(if (progress in 0f..0.999f) "Сваляне ${(progress * 100).toInt()}%" else "Свали и инсталирай", {
                            if (progress in 0f..0.999f) return@PrimaryButton
                            progress = 0f
                            scope.launch {
                                try {
                                    val f = Graph.updater.download(r) { progress = it }
                                    progress = 1f
                                    updMsg = Graph.updater.install(f) ?: "Отваря се инсталаторът…"
                                } catch (e: kotlinx.coroutines.CancellationException) {
                                    throw e
                                } catch (e: Exception) {
                                    progress = -1f
                                    updMsg = "Не се получи: ${e.message}"
                                }
                            }
                        })
                    }
                }
                if (updMsg.isNotBlank()) {
                    Spacer(Modifier.height(6.d))
                    Text2(updMsg, 12, C.accent2, FontWeight.Medium, 3)
                }
            }
        }

        if (ADV_TABS.any { it.first == section }) {
            if (section == "disk") item(key = "disk") {
                Group("Диск и скорост") {
                    val places = remember(cacheTick) { app.torrtv.core.Storage.places(ctx) }
                    var storageId by remember { mutableStateOf(prefs.storageId) }
                    val cur = places.firstOrNull { it.id == storageId } ?: places.first()
                    val free = remember(cur, cacheTick) { app.torrtv.core.Storage.free(cur) }
                    var netMbps by remember { mutableStateOf(prefs.netMbps) }
                    var diskMBps by remember { mutableStateOf(prefs.diskMBps) }
                    var netBusy by remember { mutableStateOf(false) }
                    var diskBusy by remember { mutableStateOf(false) }
                    var testMsg by remember { mutableStateOf("") }
                    Text2("Къде да се пази филмът, докато го гледаш:", 12, C.dim, FontWeight.Bold, 1)
                    Spacer(Modifier.height(4.d))
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.d)) {
                        items(places, key = { it.id }) { p ->
                            Chip(
                                p.label + " · " + CacheManager.fmt(app.torrtv.core.Storage.free(p)) + " свободни",
                                cur.id == p.id, { storageId = p.id; prefs.storageId = p.id }
                            )
                        }
                    }
                    Spacer(Modifier.height(4.d))
                    Text2(
                        "Тук се събира файл до около " + CacheManager.fmt(app.torrtv.core.StreamFit.usableBytes(free)) + ". " +
                            (if (places.size == 1) "Ако включиш USB диск или SD карта, ще се появи в списъка. " else "") +
                            "На някои телевизори външните дискове са бавни - провери с теста за запис.",
                        11, C.dim, FontWeight.Normal, 4
                    )
                    Spacer(Modifier.height(8.d))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.d)) {
                        PrimaryButton(if (diskBusy) "Тества се…" else "Тествай записа", {
                            if (diskBusy) return@PrimaryButton
                            diskBusy = true
                            scope.launch {
                                val r = app.torrtv.core.SpeedTest.disk(File(cur.root, "test"))
                                if (r != null) {
                                    diskMBps = r.toFloat()
                                    prefs.diskMBps = diskMBps
                                    testMsg = ""
                                } else testMsg = "Тестът на записа не се получи (няма достъп или място)."
                                diskBusy = false
                            }
                        }, primary = false)
                        PrimaryButton(if (netBusy) "Тества се…" else "Тествай мрежата", {
                            if (netBusy) return@PrimaryButton
                            netBusy = true
                            scope.launch {
                                val r = app.torrtv.core.SpeedTest.net()
                                if (r != null) {
                                    netMbps = r.toFloat()
                                    prefs.netMbps = netMbps
                                    testMsg = ""
                                } else testMsg = "Тестът на мрежата не се получи - провери връзката с интернет."
                                netBusy = false
                            }
                        }, primary = false)
                    }
                    Spacer(Modifier.height(6.d))
                    Text2(
                        "Запис: " + (if (diskMBps > 0) "${diskMBps.toInt()} MB/s" else "не е измерен") +
                            "   ·   Мрежа: " + (if (netMbps > 0) "${netMbps.toInt()} Mbit/s" else "не е измерена"),
                        13, C.accent2, FontWeight.Bold, 1
                    )
                    if (testMsg.isNotBlank()) Text2(testMsg, 12, C.red, FontWeight.Medium, 2)
                    val rec = app.torrtv.core.StreamFit.recommendedWindowMb(netMbps.toDouble())
                    if (rec > 0) {
                        Spacer(Modifier.height(8.d))
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.d)) {
                            Text2(
                                "Препоръчан буфер: " + (if (rec >= 1000) "1 GB" else "$rec MB") + " напред" +
                                    (if (netMbps < 20) " (връзката ти е бавна)" else ""),
                                12, C.text, FontWeight.Medium, 2, Modifier.weight(1f)
                            )
                            PrimaryButton(if (streamWindow == rec) "Зададен ✓" else "Задай", { streamWindow = rec; prefs.streamWindowMb = rec }, primary = false)
                        }
                    }
                }
            }

            if (section == "mem") item(key = "mem") {
                Group("Памет и кеш") {
                    val mem by produceState(remember { CacheManager.memory(ctx) }) {
                        while (true) {
                            value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { CacheManager.memory(ctx) }
                            delay(3000)
                        }
                    }
                    // Размерите на кеша се обновяват на ~4.5 с; derivedStateOf не позволява целият екран да се прерисува на всеки тик.
                    val sizeTick by remember { androidx.compose.runtime.derivedStateOf { tick / 3 } }
                    var sizes by remember{mutableStateOf<CacheManager.Sizes?>(null)}
                    LaunchedEffect(cacheTick,sizeTick) {
                        sizes = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { CacheManager.sizes(ctx) }
                    }
                    Text2(
                        "Заета памет: ${mem.totalMb} MB   (интерфейс ${mem.pssMb} MB" +
                            (if (mem.torrentMb > 0) " + торент ${mem.torrentMb} MB" else "") + ")",
                        13, C.accent2, FontWeight.Bold, 2
                    )
                    Spacer(Modifier.height(4.d))
                    val sz = sizes
                    Text2(
                        if (sz == null) "Кеш: изчислява се…" else
                            "Кеш: ${CacheManager.fmt(sz.total)}  (торенти ${CacheManager.fmt(sz.torrents)} · картинки ${CacheManager.fmt(sz.images)} · субтитри ${CacheManager.fmt(sz.subs)})",
                        12, C.dim, FontWeight.Normal, 2
                    )
                    Spacer(Modifier.height(8.d))
                    Text2("Чисти кеша сам:", 12, C.dim, FontWeight.Bold, 1)
                    Spacer(Modifier.height(4.d))
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.d)) {
                        items(CacheManager.intervals, key = { it.first }) { (h, label) ->
                            Chip(label, cacheHours == h, { cacheHours = h; prefs.cacheHours = h; prefs.lastClean = System.currentTimeMillis() })
                        }
                    }
                    Spacer(Modifier.height(8.d))
                    Text2("Чисти и когато стане повече от:", 12, C.dim, FontWeight.Bold, 1)
                    Spacer(Modifier.height(4.d))
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.d)) {
                        items(CacheManager.limits, key = { it.first }) { (mb, label) ->
                            Chip(label, cacheLimit == mb, { cacheLimit = mb; prefs.cacheLimitMb = mb })
                        }
                    }
                    Spacer(Modifier.height(8.d))
                    Text2("Как да тегли, докато гледаш:", 12, C.dim, FontWeight.Bold, 1)
                    Spacer(Modifier.height(4.d))
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.d)) {
                        items(listOf(0 to "Класическо", 200 to "Напред 200 MB", 500 to "Напред 500 MB", 1000 to "Напред 1 GB"), key = { it.first }) { (mb, label) ->
                            Chip(label, streamWindow == mb, { streamWindow = mb; prefs.streamWindowMb = mb })
                        }
                    }
                    Spacer(Modifier.height(4.d))
                    Text2(
                        "Класическо тегли целия файл, докато гледаш. „Напред“ тегли само определено количество пред мястото, където си - " +
                            "удобно за големи файлове, когато мястото не стига. Изгледаното остава на диска, докато не спреш филма.",
                        11, C.dim, FontWeight.Normal, 4
                    )
                    Spacer(Modifier.height(8.d))
                    PrimaryButton(if (cleared) "Изчистено" else "Изчисти кеша сега", {
                        scope.launch {
                            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                CacheManager.clear(ctx, Graph.stream.ui.stage != app.torrtv.torrent.StreamController.Stage.IDLE)
                            }
                            cleared = true
                            cacheTick++
                        }
                    }, primary = false)
                }
            }

            if (section == "lite") item(key = "lite") {
                Group("Лек режим") {
                    Text2(
                        "За слаби телевизори: без анимации и с по-малки картинки. „Сам“ го включва там, където паметта е малко или Android е стар (7 и по-стар).",
                        12, C.dim, FontWeight.Normal, 3
                    )
                    Spacer(Modifier.height(6.d))
                    val weak = remember { Device.liteByDefault(ctx) }
                    fun pick(v: Int) {
                        liteChoice = v
                        prefs.liteChoice = v
                        Look.lite = prefs.liteOn(weak)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.d)) {
                        Chip("Сам", liteChoice == 0, { pick(0) })
                        Chip("Включен", liteChoice == 1, { pick(1) })
                        Chip("Изключен", liteChoice == 2, { pick(2) })
                    }
                    Spacer(Modifier.height(4.d))
                    Text2(
                        "Сега: " + (if (Look.lite) "включен" else "изключен") +
                            if (liteChoice == 0) (if (weak) " (устройството е със скромна памет)" else " (устройството се справя)") else "",
                        11, C.dim, FontWeight.Normal, 2
                    )
                }
            }

            if (section == "engine") item(key = "engine") {
                Group("Торент режим") {
                    Text2(
                        "Ако филмът спира веднага след като тръгне, пробвай друг режим. След срив приложението го сменя автоматично, но можеш да избереш и ръчно.",
                        12, C.dim, FontWeight.Normal, 3
                    )
                    Spacer(Modifier.height(6.d))
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.d)) {
                        items(listOf(0 to "Режим 1 · стандартен", 1 to "Режим 2 · системен диск", 2 to "Режим 3 · щадящ"), key = { it.first }) { (m, label) ->
                            Chip(label, engineMode == m, { engineMode = m; prefs.engineProfile = m })
                        }
                    }
                }
            }

            if (section == "trk") item(key = "trk") {
                Group("Тракери") {
                    val checkedAt = remember(trkTick) { prefs.trackersCheckedAt }
                    val dead = remember(trkTick) { prefs.deadTrackers }
                    val trkLines = remember { mutableStateListOf<String>() }
                    var trkBusy by remember { mutableStateOf(false) }
                    Text2(
                        "Тракерите помагат на торента да намери хора. Тези, които не отговарят, се прескачат при пускане, за да тръгва по-бързо.",
                        12, C.dim, FontWeight.Normal, 3
                    )
                    Spacer(Modifier.height(6.d))
                    val stale = checkedAt > 0 && System.currentTimeMillis() - checkedAt > 7L * 24 * 3_600_000
                    Text2(
                        when {
                            checkedAt == 0L -> "Още не са проверявани."
                            stale -> "Последната проверка е ${agoText(System.currentTimeMillis() - checkedAt)}. Пробват се всички; провери пак."
                            dead.isEmpty() -> "Проверени ${agoText(System.currentTimeMillis() - checkedAt)}: всички отговарят."
                            else -> "Проверени ${agoText(System.currentTimeMillis() - checkedAt)}: не отговарят ${dead.size} от ${Magnets.trackers.size}."
                        },
                        13, if (dead.isEmpty()) C.accent2 else C.amber, FontWeight.Medium, 2
                    )
                    if (dead.isNotEmpty() && !stale) {
                        Spacer(Modifier.height(4.d))
                        Text2("Мъртви: " + dead.map { TrackerCheck.shortName(it) }.sorted().joinToString(", "), 12, C.red, FontWeight.Normal, 3)
                    }
                    Spacer(Modifier.height(8.d))
                    PrimaryButton(if (trkBusy) "Проверява се…" else "Провери тракерите", {
                        if (trkBusy) return@PrimaryButton
                        trkBusy = true
                        trkLines.clear()
                        scope.launch {
                            try {
                                Diagnostics.checkTrackers { trkLines.add(it) }
                            } catch (e: kotlinx.coroutines.CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                trkLines.add("✗ ${e.message}")
                            } finally {
                                trkBusy = false
                                trkTick++
                            }
                        }
                    }, primary = false)
                    if (trkLines.isNotEmpty()) {
                        Spacer(Modifier.height(8.d))
                        trkLines.forEach { line ->
                            Text2(
                                line, 12,
                                when {
                                    line.startsWith("✓") -> C.green
                                    line.startsWith("✗") -> C.red
                                    else -> C.dim
                                },
                                FontWeight.Normal, 2
                            )
                        }
                    }
                }
            }

            if (section == "diag") item(key = "diag") {
                Group("Диагностика") {
                    Text2("Проверява торент сайтовете, субтитрите, тракерите и TMDB. „Провери акаунтите“ тества само ключовете и влизането, без сваляне. „Провери уеб сайтовете“ отваря всеки плеър от този телевизор и казва кой отговаря.", 12, C.dim, FontWeight.Normal, 3)
                    Spacer(Modifier.height(6.d))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.d)) {
                        PrimaryButton(if (diagRunning) "Тества се…" else "Провери източниците", {
                            if (diagRunning) return@PrimaryButton
                            diagRunning = true
                            diag.clear()
                            scope.launch {
                                try {
                                    Diagnostics.run { diag.add(it) }
                                } catch (e: kotlinx.coroutines.CancellationException) {
                                    throw e
                                } catch (e: Exception) {
                                    diag.add("✗ ${e.message}")
                                } finally { diagRunning = false }
                            }
                        }, primary = false)
                        PrimaryButton(if (diagRunning) "Тества се…" else "Провери акаунтите", {
                            if (diagRunning) return@PrimaryButton
                            diagRunning = true
                            diag.clear()
                            scope.launch {
                                try {
                                    Diagnostics.checkAccounts { diag.add(it) }
                                } catch (e: kotlinx.coroutines.CancellationException) {
                                    throw e
                                } catch (e: Exception) {
                                    diag.add("✗ ${e.message}")
                                } finally { diagRunning = false }
                            }
                        }, primary = false)
                        PrimaryButton(if (diagRunning) "Тества се…" else "Провери уеб сайтовете", {
                            if (diagRunning) return@PrimaryButton
                            diagRunning = true
                            diag.clear()
                            scope.launch {
                                try {
                                    Diagnostics.checkWebSites { diag.add(it) }
                                } catch (e: kotlinx.coroutines.CancellationException) {
                                    throw e
                                } catch (e: Exception) {
                                    diag.add("✗ ${e.message}")
                                } finally { diagRunning = false }
                            }
                        }, primary = false)
                    }
                    Spacer(Modifier.height(8.d))
                    diag.forEach { line ->
                        Text2(
                            line, 12,
                            when {
                                line.startsWith("✓") -> C.green
                                line.startsWith("✗") -> C.red
                                line.startsWith("⏱") || line.startsWith("?") -> C.amber
                                line.startsWith("—") -> C.accent2
                                else -> C.dim
                            },
                            if (line.startsWith("—")) FontWeight.Bold else FontWeight.Normal, 3
                        )
                    }
                }
            }

            if (section == "log") item(key = "log") {
                Group("Дневник") {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.d)) {
                        PrimaryButton(if (logText == null) "Покажи дневника" else "Опресни", { logText = AppLog.text() }, primary = false)
                        PrimaryButton("Изчисти дневника", { AppLog.clear(); logText = "" }, primary = false)
                    }
                    logText?.let { t ->
                        Spacer(Modifier.height(8.d))
                        Text2(if (t.isBlank()) "(празен)" else t, 10, C.dim, FontWeight.Normal, 60)
                    }
                }
            }
        }

    }
}

@Composable
private fun StatusPill(label: String, ok: Boolean) {
    Pill((if (ok) "✓ " else "✗ ") + label, if (ok) androidx.compose.ui.graphics.Color(0x333DDC84) else androidx.compose.ui.graphics.Color(0x33FF5C6C), if (ok) C.green else C.red)
}
