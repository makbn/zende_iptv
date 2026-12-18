package com.zende.androidtv.ui.tv

import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Search
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import com.zende.androidtv.model.CatalogFilters
import com.zende.androidtv.model.CatalogResponse
import com.zende.androidtv.model.Channel
import com.zende.androidtv.model.GuideProgram
import com.zende.androidtv.model.GuideRow
import com.zende.androidtv.ui.ZendeImage
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val TYPES = listOf("all" to "All", "movie" to "Movies", "series" to "Series", "live" to "Live")

/** Search box styled like Tizen `.libhead .sbox`: pill, magnifier at the left, white ring when focused. */
@Composable
fun TvSearchBox(value: String, placeholder: String, onValue: (String) -> Unit, modifier: Modifier = Modifier, requester: FocusRequester = remember { FocusRequester() }, down: FocusRequester? = null, right: FocusRequester? = null, onSearch: () -> Unit = {}) {
    var focused by remember { mutableStateOf(false) }
    val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    val focusManager = androidx.compose.ui.platform.LocalFocusManager.current
    var armed by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf(false) } // read-only until OK, so landing on the box does not pop the keyboard (Samsung behaviour)
    androidx.compose.runtime.LaunchedEffect(editing) { if (editing) keyboard?.show() else keyboard?.hide() }
    if (editing) BackHandler { editing = false }
    Box(
        modifier.fillMaxWidth().height(84.dp).clip(RoundedCornerShape(42.dp))
            .background(Color.White.copy(alpha = if (focused) .16f else .08f))
            .border(2.dp, if (focused) Color.White else Color.White.copy(alpha = .16f), RoundedCornerShape(42.dp))
            .padding(start = 82.dp, end = 36.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        Icon(Icons.Outlined.Search, null, Modifier.align(Alignment.CenterStart).offset(x = (-56).dp).size(30.dp), tint = Color(0xFF8A93A8))
        if (value.isEmpty()) Text(placeholder, color = Color(0xFF8A93A8), fontSize = 32.sp, maxLines = 1)
        BasicTextField(
            value, onValue,
            Modifier.fillMaxWidth().focusRequester(requester).focusProperties { if (down != null) this.down = down; if (right != null) this.right = right }
                .onFocusChanged { focused = it.isFocused; if (!it.isFocused) editing = false }
                .onPreviewKeyEvent { e ->
                    val dir = when (e.key) { androidx.compose.ui.input.key.Key.DirectionRight -> androidx.compose.ui.focus.FocusDirection.Right; androidx.compose.ui.input.key.Key.DirectionLeft -> androidx.compose.ui.focus.FocusDirection.Left; androidx.compose.ui.input.key.Key.DirectionDown -> androidx.compose.ui.focus.FocusDirection.Down; androidx.compose.ui.input.key.Key.DirectionUp -> androidx.compose.ui.focus.FocusDirection.Up; else -> null }
                    // not editing: arrows move focus (a text field would swallow them for the caret)
                    if (!editing && dir != null) { if (e.type == androidx.compose.ui.input.key.KeyEventType.KeyDown) focusManager.moveFocus(dir) else true }
                    else if (e.key != androidx.compose.ui.input.key.Key.DirectionCenter && e.key != androidx.compose.ui.input.key.Key.Enter) false
                    else if (e.type == androidx.compose.ui.input.key.KeyEventType.KeyDown) { armed = true; true }
                    else { if (armed) editing = true; armed = false; true } // a key-up whose key-down was a tab press must not open the keyboard
                },
            singleLine = true,
            readOnly = !editing,
            textStyle = TextStyle(color = Tv.Fg, fontSize = 32.sp),
            cursorBrush = SolidColor(Color.White),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { onSearch() }),
        )
    }
}

@Composable
private fun Chip(label: String, on: Boolean = false, dashed: Boolean = false, modifier: Modifier = Modifier, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(50)
    Box(
        modifier.clip(shape)
            .background(if (focused) Color.White else if (on) Color(0xFF3B5BDB) else Color.White.copy(alpha = .05f))
            .border(2.dp, if (focused) Color.White else if (on) Color(0xFF3B5BDB) else Color.White.copy(alpha = .2f), shape)
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onClick)
            .padding(horizontal = 22.dp, vertical = 11.dp),
    ) { Text(label, color = if (focused) Tv.Dark else if (on) Color.White else if (dashed) Color(0xFF9AA3B8) else Color(0xFFE1E6F2), fontSize = 24.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 300.dp)) }
}

