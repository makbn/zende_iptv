package com.zende.androidtv.ui

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.zende.androidtv.api.ChannelApi
import com.zende.androidtv.api.SearchApi
import com.zende.androidtv.api.SeriesApi
import com.zende.androidtv.api.MovieApi
import com.zende.androidtv.api.SettingsApi
import com.zende.androidtv.api.UserApi
import com.zende.androidtv.api.ZendeApiFactory
import com.zende.androidtv.model.AuthState
import com.zende.androidtv.model.CatalogFilters
import com.zende.androidtv.model.CatalogResponse
import com.zende.androidtv.model.Channel
import com.zende.androidtv.model.Destination
import com.zende.androidtv.model.GuideRow
import com.zende.androidtv.model.HomeShelves
import com.zende.androidtv.model.PairSession
import com.zende.androidtv.model.PreferredGuideChannel
import com.zende.androidtv.model.Recording
import com.zende.androidtv.model.MediaMetadata
import com.zende.androidtv.model.SeriesEpisode
import com.zende.androidtv.model.SeriesInfo
import com.zende.androidtv.model.MovieInfo
import com.zende.androidtv.model.StreamSessionMeta
import com.zende.androidtv.ui.player.PlaybackReady
import com.zende.androidtv.model.StreamSessionRequest
import com.zende.androidtv.model.User
import com.zende.androidtv.ui.player.PlaybackEpisodeRef
import com.zende.androidtv.ui.player.PlaybackHandoff
import com.zende.androidtv.ui.player.PlaybackLaunch
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class PlaybackRequest(
    val title: String,
    val url: String,
    val contentType: String,
    val token: String?,
    val cookies: String?,
    val launch: PlaybackLaunch? = null,
)

data class ZendeUiState(
    val booting: Boolean = true,
    val refreshing: Boolean = false,
    val auth: AuthState? = null,
    val destination: Destination = Destination.Home,
    val pair: PairSession? = null,
    val loginBusy: Boolean = false,
    val home: HomeShelves = HomeShelves(),
    val history: List<Channel> = emptyList(),
    val catalog: CatalogResponse = CatalogResponse(),
    val filters: CatalogFilters = CatalogFilters(),
    val favorites: List<Channel> = emptyList(),
    val guide: List<GuideRow> = emptyList(),
    val guideLoading: Boolean = false,
    val multiOpen: Boolean = false,
    val multiResults: List<Channel> = emptyList(),
    val multiBoard: List<Channel>? = null,
    val recordings: List<Recording> = emptyList(),
    val searchResults: List<Channel> = emptyList(),
    val searchOpen: Boolean = false,
    val settingsOpen: Boolean = false,
    val seriesChannel: Channel? = null,
    val seriesInfo: SeriesInfo? = null,
    val seriesLoading: Boolean = false,
    val seriesError: String? = null,
    val selectedSeason: String? = null,
    val movieChannel: Channel? = null,
    val movieInfo: MovieInfo? = null,
    val movieLoading: Boolean = false,
    val movieError: String? = null,
    val internalDownloadConfigured: Boolean = false,
    val shareChannel: Channel? = null,
    val serverUrl: String = "",
    val message: String? = null,
) {
    val signedIn: Boolean get() = auth?.let { !it.authEnabled || it.user != null } == true
    val user: User? get() = auth?.user
    val favoriteUrls: Set<String> get() = favorites.mapTo(linkedSetOf()) { it.url }
}

class ZendeViewModel(context: Context) : ViewModel() {
    private val factory = ZendeApiFactory(context)
    private val channels = ChannelApi(factory)
    private val user = UserApi(factory)
    private val search = SearchApi(factory)
    private val series = SeriesApi(factory)
    private val movies = MovieApi(factory)
    private val settings = SettingsApi(factory)
    private val mutableState = MutableStateFlow(ZendeUiState())
    val state = mutableState.asStateFlow()
    private val mutablePlayback = MutableSharedFlow<PlaybackRequest>()
    val playback = mutablePlayback.asSharedFlow()
    private var pairJob: Job? = null
    private var searchJob: Job? = null

