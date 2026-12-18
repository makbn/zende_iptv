package com.zende.androidtv.ui.player

import com.zende.androidtv.model.PlaybackNeighborRef
import com.zende.androidtv.model.StreamSessionMeta

data class PlaybackEpisodeRef(
    val season: String,
    val episodeNum: String,
    val title: String,
    val playUrl: String,
    val durationSeconds: Int? = null,
)

data class PlaybackLaunch(
    val title: String,
    val upstreamUrl: String,
    val contentKind: String,
    val displayTitle: String = "",
    val displaySubtitle: String? = null,
    val imdbId: String? = null,
    val tmdbId: String? = null,
    val releaseName: String? = null,
    val year: String? = null,
    val season: String? = null,
    val episodeNum: String? = null,
    val seriesId: String? = null,
    val seriesTitle: String? = null,
    val episodeIndex: Int = -1,
    val durationSeconds: Int? = null,
    val hasPrevious: Boolean = false,
    val hasNext: Boolean = false,
    val previous: PlaybackNeighborRef? = null,
    val next: PlaybackNeighborRef? = null,
    val episodes: List<PlaybackEpisodeRef> = emptyList(),
    /** "Start over": ignore the saved position. */
    val noResume: Boolean = false,
) {
    val isVod: Boolean get() = contentKind == "movie" || contentKind == "episode"

    val chromeTitle: String
        get() = displayTitle.ifBlank { cleanMediaDisplayTitle(title) }.ifBlank { title }

    fun toMeta(): StreamSessionMeta = StreamSessionMeta(
        contentKind = contentKind.takeIf { it == "live" || it == "movie" || it == "episode" },
        displayTitle = chromeTitle.takeIf { it.isNotBlank() },
        displaySubtitle = displaySubtitle?.takeIf { it.isNotBlank() },
        durationSeconds = durationSeconds?.takeIf { it > 0 },
        seriesId = seriesId?.takeIf { it.isNotBlank() },
        seriesTitle = seriesTitle?.takeIf { it.isNotBlank() }?.let(::cleanMediaDisplayTitle),
        season = season?.takeIf { it.isNotBlank() },
        episodeNum = episodeNum?.takeIf { it.isNotBlank() },
        episodeTitle = when {
            contentKind == "episode" -> cleanMediaDisplayTitle(title.substringAfterLast(" · ").ifBlank { title })
                .takeIf { it.isNotBlank() }
            else -> null
        },
        episodeIndex = episodeIndex.takeIf { it >= 0 },
        searchTitle = cleanMediaDisplayTitle(seriesTitle ?: title).takeIf { it.isNotBlank() },
        year = year?.takeIf { it.isNotBlank() },
        imdbId = imdbId?.takeIf { it.isNotBlank() },
        tmdbId = tmdbId?.takeIf { it.isNotBlank() },
        hasPrevious = hasPrevious,
        hasNext = hasNext,
        previous = previous,
        next = next,
    )

    /** Fold server session metadata (watchIds, titles, ids) into the local launch. */
    fun withSession(meta: StreamSessionMeta?): PlaybackLaunch {
        if (meta == null) return this
        fun merge(local: PlaybackNeighborRef?, remote: PlaybackNeighborRef?): PlaybackNeighborRef? = when {
            remote == null -> local
            local == null -> remote
            local.season == remote.season && local.episodeNum == remote.episodeNum ->
                local.copy(watchId = remote.watchId ?: local.watchId)
            else -> local
        }
        val previousRef = merge(previous, meta.previous)
        val nextRef = merge(next, meta.next)
        return copy(
            displayTitle = meta.displayTitle?.takeIf { it.isNotBlank() } ?: displayTitle,
            displaySubtitle = meta.displaySubtitle?.takeIf { it.isNotBlank() } ?: displaySubtitle,
            imdbId = imdbId ?: meta.imdbId,
            tmdbId = tmdbId ?: meta.tmdbId,
            year = year ?: meta.year,
            season = season ?: meta.season,
            episodeNum = episodeNum ?: meta.episodeNum,
            seriesId = seriesId ?: meta.seriesId,
            seriesTitle = seriesTitle ?: meta.seriesTitle,
            durationSeconds = durationSeconds ?: meta.durationSeconds,
            previous = previousRef,
            next = nextRef,
            hasPrevious = hasPrevious || previousRef != null,
            hasNext = hasNext || nextRef != null,
        )
    }

    companion object {
        fun cleanMediaDisplayTitle(raw: String?): String {
            if (raw.isNullOrBlank()) return ""
            var name = raw.trim()
            name = name.replace(Regex("""\s*\[[^\]]*\]"""), "").trim()
            name = name.replace(Regex("""\s*\(\s*\d{3,4}\s*p\s*\)""", RegexOption.IGNORE_CASE), "").trim()
            name = name.replace(Regex("""\s*\(\s*(4K|UHD)\s*\)""", RegexOption.IGNORE_CASE), "").trim()
            name = name.replace(Regex("""\s*\(\s*(19|20)\d{2}\s*\)"""), "").trim()
            name = name.replace(Regex("""^[#@]+"""), "").trim()
            name = name.replace(Regex("""\s+"""), " ").trim()
            return name.ifBlank { raw.trim() }
        }

        fun neighborFrom(episodes: List<PlaybackEpisodeRef>, index: Int): PlaybackNeighborRef? {
            val ep = episodes.getOrNull(index) ?: return null
            return PlaybackNeighborRef(
                season = ep.season,
                episodeNum = ep.episodeNum,
                title = cleanMediaDisplayTitle(ep.title).ifBlank { ep.title },
                playUrl = ep.playUrl,
                episodeIndex = index,
                durationSeconds = ep.durationSeconds,
            )
        }
    }
}

/** What the player needs once the server has prepared the stream (the player screen opens first and waits for this). */
data class PlaybackReady(
    val url: String,
    val contentType: String,
    val token: String?,
    val cookies: String?,
    val launch: PlaybackLaunch?,
    val error: String? = null,
)

object PlaybackHandoff {
    var launch: PlaybackLaunch? = null
    /** Set when the stream is ready; the player screen is already visible, showing a loader, until then. */
    val ready = kotlinx.coroutines.flow.MutableStateFlow<PlaybackReady?>(null)
    /** Called if the player screen is closed before the stream was ready. */
    var onCancel: (() -> Unit)? = null
}
