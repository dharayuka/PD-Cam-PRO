package com.dhmar.pdcampro

import android.app.Activity
import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.widget.Toast
import android.app.AlertDialog
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

class AppUpdater(private val activity: Activity) {

    private val repository =
        "https://api.github.com/repos/dharayuka/PD-Cam-PRO/releases/latest"

    private fun compareVersions(first: String, second: String): Int {
        val a = first.split(".").map { it.toIntOrNull() ?: 0 }
        val b = second.split(".").map { it.toIntOrNull() ?: 0 }

        for (i in 0 until maxOf(a.size, b.size)) {
            val av = a.getOrElse(i) { 0 }
            val bv = b.getOrElse(i) { 0 }

            if (av != bv) return av.compareTo(bv)
        }

        return 0
    }

    fun checkForUpdate() {
        Thread {
            try {
                val connection =
                    URL(repository).openConnection() as HttpURLConnection

                connection.apply {
                    requestMethod = "GET"
                    connectTimeout = 10000
                    readTimeout = 10000
                    setRequestProperty(
                        "Accept",
                        "application/vnd.github+json"
                    )
                    setRequestProperty(
                        "User-Agent",
                        "PD-Cam-PRO-Android"
                    )
                }

                val response = connection.inputStream
                    .bufferedReader()
                    .use { it.readText() }

                connection.disconnect()

                val release = JSONObject(response)
                val tag = release.getString("tag_name")
                val latestVersion = tag.removePrefix("v")

                val assets = release.getJSONArray("assets")
                var apkUrl: String? = null

                for (i in 0 until assets.length()) {
                    val asset = assets.getJSONObject(i)
                    val name = asset.getString("name")

                    if (name.endsWith(".apk", ignoreCase = true)) {
                        apkUrl = asset.getString("browser_download_url")
                        break
                    }
                }

                if (
                    compareVersions(
                        latestVersion,
                        BuildConfig.VERSION_NAME
                    ) > 0 && apkUrl != null
                ) {
                    val downloadUrl = apkUrl

                    val notes = release.optString(
                        "body",
                        "Pembaruan PD Cam PRO tersedia."
                    )

                    activity.runOnUiThread {
                        showUpdateDialog(
                            latestVersion,
                            notes,
                            downloadUrl
                        )
                    }
                }

            } catch (_: Exception) {
                // Koneksi gagal atau belum ada GitHub Release.
            }
        }.start()
    }

    private fun showUpdateDialog(
        version: String,
        notes: String,
        downloadUrl: String
    ) {
        if (activity.isFinishing || activity.isDestroyed) return

        AlertDialog.Builder(activity)
            .setTitle("PD CAM PRO UPDATE")
            .setMessage(
                "Versi terbaru: $version\n" +
                "Versi sekarang: ${BuildConfig.VERSION_NAME}\n\n" +
                "CHANGELOG:\n${notes.take(1500)}"
            )
            .setCancelable(false)
            .setNegativeButton("NANTI", null)
            .setPositiveButton("UPDATE SEKARANG") { _, _ ->
                if (
                    Build.VERSION.SDK_INT >= 26 &&
                    !activity.packageManager.canRequestPackageInstalls()
                ) {
                    AlertDialog.Builder(activity)
                        .setTitle("IZIN INSTALASI")
                        .setMessage(
                            "Aktifkan izin instalasi aplikasi dari sumber ini. " +
                            "Setelah kembali ke PD Cam PRO, tekan UPDATE lagi."
                        )
                        .setPositiveButton("BUKA PENGATURAN") { _, _ ->
                            val intent = Intent(
                                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                Uri.parse("package:${activity.packageName}")
                            )
                            activity.startActivity(intent)
                        }
                        .setNegativeButton("BATAL", null)
                        .show()
                } else {
                    downloadUpdate(downloadUrl)
                }
            }
            .show()
    }

    private fun downloadUpdate(downloadUrl: String) {
        try {
            val request = DownloadManager.Request(
                Uri.parse(downloadUrl)
            ).apply {
                setTitle("PD Cam PRO Update")
                setDescription("Mengunduh pembaruan aplikasi...")
                setMimeType("application/vnd.android.package-archive")
                setNotificationVisibility(
                    DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED
                )
                setAllowedOverMetered(true)
                setDestinationInExternalFilesDir(
                    activity,
                    Environment.DIRECTORY_DOWNLOADS,
                    "PD-Cam-PRO-update.apk"
                )
            }

            val manager = activity.getSystemService(
                Context.DOWNLOAD_SERVICE
            ) as DownloadManager

            val downloadId = manager.enqueue(request)

            Toast.makeText(
                activity,
                "Mengunduh pembaruan...",
                Toast.LENGTH_LONG
            ).show()

            monitorDownload(manager, downloadId)

        } catch (e: Exception) {
            Toast.makeText(
                activity,
                "Gagal memulai unduhan: ${e.message}",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    private fun monitorDownload(
        manager: DownloadManager,
        downloadId: Long
    ) {
        val handler = Handler(Looper.getMainLooper())

        val monitor = object : Runnable {
            override fun run() {
                val cursor = manager.query(
                    DownloadManager.Query().setFilterById(downloadId)
                )

                cursor?.use {
                    if (!it.moveToFirst()) return

                    val status = it.getInt(
                        it.getColumnIndexOrThrow(
                            DownloadManager.COLUMN_STATUS
                        )
                    )

                    when (status) {
                        DownloadManager.STATUS_SUCCESSFUL -> {
                            val uri = manager.getUriForDownloadedFile(
                                downloadId
                            )

                            if (uri != null) {
                                installUpdate(uri)
                            } else {
                                showToast("File APK tidak ditemukan.")
                            }
                        }

                        DownloadManager.STATUS_FAILED -> {
                            val reason = it.getInt(
                                it.getColumnIndexOrThrow(
                                    DownloadManager.COLUMN_REASON
                                )
                            )
                            showToast("Unduhan gagal. Kode: $reason")
                        }

                        else -> {
                            handler.postDelayed(this, 1000)
                        }
                    }
                }
            }
        }

        handler.post(monitor)
    }

    private fun installUpdate(uri: Uri) {
        try {
            if (
                Build.VERSION.SDK_INT >= 26 &&
                !activity.packageManager.canRequestPackageInstalls()
            ) {
                showToast(
                    "Aktifkan izin instalasi aplikasi terlebih dahulu."
                )
                return
            }

            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(
                    uri,
                    "application/vnd.android.package-archive"
                )
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }

            activity.startActivity(intent)

        } catch (e: Exception) {
            showToast("Gagal membuka installer: ${e.message}")
        }
    }

    private fun showToast(message: String) {
        activity.runOnUiThread {
            Toast.makeText(
                activity,
                message,
                Toast.LENGTH_LONG
            ).show()
        }
    }
}
