package com.launcherwindows

import android.app.Activity
import android.app.ActivityManager
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import android.os.Bundle
import android.os.Build
import android.os.Environment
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
import java.io.FileOutputStream
import java.io.FileInputStream
import java.io.File
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider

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
        fun hasFiles(): Boolean =
            Build.VERSION.SDK_INT < 30 || Environment.isExternalStorageManager()

        private val storageRoot = File("/storage/emulated/0").canonicalFile

        private fun safeFile(path: String): File {
            val f = File(path).canonicalFile
            val root = storageRoot.path
            require(f.path == root || f.path.startsWith(root + File.separator)) {
                "Caminho fora do armazenamento permitido"
            }

            val relative = f.path.removePrefix(root).trimStart('/')
            val first = relative.substringBefore('/')
            require(first != "Android" || relative == "Android") {
                "Acesso à pasta Android restrito"
            }

            return f
        }

        private fun copyTree(source: File, destination: File) {
            require(source.exists()) { "Origem não encontrada" }
            require(!destination.exists()) { "Destino já existe" }
            require(
                destination.canonicalPath != source.canonicalPath &&
                !destination.canonicalPath.startsWith(source.canonicalPath + File.separator)
            ) { "Destino inválido" }

            if (source.isDirectory) {
                require(destination.mkdirs()) { "Não foi possível criar a pasta" }
                source.listFiles()?.forEach {
                    copyTree(it, File(destination, it.name))
                }
            } else {
                destination.parentFile?.let {
                    require(it.exists() || it.mkdirs()) { "Pasta de destino indisponível" }
                }
                FileInputStream(source).use { input ->
                    FileOutputStream(destination).use { output ->
                        input.copyTo(output)
                    }
                }
            }
        }

        private fun deleteTree(file: File) {
            if (file.isDirectory) {
                file.listFiles()?.forEach { deleteTree(it) }
            }
            require(file.delete()) { "Não foi possível excluir ${file.name}" }
        }

        @JavascriptInterface
        fun fsRoots(): String = JSONArray().put(
            JSONObject().put("p", storageRoot.path).put("n", "Interno")
        ).toString()

        @JavascriptInterface
        fun fsLs(path: String): String {
            return try {
                if (!hasFiles()) throw SecurityException("Permissão não concedida")
                val dir = safeFile(path)
                require(dir.isDirectory && dir.canRead()) { "Pasta não disponível" }

                val items = JSONArray()
                (dir.listFiles() ?: emptyArray()).sortedWith(
                    compareBy<File> { !it.isDirectory }.thenBy { it.name.lowercase() }
                ).forEach { file ->
                    items.put(JSONObject().apply {
                        put("n", file.name)
                        put("d", file.isDirectory)
                        put("s", if (file.isFile) file.length() else 0)
                        put("m", file.lastModified())
                    })
                }

                JSONObject().put("ok", true).put("items", items).toString()
            } catch (e: Exception) {
                Log.e("LauncherWindows2", "Erro listando arquivos", e)
                JSONObject().put("ok", false)
                    .put("items", JSONArray())
                    .put("error", e.message ?: "Erro").toString()
            }
        }

        @JavascriptInterface
        fun askFiles() {
            runOnUiThread {
                try {
                    startActivity(
                        Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION)
                            .setData(Uri.parse("package:$packageName"))
                    )
                } catch (_: Exception) {
                    try {
                        startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
                    } catch (e: Exception) {
                        Log.e("LauncherWindows2", "Erro abrindo autorização", e)
                    }
                }
            }
        }

        @JavascriptInterface
        fun fsOpen(path: String) {
            try {
                if (!hasFiles()) return
                val file = safeFile(path)
                require(file.isFile && file.canRead()) { "Arquivo indisponível" }

                val uri = FileProvider.getUriForFile(
                    this@MainActivity,
                    "$packageName.fileprovider",
                    file
                )

                val ext = file.extension.lowercase()
                val mime = MimeTypeMap.getSingleton()
                    .getMimeTypeFromExtension(ext) ?: "*/*"

                val intent = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(uri, mime)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }

                runOnUiThread {
                    try {
                        startActivity(Intent.createChooser(intent, "Abrir arquivo"))
                    } catch (e: Exception) {
                        Log.e("LauncherWindows2", "Nenhum app compatível", e)
                    }
                }
            } catch (e: Exception) {
                Log.e("LauncherWindows2", "Erro abrindo arquivo", e)
            }
        }

        @JavascriptInterface
        fun fsCopy(source: String, dest: String) {
            try {
                if (!hasFiles()) return
                val src = safeFile(source)
                val dir = safeFile(dest)
                require(dir.isDirectory) { "Destino não é uma pasta" }
                copyTree(src, File(dir, src.name))
            } catch (e: Exception) {
                Log.e("LauncherWindows2", "Erro copiando arquivo", e)
            }
        }

        @JavascriptInterface
        fun fsMove(source: String, dest: String) {
            try {
                if (!hasFiles()) return
                val src = safeFile(source)
                val dir = safeFile(dest)
                require(src.exists() && dir.isDirectory) { "Origem ou destino inválido" }

                val target = safeFile(File(dir, src.name).path)
                require(!target.exists()) { "Destino já existe" }
                require(
                    target.canonicalPath != src.canonicalPath &&
                    !target.canonicalPath.startsWith(src.canonicalPath + File.separator)
                ) { "Destino inválido" }

                if (!src.renameTo(target)) {
                    copyTree(src, target)
                    deleteTree(src)
                }
            } catch (e: Exception) {
                Log.e("LauncherWindows2", "Erro movendo arquivo", e)
            }
        }

        @JavascriptInterface
        fun fsDel(path: String) {
            try {
                if (!hasFiles()) return
                val file = safeFile(path)
                require(file != storageRoot && file.exists()) { "Caminho inválido" }
                deleteTree(file)
            } catch (e: Exception) {
                Log.e("LauncherWindows2", "Erro excluindo arquivo", e)
            }
        }

        @JavascriptInterface
        fun fsMk(path: String) {
            try {
                if (!hasFiles()) return
                val dir = safeFile(path)
                require(!dir.exists()) { "Já existe" }
                require(dir.mkdirs()) { "Não foi possível criar a pasta" }
            } catch (e: Exception) {
                Log.e("LauncherWindows2", "Erro criando pasta", e)
            }
        }

        @JavascriptInterface
        fun fsRen(source: String, dest: String) {
            try {
                if (!hasFiles()) return
                val src = safeFile(source)
                val target = safeFile(dest)
                require(src.exists() && !target.exists()) { "Origem ou destino inválido" }
                require(src != storageRoot) { "Não é permitido renomear a raiz" }
                require(
                    target.canonicalPath != src.canonicalPath &&
                    !target.canonicalPath.startsWith(src.canonicalPath + File.separator)
                ) { "Destino inválido" }
                require(src.renameTo(target)) { "Não foi possível renomear" }
            } catch (e: Exception) {
                Log.e("LauncherWindows2", "Erro renomeando arquivo", e)
            }
        }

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
