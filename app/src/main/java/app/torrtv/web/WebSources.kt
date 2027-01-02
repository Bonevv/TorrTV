package app.torrtv.web

import app.torrtv.core.Prefs

/**
 * Уеб сайтове, от които може да се гледа, когато торентът няма сийдъри. Всеки адрес е шаблон:
 *   {tmdb} - номер от TMDB, {imdb} - номер от IMDb (tt1234567), {season} и {episode} - за сериали.
 * Основният е първи, останалите са резервни. Могат да се сменят от страницата за телефона (порт 62000).
 */
object WebSources {

    // Взети от проекта tvsites. Videasy е махнат: затвори на 15.09.2026.
    // От VidRock нататък: живите плеъри от списъка на Cineshine (проверени на 02.01.2027).
    val defaultMovie = listOf(
        "https://vidsrc.sh/embed/movie/{tmdb}",
        "https://vidcore.org/embed/movie/{tmdb}",
        "https://vidlink.pro/movie/{tmdb}",
        "https://vidspark.to/movie/{tmdb}",
        "https://vidsrc.me/embed/movie/{tmdb}",
        "https://vsembed.ru/embed/movie/{tmdb}",
        "https://yapgrid.com/embed/movie/{tmdb}",
        "https://embedwave.cc/embed/movie/{tmdb}",
        "https://embed.vidrift.net/embed/movie/{tmdb}",
        "https://cinesrc.st/embed/movie/{tmdb}",
        "https://vidfast.to/embed/movie/{tmdb}",
        "https://stellar.rip/en/watch/embed/movie/{tmdb}",
        "https://flix.screenscape.me/embed?tmdb={tmdb}&type=movie",
        "https://vidy.st/movie/{tmdb}",
        "https://primesrc.me/embed/movie?tmdb={tmdb}",
        "https://autoembed.me/movie/tmdb/{tmdb}",
        "https://player.embedheaven.st/movie/{tmdb}",
        "https://streamdata.vaplayer.ru/api.php?tmdb={tmdb}&type=movie",
        "https://vidrock.to/movie/{tmdb}",
        "https://vidstuck.cc/embed/movie/{tmdb}",
        "https://player.vidzee.wtf/embed/movie/{tmdb}",
        "https://vaplayer.ru/embed/movie/{tmdb}",
        "https://vidlux.site/embed/movie/{tmdb}",
        "https://vidfast.vc/movie/{tmdb}",
        "https://vixsrc.to/movie/{tmdb}",
        "https://vidnest.org/movie/{tmdb}",
        "https://vidapi.site/embed/movie/{tmdb}",
        "https://mapple.fun/watch/movie/{tmdb}",
        "https://e.pee.st/movie/{tmdb}",
        "https://multiembed.mov/?video_id={tmdb}&tmdb=1",
        "https://www.viduki.net/1/movie/{tmdb}"
    )

    val defaultTv = listOf(
        "https://vidsrc.sh/embed/tv/{tmdb}/{season}/{episode}",
        "https://vidcore.org/embed/tv/{tmdb}/{season}/{episode}",
        "https://vidlink.pro/tv/{tmdb}/{season}/{episode}",
        "https://vidspark.to/tv/{tmdb}/{season}/{episode}",
        "https://vidsrc.me/embed/tv/{tmdb}/{season}/{episode}",
        "https://vsembed.ru/embed/tv/{tmdb}/{season}/{episode}",
        "https://yapgrid.com/embed/tv/{tmdb}/{season}/{episode}",
        "https://embedwave.cc/embed/tv/{tmdb}/{season}/{episode}",
        "https://embed.vidrift.net/embed/tv/{tmdb}/{season}/{episode}",
        "https://cinesrc.st/embed/tv/{tmdb}?s={season}&e={episode}",
        "https://vidfast.to/embed/tv/{tmdb}/{season}/{episode}",
        "https://stellar.rip/en/watch/embed/tv/{tmdb}-{season}-{episode}",
        "https://flix.screenscape.me/embed?tmdb={tmdb}&type=tv&s={season}&e={episode}",
        "https://vidy.st/tv/{tmdb}/{season}/{episode}",
        "https://primesrc.me/embed/tv?tmdb={tmdb}&season={season}&episode={episode}",
        "https://autoembed.me/tv/tmdb/{tmdb}-{season}-{episode}",
        "https://player.embedheaven.st/tv/{tmdb}/{season}/{episode}",
        "https://streamdata.vaplayer.ru/api.php?tmdb={tmdb}&type=tv&season={season}&episode={episode}",
        "https://vidrock.to/tv/{tmdb}/{season}/{episode}",
        "https://vidstuck.cc/embed/tv/{tmdb}/{season}/{episode}",
        "https://player.vidzee.wtf/embed/tv/{tmdb}/{season}/{episode}",
        "https://vaplayer.ru/embed/tv/{tmdb}/{season}/{episode}",
        "https://vidlux.site/embed/tv/{tmdb}/{season}/{episode}",
        "https://vidfast.vc/tv/{tmdb}/{season}/{episode}",
        "https://vixsrc.to/tv/{tmdb}/{season}/{episode}",
        "https://vidnest.org/tv/{tmdb}/{season}/{episode}",
        "https://vidapi.site/embed/tv/{tmdb}/{season}/{episode}",
        "https://mapple.fun/watch/tv/{tmdb}-{season}-{episode}",
        "https://e.pee.st/tv/{tmdb}/{season}/{episode}",
        "https://multiembed.mov/?video_id={tmdb}&tmdb=1&s={season}&e={episode}",
        "https://www.viduki.net/1/tv/{tmdb}/{season}/{episode}"
    )