    init {
        mutableState.update { it.copy(serverUrl = settings.serverUrl()) }
        bootstrap()
    }

    fun bootstrap() = viewModelScope.launch {
        mutableState.update { it.copy(booting = true, message = null) }
        runCatching { user.authState() }
            .onSuccess { auth ->
                mutableState.update { it.copy(booting = false, auth = auth) }
                if (!auth.authEnabled || auth.user != null) refreshEverything() else beginPairing()
            }
            .onFailure { error -> mutableState.update { it.copy(booting = false, message = error.readable()) } }
    }

    fun login(username: String, password: String) = viewModelScope.launch {
        mutableState.update { it.copy(loginBusy = true, message = null) }
        runCatching { user.login(username, password) }
            .onSuccess { response ->
                pairJob?.cancel()
                mutableState.update { it.copy(loginBusy = false, auth = AuthState(true, response.user), pair = null) }
                refreshEverything()
            }
            .onFailure { error -> mutableState.update { it.copy(loginBusy = false, message = error.readable()) } }
    }

    fun beginPairing() {
        pairJob?.cancel()
        pairJob = viewModelScope.launch {
            runCatching { user.createPair() }
                .onFailure { error -> mutableState.update { it.copy(message = error.readable()) } }
                .onSuccess { pair ->
                    mutableState.update { it.copy(pair = pair) }
                    while (true) {
                        delay(2_000)
                        val status = runCatching { user.pairStatus(pair.sessionId) }.getOrNull() ?: continue
                        when (status.status) {
                            "complete" -> {
                                user.savePairTokens(status)
                                mutableState.update { it.copy(auth = AuthState(true, status.user), pair = null, message = null) }
                                refreshEverything()
                                return@launch
                            }
                            "expired" -> { beginPairing(); return@launch }
                        }
                    }
                }
        }
    }

    fun navigate(destination: Destination) {
        mutableState.update {
            it.copy(
                destination = destination,
                multiOpen = false,
                multiBoard = null,
                settingsOpen = false,
                seriesChannel = null,
                seriesInfo = null,
                seriesLoading = false,
                seriesError = null,
                selectedSeason = null,
                movieChannel = null,
                movieInfo = null,
                movieLoading = false,
                movieError = null,
            )
        }
        when (destination) {
            Destination.Library -> loadCatalog()
            Destination.Favorites -> loadFavorites()
            Destination.Discover -> loadGuide()
            Destination.Recordings -> loadRecordings()
            Destination.Home -> Unit
        }
    }

    fun refreshEverything() = viewModelScope.launch {
        mutableState.update { it.copy(refreshing = true, message = null) }
        listOf(
            async { runCatching { channels.home() }.onSuccess { value -> mutableState.update { it.copy(home = value) } } },
            async { runCatching { user.history() }.onSuccess { value -> mutableState.update { it.copy(history = value) } } },
            async { runCatching { user.favorites() }.onSuccess { value -> mutableState.update { it.copy(favorites = value) } } },
            async { runCatching { channels.catalog() }.onSuccess { value -> mutableState.update { it.copy(catalog = value) } } },
            async { runCatching { user.recordings() }.onSuccess { value -> mutableState.update { it.copy(recordings = value.active + value.schedules + value.library) } } },
        ).awaitAll()
        if (mutableState.value.user?.role == "ADMIN") {
            runCatching { movies.downloadSettings() }.onSuccess { value ->
                mutableState.update { it.copy(internalDownloadConfigured = value.configured) }
            }
        } else mutableState.update { it.copy(internalDownloadConfigured = false) }
        mutableState.value.history.firstOrNull()?.let { hero ->
            runCatching { channels.heroMetadata(hero) }.getOrNull()?.let { metadata ->
                mutableState.update { state -> state.copy(history = state.history.mapIndexed { index, channel -> if (index == 0) channel.copy(homeMetadata = metadata) else channel }) }
            }
        }
        mutableState.update { it.copy(refreshing = false) }
    }

