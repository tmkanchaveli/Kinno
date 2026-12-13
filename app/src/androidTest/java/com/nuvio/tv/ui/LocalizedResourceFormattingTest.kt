package com.nuvio.tv.ui

import android.content.res.Configuration
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.nuvio.tv.R
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LocalizedResourceFormattingTest {
    private fun localizedContext(language: String) =
        InstrumentationRegistry.getInstrumentation().targetContext.let { context ->
            val configuration = Configuration(context.resources.configuration)
            configuration.setLocale(Locale.forLanguageTag(language))
            context.createConfigurationContext(configuration)
        }

    @Test fun vietnameseCollectionFolderFormatsItsSourceCount() {
        val context = localizedContext("vi")
        assertEquals("3 nguồn", context.getString(R.string.collections_editor_source_count, 3))
    }

    @Test fun unsupportedFormatRecoveryNamesTheVideoFormatInEverySupportedLanguage() {
        val resource = R.string.player_error_unsupported_format
        val dimensions = "3840 × 2160"
        val english = localizedContext("en").getString(resource, dimensions)
        val languages = listOf(
            "ar", "es-419", "sr-Latn", "bg", "bn", "bs", "cs", "da", "de", "el", "es", "fr", "hi",
            "hr", "hu", "id", "it", "he", "ja", "lt", "nl", "no", "pl", "pt-BR", "pt-PT", "ro",
            "ru", "sk", "sl", "sq", "sv", "ta", "tr", "uk", "vi", "zh-CN", "zh-TW"
        )
        for (language in languages) {
            val message = localizedContext(language).getString(resource, dimensions)
            assertTrue(language, message != english && message.contains("[$dimensions]"))
        }
        assertEquals(
            "Dein Gerät unterstützt dieses Format möglicherweise nicht. Probiere eine andere Quelle. [$dimensions]",
            localizedContext("de").getString(resource, dimensions)
        )
    }

    @Test fun bosnianProviderErrorsIdentifyTheAttemptedAddonContentAndType() {
        val context = localizedContext("bs")
        for (resource in listOf(R.string.error_meta_tried_issues, R.string.error_stream_tried_issues)) {
            val message = context.getString(resource, "Provider A", "tt123", "movie", "timeout")
            assertTrue(message, message.contains("Provider A") && message.contains("ID=tt123 (tip=movie)") && message.contains("timeout"))
        }
    }
}
