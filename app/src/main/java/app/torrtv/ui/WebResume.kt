package app.torrtv.ui

import android.content.Context
import android.widget.Toast
import androidx.compose.runtime.snapshotFlow
import app.torrtv.state.DetailState
import app.torrtv.state.Library
import app.torrtv.web.WebPlay
import app.torrtv.web.WebSources
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/**
 * „Продължи гледане“ от уеб сайт: отваря същата страница (или същия сайт и плеър, когато адресите му се взимат
 * наново) и видеото тръгва от запазеното място - в плеъра на сайта или във вградения.
 */
object WebResume {

    /** Отговорът „сайтът го няма“ за изчакването по-долу. */
    private val none = WebSources.Source("", "")

    suspend fun open(ctx: Context, st: DetailState, pr: Library.Progress) {
        val w = pr.web ?: return
        st.webResume = pr
        val req = st.webRequest()
        WebSources.source(w)?.let { s ->
            WebPlay.open(ctx, listOf(s) + st.webSources().filter { it.key != s.key }, 0, req)
            return
        }
        st.ensureWeb()
        Toast.makeText(ctx, "Търся пак „${w.host}“…", Toast.LENGTH_SHORT).show()
        // Всеки сайт се показва, щом отговори: не се чака най-бавният.
        val found = withTimeoutOrNull(90_000) {
            snapshotFlow {
                st.webSources().firstOrNull { WebSources.matches(w, it) } ?: if (st.webLoading) null else none
            }.filterNotNull().first()
        }
        if (found != null && found !== none) {
            val list = st.webSources()
            WebPlay.open(ctx, list, list.indexOfFirst { it.key == found.key }.coerceAtLeast(0), st.webRequest())
            return
        }
        st.selectedPane = if (w.originalPlayer) "bg" else "web"
        Toast.makeText(ctx, "„${w.host}“ не отговори. Избери друг сайт - ще продължи от ${Library.fmt(pr.posMs)}.", Toast.LENGTH_LONG).show()
    }
}
