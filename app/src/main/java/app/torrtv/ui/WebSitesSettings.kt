package app.torrtv.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import app.torrtv.state.Graph
import app.torrtv.web.WebHealth
import app.torrtv.web.WebSources
import kotlinx.coroutines.launch

/**
 * Сайтовете за филми и сериали (без българските): падащ списък с вкл./изкл. за всеки, кога е проверен и какво
 * е отговорил, и „Провери сега“. Подредбата е като при пускане: работещите първи, неотговарящите най-долу.
 */
@Composable
internal fun WebSitesList() {
    val prefs = Graph.prefs
    val scope = rememberCoroutineScope()
    var open by remember { mutableStateOf(false) }
    var running by remember { mutableStateOf(false) }
    var msg by remember { mutableStateOf("") }
    val tick = WebHealth.tick
    val rows = remember(tick, open) {
        val hosts = WebHealth.hosts(prefs)
        val active = WebHealth.ordered(hosts.map { WebSources.Source(it, "https://$it/") }, null).map { it.host }
        (active + hosts.filter { it !in active }).map { it to WebHealth.site(it) }
    }
    val dead = rows.count { it.second?.dead == true }
    val busy = running || WebHealth.checking

    Spacer(Modifier.height(10.d))
    Text2("Сайтове за филми и сериали", 13, C.dim, FontWeight.Bold, 1)
    Spacer(Modifier.height(4.d))
    Row(horizontalArrangement = Arrangement.spacedBy(8.d)) {
        Chip(
            (if (open) "▴ Скрий списъка" else "▾ Покажи списъка") + " (${rows.size}" + (if (dead > 0) ", не отговарят: $dead" else "") + ")",
            open, { open = !open }
        )
        Chip(if (busy) "Проверява се…" else "Провери сега", false, {
            if (busy) return@Chip
            running = true
            msg = ""
            scope.launch {
                try {
                    val r = WebHealth.check(prefs)
                    if (r.isNotEmpty()) msg = "Отговарят ${r.count { it.state == WebHealth.State.OK || it.state == WebHealth.State.BOT }} от ${r.size}."
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    msg = "Проверката не стана: ${e.message ?: e.javaClass.simpleName}"
                } finally {
                    running = false
                }
            }
        })
    }
    Spacer(Modifier.height(4.d))
    val last = WebHealth.lastRun
    Text2(
        (if (last > 0) "Последна проверка: " + java.text.SimpleDateFormat("d.MM.yyyy", java.util.Locale.ROOT).format(java.util.Date(last)) + ". " else "") +
            "Проверяват се сами на 15 дни от този телевизор. Неотговарящите отиват най-долу, нищо не се трие. " +
            "Изключеният сайт не се показва при филмите." + (if (msg.isNotBlank()) " $msg" else ""),
        11, C.dim, FontWeight.Normal, 3
    )
    if (!open) return
    Spacer(Modifier.height(6.d))
    rows.forEach { (host, site) ->
        val on = site?.on != false
        Row(verticalAlignment = Alignment.CenterVertically) {
            Chip(if (on) "✓ Вкл" else "✗ Изкл", on, { WebHealth.setOn(host, !on) }, compact = true)
            Spacer(Modifier.width(10.d))
            Column(Modifier.weight(1f)) {
                Text2(host, 13, if (on) C.text else C.dim, FontWeight.SemiBold, 1)
                val line = (listOf(WebHealth.line(site)) + (site?.let { WebHealth.badges(it) } ?: emptyList())).joinToString(" · ")
                Text2(
                    line, 11,
                    when {
                        !on -> C.dim
                        site?.dead == true -> C.red
                        site?.state == WebHealth.State.OK -> C.green
                        site?.state == WebHealth.State.BOT -> C.amber
                        else -> C.dim
                    },
                    FontWeight.Normal, 1
                )
            }
        }
        Spacer(Modifier.height(5.d))
    }
}
