package com.zende.androidtv.ui.tv

import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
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
import com.zende.androidtv.model.MediaScore
import com.zende.androidtv.model.MovieInfo
import com.zende.androidtv.model.SeriesEpisode
import com.zende.androidtv.model.SeriesInfo
import com.zende.androidtv.ui.ZendeImage
import com.zende.androidtv.ui.player.GlyphIcon
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Full-bleed backdrop with the same gradients as Tizen `.dbg`. */
@Composable
private fun DetailBackdrop(url: String?, name: String) {
    Box(Modifier.fillMaxSize().background(Color(0xFF10131C))) {
        Crossfade(url, label = "dbg") { u ->
            if (u.isNullOrBlank()) Box(Modifier.fillMaxSize().background(nameGradient(name)))
            else coil3.compose.AsyncImage(
                coil3.request.ImageRequest.Builder(androidx.compose.ui.platform.LocalContext.current).data(u).size(1280, 720).build(),
                null, Modifier.fillMaxSize(), alignment = Alignment.TopCenter, contentScale = ContentScale.Crop,
            )
        }
        Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(0f to Tv.Bg, .45f to Tv.Bg.copy(alpha = .88f), 1f to Tv.Bg.copy(alpha = .35f))))
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Color.Transparent, .6f to Color.Transparent, 1f to Tv.Bg)))
    }
}

