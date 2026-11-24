package com.zende.androidtv.api

import com.zende.androidtv.model.Channel

class SeriesApi(factory: ZendeApiFactory) : BaseApi(factory) {
    suspend fun details(series: Channel) = execute {
        service.seriesInfo(
            url = series.url,
            tvgId = series.tvgId,
            channelId = series.providerChannelId,
            title = series.displayTitle,
        )
    }

    suspend fun byId(seriesId: String, episodeUrl: String?, title: String?) = execute {
        service.seriesInfo(url = episodeUrl, seriesId = seriesId, title = title)
    }
}
