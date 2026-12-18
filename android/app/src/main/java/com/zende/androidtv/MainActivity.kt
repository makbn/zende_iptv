package com.zende.androidtv

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Density
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.sp
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.foundation.focusGroup
import com.zende.androidtv.ui.InstallZendeImageLoader
import com.zende.androidtv.ui.player.PlaybackHandoff
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.tv.material3.Text
import com.zende.androidtv.model.Destination
import com.zende.androidtv.model.Channel
import com.zende.androidtv.ui.ZendeUiState
import com.zende.androidtv.ui.ZendeViewModel
import com.zende.androidtv.ui.tv.TvHeader
import com.zende.androidtv.ui.tv.TvRails
import com.zende.androidtv.ui.tv.TvItem
import com.zende.androidtv.ui.tv.TvShelf
import com.zende.androidtv.ui.modal.HeaderSearchModal
import com.zende.androidtv.ui.modal.SettingsModal
import com.zende.androidtv.ui.modal.ShareModal
import com.zende.androidtv.ui.player.PlayerActivity
import com.zende.androidtv.ui.screen.discover.DiscoverScreen
import com.zende.androidtv.ui.screen.favorites.FavoritesScreen
import com.zende.androidtv.ui.screen.home.HomeScreen
import com.zende.androidtv.ui.screen.library.LibraryScreen
import com.zende.androidtv.ui.screen.login.LoginScreen
import com.zende.androidtv.ui.screen.recordings.RecordingsScreen
import com.zende.androidtv.ui.screen.series.SeriesDetailScreen
import com.zende.androidtv.ui.screen.movie.MovieDetailScreen
import com.zende.androidtv.ui.theme.Brand
import com.zende.androidtv.ui.theme.Canvas
import com.zende.androidtv.ui.theme.ZendeTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            val deviceDensity = LocalDensity.current
            // The web app targets a ~2200 px-wide desktop canvas. TV devices commonly expose
            // only 960 x 540 dp even at 4K; normalize once so web measurements retain parity.
            // Fixed 1920 dp-wide canvas (1 dp = 1 px of the Samsung layout) on every screen: sizes no longer depend on the TV's reported density.
            val canvasDensity = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp * deviceDensity.density / 1920f
            CompositionLocalProvider(LocalDensity provides Density(canvasDensity, deviceDensity.fontScale)) {
                InstallZendeImageLoader()
                ZendeTheme {
                  // tv-material3 Text carries a small fixed line height that clips large type: let each size set its own, like the CSS used by the Samsung app.
                  CompositionLocalProvider(androidx.tv.material3.LocalTextStyle provides androidx.tv.material3.LocalTextStyle.current.copy(lineHeight = androidx.compose.ui.unit.TextUnit.Unspecified)) {
                    val model: ZendeViewModel = viewModel(factory = ZendeViewModel.factory(applicationContext))
                    val state by model.state.collectAsStateWithLifecycle()
                    LaunchedEffect(model) {
                        model.playback.collect { request ->
                            PlaybackHandoff.launch = request.launch
                            startActivity(Intent(this@MainActivity, PlayerActivity::class.java).apply {
                                putExtra(PlayerActivity.EXTRA_TITLE, request.title)
                                putExtra(PlayerActivity.EXTRA_URL, request.url)
                                putExtra(PlayerActivity.CONTENT_TYPE, request.contentType)
                                putExtra(PlayerActivity.EXTRA_TOKEN, request.token)
                                putExtra(PlayerActivity.EXTRA_COOKIES, request.cookies)
                            })
                        }
                    }
                    ZendeApp(state, model)
                  }
                }
            }
        }
    }
}

