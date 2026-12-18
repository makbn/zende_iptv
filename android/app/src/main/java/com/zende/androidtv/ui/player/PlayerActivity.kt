package com.zende.androidtv.ui.player

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import android.view.KeyEvent
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.tv.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.zende.androidtv.api.ChannelApi
import com.zende.androidtv.api.UserApi
import com.zende.androidtv.api.ZendeApiFactory
import com.zende.androidtv.model.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.runtime.Composable
import androidx.compose.animation.core.animateFloat
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView
import com.zende.androidtv.ui.theme.ZendeTheme
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first

class PlayerActivity : ComponentActivity() {
    /** Live player hook: receives remote key codes before the view hierarchy (channel up/down, digits, last channel). */
    var keyHandler: ((Int) -> Boolean)? = null

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0 && keyHandler?.invoke(event.keyCode) == true) return true
        return super.dispatchKeyEvent(event)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val url0 = intent.getStringExtra(EXTRA_URL).orEmpty()
        val token0 = intent.getStringExtra(EXTRA_TOKEN)
        val cookies0 = intent.getStringExtra(EXTRA_COOKIES)
        val contentType0 = intent.getStringExtra(CONTENT_TYPE)
        val title0 = intent.getStringExtra(EXTRA_TITLE).orEmpty()
        setContent {
            // Device-independent size: the layouts here are written for a 960 dp-wide canvas (2 px per dp on a 1080p TV).
            val base = androidx.compose.ui.platform.LocalDensity.current
            val canvas = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp * base.density / 960f
            androidx.compose.runtime.CompositionLocalProvider(androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(canvas, base.fontScale)) {
            ZendeTheme {
                // The player screen opens at once; a stream that is still being prepared shows a loader instead of a toast on the previous screen.
                var ready by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(if (url0.isNotBlank()) PlaybackReady(url0, contentType0 ?: "live", token0, cookies0, PlaybackHandoff.launch) else null) }
                if (ready == null) {
                    androidx.compose.runtime.LaunchedEffect(Unit) {
                        val r = PlaybackHandoff.ready.filterNotNull().first()
                        if (r.error != null) { android.widget.Toast.makeText(this@PlayerActivity, r.error, android.widget.Toast.LENGTH_LONG).show(); finish() } else ready = r
                    }
                    PlayerLoading(title0)
                } else {
                    val r = ready!!
                    val launch = (r.launch ?: PlaybackHandoff.launch)?.takeIf { it.isVod }
                    val liveUpstream = (r.launch ?: PlaybackHandoff.launch)?.takeIf { !it.isVod }?.upstreamUrl
                    if (launch != null && r.url.isNotBlank()) VodPlayer(r.url, r.token, r.cookies, launch)
                    else VideoPlayer(r.url, r.contentType, r.token, r.cookies, liveUpstream)
                }
            }
            }
        }
    }

    override fun onDestroy() {
        if (PlaybackHandoff.ready.value == null) PlaybackHandoff.onCancel?.invoke() // closed while the stream was still preparing
        super.onDestroy()
    }

    companion object {
        const val EXTRA_TITLE = "title"
        const val EXTRA_URL = "url"
        const val CONTENT_TYPE = "contentType"
        const val EXTRA_TOKEN = "token"
        const val EXTRA_COOKIES = "cookies"
    }
}

