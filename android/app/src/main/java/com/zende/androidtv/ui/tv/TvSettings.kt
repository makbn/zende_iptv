package com.zende.androidtv.ui.tv

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import com.zende.androidtv.model.ParentalState

/** Avatar popup (Tizen `accountMenu`): Settings / Sign out. */
@Composable
fun TvAccountMenu(username: String?, onSettings: () -> Unit, onSignOut: () -> Unit, onClose: () -> Unit) {
    BackHandler(onBack = onClose)
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
    Box(Modifier.fillMaxSize()) {
        Column(
            Modifier.align(Alignment.TopEnd).offset(x = (-96).dp, y = 122.dp).width(400.dp).clip(RoundedCornerShape(22.dp)).background(Color(0xFF11141D))
                .border(2.dp, Color(0xFF2A3142), RoundedCornerShape(22.dp)).padding(10.dp),
        ) {
            Text("Signed in as ${username ?: "you"}", color = Color(0xFF9AA3B8), fontSize = 22.sp, modifier = Modifier.padding(start = 22.dp, end = 22.dp, top = 16.dp, bottom = 14.dp))
            Box(Modifier.fillMaxWidth().height(1.dp).background(Color(0xFF232936)).padding(bottom = 8.dp))
            listOf("Settings" to onSettings, "Sign out" to onSignOut).forEachIndexed { i, (label, act) ->
                var focused by remember { mutableStateOf(false) }
                Text(label, color = if (focused) Tv.Dark else Tv.Fg, fontSize = 30.sp, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp).clip(RoundedCornerShape(14.dp)).background(if (focused) Color.White else Color.Transparent)
                        .let { if (i == 0) it.focusRequester(first) else it }.onFocusChanged { focused = it.isFocused }.clickable(onClick = act).padding(horizontal = 22.dp, vertical = 18.dp))
            }
        }
    }
}

@Composable
fun TvConfirm(title: String, text: String, yesLabel: String, onYes: () -> Unit, onCancel: () -> Unit) {
    BackHandler(onBack = onCancel)
    val cancel = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { cancel.requestFocus() } }
    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = .65f)), contentAlignment = Alignment.Center) {
        Column(Modifier.width(760.dp).clip(RoundedCornerShape(28.dp)).background(Color(0xFF11141D)).border(2.dp, Color(0xFF2A3142), RoundedCornerShape(28.dp)).padding(horizontal = 56.dp, vertical = 48.dp)) {
            Text(title, color = Tv.Fg, fontSize = 44.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(bottom = 12.dp))
            Text(text, color = Tv.Mut, fontSize = 24.sp)
            Row(Modifier.padding(top = 34.dp), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                TvHeroButton("Cancel", primary = false, modifier = Modifier.focusRequester(cancel), onClick = onCancel)
                TvHeroButton(yesLabel, primary = true, onClick = onYes)
            }
        }
    }
}