/** Tizen `.hbtn.big` / `.hbtn.round` buttons: icon + label pills. */
@Composable
private fun DetailButton(icon: String, text: String, primary: Boolean = false, on: Boolean = false, modifier: Modifier = Modifier, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val round = text.isEmpty()
    val shape = if (round) CircleShape else RoundedCornerShape(50)
    val bgc = when { focused -> Color.White; primary -> Color.White; on -> Color(0xFFE5484D).copy(alpha = .3f); else -> Color.White.copy(alpha = .14f) }
    val fg = when { focused -> if (on) Color(0xFFE5484D) else Tv.Dark; primary -> Tv.Dark; on -> Color(0xFFFF8A8D); else -> Color.White }
    Row(
        modifier.scale(if (focused) 1.07f else 1f).height(64.dp).clip(shape).background(bgc)
            .border(3.dp, if (focused) Color.White else Color.Transparent, shape)
            .onFocusChanged { focused = it.isFocused }.clickable(onClick = onClick)
            .let { if (round) it.width(64.dp) else it.padding(start = 20.dp, end = 28.dp) },
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = if (round) Arrangement.Center else Arrangement.spacedBy(10.dp),
    ) {
        GlyphIcon(icon, 30.dp, fg)
        if (!round) Text(text, color = fg, fontSize = 26.sp, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

@Composable
private fun ScoreBadge(s: MediaScore) {
    val (bg, fg) = when (s.source.lowercase()) { "imdb" -> Color(0xFFF5C518) to Color.Black; "tmdb" -> Color(0xFF01B4E4) to Color(0xFF032541); "rating" -> Color(0xFF8FA3FF) to Tv.Dark; else -> Color(0xFF8A93A8) to Tv.Dark }
    Row(Modifier.clip(RoundedCornerShape(12.dp)).background(Color.White.copy(alpha = .1f)).padding(start = 6.dp, end = 18.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(s.source, color = fg, fontSize = 22.sp, fontWeight = FontWeight.ExtraBold, modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(bg).padding(horizontal = 12.dp, vertical = 5.dp))
        Text((Math.round(s.value * 10) / 10.0).toString().removeSuffix(".0") + (s.max?.takeIf { it != 10.0 }?.let { "/${it.toInt()}" } ?: ""), color = Color.White, fontSize = 32.sp, fontWeight = FontWeight.ExtraBold)
        s.votes?.takeIf { it > 0 }?.let { Text(if (it >= 1_000_000) "${Math.round(it / 1e5) / 10.0}M" else if (it >= 1000) "${Math.round(it / 1e3)}K" else "$it", color = Color(0xFF9AA3B8), fontSize = 20.sp) }
    }
}

@Composable
private fun Genre(g: String) = Text(g, color = Color(0xFFE1E6F2), fontSize = 23.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.clip(RoundedCornerShape(50)).background(Color.White.copy(alpha = .12f)).padding(horizontal = 20.dp, vertical = 8.dp))

@Composable
private fun Eyebrow(text: String) = Text(text, color = Tv.Mut, fontSize = 22.sp, letterSpacing = 6.sp, modifier = Modifier.heightIn(min = 28.dp))

@Composable
fun TvMovieDetail(
    original: Channel, info: MovieInfo?, hero: MediaMetadata?, favorite: Boolean,
    onBack: () -> Unit, onPlay: (Channel, Boolean) -> Unit, onFavorite: (Channel) -> Unit,
) {
    BackHandler(onBack = onBack)
    val movie = info?.channel?.takeIf { it.url.isNotBlank() } ?: original
    val md = info?.metadata ?: hero
    val pos = original.positionSeconds ?: 0.0
    val resumable = pos > 10
    val poster = md?.posterUrl?.takeIf { it.isNotBlank() } ?: movie.posterUrl
    val back = md?.backdropUrl?.takeIf { it.isNotBlank() } ?: original.homeMetadata?.backdropUrl
    val runtime = md?.runtimeMinutes ?: info?.durationSeconds?.let { it / 60 } ?: 0
    val facts = listOfNotNull(md?.year ?: original.homeMetadata?.year, md?.contentRating ?: original.homeMetadata?.contentRating, if (runtime > 0) "${runtime / 60}h ${runtime % 60}m" else null).filter { it.isNotBlank() }.joinToString("  •  ")
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
    Box(Modifier.fillMaxSize()) {
        DetailBackdrop(back, movie.name)
        if (!poster.isNullOrBlank()) ZendeImage(poster, null, Modifier.offset(x = 1380.dp, y = 170.dp).size(360.dp, 540.dp).shadow(24.dp, RoundedCornerShape(24.dp)).clip(RoundedCornerShape(24.dp)))
        Column(Modifier.offset(x = 96.dp, y = 110.dp).width(960.dp)) {
            Eyebrow("MOVIE")
            Text(cleanName(md?.title ?: original.homeMetadata?.title ?: movie.name), color = Tv.Fg, fontSize = 58.sp, fontWeight = FontWeight.Bold, lineHeight = 63.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 8.dp, bottom = 10.dp))
            md?.tagline?.takeIf { it.isNotBlank() }?.let { Text(it, color = Tv.Mut, fontSize = 28.sp, maxLines = 1) }
            Text(facts, color = Tv.Mut, fontSize = 28.sp, maxLines = 1)
            Row(Modifier.padding(top = 20.dp, bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
                val scores = md?.scores.orEmpty().ifEmpty { original.imdbRating?.takeIf { it > 0 }?.let { listOf(MediaScore("IMDb", it, 10.0)) }.orEmpty() }
                scores.forEach { ScoreBadge(it) }
                md?.genres.orEmpty().take(4).forEach { Genre(it) }
            }
            Text(md?.overview?.takeIf { it.isNotBlank() } ?: original.featureText(), color = Color(0xFFD5D9E4), fontSize = 26.sp, lineHeight = 39.sp, maxLines = 3, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 14.dp))
            Row(Modifier.padding(top = 20.dp).focusGroup(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                DetailButton("play", if (resumable) "Resume  •  ${clock((pos * 1000).toLong())}" else "Play", primary = true, modifier = Modifier.focusRequester(first)) { onPlay(movie, false) }
                if (resumable) DetailButton("over", "Start over") { onPlay(movie, true) }
                DetailButton(if (favorite) "heartOn" else "heart", if (favorite) "In favorites" else "Add to favorites", on = favorite) { onFavorite(movie) }
                DetailButton("back", "") { onBack() }
            }
        }
        val cast = md?.cast.orEmpty().take(8)
        if (cast.isNotEmpty()) Column(Modifier.align(Alignment.BottomStart).padding(start = 96.dp, bottom = 34.dp)) {
            Text("Cast", color = Tv.Fg, fontSize = 30.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(bottom = 8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(28.dp)) {
                cast.forEach { c ->
                    Column(Modifier.width(140.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(Modifier.size(92.dp).clip(CircleShape).background(Color(0xFF1B2130)), contentAlignment = Alignment.Center) {
                            if (!c.profileUrl.isNullOrBlank()) ZendeImage(c.profileUrl, null, Modifier.fillMaxSize()) else Text(c.name.take(1), color = Color(0xFF8A93A8), fontSize = 40.sp)
                        }
                        Text(c.name, color = Tv.Fg, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 8.dp))
                        c.character?.takeIf { it.isNotBlank() }?.let { Text(it, color = Color(0xFF8A93A8), fontSize = 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                    }
                }
            }
        }
    }
}

private fun clock(ms: Long): String { val s = ms / 1000; val h = s / 3600; val m = (s % 3600) / 60; val sec = s % 60; return if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%d:%02d".format(m, sec) }

@Composable
fun TvSeriesDetail(
    channel: Channel, info: SeriesInfo?, loading: Boolean, selectedSeason: String?, favorite: Boolean,
    onBack: () -> Unit, onSeason: (String) -> Unit, onPlay: (SeriesEpisode) -> Unit, onFavorite: () -> Unit,
) {
    BackHandler(onBack = onBack)
    val md = info?.metadata
    val episodes = info?.episodes.orEmpty()
    val seasons = episodes.map { it.season }.distinct().sortedBy { it.toIntOrNull() ?: 0 }
    val season = selectedSeason ?: seasons.firstOrNull()
    val list = episodes.filter { it.season == season }.sortedBy { it.episodeNum.toIntOrNull() ?: 0 }
    var focusedEp by remember(season) { mutableStateOf<SeriesEpisode?>(null) }
    var settled by remember(season) { mutableStateOf<SeriesEpisode?>(null) }
    LaunchedEffect(focusedEp) { focusedEp?.let { delay(110); settled = it } }
    val ep = settled ?: list.firstOrNull()
    val hm = channel.homeMetadata
    val title = cleanName(md?.title ?: hm?.title ?: channel.name)
    val backdrop = md?.backdropUrl?.takeIf { it.isNotBlank() } ?: hm?.backdropUrl ?: channel.wideArt()
    val still = ep?.artworkUrl?.takeIf { it.isNotBlank() && it != hm?.backdropUrl } ?: md?.posterUrl
    val scope = rememberCoroutineScope()
    val rail = rememberLazyListState()
    val play = remember { FocusRequester() }
    val firstEp = remember(season) { FocusRequester() }
    LaunchedEffect(info != null) { if (info != null) runCatching { firstEp.requestFocus() } else runCatching { play.requestFocus() } } // start on the first episode, like Tizen

    Box(Modifier.fillMaxSize()) {
        DetailBackdrop(backdrop, channel.name)
        Crossfade(still, label = "still") { u ->
            if (!u.isNullOrBlank()) ZendeImage(u, null, Modifier.offset(x = 1124.dp, y = 150.dp).size(700.dp, 394.dp).shadow(24.dp, RoundedCornerShape(24.dp)).clip(RoundedCornerShape(24.dp)).background(Color(0xFF161B27)))
        }
        Column(Modifier.offset(x = 96.dp, y = 110.dp).width(960.dp)) {
            Eyebrow(title.uppercase() + (season?.let { "  •  SEASON $it" } ?: ""))
            Text(if (ep != null) "E${ep.episodeNum}  ·  ${ep.title}" else if (loading) "Loading…" else title, color = Tv.Fg, fontSize = 52.sp, fontWeight = FontWeight.Bold, lineHeight = 57.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 8.dp, bottom = 10.dp))
            Text(listOfNotNull(ep?.airDate?.takeIf { it.isNotBlank() }, ep?.runtimeLabel, md?.contentRating?.takeIf { it.isNotBlank() }).joinToString("  •  "), color = Tv.Mut, fontSize = 28.sp, maxLines = 1)
            Row(Modifier.padding(top = 20.dp, bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
                ep?.rating?.takeIf { it > 0 }?.let { ScoreBadge(MediaScore("Rating", it, 10.0)) }
                md?.genres.orEmpty().take(3).forEach { Genre(it) }
            }
            Text(ep?.overview?.takeIf { it.isNotBlank() } ?: md?.overview ?: channel.featureText(), color = Color(0xFFD5D9E4), fontSize = 26.sp, lineHeight = 39.sp, maxLines = 3, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 14.dp))
            Row(Modifier.padding(top = 20.dp).focusGroup(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                DetailButton("play", "Play", primary = true, modifier = Modifier.focusRequester(play)) { ep?.let(onPlay) }
                DetailButton(if (favorite) "heartOn" else "heart", if (favorite) "In favorites" else "Add to favorites", on = favorite) { onFavorite() }
                DetailButton("back", "") { onBack() }
            }
        }
        Row(Modifier.offset(x = 96.dp, y = 720.dp).focusGroup(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            seasons.forEach { n ->
                var focused by remember { mutableStateOf(false) }
                val sel = n == season
                Text("Season $n", color = if (focused) Tv.Dark else if (sel) Color.White else Color(0xFFCFD6E6), fontSize = 26.sp, fontWeight = FontWeight.SemiBold, maxLines = 1,
                    modifier = Modifier.clip(RoundedCornerShape(50)).background(if (focused) Color.White else if (sel) Color.White.copy(alpha = .22f) else Color.White.copy(alpha = .1f))
                        .border(3.dp, if (focused) Color.White else Color.Transparent, RoundedCornerShape(50))
                        .onFocusChanged { focused = it.isFocused; if (it.isFocused && !sel) onSeason(n) }.clickable { onSeason(n) }.padding(horizontal = 30.dp, vertical = 12.dp))
            }
        }
        Box(Modifier.offset(y = 788.dp).fillMaxWidth().height(260.dp)) {
            LazyRow(state = rail, contentPadding = PaddingValues(start = 96.dp, end = 96.dp, top = 14.dp), horizontalArrangement = Arrangement.spacedBy(24.dp), modifier = Modifier.focusGroup()) {
                itemsIndexed(list, key = { _, e -> "${e.season}-${e.episodeNum}-${e.playUrl}" }) { i, e ->
                    var focused by remember { mutableStateOf(false) }
                    val shape = RoundedCornerShape(16.dp)
                    Column(
                        Modifier.width(300.dp).scale(if (focused) 1.05f else 1f).clip(shape).border(3.dp, if (focused) Tv.Acc else Color.Transparent, shape)
                            .let { if (i == 0) it.focusRequester(firstEp) else it }
                            .onFocusChanged { focused = it.isFocused; if (it.isFocused) { focusedEp = e; scope.launch { rail.animateScrollToItem(i) } } }
                            .clickable { onPlay(e) },
                    ) {
                        Box(Modifier.width(294.dp).height(166.dp).clip(RoundedCornerShape(12.dp)).background(nameGradient(channel.name))) {
                            val art = e.artworkUrl ?: md?.backdropUrl ?: channel.wideArt()
                            if (!art.isNullOrBlank()) ZendeImage(art, null, Modifier.fillMaxSize())
                        }
                        Text("E${e.episodeNum}  ·  ${e.title}", color = Tv.Fg, fontSize = 24.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 14.dp, end = 14.dp, top = 14.dp))
                        Text(e.runtimeLabel.orEmpty(), color = Tv.Mut, fontSize = 21.sp, maxLines = 1, modifier = Modifier.padding(start = 14.dp, end = 14.dp, top = 2.dp, bottom = 14.dp).heightIn(min = 28.dp))
                    }
                }
            }
        }
    }
}