    fun setCatalogFilters(filters: CatalogFilters) {
        mutableState.update { it.copy(filters = filters) }
        loadCatalog()
    }

    fun loadCatalog() = viewModelScope.launch {
        mutableState.update { it.copy(refreshing = true) }
        runCatching { channels.catalog(mutableState.value.filters) }
            .onSuccess { result -> mutableState.update { it.copy(catalog = result, refreshing = false) } }
            .onFailure { error -> mutableState.update { it.copy(refreshing = false, message = error.readable()) } }
    }

    private var loadingMore = false
    /** Next catalog page (appended) when the grid focus nears the end of what is loaded. */
    fun loadMoreCatalog() {
        val s = mutableState.value
        if (loadingMore || s.catalog.channels.size >= s.catalog.total) return
        loadingMore = true
        viewModelScope.launch {
            runCatching { channels.catalog(s.filters, offset = s.catalog.channels.size) }
                .onSuccess { more -> mutableState.update { st -> st.copy(catalog = st.catalog.copy(channels = st.catalog.channels + more.channels)) } }
            loadingMore = false
        }
    }

    fun loadFavorites() = viewModelScope.launch {
        runCatching { user.favorites() }.onSuccess { value -> mutableState.update { it.copy(favorites = value) } }
    }

    fun loadGuide(query: String = "") = viewModelScope.launch {
        // Same request as the Samsung app: no preferred list, 48 channels (60 when searching).
        mutableState.update { it.copy(guideLoading = true) }
        runCatching { channels.guide(query.trim(), emptyList(), if (query.isBlank()) 48 else 60) }
            .onSuccess { value -> mutableState.update { it.copy(guide = value.results, guideLoading = false) } }
            .onFailure { error -> mutableState.update { it.copy(message = error.readable(), guideLoading = false) } }
    }

    fun loadRecordings() = viewModelScope.launch {
        runCatching { user.recordings() }
            .onSuccess { value -> mutableState.update { it.copy(recordings = value.active + value.schedules + value.library) } }
            .onFailure { error -> mutableState.update { it.copy(message = error.readable()) } }
    }

    fun toggleFavorite(channel: Channel) = viewModelScope.launch {
        val favorite = channel.url in mutableState.value.favoriteUrls
        runCatching { if (favorite) user.removeFavorite(channel) else user.addFavorite(channel) }
            .onSuccess { loadFavorites() }
            .onFailure { error -> mutableState.update { it.copy(message = error.readable()) } }
    }

    fun openMedia(channel: Channel) {
        when {
            channel.isSeriesContainer -> openSeries(channel)
            channel.playbackJson != null && !channel.isLive -> resumeFromHistory(channel)
            channel.url.contains("/series/") -> resumeFromHistory(channel)
            !channel.isLive -> openMovie(channel)
            else -> play(channel)
        }
    }

