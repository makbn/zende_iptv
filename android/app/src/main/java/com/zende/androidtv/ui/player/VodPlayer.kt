package com.zende.androidtv.ui.player

import android.content.Context
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.clickable
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.size
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.ui.layout.ContentScale
import coil3.compose.AsyncImage
import coil3.network.NetworkHeaders
import coil3.network.httpHeaders
import coil3.request.ImageRequest
import androidx.compose.foundation.layout.height
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.Text
import com.zende.androidtv.api.PlaybackApi
import com.zende.androidtv.api.ZendeApiFactory
import com.zende.androidtv.model.IntroSegment
import com.zende.androidtv.model.PlaybackAudioTrack
import com.zende.androidtv.model.PlaybackNeighborRef
import com.zende.androidtv.model.StreamSessionDetail
import com.zende.androidtv.model.StreamSessionRequest
import com.zende.androidtv.model.SubtitleHit
import com.zende.androidtv.model.SubtitleLoadRequest
import com.zende.androidtv.ui.theme.Brand
import com.zende.androidtv.ui.theme.FocusBlue
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch

/** What ExoPlayer is actually fed; [fallback] is the server remux used when the device can't decode [url]. */
private data class PlaybackSource(val url: String, val mimeType: String?, val fallback: PlaybackSource? = null)

private data class ExternalSubtitle(val url: String, val language: String?, val label: String)

private data class TrackChoice(val key: String, val label: String, val detail: String, val selected: Boolean, val onSelect: () -> Unit)

/** Compatibility ladder, same as the Tizen app: direct play -> remux (video copied, audio to AAC) -> full H.264 convert. */
private enum class CompatMode(val label: String) {
    Off("Direct"), Remux("Remux"), On("Full convert");
    fun next() = entries[(ordinal + 1) % entries.size]
}

/** Starts the server work for a title (session already exists) so the first segment is ready when playback begins. */
private fun warmTranscode(api: PlaybackApi, id: String, mode: CompatMode) {
    val base = api.absolute("/api/stream/transcode/$id")
    val v = if (mode == CompatMode.Remux) "copy" else "full"
    for (url in listOf("$base.m3u8?v=$v", "$base-000000.ts")) {
        val c = java.net.URL(url).openConnection() as java.net.HttpURLConnection
        mediaHeaders(api.token, api.cookies).forEach { (k, value) -> c.setRequestProperty(k, value) }
        c.connectTimeout = 5_000
        c.readTimeout = 60_000
        try { c.inputStream.use { it.read() } } finally { c.disconnect() }
    }
}

private const val RESUME_PROMPT_MIN_SECONDS = 60.0
private const val PROGRESS_SAVE_INTERVAL_MS = 15_000L
private const val PROGRESS_MIN_SECONDS = 5.0