@Composable
private fun ZendeApp(state: ZendeUiState, model: ZendeViewModel) {
    val activity = LocalActivity.current
    Box(Modifier.fillMaxSize().background(Canvas)) {
        when {
            state.booting -> LoadingScreen("Connecting to Zende…")
            !state.signedIn -> {
                var setup by remember { mutableStateOf(false) }
                if (setup) com.zende.androidtv.ui.tv.TvServerSetup(state.serverUrl, false, { setup = false; model.changeServer(it) }, { setup = false })
                else com.zende.androidtv.ui.tv.TvLogin(state.pair, state.loginBusy, state.message, model::login, { setup = true }) { activity?.finish() }
            }
            else -> {
                val headerFocus = remember { FocusRequester() }
                val pageFocus = remember { FocusRequester() }
                var headerFocusEnabled by remember { mutableStateOf(false) }
                val focusManager = LocalFocusManager.current
                val openHeader = {
                    if (state.movieChannel == null && state.seriesChannel == null) headerFocusEnabled = true
                }
                val pageKeys = Modifier.restoreUpFocus(focusManager, openHeader)
                val headerKeys = Modifier.onKeyEvent {
                    if (it.key == Key.DirectionDown && it.type == KeyEventType.KeyDown) {
                        pageFocus.requestFocus()
                        headerFocusEnabled = false
                        true
                    } else false
                }

                var railsScrolled by remember { mutableStateOf(false) }
                var settingsPage by remember(state.settingsOpen) { mutableStateOf("menu") }
                var accountMenu by remember { mutableStateOf(false) }
                var confirmOut by remember { mutableStateOf(false) }
                val railsPage = !state.settingsOpen && state.movieChannel == null && state.seriesChannel == null &&
                    (state.destination == Destination.Home || state.destination == Destination.Recordings)
                val detailPage = state.multiBoard != null || state.movieChannel != null || state.seriesChannel != null || (state.settingsOpen && settingsPage != "menu")
                Box(Modifier.fillMaxSize()) {
                  if (!detailPage) TvHeader(
                        state.destination, state.user?.username,
                        onNavigate = {
                            model.navigate(it)
                            headerFocusEnabled = false
                            pageFocus.requestFocus()
                        },
                        onSearch = { model.navigate(Destination.Library); model.setSearchOpen(true); headerFocusEnabled = false },
                        onMultiview = { model.openMulti(); headerFocusEnabled = false },
                        onAccount = { accountMenu = true; headerFocusEnabled = false },
                        entry = headerFocus,
                        focusEnabled = headerFocusEnabled,
                        solid = railsPage && railsScrolled || !railsPage,
                        modifier = Modifier.zIndex(1f).then(headerKeys),
                    )
                    Box(Modifier.focusRequester(pageFocus).focusGroup().focusRestorer().then(pageKeys)) {
                        CurrentPage(state, model, settingsPage, { settingsPage = it }) { railsScrolled = it }
                    }
                    if (accountMenu) com.zende.androidtv.ui.tv.TvAccountMenu(state.user?.username, { accountMenu = false; model.setSettingsOpen(true) }, { accountMenu = false; confirmOut = true }) { accountMenu = false }
                    if (confirmOut) com.zende.androidtv.ui.tv.TvConfirm("Sign out of Zende?", "You will need to sign in again on this TV.", "Sign out", { confirmOut = false; model.logout() }) { confirmOut = false }
                }
            }
        }
        state.message?.takeIf { state.signedIn }?.let { message ->
            // Samsung `#toast`: top-right under the bar, dark card with a hairline border.
            LaunchedEffect(message) { kotlinx.coroutines.delay(4000); model.dismissMessage() }
            Text(message, color = Color.White, fontSize = 26.sp, maxLines = 2,
                modifier = Modifier.align(Alignment.TopEnd).padding(top = 132.dp, end = 96.dp).widthIn(max = 760.dp)
                    .background(Color(0xF5232936), RoundedCornerShape(16.dp)).border(2.dp, Color.White.copy(alpha = .12f), RoundedCornerShape(16.dp)).padding(horizontal = 32.dp, vertical = 18.dp))
        }
    }
    state.shareChannel?.let { ShareModal(it, model::closeShare) }
}

