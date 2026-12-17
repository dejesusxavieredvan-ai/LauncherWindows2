package com.launcherwindows

import android.app.Activity
import android.app.ActivityManager
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import android.os.Bundle
import android.os.StatFs
import android.provider.Settings
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.util.Base64
import android.util.Log
import java.io.ByteArrayOutputStream
import org.json.JSONArray
import org.json.JSONObject

class MainActivity : Activity() {
    private lateinit var web: WebView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        web = WebView(this)
        web.settings.javaScriptEnabled = true
        web.settings.domStorageEnabled = true
        web.settings.allowFileAccess = true
        web.settings.allowContentAccess = true
        web.settings.javaScriptCanOpenWindowsAutomatically = false
        web.settings.setSupportMultipleWindows(false)

        web.webChromeClient = WebChromeClient()
        web.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(
                view: WebView?,
                request: WebResourceRequest?
            ): Boolean {
                val uri = request?.url ?: return false
                if (uri.scheme == "file" || uri.scheme == "about") return false
                if (uri.scheme == "https" || uri.scheme == "http") {
                    openExternal(uri.toString())
                }
                return true
            }
        }

        web.addJavascriptInterface(Bridge(), "AndroidBridge")
        setContentView(web)
        web.loadUrl("file:///android_asset/launcher.html")
    }

    private fun openExternal(url: String) {
        try {
            val uri = Uri.parse(url)
            if (uri.scheme == "https" || uri.scheme == "http") {
                startActivity(Intent(Intent.ACTION_VIEW, uri))
            }
        } catch (e: Exception) {
            Log.e("LauncherWindows2", "Falha ao abrir link", e)
        }
    }

    inner class Bridge {
        @JavascriptInterface
        fun apps(): String {
            val result = JSONArray()
            try {
                val pm = packageManager
                val installed = pm.getInstalledApplications(0)
                for (app in installed) {
                    val launch = pm.getLaunchIntentForPackage(app.packageName)
                    if (launch != null) {
                        result.put(JSONObject().apply {
                            put("p", app.packageName)
                            put("n", pm.getApplicationLabel(app).toString())
                        })
                    }
                }
            } catch (e: Exception) {
                Log.e("LauncherWindows2", "Erro listando apps", e)
            }
            return result.toString()
        }

        @JavascriptInterface
        fun launch(packageName: String) {
            runOnUiThread {
                try {
                    val intent = packageManager.getLaunchIntentForPackage(packageName)
                    if (intent != null) startActivity(intent)
                } catch (e: Exception) {
                    Log.e("LauncherWindows2", "Erro abrindo app", e)
                }
            }
        }

        @JavascriptInterface
        fun icon(packageName: String): String {
            return try {
                val drawable = packageManager.getApplicationIcon(packageName)
                val bitmap = Bitmap.createBitmap(
                    96, 96, Bitmap.Config.ARGB_8888
                )
                val canvas = Canvas(bitmap)
                drawable.setBounds(0, 0, 96, 96)
                drawable.draw(canvas)
                val output = ByteArrayOutputStream()
                bitmap.compress(Bitmap.CompressFormat.PNG, 90, output)
                Base64.encodeToString(output.toByteArray(), Base64.NO_WRAP)
            } catch (_: Exception) {
                ""
            }
        }

        @JavascriptInterface
        fun ram(): String {
            val info = ActivityManager.MemoryInfo()
            (getSystemService(ACTIVITY_SERVICE) as ActivityManager)
                .getMemoryInfo(info)
            return JSONObject().apply {
                put("t", info.totalMem)
                put("a", info.availMem)
            }.toString()
        }

        @JavascriptInterface
        fun storage(): String {
            return try {
                val stat = StatFs(android.os.Environment.getDataDirectory().path)
                JSONObject().apply {
                    put("t", stat.totalBytes)
                    put("f", stat.availableBytes)
                }.toString()
            } catch (_: Exception) {
                JSONObject().put("t", 0).put("f", 0).toString()
            }
        }

        @JavascriptInterface
        fun cpuStat(): String {
            return try {
                java.io.File("/proc/stat").bufferedReader().use {
                    it.readLine() ?: ""
                }
            } catch (_: Exception) {
                ""
            }
        }

        @JavascriptInterface
        fun hasFiles(): Boolean = false

        @JavascriptInterface
        fun fsRoots(): String = JSONArray().put(
            JSONObject().put("p", "/storage/emulated/0")
                .put("n", "Interno")
        ).toString()

        @JavascriptInterface
        fun fsLs(path: String): String =
            JSONObject().put("ok", false)
                .put("items", JSONArray()).toString()

        @JavascriptInterface
        fun askFiles() {
            runOnUiThread {
                try {
                    startActivity(
                        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                            .setData(Uri.parse("package:$packageName"))
                    )
                } catch (_: Exception) {}
            }
        }

        @JavascriptInterface fun fsOpen(path: String) {}
        @JavascriptInterface fun fsCopy(source: String, dest: String) {}
        @JavascriptInterface fun fsMove(source: String, dest: String) {}
        @JavascriptInterface fun fsDel(path: String) {}
        @JavascriptInterface fun fsMk(path: String) {}
        @JavascriptInterface fun fsRen(source: String, dest: String) {}

        // Não executa comandos arbitrários do sistema.
        @JavascriptInterface fun sh(id: String, command: String) {}
        @JavascriptInterface fun su(id: String, command: String) {}

        @JavascriptInterface fun szState(): String = "off"
        @JavascriptInterface fun szInstalled(): Boolean = false
        @JavascriptInterface fun szAsk() {}

        @JavascriptInterface
        fun openExternal(url: String) {
            runOnUiThread { this@MainActivity.openExternal(url) }
        }

        // Navegação web externa: as páginas não recebem acesso à ponte Android.
        @JavascriptInterface fun webOpen(id: String, url: String) {
            runOnUiThread { this@MainActivity.openExternal(url) }
        }
        @JavascriptInterface fun webPos(
            id: String, x: Int, y: Int, w: Int, h: Int, visible: Boolean
        ) {}
        @JavascriptInterface fun webClose(id: String) {}
        @JavascriptInterface fun webReload(id: String) {}
        @JavascriptInterface fun webBack(id: String) {}
    }

    override fun onDestroy() {
        if (::web.isInitialized) {
            web.removeJavascriptInterface("AndroidBridge")
            web.destroy()
        }
        super.onDestroy()
    }
}