@OptIn(UnstableApi::class, androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
fun VodPlayer(initialUrl: String, token: String?, cookies: String?, initial: PlaybackLaunch) {
    val context = LocalContext.current
    val api = remember { PlaybackApi(ZendeApiFactory(context.applicationContext)) }
    val scope = rememberCoroutineScope()
    // Outlives the composition so the final position still reaches the server after the activity closes.
    val saveScope = remember { CoroutineScope(SupervisorJob() + Dispatchers.IO) }
    var current by remember { mutableStateOf(initial) }
    var sessionId by remember { mutableStateOf(initialUrl.substringAfter("/api/stream/proxy/", "").substringBefore('?').substringBefore('.')) }
    var detail by remember { mutableStateOf<StreamSessionDetail?>(null) }
    var source by remember { mutableStateOf<PlaybackSource?>(null) }
    var external by remember { mutableStateOf<ExternalSubtitle?>(null) }
    var tracks by remember { mutableStateOf(Tracks.EMPTY) }
    var controls by remember { mutableStateOf(true) }
    var controlTick by remember { mutableIntStateOf(0) }
    var switching by remember { mutableStateOf<String?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    var position by remember { mutableStateOf(0L) }
    var duration by remember { mutableStateOf(0L) }
    var playing by remember { mutableStateOf(true) }
    var segments by remember { mutableStateOf<List<IntroSegment>>(emptyList()) }
    var subtitlesOpen by remember { mutableStateOf(false) }
    var audioOpen by remember { mutableStateOf(false) }
    var episodesOpen by remember { mutableStateOf(false) }
    var resumeAtMs by remember { mutableStateOf<Long?>(null) }
    var endedTick by remember { mutableIntStateOf(0) }
    var playerError by remember { mutableStateOf<PlaybackException?>(null) }
    var buffered by remember { mutableStateOf(0L) }
    var scrubTarget by remember { mutableStateOf<Long?>(null) }
    val scrubMem = remember { ScrubMem() }
    var moreOpen by remember { mutableStateOf(false) }
    var caption by remember { mutableStateOf<String?>(null) }
    val moreFocus = remember { FocusRequester() }
    var compat by remember { mutableStateOf(CompatMode.Off) }
    var stats by remember { mutableStateOf(false) }
    var stalls by remember { mutableIntStateOf(0) }
    var stallMs by remember { mutableStateOf(0L) }
    var stallStart by remember { mutableStateOf(0L) }
    var startupMs by remember { mutableStateOf<Long?>(null) }
    var playAt by remember { mutableStateOf(0L) }
    var prefetched by remember { mutableStateOf<Pair<Int, String>?>(null) }
    val prefs = remember { context.getSharedPreferences("zende_player", Context.MODE_PRIVATE) }
    var fill by remember { mutableStateOf(prefs.getBoolean("fill", false)) } // zoom to remove the black bars (crops the sides)
    val nextFocus = remember { FocusRequester() }
    val playFocus = remember { FocusRequester() }
    val seekFocus = remember { FocusRequester() }
    val skipFocus = remember { FocusRequester() }
    val resumeFocus = remember { FocusRequester() }

    val dataSource = remember {
        DefaultHttpDataSource.Factory().setAllowCrossProtocolRedirects(true).apply { setDefaultRequestProperties(mediaHeaders(token, cookies)) }
    }
    val player = remember {
        ExoPlayer.Builder(context)
            .setMediaSourceFactory(DefaultMediaSourceFactory(context).setDataSourceFactory(dataSource))
            .build()
            .apply { playWhenReady = true }
    }
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onTracksChanged(value: Tracks) {
                tracks = value
            }

            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_ENDED) endedTick += 1
                val now = System.currentTimeMillis()
                if (state == Player.STATE_BUFFERING && startupMs != null && stallStart == 0L) { stalls += 1; stallStart = now }
                if (state == Player.STATE_READY) {
                    if (startupMs == null) startupMs = now - playAt
                    if (stallStart != 0L) { stallMs += now - stallStart; stallStart = 0L }
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                android.util.Log.e("ZPLAY", "player error ${error.errorCodeName}: ${error.message} cause=${error.cause}")
                playerError = error
            }
        }
        player.addListener(listener)
        onDispose {
            player.removeListener(listener)
            val id = sessionId
            val seconds = player.currentPosition / 1000.0
            if (id.isNotBlank() && seconds >= PROGRESS_MIN_SECONDS && resumeAtMs == null) {
                saveScope.launch { runCatching { api.savePosition(id, seconds) } }
            }
            player.release()
        }
    }

    fun savePosition() {
        val id = sessionId
        val seconds = player.currentPosition / 1000.0
        if (id.isBlank() || resumeAtMs != null || seconds < PROGRESS_MIN_SECONDS) return
        saveScope.launch { runCatching { api.savePosition(id, seconds) } }
    }

    fun mediaItem(src: PlaybackSource, subtitle: ExternalSubtitle?): MediaItem = MediaItem.Builder()
        .setUri(src.url)
        .apply {
            src.mimeType?.let(::setMimeType)
            if (subtitle != null) {
                setSubtitleConfigurations(
                    listOf(
                        MediaItem.SubtitleConfiguration.Builder(Uri.parse(subtitle.url))
                            .setMimeType(MimeTypes.TEXT_VTT)
                            .setLanguage(subtitle.language ?: "und")
                            .setLabel(subtitle.label)
                            .setSelectionFlags(C.SELECTION_FLAG_DEFAULT)
                            .build(),
                    ),
                )
            }
        }
        .build()

    fun play(src: PlaybackSource, startMs: Long, autoPlay: Boolean = true) {
        source = src
        playerError = null
        playAt = System.currentTimeMillis(); startupMs = null; stallStart = 0L
        player.setMediaItem(mediaItem(src, external), startMs.coerceAtLeast(0L))
        player.prepare()
        player.playWhenReady = autoPlay
    }

    /**
     * Mirrors the web session contract: the server tells us the playback URL and mode.
     * MKV sessions are remuxed to HLS for browsers; ExoPlayer can demux them natively
     * (keeping HDR, every embedded audio and subtitle track), so the raw proxy is tried
     * first and the server remux stays as the fallback.
     */
    fun sourceFor(id: String, info: StreamSessionDetail): PlaybackSource {
        val serverMime = when (info.playbackMode) {
            "hls" -> MimeTypes.APPLICATION_M3U8
            "mpegts" -> MimeTypes.VIDEO_MP2T
            else -> null
        }
        val server = PlaybackSource(api.absolute(info.playbackUrl.ifBlank { "/api/stream/proxy/$id" }), serverMime)
        val pickedServerAudio = info.playback?.selectedAudioIndex != null
        return if (info.transcoded && !pickedServerAudio) {
            PlaybackSource(api.absolute("/api/stream/proxy/$id"), MimeTypes.VIDEO_MATROSKA, fallback = server)
        } else {
            server
        }
    }

    fun compatSource(id: String, mode: CompatMode) = PlaybackSource(
        api.absolute("/api/stream/transcode/$id.m3u8?v=${if (mode == CompatMode.Remux) "copy" else "full"}"),
        MimeTypes.APPLICATION_M3U8,
    )

    fun prefKey(l: PlaybackLaunch) = "compat:" + (l.seriesId?.takeIf { it.isNotBlank() } ?: l.upstreamUrl)

    fun savedMode(l: PlaybackLaunch): CompatMode =
        if (!prefs.getBoolean("remember", true)) CompatMode.Off
        else runCatching { CompatMode.valueOf(prefs.getString(prefKey(l), null) ?: "Off") }.getOrDefault(CompatMode.Off)

    fun startSource(id: String, info: StreamSessionDetail) =
        if (compat != CompatMode.Off) compatSource(id, compat) else sourceFor(id, info)

    suspend fun loadSession(id: String, launch: PlaybackLaunch, resumeFromMs: Long? = null) {
        val info = runCatching { api.session(id) }.getOrNull()
        dataSource.setDefaultRequestProperties(mediaHeaders(api.token, api.cookies))
        sessionId = id
        detail = info
        current = launch.withSession(info?.playback)
        external = null
        compat = savedMode(launch) // a remembered mode starts straight away: no direct-play attempt first
        if (info == null) {
            play(PlaybackSource(api.absolute("/api/stream/proxy/$id"), null), resumeFromMs ?: 0L)
            return
        }
        val resumeSeconds = info.resumePositionSeconds ?: 0.0
        val durationSeconds = info.playback?.durationSeconds ?: launch.durationSeconds ?: 0
        val nearEnd = durationSeconds > 0 && resumeSeconds >= durationSeconds - 30
        // Same as the Samsung app: resume where you left off straight away, no prompt ("Start over" sets noResume).
        resumeAtMs = null
        val resumeMs = if (launch.noResume || nearEnd || resumeSeconds < 10) 0L else (resumeSeconds * 1000).toLong()
        play(startSource(id, info), resumeFromMs ?: resumeMs)
    }

    LaunchedEffect(Unit) {
        if (sessionId.isBlank()) {
            play(PlaybackSource(initialUrl, null), 0L)
        } else {
            loadSession(sessionId, initial)
        }
    }

    LaunchedEffect(player) {
        while (true) {
            position = player.currentPosition
            buffered = player.bufferedPosition
            duration = player.duration.coerceAtLeast(0L)
            playing = player.isPlaying
            delay(400)
        }
    }
    // Coalesce rapid remote presses into one seek so the proxy isn't asked for a new range per press.
    LaunchedEffect(scrubTarget) {
        val target = scrubTarget ?: return@LaunchedEffect
        delay(1100)
        player.seekTo(target)
        scrubMem.lastTarget = target
        scrubMem.lastTargetAt = System.currentTimeMillis()
        position = target
        scrubTarget = null
    }
    LaunchedEffect(sessionId) {
        while (true) {
            delay(PROGRESS_SAVE_INTERVAL_MS)
            if (player.isPlaying) savePosition()
        }
    }
    LaunchedEffect(playing) {
        if (!playing && player.playbackState == Player.STATE_READY) savePosition()
    }
    LaunchedEffect(controls, controlTick, playing, subtitlesOpen, episodesOpen, audioOpen) {
        if (!controls || !playing || subtitlesOpen || episodesOpen || audioOpen) return@LaunchedEffect
        delay(7_000)
        controls = false
    }
    LaunchedEffect(detail?.playback?.intro, current.imdbId, current.tmdbId, current.season, current.episodeNum) {
        val fromSession = detail?.playback?.intro.orEmpty().map { IntroSegment(it.startMs.toLong(), it.endMs.toLong()) }
        if (fromSession.isNotEmpty()) {
            segments = fromSession
            return@LaunchedEffect
        }
        if (current.imdbId.isNullOrBlank() && current.tmdbId.isNullOrBlank()) {
            segments = emptyList()
            return@LaunchedEffect
        }
        segments = runCatching {
            api.intro(
                current.imdbId,
                current.tmdbId,
                current.season?.toIntOrNull()?.takeIf { it > 0 },
                current.episodeNum?.toIntOrNull()?.takeIf { it > 0 },
            ).segments
        }.getOrDefault(emptyList())
    }
    val intro = segments.firstOrNull { position in it.startMs until it.endMs }
    LaunchedEffect(intro?.endMs) {
        if (intro != null && resumeAtMs == null) runCatching { skipFocus.requestFocus() }
    }
    LaunchedEffect(resumeAtMs) {
        if (resumeAtMs != null) runCatching { resumeFocus.requestFocus() }
    }

    fun showControls() {
        controls = true
        controlTick += 1
    }

    fun launchForIndex(index: Int): PlaybackLaunch? {
        val episode = current.episodes.getOrNull(index) ?: return null
        val seriesTitle = current.seriesTitle?.let(PlaybackLaunch::cleanMediaDisplayTitle)
            ?.ifBlank { current.seriesTitle }
            ?: current.displayTitle
        val episodeTitle = PlaybackLaunch.cleanMediaDisplayTitle(episode.title).ifBlank { episode.title }
        val code = "S${episode.season}E${episode.episodeNum.ifBlank { "?" }}"
        val previous = if (index > 0) PlaybackLaunch.neighborFrom(current.episodes, index - 1) else null
        val next = if (index < current.episodes.lastIndex) PlaybackLaunch.neighborFrom(current.episodes, index + 1) else null
        return current.copy(
            title = episodeTitle,
            displayTitle = seriesTitle,
            displaySubtitle = "$code · $episodeTitle",
            upstreamUrl = episode.playUrl,
            season = episode.season,
            episodeNum = episode.episodeNum,
            episodeIndex = index,
            durationSeconds = episode.durationSeconds,
            releaseName = listOfNotNull(seriesTitle, episode.title).joinToString(" "),
            hasPrevious = previous != null,
            hasNext = next != null,
            previous = previous,
            next = next,
        )
    }

    /**
     * Same order as the web player: a neighbor `watchId` from the session is opened directly;
     * otherwise a fresh session is created from the series episode list (which also gives the
     * new session its own previous/next neighbors).
     */
    fun switchEpisode(index: Int, watchId: String? = null, ref: PlaybackNeighborRef? = null) {
        if (switching != null || (index == current.episodeIndex && watchId == null)) return
        val fromList = launchForIndex(index)
        val target = fromList ?: ref?.let {
            current.copy(
                title = it.title,
                displaySubtitle = "S${it.season}E${it.episodeNum.ifBlank { "?" }} · ${it.title}",
                season = it.season,
                episodeNum = it.episodeNum,
                episodeIndex = it.episodeIndex,
                durationSeconds = it.durationSeconds,
                upstreamUrl = it.playUrl.orEmpty(),
                hasPrevious = false,
                hasNext = false,
                previous = null,
                next = null,
            )
        } ?: return
        savePosition()
        switching = "Loading episode…"
        episodesOpen = false
        notice = null
        scope.launch {
            runCatching {
                watchId ?: prefetched?.takeIf { it.first == index }?.second
                    ?: api.open(StreamSessionRequest(url = target.upstreamUrl, title = target.chromeTitle, meta = target.toMeta())).id
            }.onSuccess { id ->
                loadSession(id, target)
            }.onFailure { error ->
                notice = error.message ?: "Could not open that episode."
            }
            switching = null
        }
    }

    fun goToNeighbor(ref: PlaybackNeighborRef?, fallbackIndex: Int) {
        val index = ref?.episodeIndex?.takeIf { it >= 0 } ?: fallbackIndex
        switchEpisode(index, ref?.watchId, ref)
    }

    fun canGo(ref: PlaybackNeighborRef?, fallbackIndex: Int): Boolean =
        switching == null && (ref?.watchId != null || current.episodes.getOrNull(ref?.episodeIndex ?: fallbackIndex) != null)

    /** Server remux with `-map 0:a:N`, used when the device can't switch or decode that track itself. */
    fun serverAudio(index: Int) {
        val id = sessionId
        if (id.isBlank() || switching != null) return
        val at = player.currentPosition
        switching = "Switching audio…"
        audioOpen = false
        scope.launch {
            runCatching {
                api.selectAudioTrack(id, index)
                api.session(id)
            }.onSuccess { info ->
                detail = info
                play(sourceFor(id, info), at)
            }.onFailure { error ->
                notice = error.message ?: "Could not switch audio track."
            }
            switching = null
        }
    }

    fun applyCompat(mode: CompatMode, save: Boolean = true) {
        val id = sessionId
        val info = detail ?: return
        if (id.isBlank() || switching != null) return
        val at = player.currentPosition
        compat = mode
        if (save && prefs.getBoolean("remember", true)) prefs.edit().putString(prefKey(current), mode.name).apply() // only manual choices are remembered
        notice = when (mode) {
            CompatMode.Off -> "Direct play"
            CompatMode.Remux -> "Remux: video kept, audio converted"
            CompatMode.On -> "Full convert (H.264)"
        }
        play(if (mode == CompatMode.Off) sourceFor(id, info) else compatSource(id, mode), at)
    }

    fun applyExternalSubtitle(subtitle: ExternalSubtitle?) {
        val src = source ?: return
        external = subtitle
        val at = player.currentPosition.coerceAtLeast(0L)
        val resume = player.playWhenReady
        player.setMediaItem(mediaItem(src, subtitle), at)
        player.prepare()
        player.playWhenReady = resume
        player.trackSelectionParameters = player.trackSelectionParameters
            .buildUpon()
            .clearOverridesOfType(C.TRACK_TYPE_TEXT)
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, subtitle == null)
            .build()
    }

    LaunchedEffect(notice) {
        if (notice != null) { delay(4_000); notice = null }
    }
    // Last 90 s of an episode: open the next one's session (and start its conversion) so the switch is instant.
    val nearEnd = current.contentKind == "episode" && duration > 0 && duration - position in 1..90_000
    LaunchedEffect(nearEnd, current.episodeIndex) {
        if (!nearEnd || current.next?.watchId != null) return@LaunchedEffect
        val index = current.episodeIndex + 1
        if (prefetched?.first == index) return@LaunchedEffect
        val target = launchForIndex(index) ?: return@LaunchedEffect
        val id = runCatching { api.open(StreamSessionRequest(url = target.upstreamUrl, title = target.chromeTitle, meta = target.toMeta())).id }.getOrNull()
            ?: return@LaunchedEffect
        prefetched = index to id
        val mode = savedMode(current)
        if (mode != CompatMode.Off) withContext(Dispatchers.IO) { runCatching { warmTranscode(api, id, mode) } }
    }
    LaunchedEffect(endedTick) {
        if (endedTick == 0) return@LaunchedEffect
        if (current.contentKind == "episode" && canGo(current.next, current.episodeIndex + 1)) {
            goToNeighbor(current.next, current.episodeIndex + 1)
        }
    }
    LaunchedEffect(playerError) {
        val error = playerError ?: return@LaunchedEffect
        val fallback = source?.fallback
        when {
            compat == CompatMode.Remux -> applyCompat(CompatMode.On, save = false) // copied video can't be played here: convert it
            fallback != null -> { notice = null; play(fallback, player.currentPosition) }
            compat == CompatMode.Off -> applyCompat(CompatMode.Remux, save = false) // direct play failed: let the server repackage it
            else -> notice = "This title could not be played. Try another playback mode in More."
        }
    }
    // Every audio track in the file is undecodable here (e.g. DTS on most TVs): let the server remux to AAC.
    LaunchedEffect(tracks) {
        val audio = tracks.groups.filter { it.type == C.TRACK_TYPE_AUDIO }
        if (audio.isEmpty() || audio.any { it.isSupported }) return@LaunchedEffect
        if (compat == CompatMode.Off && detail?.playback?.selectedAudioIndex == null) applyCompat(CompatMode.Remux, save = false)
    }

    val metaAudio: List<PlaybackAudioTrack> = detail?.playback?.audioTracks.orEmpty()
    val liveAudio = tracks.groups.filter { it.type == C.TRACK_TYPE_AUDIO }
    val audioChoices: List<TrackChoice> = when {
        liveAudio.size > 1 -> liveAudio.mapIndexed { ordinal, group ->
            val format = group.getTrackFormat(0)
            val label = metaAudio.getOrNull(ordinal)?.takeIf { metaAudio.size == liveAudio.size }?.label ?: describeAudio(format)
            TrackChoice(
                key = "live-$ordinal",
                label = label,
                detail = if (group.isSupported) codecName(format.sampleMimeType) ?: "Audio" else "Converted by the server",
                selected = group.isSelected,
            ) {
                audioOpen = false
                if (group.isSupported) {
                    player.trackSelectionParameters = player.trackSelectionParameters
                        .buildUpon()
                        .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, 0))
                        .build()
                } else {
                    serverAudio(ordinal)
                }
            }
        }
        metaAudio.size > 1 -> metaAudio.map { track ->
            TrackChoice(
                key = "meta-${track.index}",
                label = track.label,
                detail = track.language?.let(::languageName) ?: "Audio",
                selected = track.index == (detail?.playback?.selectedAudioIndex ?: 0),
            ) { serverAudio(track.index) }
        }
        else -> emptyList()
    }
    val activeAudio = audioChoices.firstOrNull { it.selected }?.label

    val textGroups = tracks.groups.filter { it.type == C.TRACK_TYPE_TEXT }
    val subtitleChoices: List<TrackChoice> = textGroups.flatMapIndexed { groupIndex, group ->
        (0 until group.length).filter { group.isTrackSupported(it) }.map { trackIndex ->
            val format = group.getTrackFormat(trackIndex)
            TrackChoice(
                key = "text-$groupIndex-$trackIndex",
                label = describeText(format),
                detail = listOfNotNull(
                    codecName(format.sampleMimeType),
                    "Forced".takeIf { format.selectionFlags and C.SELECTION_FLAG_FORCED != 0 },
                    "Default".takeIf { format.selectionFlags and C.SELECTION_FLAG_DEFAULT != 0 },
                ).joinToString(" · ").ifBlank { "In this stream" },
                selected = group.isTrackSelected(trackIndex),
            ) {
                subtitlesOpen = false
                player.trackSelectionParameters = player.trackSelectionParameters
                    .buildUpon()
                    .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                    .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, trackIndex))
                    .build()
            }
        }
    }
    val activeSubtitle = subtitleChoices.firstOrNull { it.selected }?.label

    BackHandler {
        when {
            moreOpen -> moreOpen = false
            subtitlesOpen -> subtitlesOpen = false
            audioOpen -> audioOpen = false
            episodesOpen -> episodesOpen = false
            else -> (context as? android.app.Activity)?.finish()
        }
    }

    fun scrub(deltaMs: Long) {
        val now = System.currentTimeMillis()
        val dir = if (deltaMs < 0) -1 else 1
        scrubMem.run = if (scrubMem.dir == dir && now - scrubMem.lastPress < 1500) scrubMem.run + 1 else 1
        scrubMem.dir = dir
        scrubMem.lastPress = now
        // Keep tapping to go faster: 10 s, then 30 s after 5 presses, 60 s after 12.
        val mag = maxOf(kotlin.math.abs(deltaMs), when { scrubMem.run > 12 -> 60_000L; scrubMem.run > 5 -> 30_000L; else -> 10_000L })
        // The player's position lags a seek just issued, so keep counting from its target.
        val base = scrubTarget ?: scrubMem.lastTarget?.takeIf { now - scrubMem.lastTargetAt < 3000 } ?: player.currentPosition
        val max = player.duration.takeIf { it > 0 } ?: Long.MAX_VALUE
        scrubTarget = (base + dir * mag).coerceIn(0L, max)
        showControls()
    }

    fun commitScrub() {
        scrubTarget?.let(player::seekTo)
        scrubTarget = null
    }

    val showUpNext = current.contentKind == "episode" && resumeAtMs == null && intro == null &&
        duration > 0 && duration - position in 1..30_000 && canGo(current.next, current.episodeIndex + 1)
    LaunchedEffect(showUpNext) {
        if (showUpNext) runCatching { nextFocus.requestFocus() }
    }
    val keyHost = LocalContext.current as? PlayerActivity
    val hiddenKeys by androidx.compose.runtime.rememberUpdatedState(!controls && !(moreOpen || subtitlesOpen || episodesOpen || audioOpen) && resumeAtMs == null && switching == null)
    androidx.compose.runtime.DisposableEffect(keyHost) {
        keyHost?.keyHandler = handler@{ code ->
            if (!hiddenKeys) return@handler false
            when (code) {
                android.view.KeyEvent.KEYCODE_DPAD_UP, android.view.KeyEvent.KEYCODE_DPAD_DOWN -> { showControls(); true }
                android.view.KeyEvent.KEYCODE_DPAD_CENTER, android.view.KeyEvent.KEYCODE_ENTER -> { player.playWhenReady = !player.playWhenReady; showControls(); true }
                android.view.KeyEvent.KEYCODE_DPAD_LEFT -> { scrub(-10_000); true }
                android.view.KeyEvent.KEYCODE_DPAD_RIGHT -> { scrub(10_000); true }
                else -> false
            }
        }
        onDispose { keyHost?.keyHandler = null }
    }
    val overlayOpen = moreOpen || subtitlesOpen || episodesOpen || audioOpen || resumeAtMs != null
    Box(
        Modifier.fillMaxSize().background(Color.Black).onPreviewKeyEvent { event ->
            if (event.type != KeyEventType.KeyDown || overlayOpen || switching != null) return@onPreviewKeyEvent switching != null
            when (event.key) {
                Key.MediaFastForward -> { scrub(30_000); return@onPreviewKeyEvent true }
                Key.MediaRewind -> { scrub(-10_000); return@onPreviewKeyEvent true }
                Key.MediaPlayPause -> { player.playWhenReady = !player.playWhenReady; showControls(); return@onPreviewKeyEvent true }
                Key.MediaPlay -> { player.playWhenReady = true; showControls(); return@onPreviewKeyEvent true }
                Key.MediaPause -> { player.playWhenReady = false; showControls(); return@onPreviewKeyEvent true }
            }
            if (controls) {
                showControls()
                return@onPreviewKeyEvent false
            }
            when (event.key) {
                Key.DirectionLeft -> {
                    scrub(-seekStep(event.nativeKeyEvent.repeatCount))
                    true
                }
                Key.DirectionRight -> {
                    scrub(seekStep(event.nativeKeyEvent.repeatCount))
                    true
                }
                Key.DirectionCenter, Key.Enter -> {
                    if (intro != null || showUpNext) {
                        false
                    } else {
                        player.playWhenReady = !player.playWhenReady
                        showControls()
                        true
                    }
                }
                Key.DirectionUp, Key.DirectionDown -> {
                    showControls()
                    true
                }
                else -> false
            }
        },
    ) {
        AndroidView(
            factory = { viewContext ->
                PlayerView(viewContext).apply {
                    this.player = player
                    useController = false
                    isFocusable = false
                }
            },
            update = { it.resizeMode = if (fill) androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_ZOOM else androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_FIT },
            modifier = Modifier.fillMaxSize(),
        )
        notice?.let {
            Text(it, color = Color.White, modifier = Modifier.align(Alignment.TopCenter).padding(top = 36.dp).background(Color(0xCC1A2231), RoundedCornerShape(12.dp)).padding(horizontal = 18.dp, vertical = 10.dp))
        }
        if (intro != null && resumeAtMs == null) {
            Button(
                onClick = { player.seekTo(intro.endMs) },
                modifier = Modifier.align(Alignment.BottomEnd).padding(end = 64.dp, bottom = if (controls) 132.dp else 48.dp).focusRequester(skipFocus),
                colors = ButtonDefaults.colors(containerColor = Color.White, contentColor = Color.Black, focusedContainerColor = Color.White, focusedContentColor = Color.Black),
                contentPadding = PaddingValues(horizontal = 22.dp, vertical = 12.dp),
            ) { Text("Skip intro", fontWeight = FontWeight.Bold, fontSize = 16.sp) }
        }
        if (showUpNext) {
            Button(
                onClick = { goToNeighbor(current.next, current.episodeIndex + 1) },
                modifier = Modifier.align(Alignment.BottomEnd).padding(end = 64.dp, bottom = if (controls) 132.dp else 48.dp).focusRequester(nextFocus),
                colors = ButtonDefaults.colors(containerColor = Color.White, contentColor = Color.Black, focusedContainerColor = Color.White, focusedContentColor = Color.Black),
                contentPadding = PaddingValues(horizontal = 22.dp, vertical = 12.dp),
            ) { Text("Next episode", fontWeight = FontWeight.Bold, fontSize = 16.sp) }
        }
        if (stats) {
            val video = player.videoFormat
            val dropped = player.videoDecoderCounters?.let { it.ensureUpdated(); it.droppedBufferCount } ?: 0
            val stall = stallMs + if (stallStart != 0L) System.currentTimeMillis() - stallStart else 0L
            Column(Modifier.align(Alignment.TopStart).padding(start = 36.dp, top = 64.dp).background(Color(0xD0101520), RoundedCornerShape(12.dp)).padding(horizontal = 18.dp, vertical = 12.dp)) {
                listOf(
                    "Mode: ${compat.label}",
                    "Video: " + listOfNotNull(
                        video?.takeIf { it.width > 0 }?.let { "${it.width}×${it.height}" },
                        codecName(video?.sampleMimeType),
                        video?.bitrate?.takeIf { it > 0 }?.let { "%.1f Mbps".format(it / 1e6) },
                    ).joinToString("  ").ifBlank { "?" },
                    "Start-up: " + (startupMs?.let { "%.1f s".format(it / 1000.0) } ?: "…"),
                    "Stalls: $stalls (%.1f s)".format(stall / 1000.0),
                    "Dropped frames: $dropped",
                    "Buffer ahead: %.0f s".format(((buffered - position).coerceAtLeast(0L)) / 1000.0),
                ).forEach { Text(it, color = Color.White, fontSize = 14.sp) }
            }
        }
        if (controls && resumeAtMs == null) {
            Column(modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                .background(androidx.compose.ui.graphics.Brush.verticalGradient(0f to Color.Transparent, .18f to Color.Black.copy(alpha = .55f), 1f to Color.Black.copy(alpha = .92f)))
                .padding(start = 48.dp, end = 48.dp, top = 40.dp, bottom = 28.dp)) {
                Text(com.zende.androidtv.ui.tv.cleanName(current.chromeTitle), color = Color.White, fontSize = 21.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(bottom = 13.dp))
                SeekBar(
                    positionMs = scrubTarget ?: position,
                    bufferedMs = buffered,
                    durationMs = duration,
                    scrubbing = scrubTarget != null,
                    preview = if (compat != CompatMode.Off && sessionId.isNotBlank()) { ms -> SeekThumb(api, sessionId, ms) } else null,
                    focus = seekFocus,
                    down = playFocus,
                    onScrub = { forward, repeat -> scrub(if (forward) seekStep(repeat) else -seekStep(repeat)) },
                    onSelect = {
                        if (scrubTarget != null) commitScrub() else player.playWhenReady = !player.playWhenReady
                        showControls()
                    },
                )
                val isEpisode = current.contentKind == "episode"
                val focusCaption: (String, Boolean) -> Unit = { label, focused -> caption = if (focused) label else if (caption == label) null else caption }
                Row(Modifier.fillMaxWidth().padding(top = 11.dp).focusGroup(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                    if (isEpisode) CtlButton("prev", "Previous episode", canGo(current.previous, current.episodeIndex - 1), onFocus = focusCaption, up = seekFocus) {
                        goToNeighbor(current.previous, current.episodeIndex - 1)
                    }
                    CtlButton("b10", "Back 10 seconds", true, onFocus = focusCaption, up = seekFocus) { scrub(-10_000) }
                    CtlButton(if (playing) "pause" else "play", if (playing) "Pause" else "Play", true, main = true, focus = playFocus, onFocus = focusCaption, up = seekFocus) {
                        player.playWhenReady = !player.playWhenReady
                    }
                    CtlButton("f10", "Forward 10 seconds", true, onFocus = focusCaption, up = seekFocus) { scrub(10_000) }
                    if (isEpisode) CtlButton("next", "Next episode", canGo(current.next, current.episodeIndex + 1), onFocus = focusCaption, up = seekFocus) {
                        goToNeighbor(current.next, current.episodeIndex + 1)
                    }
                    Spacer(Modifier.weight(1f))
                    if (isEpisode) CtlButton("list", "Episodes", current.episodes.isNotEmpty(), onFocus = focusCaption, up = seekFocus) { episodesOpen = true }
                    if (audioChoices.size > 1) CtlButton("aud", "Audio  ·  ${activeAudio ?: "Default"}", switching == null, onFocus = focusCaption, up = seekFocus) { audioOpen = true }
                    CtlButton("cc", "Subtitles  ·  ${activeSubtitle ?: "Off"}", true, onFocus = focusCaption, up = seekFocus) { subtitlesOpen = true }
                    CtlButton("more", "More", true, onFocus = focusCaption, up = seekFocus) { moreOpen = true }
                }
                Text(
                    caption ?: "◀ ▶  Skip 10s      ▼  Controls      OK  Play / Pause",
                    color = Color.White.copy(alpha = if (caption != null) 1f else .6f),
                    fontSize = 14.sp,
                    modifier = Modifier.padding(top = 10.dp),
                )
            }
        }
        if (controls && resumeAtMs == null && current.contentKind == "episode") {
            val code = listOfNotNull(
                current.season?.toIntOrNull()?.let { "S%02d".format(it) },
                current.episodeNum?.toIntOrNull()?.let { "E%02d".format(it) },
            ).joinToString(" · ")
            if (code.isNotBlank()) Text(code, color = Color.White.copy(alpha = .75f), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.align(Alignment.TopStart).padding(start = 28.dp, top = 20.dp))
        }
        if (moreOpen) {
            LaunchedEffect(Unit) { runCatching { moreFocus.requestFocus() } }
            DialogScrim({ moreOpen = false }) {
                Text("More", color = Color(0xFFF2F4F8), fontSize = 20.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(bottom = 8.dp))
                val rowFocus = Modifier.focusRequester(moreFocus)
                if (current.contentKind != "live") Box(rowFocus) { DialogRow("Start over", "", true) { moreOpen = false; player.seekTo(0L) } }
                Box(if (current.contentKind == "live") rowFocus else Modifier) { DialogRow(if (stats) "Hide playback stats" else "Show playback stats", "", true) { moreOpen = false; stats = !stats } }
                DialogRow(if (fill) "Screen: Fill (cropped)  ›  show full picture" else "Screen: Fit  ›  fill the screen", "", true) { moreOpen = false; fill = !fill; prefs.edit().putBoolean("fill", fill).apply() }
                DialogRow("Playback mode: ${compat.label}  ›  try ${compat.next().label}", "", detail != null && switching == null) { moreOpen = false; applyCompat(compat.next()) }
                Text("Use if it stutters or shows no picture", color = Color(0xFFA8AEBE), fontSize = 12.sp, modifier = Modifier.padding(start = 12.dp, top = 9.dp))
            }
        }
        resumeAtMs?.let { resumeMs ->
            ResumePrompt(
                title = current.chromeTitle,
                subtitle = current.displaySubtitle,
                resumeMs = resumeMs,
                focus = resumeFocus,
                onResume = {
                    resumeAtMs = null
                    player.seekTo(resumeMs)
                    player.playWhenReady = true
                },
                onStartOver = {
                    resumeAtMs = null
                    player.seekTo(0L)
                    player.playWhenReady = true
                },
            )
        }
        switching?.let { label ->
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = .72f)), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(label, color = Color.White, fontSize = 28.sp, fontWeight = FontWeight.Bold)
                    Text("Opening the stream", color = Color.White.copy(alpha = .7f), modifier = Modifier.padding(top = 8.dp))
                }
            }
        }
        if (subtitlesOpen) {
            SubtitleDialog(
                api = api,
                launch = current,
                embedded = subtitleChoices,
                subtitlesOn = activeSubtitle != null,
                onClose = { subtitlesOpen = false },
                onOff = {
                    subtitlesOpen = false
                    if (external != null) {
                        applyExternalSubtitle(null)
                    } else {
                        player.trackSelectionParameters = player.trackSelectionParameters
                            .buildUpon()
                            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                            .build()
                    }
                },
            ) { vtt, language, label ->
                applyExternalSubtitle(ExternalSubtitle(vtt, language, label))
                subtitlesOpen = false
            }
        }
        if (audioOpen) {
            TrackDialog("AUDIO", current.chromeTitle, audioChoices, onClose = { audioOpen = false })
        }
        if (episodesOpen) {
            EpisodeDialog(current, onClose = { episodesOpen = false }, onPlay = { switchEpisode(it) })
        }
    }
    LaunchedEffect(controls) {
        if (controls && intro == null && resumeAtMs == null && !moreOpen) runCatching { seekFocus.requestFocus() }
    }
}

