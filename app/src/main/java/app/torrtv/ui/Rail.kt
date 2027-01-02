package app.torrtv.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.os.Process
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import app.torrtv.state.Graph
import app.torrtv.torrent.StreamController.Stage
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.cos
import kotlin.math.sin

/** Иконите на панела са нарисувани с линии - няма нужда от файлове с картинки. */
internal enum class Glyph { HOME, MOVIES, SERIES, HEART, SEARCH, DICE, ANIME, SETTINGS, POWER }

/** Раздел в горното меню: кой таб отваря (индексът в App) и име. */
private class NavEntry(val tab: Int, val label: String)

private val tabs = listOf(
    NavEntry(0, "Начало"),
    NavEntry(1, "Филми"),
    NavEntry(2, "Сериали"),
    NavEntry(7, "Аниме"),
    NavEntry(3, "Любими")
)

/** Кръглите бутони вдясно: търсене, зарче, настройки. */
private class NavIcon(val tab: Int, val label: String, val glyph: Glyph)

private val icons = listOf(
    NavIcon(5, "Търсене", Glyph.SEARCH),
    NavIcon(4, "Зарче: какво да гледаме", Glyph.DICE),
    NavIcon(6, "Настройки", Glyph.SETTINGS)
)

/** Височината на горното меню: съдържанието на другите екрани започва под него. */
val NavHeight: androidx.compose.ui.unit.Dp
    @Composable get() = 58.d

/**
 * Част от екрана като отделна група: надолу фокусът не излиза от нея, а нагоре от най-горния ред отива на [up]
 * (например полето за търсене над мрежата); без него нагоре не излиза. Встрани се излиза както обикновено.
 */
@OptIn(ExperimentalComposeUiApi::class)
internal fun Modifier.stayInContent(up: FocusRequester? = null): Modifier = this
    .focusProperties {
        exit = { dir ->
            when (dir) {
                FocusDirection.Up -> up ?: FocusRequester.Cancel
                FocusDirection.Down -> FocusRequester.Cancel
                else -> FocusRequester.Default
            }
        }
    }
    .focusGroup()

/** Целият екран под горното меню: нагоре от най-горния ред се отива в менюто ([up]), другаде не се излиза. */
@OptIn(ExperimentalComposeUiApi::class)
internal fun Modifier.underNav(up: FocusRequester): Modifier = this
    .focusProperties {
        exit = { dir -> if (dir == FocusDirection.Up) up else FocusRequester.Cancel }
    }
    .focusGroup()

/** Логото: червен триъгълник и „Torr“ + червено „TV“. */
@Composable
fun Logo(size: Int = 20) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Canvas(Modifier.size((size + 2).d)) {
            val w = this.size.width
            val h = this.size.height
            val p = Path()
            p.moveTo(w * 0.25f, h * 0.12f)
            p.lineTo(w * 0.92f, h * 0.5f)
            p.lineTo(w * 0.25f, h * 0.88f)
            p.close()
            drawPath(p, C.accent)
        }
        Spacer(Modifier.width(6.d))
        Text("Torr", color = C.text, fontSize = size.t, fontFamily = TitleFont, maxLines = 1)
        Text("TV", color = C.accent2, fontSize = size.t, fontFamily = TitleFont, maxLines = 1)
    }
}

/**
 * Горното меню: лого, разделите (избраният е червен) и вдясно търсене, зарче, настройки и изход.
 * OK отваря раздела; надолу влиза в съдържанието.
 */
