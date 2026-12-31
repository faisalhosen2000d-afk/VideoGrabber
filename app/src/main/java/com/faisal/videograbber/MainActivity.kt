package com.faisal.videograbber

import android.annotation.SuppressLint
import android.app.AlertDialog
import android.app.DownloadManager
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.database.Cursor
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.webkit.*
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.net.HttpURLConnection
import java.net.URL

data class VideoItem(
    val url: String,
    val title: String,
    val type: String,
    val pageReferer: String,
    var downloadId: Long = -1L,
    var progress: Int = 0,
    var statusText: String = "Ready to download",
    var isDownloading: Boolean = false,
    var isCompleted: Boolean = false
)

class MainActivity : AppCompatActivity() {

    private val currentVersion = "1.2.0"

    private lateinit var urlInput: EditText
    private lateinit var pasteButton: Button
    private lateinit var goButton: Button
    private lateinit var updateButton: Button
    private lateinit var pageProgressBar: ProgressBar
    private lateinit var webView: WebView
    private lateinit var detectedTitle: TextView
    private lateinit var clearButton: TextView
    private lateinit var videoListView: ListView

    private val videoItems = mutableListOf<VideoItem>()
    private lateinit var adapter: VideoAdapter
    private val handler = Handler(Looper.getMainLooper())
    private var allowedHost: String? = null
    private var currentPageUrl: String = ""
    private var currentPageTitle: String = ""

    private val blockedAdKeywords = listOf(
        "asiaso.org", "shonabagh", "doubleclick", "googlesyndication",
        "popads", "popcash", "adsterra", "propellerads", "exoclick",
        "juicyads", "trafficjunky", "show-sb.com", "invoke_layer",
        "adservice", "adsystem", "banner", "popunder", "clickunder"
    )

    private val progressRunnable = object : Runnable {
        override fun run() {
            updateDownloadProgress()
            handler.postDelayed(this, 800)
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        urlInput = findViewById(R.id.urlInput)
        pasteButton = findViewById(R.id.pasteButton)
        goButton = findViewById(R.id.goButton)
        updateButton = findViewById(R.id.updateButton)
        pageProgressBar = findViewById(R.id.pageProgressBar)
        webView = findViewById(R.id.webView)
        detectedTitle = findViewById(R.id.detectedTitle)
        clearButton = findViewById(R.id.clearButton)
        videoListView = findViewById(R.id.videoListView)

        adapter = VideoAdapter()
        videoListView.adapter = adapter

        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            mediaPlaybackRequiresUserGesture = false
            setSupportMultipleWindows(false)
            javaScriptCanOpenWindowsAutomatically = false
        }

        webView.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                pageProgressBar.visibility = if (newProgress < 100) View.VISIBLE else View.GONE
                pageProgressBar.progress = newProgress
            }

