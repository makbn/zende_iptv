package com.zende.androidtv.ui.tv

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Search
import androidx.tv.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import com.zende.androidtv.R
import com.zende.androidtv.model.Destination

/**
 * Samsung-client chrome: brand + tab pills across the top, a vertical icon rail (search, multi-view, profile)
 * on the left edge. Focus order matches Tizen: rail icons first (vertical), then the tabs.
 */
@Composable
fun TvHeader(
    selected: Destination,
    username: String?,
    onNavigate: (Destination) -> Unit,
    onSearch: () -> Unit,
    onMultiview: () -> Unit,
    onAccount: () -> Unit,
    modifier: Modifier = Modifier,
    entry: FocusRequester = remember { FocusRequester() },
    focusEnabled: Boolean = true,
    solid: Boolean = false,
) {
    val tabs = Destination.entries
    val reqs = remember { List(3 + tabs.size) { FocusRequester() } }
    val cur = 3 + tabs.indexOf(selected)
    LaunchedEffect(focusEnabled) { if (focusEnabled) runCatching { reqs[cur].requestFocus() } }

    Box(modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().height(104.dp)
                .background(if (solid) Brush.verticalGradient(listOf(Tv.Bg, Tv.Bg)) else Brush.verticalGradient(listOf(Tv.Bg.copy(alpha = .85f), Color.Transparent)))
                .padding(horizontal = 96.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(40.dp),
        ) {
            Image(painterResource(R.drawable.zende_logo), null, Modifier.size(60.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                tabs.forEachIndexed { i, d ->
                    val idx = 3 + i
                    TvPill(d.label, d == selected, focusEnabled, (if (idx == cur) Modifier.focusRequester(entry) else Modifier).focusRequester(reqs[idx]),
                        onKey = { k ->
                            when (k) {
                                Key.DirectionLeft -> { reqs[if (idx == 3) 0 else idx - 1].requestFocus(); true }
                                Key.DirectionRight -> { if (idx < reqs.lastIndex) reqs[idx + 1].requestFocus(); true }
                                Key.DirectionUp -> true
                                else -> false
                            }
                        }) { onNavigate(d) }
                }
            }
        }
        Column(Modifier.offset(x = 16.dp, y = 330.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
            fun railKey(i: Int): (Key) -> Boolean = { k ->
                when (k) {
                    Key.DirectionDown -> { if (i < 2) reqs[i + 1].requestFocus(); true }
                    Key.DirectionUp -> { if (i > 0) reqs[i - 1].requestFocus(); true }
                    Key.DirectionRight -> { reqs[3].requestFocus(); true }
                    Key.DirectionLeft -> true
                    else -> false
                }
            }
            TvRailIcon(focusEnabled, Modifier.focusRequester(reqs[0]), railKey(0), onSearch) {
                Icon(Icons.Outlined.Search, "Search", Modifier.size(30.dp), tint = it)
            }
            TvRailIcon(focusEnabled, Modifier.focusRequester(reqs[1]), railKey(1), onMultiview) { tint ->
                Canvas(Modifier.size(30.dp)) {
                    val s = size.minDimension / 24f
                    for (x in listOf(3.5f, 13.5f)) for (y in listOf(3.5f, 13.5f))
                        drawRoundRect(tint, Offset(x * s, y * s), Size(7f * s, 7f * s), CornerRadius(1.5f * s), style = Stroke(2.2f * s))
                }
            }
            TvRailIcon(focusEnabled, Modifier.focusRequester(reqs[2]), railKey(2), onAccount, avatar = true) { tint ->
                Text((username ?: "D").take(1).uppercase(), color = tint, fontSize = 28.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun TvPill(label: String, current: Boolean, focusEnabled: Boolean, modifier: Modifier, onKey: (Key) -> Boolean, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    Box(
        modifier.clip(RoundedCornerShape(10.dp))
            .background(if (focused) Color.White else if (current) Color.White.copy(alpha = .16f) else Color.Transparent)
            .border(3.dp, if (focused) Color.White else Color.Transparent, RoundedCornerShape(10.dp))
            .onFocusChanged { focused = it.isFocused }
            .onKeyEvent { e ->
                if (e.type != KeyEventType.KeyDown) false
                else if (e.key == Key.Enter || e.key == Key.DirectionCenter || e.key == Key.NumPadEnter) { onClick(); true }
                else onKey(e.key)
            }
            .focusable(focusEnabled)
            .padding(horizontal = 24.dp, vertical = 12.dp),
    ) {
        Text(label, color = if (focused) Tv.Dark else if (current) Color.White else Tv.NavText, fontSize = 27.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

@Composable
private fun TvRailIcon(
    focusEnabled: Boolean,
    modifier: Modifier,
    onKey: (Key) -> Boolean,
    onClick: () -> Unit,
    avatar: Boolean = false,
    content: @Composable (Color) -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    Box(
        modifier.size(64.dp).scale(if (focused) 1.08f else 1f).clip(CircleShape)
            .background(if (focused) Color.White else if (avatar) Tv.Avatar else Color.Transparent)
            .onFocusChanged { focused = it.isFocused }
            .onKeyEvent { e ->
                if (e.type != KeyEventType.KeyDown) false
                else if (e.key == Key.Enter || e.key == Key.DirectionCenter || e.key == Key.NumPadEnter) { onClick(); true }
                else onKey(e.key)
            }
            .focusable(focusEnabled),
        contentAlignment = Alignment.Center,
    ) { content(if (focused) Tv.Dark else if (avatar) Color.White else Tv.NavText) }
}
