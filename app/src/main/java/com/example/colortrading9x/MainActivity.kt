package com.example.colortrading9x

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity

class MainActivity : AppCompatActivity() {

    private lateinit var webView: WebView

    private val screenCaptureLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK && result.data != null) {
            val serviceIntent = Intent(this, ScreenScanService::class.java).apply {
                action = ScreenScanService.ACTION_START
                putExtra(ScreenScanService.EXTRA_RESULT_CODE, result.resultCode)
                putExtra(ScreenScanService.EXTRA_DATA, result.data)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startForegroundService(serviceIntent)
            } else {
                startService(serviceIntent)
            }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        webView = WebView(this)
        setContentView(webView)

        webView.settings.javaScriptEnabled = true
        webView.settings.domStorageEnabled = true
        webView.webViewClient = WebViewClient()

        // HTML-এর window.AndroidScanner-এর সাথে সংযোগ
        webView.addJavascriptInterface(ScannerBridge(), "AndroidScanner")

        ScreenScanService.onDigitsScanned = { digitsCsv ->
            webView.post {
                webView.evaluateJavascript("window.receiveScannedNumbers('$digitsCsv')", null)
            }
        }

        // আপনার HTML ফাইল assets ফোল্ডারে index.html হিসেবে রাখুন
        webView.loadUrl("file:///android_asset/index.html")
    }

    inner class ScannerBridge {
        @JavascriptInterface
        fun startAutoScan() {
            runOnUiThread {
                val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                screenCaptureLauncher.launch(manager.createScreenCaptureIntent())
            }
        }

        @JavascriptInterface
        fun stopAutoScan() {
            val stopIntent = Intent(this@MainActivity, ScreenScanService::class.java).apply {
                action = ScreenScanService.ACTION_STOP
            }
            startService(stopIntent)
        }
    }
}