    /**
     * Continue-watching entries resume straight into the player with their stored playback meta,
     * like the web TV home. Episodes reload the series so Prev/Next/Episodes work.
     */
    private fun resumeFromHistory(channel: Channel) {
        val meta = channel.playbackJson?.let { raw ->
            runCatching { factory.json.decodeFromString(StreamSessionMeta.serializer(), raw) }.getOrNull()
        }
        val isEpisode = meta?.contentKind == "episode" || channel.url.contains("/series/")
        if (meta != null) beginPending(PlaybackLaunch.cleanMediaDisplayTitle(meta.displayTitle ?: channel.displayTitle).ifBlank { channel.displayTitle }, if (isEpisode) "episode" else "movie")
        if (!isEpisode) {
            if (meta == null) return openMovie(channel)
            val title = PlaybackLaunch.cleanMediaDisplayTitle(meta.displayTitle ?: channel.displayTitle).ifBlank { channel.displayTitle }
            play(
                channel.copy(name = title, contentType = "movie"),
                PlaybackLaunch(
                    title = title,
                    upstreamUrl = channel.url,
                    contentKind = "movie",
                    displayTitle = title,
                    displaySubtitle = meta.displaySubtitle ?: meta.year,
                    imdbId = meta.imdbId,
                    tmdbId = meta.tmdbId,
                    releaseName = channel.name,
                    year = meta.year,
                    durationSeconds = meta.durationSeconds,
                ),
            )
            return
        }
        viewModelScope.launch {
            val seriesId = meta?.seriesId?.takeIf { it.isNotBlank() }
            val info = seriesId?.let { id ->
                runCatching { series.byId(id, channel.url, meta.seriesTitle) }.getOrNull()
            }
            val episode = info?.episodes?.firstOrNull { it.playUrl == channel.url }
                ?: info?.episodes?.firstOrNull { it.season == meta?.season && it.episodeNum == meta?.episodeNum }
            val seriesChannel = channel.copy(
                name = meta?.seriesTitle ?: channel.name,
                contentType = "series",
            )
            if (info != null && episode != null) {
                // Keep the exact history URL so the server finds the saved resume position.
                val resumed = episode.copy(playUrl = channel.url)
                val episodes = info.episodes.map { if (it === episode) resumed else it }
                playEpisode(seriesChannel, resumed, info.copy(episodes = episodes))
                return@launch
            }
            val seriesTitle = PlaybackLaunch.cleanMediaDisplayTitle(meta?.seriesTitle ?: channel.displayTitle).ifBlank { channel.displayTitle }
            val code = listOfNotNull(meta?.season?.let { "S$it" }, meta?.episodeNum?.let { "E$it" }).joinToString("")
            val episodeTitle = PlaybackLaunch.cleanMediaDisplayTitle(meta?.episodeTitle).ifBlank { code }
            play(
                channel.copy(name = seriesTitle, contentType = "episode"),
                PlaybackLaunch(
                    title = episodeTitle,
                    upstreamUrl = channel.url,
                    contentKind = "episode",
                    displayTitle = seriesTitle,
                    displaySubtitle = meta?.displaySubtitle ?: code.ifBlank { null },
                    imdbId = meta?.imdbId,
                    tmdbId = meta?.tmdbId,
                    releaseName = channel.name,
                    year = meta?.year,
                    season = meta?.season,
                    episodeNum = meta?.episodeNum,
                    seriesId = seriesId,
                    seriesTitle = seriesTitle,
                    episodeIndex = meta?.episodeIndex ?: -1,
                    durationSeconds = meta?.durationSeconds,
                ),
            )
        }
    }

    // ---- page prefetch: details for the titles around the focus are loaded ahead, so opening a page is instant ----
    private val movieCache = HashMap<String, MovieInfo>()
    private val seriesCache = HashMap<String, SeriesInfo>()
    private val inFlight = HashSet<String>()
    private val appContext = context.applicationContext

    fun prefetch(channel: Channel) {
        if (channel.isLive || channel.playbackJson != null && false) return
        val key = channel.url
        if (key in inFlight || key in movieCache || key in seriesCache) return
        inFlight += key
        viewModelScope.launch {
            if (channel.isSeriesContainer) {
                runCatching { series.details(channel) }.onSuccess { info -> seriesCache[key] = info; warmImages(info.metadata?.backdropUrl, info.metadata?.posterUrl, info.episodes.firstOrNull()?.artworkUrl) }
            } else {
                runCatching { movies.details(channel) }.onSuccess { info -> movieCache[key] = info; warmImages(info.metadata?.backdropUrl, info.metadata?.posterUrl, *(info.metadata?.cast.orEmpty().take(8).map { it.profileUrl }.toTypedArray())) }
            }
            inFlight -= key
        }
    }

