package com.nuvio.tv.ui.theme

import androidx.annotation.DrawableRes
import com.nuvio.tv.R
import com.nuvio.tv.domain.model.AppTheme

@get:DrawableRes
val AppTheme.brandWordmarkResource: Int
    // Kinno's approved orange/ivory identity remains consistent across UI themes.
    // Vector paths keep the custom wordmark crisp at native header/splash sizes.
    get() = R.drawable.kinno_wordmark_vector
