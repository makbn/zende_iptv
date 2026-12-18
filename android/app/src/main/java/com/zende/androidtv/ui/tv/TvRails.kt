package com.zende.androidtv.ui.tv

import androidx.compose.animation.Crossfade
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import com.zende.androidtv.model.Channel
import com.zende.androidtv.model.MediaMetadata
import com.zende.androidtv.ui.ZendeImage
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

data class TvItem(val channel: Channel, val sub: String? = null, val tag: Any? = null, val resume: Boolean = false)
data class TvShelf(val title: String, val items: List<TvItem>)

@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
/** Hero + rails home layout, same geometry as the Tizen `railsScreen` (1920 × 1080 canvas). */
@Composable
fun TvRails(
    shelves: List<TvShelf>,
    emptyMessage: String,
    heroMeta: suspend (Channel) -> MediaMetadata?,
    onOpen: (TvItem) -> Unit,
    onScrolled: (Boolean) -> Unit = {},
    onPrefetch: (Channel) -> Unit = {},
) {
    val shelves = shelves.filter { it.items.isNotEmpty() }
    if (shelves.isEmpty()) {
        Box(Modifier.fillMaxSize().padding(top = 300.dp, start = 96.dp)) { Text(emptyMessage, color = Tv.Mut, fontSize = 28.sp) }
        return
    }
    val scope = rememberCoroutineScope()
    val colState = rememberLazyListState()
    val first = remember { FocusRequester() }
    val rowStates = shelves.map { rememberLazyListState() }
    val scrolled by remember { derivedStateOf { colState.firstVisibleItemIndex > 0 } }
    LaunchedEffect(scrolled) { onScrolled(scrolled) }

    // Hero follows focus (settled 180 ms after the last D-pad move); until then it shows the first title, like Tizen.
    var focusedItem by remember { mutableStateOf<TvItem?>(null) }
    var pending by remember { mutableStateOf<TvItem?>(null) }
    LaunchedEffect(pending) { pending?.let { delay(180); focusedItem = it } }
    val heroItem = focusedItem ?: shelves.first().items.first()
    val heroCh = heroItem.channel
    val heroLabel = if (focusedItem == null) shelves.first().title.uppercase() else ""
    // Load the pages of the titles around the focus ahead of time so opening one is instant.
    var near by remember { mutableStateOf<List<Channel>>(emptyList()) }
    LaunchedEffect(near) { delay(250); near.forEach(onPrefetch) }
    var md by remember { mutableStateOf<MediaMetadata?>(null) }
    LaunchedEffect(heroCh) { md = null; md = runCatching { heroMeta(heroCh) }.getOrNull() }

    // Tizen starts on the first rail, not on the hero buttons.
    LaunchedEffect(Unit) { delay(80); runCatching { first.requestFocus() } }
    Box(Modifier.fillMaxSize().focusGroup().focusRestorer { first }) {
        Hero(heroCh, heroLabel, md, Modifier.alpha(if (scrolled) 0f else 1f), onPlay = { onOpen(heroItem) })
        Box(Modifier.fillMaxSize().padding(top = 640.dp).clipToBounds()) {
            LazyColumn(state = colState, modifier = Modifier.fillMaxSize()) {
                itemsIndexed(shelves, key = { i, s -> "$i-${s.title}" }) { rowIdx, shelf ->
                    Column {
                        Text(shelf.title, color = Tv.Fg, fontSize = 36.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 96.dp, top = 10.dp, bottom = 12.dp))
                        LazyRow(
                            state = rowStates[rowIdx],
                            contentPadding = PaddingValues(start = 96.dp, end = 96.dp, top = 14.dp, bottom = 26.dp),
                            horizontalArrangement = Arrangement.spacedBy(24.dp),
                        ) {
                            itemsIndexed(shelf.items.take(40), key = { i, it -> "$i-${it.channel.url}" }) { colIdx, item ->
                                TvCard(
                                    item,
                                    modifier = if (rowIdx == 0 && colIdx == 0) Modifier.focusRequester(first) else Modifier,
                                    onFocus = {
                                        pending = item
                                        near = if (item.resume) emptyList() else shelf.items.subList((colIdx - 1).coerceAtLeast(0), (colIdx + 5).coerceAtMost(shelf.items.size)).filter { !it.resume }.map { it.channel }
                                        scope.launch { rowStates[rowIdx].animateScrollToItem(colIdx) }
                                        scope.launch { colState.animateScrollToItem(rowIdx) }
                                    },
                                ) { onOpen(item) }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Hero(ch: Channel, label: String, md: MediaMetadata?, modifier: Modifier, onPlay: () -> Unit) {
    val backdrop = md?.backdropUrl?.takeIf { it.isNotBlank() } ?: ch.homeMetadata?.backdropUrl?.takeIf { it.isNotBlank() }
    val poster = md?.posterUrl?.takeIf { it.isNotBlank() } ?: ch.homeMetadata?.posterUrl?.takeIf { it.isNotBlank() }
    val art = when {
        backdrop != null -> "b:$backdrop"
        poster != null && ch.isVod -> "p:$poster"
        else -> "l:${ch.tvgLogo.orEmpty()}"
    }
    Box(modifier.fillMaxWidth().height(700.dp)) {
        Crossfade(art, label = "heroArt") { a ->
            Box(Modifier.fillMaxSize().background(Color(0xFF10131C))) {
                when (a.take(2)) {
                    "b:" -> ZendeHeroImage(a.drop(2), Modifier.fillMaxSize(), Alignment.TopCenter)
                    "p:" -> {
                        ZendeHeroImage(a.drop(2), Modifier.fillMaxSize().blur(28.dp).alpha(.45f), Alignment.Center)
                        ZendeHeroImage(a.drop(2), Modifier.align(Alignment.TopEnd).offset(x = (-180).dp, y = 170.dp).size(300.dp, 450.dp).clip(RoundedCornerShape(20.dp)), Alignment.Center)
                    }
                    else -> {
                        Box(Modifier.fillMaxSize().background(nameGradient(ch.name)))
                        ZendeHeroImage(a.drop(2).ifBlank { null }, Modifier.align(Alignment.CenterEnd).padding(end = 240.dp).size(420.dp, 260.dp), Alignment.Center, ContentScale.Fit)
                    }
                }
            }
        }
        Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(0f to Tv.Bg, .34f to Tv.Bg.copy(alpha = .88f), .68f to Tv.Bg.copy(alpha = .25f), 1f to Tv.Bg.copy(alpha = .05f))))
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Color.Transparent, .5f to Color.Transparent, .82f to Tv.Bg.copy(alpha = .6f), 1f to Tv.Bg)))
        Box(Modifier.fillMaxWidth().height(154.dp).background(Brush.verticalGradient(listOf(Tv.Bg.copy(alpha = .7f), Color.Transparent))))
        Column(Modifier.offset(x = 96.dp, y = 150.dp).width(860.dp)) {
            Text(label, color = Tv.Mut, fontSize = 22.sp, letterSpacing = 6.sp, modifier = Modifier.heightIn(min = 28.dp))
            Text(md?.title?.takeIf { it.isNotBlank() }?.let(::cleanName) ?: ch.heroTitle().ifBlank { cleanName(ch.name) }, color = Tv.Fg, fontSize = 64.sp, fontWeight = FontWeight.Bold, lineHeight = 69.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 12.dp, bottom = 14.dp))
            val meta = if ((ch.positionSeconds ?: 0.0) > 10 || ch.pbMeta().containsKey("episodeNum")) ch.featureMeta()
            else listOfNotNull(md?.year ?: ch.homeMetadata?.year, md?.contentRating ?: ch.homeMetadata?.contentRating, md?.runtimeMinutes?.let { "$it min" }).filter { it.isNotBlank() }.joinToString("  •  ").ifBlank { ch.featureMeta() }
            Text(meta, color = Tv.Mut, fontSize = 28.sp, maxLines = 1)
            Text(md?.overview?.takeIf { it.isNotBlank() } ?: ch.featureText(), color = Tv.Mut, fontSize = 26.sp, maxLines = 3, overflow = TextOverflow.Ellipsis, lineHeight = 35.sp, modifier = Modifier.padding(top = 16.dp))
            Row(Modifier.padding(top = 28.dp), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                TvHeroButton(if ((ch.positionSeconds ?: 0.0) > 10) "▶  Resume" else "▶  Play", primary = true, onClick = onPlay)
                TvHeroButton("More Info", primary = false, onClick = onPlay)
            }
        }
    }
}

@Composable
private fun ZendeHeroImage(url: String?, modifier: Modifier, alignment: Alignment, scale: ContentScale = ContentScale.Crop) {
    coil3.compose.AsyncImage(
        model = coil3.request.ImageRequest.Builder(androidx.compose.ui.platform.LocalContext.current).data(url).size(1280, 720).build(),
        contentDescription = null, modifier = modifier, alignment = alignment, contentScale = scale,
    )
}

@Composable
fun TvHeroButton(text: String, primary: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    Box(
        modifier.scale(if (focused) 1.07f else 1f).clip(RoundedCornerShape(16.dp))
            .background(if (primary) Color.White else Color.White.copy(alpha = .12f))
            .border(3.dp, if (focused) Color.White else Color.Transparent, RoundedCornerShape(16.dp))
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onClick)
            .padding(horizontal = 44.dp, vertical = 18.dp),
    ) { Text(text, color = if (primary) Tv.Dark else Tv.Fg, fontSize = 28.sp, fontWeight = FontWeight.SemiBold, maxLines = 1) }
}