@Composable
private fun CurrentPage(state: ZendeUiState, model: ZendeViewModel, settingsPage: String, onSettingsPage: (String) -> Unit, onRailsScrolled: (Boolean) -> Unit) {
    Box(Modifier.fillMaxSize()) {
        if (state.multiBoard != null) {
            com.zende.androidtv.ui.tv.TvMultiBoard(state.multiBoard, { model.liveStreamUrl(it) }, model.mediaHeaders(), model::closeBoard)
        } else if (state.multiOpen) {
            com.zende.androidtv.ui.tv.TvMultiPick(state.multiResults, model::loadMulti, model::startBoard, model::closeMulti, model::notify)
        } else if (state.movieChannel != null) {
            var hero by remember(state.movieChannel.url) { mutableStateOf<com.zende.androidtv.model.MediaMetadata?>(null) }
            LaunchedEffect(state.movieChannel.url) { hero = model.heroMeta(state.movieChannel) }
            com.zende.androidtv.ui.tv.TvMovieDetail(
                original = state.movieChannel,
                info = state.movieInfo,
                hero = hero,
                favorite = (state.movieInfo?.channel?.url ?: state.movieChannel.url) in state.favoriteUrls,
                onBack = model::closeMovie,
                onPlay = { ch, startOver -> model.playMovie(startOver) },
                onFavorite = model::toggleFavorite,
            )
        } else if (state.seriesChannel != null) {
            com.zende.androidtv.ui.tv.TvSeriesDetail(
                channel = state.seriesChannel,
                info = state.seriesInfo,
                loading = state.seriesLoading,
                selectedSeason = state.selectedSeason,
                favorite = state.seriesChannel.url in state.favoriteUrls,
                onBack = model::closeSeries,
                onSeason = model::selectSeason,
                onPlay = { model.playEpisode(state.seriesChannel, it) },
                onFavorite = { model.toggleFavorite(state.seriesChannel) },
            )
        } else if (state.settingsOpen) {
            com.zende.androidtv.ui.tv.TvSettings(
                page = settingsPage, onPage = onSettingsPage, onClose = { model.setSettingsOpen(false) },
                username = state.user?.username, serverUrl = state.serverUrl,
                onSaveServer = { model.setSettingsOpen(false); model.changeServer(it) },
                onSignOut = model::logout,
                onChangePassword = { c, n, done -> model.changePassword(c, n, done) },
                onClearFavorites = { model.clearFavorites(it) }, onClearHistory = { model.clearHistory(it) },
                loadParental = { model.loadParental(it) }, saveParental = { e, p, pin, done -> model.saveParental(e, p, pin, done) },
            )
        } else when (state.destination) {
            Destination.Home -> TvRails(
                homeShelves(state), "Nothing here yet.", model::heroMeta,
                { if (it.resume) model.openMedia(it.channel) else model.openPage(it.channel) }, onRailsScrolled, model::prefetch,
            )
            Destination.Library -> com.zende.androidtv.ui.tv.TvLibrary(state.catalog, state.filters, model::setCatalogFilters, model::loadMoreCatalog, model::openPage, state.searchOpen, { model.setSearchOpen(false) }, model::prefetch)
            Destination.Favorites -> com.zende.androidtv.ui.tv.TvFavorites(state.favorites, model::openPage, model::prefetch)
            Destination.Discover -> com.zende.androidtv.ui.tv.TvGuide(state.guide, state.guideLoading, model::loadGuide, { model.play(it) })
            Destination.Recordings -> TvRails(recordingShelves(state.recordings), "No recordings yet.", { null }, { (it.tag as? com.zende.androidtv.model.Recording)?.let(model::playRecording) }, onRailsScrolled)
        }
        if (state.refreshing && state.home.discover.channels.isEmpty()) LoadingScreen("Loading your library…")
    }
}

@Composable
private fun Modifier.restoreUpFocus(
    focusManager: androidx.compose.ui.focus.FocusManager,
    onLeaveUp: () -> Unit,
): Modifier = onPreviewKeyEvent { event ->
    if (event.key != Key.DirectionUp || event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
    if (!focusManager.moveFocus(FocusDirection.Up)) onLeaveUp()
    true
}

@Composable
private fun LoadingScreen(message: String) {
    Box(Modifier.fillMaxSize().background(Canvas), contentAlignment = Alignment.Center) { Text(message, color = Color.White, fontSize = 18.sp) }
}

private fun homeShelves(state: ZendeUiState): List<TvShelf> {
    val hist = state.history.filter { !it.isLive && (it.positionSeconds ?: 0.0) > 0 }.take(30)
    return listOf(
        TvShelf("Continue Watching", hist.map { TvItem(it, resume = true) }),
        TvShelf("Trending Now", state.home.discover.channels.map { TvItem(it) }),
        TvShelf("Movies", state.home.movies.channels.map { TvItem(it) }),
        TvShelf("Series", state.home.series.channels.map { TvItem(it) }),
    )
}

private fun recordingShelves(recs: List<com.zende.androidtv.model.Recording>): List<TvShelf> {
    fun item(r: com.zende.androidtv.model.Recording) = TvItem(
        Channel(url = r.channelUrl ?: r.id, name = r.channelName, tvgLogo = r.channelLogo, groupTitle = r.channelGroup, homeMetadata = com.zende.androidtv.model.MediaMetadata(title = r.channelName, backdropUrl = r.channelLogo)),
        sub = r.status, tag = r,
    )
    val active = recs.filter { it.status == "RECORDING" }
    val scheduled = recs.filter { it.status == "SCHEDULED" }
    val ready = recs - active.toSet() - scheduled.toSet()
    return listOf(TvShelf("Ready to watch", ready.map(::item)), TvShelf("Recording now", active.map(::item)), TvShelf("Scheduled", scheduled.map(::item)))
}