/** 10s taps; holding the remote accelerates to 30s and then 60s jumps. */
/** Server-made preview frame (one per 5 s, transcode modes only); blank until that frame exists. */
@Composable
private fun SeekThumb(api: PlaybackApi, id: String, ms: Long) {
    val ctx = LocalContext.current
    val idx = (ms / 5_000).toInt()
    val request = remember(id, idx) {
        ImageRequest.Builder(ctx)
            .data(api.absolute("/api/stream/transcode/$id-t${"%05d".format(idx)}.jpg"))
            .httpHeaders(NetworkHeaders.Builder().apply { mediaHeaders(api.token, api.cookies).forEach { (k, v) -> add(k, v) } }.build())
            .build()
    }
    AsyncImage(
        model = request,
        contentDescription = null,
        contentScale = ContentScale.Crop,
        modifier = Modifier.fillMaxSize().background(Color.Black).border(2.dp, Color.White, RoundedCornerShape(6.dp)),
    )
}

private class ScrubMem {
    var run = 0
    var dir = 0
    var lastPress = 0L
    var lastTarget: Long? = null
    var lastTargetAt = 0L
}

/** Round icon button; the focused one is named in the caption under the row (same as the Tizen player). */
@Composable
private fun CtlButton(
    icon: String,
    label: String,
    enabled: Boolean,
    main: Boolean = false,
    focus: FocusRequester? = null,
    up: FocusRequester? = null,
    onFocus: (String, Boolean) -> Unit,
    onClick: () -> Unit,
) {
    val size = if (main) 52.dp else 42.dp
    Button(
        onClick = onClick,
        enabled = enabled,
        shape = ButtonDefaults.shape(CircleShape),
        modifier = Modifier.size(size).let { if (focus != null) it.focusRequester(focus) else it }.focusProperties { if (up != null) this.up = up }.onFocusChanged { onFocus(label, it.isFocused) },
        colors = ButtonDefaults.colors(
            containerColor = Color.White.copy(alpha = if (main) .28f else .14f),
            contentColor = Color.White,
            focusedContainerColor = Color.White,
            focusedContentColor = Color(0xFF0B0D13),
            disabledContainerColor = Color.White.copy(alpha = .06f),
            disabledContentColor = Color.White.copy(alpha = .3f),
        ),
        contentPadding = PaddingValues(0.dp),
    ) { Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { GlyphIcon(icon, if (main) 26.dp else 20.dp, LocalContentColor.current) } }
}

