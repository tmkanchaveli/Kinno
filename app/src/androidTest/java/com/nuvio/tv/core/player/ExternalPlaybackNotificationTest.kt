package com.nuvio.tv.core.player

import android.app.ActivityManager
import android.app.NotificationManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.Build
import android.os.SystemClock
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.nuvio.tv.BuildConfig
import com.nuvio.tv.MainActivity
import com.nuvio.tv.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ExternalPlaybackNotificationTest {
    @Test
    fun externalPlaybackServiceRunsInForegroundWithCompactNotificationIcon() {
        assumeTrue(BuildConfig.FEATURE_EXTERNAL_PLAYBACK_KEEP_ALIVE_ENABLED)
        assumeTrue(Build.HARDWARE in setOf("ranchu", "goldfish"))
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val notifications = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val activities = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            try {
                scenario.onActivity { ExternalPlaybackKeepAliveService.start(it) }
                val deadline = SystemClock.elapsedRealtime() + 15_000
                @Suppress("DEPRECATION")
                fun isForeground() = activities.getRunningServices(Int.MAX_VALUE).any {
                    it.service.className == ExternalPlaybackKeepAliveService::class.java.name && it.foreground
                }
                while (SystemClock.elapsedRealtime() < deadline && !isForeground()) SystemClock.sleep(100)
                assertTrue("External playback service entered foreground", isForeground())
                val notification = buildExternalPlaybackNotification(context)
                assertEquals(R.drawable.ic_notification_playback, notification.smallIcon.resId)
                val icon = requireNotNull(notification.smallIcon.loadDrawable(context))
                val bitmap = Bitmap.createBitmap(48, 48, Bitmap.Config.ARGB_8888)
                icon.setBounds(0, 0, bitmap.width, bitmap.height)
                icon.draw(Canvas(bitmap))
                val pixels = IntArray(48 * 48)
                bitmap.getPixels(pixels, 0, 48, 0, 0, 48, 48)
                assertTrue(pixels.any { Color.alpha(it) == 0 })
                assertTrue(pixels.any { Color.alpha(it) == 255 })
                assertTrue(pixels.filter { Color.alpha(it) != 0 }.all {
                    Color.red(it) == Color.green(it) && Color.green(it) == Color.blue(it)
                })
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    assertNotNull(notifications.getNotificationChannel(notification.channelId))
                }
            } finally {
                ExternalPlaybackKeepAliveService.stop(context)
            }
        }
    }
}