    private fun warmImages(vararg urls: String?) {
        val loader = coil3.SingletonImageLoader.get(appContext)
        urls.filterNotNull().filter { it.isNotBlank() }.forEach { u -> loader.enqueue(coil3.request.ImageRequest.Builder(appContext).data(u).size(1280, 720).build()) }
    }

    /** Home / Library / Favorites cards: open the title's page (episodes resume only from Continue Watching). */
    fun openPage(channel: Channel) {
        when {
            channel.isSeriesContainer -> openSeries(channel)
            channel.isLive -> play(channel)
            else -> openMovie(channel)
        }
    }

    fun openMovie(channel: Channel) {
        movieCache[channel.url]?.let { cached ->
            mutableState.update { it.copy(movieChannel = channel, movieInfo = cached, movieLoading = false, movieError = null) }
            return
        }
        mutableState.update { it.copy(movieChannel = channel, movieInfo = null, movieLoading = true, movieError = null) }
        viewModelScope.launch {
            runCatching { movies.details(channel) }
                .onSuccess { info -> movieCache[channel.url] = info; mutableState.update { it.copy(movieInfo = info, movieLoading = false) } }
                .onFailure { error -> mutableState.update { it.copy(movieLoading = false, movieError = error.readable()) } }
        }
    }

    fun closeMovie() = mutableState.update { it.copy(movieChannel = null, movieInfo = null, movieLoading = false, movieError = null) }
    fun retryMovie() { mutableState.value.movieChannel?.let(::openMovie) }

    fun download(channel: Channel) = viewModelScope.launch {
        if (mutableState.value.user?.role != "ADMIN" || !mutableState.value.internalDownloadConfigured) return@launch
        runCatching { movies.download(channel) }
            .onSuccess { result -> mutableState.update { it.copy(message = "Server download started: ${result.fileName}") } }
            .onFailure { error -> mutableState.update { it.copy(message = error.readable()) } }
    }

    fun showShare(channel: Channel) = mutableState.update { it.copy(shareChannel = channel) }
    fun closeShare() = mutableState.update { it.copy(shareChannel = null) }

    fun openSeries(channel: Channel) {
        seriesCache[channel.url]?.let { cached ->
            mutableState.update { it.copy(seriesChannel = channel, seriesInfo = cached, seriesLoading = false, seriesError = null, selectedSeason = cached.episodes.firstOrNull()?.season) }
            return
        }
        mutableState.update {
            it.copy(
                seriesChannel = channel,
                seriesInfo = null,
                seriesLoading = true,
                seriesError = null,
                selectedSeason = null,
            )
        }
        viewModelScope.launch {
            runCatching { series.details(channel) }
                .onSuccess { info ->
                    seriesCache[channel.url] = info
                    val firstSeason = info.episodes.firstOrNull()?.season
                    mutableState.update {
                        it.copy(seriesInfo = info, seriesLoading = false, selectedSeason = firstSeason)
                    }
                }
                .onFailure { error ->
                    mutableState.update {
                        it.copy(seriesLoading = false, seriesError = error.readable())
                    }
                }
        }
    }

    fun closeSeries() = mutableState.update {
        it.copy(seriesChannel = null, seriesInfo = null, seriesLoading = false, seriesError = null, selectedSeason = null)
    }

    fun retrySeries() {
        mutableState.value.seriesChannel?.let(::openSeries)
    }

    fun selectSeason(season: String) = mutableState.update { it.copy(selectedSeason = season) }

    fun playMovie(startOver: Boolean = false) {
        val current = mutableState.value
        val original = current.movieChannel ?: return
        val info = current.movieInfo
        val channel = info?.channel?.takeIf { it.url.isNotBlank() } ?: original
        val metadata = info?.metadata
        val cleanTitle = PlaybackLaunch.cleanMediaDisplayTitle(metadata?.title ?: channel.displayTitle)
            .ifBlank { channel.displayTitle }
        play(
            channel.copy(
                name = cleanTitle,
                contentType = "movie",
                duration = info?.durationSeconds?.toDouble() ?: channel.duration,
            ),
            PlaybackLaunch(
                title = cleanTitle,
                upstreamUrl = channel.url,
                contentKind = "movie",
                displayTitle = cleanTitle,
                displaySubtitle = metadata?.year,
                imdbId = metadata.portalId(info?.info, "imdb"),
                tmdbId = metadata.portalId(info?.info, "tmdb"),
                releaseName = original.name,
                year = metadata?.year,
                durationSeconds = info?.durationSeconds,
                noResume = startOver,
            ),
        )
    }

