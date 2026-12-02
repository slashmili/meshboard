package dev.meshboard.android

import android.os.Bundle
import android.content.Intent
import android.app.Application
import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.BackHandler
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.ui.Modifier
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewmodel.compose.viewModel
import meshboard.KeyValueAppearanceStore
import meshboard.MobileBoardApp
import meshboard.TabletUiState
import androidx.compose.ui.graphics.asImageBitmap
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter

class BoardViewModel(application: Application) : AndroidViewModel(application) {
    val controller = AndroidController(application)
    val tabletUi = TabletUiState()
    override fun onCleared() { controller.close() }
}

class MainActivity : ComponentActivity() {
    private var appActive by mutableStateOf(false)
    override fun onResume() { super.onResume(); appActive = true }
    override fun onPause() { appActive = false; super.onPause() }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        io.github.vinceglb.filekit.core.FileKit.init(this)
        enableEdgeToEdge()
        // Appearance is separate from explicitly opted-in local board recovery.
        val preferences = getSharedPreferences("meshboard.preferences", MODE_PRIVATE)
        val appearance = KeyValueAppearanceStore(read = { preferences.getString(it, null) }, write = { key, value -> preferences.edit().putString(key, value).apply() })
        setContent {
            val board: BoardViewModel = viewModel()
            Box(Modifier.fillMaxSize().safeDrawingPadding()) {
                MobileBoardApp(board.controller, appActive = appActive,

                    uiState = board.tabletUi,
                    appearanceStore = appearance,
                    scanner = { events -> AndroidQrScanner(events) },
                    backHandler = { enabled, onBack -> BackHandler(enabled, onBack) },
                    shareInvite = { invite ->
                        val send = Intent(Intent.ACTION_SEND).apply { type = "text/plain"; putExtra(Intent.EXTRA_TEXT, invite) }
                        startActivity(Intent.createChooser(send, "Share board"))
                    },
                    defaultOrigin = if (BuildConfig.DEBUG) "http://127.0.0.1:5173" else "https://", qrImage = { invite ->
                    val matrix = QRCodeWriter().encode(invite, BarcodeFormat.QR_CODE, 512, 512)
                    val pixels = IntArray(512 * 512) { i -> if (matrix[i % 512, i / 512]) android.graphics.Color.BLACK else android.graphics.Color.WHITE }
                    Bitmap.createBitmap(pixels, 512, 512, Bitmap.Config.ARGB_8888).asImageBitmap()
                })
            }
        }
    }
}