@Composable
private fun Seg(label: String, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(50)
    Box(
        modifier.clip(shape).background(if (focused) Color.White else if (selected) Color.White.copy(alpha = .2f) else Color.Transparent)
            .border(3.dp, if (focused) Color.White else Color.Transparent, shape)
            .onFocusChanged { focused = it.isFocused }.clickable(onClick = onClick)
            .padding(horizontal = 30.dp, vertical = 11.dp),
    ) { Text(label, color = if (focused) Tv.Dark else if (selected) Color.White else Tv.NavText, fontSize = 25.sp, fontWeight = FontWeight.SemiBold, maxLines = 1) }
}

/** Right-hand option list (Tizen `.tpanel.pick`). */
@Composable
fun TvPicker(title: String, options: List<Pair<String, String>>, selected: String, onPick: (String) -> Unit, onClose: () -> Unit) {
    BackHandler(onBack = onClose)
    val state = rememberLazyListState()
    val start = remember { options.indexOfFirst { it.first == selected }.coerceAtLeast(0) }
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { state.scrollToItem((start - 3).coerceAtLeast(0)); runCatching { first.requestFocus() } }
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.align(Alignment.CenterEnd).width(680.dp).fillMaxHeight().background(Color(0xFF0A0C12)).padding(horizontal = 56.dp, vertical = 72.dp)) {
            Text(title, color = Tv.Fg, fontSize = 40.sp, fontWeight = FontWeight.Bold)
            Text("${options.size - 1} options  •  OK to apply", color = Tv.Mut, fontSize = 24.sp, modifier = Modifier.padding(top = 8.dp, bottom = 14.dp))
            LazyColumn(state = state, modifier = Modifier.focusGroup()) {
                itemsIndexed(options) { i, o ->
                    var focused by remember { mutableStateOf(false) }
                    val on = o.first == selected
                    Text(
                        (if (on) "✓  " else "") + o.second,
                        color = if (focused) Tv.Dark else if (on) Tv.Acc else Tv.Fg,
                        fontSize = 28.sp, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp).clip(RoundedCornerShape(14.dp))
                            .background(if (focused) Color.White else Color.Transparent)
                            .let { if (i == start) it.focusRequester(first) else it }
                            .onFocusChanged { focused = it.isFocused }.clickable { onPick(o.first) }
                            .padding(horizontal = 24.dp, vertical = 16.dp),
                    )
                }
            }
        }
    }
}