    /** Един ред - един шаблон; празните редове и коментарите (#) се прескачат. */
    fun parse(text: String): List<String> =
        text.lines().map { it.trim() }.filter { it.startsWith("http") && !it.startsWith("#") }

    fun templates(prefs: Prefs, tv: Boolean): List<String> {
        val custom = parse(if (tv) prefs.webTvSrc else prefs.webMovieSrc)
        return custom.ifEmpty { if (tv) defaultTv else defaultMovie }
    }

    class Source(val host: String, val url: String, val bgAudio: Boolean = false,
        val direct: Boolean = false, val headers: Map<String,String> = emptyMap(), val release: String = "",
        val playerOnly: Boolean = false, val discoveryPage: String = "", val originalPlayer: Boolean = false,
        val player: String = "") {
        val key: String get() = url.ifBlank { discoveryPage }
        val summary:String get()=listOf(
            if(bgAudio)"БГ аудио" else "Аудио: непотвърдено",
            if(originalPlayer)"Плеър на сайта" else if(direct)"Директно видео" else "Уеб плеър",
            player
        ).filter{it.isNotBlank()}.joinToString(" · ")
        /** Името в менюто на плеъра: сайтът и, ако сайтът има няколко плеъра, кой е този. */
        val label:String get()=if(player.isBlank())host else "$host · $player"
    }

    /** Шаблоните без изключените от Настройки сайтове (те не се пипат в списъка от профила). */
    fun activeTemplates(prefs: Prefs, tv: Boolean): List<String> = templates(prefs, tv).filter { WebHealth.isOn(hostOf(it)) }

    /**
     * Готовите адреси; шаблон, който иска {imdb} без да го имаме, се прескача. Изключените сайтове ги няма;
     * работещите са първи (и този, на който заглавието е тръгнало последно), мъртвите - последни.
     */
    fun sources(prefs: Prefs, tv: Boolean, tmdb: Int, imdb: String?, season: Int, episode: Int): List<Source> {
        val out = ArrayList<Source>()
        for (t in activeTemplates(prefs, tv)) {
            if (t.contains("{imdb}") && imdb.isNullOrBlank()) continue
            val url = t.replace("{tmdb}", tmdb.toString())
                .replace("{imdb}", imdb.orEmpty())
                .replace("{season}", season.toString())
                .replace("{episode}", episode.toString())
            if (!WebApiClient.isApi(url)) out.add(Source(hostOf(url), url))
        }
        return WebHealth.ordered(out.distinctBy { it.url }, WebHealth.titleKey(tv, tmdb))
    }

    /** Къде се гледа - за „Продължи гледане“ (виж [app.torrtv.data.WebPoint]). */
    fun point(s: Source): app.torrtv.data.WebPoint {
        val lookup = s.direct || s.playerOnly || s.originalPlayer || s.discoveryPage.isNotBlank() || s.bgAudio ||
            s.headers.isNotEmpty() || s.release.isNotBlank() || s.url.isBlank()
        return app.torrtv.data.WebPoint(s.host, if (lookup) s.discoveryPage.ifBlank { s.url } else s.url, s.player, lookup, s.playerOnly, s.originalPlayer)
    }

    /** Същото място ли е: същата страница, а при сайтовете с нови адреси - същият сайт и плеър. */
    fun matches(w: app.torrtv.data.WebPoint, s: Source): Boolean =
        if (!w.lookup) s.url == w.page else s.host == w.host && s.player == w.player && s.originalPlayer == w.originalPlayer

    /** Страницата наново (само когато адресът не изтича). */
    fun source(w: app.torrtv.data.WebPoint): Source? = if (w.lookup || w.page.isBlank()) null else Source(w.host, w.page)

    fun hostOf(url: String): String =
        try {
            (java.net.URI(url).host ?: url).removePrefix("www.")
        } catch (_: Exception) {
            url
        }
}
