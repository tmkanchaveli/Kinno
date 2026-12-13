package com.nuvio.tv.core.tmdb

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TmdbNetworkReleasePolicyTest {
    @Test fun fullDateBoundaryIncludesTodayButNotTomorrow() {
        assertTrue(isReleasedNetworkDate("2030-01-01", "2030-01-01"))
        assertTrue(isReleasedNetworkDate("2029-12-31", "2030-01-01"))
        assertFalse(isReleasedNetworkDate("2030-01-02", "2030-01-01"))
    }

    @Test fun unknownYearOnlyAndInvalidCalendarDatesAreNotAiredEvidence() {
        for (date in listOf(null, "", "2020", "2030-02-30", "2030-13-01")) {
            assertFalse(isReleasedNetworkDate(date, "2030-12-31"))
        }
        assertTrue(isReleasedNetworkDate("2028-02-29", "2030-12-31"))
    }
}