@Composable
fun TopNav(
    selected: Int,
    settingsTab: Int,
    onSelect: (Int) -> Unit,
    focus: List<FocusRequester>,
    updateReady: Boolean,
    onExit: () -> Unit,
    onDown: (() -> Boolean)? = null
) {
    Row(
        Modifier.fillMaxWidth().height(NavHeight)
            .background(Brush.verticalGradient(listOf(Color(0xF008090D), Color(0x9908090D), Color.Transparent)))
            .padding(horizontal = 36.d)
            // Надолу от менюто: на Начало екранът е под менюто и сам не се намира - отива се направо на „Гледай“.
            .onPreviewKeyEvent { e ->
                onDown != null && e.type == KeyEventType.KeyDown && e.key == Key.DirectionDown && onDown()
            }
            .focusGroup(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Logo()
        Spacer(Modifier.width(26.d))
        Row(horizontalArrangement = Arrangement.spacedBy(4.d), verticalAlignment = Alignment.CenterVertically) {
            tabs.forEach { e -> NavTab(e.label, selected == e.tab, { onSelect(e.tab) }, focus[e.tab]) }
        }
        Spacer(Modifier.weight(1f))
        Row(horizontalArrangement = Arrangement.spacedBy(9.d), verticalAlignment = Alignment.CenterVertically) {
            icons.forEach { i ->
                NavRound(i.glyph, i.label, selected == i.tab, updateReady && i.tab == settingsTab, { onSelect(i.tab) }, focus[i.tab])
            }
            NavRound(Glyph.POWER, "Изход", false, false, onExit, null)
        }
    }
}

@Composable
private fun NavTab(label: String, selected: Boolean, onClick: () -> Unit, focusRequester: FocusRequester) {
    Focusable(onClick, Modifier, RoundedCornerShape(50), 1.04f, ring = false, focusRequester = focusRequester) { f ->
        Box(
            Modifier.background(
                when {
                    f -> C.text
                    selected -> C.accent
                    else -> Color.Transparent
                }
            ).padding(horizontal = 13.d, vertical = 7.d)
        ) {
            Text(
                label, color = if (f) C.bg else if (selected) C.onAccent else C.soft, fontSize = 12.t,
                fontWeight = if (selected || f) FontWeight.SemiBold else FontWeight.Medium, maxLines = 1
            )
        }
    }
}

@Composable
private fun NavRound(glyph: Glyph, label: String, selected: Boolean, dot: Boolean, onClick: () -> Unit, focusRequester: FocusRequester?) {
    Focusable(
        onClick,
        Modifier.size(33.d).semantics { contentDescription = label },
        RoundedCornerShape(50), 1.06f, ring = false, focusRequester = focusRequester
    ) { f ->
        Box(
            Modifier.fillMaxSize().background(
                when {
                    f -> C.text
                    selected -> C.accent
                    else -> C.ghost
                }
            ),
            contentAlignment = Alignment.Center
        ) {
            GlyphIcon(glyph, if (f) C.bg else if (selected) C.onAccent else C.soft, Modifier.size(16.d))
        }
        if (dot) Box(Modifier.align(Alignment.TopEnd).padding(3.d).size(8.d).clip(RoundedCornerShape(50)).background(C.accent2))
    }
}

@Composable
internal fun GlyphIcon(glyph: Glyph, color: Color, modifier: Modifier) {
    Canvas(modifier) {
        val s = size.minDimension / 24f
        val line = Stroke(width = 1.9f * s, cap = StrokeCap.Round, join = StrokeJoin.Round)
        fun o(x: Float, y: Float) = Offset(x * s, y * s)
        fun seg(x1: Float, y1: Float, x2: Float, y2: Float) =
            drawLine(color, o(x1, y1), o(x2, y2), strokeWidth = 1.9f * s, cap = StrokeCap.Round)
        when (glyph) {
            Glyph.HOME -> {
                val p = Path()
                p.moveTo(4f * s, 11f * s)
                p.lineTo(12f * s, 4f * s)
                p.lineTo(20f * s, 11f * s)
                p.lineTo(20f * s, 20f * s)
                p.lineTo(4f * s, 20f * s)
                p.close()
                drawPath(p, color, style = line)
            }
            Glyph.MOVIES -> {
                drawRoundRect(color, o(3f, 5f), Size(18f * s, 14f * s), CornerRadius(2f * s), style = line)
                seg(7f, 5f, 7f, 19f)
                seg(17f, 5f, 17f, 19f)
                seg(3f, 10f, 7f, 10f)
                seg(3f, 14f, 7f, 14f)
                seg(17f, 10f, 21f, 10f)
                seg(17f, 14f, 21f, 14f)
            }
            Glyph.SERIES -> {
                drawRoundRect(color, o(3f, 5f), Size(18f * s, 12f * s), CornerRadius(2f * s), style = line)
                seg(9f, 21f, 15f, 21f)
                seg(12f, 17f, 12f, 21f)
            }
            Glyph.HEART -> {
                val p = Path()
                p.moveTo(12f * s, 20f * s)
                p.cubicTo(4f * s, 14.5f * s, 3f * s, 9f * s, 7f * s, 6.8f * s)
                p.cubicTo(9.2f * s, 5.6f * s, 11.3f * s, 6.4f * s, 12f * s, 8.2f * s)
                p.cubicTo(12.7f * s, 6.4f * s, 14.8f * s, 5.6f * s, 17f * s, 6.8f * s)
                p.cubicTo(21f * s, 9f * s, 20f * s, 14.5f * s, 12f * s, 20f * s)
                p.close()
                drawPath(p, color, style = line)
            }
            Glyph.SEARCH -> {
                drawCircle(color, radius = 6f * s, center = o(11f, 11f), style = line)
                seg(15.5f, 15.5f, 20.5f, 20.5f)
            }
            Glyph.DICE -> {
                drawRoundRect(color, o(4f, 4f), Size(16f * s, 16f * s), CornerRadius(4f * s), style = line)
                for ((x, y) in listOf(8.5f to 8.5f, 15.5f to 8.5f, 12f to 12f, 8.5f to 15.5f, 15.5f to 15.5f)) {
                    drawCircle(color, radius = 1.15f * s, center = o(x, y))
                }
            }
            Glyph.ANIME -> {
                // Четирилъчева искра
                val p = Path()
                p.moveTo(12f * s, 3.5f * s)
                p.cubicTo(12.8f * s, 9f * s, 15f * s, 11.2f * s, 20.5f * s, 12f * s)
                p.cubicTo(15f * s, 12.8f * s, 12.8f * s, 15f * s, 12f * s, 20.5f * s)
                p.cubicTo(11.2f * s, 15f * s, 9f * s, 12.8f * s, 3.5f * s, 12f * s)
                p.cubicTo(9f * s, 11.2f * s, 11.2f * s, 9f * s, 12f * s, 3.5f * s)
                p.close()
                drawPath(p, color, style = line)
            }
            Glyph.SETTINGS -> {
                drawCircle(color, radius = 3.3f * s, center = o(12f, 12f), style = line)
                for (i in 0 until 8) {
                    val a = i * Math.PI / 4
                    val c = cos(a).toFloat()
                    val n = sin(a).toFloat()
                    seg(12f + 6.2f * c, 12f + 6.2f * n, 12f + 8.6f * c, 12f + 8.6f * n)
                }
            }
            Glyph.POWER -> {
                seg(12f, 3.5f, 12f, 11f)
                drawArc(
                    color, -60f, 300f, false, o(4.2f, 4.7f), Size(15.6f * s, 15.6f * s), style = line
                )
            }
        }
    }
}

/** Въпрос преди изход - да не се затвори приложението от случайно натискане. */
@Composable
fun ExitDialog(onConfirm: () -> Unit, onDismiss: () -> Unit) {
    val stay = remember { FocusRequester() }
    LaunchedEffect(Unit) { stay.tryRequest() }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            Modifier.width(340.d).clip(RoundedCornerShape(20.d)).background(C.bg2)
                .border(1.d, C.line, RoundedCornerShape(20.d)).padding(horizontal = 24.d, vertical = 22.d),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                "Сигурни ли сте, че искате да излезете?",
                color = C.text, fontSize = 17.t, fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center, lineHeight = 23.t
            )
            Spacer(Modifier.height(18.d))
            Row(horizontalArrangement = Arrangement.spacedBy(10.d)) {
                PrimaryButton("Да", onConfirm, primary = false)
                PrimaryButton("Не", onDismiss, focusRequester = stay)
            }
        }
    }
}

private tailrec fun Context.activity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.activity()
    else -> null
}

/**
 * Спира всичко: връзката за поток и торент процеса (с изтриване на свалените файлове), малкия сървър за
 * настройки, после затваря екрана и накрая и самия процес - така паметта се освобождава докрай.
 */
fun stopApp(ctx: Context) {
    val streaming = Graph.stream.ui.stage != Stage.IDLE
    Graph.stream.close()
    Graph.config.stop()
    ctx.activity()?.finishAndRemoveTask()
    // При активен поток торент процесът се убива и файловете се трият ~2 секунди след затварянето.
    Graph.scope.launch {
        delay(if (streaming) 2600L else 300L)
        Process.killProcess(Process.myPid())
    }
}
