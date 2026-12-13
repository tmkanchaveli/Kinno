package com.nuvio.tv.domain.model

/** Kinno-owned Home sections and tabs; independent of addon catalog ordering/inheritance. */
data class HomeCustomizationPreferences(
    val sectionOrder: List<String> = emptyList(),
    val hiddenSections: Set<String> = emptySet(),
    val networkOrder: List<Int> = emptyList(),
    val hiddenNetworks: Set<Int> = emptySet(),
    val genreOrder: List<Int> = emptyList(),
    val hiddenGenres: Set<Int> = emptySet(),
) {
    /** Keep identifiers for future catalog versions; callers intersect with their current known IDs. */
    fun normalized(): HomeCustomizationPreferences = copy(
        sectionOrder = sectionOrder.orEmpty().normalizedSectionIds(),
        hiddenSections = hiddenSections.orEmpty().toList().normalizedSectionIds().toSet(),
        networkOrder = networkOrder.orEmpty().normalizedNumericIds(),
        hiddenNetworks = hiddenNetworks.orEmpty().toList().normalizedNumericIds().toSet(),
        genreOrder = genreOrder.orEmpty().normalizedNumericIds(),
        hiddenGenres = hiddenGenres.orEmpty().toList().normalizedNumericIds().toSet(),
    )
}

data class ProfileHomeCustomization(val profileId: Int, val preferences: HomeCustomizationPreferences)

/** Preserve an explicit order, discard obsolete/duplicate IDs, then append newly available IDs. */
fun <T> orderedKnownIds(savedOrder: List<T>, knownIds: List<T>): List<T> {
    val known = knownIds.toSet()
    val result = LinkedHashSet<T>()
    savedOrder.forEach { if (it in known) result.add(it) }
    knownIds.forEach(result::add)
    return result.toList()
}

private fun List<String>.normalizedSectionIds(): List<String> = asSequence()
    .mapNotNull { it?.trim()?.takeIf { id -> id.isNotEmpty() && id.length <= 128 } }
    .distinct().take(128).toList()

private fun List<Int>.normalizedNumericIds(): List<Int> = asSequence()
    .mapNotNull { it?.takeIf { id -> id > 0 } }.distinct().take(128).toList()
