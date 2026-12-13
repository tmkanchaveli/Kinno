package com.nuvio.tv.ui.screens.home

import com.nuvio.tv.core.homecatalogs.HOME_CATALOGS
import com.nuvio.tv.core.homecatalogs.HomeCatalogDefinition
import com.nuvio.tv.core.poster.withCustomPosterUrl
import com.nuvio.tv.core.util.isUnreleased
import com.nuvio.tv.domain.model.CatalogRow
import com.nuvio.tv.domain.model.MetaPreview
import com.nuvio.tv.domain.model.PLACEHOLDER_IMAGE_URL
import com.nuvio.tv.domain.model.stableKey
import com.nuvio.tv.ui.util.StableList
import com.nuvio.tv.ui.util.asStable
import java.net.URI
import java.time.Clock
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.Locale
import java.util.TimeZone

private val publicListPathPattern = Regex("/lists/[A-Za-z0-9_-]+/[A-Za-z0-9_-]+")
private val publicArtworkId = Regex("tt[0-9]{5,12}")

private fun MetaPreview.withCinemetaArtwork(): MetaPreview {
    if (!poster.isNullOrBlank()) return this
    val publicId = (imdbId?.takeIf { it.isNotBlank() } ?: id).takeIf(publicArtworkId::matches) ?: return this
    return copy(
        poster = "https://images.metahub.space/poster/small/$publicId/img",
        background = background?.takeIf { it.isNotBlank() }
            ?: "https://images.metahub.space/background/medium/$publicId/img".takeIf { landscapePoster.isNullOrBlank() },
    )
}

/** Only enabled, visible rows are supplied here; display titles never identify a provider. */
internal fun matchedHomeCatalogSources(enabledRows: List<CatalogRow>, hideUnreleased: Boolean = false,
    clock: Clock = Clock.systemDefaultZone(),
): Map<String, CatalogRow> = buildMap {
    HOME_CATALOGS.forEach { definition ->
        val target = canonicalPublicList(definition.url)
        enabledRows.asSequence().filter { row ->
            row.items.isNotEmpty() && row.apiType == definition.type.toApiString() &&
                (sequenceOf(row.catalogId, row.addonBaseUrl) + row.extraArgs.values.asSequence())
                    .any { canonicalPublicList(it)?.let { value -> value == target } == true }
        }.map { row ->
            val eligible = row.items.filter { eligibleCuratedItem(it, definition, hideUnreleased, clock) }
            if (eligible.size == row.items.size) row else row.copy(items = eligible)
        }.firstOrNull { it.items.isNotEmpty() }?.let { put(definition.id, it) }
    }
}

private fun eligibleCuratedItem(item: MetaPreview, definition: HomeCatalogDefinition, hideUnreleased: Boolean, clock: Clock): Boolean {
    if (item.apiType != definition.type.toApiString()) return false
    if (definition.id == "coming_soon") {
        val date = item.released?.trim()?.let { raw ->
            runCatching { LocalDate.parse(raw) }.getOrNull()
                ?: runCatching { OffsetDateTime.parse(raw).atZoneSameInstant(ZoneOffset.UTC).toLocalDate() }.getOrNull()
        }
        val today = clock.instant().atZone(ZoneOffset.UTC).toLocalDate()
        return date == null || date.isAfter(today)
    }
    return !hideUnreleased || !item.isUnreleased(LocalDate.now(clock), clock)
}

private fun canonicalPublicList(value: String): String? = runCatching {
    val uri = URI(value.trim())
    if (!uri.scheme.equals("https", true) || !uri.host.equals("mdblist.com", true) ||
        uri.port !in listOf(-1, 443) || uri.userInfo != null || uri.query != null || uri.fragment != null) return null
    val path = uri.rawPath.trimEnd('/').removeSuffix("/json").trimEnd('/')
    path.takeIf { it.matches(publicListPathPattern) }
}.getOrNull()