@Composable
fun TvLibrary(
    catalog: CatalogResponse,
    filters: CatalogFilters,
    onFilters: (CatalogFilters) -> Unit,
    onLoadMore: () -> Unit,
    onOpen: (Channel) -> Unit,
    focusSearch: Boolean,
    onSearchFocused: () -> Unit,
    onPrefetch: (Channel) -> Unit = {},
) {
    val searchReq = remember { FocusRequester() }
    val gridFirst = remember { FocusRequester() }
    var text by remember { mutableStateOf(filters.query) }
    LaunchedEffect(text) { if (text != filters.query) { delay(600); onFilters(filters.copy(query = text)) } }
    LaunchedEffect(focusSearch) { if (focusSearch) { runCatching { searchReq.requestFocus() }; onSearchFocused() } }
    var picker by remember { mutableStateOf<String?>(null) }
    val f = catalog.facets
    fun opts(list: List<com.zende.androidtv.model.Facet>) = listOf("" to "Any") + list.map { x -> (x.key.ifBlank { x.name }) to ((x.label.ifBlank { x.name }) + " (${x.count})") }
    val pickers = mapOf(
        "Category" to Triple(opts(f.categories), filters.category.orEmpty()) { v: String -> filters.copy(category = v.ifBlank { null }) },
        "Language" to Triple(opts(f.languages), filters.language.orEmpty()) { v: String -> filters.copy(language = v.ifBlank { null }) },
        "Country" to Triple(opts(f.countries), filters.country.orEmpty()) { v: String -> filters.copy(country = v.ifBlank { null }) },
        "Group" to Triple(opts(f.groups), filters.group.orEmpty()) { v: String -> filters.copy(group = v.ifBlank { null }) },
        "Year" to Triple(opts(f.years), filters.year.orEmpty()) { v: String -> filters.copy(year = v.ifBlank { null }) },
        "IMDb" to Triple(listOf("" to "Any") + f.ratings.map { it.min.toString() to "${it.min}+" }, filters.minImdbRating.orEmpty()) { v: String -> filters.copy(minImdbRating = v.ifBlank { null }) },
    )
    fun chipLabel(name: String): String {
        val (o, sel, _) = pickers.getValue(name)
        return if (sel.isNotBlank()) name + ": " + (o.firstOrNull { it.first == sel }?.second?.replace(Regex("\\s*\\(\\d+\\)$"), "") ?: sel) else "$name ▾"
    }
    val anyFilter = pickers.values.any { it.second.isNotBlank() }

    Box(Modifier.fillMaxSize()) {
        val gridState = rememberLazyListState()
        if (catalog.channels.isEmpty()) {
            Box(Modifier.fillMaxSize().padding(top = 380.dp, start = 96.dp)) { Text("No results.", color = Tv.Mut, fontSize = 28.sp) }
        } else LazyColumn(
            state = gridState,
            contentPadding = PaddingValues(start = 96.dp, end = 0.dp, top = 350.dp, bottom = 90.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            val rows = catalog.channels.chunked(5)
            itemsIndexed(rows, key = { i, r -> "$i-${r.first().url}" }) { r, row ->
                Row(Modifier.padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                    row.forEachIndexed { c, ch -> TvCard(TvItem(ch), modifier = if (r == 0 && c == 0) Modifier.focusRequester(gridFirst) else Modifier, cardWidth = 330.dp, onFocus = { onPrefetch(ch); row.drop(c + 1).take(3).forEach(onPrefetch); if (r >= rows.size - 3) onLoadMore() }) { onOpen(ch) } }
                }
            }
        }
        Column(Modifier.fillMaxWidth().padding(top = 104.dp).height(236.dp).background(Brush0).padding(horizontal = 96.dp)) {
            TvSearchBox(text, "Search movies, series and channels", { text = it }, Modifier.padding(top = 34.dp), searchReq) { onFilters(filters.copy(query = text)) }
            Row(Modifier.padding(top = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.clip(RoundedCornerShape(50)).background(Color.White.copy(alpha = .08f)).padding(5.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TYPES.forEach { (k, l) -> Seg(l, filters.type == k, Modifier.focusProperties { down = gridFirst }) { onFilters(filters.copy(type = k)) } }
                }
                Row(Modifier.padding(start = 10.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    pickers.keys.forEach { n -> Chip(chipLabel(n), pickers.getValue(n).second.isNotBlank(), modifier = Modifier.focusProperties { down = gridFirst }) { picker = n } }
                    if (anyFilter) Chip("✕  Clear filters", dashed = true, modifier = Modifier.focusProperties { down = gridFirst }) { onFilters(filters.copy(category = null, language = null, country = null, group = null, year = null, minImdbRating = null)) }
                }
            }
        }
        picker?.let { name ->
            val (o, sel, apply) = pickers.getValue(name)
            TvPicker(name, o, sel, { v -> picker = null; onFilters(apply(v)) }) { picker = null }
        }
    }
}

private val Brush0 = androidx.compose.ui.graphics.Brush.verticalGradient(listOf(Tv.Bg, Tv.Bg))

@Composable
fun TvFavorites(items: List<Channel>, onOpen: (Channel) -> Unit, onPrefetch: (Channel) -> Unit = {}) {
    val first = remember { FocusRequester() }
    LaunchedEffect(items.isNotEmpty()) { if (items.isNotEmpty()) runCatching { first.requestFocus() } }
    Box(Modifier.fillMaxSize()) {
        if (items.isEmpty()) Box(Modifier.fillMaxSize().padding(top = 290.dp, start = 96.dp)) { Text("No favorites yet.", color = Tv.Mut, fontSize = 28.sp) }
        else LazyColumn(
            contentPadding = PaddingValues(start = 96.dp, top = 270.dp, bottom = 90.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            itemsIndexed(items.chunked(5), key = { i, r -> "$i-${r.first().url}" }) { _, row ->
                Row(Modifier.padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(24.dp)) { row.forEach { ch -> TvCard(TvItem(ch), modifier = if (ch === items.first()) Modifier.focusRequester(first) else Modifier, cardWidth = 330.dp, onFocus = { onPrefetch(ch) }) { onOpen(ch) } } }
            }
        }
        Box(Modifier.fillMaxWidth().padding(top = 104.dp).height(140.dp).background(Tv.Bg).padding(horizontal = 96.dp)) {
            Text("Favorites" + if (items.isNotEmpty()) "  •  ${items.size}" else "", color = Tv.Fg, fontSize = 44.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 46.dp))
        }
    }
}

private fun clockText(ms: Long) = SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date(ms))

private fun guideProgs(g: GuideRow, now: Long): List<GuideProgram> {
    val p = g.programmes
    val m = p.filter { it.matched }
    if (m.isNotEmpty()) return m.take(3)
    val i = p.indexOfFirst { it.startMs <= now && it.stopMs > now }
    return if (i >= 0) p.drop(i).take(3) else p.filter { it.startMs > now }.take(3)
}

@Composable
fun TvGuide(rows: List<GuideRow>, loading: Boolean, onSearch: (String) -> Unit, onOpen: (Channel) -> Unit, focusSearch: Boolean = false) {
    var text by remember { mutableStateOf("") }
    val searchReq = remember { FocusRequester() }
    val firstRow = remember { FocusRequester() }
    LaunchedEffect(text) { delay(500); onSearch(text) }
    val now = System.currentTimeMillis()
    Box(Modifier.fillMaxSize()) {
        if (rows.isEmpty()) Box(Modifier.fillMaxSize().padding(top = 290.dp, start = 96.dp)) { Text(if (loading) (if (text.isBlank()) "Building your live guide…" else "Searching…") else "No channels or programmes match.", color = Tv.Mut, fontSize = 28.sp) }
        else LazyColumn(contentPadding = PaddingValues(start = 96.dp, end = 96.dp, top = 270.dp, bottom = 90.dp), modifier = Modifier.fillMaxSize()) {
            itemsIndexed(rows, key = { i, r -> "$i-${r.channel.url}" }) { _, g ->
                var focused by remember { mutableStateOf(false) }
                val shape = RoundedCornerShape(18.dp)
                Row(
                    (if (g === rows.first()) Modifier.focusRequester(firstRow) else Modifier).fillMaxWidth().padding(bottom = 14.dp).clip(shape)
                        .background(Color.White.copy(alpha = if (focused) .14f else .05f))
                        .border(3.dp, if (focused) Color.White else Color.Transparent, shape)
                        .onFocusChanged { focused = it.isFocused }.clickable { onOpen(g.channel) }
                        .padding(horizontal = 22.dp, vertical = 18.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(28.dp),
                ) {
                    Row(Modifier.width(360.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                        Box(Modifier.size(88.dp).clip(RoundedCornerShape(14.dp)).background(Color(0xFF161B27)), contentAlignment = Alignment.Center) {
                            if (!g.channel.tvgLogo.isNullOrBlank()) ZendeImage(g.channel.tvgLogo, null, Modifier.fillMaxSize(), androidx.compose.ui.layout.ContentScale.Fit)
                            else Text(g.channel.name.take(1), color = Color(0xFF8A93A8), fontSize = 38.sp)
                        }
                        Column {
                            Text(cleanName(g.channel.name), color = Tv.Fg, fontSize = 28.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(if (g.matchCount > 0) "${g.matchCount} " + (if (g.matchCount == 1) "match" else "matches") else tidy(g.channel.groupTitle ?: "Live TV"), color = Color(0xFF8E97AD), fontSize = 21.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        val progs = guideProgs(g, now)
                        if (progs.isEmpty()) Box(Modifier.weight(1f).height(118.dp).clip(RoundedCornerShape(12.dp)).background(Color.White.copy(alpha = .07f)).padding(10.dp, 16.dp)) { Text("No schedule available", color = Tv.Fg, fontSize = 26.sp) }
                        progs.forEach { p ->
                            val cur = p.startMs <= now && p.stopMs > now
                            Column(
                                Modifier.weight(1f).height(118.dp).clip(RoundedCornerShape(12.dp))
                                    .background(if (cur) Color(0x33789AFF).copy(alpha = .2f).let { Color(0x33789AFF) } else Color.White.copy(alpha = .07f))
                                    .let { if (p.matched) it.border(3.dp, Color(0xFFFF3F91), RoundedCornerShape(12.dp)) else it }
                                    .padding(horizontal = 16.dp, vertical = 10.dp),
                            ) {
                                Text((if (cur) "NOW  •  " else "") + clockText(p.startMs) + " – " + clockText(p.stopMs), color = Color(0xFF9AA3B8), fontSize = 20.sp, maxLines = 1)
                                Text(p.title, color = Tv.Fg, fontSize = 26.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                if (cur) Box(Modifier.padding(top = 10.dp).fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)).background(Color.White.copy(alpha = .2f))) {
                                    Box(Modifier.fillMaxWidth(((now - p.startMs).toFloat() / maxOf(1L, p.stopMs - p.startMs)).coerceIn(0f, 1f)).fillMaxHeight().background(Color.White))
                                } else if (!p.description.isNullOrBlank()) Text(p.description, color = Color(0xFF9AA3B8), fontSize = 20.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
        }
        Box(Modifier.fillMaxWidth().padding(top = 104.dp).height(140.dp).background(Tv.Bg).padding(horizontal = 96.dp)) {
            TvSearchBox(text, "Search channels or programmes — TSN, tennis, US Open…", { text = it }, Modifier.padding(top = 38.dp), searchReq, down = firstRow) { onSearch(text) }
        }
    }
}
