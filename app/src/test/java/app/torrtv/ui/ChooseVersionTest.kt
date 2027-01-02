package app.torrtv.ui

import android.app.Application
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import app.torrtv.data.*
import app.torrtv.data.torrents.TorrentResult
import app.torrtv.state.DetailState
import app.torrtv.state.Graph
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.LooperMode

/** „Избери версия“: при филм води в карето „Откъде да гледаш?“, при сериал отваря избора за епизода. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class, qualifiers = "w960dp-h540dp-land")
@LooperMode(LooperMode.Mode.PAUSED)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@OptIn(ExperimentalTestApi::class)
class ChooseVersionTest {
    @get:Rule val ui = createComposeRule()
    @Before fun setup() { Graph.app = ApplicationProvider.getApplicationContext() }

    private fun state(tv: Boolean): DetailState {
        val st = DetailState(if (tv) MediaType.TV else MediaType.MOVIE, 100)
        st.javaClass.getDeclaredField("torrentsRequested").apply { isAccessible = true }.setBoolean(st, true)
        val media = Media(100, if (tv) MediaType.TV else MediaType.MOVIE, "Хоризонт", "Horizon", "Описание.", null, null, "2026", 7.8, 900, listOf(878), "en")
        st.detail = Detail(media, "Horizon", "", 110, listOf(Genre(878, "Фантастика")), "tt1", emptyList(),
            if (tv) listOf(SeasonInfo(1, "Сезон 1", 3)) else emptyList(), "", false)
        if (tv) {
            st.season = 1; st.episode = 2
            st.episodes = (1..3).map { Episode(it, "Епизод $it", "", null, "2024-03-0$it", 40) }
        }
        st.torrents = listOf(TorrentResult("Horizon.2026.1080p.WEB-DL", "magnet:?xt=1", "h1", 50, 5, 2_000_000_000, "YTS", "1080p", emptyList(), false))
        return st
    }

    @Test fun forAMovieItGoesToTheSourcesCard() {
        val st = state(false)
        ui.setContent { TorrTheme { DetailScreen(st, {}, { _, _ -> }, onBack = {}) } }
        ui.onNodeWithText("Избери версия", substring = true).performClick()
        ui.mainClock.advanceTimeBy(500)
        ui.onNodeWithText("Торенти", substring = true).assertIsFocused()
        ui.onNodeWithText("Откъде да гледаш?").assertExists()
    }

    @Test fun forASeriesItOpensTheChoiceForTheEpisode() {
        val st = state(true)
        ui.setContent { TorrTheme { DetailScreen(st, {}, { _, _ -> }, onBack = {}) } }
        ui.onNodeWithText("Избери версия", substring = true).performClick()
        ui.mainClock.advanceTimeBy(500)
        ui.onNodeWithText("Сезон 1 · Епизод 2", substring = true).assertExists()
    }
}
