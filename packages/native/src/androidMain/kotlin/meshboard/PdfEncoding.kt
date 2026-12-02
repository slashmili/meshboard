package meshboard

import android.graphics.Bitmap
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import java.io.ByteArrayOutputStream

internal actual fun encodePdfJpeg(bitmap: ImageBitmap): ByteArray = ByteArrayOutputStream().use { output ->
    check(bitmap.asAndroidBitmap().compress(Bitmap.CompressFormat.JPEG, 95, output)) { "Could not encode the PDF page." }
    output.toByteArray()
}