private fun seekStep(repeatCount: Int): Long = when {
    repeatCount >= 20 -> 60_000L
    repeatCount >= 6 -> 30_000L
    else -> 10_000L
}

@Composable
private fun SeekBar(
    positionMs: Long,
    bufferedMs: Long,
    durationMs: Long,
    scrubbing: Boolean,
    preview: (@Composable (Long) -> Unit)?,
    focus: FocusRequester,
    down: FocusRequester,
    onScrub: (forward: Boolean, repeat: Int) -> Unit,
    onSelect: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val fraction = if (durationMs > 0) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
    val bufferedFraction = if (durationMs > 0) (bufferedMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
    Column(
        Modifier
            .fillMaxWidth()
            .focusRequester(focus)
            .focusProperties { this.down = down }
            .onFocusChanged { focused = it.isFocused }
            .onKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
                when (event.key) {
                    Key.DirectionLeft -> { onScrub(false, event.nativeKeyEvent.repeatCount); true }
                    Key.DirectionRight -> { onScrub(true, event.nativeKeyEvent.repeatCount); true }
                    Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> { onSelect(); true }
                    else -> false
                }
            }
            .focusable(),
    ) {
        if (scrubbing && preview != null) {
            // Zero-height anchor: the frame floats above the knob and may overflow upwards.
            BoxWithConstraints(Modifier.fillMaxWidth().height(0.dp)) {
                val w = 160.dp
                Box(Modifier.requiredSize(w, 90.dp).offset(x = (maxWidth * fraction - w / 2).coerceIn(0.dp, maxWidth - w), y = (-104).dp)) { preview(positionMs) }
            }
        }
        Box(
            Modifier
                .fillMaxWidth()
                .height(if (scrubbing) 7.dp else 4.dp)
                .background(Color.White.copy(alpha = .22f), RoundedCornerShape(50)),
        ) {
            Box(Modifier.fillMaxWidth(bufferedFraction).fillMaxHeight().background(Color.White.copy(alpha = .35f), RoundedCornerShape(50)))
            Box(Modifier.fillMaxWidth(fraction).fillMaxHeight().background(if (focused) Brand else Color.White, RoundedCornerShape(50)))
        }
        Row(Modifier.fillMaxWidth().padding(top = 8.dp)) {
            Text(
                clock(positionMs),
                color = if (scrubbing) Brand else Color.White.copy(alpha = .85f),
                fontSize = 13.sp,
                fontWeight = if (scrubbing) FontWeight.Bold else FontWeight.Normal,
                modifier = Modifier.weight(1f),
            )
            Text(if (durationMs > 0) "\u2212" + clock((durationMs - positionMs).coerceAtLeast(0L)) else "", color = Color(0xFFD5D9E4), fontSize = 13.sp)
        }
    }
}

