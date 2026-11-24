package com.zende.androidtv.api

import com.zende.androidtv.model.IntroResponse
import com.zende.androidtv.model.PlaybackPositionRequest
import com.zende.androidtv.model.SelectAudioTrackRequest
import com.zende.androidtv.model.SelectAudioTrackResponse
import com.zende.androidtv.model.StreamSession
import com.zende.androidtv.model.StreamSessionDetail
import com.zende.androidtv.model.StreamSessionRequest
import com.zende.androidtv.model.SubtitleLoadRequest
import com.zende.androidtv.model.SubtitleLoadResponse
import com.zende.androidtv.model.SubtitleSearchResponse

class PlaybackApi(factory: ZendeApiFactory) : BaseApi(factory) {
    val serverUrl: String get() = factory.session.serverUrl
    val token: String? get() = factory.session.accessToken
    val cookies: String? get() = factory.session.cookies

    suspend fun open(request: StreamSessionRequest): StreamSession = execute { service.createStream(request) }

    suspend fun session(id: String): StreamSessionDetail = execute { service.streamSession(id) }

    suspend fun selectAudioTrack(id: String, index: Int): SelectAudioTrackResponse =
        execute { service.selectAudioTrack(id, SelectAudioTrackRequest(index)) }

    suspend fun savePosition(id: String, positionSeconds: Double) {
        execute { service.savePlaybackPosition(PlaybackPositionRequest(id, positionSeconds)) }
    }

    fun absolute(path: String): String =
        if (path.startsWith("http://") || path.startsWith("https://")) path
        else serverUrl.trimEnd('/') + "/" + path.trimStart('/')

    suspend fun searchSubtitles(
        imdbId: String?,
        tmdbId: String?,
        season: Int?,
        episode: Int?,
        type: String,
        releaseFilter: String?,
    ): SubtitleSearchResponse = execute {
        service.searchSubtitles(imdbId, tmdbId, season, episode, type, releaseFilter)
    }

    suspend fun loadSubtitle(request: SubtitleLoadRequest): SubtitleLoadResponse =
        execute { service.loadSubtitle(request) }

    suspend fun intro(imdbId: String?, tmdbId: String?, season: Int?, episode: Int?): IntroResponse =
        execute { service.intro(imdbId, tmdbId, season, episode) }
}