@OptIn(UnstableApi::class)
@Composable
private fun VideoPlayer(url: String, contentType: String, token: String?, cookies: String?, liveUpstream: String?) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val headers = buildMap {
        token?.takeIf(String::isNotBlank)?.let { put("Authorization", "Bearer $it") }
        cookies?.takeIf(String::isNotBlank)?.let { put("Cookie", it) }
    }
    val dataSource = remember { DefaultHttpDataSource.Factory().setDefaultRequestProperties(headers).setAllowCrossProtocolRedirects(true) }
    val player = remember(url) {
        ExoPlayer.Builder(context).setMediaSourceFactory(DefaultMediaSourceFactory(context).setDataSourceFactory(dataSource)).build().apply {
            if ("live" == contentType) {
                setMediaSource(HlsMediaSource.Factory(dataSource).createMediaSource(MediaItem.fromUri(url)))
            }else{
                setMediaItem(MediaItem.fromUri(url))
            }

            prepare(); playWhenReady = true
            addListener(object : androidx.media3.common.Player.Listener {
                override fun onPlayerError(error: PlaybackException) {
                    super.onPlayerError(error)
                    error.printStackTrace();
                }
            })
        }
    }

    DisposableEffect(player) { onDispose { player.release() } }

    // Live zapping, same as the Tizen app: CH+/CH- step through your favourites, digits jump to that position, 0 / last-channel goes back.
    val zapOn = contentType == "live" && liveUpstream != null
    val scope = rememberCoroutineScope()
    val factory = remember { ZendeApiFactory(context.applicationContext) }
    var favourites by remember { mutableStateOf<List<Channel>?>(null) }
    var currentUpstream by remember { mutableStateOf(liveUpstream) }
    var lastChannel by remember { mutableStateOf<Channel?>(null) }
    var currentChannel by remember { mutableStateOf<Channel?>(null) }
    var digits by remember { mutableStateOf("") }
    var label by remember { mutableStateOf<String?>(null) }
    suspend fun favouriteList(): List<Channel> = favourites ?: runCatching { UserApi(factory).favorites().filter { it.isLive } }.getOrDefault(emptyList()).also { favourites = it }
    fun tune(channel: Channel) {
        scope.launch {
            label = channel.displayTitle
            runCatching { ChannelApi(factory).createStream(channel) }.onSuccess { session ->
                lastChannel = currentChannel ?: favouriteList().firstOrNull { it.url == currentUpstream }
                currentChannel = channel
                currentUpstream = channel.url
                val next = factory.session.serverUrl + "api/stream/proxy/${session.id}"
                player.setMediaSource(HlsMediaSource.Factory(dataSource).createMediaSource(MediaItem.fromUri(next)))
                player.prepare(); player.playWhenReady = true
            }.onFailure { label = "Could not open ${channel.displayTitle}" }
            delay(2_500); label = null
        }
    }
    fun step(delta: Int) = scope.launch {
        val list = favouriteList()
        if (list.isEmpty()) return@launch
        val at = list.indexOfFirst { it.url == currentUpstream }
        tune(list[(at + delta + list.size) % list.size])
    }
    if (zapOn) {
        DisposableEffect(Unit) {
            val activity = context as? PlayerActivity
            activity?.keyHandler = { code ->
                when (code) {
                    KeyEvent.KEYCODE_CHANNEL_UP -> { step(1); true }
                    KeyEvent.KEYCODE_CHANNEL_DOWN -> { step(-1); true }
                    KeyEvent.KEYCODE_LAST_CHANNEL -> { lastChannel?.let(::tune); true }
                    in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 -> { digits += (code - KeyEvent.KEYCODE_0); true }
                    in KeyEvent.KEYCODE_NUMPAD_0..KeyEvent.KEYCODE_NUMPAD_9 -> { digits += (code - KeyEvent.KEYCODE_NUMPAD_0); true }
                    else -> false
                }
            }
            onDispose { activity?.keyHandler = null }
        }
        LaunchedEffect(digits) {
            if (digits.isEmpty()) return@LaunchedEffect
            delay(1_800)
            val n = digits.toIntOrNull() ?: 0
            digits = ""
            val list = favouriteList()
            when {
                n == 0 -> lastChannel?.let(::tune) ?: run { label = "No previous channel"; delay(2_500); label = null }
                list.getOrNull(n - 1) != null -> tune(list[n - 1])
                else -> { label = "No channel $n in your favourites"; delay(2_500); label = null }
            }
        }
    }
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        AndroidView(factory = { context -> PlayerView(context).apply { this.player = player; useController = true; requestFocus() } }, modifier = Modifier.fillMaxSize())
        if (digits.isNotEmpty()) Text(digits, color = Color.White, fontSize = 48.sp, modifier = Modifier.align(Alignment.TopEnd).padding(48.dp).background(Color(0xCC1A2231), RoundedCornerShape(12.dp)).padding(horizontal = 24.dp, vertical = 8.dp))
        label?.let { Text(it, color = Color.White, fontSize = 20.sp, modifier = Modifier.align(Alignment.TopCenter).padding(top = 36.dp).background(Color(0xCC1A2231), RoundedCornerShape(12.dp)).padding(horizontal = 18.dp, vertical = 10.dp)) }
    }
}

/** Black screen with the title and a spinning ring, like the Samsung player while it starts. */
@Composable
private fun PlayerLoading(title: String) {
    val spin = androidx.compose.animation.core.rememberInfiniteTransition(label = "spin").animateFloat(0f, 360f, androidx.compose.animation.core.infiniteRepeatable(androidx.compose.animation.core.tween(1000, easing = androidx.compose.animation.core.LinearEasing)), label = "a").value
    androidx.compose.foundation.layout.Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = androidx.compose.ui.Alignment.Center) {
        androidx.compose.foundation.layout.Column(horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally) {
            androidx.compose.foundation.Canvas(Modifier.size(40.dp)) {
                val w = 4.dp.toPx()
                drawArc(Color.White.copy(alpha = .25f), 0f, 360f, false, androidx.compose.ui.geometry.Offset(w / 2, w / 2), androidx.compose.ui.geometry.Size(size.width - w, size.height - w), style = androidx.compose.ui.graphics.drawscope.Stroke(w))
                drawArc(Color(0xFFFF4D94), spin, 90f, false, androidx.compose.ui.geometry.Offset(w / 2, w / 2), androidx.compose.ui.geometry.Size(size.width - w, size.height - w), style = androidx.compose.ui.graphics.drawscope.Stroke(w, cap = androidx.compose.ui.graphics.StrokeCap.Round))
            }
            if (title.isNotBlank()) androidx.tv.material3.Text(com.zende.androidtv.ui.tv.cleanName(title), color = Color.White.copy(alpha = .7f), fontSize = 14.sp, modifier = Modifier.padding(top = 16.dp))
        }
    }
}
