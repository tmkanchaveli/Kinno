package com.nuvio.tv.ui.screens.detail

import com.nuvio.tv.data.local.ProfileStorageOwner
import com.nuvio.tv.domain.model.NextToWatch
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class MetaDetailsSessionState @Inject constructor() {
    private data class CacheKey(
        val owner: ProfileStorageOwner,
        val progressSource: String,
        val contentId: String,
        val contentType: String
    )

    private val nextToWatchCache = ConcurrentHashMap<CacheKey, NextToWatch>()

    fun getNextToWatch(
        owner: ProfileStorageOwner,
        progressSource: String,
        contentId: String,
        contentType: String
    ): NextToWatch? = nextToWatchCache[cacheKey(
        owner = owner,
        progressSource = progressSource,
        contentId = contentId,
        contentType = contentType
    )]

    fun putNextToWatch(
        owner: ProfileStorageOwner,
        progressSource: String,
        contentId: String,
        contentType: String,
        nextToWatch: NextToWatch
    ) {
        nextToWatchCache[cacheKey(
            owner = owner,
            progressSource = progressSource,
            contentId = contentId,
            contentType = contentType
        )] = nextToWatch
    }

    private fun cacheKey(
        owner: ProfileStorageOwner,
        progressSource: String,
        contentId: String,
        contentType: String
    ) = CacheKey(
        owner = owner,
        progressSource = progressSource.trim().uppercase(),
        contentId = contentId.trim().lowercase(),
        contentType = contentType.trim().lowercase()
    )
}
