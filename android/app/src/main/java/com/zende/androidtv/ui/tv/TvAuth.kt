package com.zende.androidtv.ui.tv

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import com.zende.androidtv.R
import com.zende.androidtv.model.PairSession

/** Samsung `.btn`: card-coloured rounded button, pink ring + slight grow on focus; `pri` = accent fill. */
@Composable
fun TvButton(text: String, modifier: Modifier = Modifier, pri: Boolean = false, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(16.dp)
    Box(
        modifier.fillMaxWidth().padding(vertical = 10.dp).scale(if (focused) 1.04f else 1f).clip(shape)
            .background(if (pri) Tv.Acc else Tv.Card)
            .border(3.dp, if (focused) Tv.Acc else Color.Transparent, shape)
            .onFocusChanged { focused = it.isFocused }.clickable(onClick = onClick)
            .padding(horizontal = 32.dp, vertical = 20.dp),
    ) { Text(text, color = if (pri) Tv.Dark else Tv.Fg, fontSize = 28.sp, fontWeight = if (pri) FontWeight.Bold else FontWeight.Normal, maxLines = 1, overflow = TextOverflow.Ellipsis) }
}

/** Samsung `input`: same chrome as `.btn`; read-only until OK so landing on it does not open the keyboard. */
@Composable
fun TvField(value: String, onValue: (String) -> Unit, placeholder: String, modifier: Modifier = Modifier, secret: Boolean = false, onDone: () -> Unit = {}) {
    var focused by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf(false) }
    val focusManager = androidx.compose.ui.platform.LocalFocusManager.current
    var armed by remember { mutableStateOf(false) }
    val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    LaunchedEffect(editing) { if (editing) keyboard?.show() else keyboard?.hide() }
    if (editing) BackHandler { editing = false }
    val shape = RoundedCornerShape(16.dp)
    Box(
        modifier.fillMaxWidth().padding(vertical = 10.dp).scale(if (focused) 1.04f else 1f).clip(shape).background(Tv.Card)
            .border(3.dp, if (focused) Tv.Acc else Color.Transparent, shape).padding(horizontal = 32.dp, vertical = 20.dp),
    ) {
        if (value.isEmpty()) Text(placeholder, color = Tv.Mut, fontSize = 28.sp, maxLines = 1)
        BasicTextField(
            value, onValue, Modifier.fillMaxWidth()
                .onFocusChanged { focused = it.isFocused; if (!it.isFocused) editing = false }
                .onPreviewKeyEvent { e ->
                    val dir = when (e.key) { Key.DirectionRight -> androidx.compose.ui.focus.FocusDirection.Right; Key.DirectionLeft -> androidx.compose.ui.focus.FocusDirection.Left; Key.DirectionDown -> androidx.compose.ui.focus.FocusDirection.Down; Key.DirectionUp -> androidx.compose.ui.focus.FocusDirection.Up; else -> null }
                    if (!editing && dir != null) { if (e.type == KeyEventType.KeyDown) focusManager.moveFocus(dir) else true }
                    else if (e.key != Key.DirectionCenter && e.key != Key.Enter) false
                    else if (e.type == KeyEventType.KeyDown) { armed = true; true }
                    else { if (armed) editing = true; armed = false; true }
                },
            singleLine = true, readOnly = !editing,
            textStyle = TextStyle(color = Tv.Fg, fontSize = 28.sp), cursorBrush = SolidColor(Color.White),
            visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done), keyboardActions = KeyboardActions(onDone = { editing = false; onDone() }),
        )
    }
}