private fun mediaHeaders(token: String?, cookies: String?): Map<String, String> = buildMap {
    token?.takeIf(String::isNotBlank)?.let { put("Authorization", "Bearer $it") }
    cookies?.takeIf(String::isNotBlank)?.let { put("Cookie", it) }
}

@Composable
private fun PlayerButton(label: String, enabled: Boolean, focus: FocusRequester? = null, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = if (focus != null) Modifier.focusRequester(focus) else Modifier,
        colors = ButtonDefaults.colors(
            containerColor = Color(0xFF1A2231),
            contentColor = Color.White,
            focusedContainerColor = Color.White,
            focusedContentColor = Color.Black,
            disabledContainerColor = Color(0xFF1A2231).copy(alpha = .45f),
            disabledContentColor = Color.White.copy(alpha = .35f),
        ),
        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 10.dp),
    ) { Text(label, fontWeight = FontWeight.Bold) }
}

@Composable
private fun ResumePrompt(
    title: String,
    subtitle: String?,
    resumeMs: Long,
    focus: FocusRequester,
    onResume: () -> Unit,
    onStartOver: () -> Unit,
) {
    Box(Modifier.fillMaxSize().background(Color(0xD9050810)), contentAlignment = Alignment.Center) {
        Column(
            Modifier.widthIn(max = 560.dp).background(Color(0xFF141B27), RoundedCornerShape(18.dp)).padding(32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text("Continue watching?", color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.Bold)
            Text(title, color = Color.White.copy(alpha = .8f), fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 8.dp))
            subtitle?.takeIf { it.isNotBlank() }?.let {
                Text(it, color = Color.White.copy(alpha = .6f), fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Row(Modifier.padding(top = 24.dp).focusGroup(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                PlayerButton("Resume from ${clock(resumeMs)}", true, focus, onResume)
                PlayerButton("Start over", true, onClick = onStartOver)
            }
        }
    }
}

@Composable
private fun TrackDialog(heading: String, title: String, choices: List<TrackChoice>, onClose: () -> Unit) {
    DialogScrim(onClose) {
        Text(heading.lowercase().replaceFirstChar { it.uppercase() }, color = Color(0xFFF2F4F8), fontSize = 20.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(bottom = 8.dp))
        LazyColumn(Modifier.weight(1f).focusGroup(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(choices, key = { it.key }) { choice ->
                DialogRow(choice.label, if (choice.selected) "Selected · ${choice.detail}" else choice.detail, true, choice.onSelect)
            }
        }
    }
}

@Composable
private fun SubtitleDialog(
    api: PlaybackApi,
    launch: PlaybackLaunch,
    embedded: List<TrackChoice>,
    subtitlesOn: Boolean,
    onClose: () -> Unit,
    onOff: () -> Unit,
    onSelect: (vttUrl: String, language: String?, label: String) -> Unit,
) {
    var hits by remember { mutableStateOf<List<SubtitleHit>>(emptyList()) }
    var status by remember { mutableStateOf("Searching subtitles…") }
    var loadingId by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(launch.imdbId, launch.tmdbId, launch.season, launch.episodeNum) {
        if (launch.imdbId.isNullOrBlank() && launch.tmdbId.isNullOrBlank()) {
            status = "This title has no IMDb id yet."
            hits = emptyList()
            return@LaunchedEffect
        }
        val response = runCatching {
            api.searchSubtitles(
                imdbId = launch.imdbId,
                tmdbId = launch.tmdbId,
                season = launch.season?.toIntOrNull()?.takeIf { it > 0 },
                episode = launch.episodeNum?.toIntOrNull()?.takeIf { it > 0 },
                type = if (launch.contentKind == "episode") "episode" else "movie",
                releaseFilter = null,
            )
        }
        response.onSuccess { body ->
            val tokens = releaseTokens(launch.releaseName.orEmpty())
            hits = body.results.sortedByDescending { subtitleScore(it, tokens) }
            status = when {
                !body.enabled -> body.error ?: "Subtitle search is not configured."
                hits.isEmpty() -> body.error ?: "No online subtitles found for this title."
                else -> ""
            }
        }.onFailure { error ->
            hits = emptyList()
            status = error.message ?: "Subtitle search failed."
        }
    }
    DialogScrim(onClose) {
        Text("SUBTITLES", color = Brand, fontSize = 12.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 2.sp)
        Text(launch.seriesTitle ?: launch.title, color = Color.White, fontSize = 28.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        launch.releaseName?.takeIf { it.isNotBlank() }?.let {
            Text(it, color = Color.White.copy(alpha = .65f), fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp, bottom = 12.dp))
        }
        LazyColumn(Modifier.weight(1f).focusGroup(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item(key = "off") {
                DialogRow("Off", if (subtitlesOn) "Hide subtitles" else "Selected", loadingId == null, onOff)
            }
            if (embedded.isNotEmpty()) {
                item(key = "embedded-heading") { SectionLabel("In this stream") }
                items(embedded, key = { it.key }) { choice ->
                    DialogRow(choice.label, if (choice.selected) "Selected · ${choice.detail}" else choice.detail, loadingId == null, choice.onSelect)
                }
            }
            item(key = "online-heading") { SectionLabel("Online") }
            if (status.isNotBlank()) {
                item(key = "status") { Text(status, color = Color.White.copy(alpha = .8f), modifier = Modifier.padding(vertical = 4.dp)) }
            }
            items(hits, key = { it.id + it.url }) { hit ->
                val label = "${hit.languageName.ifBlank { hit.language }} · ${hit.release}"
                DialogRow(
                    label,
                    if (loadingId == hit.id) "Loading…" else if (hit.hearingImpaired) "Hearing impaired" else "Select",
                    loadingId == null,
                ) {
                    if (loadingId == null) {
                        loadingId = hit.id
                        scope.launch {
                            runCatching {
                                api.loadSubtitle(SubtitleLoadRequest(hit.url, label, hit.language.ifBlank { "und" }, hit.release))
                            }.onSuccess { loaded ->
                                onSelect(api.absolute(loaded.vttUrl), loaded.language, loaded.label.ifBlank { label })
                            }.onFailure { error ->
                                status = error.message ?: "Could not load that subtitle."
                                loadingId = null
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(text.uppercase(), color = Color(0xFFA8AEBE), fontSize = 11.sp, letterSpacing = 2.sp, modifier = Modifier.padding(top = 16.dp, bottom = 5.dp))
}

@Composable
private fun EpisodeDialog(launch: PlaybackLaunch, onClose: () -> Unit, onPlay: (Int) -> Unit) {
    val seasons = remember(launch.episodes) {
        launch.episodes.map { it.season }.distinct().sortedBy { it.toIntOrNull() ?: 0 }
    }
    var season by remember(launch.season) { mutableStateOf(launch.season ?: seasons.firstOrNull().orEmpty()) }
    val visible = launch.episodes.mapIndexed { index, episode -> index to episode }.filter { it.second.season == season }
    DialogScrim(onClose) {
        Text(com.zende.androidtv.ui.tv.cleanName(launch.seriesTitle ?: "Episodes"), color = Color(0xFFF2F4F8), fontSize = 20.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text("Left and right change season", color = Color(0xFFA8AEBE), fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp, bottom = 10.dp))
        LazyRow(Modifier.focusGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(seasons, key = { it }) { item ->
                Button(
                    onClick = { season = item },
                    modifier = Modifier.onFocusChanged { if (it.isFocused) season = item }.padding(bottom = 12.dp),
                    colors = ButtonDefaults.colors(
                        containerColor = if (item == season) FocusBlue else Color(0xFF1A2231),
                        contentColor = Color.White,
                        focusedContainerColor = Color.White,
                        focusedContentColor = Color.Black,
                    ),
                ) { Text("Season $item", fontWeight = FontWeight.Bold) }
            }
        }
        LazyColumn(Modifier.weight(1f).focusGroup(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(visible, key = { it.second.playUrl }) { (index, episode) ->
                val current = index == launch.episodeIndex
                DialogRow(
                    "S${episode.season}E${episode.episodeNum}  ${episode.title}",
                    if (current) "Now playing" else "Play",
                    true,
                ) { onPlay(index) }
            }
        }
    }
}

@Composable
private fun DialogScrim(onClose: () -> Unit, content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
    val entry = remember { FocusRequester() }
    // Take focus when the panel opens: otherwise it stays on the control behind it (the seek bar).
    LaunchedEffect(Unit) { kotlinx.coroutines.delay(60); runCatching { entry.requestFocus() } }
    Box(Modifier.fillMaxSize()) {
        Column(
            Modifier.align(Alignment.CenterEnd).width(340.dp).fillMaxHeight().background(Color(0xFF0A0C12)).padding(horizontal = 28.dp, vertical = 36.dp)
                .focusRequester(entry).focusGroup(),
            content = content,
        )
    }
}

/** Tizen `.trow`: one line, white when focused, accent + check when selected. */
@Composable
private fun DialogRow(title: String, detail: String, enabled: Boolean, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val on = detail.startsWith("Selected") || detail == "Now playing"
    Text(
        (if (on) "✓  " else "") + title,
        color = if (focused) Color(0xFF0B0D13) else if (on) Color(0xFFFF4D94) else if (enabled) Color(0xFFF2F4F8) else Color(0xFFA8AEBE),
        fontSize = 14.sp, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal, maxLines = 1, overflow = TextOverflow.Ellipsis,
        modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp).clip(RoundedCornerShape(7.dp))
            .background(if (focused) Color.White else Color.Transparent)
            .onFocusChanged { focused = it.isFocused }.clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
    )
}

private fun languageName(code: String?): String? {
    val tag = code?.trim()?.takeIf { it.isNotBlank() && it != "und" } ?: return null
    return Locale.forLanguageTag(tag).getDisplayLanguage(Locale.ENGLISH).takeIf { it.isNotBlank() && it != tag } ?: tag.uppercase()
}

private fun channelLayout(count: Int): String? = when (count) {
    Format.NO_VALUE, 0 -> null
    1 -> "Mono"
    2 -> "Stereo"
    6 -> "5.1"
    8 -> "7.1"
    else -> "${count}ch"
}

private fun codecName(mime: String?): String? = when (mime) {
    null -> null
    MimeTypes.AUDIO_AAC -> "AAC"
    MimeTypes.VIDEO_H264 -> "H.264"
    MimeTypes.VIDEO_H265 -> "HEVC"
    MimeTypes.VIDEO_AV1 -> "AV1"
    MimeTypes.VIDEO_VP9 -> "VP9"
    MimeTypes.AUDIO_AC3 -> "Dolby Digital"
    MimeTypes.AUDIO_E_AC3, MimeTypes.AUDIO_E_AC3_JOC -> "Dolby Digital+"
    MimeTypes.AUDIO_TRUEHD -> "TrueHD"
    MimeTypes.AUDIO_DTS, MimeTypes.AUDIO_DTS_HD, MimeTypes.AUDIO_DTS_EXPRESS -> "DTS"
    MimeTypes.AUDIO_OPUS -> "Opus"
    MimeTypes.AUDIO_MPEG, MimeTypes.AUDIO_MPEG_L2 -> "MP3"
    MimeTypes.AUDIO_FLAC -> "FLAC"
    MimeTypes.APPLICATION_SUBRIP -> "SRT"
    MimeTypes.TEXT_SSA -> "ASS"
    MimeTypes.TEXT_VTT -> "WebVTT"
    MimeTypes.APPLICATION_PGS -> "PGS"
    MimeTypes.APPLICATION_VOBSUB -> "VobSub"
    MimeTypes.APPLICATION_TTML -> "TTML"
    else -> mime.substringAfter('/').uppercase()
}

private fun describeAudio(format: Format): String = listOfNotNull(
    format.label?.takeIf { it.isNotBlank() },
    languageName(format.language),
    channelLayout(format.channelCount),
).distinct().joinToString(" · ").ifBlank { "Track ${format.id ?: ""}".trim() }

private fun describeText(format: Format): String = listOfNotNull(
    format.label?.takeIf { it.isNotBlank() },
    languageName(format.language),
).distinct().joinToString(" · ").ifBlank { "Subtitle ${format.id ?: ""}".trim() }

private val bracketTokens = Regex("\\[([^\\]]+)]")

private fun releaseTokens(raw: String): List<String> = bracketTokens.findAll(raw)
    .flatMap { it.groupValues[1].split('/', '+', ',', ' ') }
    .map { it.trim() }
    .filter { it.length in 2..16 }
    .toList()

private fun subtitleScore(hit: SubtitleHit, tokens: List<String>): Int {
    val haystack = "${hit.release} ${hit.languageName}".lowercase()
    val matches = tokens.count { haystack.contains(it.lowercase()) }
    return matches * 10 + if (hit.hearingImpaired) 0 else 1
}

private fun clock(ms: Long): String {
    if (ms <= 0L) return "0:00"
    val total = (ms / 1000L).toInt()
    val hours = total / 3600
    val minutes = (total % 3600) / 60
    val seconds = total % 60
    return if (hours > 0) "%d:%02d:%02d".format(hours, minutes, seconds) else "%d:%02d".format(minutes, seconds)
}
