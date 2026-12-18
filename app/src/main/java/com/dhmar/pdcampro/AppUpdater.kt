package com.dhmar.pdcampro

import android.app.Activity
import android.app.AlertDialog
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
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicBoolean

class AppUpdater(private val activity: Activity) {

    private companion object {
        const val RELEASE_API =
            "https://api.github.com/repos/dharayuka/PD-Cam-PRO/releases/latest"
        const val APK_FILE_NAME = "app-release.apk"
        const val DOWNLOAD_FILE_NAME = "PD-Cam-PRO-update.apk"
    }

    private val isChecking = AtomicBoolean(false)

    private fun compareVersions(first: String, second: String): Int {
        val a = first.removePrefix("v").split(".").map { it.toIntOrNull() ?: 0 }
        val b = second.removePrefix("v").split(".").map { it.toIntOrNull() ?: 0 }

        for (i in 0 until maxOf(a.size, b.size)) {
            val av = a.getOrElse(i) { 0 }
            val bv = b.getOrElse(i) { 0 }
            if (av != bv) return av.compareTo(bv)
        }
        return 0
    }

    fun checkForUpdate() {
        if (!isChecking.compareAndSet(false, true)) {
            showToast("Pemeriksaan pembaruan sedang berlangsung.")
            return
        }

        showToast("Memeriksa pembaruan PD Cam PRO...")

        Thread {
            var connection: HttpURLConnection? = null

            try {
                connection = (URL(RELEASE_API).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 15000
                    readTimeout = 15000
                    useCaches = false
                    setRequestProperty("Accept", "application/vnd.github+json")
                    setRequestProperty("User-Agent", "PD-Cam-PRO-Android")
                    setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
                }

                val responseCode = connection.responseCode
                val responseStream = if (responseCode in 200..299) {
                    connection.inputStream
                } else {
                    connection.errorStream
                }

                val response = responseStream?.bufferedReader()?.use { it.readText() }.orEmpty()

                if (responseCode !in 200..299) {
                    val detail = try {
                        JSONObject(response).optString("message", response)
                    } catch (_: Exception) {
                        response
                    }
                    throw IllegalStateException(
                        "GitHub HTTP $responseCode: ${detail.take(180)}"
                    )
                }

                if (response.isBlank()) {
                    throw IllegalStateException("Respons GitHub kosong.")
                }

                val release = JSONObject(response)
                val tag = release.optString("tag_name").trim()
                if (tag.isBlank()) {
                    throw IllegalStateException("Tag versi tidak ditemukan pada GitHub Release.")
                }

                val latestVersion = tag.removePrefix("v")
                val currentVersion = BuildConfig.VERSION_NAME

                val assets = release.optJSONArray("assets")
                    ?: throw IllegalStateException("Daftar file release tidak ditemukan.")

                var apkUrl: String? = null
                for (i in 0 until assets.length()) {
                    val asset = assets.optJSONObject(i) ?: continue
                    val assetName = asset.optString("name")
                    if (assetName.equals(APK_FILE_NAME, ignoreCase = true)) {
                        apkUrl = asset.optString("browser_download_url").takeIf { it.isNotBlank() }
                        break
                    }
                }

                if (apkUrl == null) {
                    for (i in 0 until assets.length()) {
                        val asset = assets.optJSONObject(i) ?: continue
                        val assetName = asset.optString("name")
                        if (assetName.endsWith(".apk", ignoreCase = true)) {
                            apkUrl = asset.optString("browser_download_url")
                                .takeIf { it.isNotBlank() }
                            if (apkUrl != null) break
                        }
                    }
                }

                if (compareVersions(latestVersion, currentVersion) > 0) {
                    val downloadUrl = apkUrl
                        ?: throw IllegalStateException("APK tidak ditemukan pada release $tag.")

                    val notes = release.optString(
                        "body",
                        "Pembaruan PD Cam PRO tersedia."
                    ).ifBlank { "Pembaruan PD Cam PRO tersedia." }

                    activity.runOnUiThread {
                        if (!activity.isFinishing && !activity.isDestroyed) {
                            showUpdateDialog(latestVersion, currentVersion, notes, downloadUrl)
                        }
                    }
                } else {
                    showToast(
                        "PD Cam PRO sudah versi terbaru.\nVersi terpasang: $currentVersion"
                    )
                }
            } catch (e: Exception) {
                val message = e.message?.takeIf { it.isNotBlank() }
                    ?: e.javaClass.simpleName
                showToast("Gagal memeriksa update: $message")
            } finally {
                connection?.disconnect()
                isChecking.set(false)
            }
        }.start()
    }

