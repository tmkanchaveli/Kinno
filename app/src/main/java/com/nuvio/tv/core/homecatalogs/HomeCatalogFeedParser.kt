package com.nuvio.tv.core.homecatalogs

import com.nuvio.tv.domain.model.ContentType
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** Public MDBList array order is authoritative; rank is an ordering weight, never an ordinal. */
internal fun parseHomeCatalogFeed(content: String, definition: HomeCatalogDefinition,
    referenceLimit: Int = if (definition.id == "coming_soon") HOME_CATALOG_MAX_REFERENCES else definition.maxItems,
): List<HomeCatalogReference> {
    if (content.toByteArray(Charsets.UTF_8).size > HOME_CATALOG_MAX_BYTES) throw HomeCatalogException()
    val rows = try { Json.parseToJsonElement(content) as? JsonArray } catch (_: Exception) { null }
        ?: throw HomeCatalogException()
    val seen = mutableSetOf<Pair<ContentType, Int>>()
    // Date-filtered shelves may need later references after release dates are checked during hydration.
    val retainedLimit = referenceLimit.coerceIn(0, HOME_CATALOG_MAX_REFERENCES)
    if (retainedLimit == 0) return emptyList()
    return buildList {
        for (value in rows.take(HOME_CATALOG_MAX_REFERENCES)) {
            val row = value as? JsonObject ?: continue
            fun text(key: String) = (row[key] as? JsonPrimitive)?.contentOrNull
            // Match the existing non-adult Home policy; unknown explicit values fail closed.
            if (row.containsKey("adult") && text("adult")?.lowercase() !in setOf("false", "0")) continue
            val type = when (text("mediatype")) {
                "movie" -> ContentType.MOVIE
                "show" -> ContentType.SERIES
                else -> continue
            }
            if (type != definition.type) continue
            val id = text("id")?.toIntOrNull()?.takeIf { it > 0 } ?: continue
            val title = (row["title"] as? JsonPrimitive)?.takeIf { it.isString }?.content
                ?.trim()?.takeIf { it.isNotEmpty() && it.length <= 512 } ?: continue
            if (!seen.add(type to id)) continue
            val imdb = text("imdb_id")?.takeIf { it.matches(Regex("tt[0-9]{5,12}")) }
            val year = text("release_year")?.toIntOrNull()?.takeIf { it in 1870..2200 }
            add(HomeCatalogReference(id, imdb, title, type, year))
            if (size >= retainedLimit) break
        }
    }
}