    fun playEpisode(seriesChannel: Channel, episode: SeriesEpisode, info: SeriesInfo? = mutableState.value.seriesInfo) {
        val episodes = info?.episodes.orEmpty()
        val index = episodes.indexOfFirst { it.playUrl == episode.playUrl }
        val metadata = info?.metadata
        val seriesTitle = PlaybackLaunch.cleanMediaDisplayTitle(metadata?.title ?: seriesChannel.displayTitle)
            .ifBlank { seriesChannel.displayTitle }
        val episodeTitle = PlaybackLaunch.cleanMediaDisplayTitle(episode.title).ifBlank { episode.title }
        val code = episode.code.ifBlank { "S${episode.season}E${episode.episodeNum.ifBlank { "?" }}" }
        val subtitle = "$code · $episodeTitle"
        val episodeRefs = episodes.map {
            PlaybackEpisodeRef(
                it.season,
                it.episodeNum,
                PlaybackLaunch.cleanMediaDisplayTitle(it.title).ifBlank { it.title },
                it.playUrl,
                it.durationSeconds,
            )
        }
        val previous = if (index > 0) PlaybackLaunch.neighborFrom(episodeRefs, index - 1) else null
        val next = if (index >= 0 && index < episodeRefs.lastIndex) {
            PlaybackLaunch.neighborFrom(episodeRefs, index + 1)
        } else {
            null
        }
        play(
            Channel(
                url = episode.playUrl,
                name = "$seriesTitle · $subtitle",
                tvgLogo = episode.artworkUrl ?: seriesChannel.posterUrl,
                groupTitle = seriesChannel.groupTitle,
                contentType = "episode",
                duration = episode.durationSeconds?.toDouble(),
            ),
            PlaybackLaunch(
                title = episodeTitle,
                upstreamUrl = episode.playUrl,
                contentKind = "episode",
                displayTitle = seriesTitle,
                displaySubtitle = subtitle,
                imdbId = metadata.portalId(info?.info, "imdb"),
                tmdbId = metadata.portalId(info?.info, "tmdb"),
                releaseName = "${seriesChannel.name} ${episode.title}".trim(),
                year = metadata?.year,
                season = episode.season,
                episodeNum = episode.episodeNum,
                seriesId = info?.seriesId?.takeIf { it.isNotBlank() },
                seriesTitle = seriesTitle,
                episodeIndex = index,
                durationSeconds = episode.durationSeconds,
                hasPrevious = previous != null,
                hasNext = next != null,
                previous = previous,
                next = next,
                episodes = episodeRefs,
            ),
        )
    }

    fun startRecording(channel: Channel, minutes: Int) = viewModelScope.launch {
        runCatching { user.startRecording(channel, minutes) }
            .onSuccess { mutableState.update { it.copy(message = "Recording started for ${channel.displayTitle}.") }; loadRecordings() }
            .onFailure { error -> mutableState.update { it.copy(message = error.readable()) } }
    }

    private var playbackJob: Job? = null

    private var pendingOpen = false

    /** Opens the player screen right away (it shows a loader); the stream is handed over through PlaybackHandoff.ready. */
    private fun beginPending(title: String, kind: String) {
        if (pendingOpen) return
        pendingOpen = true
        PlaybackHandoff.ready.value = null
        PlaybackHandoff.launch = null
        PlaybackHandoff.onCancel = { pendingOpen = false }
        viewModelScope.launch { mutablePlayback.emit(PlaybackRequest(title, "", kind, factory.session.accessToken, factory.session.cookies, null)) }
    }

