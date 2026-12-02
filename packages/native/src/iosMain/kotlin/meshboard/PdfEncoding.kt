package meshboard

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asSkiaBitmap
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image

internal actual fun encodePdfJpeg(bitmap: ImageBitmap): ByteArray {
    val image = Image.makeFromBitmap(bitmap.asSkiaBitmap())
    try {
        val encoded = image.encodeToData(EncodedImageFormat.JPEG, 95) ?: error("Could not encode the PDF page.")
        try { return encoded.bytes } finally { encoded.close() }
    } finally { image.close() }
}
