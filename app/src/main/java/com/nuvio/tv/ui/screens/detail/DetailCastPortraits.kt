package com.nuvio.tv.ui.screens.detail

import com.nuvio.tv.domain.model.MetaCastMember
import java.net.URI
import java.util.Locale

internal fun isCrewCredit(member: MetaCastMember): Boolean = member.character?.trim()?.let {
    it.equals("Creator", true) || it.equals("Director", true) || it.equals("Writer", true)
} == true

internal fun hasCastPortrait(photo: String?): Boolean {
    val value = photo?.trim()?.takeIf { it.isNotEmpty() } ?: return false
    return runCatching {
        val uri = URI(value)
        when (uri.scheme?.lowercase(Locale.ROOT)) {
            "https", "http" -> !uri.host.isNullOrBlank()
            "content", "file", "android.resource" -> !uri.schemeSpecificPart.isNullOrBlank()
            else -> false
        }
    }.getOrDefault(false)
}

internal fun needsCastPortraits(credits: List<MetaCastMember>): Boolean {
    val actors = credits.filterNot(::isCrewCredit)
    return actors.isEmpty() || actors.any { !hasCastPortrait(it.photo) }
}

/** IDs take priority; a name can match only one existing credit with no conflicting ID. */
internal fun mergeCastPortraits(
    existing: List<MetaCastMember>,
    fetched: List<MetaCastMember>
): List<MetaCastMember> {
    if (fetched.isEmpty()) return existing
    fun name(member: MetaCastMember) = member.name.trim().lowercase(Locale.ROOT)
    val existingActors = existing.filterNot(::isCrewCredit)
    val fetchedById = fetched.filter { it.tmdbId != null }.associateBy { it.tmdbId }
    val fetchedByName = fetched.groupBy(::name)
    val existingByName = existingActors.groupBy(::name)
    fun match(member: MetaCastMember): MetaCastMember? {
        member.tmdbId?.let { fetchedById[it]?.let { found -> return found } }
        if (existingByName[name(member)]?.size != 1) return null
        return fetchedByName[name(member)]?.singleOrNull()?.takeIf {
            member.tmdbId == null || it.tmdbId == null || member.tmdbId == it.tmdbId
        }
    }
    val used = mutableSetOf<MetaCastMember>()
    val hydrated = existingActors.map { member ->
        val remote = match(member) ?: return@map member
        used += remote
        member.copy(
            photo = member.photo.takeIf(::hasCastPortrait) ?: remote.photo,
            tmdbId = member.tmdbId ?: remote.tmdbId,
            character = member.character?.takeIf { it.isNotBlank() } ?: remote.character
        )
    }
    return hydrated + fetched.filterNot { it in used } + existing.filter(::isCrewCredit)
}