/** Left brand/eyebrow/headline + right panel, like Tizen `authShell`. */
@Composable
fun TvAuthShell(title: String, sub: String, content: @Composable () -> Unit) {
    Box(Modifier.fillMaxSize().background(Tv.Bg)) {
        Column(Modifier.offset(x = 96.dp, y = 96.dp).width(900.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Image(painterResource(R.drawable.zende_icon), null, Modifier.size(48.dp).clip(RoundedCornerShape(10.dp)))
                Text("Zende", color = Tv.Fg, fontSize = 34.sp, fontWeight = FontWeight.Bold)
            }
            Text("YOUR ENTERTAINMENT, BEAUTIFULLY SIMPLE", color = Tv.Acc, fontSize = 22.sp, letterSpacing = 6.sp, modifier = Modifier.padding(top = 200.dp, bottom = 18.dp))
            Text("Everything you love.", color = Tv.Fg, fontSize = 76.sp, fontWeight = FontWeight.Bold, lineHeight = 80.sp)
            Text("One screen away.", color = Tv.Fg, fontSize = 76.sp, fontWeight = FontWeight.Bold, lineHeight = 80.sp)
        }
        Column(
            Modifier.align(Alignment.TopEnd).offset(x = (-140).dp, y = 60.dp).width(720.dp).clip(RoundedCornerShape(28.dp)).background(Color(0xFF11141D))
                .border(2.dp, Color(0xFF232936), RoundedCornerShape(28.dp)).padding(horizontal = 56.dp, vertical = 48.dp),
        ) {
            Text(sub, color = Tv.Mut, fontSize = 22.sp, letterSpacing = 6.sp)
            Text(title, color = Tv.Fg, fontSize = 48.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 8.dp, bottom = 28.dp))
            content()
        }
    }
}

@Composable
fun TvLogin(pair: PairSession?, busy: Boolean, error: String?, onLogin: (String, String) -> Unit, onChangeServer: () -> Unit, onExit: () -> Unit) {
    BackHandler(onBack = onExit)
    var user by remember { mutableStateOf("") }
    var pass by remember { mutableStateOf("") }
    TvAuthShell("Sign in to Zende", "WELCOME BACK") {
        Text(if (pair == null) "Or approve this TV from a signed-in phone…" else "Scan with a phone signed in to Zende, then approve this TV:", color = Tv.Mut, fontSize = 24.sp)
        pair?.verificationUri?.let { uri ->
            Image(qr(uri).asImageBitmap(), "Sign-in QR code", Modifier.padding(vertical = 8.dp).size(190.dp).clip(RoundedCornerShape(12.dp)).background(Color.White).padding(10.dp))
        }
        TvField(user, { user = it }, "Username")
        TvField(pass, { pass = it }, "Password", secret = true)
        TvButton(if (busy) "Signing in…" else "Sign in", pri = true) { if (!busy && user.isNotBlank() && pass.isNotBlank()) onLogin(user, pass) }
        TvButton("Change server") { onChangeServer() }
        Text(error.orEmpty(), color = Color(0xFFFF6B6B), fontSize = 28.sp, modifier = Modifier.height(40.dp))
    }
}

@Composable
fun TvServerSetup(current: String, firstRun: Boolean, onSave: (String) -> Unit, onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    var url by remember { mutableStateOf(current.ifBlank { "http://" }) }
    var err by remember { mutableStateOf("") }
    TvAuthShell(if (firstRun) "Connect to your server" else "Server settings", if (firstRun) "WELCOME" else "SETTINGS") {
        Text("Address of the Zende server on your network, e.g. http://192.168.1.10:8077", color = Tv.Mut, fontSize = 24.sp)
        TvField(url, { url = it }, "http://")
        TvButton("Continue", pri = true) {
            val v = url.trim().trimEnd('/')
            if (!Regex("^https?://[^/\\s]+").containsMatchIn(v)) err = "Enter a valid http(s) address." else onSave(v)
        }
        Text(err, color = Color(0xFFFF6B6B), fontSize = 28.sp, modifier = Modifier.height(40.dp))
    }
}

private fun qr(value: String): Bitmap {
    val m = QRCodeWriter().encode(value, BarcodeFormat.QR_CODE, 512, 512)
    return Bitmap.createBitmap(m.width, m.height, Bitmap.Config.ARGB_8888).also { b ->
        for (x in 0 until m.width) for (y in 0 until m.height) b.setPixel(x, y, if (m[x, y]) android.graphics.Color.BLACK else android.graphics.Color.WHITE)
    }
}
