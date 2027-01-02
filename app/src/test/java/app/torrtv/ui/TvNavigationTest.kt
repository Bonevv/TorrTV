package app.torrtv.ui

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import app.torrtv.data.*
import app.torrtv.state.Graph
import app.torrtv.state.Paged
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[28],application=Application::class,qualifiers="w960dp-h540dp-land")
@LooperMode(LooperMode.Mode.PAUSED)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@OptIn(ExperimentalTestApi::class)
class TvNavigationTest {
    @get:Rule val ui=createComposeRule()
    @Before fun setup(){Graph.app=ApplicationProvider.getApplicationContext()}

    @Test fun remoteOkActivatesOnceAndDownMovesToTheNextButton() {
        var clicked=0
        ui.setContent{TorrTheme{Column{
            PrimaryButton("Първи",{clicked++})
            PrimaryButton("Втори",{})
        }}}
        val first=ui.onNodeWithText("Първи")
        first.performSemanticsAction(SemanticsActions.RequestFocus)
        first.performKeyInput{pressKey(Key.DirectionCenter)}
        ui.runOnIdle{assertEquals(1,clicked)}
        first.performKeyInput{pressKey(Key.DirectionDown)}
        ui.onNodeWithText("Втори").assertIsFocused()
    }

    @Test fun returningFromDetailsRestoresTheSamePosterAndScrollPosition() {
        val details=mutableStateOf(false);val focus=mutableStateOf<String?>(null)
        val state=LazyGridState()
        val cards=(1..40).map{n->Media(n,MediaType.MOVIE,"Movie $n","Movie $n","",null,null,"2020",7.0,20,emptyList(),"en")}
        val paged=Paged<Media>(100,{Page(cards,1,1)}){it.key}
        ui.setContent{TorrTheme{
            if(details.value)PrimaryButton("Назад",{details.value=false})
            else PosterGrid(paged,state,{focus.value},{focus.value=it},{details.value=true})
        }}
        ui.waitUntil{paged.items.size==40}
        ui.onNodeWithContentDescription("Movie 2 · 2020").performSemanticsAction(SemanticsActions.RequestFocus)
        ui.onNodeWithContentDescription("Movie 2 · 2020").performKeyInput{pressKey(Key.Enter)}
        ui.onNodeWithText("Назад").assertExists().performClick()
        ui.onNodeWithContentDescription("Movie 2 · 2020").assertIsFocused()
        ui.runOnIdle{assertEquals(0,state.firstVisibleItemIndex)}
    }

    /** Като в приложението: Начало е под менюто (банерът е до горния ръб), менюто е отгоре. */
    private fun homeUnderMenu(withFix: Boolean): FocusRequester {
        val tabFocus = List(8) { FocusRequester() }
        val homeFocus = FocusRequester()
        ui.setContent{TorrTheme{Box(Modifier.fillMaxSize()){
            Box(Modifier.fillMaxSize().underNav(tabFocus[0])){
                Column{
                    Spacer(Modifier.height(120.d))
                    PrimaryButton("Гледай",{},focusRequester=homeFocus)
                    PrimaryButton("Любими",{})
                }
            }
            TopNav(selected=0,settingsTab=6,onSelect={},focus=tabFocus,updateReady=false,onExit={},
                onDown=if(withFix)({runCatching{homeFocus.requestFocus()}.isSuccess})else null)
        }}}
        return homeFocus
    }

    @Test fun downFromTheMenuReachesTheHomeBanner() {
        homeUnderMenu(withFix=true)
        ui.onNodeWithText("Филми").performSemanticsAction(SemanticsActions.RequestFocus)
        ui.onNodeWithText("Филми").performKeyInput{pressKey(Key.DirectionDown)}
        ui.onNodeWithText("Гледай").assertIsFocused()
        // Нагоре от банера - в менюто (на „Начало“), и пак надолу - обратно на „Гледай“.
        ui.onNodeWithText("Гледай").performKeyInput{pressKey(Key.DirectionUp)}
        ui.onNodeWithText("Начало").assertIsFocused()
        ui.onNodeWithText("Начало").performKeyInput{pressKey(Key.DirectionRight)}
        ui.onNodeWithText("Филми").assertIsFocused()
        ui.onNodeWithText("Филми").performKeyInput{pressKey(Key.DirectionDown)}
        ui.onNodeWithText("Гледай").assertIsFocused()
    }
}