/** 16:9 card, 360 px wide like Tizen `.card`. */
@Composable
fun TvCard(item: TvItem, modifier: Modifier = Modifier, cardWidth: androidx.compose.ui.unit.Dp = 360.dp, onFocus: () -> Unit = {}, onClick: () -> Unit) {
    val ch = item.channel
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(16.dp)
    Column(
        modifier.width(cardWidth).scale(if (focused) 1.05f else 1f).clip(shape)
            .border(3.dp, if (focused) Tv.Acc else Color.Transparent, shape)
            .onFocusChanged { focused = it.isFocused; if (it.isFocused) onFocus() }
            .clickable(onClick = onClick),
    ) {
        Box(Modifier.width(cardWidth - 6.dp).height(199.dp).clip(RoundedCornerShape(12.dp)).background(Color(0xFF232936))) {
            if (ch.hasBackdrop) ZendeImage(ch.wideArt(), null, Modifier.fillMaxSize())
            else {
                Box(Modifier.fillMaxSize().background(nameGradient(ch.name)))
                ZendeImage(ch.wideArt(), null, Modifier.align(Alignment.Center).fillMaxHeight(.58f).fillMaxWidth(.58f), ContentScale.Fit)
            }
            val p = ch.progress()
            if (p > 0f) Box(Modifier.align(Alignment.BottomStart).padding(start = 14.dp, end = 14.dp, bottom = 12.dp).fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)).background(Color.White.copy(alpha = .3f))) {
                Box(Modifier.fillMaxWidth(p).fillMaxHeight().background(Tv.Acc))
            }
        }
        Text(ch.cardTitle(), color = Tv.Fg, fontSize = 24.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 14.dp, end = 14.dp, top = 14.dp))
        Text(ch.cardSub(item.sub), color = Tv.Mut, fontSize = 21.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 14.dp, end = 14.dp, top = 2.dp, bottom = 14.dp).heightIn(min = 28.dp))
    }
}
