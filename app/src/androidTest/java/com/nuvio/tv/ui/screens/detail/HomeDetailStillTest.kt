package com.nuvio.tv.ui.screens.detail

import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import coil3.request.ImageRequest
import com.nuvio.tv.LocalArtworkTopInset
import com.nuvio.tv.ui.screens.home.HomeDetailStill
import com.nuvio.tv.ui.screens.home.HomeStillImage
import com.nuvio.tv.ui.theme.NuvioTheme
import com.nuvio.tv.ui.theme.kinnoArtworkInset
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class HomeDetailStillTest {
    @get:Rule val compose = createComposeRule()
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    private fun plate(): HomeDetailStill {
        val bitmap = Bitmap.createBitmap(250, 100, Bitmap.Config.ARGB_8888)
        for (y in 0 until bitmap.height) for (x in 0 until bitmap.width) {
            bitmap.setPixel(x, y, if ((x / 28 + y / 19) % 2 == 0) Color.RED else Color.GREEN)
        }
        return HomeDetailStill(BitmapPainter(bitmap.asImageBitmap()), bitmap)
    }

    @Test fun sharpHomeStillKeepsTheFullWindowCropThroughLoadingAndReadyWithoutOpeningCoil() {
        val picture = plate()
        val requests = AtomicInteger()
        val fallback = ImageRequest.Builder(context).data(requireNotNull(picture.bitmap)).size(128, 72)
            .listener(onStart = { requests.incrementAndGet() }).build()
        val stage = mutableIntStateOf(0)
        val displayed = mutableStateOf<Bitmap?>(null)
        val inset = 17.dp
        compose.setContent {
            NuvioTheme {
                Box(Modifier.requiredSize(192.dp, 108.dp).background(androidx.compose.ui.graphics.Color.Black).testTag("window")) {
                    Box(Modifier.fillMaxSize().padding(top = inset)) {
                        CompositionLocalProvider(LocalArtworkTopInset provides inset) {
                            when (stage.intValue) {
                                0 -> HomeStillImage(picture.painter, Modifier.fillMaxSize().kinnoArtworkInset(inset))
                                1 -> KinnoDetailLoadingSurface(picture)
                                else -> Box(Modifier.fillMaxSize().kinnoArtworkInset(inset)) {
                                    DetailBackdropImage(picture.takeIf { stage.intValue == 2 }, fallback,
                                        Modifier.fillMaxSize(), 1f) { displayed.value = it }
                                    DetailBackdropShade(rememberDetailBackdropShade())
                                }
                            }
                        }
                    }
                }
            }
        }
        fun frame() = compose.onNodeWithTag("window").captureToImage().asAndroidBitmap()
        // The leftmost edge is intentionally opaque. Use the picture-bearing area to verify the crop.
        fun landmarks(bitmap: Bitmap): List<Int> = buildList {
            for (y in 4 until bitmap.height * 2 / 3 step 7) for (x in bitmap.width / 4 until bitmap.width - 8 step 7) {
                val pixel = bitmap.getPixel(x, y)
                add((Color.red(pixel) - Color.green(pixel)).compareTo(0))
            }
        }
        // Include the top header inset and the opaque and translucent portions of the left-side shade.
        fun upperPixels(bitmap: Bitmap): List<Int> = buildList {
            for (y in 2 until bitmap.height / 2 step 3) for (x in 2 until bitmap.width - 4 step 5) {
                add(bitmap.getPixel(x, y))
            }
        }
        val home = frame()
        val homeLandmarks = landmarks(home)
        assertTrue(homeLandmarks.containsAll(listOf(-1, 1)))
        compose.runOnIdle { stage.intValue = 1 }
        val loading = frame()
        assertTrue(homeLandmarks.zip(landmarks(loading)).count { it.first != it.second } < homeLandmarks.size / 100)
        assertNotEquals("The test plate must show the shade", upperPixels(home), upperPixels(loading))
        compose.runOnIdle { stage.intValue = 2 }
        compose.waitUntil(5_000) { displayed.value === picture.bitmap }
        val ready = frame()
        assertTrue(homeLandmarks.zip(landmarks(ready)).count { it.first != it.second } < homeLandmarks.size / 100)
        assertEquals("The bridge and settled pixels must match above and below the header edge", upperPixels(loading), upperPixels(ready))
        assertEquals(0, requests.get())
        compose.runOnIdle { stage.intValue = 3 }
        compose.waitUntil(5_000) { requests.get() == 1 }
    }

    @Test fun aReadyStillStaysVisibleAcrossMetadataChangesUntilTheNextTitleOpens() {
        val opening = plate()
        val metadataStarts = AtomicInteger()
        fun request(color: Int): ImageRequest {
            val bitmap = Bitmap.createBitmap(320, 180, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }
            return ImageRequest.Builder(context).data(bitmap).size(320, 180)
                .listener(onStart = { metadataStarts.incrementAndGet() }).build()
        }
        val metadata = mutableStateOf(request(Color.YELLOW))
        val selected = mutableStateOf<HomeDetailStill?>(opening)
        val displayed = mutableStateOf<Bitmap?>(null)
        compose.setContent {
            DetailBackdropImage(selected.value, metadata.value, Modifier.fillMaxSize().testTag("hero"), 1f) {
                displayed.value = it
            }
        }
        compose.waitUntil(5_000) { displayed.value === opening.bitmap }
        val frame = compose.onNodeWithTag("hero")
        val first = frame.captureToImage().asAndroidBitmap()
        compose.runOnIdle { metadata.value = request(Color.BLUE) }
        compose.waitForIdle()
        assertTrue("Metadata enrichment keeps the original crop and pixels",
            first.sameAs(frame.captureToImage().asAndroidBitmap()))
        assertEquals(0, metadataStarts.get())
        compose.runOnIdle { selected.value = null }
        compose.waitUntil(5_000) { displayed.value != null && displayed.value !== opening.bitmap }
        val next = frame.captureToImage().asAndroidBitmap()
        assertTrue(Color.blue(next.getPixel(next.width / 2, next.height / 2)) > 245)
        assertEquals(1, metadataStarts.get())
    }
}
