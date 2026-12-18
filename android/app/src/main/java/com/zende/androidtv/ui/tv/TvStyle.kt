package com.zende.androidtv.ui.tv

import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import com.zende.androidtv.model.Channel
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** Design tokens and text helpers shared with the Samsung (Tizen) client: tv/tizen/styles.css + app.js. */
object Tv {
    val Bg = Color(0xFF080A10)
    val Card = Color(0xFF171B26)
    val Fg = Color(0xFFF2F4F8)
    val Mut = Color(0xFFA8AEBE)
    val Acc = Color(0xFFFF4D94)
    val NavText = Color(0xFFCFD6E6)
    val Avatar = Color(0xFF1F3A5F)
    val Dark = Color(0xFF0B0D13)
}

fun cleanName(n: String?): String {
    val s = n.orEmpty()
    return s.replace(Regex("^\\s*[A-Za-z0-9 ]{1,10}\\s*\\|\\s*"), "")
        .replace(Regex("\\s*\\[[^]]*]\\s*"), " ")
        .replace(Regex("\\s+-\\s+(?:19|20)\\d{2}\\b.*$"), "")
        .replace(Regex("\\s+(?:FHD|UHD|HD|SD|4K|HEVC|50 ?FPS)\\b.*$", RegexOption.IGNORE_CASE), "")
        .replace(Regex("^\"(.*)\"$"), "$1")
        .replace(Regex("\\s+"), " ").trim().ifEmpty { s }
}

fun tidy(s: String?): String = s.orEmpty().replace(Regex("\\[[^]]*]\\s*"), "").trim()

/** Name-derived gradient behind logo-only art (same hue hash as the Tizen client). */
fun nameGradient(name: String): Brush {
    var h = 0
    for (c in name) h = (h * 31 + c.code) % 360
    return Brush.linearGradient(listOf(Color.hsl(h.toFloat(), .45f, .22f), Color.hsl(((h + 50) % 360).toFloat(), .55f, .12f)))
}

private val json = Json { ignoreUnknownKeys = true }

fun Channel.pbMeta(): JsonObject = runCatching { json.parseToJsonElement(playbackJson.orEmpty()).jsonObject }.getOrDefault(JsonObject(emptyMap()))

private fun JsonObject.str(k: String) = this[k]?.let { runCatching { it.jsonPrimitive.contentOrNull }.getOrNull() }?.takeIf { it.isNotBlank() && it != "null" }

val Channel.isVod: Boolean get() = contentType == "movie" || contentType == "series" || url.contains("/movie/") || url.contains("/series/") || url.startsWith("zende://series/")
val Channel.hasBackdrop: Boolean get() = !homeMetadata?.backdropUrl.isNullOrBlank() || !homeMetadata?.posterUrl.isNullOrBlank() || (isVod && !tvgLogo.isNullOrBlank())
fun Channel.wideArt(): String? = homeMetadata?.backdropUrl?.takeIf { it.isNotBlank() } ?: homeMetadata?.posterUrl?.takeIf { it.isNotBlank() } ?: tvgLogo?.takeIf { it.isNotBlank() }

fun Channel.durationSec(): Double = homeMetadata?.durationSeconds ?: duration ?: pbMeta()["durationSeconds"]?.let { runCatching { it.jsonPrimitive.doubleOrNull }.getOrNull() } ?: 0.0
fun Channel.progress(): Float { val d = durationSec(); val p = positionSeconds ?: 0.0; return if (p > 0 && d > 0) (p / d).coerceIn(0.0, 1.0).toFloat() else 0f }

fun Channel.cardTitle() = cleanName(homeMetadata?.title ?: name)
fun Channel.cardSub(override: String? = null): String = tidy(override ?: listOfNotNull(homeMetadata?.year, groupTitle).filter { it.isNotBlank() }.take(2).joinToString("  •  "))

/** Season/episode, episode title, time left or duration: same fallbacks as the Tizen hero. */
fun Channel.featureMeta(): String {
    val pm = pbMeta(); val parts = mutableListOf<String>()
    val season = pm.str("season"); val ep = pm.str("episodeNum")
    if (season != null || ep != null) parts += listOfNotNull(season?.let { "S$it" }, ep?.let { "E$it" }).joinToString(" ")
    else (pm.str("year") ?: homeMetadata?.year)?.takeIf { it.isNotBlank() }?.let { parts += it }
    pm.str("episodeTitle")?.takeIf { !Regex("^S\\d+\\s*E\\d+$", RegexOption.IGNORE_CASE).matches(it) }?.let { parts += tidy(it) }
    val dur = durationSec(); val pos = positionSeconds ?: 0.0
    fun mins(x: Double): String { val n = maxOf(1, Math.round(x / 60).toInt()); return if (n < 60) "$n min" else "${n / 60}h" + (if (n % 60 != 0) " ${n % 60}m" else "") }
    if (pos > 10 && dur > 0) parts += mins(maxOf(60.0, dur - pos)) + " left" else if (dur > 0) parts += mins(dur) else groupTitle?.takeIf { it.isNotBlank() }?.let { parts += tidy(it) }
    return parts.filter { it.isNotBlank() }.take(3).joinToString("  •  ")
}

fun Channel.featureText(): String = when {
    !description.isNullOrBlank() -> description
    (positionSeconds ?: 0.0) > 10 -> "Pick up ${heroTitle()} right where you left off."
    isVod -> "Discover this title from your Zende library and settle in for the next chapter."
    else -> "Tune in live from your Zende channel lineup."
}

fun Channel.heroTitle(): String {
    val t = pbMeta().str("seriesTitle") ?: name
    return cleanName(t.replace(Regex("\\s*(?:[-–|]\\s*)?S\\d{1,2}\\s*E\\d{1,3}\\b.*$", RegexOption.IGNORE_CASE), "").replace(Regex("\\s+(?:19|20)\\d{2}\\s*$"), ""))
}