    private fun showUpdateDialog(
        version: String,
        currentVersion: String,
        notes: String,
        downloadUrl: String
    ) {
        if (activity.isFinishing || activity.isDestroyed) return

        AlertDialog.Builder(activity)
            .setTitle("PD CAM PRO UPDATE")
            .setMessage(
                "Versi terbaru: $version\n" +
                    "Versi sekarang: $currentVersion\n\n" +
                    "CHANGELOG:\n${notes.take(1500)}"
            )
            .setCancelable(false)
            .setNegativeButton("NANTI", null)
            .setPositiveButton("UPDATE SEKARANG") { _, _ ->
                if (
                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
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
            val request = DownloadManager.Request(Uri.parse(downloadUrl)).apply {
                setTitle("PD Cam PRO Update")
                setDescription("Mengunduh pembaruan aplikasi...")
                setMimeType("application/vnd.android.package-archive")
                setNotificationVisibility(
                    DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED
                )
                setAllowedOverMetered(true)
                setAllowedOverRoaming(false)
                setDestinationInExternalFilesDir(
                    activity,
                    Environment.DIRECTORY_DOWNLOADS,
                    DOWNLOAD_FILE_NAME
                )
            }

            val manager = activity.getSystemService(
                Context.DOWNLOAD_SERVICE
            ) as DownloadManager

            val downloadId = manager.enqueue(request)
            showToast("Mengunduh pembaruan...")
            monitorDownload(manager, downloadId)
        } catch (e: Exception) {
            showToast("Gagal memulai unduhan: ${e.message ?: "kesalahan tidak diketahui"}")
        }
    }

    private fun monitorDownload(manager: DownloadManager, downloadId: Long) {
        val handler = Handler(Looper.getMainLooper())

        val monitor = object : Runnable {
            override fun run() {
                if (activity.isFinishing || activity.isDestroyed) return

                try {
                    val cursor = manager.query(
                        DownloadManager.Query().setFilterById(downloadId)
                    )

                    if (cursor == null) {
                        showToast("Status unduhan tidak dapat dibaca.")
                        return
                    }

                    cursor.use {
                        if (!it.moveToFirst()) {
                            showToast("Data unduhan tidak ditemukan.")
                            return
                        }

                        val status = it.getInt(
                            it.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS)
                        )

                        when (status) {
                            DownloadManager.STATUS_SUCCESSFUL -> {
                                val uri = manager.getUriForDownloadedFile(downloadId)
                                if (uri != null) {
                                    installUpdate(uri)
                                } else {
                                    showToast("File APK tidak ditemukan.")
                                }
                            }

                            DownloadManager.STATUS_FAILED -> {
                                val reason = it.getInt(
                                    it.getColumnIndexOrThrow(DownloadManager.COLUMN_REASON)
                                )
                                showToast("Unduhan gagal. Kode: $reason")
                            }

                            else -> handler.postDelayed(this, 1000)
                        }
                    }
                } catch (e: Exception) {
                    showToast("Gagal memeriksa unduhan: ${e.message}")
                }
            }
        }

        handler.post(monitor)
    }

    private fun installUpdate(uri: Uri) {
        try {
            if (
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
                !activity.packageManager.canRequestPackageInstalls()
            ) {
                showToast("Aktifkan izin instalasi aplikasi terlebih dahulu.")
                return
            }

            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }

            activity.startActivity(intent)
        } catch (e: Exception) {
            showToast("Gagal membuka installer: ${e.message ?: "kesalahan tidak diketahui"}")
        }
    }

    private fun showToast(message: String) {
        activity.runOnUiThread {
            if (!activity.isFinishing && !activity.isDestroyed) {
                Toast.makeText(activity, message, Toast.LENGTH_LONG).show()
            }
        }
    }
}
