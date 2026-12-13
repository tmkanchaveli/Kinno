package com.nuvio.tv.ui.screens.sports

import com.nuvio.tv.core.sports.SportsFixture
import com.nuvio.tv.core.sports.SportsKind
import com.nuvio.tv.core.sports.SportsParticipant

/** Keep displayed teams in score order without changing the provider title used as evidence. */
internal fun SportsFixture.hubDisplayTitle(versus: String): String =
    hubSoccerPair()?.joinToString(" $versus ") { it.entity.name } ?: title

internal fun SportsFixture.hubSoccerPair(): List<SportsParticipant>? =
    participants.takeIf { pair ->
        sport == SportsKind.Soccer && pair.size == 2 && pair.all { it.entity.name.isNotBlank() }
    }