/** One mapped entry per source; updating one shelf preserves the other eight row instances. */
class HomeCuratedPresentationCache internal constructor(
    private val formattingContext: () -> Pair<String, String> = {
        Locale.getDefault().toLanguageTag() to TimeZone.getDefault().id
    },
) {
    private data class Input(val items: List<MetaPreview>, val loading: Boolean, val landscape: Boolean,
        val ratings: Boolean, val posterPattern: String, val usePublicArtwork: Boolean)
    private data class Entry(val input: Input, val row: HeroCarouselRow)
    private val rows = mutableMapOf<String, Entry>()
    private var context: HomeCuratedContext? = null
    private var formattingKey: Pair<String, String>? = null

    internal fun configure(next: HomeCuratedContext) {
        if (context == next) return
        context = next
        rows.clear()
    }

    internal fun row(definition: HomeCatalogDefinition, state: HomeCuratedShelfState,
        matching: CatalogRow?, landscape: Boolean, showRatings: Boolean,
        hideUnreleased: Boolean, clock: Clock, posterPattern: String, allowPublicArtwork: Boolean): HeroCarouselRow {
        val currentFormattingKey = formattingContext()
        if (formattingKey != currentFormattingKey) {
            formattingKey = currentFormattingKey
            rows.clear()
        }
        // Eligibility stays live even when the ViewModel survives a route return.
        // A midnight release boundary can change items without a source refresh.
        val items = (matching?.items ?: state.items).asSequence()
            .filter { eligibleCuratedItem(it, definition, hideUnreleased, clock) }
            .distinctBy { it.apiType to it.id }.take(definition.maxItems).toList()
        val loading = matching == null && state.phase in setOf(HomeCuratedPhase.IDLE, HomeCuratedPhase.LOADING)
        val usePublicArtwork = allowPublicArtwork && matching == null
        val input = Input(items, loading, landscape, showRatings, posterPattern, usePublicArtwork)
        rows[definition.id]?.takeIf { it.input == input }?.let { return it.row }
        val key = HOME_CURATED_PREFIX + definition.id
        val source = CatalogRow(HOME_CURATED_ADDON, "MDBList", "", definition.id, definition.title,
            definition.type, items = items, hasMore = false)
        val previous = rows[definition.id]?.takeIf { it.input.posterPattern == posterPattern && it.input.usePublicArtwork == usePublicArtwork }
            ?.row?.items?.list.orEmpty().associateBy { it.key }
        val mapped = if (items.isEmpty() && loading) (0 until 8).map { index ->
            val id = "__placeholder_${definition.id}_$index"
            ModernCarouselItem(
                key = "$key:placeholder:$index", title = "", subtitle = null, imageUrl = PLACEHOLDER_IMAGE_URL,
                heroPreview = HeroPreview("", null, null, null, yearText = null, imdbText = null,
                    genres = StableList(), poster = null, backdrop = null, imageUrl = PLACEHOLDER_IMAGE_URL),
                payload = ModernPayload.Catalog("$key:placeholder:$index", id, source.apiType, "", "", null, source.apiType),
            )
        } else items.map { item ->
            val itemKey = "$key:${item.apiType}:${item.id}"
            val art = if (usePublicArtwork) item.withCinemetaArtwork() else item
            val mappedItem = buildCatalogItem(art.withCustomPosterUrl(posterPattern), source, landscape, occurrence = 0,
                showImdbRatings = showRatings, previousCachedItem = previous[itemKey])
            mappedItem.copy(key = itemKey,
                payload = (mappedItem.payload as ModernPayload.Catalog).copy(focusKey = itemKey))
        }
        return HeroCarouselRow(key, definition.title, globalRowIndex = -100 - HOME_CATALOGS.indexOf(definition),
            items = mapped.asStable(), catalogId = definition.id, addonId = HOME_CURATED_ADDON,
            apiType = source.apiType, hasMore = false, supportsSkip = false, isLoading = loading)
            .also { rows[definition.id] = Entry(input, it) }
    }
}

internal fun addHomeCuratedRows(
    presentation: ModernHomePresentationState,
    state: HomeCuratedRowsState,
    enabledCatalogRows: List<CatalogRow>,
    landscape: Boolean,
    showRatings: Boolean,
    cache: HomeCuratedPresentationCache,
    hideUnreleased: Boolean = false,
    clock: Clock = Clock.systemDefaultZone(),
    enabledIds: Set<String> = HOME_CATALOGS.mapTo(mutableSetOf()) { it.id },
    posterPattern: String = "",
    allowPublicArtwork: Boolean = false,
): ModernHomePresentationState {
    val definitions = HOME_CATALOGS.filter { it.id in enabledIds }
    val matching = matchedHomeCatalogSources(enabledCatalogRows, hideUnreleased, clock).filterKeys { it in enabledIds }
    val replaced = matching.values.mapTo(mutableSetOf()) { it.stableKey() }
    val ordinary = presentation.rows.list.filter { !it.key.startsWith(HOME_CURATED_PREFIX) && it.key !in replaced }
    val rows = ordinary.filter { it.key == MODERN_CONTINUE_WATCHING_ROW_KEY } +
        definitions.map { definition -> cache.row(definition,
            state.shelves[definition.id] ?: HomeCuratedShelfState(), matching[definition.id], landscape, showRatings, hideUnreleased, clock, posterPattern, allowPublicArtwork) } +
        ordinary.filterNot { it.key == MODERN_CONTINUE_WATCHING_ROW_KEY }
    return ModernHomePresentationState(rows.asStable(), buildCarouselRowLookups(rows))
}
