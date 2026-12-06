package com.salajuegos.controltv

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

data class InfoReleaseGithub(
    val versionTag: String,
    val runNumber: Int,
    val urlApk: String
)

object ActualizadorOta {
    // Cambia TU_USUARIO por tu usuario real de GitHub
    private const val REPO_CONTROL = "TU_USUARIO/Controlador_tiempo"
    private const val REPO_OVERLAY = "TU_USUARIO/EjocOverlay"

    suspend fun consultarUltimaRelease(esOverlayTv: Boolean): InfoReleaseGithub? = withContext(Dispatchers.IO) {
        val repo = if (esOverlayTv) REPO_OVERLAY else REPO_CONTROL
        var conn: HttpURLConnection? = null
        try {
            val url = URL("https://api.github.com/repos/$repo/releases/latest")
            conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 4000
                readTimeout = 4000
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("User-Agent", "EjocGames-OTA")
            }
            if (conn.responseCode != 200) return@withContext null

            val json = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
            val tag = json.optString("tag_name", "")
            val runNum = tag.substringAfterLast(".").toIntOrNull() ?: 0
            val assets = json.optJSONArray("assets") ?: return@withContext null

            var downloadUrl = ""
            for (i in 0 until assets.length()) {
                val asset = assets.getJSONObject(i)
                val nombre = asset.optString("name", "")
                if (nombre.endsWith(".apk")) {
                    downloadUrl = asset.optString("browser_download_url", "")
                    break
                }
            }
            if (downloadUrl.isBlank()) return@withContext null
            InfoReleaseGithub(tag, runNum, downloadUrl)
        } catch (_: Exception) {
            null
        } finally {
            try { conn?.disconnect() } catch (_: Exception) {}
        }
    }

    suspend fun descargarApk(context: Context, urlApk: String, nombreArchivo: String): File? = withContext(Dispatchers.IO) {
        var conn: HttpURLConnection? = null
        try {
            val dir = File(context.cacheDir, "updates").apply { mkdirs() }
            val destino = File(dir, nombreArchivo)
            if (destino.exists()) destino.delete()

            conn = (URL(urlApk).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = true
                connectTimeout = 8000
                readTimeout = 15000
                setRequestProperty("User-Agent", "EjocGames-OTA")
            }
            if (conn.responseCode != 200) return@withContext null

            conn.inputStream.use { input ->
                FileOutputStream(destino).use { output ->
                    input.copyTo(output)
                }
            }
            if (destino.length() > 100_000L) destino else null
        } catch (_: Exception) {
            null
        } finally {
            try { conn?.disconnect() } catch (_: Exception) {}
        }
    }

    fun instalarApkEnEsteCelular(context: Context, archivoApk: File) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !context.packageManager.canRequestPackageInstalls()) {
            val intentPermiso = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}")
            ).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
            context.startActivity(intentPermiso)
            return
        }

        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", archivoApk)
        val intentInstalar = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intentInstalar)
    }
}
