package com.nuvio.tv.core.livetv

import android.content.Context
import android.net.Uri
import com.nuvio.tv.data.local.ProfileDataStore
import com.nuvio.tv.core.profile.ProfileScopedCredentialStore
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.IntoSet
import okhttp3.OkHttpClient
import java.io.IOException
import java.util.concurrent.TimeUnit
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object LiveTvModule {
    @Provides @IntoSet
    fun credentialStore(store: LiveTvStore): ProfileScopedCredentialStore = store

    @Provides @Singleton
    fun repository(@ApplicationContext context: Context, profiles: ProfileDataStore, store: LiveTvStore): LiveTvRepository {
        // No application logging/breadcrumb interceptor: playlist and portal URLs contain secrets.
        val http = OkHttpLiveTvHttp(OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS).readTimeout(45, TimeUnit.SECONDS)
            .callTimeout(60, TimeUnit.SECONDS).build())
        return LiveTvRepository(
            // This flow's first value is persisted; never load the profile manager's seeded id.
            profiles = profiles.activeProfileId,
            store = store,
            http = http,
            readLocalFile = { uri ->
                require(Uri.parse(uri).scheme == "content")
                context.contentResolver.openInputStream(Uri.parse(uri))?.use { input ->
                    val bytes = input.readBytesBounded(LIVE_TV_MAX_BYTES)
                    bytes.toString(Charsets.UTF_8)
                } ?: throw IOException("Playlist file is unavailable")
            }
        )
    }
}

private fun java.io.InputStream.readBytesBounded(limit: Int): ByteArray {
    val output = java.io.ByteArrayOutputStream()
    val buffer = ByteArray(8192)
    while (true) {
        val count = read(buffer)
        if (count < 0) break
        if (output.size() + count > limit) throw IOException("Playlist is too large")
        output.write(buffer, 0, count)
    }
    return output.toByteArray()
}
