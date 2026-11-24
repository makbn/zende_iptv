package com.zende.androidtv.ui.player

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.fillMaxHeight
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
import kotlinx.coroutines.launch

/** What ExoPlayer is actually fed; [fallback] is the server remux used when the device can't decode [url]. */
private data class PlaybackSource(val url: String, val mimeType: String?, val fallback: PlaybackSource? = null)

private data class ExternalSubtitle(val url: String, val language: String?, val label: String)

private data class TrackChoice(val key: String, val label: String, val detail: String, val selected: Boolean, val onSelect: () -> Unit)

private const val RESUME_PROMPT_MIN_SECONDS = 60.0
private const val PROGRESS_SAVE_INTERVAL_MS = 15_000L
private const val PROGRESS_MIN_SECONDS = 5.0

@OptIn(UnstableApi::class)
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
            }

            override fun onPlayerError(error: PlaybackException) {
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

    suspend fun loadSession(id: String, launch: PlaybackLaunch, resumeFromMs: Long? = null) {
        val info = runCatching { api.session(id) }.getOrNull()
        dataSource.setDefaultRequestProperties(mediaHeaders(api.token, api.cookies))
        sessionId = id
        detail = info
        current = launch.withSession(info?.playback)
        external = null
        if (info == null) {
            play(PlaybackSource(api.absolute("/api/stream/proxy/$id"), null), resumeFromMs ?: 0L)
            return
        }
        val resumeSeconds = info.resumePositionSeconds ?: 0.0
        val durationSeconds = info.playback?.durationSeconds ?: launch.durationSeconds ?: 0
        val nearEnd = durationSeconds > 0 && resumeSeconds >= durationSeconds - 30
        if (resumeFromMs == null && resumeSeconds >= RESUME_PROMPT_MIN_SECONDS && !nearEnd) {
            resumeAtMs = (resumeSeconds * 1000).toLong()
            play(sourceFor(id, info), 0L, autoPlay = false)
        } else {
            resumeAtMs = null
            play(sourceFor(id, info), resumeFromMs ?: 0L)
        }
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
        delay(700)
        player.seekTo(target)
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
                watchId ?: api.open(StreamSessionRequest(url = target.upstreamUrl, title = target.chromeTitle, meta = target.toMeta())).id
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

    LaunchedEffect(endedTick) {
        if (endedTick == 0) return@LaunchedEffect
        if (current.contentKind == "episode" && canGo(current.next, current.episodeIndex + 1)) {
            goToNeighbor(current.next, current.episodeIndex + 1)
        }
    }
    LaunchedEffect(playerError) {
        val error = playerError ?: return@LaunchedEffect
        val fallback = source?.fallback
        if (fallback != null) {
            notice = null
            play(fallback, player.currentPosition)
        } else {
            notice = error.message ?: "Playback failed."
        }
    }
    // Every audio track in the file is undecodable here (e.g. DTS on most TVs): let the server remux to AAC.
    LaunchedEffect(tracks) {
        val audio = tracks.groups.filter { it.type == C.TRACK_TYPE_AUDIO }
        if (audio.isEmpty() || audio.any { it.isSupported }) return@LaunchedEffect
        val fallback = source?.fallback
        when {
            fallback != null -> play(fallback, player.currentPosition)
            detail?.playback?.selectedAudioIndex == null && sessionId.isNotBlank() -> serverAudio(0)
        }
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
            subtitlesOpen -> subtitlesOpen = false
            audioOpen -> audioOpen = false
            episodesOpen -> episodesOpen = false
            else -> (context as? android.app.Activity)?.finish()
        }
    }

    fun scrub(deltaMs: Long) {
        val base = scrubTarget ?: player.currentPosition
        val max = player.duration.takeIf { it > 0 } ?: Long.MAX_VALUE
        scrubTarget = (base + deltaMs).coerceIn(0L, max)
        showControls()
    }

    fun commitScrub() {
        scrubTarget?.let(player::seekTo)
        scrubTarget = null
    }

    val overlayOpen = subtitlesOpen || episodesOpen || audioOpen || resumeAtMs != null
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
                    if (intro != null) {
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
        if (controls && resumeAtMs == null) {
            Column(modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Color(0xC0000000)).padding(horizontal = 48.dp, vertical = 22.dp)) {
                Text(current.chromeTitle, color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                current.displaySubtitle?.takeIf { it.isNotBlank() }?.let {
                    Text(it, color = Color.White.copy(alpha = .8f), fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp))
                }
                SeekBar(
                    positionMs = scrubTarget ?: position,
                    bufferedMs = buffered,
                    durationMs = duration,
                    scrubbing = scrubTarget != null,
                    focus = seekFocus,
                    onScrub = { forward, repeat -> scrub(if (forward) seekStep(repeat) else -seekStep(repeat)) },
                    onSelect = {
                        if (scrubTarget != null) commitScrub() else player.playWhenReady = !player.playWhenReady
                        showControls()
                    },
                )
                Row(Modifier.padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    val isEpisode = current.contentKind == "episode"
                    if (isEpisode) {
                        PlayerButton("Prev", canGo(current.previous, current.episodeIndex - 1)) {
                            goToNeighbor(current.previous, current.episodeIndex - 1)
                        }
                    }
                    PlayerButton("« 10s", true) { scrub(-10_000) }
                    PlayerButton(if (playing) "Pause" else "Play", true, playFocus) {
                        player.playWhenReady = !player.playWhenReady
                    }
                    PlayerButton("30s »", true) { scrub(30_000) }
                    if (isEpisode) {
                        PlayerButton("Next", canGo(current.next, current.episodeIndex + 1)) {
                            goToNeighbor(current.next, current.episodeIndex + 1)
                        }
                        PlayerButton("Episodes", current.episodes.isNotEmpty()) { episodesOpen = true }
                    }
                    if (audioChoices.size > 1) PlayerButton("Audio", switching == null) { audioOpen = true }
                    PlayerButton("Subtitles", true) { subtitlesOpen = true }
                    listOfNotNull(activeAudio, activeSubtitle?.let { "CC $it" }).joinToString("  ·  ").takeIf { it.isNotBlank() }?.let {
                        Text(it, color = Color.White.copy(alpha = .8f), fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.align(Alignment.CenterVertically).padding(start = 8.dp))
                    }
                }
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
        if (controls && intro == null && resumeAtMs == null) runCatching { seekFocus.requestFocus() }
    }
}

/** 10s taps; holding the remote accelerates to 30s and then 60s jumps. */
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
    focus: FocusRequester,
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
        Box(
            Modifier
                .fillMaxWidth()
                .height(if (focused) 10.dp else 5.dp)
                .background(Color.White.copy(alpha = .22f), RoundedCornerShape(50)),
        ) {
            Box(Modifier.fillMaxWidth(bufferedFraction).fillMaxHeight().background(Color.White.copy(alpha = .35f), RoundedCornerShape(50)))
            Box(Modifier.fillMaxWidth(fraction).fillMaxHeight().background(if (focused) Brand else Color.White, RoundedCornerShape(50)))
        }
        Row(Modifier.fillMaxWidth().padding(top = 6.dp)) {
            Text(
                clock(positionMs),
                color = if (scrubbing) Brand else Color.White.copy(alpha = .85f),
                fontSize = 13.sp,
                fontWeight = if (scrubbing) FontWeight.Bold else FontWeight.Normal,
            )
            Text(
                if (focused) "◀ ▶ seek  ·  OK ${if (scrubbing) "jump" else "play/pause"}" else "",
                color = Color.White.copy(alpha = .5f),
                fontSize = 12.sp,
                modifier = Modifier.weight(1f).padding(horizontal = 12.dp),
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            )
            Text("-${clock((durationMs - positionMs).coerceAtLeast(0L))}  /  ${clock(durationMs)}", color = Color.White.copy(alpha = .7f), fontSize = 13.sp)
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
        Text(heading, color = Brand, fontSize = 12.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 2.sp)
        Text(title, color = Color.White, fontSize = 28.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(bottom = 16.dp))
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
    Text(text.uppercase(), color = Color.White.copy(alpha = .55f), fontSize = 12.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 1.5.sp, modifier = Modifier.padding(top = 12.dp, bottom = 2.dp))
}

@Composable
private fun EpisodeDialog(launch: PlaybackLaunch, onClose: () -> Unit, onPlay: (Int) -> Unit) {
    val seasons = remember(launch.episodes) {
        launch.episodes.map { it.season }.distinct().sortedBy { it.toIntOrNull() ?: 0 }
    }
    var season by remember(launch.season) { mutableStateOf(launch.season ?: seasons.firstOrNull().orEmpty()) }
    val visible = launch.episodes.mapIndexed { index, episode -> index to episode }.filter { it.second.season == season }
    DialogScrim(onClose) {
        Text(launch.seriesTitle ?: "Episodes", color = Color.White, fontSize = 28.sp, fontWeight = FontWeight.Bold)
        Text("Left and right change season. Up and down choose an episode.", color = Color.White.copy(alpha = .65f), modifier = Modifier.padding(top = 4.dp, bottom = 12.dp))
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
    Box(Modifier.fillMaxSize().background(Color(0xE6050810))) {
        Column(
            Modifier.fillMaxSize().padding(horizontal = 72.dp, vertical = 48.dp),
            content = content,
        )
    }
}

@Composable
private fun DialogRow(title: String, detail: String, enabled: Boolean, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.fillMaxWidth(),
        colors = ButtonDefaults.colors(
            containerColor = Color(0xFF141B27),
            contentColor = Color.White,
            focusedContainerColor = Color.White,
            focusedContentColor = Color.Black,
        ),
        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 12.dp),
    ) {
        Column(Modifier.fillMaxWidth()) {
            Text(title, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(detail, fontSize = 12.sp, color = Color.White.copy(alpha = .7f))
        }
    }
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