    fun play(channel: Channel, launch: PlaybackLaunch? = null) {
        if (playbackJob?.isActive == true) return
        val prepared = launch ?: PlaybackLaunch(
            title = channel.displayTitle,
            upstreamUrl = channel.url,
            contentKind = channel.contentType ?: if (channel.isLive) "live" else "movie",
            displayTitle = PlaybackLaunch.cleanMediaDisplayTitle(channel.displayTitle)
                .ifBlank { channel.displayTitle },
            releaseName = channel.name,
            durationSeconds = channel.duration?.toInt()?.takeIf { it > 0 },
        )
        val instant = prepared.isVod
        if (instant) beginPending(prepared.chromeTitle, prepared.contentKind)
        playbackJob = viewModelScope.launch {
            if (!instant) mutableState.update { it.copy(message = "Preparing ${prepared.chromeTitle}…") }
            runCatching {
                channels.createStream(
                    StreamSessionRequest(
                        url = prepared.upstreamUrl,
                        title = prepared.chromeTitle,
                        logo = channel.artUrl,
                        group = channel.groupTitle,
                        meta = prepared.toMeta(),
                    ),
                )
            }.onSuccess { session ->
                val url = factory.session.serverUrl + "api/stream/proxy/${session.id}"
                if (instant) {
                    PlaybackHandoff.launch = prepared
                    pendingOpen = false
                    PlaybackHandoff.ready.value = PlaybackReady(url, prepared.contentKind, factory.session.accessToken, factory.session.cookies, prepared)
                } else {
                    mutableState.update { it.copy(message = null) }
                    PlaybackHandoff.launch = prepared
                    mutablePlayback.emit(PlaybackRequest(prepared.chromeTitle, url, prepared.contentKind, factory.session.accessToken, factory.session.cookies, prepared))
                }
            }.onFailure { error ->
                if (instant) { pendingOpen = false; PlaybackHandoff.ready.value = PlaybackReady("", prepared.contentKind, null, null, null, error.readable()) }
                else mutableState.update { it.copy(message = error.readable()) }
            }
        }
    }

    fun setSearchOpen(open: Boolean) {
        searchJob?.cancel()
        mutableState.update { it.copy(searchOpen = open, searchResults = if (open) it.searchResults else emptyList()) }
    }

    fun search(query: String) {
        searchJob?.cancel()
        if (query.trim().length < 2) { mutableState.update { it.copy(searchResults = emptyList()) }; return }
        searchJob = viewModelScope.launch {
            delay(250)
            runCatching { search.search(query) }.onSuccess { results -> mutableState.update { it.copy(searchResults = results) } }
        }
    }

    fun setSettingsOpen(open: Boolean) = mutableState.update { it.copy(settingsOpen = open) }
    fun changeServer(url: String) {
        if (!url.startsWith("http://") && !url.startsWith("https://")) {
            mutableState.update { it.copy(message = "Server URL must begin with http:// or https://") }
            return
        }
        pairJob?.cancel()
        settings.changeServer(url)
        mutableState.value = ZendeUiState(serverUrl = settings.serverUrl())
        bootstrap()
    }
    private val heroCache = HashMap<String, MediaMetadata?>()
    suspend fun heroMeta(channel: Channel): MediaMetadata? {
        val key = channel.url
        if (heroCache.containsKey(key)) return heroCache[key]
        return runCatching { channels.heroMetadata(channel) }.getOrNull().also { heroCache[key] = it }
    }

