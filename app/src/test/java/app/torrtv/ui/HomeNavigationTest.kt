package app.torrtv.ui

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.AndroidComposeTestRule
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import app.torrtv.data.*
import app.torrtv.state.Graph
import app.torrtv.state.HomeState
import app.torrtv.state.Paged
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.LooperMode

/** Начало: редът застава на едно място, бутоните горе не пречат на редовете, Назад качва най-горе. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class, qualifiers = "w960dp-h540dp-land")
@LooperMode(LooperMode.Mode.PAUSED)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@OptIn(ExperimentalTestApi::class)
class HomeNavigationTest {
    @get:Rule val ui = createComposeRule()
    @Before fun setup() { Graph.app = ApplicationProvider.getApplicationContext() }

    private val picksMovies = "Избор на седмицата · Филми"
    private val picksTv = "Избор на седмицата · Сериали"
    private val trend = "В тренда тази седмица"

    private fun media(n: Int, title: String, tv: Boolean = false) = Media(
        n, if (tv) MediaType.TV else MediaType.MOVIE, title, title,
        "Когато последният сигнал от колонията угасва, малък екип тръгва към края на познатия космос, за да разбере какво е останало там.",
        null, null, "2024", 7.5, 300, listOf(28, 35), "en"
    )

    /** Начало с измислени редове, без мрежа. */
    private fun fakeHome(): HomeState {
        val home = HomeState()
        val fetch = Paged::class.java.getDeclaredField("fetch").apply { isAccessible = true }
        home.rows.forEachIndexed { ri, row ->
            val list = (1..12).map { media(ri * 100 + it, "Ред $ri филм $it") }
            val f: suspend (Int) -> Page<Media> = { Page(list, 1, 1) }
            fetch.set(row.data, f)
        }
        home.picks.forEachIndexed { pi, row -> row.items.addAll((1..10).map { media(5000 + pi * 100 + it, "Избор $pi-$it", tv = pi == 1) }) }
        return home
    }

    private fun show(home: HomeState, onBackAtTop: () -> Unit = {}, onOpen: (Media) -> Unit = {}) {
        ui.setContent {
            TorrTheme {
                // Като в приложението: Назад на самото Начало (тук - броене) е преди екрана.
                BackHandler { onBackAtTop() }
                Box(Modifier.fillMaxSize()) { HomeScreen(home, onOpen, {}) }
            }
        }
        ui.waitUntil(5_000) { home.rows[0].data.items.isNotEmpty() }
        ui.waitForIdle()
    }

    private fun press(key: Key) {
        ui.onNode(isFocused()).performKeyInput { pressKey(key) }
        ui.waitForIdle()
    }

    private fun back() {
        val act = (ui as AndroidComposeTestRule<*, *>).activity as ComponentActivity
        ui.runOnUiThread { act.onBackPressedDispatcher.onBackPressed() }
        ui.waitForIdle()
    }

    private fun top(text: String) = ui.onNodeWithText(text).getBoundsInRoot().top.value

    @Test fun eachRowStandsInTheSamePlaceAndTheRowAboveLeavesWhole() {
        val home = fakeHome()
        show(home)
        ui.onNodeWithText("▶  Гледай").assertIsFocused()
        val atTop = top(picksMovies)
        press(Key.DirectionDown)
        ui.onNodeWithContentDescription("Избор 0-1 · 2024").assertIsFocused()
        val place = top(picksMovies)
        assertTrue("без бутоните редовете са по-нагоре: $atTop -> $place", place < atTop - 30)
        press(Key.DirectionDown)
        assertEquals(place, top(picksTv), 0.5f)
        gone(picksMovies, "Избор 0-1 · 2024")
        press(Key.DirectionDown)
        assertEquals(place, top(trend), 0.5f)
        gone(picksTv, "Избор 1-1 · 2024")
        // И по-надолу - пак на същото място.
        press(Key.DirectionDown)
        assertEquals(place, top("Популярни филми"), 0.5f)
        gone(trend, "Ред 0 филм 1 · 2024")
    }

    /** От реда отгоре не се вижда нищо - нито заглавието, нито парче от плакатите. */
    private fun gone(title: String, poster: String) {
        ui.onAllNodesWithText(title).fetchSemanticsNodes().forEach { n ->
            assertTrue("$title се вижда", n.boundsInWindow.let { it.width <= 0f || it.height <= 0f })
        }
        ui.onAllNodesWithContentDescription(poster).fetchSemanticsNodes().forEach { n ->
            assertTrue("$poster се вижда", n.boundsInWindow.let { it.width <= 0f || it.height <= 0f })
        }
    }

    @Test fun upFromTheFirstRowGoesToWatchAndTheButtonsComeBack() {
        val home = fakeHome()
        show(home)
        val atTop = top(picksMovies)
        press(Key.DirectionDown)
        repeat(4) { press(Key.DirectionRight) }
        ui.onNodeWithContentDescription("Избор 0-5 · 2024").assertIsFocused()
        press(Key.DirectionUp)
        // Винаги „Гледай“, не „Любими“, колкото и вдясно да е бил плакатът.
        ui.onNodeWithText("▶  Гледай").assertIsFocused()
        assertEquals(atTop, top(picksMovies), 0.5f)
    }

    @Test fun backFromTheRowsGoesToTheTopAndTheNextBackIsAsBefore() {
        val home = fakeHome()
        var exits = 0
        show(home, onBackAtTop = { exits++ })
        repeat(3) { press(Key.DirectionDown) }
        repeat(3) { press(Key.DirectionRight) }
        ui.onNodeWithContentDescription("Ред 0 филм 4 · 2024").assertIsFocused()
        back()
        ui.onNodeWithText("▶  Гледай").assertIsFocused()
        ui.runOnIdle {
            assertEquals(0, home.listState.firstVisibleItemIndex)
            assertEquals(0, home.listState.firstVisibleItemScrollOffset)
            assertEquals("редовете пак от първия плакат", 0, home.rows[0].listState.firstVisibleItemIndex)
        }
        assertEquals(0, exits)
        ui.onNodeWithText(picksMovies).assertExists()
        // Горе Назад прави каквото и досега (в приложението - пита за изход).
        back()
        assertEquals(1, exits)
    }

    @Test fun returningFromATitleKeepsTheRowInItsPlace() {
        val home = fakeHome()
        val details = mutableStateOf(false)
        ui.setContent {
            TorrTheme {
                if (details.value) PrimaryButton("Назад", { details.value = false })
                else Box(Modifier.fillMaxSize()) { HomeScreen(home, { details.value = true }, {}) }
            }
        }
        ui.waitUntil(5_000) { home.rows[0].data.items.isNotEmpty() }
        ui.waitForIdle()
        repeat(3) { press(Key.DirectionDown) }
        press(Key.DirectionRight)
        val place = top(trend)
        press(Key.Enter)
        ui.onNodeWithText("Назад").performClick()
        ui.waitForIdle()
        ui.onNodeWithContentDescription("Ред 0 филм 2 · 2024").assertIsFocused()
        assertEquals(place, top(trend), 0.5f)
        // Отворено с „Гледай“ горе: при връщане фокусът пак е на „Гледай“.
        repeat(3) { press(Key.DirectionUp) }
        ui.onNodeWithText("▶  Гледай").assertIsFocused()
        press(Key.Enter)
        ui.onNodeWithText("Назад").performClick()
        ui.waitForIdle()
        ui.onNodeWithText("▶  Гледай").assertIsFocused()
    }
}