@Composable
private fun SettingRow(title: String, desc: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(18.dp)
    Row(
        modifier.fillMaxWidth().padding(bottom = 16.dp).clip(shape).background(Color.White.copy(alpha = if (focused) .14f else .06f))
            .border(3.dp, if (focused) Color.White else Color.Transparent, shape).onFocusChanged { focused = it.isFocused }.clickable(onClick = onClick)
            .padding(horizontal = 32.dp, vertical = 26.dp),
        horizontalArrangement = Arrangement.spacedBy(30.dp), verticalAlignment = Alignment.Bottom,
    ) {
        Text(title, color = Tv.Fg, fontSize = 36.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(220.dp))
        Text(desc, color = Color(0xFF9AA3B8), fontSize = 26.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Settings list (screen with the app chrome); sub-pages are full-screen auth-style panels. */
@Composable
fun TvSettings(
    page: String, onPage: (String) -> Unit, onClose: () -> Unit,
    username: String?, serverUrl: String,
    onSaveServer: (String) -> Unit, onSignOut: () -> Unit,
    onChangePassword: (String, String, (Boolean) -> Unit) -> Unit,
    onClearFavorites: ((Boolean) -> Unit) -> Unit, onClearHistory: ((Boolean) -> Unit) -> Unit,
    loadParental: ((ParentalState?) -> Unit) -> Unit, saveParental: (Boolean, List<String>, String?, (Boolean) -> Unit) -> Unit,
) {
    val ctx = LocalContext.current
    val prefs = remember { ctx.getSharedPreferences("zende_player", Context.MODE_PRIVATE) }
    var rememberMode by remember { mutableStateOf(prefs.getBoolean("remember", true)) }
    var confirm by remember { mutableStateOf<(@Composable () -> Unit)?>(null) }
    BackHandler(enabled = confirm == null) { if (page == "menu") onClose() else onPage("menu") }
    when (page) {
        "menu" -> Box(Modifier.fillMaxSize()) {
            val first = remember { FocusRequester() }
            LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
            Box(Modifier.fillMaxWidth().padding(top = 104.dp).height(140.dp).background(Tv.Bg).padding(horizontal = 96.dp)) {
                Text("Settings", color = Tv.Fg, fontSize = 44.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 46.dp))
            }
            Column(Modifier.padding(start = 96.dp, end = 96.dp, top = 290.dp)) {
                SettingRow("Account", "Signed in as ${username.orEmpty()}  •  change password, sign out", Modifier.focusRequester(first)) { onPage("account") }
                SettingRow("Playback", "Remember playback mode per title: " + if (rememberMode) "On" else "Off") { onPage("playback") }
                SettingRow("Your data", "Clear favorites or recently watched") { onPage("data") }
                SettingRow("Parental controls", "Hide adult channels behind a PIN") { onPage("parental") }
                SettingRow("Server", serverUrl.ifBlank { "Not set" }) { onPage("server") }
                Text("Providers, integrations, proxies and the server console are managed on the website.", color = Tv.Mut, fontSize = 24.sp, modifier = Modifier.padding(top = 24.dp))
            }
        }
        "account" -> {
            var cur by remember { mutableStateOf("") }; var nw by remember { mutableStateOf("") }; var nw2 by remember { mutableStateOf("") }; var err by remember { mutableStateOf("") }
            TvAuthShell("Account", "SETTINGS") {
                Text("Signed in as ${username.orEmpty()}", color = Tv.Mut, fontSize = 24.sp)
                TvField(cur, { cur = it }, "Current password", secret = true)
                TvField(nw, { nw = it }, "New password", secret = true)
                TvField(nw2, { nw2 = it }, "Confirm new password", secret = true)
                TvButton("Change password", pri = true) {
                    err = ""
                    if (cur.isBlank() || nw.isBlank()) err = "Enter your current and new password."
                    else if (nw != nw2) err = "New passwords do not match."
                    else onChangePassword(cur, nw) { ok -> if (!ok) err = "Could not change the password. Check your current password." }
                }
                TvButton("Sign out") { confirm = { TvConfirm("Sign out of Zende?", "You will need to sign in again on this TV.", "Sign out", { confirm = null; onSignOut() }, { confirm = null }) } }
                TvButton("Back") { onPage("menu") }
                Text(err, color = Color(0xFFFF6B6B), fontSize = 28.sp, modifier = Modifier.height(40.dp))
            }
        }
        "playback" -> {
            var msg by remember { mutableStateOf("") }
            TvAuthShell("Playback", "SETTINGS") {
                Text("When on, the playback mode you pick (Direct, Remux or Full convert) is remembered for each movie, and for each series.", color = Tv.Mut, fontSize = 24.sp)
                TvButton("Remember playback mode: " + if (rememberMode) "On" else "Off") { rememberMode = !rememberMode; prefs.edit().putBoolean("remember", rememberMode).apply() }
                TvButton("Clear saved playback modes") {
                    val keys = prefs.all.keys.filter { it.startsWith("compat:") }
                    prefs.edit().apply { keys.forEach(::remove) }.apply()
                    msg = "Cleared ${keys.size} saved choice" + if (keys.size == 1) "" else "s"
                }
                TvButton("Back") { onPage("menu") }
                Text(msg, color = Tv.Mut, fontSize = 24.sp)
            }
        }
        "data" -> {
            var msg by remember { mutableStateOf("") }
            TvAuthShell("Your data", "SETTINGS") {
                Text("Home rows and Favorites are built from your watch history and saved channels. Reset them here; your catalog and channels are not touched.", color = Tv.Mut, fontSize = 24.sp)
                TvButton("Clear favorites") { confirm = { TvConfirm("Clear all favorites?", "This removes every saved channel and title from Favorites.", "Clear", { confirm = null; onClearFavorites { ok -> msg = if (ok) "Favorites cleared." else "Could not clear everything. Try again." } }, { confirm = null }) } }
                TvButton("Clear recently watched") { confirm = { TvConfirm("Clear recently watched?", "This empties Continue Watching and your viewing history.", "Clear", { confirm = null; onClearHistory { ok -> msg = if (ok) "Recently watched cleared." else "Could not clear everything. Try again." } }, { confirm = null }) } }
                TvButton("Back") { onPage("menu") }
                Text(msg, color = Tv.Mut, fontSize = 24.sp)
            }
        }
        "parental" -> {
            var st by remember { mutableStateOf<ParentalState?>(null) }; var failed by remember { mutableStateOf(false) }
            LaunchedEffect(Unit) { loadParental { st = it; failed = it == null } }
            var enabled by remember(st) { mutableStateOf(st?.enabled == true) }
            var pats by remember(st) { mutableStateOf(st?.hiddenPatterns.orEmpty().joinToString(", ")) }
            var pin by remember { mutableStateOf("") }; var pin2 by remember { mutableStateOf("") }; var hint by remember { mutableStateOf("") }
            TvAuthShell("Parental controls", "SETTINGS") {
                val s = st
                if (failed) Text("Could not load parental controls.", color = Color(0xFFFF6B6B), fontSize = 24.sp)
                else if (s == null) Text("Loading…", color = Tv.Mut, fontSize = 24.sp)
                else if (!s.canManage) Text("This is a household setting. Only an administrator can change it." + if (s.enabled) " It is on: ${s.hiddenPatterns.size} hidden terms." else " It is off.", color = Tv.Mut, fontSize = 24.sp)
                else {
                    Text("Channels whose name or group contains a hidden term are locked.", color = Tv.Mut, fontSize = 24.sp)
                    TvButton("Parental controls: " + if (enabled) "On" else "Off") { enabled = !enabled }
                    TvField(pats, { pats = it }, "Hidden terms, e.g. adult, xxx, 18+")
                    TvField(pin, { pin = it }, if (s.hasPin) "New PIN (4–12 digits), blank to keep" else "PIN (4–12 digits)", secret = true)
                    TvField(pin2, { pin2 = it }, "Confirm PIN", secret = true)
                    TvButton("Save", pri = true) {
                        hint = ""
                        if (pin.isNotEmpty() && !Regex("^\\d{4,12}$").matches(pin)) hint = "The PIN must be 4–12 digits."
                        else if (pin != pin2) hint = "PIN confirmation does not match."
                        else saveParental(enabled, pats.split(",").map { it.trim() }.filter { it.isNotEmpty() }, pin.ifEmpty { null }) { ok -> hint = if (ok) "Parental controls saved" else "Could not save parental controls."; if (ok) { pin = ""; pin2 = "" } }
                    }
                }
                TvButton("Back") { onPage("menu") }
                Text(hint, color = Color(0xFFFF6B6B), fontSize = 24.sp)
            }
        }
        "server" -> TvServerSetup(serverUrl, false, { onSaveServer(it) }, { onPage("menu") })
    }
    confirm?.invoke()
}
