package id.ryuuan.metube

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL

object AppUpdater {

    const val UPDATE_JSON_URL =
        "https://raw.githubusercontent.com/myselfisme927-maker/MeTube-New/main/update.json"

    private const val FALLBACK_DOWNLOAD_URL =
        "https://github.com/myselfisme927-maker/MeTube-New/releases/latest"

    fun getCurrentVersionCode(context: Context): Int {
        return try {
            val pInfo = context.packageManager.getPackageInfo(context.packageName, 0)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                pInfo.longVersionCode.toInt()
            } else {
                @Suppress("DEPRECATION")
                pInfo.versionCode
            }
        } catch (_: Exception) {
            240
        }
    }

    fun getCurrentVersionName(context: Context): String {
        return try {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "2.4.0"
        } catch (_: Exception) {
            "2.4.0"
        }
    }

    private fun isActivityAlive(context: Context): Boolean {
        if (context is Activity) {
            return !context.isFinishing && !context.isDestroyed
        }
        return true
    }

    fun checkForUpdate(context: Context, silentIfUpToDate: Boolean) {
        val mainHandler = Handler(Looper.getMainLooper())
        if (!silentIfUpToDate && isActivityAlive(context)) {
            Toast.makeText(context, "Memeriksa pembaruan MeTube...", Toast.LENGTH_SHORT).show()
        }

        Thread {
            var conn: HttpURLConnection? = null
            try {
                val url = URL("$UPDATE_JSON_URL?t=${System.currentTimeMillis()}")
                conn = (url.openConnection() as HttpURLConnection).apply {
                    connectTimeout = 8000
                    readTimeout = 8000
                    requestMethod = "GET"
                    useCaches = false
                }

                // Simpan statusCode DI BACKGROUND THREAD agar tidak NetworkOnMainThreadException!
                val statusCode = conn.responseCode
                if (statusCode != HttpURLConnection.HTTP_OK) {
                    if (!silentIfUpToDate) {
                        mainHandler.post {
                            if (isActivityAlive(context)) {
                                Toast.makeText(
                                    context,
                                    "Belum ada info update (HTTP $statusCode)",
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                        }
                    }
                    return@Thread
                }

                val body = BufferedReader(InputStreamReader(conn.inputStream)).use { it.readText() }
                val json = JSONObject(body)

                val remoteCode = json.optInt("versionCode", 0)
                val remoteName = json.optString("versionName", "Terbaru")
                val changelog = json.optString(
                    "changelog",
                    "• Perbaikan bug dan peningkatan performa."
                )
                val downloadUrl = json.optString("downloadUrl", FALLBACK_DOWNLOAD_URL)
                    .ifBlank { FALLBACK_DOWNLOAD_URL }
                val forceUpdate = json.optBoolean("forceUpdate", false)

                val localCode = getCurrentVersionCode(context)
                val localName = getCurrentVersionName(context)

                mainHandler.post {
                    if (!isActivityAlive(context)) return@post
                    if (remoteCode > localCode) {
                        showUpdateDialog(
                            context = context,
                            localName = localName,
                            remoteName = remoteName,
                            changelog = changelog,
                            downloadUrl = downloadUrl,
                            forceUpdate = forceUpdate
                        )
                    } else if (!silentIfUpToDate) {
                        AlertDialog.Builder(context)
                            .setTitle("Sudah Versi Terbaru")
                            .setMessage("Kamu sudah memakai MeTube By Ryuuan versi $localName.")
                            .setPositiveButton("Oke", null)
                            .show()
                    }
                }
            } catch (_: Exception) {
                if (!silentIfUpToDate) {
                    mainHandler.post {
                        if (isActivityAlive(context)) {
                            Toast.makeText(
                                context,
                                "Gagal memeriksa update. Pastikan koneksi internet aktif.",
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    }
                }
            } finally {
                conn?.disconnect()
            }
        }.start()
    }

    private fun showUpdateDialog(
        context: Context,
        localName: String,
        remoteName: String,
        changelog: String,
        downloadUrl: String,
        forceUpdate: Boolean
    ) {
        if (!isActivityAlive(context)) return
        val message = """
            Versi baru tersedia!

            Versi terpasang: $localName
            Versi terbaru: $remoteName

            Yang baru di update ini:
            $changelog

            Disarankan untuk update agar fitur terbaru dan perbaikan berjalan optimal.
        """.trimIndent()

        val builder = AlertDialog.Builder(context)
            .setTitle("Update MeTube Tersedia")
            .setMessage(message)
            .setCancelable(!forceUpdate)
            .setPositiveButton("Update Sekarang") { _, _ ->
                try {
                    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(downloadUrl))
                    context.startActivity(intent)
                } catch (_: Exception) {
                    Toast.makeText(
                        context,
                        "Tidak bisa membuka link update: $downloadUrl",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }

        if (!forceUpdate) {
            builder.setNegativeButton("Nanti Saja", null)
        }
        builder.show()
    }
}
