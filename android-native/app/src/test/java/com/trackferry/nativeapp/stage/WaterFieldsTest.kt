package com.trackferry.nativeapp.stage

import android.app.Application
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import androidx.compose.ui.graphics.Color
import coil.Coil
import coil.ImageLoader
import coil.decode.DataSource
import coil.request.ImageRequest
import coil.request.SuccessResult
import com.trackferry.nativeapp.model.ArtworkPalette
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
class WaterFieldsTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val palette = ArtworkPalette(Color.Red, Color.Blue, Color.Green)

    private fun read(cancel: Boolean): WaterField {
        val loader = object : ImageLoader by ImageLoader.Builder(app).build() {
            override suspend fun execute(request: ImageRequest): SuccessResult {
                if (cancel) throw CancellationException()
                val bitmap = Bitmap.createBitmap(128, 128, Bitmap.Config.ARGB_8888)
                val drawable = BitmapDrawable(app.resources, bitmap)
                bitmap.recycle()
                return SuccessResult(drawable, request, DataSource.MEMORY)
            }
        }
        Coil.setImageLoader(loader)
        try {
            return runBlocking { WaterFields.load(app, WaterPicture.Cover("test:$cancel", palette), "") }
        } finally {
            Coil.reset()
            loader.shutdown()
        }
    }

    @Test fun recycledCoverUsesFallback() {
        val field = read(false)
        assertArrayEquals(WaterField.of(palette).at(0f, 0f), field.at(0f, 0f), 0f)
    }

    @Test(expected = CancellationException::class)
    fun cancellationDoesNotCacheFallback() { read(true) }
}