    fun changePassword(current: String, new: String, done: (Boolean) -> Unit) = viewModelScope.launch {
        runCatching { user.changePassword(current, new) }.onSuccess { done(true); logout() }.onFailure { done(false) }
    }
    fun clearFavorites(done: (Boolean) -> Unit) = viewModelScope.launch {
        runCatching { user.clearFavorites() }.onSuccess { mutableState.update { it.copy(favorites = emptyList()) }; done(true) }.onFailure { done(false) }
    }
    fun clearHistory(done: (Boolean) -> Unit) = viewModelScope.launch {
        runCatching { user.clearHistory() }.onSuccess { mutableState.update { it.copy(history = emptyList()) }; done(true) }.onFailure { done(false) }
    }
    fun loadParental(done: (com.zende.androidtv.model.ParentalState?) -> Unit) = viewModelScope.launch { done(runCatching { user.parental() }.getOrNull()) }
    fun saveParental(enabled: Boolean, patterns: List<String>, pin: String?, done: (Boolean) -> Unit) = viewModelScope.launch {
        done(runCatching { user.saveParental(enabled, patterns, pin) }.isSuccess)
    }

    // ---- multi-view ("watch together"): pick up to 6 live channels, then a board of tiles ----
    private val playbackApi by lazy { com.zende.androidtv.api.PlaybackApi(factory) }
    private var multiJob: Job? = null
    fun openMulti() { mutableState.update { it.copy(multiOpen = true, multiResults = emptyList()) }; loadMulti("") }
    fun closeMulti() { multiJob?.cancel(); mutableState.update { it.copy(multiOpen = false, multiBoard = null) } }
    fun startBoard(list: List<Channel>) = mutableState.update { it.copy(multiBoard = list) }
    fun closeBoard() = mutableState.update { it.copy(multiBoard = null, multiOpen = false) }
    fun loadMulti(query: String) {
        multiJob?.cancel()
        multiJob = viewModelScope.launch {
            val list = if (query.isBlank()) runCatching { user.favorites() }.getOrDefault(emptyList()).filter { it.isLive }
            else runCatching { channels.catalog(CatalogFilters(type = "live", query = query)).channels }.getOrDefault(emptyList())
            mutableState.update { it.copy(multiResults = list) }
        }
    }
    suspend fun liveStreamUrl(channel: Channel): String? = runCatching {
        val session = channels.createStream(StreamSessionRequest(channel.url, channel.name, channel.artUrl, channel.groupTitle, StreamSessionMeta(contentKind = "live")))
        playbackApi.absolute(playbackApi.session(session.id).playbackUrl)
    }.getOrNull()
    fun mediaHeaders(): Map<String, String> = buildMap {
        factory.session.accessToken?.takeIf { it.isNotBlank() }?.let { put("Authorization", "Bearer $it") }
        factory.session.cookies?.takeIf { it.isNotBlank() }?.let { put("Cookie", it) }
    }

    fun notify(message: String) = mutableState.update { it.copy(message = message) }

    fun dismissMessage() = mutableState.update { it.copy(message = null) }

    fun logout() = viewModelScope.launch {
        user.logout()
        mutableState.value = ZendeUiState(booting = false, auth = AuthState(true, null))
        beginPairing()
    }

    fun playRecording(recording: Recording) = viewModelScope.launch {
        PlaybackHandoff.launch = null
        mutablePlayback.emit(PlaybackRequest(recording.channelName, factory.session.serverUrl + "api/recordings/${recording.id}/play", "live", factory.session.accessToken, factory.session.cookies))
    }

    private fun MediaMetadata?.portalId(info: kotlinx.serialization.json.JsonObject?, kind: String): String? {
        val direct = if (kind == "imdb") this?.imdbId else this?.tmdbId
        direct?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
        val source = info ?: return null
        val keys = if (kind == "imdb") listOf("imdb_id", "imdb", "imdbId") else listOf("tmdb_id", "tmdb", "tmdbId")
        for (key in keys) {
            val value = source[key]
            if (value is JsonPrimitive) {
                value.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
            }
        }
        return null
    }

    private fun Throwable.readable(): String = when (this) {
        is CancellationException -> throw this
        else -> message ?: "Something went wrong."
    }

    companion object {
        fun factory(context: Context) = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T = ZendeViewModel(context) as T
        }
    }
}