            override fun onReceivedTitle(view: WebView?, title: String?) {
                super.onReceivedTitle(view, title)
                if (!title.isNullOrBlank()) {
                    currentPageTitle = title.trim()
                }
            }
        }

        webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(
                view: WebView?,
                request: WebResourceRequest?
            ): Boolean {
                val url = request?.url?.toString() ?: return false
                val host = request.url?.host?.lowercase() ?: return false

                if (isBlockedAd(url)) {
                    Toast.makeText(this@MainActivity, "Blocked ad popup", Toast.LENGTH_SHORT).show()
                    return true
                }

                if (allowedHost == null || allowedHost!!.contains("tinyurl") || allowedHost!!.contains("bit.ly")) {
                    allowedHost = host
                    return false
                }

                if (!host.endsWith(allowedHost!!)) {
                    Toast.makeText(this@MainActivity, "Blocked redirect: $host", Toast.LENGTH_SHORT).show()
                    return true
                }
                return false
            }

            override fun shouldInterceptRequest(
                view: WebView?,
                request: WebResourceRequest?
            ): WebResourceResponse? {
                val url = request?.url?.toString() ?: return super.shouldInterceptRequest(view, request)
                if (isBlockedAd(url)) {
                    return WebResourceResponse("text/plain", "UTF-8", ByteArrayInputStream(ByteArray(0)))
                }
                if (isVideoUrl(url)) {
                    runOnUiThread { addVideoUrl(url) }
                }
                return super.shouldInterceptRequest(view, request)
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                currentPageUrl = url ?: currentPageUrl
                runAutoDetectScript()
            }
        }

        pasteButton.setOnClickListener {
            val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            val clipText = clipboard.primaryClip?.getItemAt(0)?.text?.toString()?.trim()
            if (!clipText.isNullOrEmpty()) {
                urlInput.setText(clipText)
            }
        }

        goButton.setOnClickListener {
            var url = urlInput.text.toString().trim()
            if (url.isNotEmpty()) {
                if (!url.startsWith("http://") && !url.startsWith("https://")) {
                    url = "https://$url"
                }
                allowedHost = Uri.parse(url).host?.lowercase()
                currentPageUrl = url
                currentPageTitle = ""
                videoItems.clear()
                adapter.notifyDataSetChanged()
                updateTitle()
                webView.loadUrl(url)
            }
        }

        updateButton.setOnClickListener {
            checkForUpdates()
        }

        clearButton.setOnClickListener {
            videoItems.clear()
            adapter.notifyDataSetChanged()
            updateTitle()
        }

        handler.post(progressRunnable)
    }

    override fun onDestroy() {
        handler.removeCallbacks(progressRunnable)
        super.onDestroy()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (webView.canGoBack()) {
            webView.goBack()
        } else {
            super.onBackPressed()
        }
    }

    private fun checkForUpdates() {
        Toast.makeText(this, "Checking for updates (v$currentVersion)...", Toast.LENGTH_SHORT).show()
        Thread {
            try {
                val apiUrl = URL("https://api.github.com/repos/faisalhosen2000d-afk/VideoGrabber/releases/latest")
                val conn = apiUrl.openConnection() as HttpURLConnection
                conn.requestMethod = "GET"
                conn.setRequestProperty("Accept", "application/vnd.github+json")
                conn.connectTimeout = 8000
                conn.readTimeout = 8000

                val code = conn.responseCode
                if (code == 200) {
                    val body = conn.inputStream.bufferedReader().use { it.readText() }
                    val json = JSONObject(body)
                    val latestTag = json.optString("tag_name", "").removePrefix("v")
                    val htmlUrl = json.optString("html_url", "https://github.com/faisalhosen2000d-afk/VideoGrabber/releases")

                    runOnUiThread {
                        if (latestTag.isNotEmpty() && latestTag != currentVersion) {
                            AlertDialog.Builder(this)
                                .setTitle("Update Available (v$latestTag)")
                                .setMessage("Current version: v$currentVersion\nNew version: v$latestTag\n\nDownload from GitHub Releases?")
                                .setPositiveButton("Update Now") { _, _ ->
                                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(htmlUrl)))
                                }
                                .setNegativeButton("Later", null)
                                .show()
                        } else {
                            Toast.makeText(this, "You are on the latest version (v$currentVersion)", Toast.LENGTH_SHORT).show()
                        }
                    }
                } else {
                    runOnUiThread {
                        Toast.makeText(this, "No release published yet (v$currentVersion)", Toast.LENGTH_SHORT).show()
                    }
                }
                conn.disconnect()
            } catch (e: Exception) {
                runOnUiThread {
                    Toast.makeText(this, "Update check failed: ${e.message}", Toast.LENGTH_SHORT).show()
                }
            }
        }.start()
    }

    private fun runAutoDetectScript() {
        val js = """
            (function() {
                document.querySelectorAll('video').forEach(v => {
                    v.muted = true;
                    try { v.play(); } catch(e) {}
                });
            })();
        """.trimIndent()
        webView.evaluateJavascript(js, null)
    }

    private fun isBlockedAd(url: String): Boolean {
        val lower = url.lowercase()
        return blockedAdKeywords.any { lower.contains(it) }
    }

    private fun isVideoUrl(url: String): Boolean {
        val lower = url.lowercase()
        return lower.contains("videoplayback") ||
                lower.contains(".mp4") ||
                lower.contains(".m3u8") ||
                lower.contains(".webm")
    }

    private fun addVideoUrl(url: String) {
        val cleanKey = url.substringBefore("&range=").substringBefore("?range=")
        if (videoItems.none { it.url.startsWith(cleanKey) }) {
            val type = if (url.contains("m3u8")) "HLS/m3u8" else "MP4/Stream"
            val baseName = if (currentPageTitle.isNotBlank()) currentPageTitle else "Video ${videoItems.size + 1}"
            val item = VideoItem(
                url = url,
                title = baseName,
                type = type,
                pageReferer = currentPageUrl,
                statusText = "$type • Ready to download"
            )
            videoItems.add(item)
            adapter.notifyDataSetChanged()
            updateTitle()
        }
    }

    private fun updateTitle() {
        detectedTitle.text = "Detected Videos (${videoItems.size})"
    }

    private fun startDownload(item: VideoItem) {
        try {
            val ext = if (item.url.contains("m3u8")) "m3u8" else "mp4"
            val fileName = "VideoGrabber_${System.currentTimeMillis()}.$ext"
            val request = DownloadManager.Request(Uri.parse(item.url)).apply {
                setTitle(fileName)
                setDescription("Downloading via VideoGrabber...")
                setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, fileName)

                val cookies = CookieManager.getInstance().getCookie(item.url)
                if (!cookies.isNullOrEmpty()) {
                    addRequestHeader("Cookie", cookies)
                }
                if (item.pageReferer.isNotEmpty()) {
                    addRequestHeader("Referer", item.pageReferer)
                }
                addRequestHeader("User-Agent", webView.settings.userAgentString)
            }
            val dm = getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
            item.downloadId = dm.enqueue(request)
            item.isDownloading = true
            item.isCompleted = false
            item.progress = 0
            item.statusText = "Starting download..."
            adapter.notifyDataSetChanged()
        } catch (e: Exception) {
            item.statusText = "Error: ${e.message}"
            adapter.notifyDataSetChanged()
        }
    }

    private fun updateDownloadProgress() {
        val dm = getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
        var changed = false

        for (item in videoItems) {
            if (item.downloadId != -1L && !item.isCompleted) {
                val query = DownloadManager.Query().setFilterById(item.downloadId)
                val cursor: Cursor? = dm.query(query)
                if (cursor != null && cursor.moveToFirst()) {
                    val statusIdx = cursor.getColumnIndex(DownloadManager.COLUMN_STATUS)
                    val dlIdx = cursor.getColumnIndex(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR)
                    val totalIdx = cursor.getColumnIndex(DownloadManager.COLUMN_TOTAL_SIZE_BYTES)

                    val status = if (statusIdx >= 0) cursor.getInt(statusIdx) else -1
                    val downloaded = if (dlIdx >= 0) cursor.getLong(dlIdx) else 0L
                    val total = if (totalIdx >= 0) cursor.getLong(totalIdx) else -1L
                    val dlMb = String.format("%.1f", downloaded / (1024.0 * 1024.0))

                    when (status) {
                        DownloadManager.STATUS_RUNNING -> {
                            item.isDownloading = true
                            if (total > 0) {
                                item.progress = ((downloaded * 100L) / total).toInt()
                                val totalMb = String.format("%.1f", total / (1024.0 * 1024.0))
                                item.statusText = "Downloading ${item.progress}% ($dlMb / $totalMb MB)"
                            } else {
                                item.statusText = "Downloading... $dlMb MB"
                            }
                            changed = true
                        }
                        DownloadManager.STATUS_SUCCESSFUL -> {
                            item.isDownloading = false
                            item.isCompleted = true
                            item.progress = 100
                            item.statusText = "Completed ($dlMb MB) • Saved in Downloads"
                            changed = true
                        }
                        DownloadManager.STATUS_FAILED -> {
                            item.isDownloading = false
                            item.statusText = "Download failed. Tap to retry."
                            item.downloadId = -1L
                            changed = true
                        }
                    }
                    cursor.close()
                }
            }
        }
        if (changed) adapter.notifyDataSetChanged()
    }

    private fun openVideo(item: VideoItem) {
        try {
            val dm = getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
            val contentUri = dm.getUriForDownloadedFile(item.downloadId)
            if (contentUri != null) {
                val mime = dm.getMimeTypeForDownloadedFile(item.downloadId) ?: "video/mp4"
                val intent = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(contentUri, mime)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                startActivity(Intent.createChooser(intent, "Play video with"))
            } else {
                Toast.makeText(this, "File not found in Downloads", Toast.LENGTH_SHORT).show()
            }
        } catch (e: Exception) {
            Toast.makeText(this, "Cannot open video: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    inner class VideoAdapter : BaseAdapter() {
        override fun getCount(): Int = videoItems.size
        override fun getItem(position: Int): Any = videoItems[position]
        override fun getItemId(position: Int): Long = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
            val view = convertView ?: LayoutInflater.from(this@MainActivity)
                .inflate(R.layout.item_video, parent, false)

            val item = videoItems[position]
            val title = view.findViewById<TextView>(R.id.videoTitle)
            val meta = view.findViewById<TextView>(R.id.videoMeta)
            val btn = view.findViewById<Button>(R.id.actionButton)
            val progressBar = view.findViewById<ProgressBar>(R.id.downloadProgress)

            title.text = item.title
            meta.text = item.statusText

            when {
                item.isCompleted -> {
                    btn.text = "Play"
                    btn.isEnabled = true
                    btn.setBackgroundResource(R.drawable.bg_btn_blue)
                    progressBar.visibility = View.GONE
                    btn.setOnClickListener { openVideo(item) }
                }
                item.isDownloading -> {
                    btn.text = "${item.progress}%"
                    btn.isEnabled = false
                    btn.setBackgroundResource(R.drawable.bg_btn_slate)
                    progressBar.visibility = View.VISIBLE
                    progressBar.progress = item.progress
                }
                else -> {
                    btn.text = "Download"
                    btn.isEnabled = true
                    btn.setBackgroundResource(R.drawable.bg_btn_green)
                    progressBar.visibility = View.GONE
                    btn.setOnClickListener { startDownload(item) }
                }
            }
            return view
        }
    }
}
