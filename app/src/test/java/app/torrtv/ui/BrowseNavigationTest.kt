package app.torrtv.ui

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.AndroidComposeTestRule
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import app.torrtv.data.*
import app.torrtv.state.BrowseState
import app.torrtv.state.Graph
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

/** Филми / Сериали: зареждане без „Зареди още“, Назад към жанровете и няколко жанра наведнъж. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class, qualifiers = "w960dp-h540dp-land")
@LooperMode(LooperMode.Mode.PAUSED)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@OptIn(ExperimentalTestApi::class)
class BrowseNavigationTest {
    @get:Rule val ui = createComposeRule()
    @Before fun setup() { Graph.app = ApplicationProvider.getApplicationContext() }

    private fun card(n: Int) = Media(n, MediaType.MOVIE, "Movie $n", "Movie $n", "", null, null, "2020", 7.0, 20, emptyList(), "en")

    private fun back() {
        @Suppress("UNCHECKED_CAST")
        val act = (ui as AndroidComposeTestRule<*, *>).activity as ComponentActivity
        ui.runOnUiThread { act.onBackPressedDispatcher.onBackPressed() }
        ui.waitForIdle()
    }

    /** Като „БГ аудио“: някои зареждания не носят нищо ново. Списъкът пак се пълни сам, без натискане. */
    @Test fun theGridKeepsLoadingUntilTheScreenIsFullEvenAfterEmptyBatches() {
        var calls = 0
        val found = ArrayList<Media>()
        var next = 1
        val paged = Paged<Media>(500, { page ->
            calls++
            // Първото дава 1 заглавие, после редуват празно и 5 нови.
            if (page == 1) found.add(card(next++)) else if (page % 2 == 1) repeat(5) { found.add(card(next++)) }
            Page(found.toList(), page, 40)
        }) { it.key }
        ui.setContent { TorrTheme { PosterGrid(paged, LazyGridState(), { null }, {}, {}) } }
        ui.waitUntil(10_000) { paged.items.size >= 30 }
        ui.waitForIdle()
        assertTrue("зареди сам до пълен екран: ${paged.items.size}", paged.items.size >= 30)
        assertFalse(paged.exhausted)
        // Не тегли без край: спира, щом екранът е пълен (и има запас отдолу).
        val now = calls
        ui.mainClock.advanceTimeBy(3_000)
        ui.waitForIdle()
        assertEquals(now, calls)
    }

    /** Източник, който не дава нищо ново: три опита и спира (остава „Зареди още“). */
    @Test fun anEmptySourceStopsAfterThreeTries() {
        var calls = 0
        val paged = Paged<Media>(500, { page -> calls++; Page(listOf(card(1)), page, 40) }) { it.key }
        ui.setContent { TorrTheme { PosterGrid(paged, LazyGridState(), { null }, {}, {}) } }
        ui.waitUntil(5_000) { calls >= 4 }
        ui.waitForIdle()
        ui.mainClock.advanceTimeBy(3_000)
        ui.waitForIdle()
        assertEquals("първото + 3 опита", 4, calls)
        ui.onNodeWithText("Зареди още").assertExists()
    }

    @Test fun backFromThePostersGoesToTheGenresAndTheSecondBackLeaves() {
        val st = BrowseState(MediaType.MOVIE)
        val cards = (1..40).map { card(it) }
        st.paged = Paged(100, { Page(cards, 1, 1) }) { it.key }
        var left = 0
        ui.setContent {
            TorrTheme {
                BackHandler { left++ } // в приложението: Назад → Начало
                BrowseScreen(st) {}
            }
        }
        ui.waitUntil(5_000) { st.paged.items.size == 40 }
        val poster = ui.onNodeWithContentDescription("Movie 8 · 2020")
        poster.performSemanticsAction(SemanticsActions.RequestFocus)
        poster.assertIsFocused()
        back()
        ui.onNodeWithText("Всички").assertIsFocused()
        ui.runOnIdle { assertEquals(0, left); assertEquals(0, st.gridState.firstVisibleItemIndex) }
        back()
        ui.runOnIdle { assertEquals(1, left) }
    }

    @Test fun genresCombine() {
        val st = BrowseState(MediaType.MOVIE)
        ui.setContent { TorrTheme { BrowseScreen(st) {} } }
        ui.onNodeWithText("Екшън").performClick()
        ui.onNodeWithText("Комедия").performClick()
        ui.runOnIdle { assertEquals(listOf(28, 35), st.genres) }
        ui.onNodeWithText("Екшън + Комедия").assertExists()
        ui.onNodeWithText("✓ Екшън").assertExists()
        // Повторно натискане маха жанра; „Всички“ маха всички.
        ui.onNodeWithText("✓ Екшън").performClick()
        ui.runOnIdle { assertEquals(listOf(35), st.genres) }
        ui.onNodeWithText("Всички").performClick()
        ui.runOnIdle { assertTrue(st.genres.isEmpty()) }
    }
}

/** Търсачката: пише се с клавиатурата на бокса; тази на екрана е скрита, докато не се поиска. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class, qualifiers = "w960dp-h540dp-land")
@LooperMode(LooperMode.Mode.PAUSED)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@OptIn(ExperimentalTestApi::class)
class SearchScreenTest {
    @get:Rule val ui = createComposeRule()
    @Before fun setup() { Graph.app = ApplicationProvider.getApplicationContext() }

    @Test fun anEmptySearchStartsTypingInTheFieldAndDownLeavesIt() {
        val st = app.torrtv.state.SearchState()
        ui.setContent { TorrTheme { SearchScreen(st) {} } }
        ui.mainClock.advanceTimeBy(500)
        val input = ui.onNode(hasSetTextAction())
        input.assertIsFocused()
        input.performTextInput("хоризонт")
        ui.runOnIdle { assertEquals("хоризонт", st.query) }
        input.performKeyInput { pressKey(androidx.compose.ui.input.key.Key.DirectionDown) }
        input.assertIsNotFocused()
        ui.onNodeWithText("Клавиатура на екрана", substring = true).assertExists()
        ui.onNodeWithText("Скрий клавиатурата").assertDoesNotExist()
    }

    @Test fun theScreenKeyboardShowsOnlyWhenAsked() {
        val st = app.torrtv.state.SearchState()
        ui.setContent { TorrTheme { SearchScreen(st) {} } }
        ui.onNodeWithText("Клавиатура на екрана", substring = true).performClick()
        ui.onNodeWithText("Скрий клавиатурата").assertExists()
        ui.onNodeWithText("Скрий клавиатурата").performClick()
        ui.onNodeWithText("Скрий клавиатурата").assertDoesNotExist()
    }

    @Test fun clearEmptiesTheField() {
        val st = app.torrtv.state.SearchState()
        st.onQuery("хоризонт")
        ui.setContent { TorrTheme { SearchScreen(st) {} } }
        ui.onNodeWithText("Изчисти", substring = true).performClick()
        ui.runOnIdle { assertEquals("", st.query) }
        ui.onNodeWithText("Изчисти", substring = true).assertDoesNotExist()
    }
}
