package com.zende.androidtv.ui.tv

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView
import androidx.tv.material3.Text
import com.zende.androidtv.model.Channel
import com.zende.androidtv.ui.ZendeImage
import com.zende.androidtv.ui.player.GlyphIcon
import kotlinx.coroutines.delay

/** Picker: up to 6 live channels (favorites, or search), then "Watch". Same layout as Tizen `multiPick`. */
@Composable
fun TvMultiPick(results: List<Channel>, onSearch: (String) -> Unit, onWatch: (List<Channel>) -> Unit, onBack: () -> Unit, onToast: (String) -> Unit) {
    BackHandler(onBack = onBack)
    var text by remember { mutableStateOf("") }
    var sel by remember { mutableStateOf<List<Channel>>(emptyList()) }
    val searchReq = remember { FocusRequester() }
    val first = remember { FocusRequester() }
    val watchReq = remember { FocusRequester() }
    LaunchedEffect(text) { delay(450); onSearch(text) }
    LaunchedEffect(Unit) { runCatching { searchReq.requestFocus() } }
    Box(Modifier.fillMaxSize()) {
        LazyColumn(contentPadding = PaddingValues(start = 96.dp, end = 96.dp, top = 400.dp, bottom = 90.dp), modifier = Modifier.fillMaxSize()) {
            itemsIndexed(results, key = { i, c -> "$i-${c.url}" }) { i, ch ->
                var focused by remember { mutableStateOf(false) }
                val on = sel.any { it.url == ch.url }
                val shape = RoundedCornerShape(18.dp)
                Row(
                    (if (i == 0) Modifier.focusRequester(first) else Modifier).fillMaxWidth().padding(bottom = 14.dp).clip(shape)
                        .background(if (on) Color(0x473B5BDB) else Color.White.copy(alpha = if (focused) .14f else .05f))
                        .border(3.dp, if (focused) Color.White else Color.Transparent, shape)
                        .onFocusChanged { focused = it.isFocused }
                        .clickable { if (on) sel = sel.filter { it.url != ch.url } else if (sel.size >= 6) onToast("You can watch up to 6 channels at once") else sel = sel + ch }
                        .padding(horizontal = 22.dp, vertical = 18.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(28.dp),
                ) {
                    Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                        Box(Modifier.size(88.dp).clip(RoundedCornerShape(14.dp)).background(Color(0xFF161B27)), contentAlignment = Alignment.Center) {
                            if (!ch.tvgLogo.isNullOrBlank()) ZendeImage(ch.tvgLogo, null, Modifier.fillMaxSize(), ContentScale.Fit) else Text(ch.name.take(1), color = Color(0xFF8A93A8), fontSize = 38.sp)
                        }
                        Column {
                            Text(cleanName(ch.name), color = Tv.Fg, fontSize = 28.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(tidy(ch.groupTitle ?: "Live TV"), color = Color(0xFF8E97AD), fontSize = 21.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    Text(if (on) "✓  Selected" else "Select", color = if (on) Color.White else Tv.NavText, fontSize = 24.sp,
                        modifier = Modifier.clip(RoundedCornerShape(50)).background(if (on) Color(0xFF3B5BDB) else Color.White.copy(alpha = .1f)).padding(horizontal = 26.dp, vertical = 10.dp))
                }
            }
        }
        if (results.isEmpty()) Text("No live channels found.", color = Tv.Mut, fontSize = 28.sp, modifier = Modifier.padding(start = 96.dp, top = 420.dp))
        Column(Modifier.fillMaxWidth().padding(top = 104.dp).height(286.dp).background(Tv.Bg).padding(horizontal = 96.dp)) {
            Text("Watch multiple channels", color = Tv.Fg, fontSize = 44.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 30.dp))
            Text("Pick up to 6 live channels and watch them together. One has sound at a time.", color = Tv.Mut, fontSize = 24.sp, modifier = Modifier.padding(top = 2.dp, bottom = 10.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                TvSearchBox(text, "Search live channels (or leave empty for your favorites)", { text = it }, Modifier.width(1000.dp), searchReq, down = if (results.isNotEmpty()) first else null, right = watchReq)
                androidx.compose.foundation.layout.Spacer(Modifier.weight(1f))
                TvHeroButton(if (sel.isEmpty()) "Select channels to watch" else "▶  Watch ${sel.size} channel" + if (sel.size == 1) "" else "s", primary = sel.isNotEmpty(), modifier = Modifier.focusRequester(watchReq)) { if (sel.isEmpty()) onToast("Select at least one channel") else onWatch(sel) }
            }
        }
    }
}

/** Board: a grid of live tiles, OK picks which one has sound (Tizen `board`). */
@androidx.annotation.OptIn(UnstableApi::class)
@Composable
fun TvMultiBoard(channels: List<Channel>, streamUrl: suspend (Channel) -> String?, headers: Map<String, String>, onExit: () -> Unit) {
    BackHandler(onBack = onExit)
    val n = channels.size
    val cols = if (n == 1) 1 else if (n <= 4) 2 else 3
    val rowsN = (n + cols - 1) / cols
    var focus by remember { mutableStateOf(0) }
    var audio by remember { mutableStateOf(0) }
    val reqs = remember(n) { List(n) { FocusRequester() } }
    LaunchedEffect(n) { runCatching { reqs[0].requestFocus() } }
    BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black).padding(14.dp)) {
        val tileW = (maxWidth - 10.dp * (cols - 1)) / cols
        val tileH = (maxHeight - 10.dp * (rowsN - 1)) / rowsN
        channels.forEachIndexed { i, ch ->
            val r = i / cols; val c = i % cols
            var status by remember(ch.url) { mutableStateOf("Starting…") }
            val ctx = LocalContext.current
            val player = remember(ch.url) {
                ExoPlayer.Builder(ctx).setMediaSourceFactory(DefaultMediaSourceFactory(DefaultHttpDataSource.Factory().setDefaultRequestProperties(headers).setAllowCrossProtocolRedirects(true))).build().apply { volume = 0f; playWhenReady = true }
            }
            LaunchedEffect(ch.url) {
                val url = streamUrl(ch)
                if (url == null) status = "Could not start this channel" else { player.setMediaItem(MediaItem.fromUri(url)); player.prepare() }
            }
            DisposableEffect(ch.url) {
                val l = object : androidx.media3.common.Player.Listener {
                    override fun onIsPlayingChanged(isPlaying: Boolean) { if (isPlaying) status = "" }
                    override fun onPlayerError(error: androidx.media3.common.PlaybackException) { status = "Stream unavailable" }
                }
                player.addListener(l)
                onDispose { player.removeListener(l); player.release() }
            }
            LaunchedEffect(audio) { player.volume = if (audio == i) 1f else 0f }
            val shape = RoundedCornerShape(14.dp)
            Box(
                Modifier.offset(x = (tileW + 10.dp) * c, y = (tileH + 10.dp) * r).size(tileW, tileH).clip(shape).background(Color(0xFF0B0D13))
                    .border(4.dp, if (focus == i) Color.White else Color.Transparent, shape)
                    .focusRequester(reqs[i]).onFocusChanged { if (it.isFocused) focus = i }.clickable { audio = i },
            ) {
                AndroidView({ PlayerView(it).apply { useController = false; this.player = player; resizeMode = androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_FIT } }, Modifier.fillMaxSize())
                Row(Modifier.align(Alignment.BottomStart).padding(14.dp).clip(RoundedCornerShape(8.dp)).background(if (audio == i) Color(0xD93B5BDB) else Color.Black.copy(alpha = .6f)).padding(horizontal = 14.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(if (audio == i) "🔊" else "🔈", fontSize = 22.sp)
                    Text(cleanName(ch.name), color = Color.White, fontSize = 22.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (status.isNotEmpty()) Text(status, color = Color(0xFFCFD6E6), fontSize = 26.sp, modifier = Modifier.align(Alignment.Center))
            }
        }
        Text("◀ ▲ ▼ ▶  Move      OK  Sound      Back  Exit", color = Color(0xFFCFD6E6), fontSize = 22.sp,
            modifier = Modifier.align(Alignment.TopCenter).padding(top = 4.dp).clip(RoundedCornerShape(50)).background(Color.Black.copy(alpha = .55f)).padding(horizontal = 22.dp, vertical = 8.dp))
    }
}
