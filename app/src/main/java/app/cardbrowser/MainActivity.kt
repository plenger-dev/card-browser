package app.cardbrowser

import android.Manifest
import android.annotation.SuppressLint
import android.app.AlertDialog
import android.app.Dialog
import android.content.ClipData
import android.content.ContentValues
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.Shader
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.text.InputType
import android.view.Gravity
import android.view.MotionEvent
import android.view.WindowManager
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.webkit.CookieManager
import android.webkit.DownloadListener
import android.webkit.GeolocationPermissions
import android.webkit.JavascriptInterface
import android.webkit.MimeTypeMap
import android.webkit.PermissionRequest
import android.webkit.URLUtil
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import androidx.webkit.ProfileStore
import androidx.webkit.ScriptHandler
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.ByteArrayInputStream
import java.io.FileOutputStream
import java.net.URI
import java.net.HttpURLConnection
import java.net.URL
import android.util.Base64
import java.net.URLEncoder
import java.util.UUID
import kotlin.math.abs

data class TabState(
    val id: String = UUID.randomUUID().toString(),
    var url: String = "",
    var title: String = "Tab baru",
    var desktopMode: Boolean = false,
    var iconPath: String = "",
    // Sesi per tab: nama profil WebView stabil milik tab ini.
    // Tab manual baru mulai profil kosong; popup mewarisi profil
    // tab pembukanya supaya sesi proxy/login popup tidak putus.
    var profileName: String = "tab_$id",
    // Petunjuk URL pembuka popup, tidak disimpan. Dipakai memilih
    // user-agent bersih sebelum URL popup pertama diketahui.
    var openerUrlHint: String = ""
)

data class CardState(
    val id: String = UUID.randomUUID().toString(),
    var name: String,
    val tabs: MutableList<TabState> = mutableListOf(TabState()),
    var activeTabId: String = "",
    var used: Boolean = false,
    var avatarPath: String = "",
    var avatarSource: String = "",
    var avatarManual: Boolean = false,
    var bgPath: String = "",
    var bgOverlay: Boolean = false
) {
    init {
        if (activeTabId.isBlank() && tabs.isNotEmpty()) activeTabId = tabs.first().id
    }
    fun activeTab(): TabState = tabs.firstOrNull { it.id == activeTabId } ?: tabs.first()
}

data class ApprovalCard(
    val index: Int,
    val title: String,
    val checkout: Boolean,
    val hasAllowOnce: Boolean,
    val hasScopedAlways: Boolean,
    val hasDeny: Boolean,
    val needsReview: Boolean = false,
    val cardId: String = "",
    val cardName: String = "",
    val tabId: String = ""
)

class MainActivity : AppCompatActivity() {

    // Tema hitam aman: aksen hanya putih/abu-abu. Warna status perisai
    // approval dan logo situs (mis. M biru Muse) tetap warna aslinya.
    private val bg = Color.parseColor("#000000")
    private val surface = Color.parseColor("#0A0A0A")
    private val surfaceRaised = Color.parseColor("#141414")
    private val chip = Color.parseColor("#262626")
    private val border = Color.parseColor("#262626")
    private val accent = Color.WHITE
    private val accentDark = Color.BLACK
    private val warning = Color.parseColor("#D6D6D6")
    private val textMain = Color.WHITE
    private val textMuted = Color.parseColor("#A3A3A3")

    private lateinit var root: FrameLayout
    private val cards = mutableListOf<CardState>()
    private val webViews = mutableMapOf<String, WebView>()
    private var currentCardId: String? = null
    private var currentTabId: String? = null
    // Batas tombol kembali per tab: indeks riwayat WebView saat tab
    // dibuka dari dashboard / pindah tab. Back tidak boleh menelusuri
    // riwayat sebelum batas ini (halaman akun/sesi lama), sesudah
    // halaman awal tab langsung kembali ke daftar card.
    private val backFloorByTab = mutableMapOf<String, Int>()
    // Tumpukan URL sesi tab ini, untuk navigasi SPA yang mengganti URL
    // tanpa menambah indeks riwayat WebView (replaceState).
    private val navStackByTab = mutableMapOf<String, MutableList<String>>()
    private var backLoadTabId: String? = null
    private var backLoadUrl: String? = null
    // Tab yang baru kembali manual ke halaman awal sesi: back
    // berikutnya langsung dashboard, bukan entri hasil muat ulang.
    private var manualBackAtStartTabId: String? = null
    // URL obrolan utama Muse per tab, untuk back hierarkis: dari
    // halaman Muse mana pun sekali back langsung ke obrolan utama
    // tab/card itu, back berikutnya dashboard. Tidak dicampur antar
    // card/akun karena kuncinya id tab.
    private val museMainUrlByTab = mutableMapOf<String, String>()
    private var browserFrame: FrameLayout? = null
    private var webContainer: FrameLayout? = null
    private var tabStrip: LinearLayout? = null
    private var progressBar: ProgressBar? = null
    private var cookiePanel: View? = null
    private var shieldButton: View? = null
    private var shieldBadge: TextView? = null
    private var approvalPanel: View? = null
    private var pendingApprovals: List<ApprovalCard> = emptyList()
    private val approvalsByTab = mutableMapOf<String, List<ApprovalCard>>()
    private var hiddenWebHolder: FrameLayout? = null
    private var lastApprovalClickAt = 0L
    private var lastAutoApprovalKey = ""
    private var lastAutoApprovalAt = 0L
    // Kartu yang sudah berhasil diizinkan: jangan dipindai/diklik lagi
    // walau overlay Tinjauannya masih terbuka sesudah tugas selesai
    // (loop itu bikin aplikasi berat/terasa crash, laporan king
    // 2026-12-25). Kunci stabil per tab+isi kartu, kedaluwarsa 10 menit
    // supaya kartu baru yang isinya sama persis tetap ditangani.
    private val doneApprovals = mutableMapOf<String, Long>()
    private val reviewAttemptAt = mutableMapOf<String, Long>()
    private val autoClickAttempts = mutableMapOf<String, Int>()
    private fun approvalCardKey(tabId: String, title: String): String {
        val norm = title.lowercase()
            .replace(Regex("[0-9]+"), "#")
            .replace(Regex("\\s+"), " ")
            .trim().take(140)
        return tabId + "|" + norm
    }
    private fun pruneDoneApprovals(now: Long) {
        doneApprovals.entries.removeAll { now - it.value > 10 * 60 * 1000L }
        reviewAttemptAt.entries.removeAll { now - it.value > 10 * 60 * 1000L }
        if (autoClickAttempts.size > 60) autoClickAttempts.clear()
    }
    private val approvalHandler = Handler(Looper.getMainLooper())
    // Polling adaptif hemat baterai/panas: cepat (1,5 dtk) hanya sesaat
    // sesudah navigasi, saat kartu terdeteksi, atau sesudah klik otomatis;
    // diam di depan 6 dtk; aplikasi di latar 20 dtk (tetap menangkap
    // kartu izin, hanya lebih lambat). Dulu 1,5 dtk terus-menerus
    // memindai semua tab Muse = HP anget.
    private var appInForeground = true
    private var approvalFastUntil = 0L
    private val approvalInjectedAt = mutableMapOf<String, Long>()
    private fun approvalPollInterval(): Long {
        val now = System.currentTimeMillis()
        return when {
            !appInForeground -> 20000L
            pendingApprovals.isNotEmpty() || now < approvalFastUntil -> 1500L
            else -> 6000L
        }
    }
    private val approvalPoll = object : Runnable {
        override fun run() {
            try {
                pollApprovalCards()
            } catch (_: Exception) {
                // Satu kegagalan sesaat tidak boleh mematikan pemindai
                // kartu izin selamanya.
            } finally {
                approvalHandler.postDelayed(this, approvalPollInterval())
            }
        }
    }
    // Keputusan king: tab tidak aktif mati sendiri sesudah 30 detik,
    // kecuali YouTube yang sedang playing. Cookie/cache/sesi profil
    // card tetap aman; daftar tab + URL terakhir tersimpan; buka lagi
    // tab memuat ulang halaman dan tetap login. Tab Muse terparkir
    // ikut mati, jadi auto-approval hanya pada tab Muse yang hidup.
    private val lastTabActiveAt = mutableMapOf<String, Long>()
    private val tabReaperHandler = Handler(Looper.getMainLooper())
    private val tabReaper = object : Runnable {
        override fun run() {
            try { reapInactiveTabs() } catch (_: Throwable) {}
            tabReaperHandler.postDelayed(this, 5000L)
        }
    }
    private fun reapInactiveTabs() {
        // Tunda bila ada panel/editor terbuka atau unduhan blob berjalan.
        if (cookiePanel != null ||
            approvalPanel != null || blobDownloads.isNotEmpty()
        ) return
        val now = System.currentTimeMillis()
        currentTabId?.let { lastTabActiveAt[it] = now }
        var ytStateChanged = false
        var killedAny = false
        for ((tabId, wv) in webViews.toList()) {
            if (tabId == currentTabId) continue
            if (tabId in playingYtTabs) continue
            if (tabId in playingSpotifyTabs) continue
            if ((busyTabsUntil[tabId] ?: 0L) > now) continue
            val last = lastTabActiveAt[tabId]
            if (last == null) { lastTabActiveAt[tabId] = now; continue }
            if (tabSleepMs < 0L) continue
            if (now - last < tabSleepMs) continue
            // Simpan URL/judul terakhir sebelum WebView dihancurkan.
            val tab = cards.flatMap { it.tabs }.firstOrNull { it.id == tabId }
            val url = try { wv.url } catch (_: Throwable) { null }
            if (tab != null && !url.isNullOrBlank() &&
                !url.startsWith("data:")
            ) tab.url = url
            val title = try { wv.title } catch (_: Throwable) { null }
            if (tab != null && !title.isNullOrBlank()) tab.title = title
            killedAny = true
            webViews.remove(tabId)
            approvalsByTab.remove(tabId)
            playingSpotifyTabs.remove(tabId)
            approvalInjectedAt.remove(tabId)
            lastAvatarCheckAt.remove(tabId)
            ytAdblockHandlers.remove(tabId)
            if (lastYtTabId == tabId) {
                lastYtTabId = null
                if (ytPausedByUser) { ytPausedByUser = false; ytStateChanged = true }
            }
            try {
                (wv.parent as? ViewGroup)?.removeView(wv)
                wv.stopLoading()
                wv.destroy()
            } catch (_: Throwable) {}
        }
        pendingApprovals = approvalsByTab.values.flatten()
            .sortedBy { if (it.tabId == currentTabId) 0 else 1 }
        updateShieldVisibility()
        if (killedAny) {
            if (ytStateChanged) updatePlaybackService()
            saveState()
        }
    }
    private var fileCallback: ValueCallback<Array<Uri>>? = null
    private var fileCallbackTabId: String? = null
    // Tab yang sedang upload/kirim media: jangan dimatikan reaper
    // sampai prosesnya selesai atau kedaluwarsa pengaman.
    private val busyTabsUntil = mutableMapOf<String, Long>()
    private val reviewAttempts = mutableMapOf<String, Int>()
    private var adBlockEnabled = true
    // Autoplay video berikutnya YouTube: bawaan mati, pratinjau feed
    // tidak disentuh. Pilihan king tersimpan.
    private var ytAutoplayNext = false
    // Pengaturan king: tab tidak aktif mati sendiri sesudah waktu
    // ini. -1 = Tidak pernah (tab Muse tetap hidup, auto-approval
    // selalu siap). Bawaan 30 detik.
    private var tabSleepMs = 30000L
    private val ytMeta = mutableMapOf<String, Pair<String, String>>()
    private val playingYtTabs = mutableSetOf<String>()
    private val playingSpotifyTabs = mutableSetOf<String>()
    private var ytServiceRunning = false
    // Pause dari notifikasi: service tetap hidup dengan tombol Play,
    // polling tidak boleh menyalakannya lagi sendiri.
    private var ytPausedByUser = false
    private var lastYtTabId: String? = null
    // Jeda sesudah Pause/Stop dari notifikasi: polling yang telat melihat
    // video masih playing tidak boleh menghidupkan service lagi.
    private var ytSuppressPollUntil = 0L
    private val playbackControlListener: (String) -> Unit = { action ->
        runOnUiThread { handlePlaybackControl(action) }
    }
    private var askedNotificationPermission = false
    private val ytHandler = Handler(Looper.getMainLooper())
    private val ytPoll = object : Runnable {
        override fun run() {
            pollYouTubePlayback()
            pollSpotifyPlayback()
            ytHandler.postDelayed(this, 2000)
        }
    }

    private fun isSpotifyUrl(url: String): Boolean =
        AdBlocker.isSpotifyHost(hostOf(url))

    private fun isStealthyUrl(url: String): Boolean =
        AdBlocker.isStealthyHost(hostOf(url))

    private fun isShifterUrl(url: String): Boolean =
        AdBlocker.isShifterHost(hostOf(url))

    private fun isWebProxyUrl(url: String): Boolean =
        isStealthyUrl(url) || isShifterUrl(url)

    /** Spotify: catat tab yang sedang playing (dikecualikan dari mati
     *  30 detik seperti YouTube) + mute otomatis saat iklan terdeteksi
     *  di player, volume dipulihkan sesudahnya. Skip tidak dipaksakan
     *  agar lagu berikutnya tidak ikut terlewat. */
    private fun pollSpotifyPlayback() {
        val tabs = webViews.entries.filter { isSpotifyUrl(it.value.url ?: "") }
        if (tabs.isEmpty()) { playingSpotifyTabs.clear(); return }
        for ((tabId, wv) in tabs) {
            wv.evaluateJavascript(
                "(function(){try{" +
                    "var ad=!!document.querySelector(" +
                    "'[data-testid=\"context-item-info-ad-title\"],a[href*=\"/ad/\"]');" +
                    "var media=[].slice.call(document.querySelectorAll('audio,video'));" +
                    "var playing=media.some(function(m){return !m.paused&&!m.ended;});" +
                    "if(!playing){var b=document.querySelector(" +
                    "'[data-testid=\"control-button-playpause\"]');" +
                    "var lbl=b?((b.getAttribute('aria-label')||'')+''):" +
                    "'';playing=/pause|jeda/i.test(lbl);}" +
                    "media.forEach(function(m){" +
                    "if(ad){if(m.__cbPrevVol===undefined)m.__cbPrevVol=m.volume;" +
                    "m.muted=true;}" +
                    "else if(m.__cbPrevVol!==undefined){m.muted=false;" +
                    "m.volume=m.__cbPrevVol;delete m.__cbPrevVol;}});" +
                    "return playing?'playing':'paused';" +
                    "}catch(e){return 'paused';}})()"
            ) { result ->
                if (result?.contains("playing") == true) {
                    playingSpotifyTabs += tabId
                    lastTabActiveAt[tabId] = System.currentTimeMillis()
                } else {
                    playingSpotifyTabs.remove(tabId)
                }
            }
        }
    }
    // Sesi unduhan blob:/data: yang sedang berjalan, dikunci token acak
    // sekali pakai yang hanya dibuat saat DownloadListener terpicu klik
    // unduh pengguna. Bridge JS menolak semua panggilan tanpa token ini.
    private val blobDownloads = mutableMapOf<String, BlobDownloadSession>()
    // URL unduhan eksplisit (atribut download) dari hook JS, agar
    // klik pratinjau video tidak ikut terunduh.
    private val explicitDownloads = mutableMapOf<String, Long>()
    private val ytAdblockHandlers = mutableMapOf<String, ScriptHandler>()
    private var pendingAvatarCardId: String? = null
    private val avatarBitmaps = mutableMapOf<String, Bitmap>()
    private val bgBitmaps = mutableMapOf<String, Bitmap>()
    private var pendingBgCardId: String? = null
    private var pendingIconCardId: String? = null
    private var pendingIconTabId: String? = null
    private val tabIconBitmaps = mutableMapOf<String, Bitmap>()
    private val lastAvatarCheckAt = mutableMapOf<String, Long>()

    // Pemilih foto/video bawaan Android (seperti galeri), bukan file manager.
    // Metode Takome: intent bawaan halaman (createIntent) menghormati
    // accept/capture yang diminta situs, hasil dikembalikan apa adanya
    // lewat parseResult/clipData dengan izin URI dari intent sistem.
    private val takomeFileChooser = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode != RESULT_OK) {
            deliverFileChooser(emptyList())
        } else {
            val data = result.data
            val clip = data?.clipData
            val uris = if (clip != null && clip.itemCount > 0) {
                List(clip.itemCount) { i -> clip.getItemAt(i).uri }
            } else {
                WebChromeClient.FileChooserParams
                    .parseResult(result.resultCode, data)?.toList()
                    ?: emptyList()
            }
            deliverFileChooser(uris)
        }
    }
    private val mediaPicker = registerForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(10)
    ) { uris -> deliverFileChooser(uris) }
    private val documentPicker = registerForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris -> deliverFileChooser(uris) }
    private var pendingCameraUri: Uri? = null
    private val cameraLauncher = registerForActivityResult(
        ActivityResultContracts.TakePicture()
    ) { success ->
        val uri = pendingCameraUri
        pendingCameraUri = null
        deliverFileChooser(if (success && uri != null) listOf(uri) else emptyList())
    }
    private val avatarDocPicker = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri -> onAvatarPicked(uri) }
    private val avatarPicker = registerForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri -> onAvatarPicked(uri) }
    private val bgDocPicker = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri -> onBgPicked(uri) }
    private val bgPicker = registerForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri -> onBgPicked(uri) }
    // Pemilih ikon tab sendiri, terpisah dari avatar/background supaya
    // hasil pilihan tidak tertukar handler-nya.
    private val iconDocPicker = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri -> onTabIconPicked(uri) }
    private val iconPicker = registerForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri -> onTabIconPicked(uri) }

    private fun onTabIconPicked(uri: Uri?) {
        val prefs = getSharedPreferences("card_browser", Context.MODE_PRIVATE)
        val cardId = pendingIconCardId ?: prefs.getString("pending_icon_card", null)
        val tabId = pendingIconTabId ?: prefs.getString("pending_icon_tab", null)
        pendingIconCardId = null
        pendingIconTabId = null
        prefs.edit().remove("pending_icon_card").remove("pending_icon_tab").apply()
        if (uri == null) return
        val card = cards.firstOrNull { it.id == cardId }
        val tab = card?.tabs?.firstOrNull { it.id == tabId }
        if (card == null || tab == null) {
            Toast.makeText(this, "Tab tujuan ikon tidak ditemukan.", Toast.LENGTH_SHORT).show()
            return
        }
        // Izin URI dokumen dipertahankan selama proses penyalinan.
        try {
            contentResolver.takePersistableUriPermission(
                uri, Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        } catch (_: Exception) {
        }
        if (saveTabIconFromUri(card, tab, uri)) {
            saveState(durable = true)
            Toast.makeText(this, "Ikon tab diganti.", Toast.LENGTH_SHORT).show()
            refreshCurrentUi()
        } else {
            Toast.makeText(
                this, "Gambar ikon gagal disimpan, coba gambar lain.",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    private fun launchTabIconPicker(card: CardState, tab: TabState) {
        pendingIconCardId = card.id
        pendingIconTabId = tab.id
        getSharedPreferences("card_browser", Context.MODE_PRIVATE).edit()
            .putString("pending_icon_card", card.id)
            .putString("pending_icon_tab", tab.id).commit()
        try {
            iconPicker.launch(
                PickVisualMediaRequest(
                    ActivityResultContracts.PickVisualMedia.ImageOnly
                )
            )
        } catch (_: Exception) {
            try {
                iconDocPicker.launch(arrayOf("image/*"))
            } catch (_: Exception) {
                Toast.makeText(
                    this, "Pemilih foto tidak tersedia di HP ini.",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
    }

    private fun onBgPicked(uri: Uri?) {
        val prefs = getSharedPreferences("card_browser", Context.MODE_PRIVATE)
        val cardId = pendingBgCardId ?: prefs.getString("pending_bg_card", null)
        pendingBgCardId = null
        prefs.edit().remove("pending_bg_card").apply()
        if (uri == null || cardId == null) return
        val card = cards.firstOrNull { it.id == cardId } ?: return
        installBgDirect(card, uri)
    }

    /** Ganti background langsung pasang (editor crop dihilangkan atas
     *  keputusan king karena FC berulang). Decode + simpan di thread
     *  latar, gambar maks 1080, kegagalan apa pun jadi toast. */
    private fun installBgDirect(card: CardState, uri: Uri) {
        Toast.makeText(this, "Memasang background ${card.name}\u2026", Toast.LENGTH_SHORT).show()
        Thread {
            var installed: Bitmap? = null
            var ok = false
            try {
                val bmp = decodePickedImage(uri, 1080)
                if (bmp != null && bmp.width > 0 && bmp.height > 0) {
                    val scaled = if (bmp.width > 1080) {
                        Bitmap.createScaledBitmap(
                            bmp, 1080,
                            (bmp.height * 1080f / bmp.width).toInt().coerceAtLeast(1), true
                        )
                    } else bmp
                    val temp = writeBitmapJpegTemp(bgFile(card), scaled, 88)
                    if (temp != null) ok = commitTempFile(temp, bgFile(card))
                    if (ok) installed = scaled
                }
            } catch (_: Throwable) {
                ok = false
            }
            runOnUiThread {
                try {
                    if (ok && installed != null) {
                        card.bgPath = bgFile(card).absolutePath
                        bgBitmaps[card.id] = installed
                        saveState(durable = true)
                        Toast.makeText(
                            this, "Background ${card.name} diganti.", Toast.LENGTH_SHORT
                        ).show()
                        refreshCurrentUi()
                    } else {
                        Toast.makeText(
                            this, "Background gagal disimpan, coba lagi.",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                } catch (_: Throwable) {
                    try {
                        Toast.makeText(
                            this, "Background gagal disimpan, coba lagi.",
                            Toast.LENGTH_SHORT
                        ).show()
                    } catch (_: Throwable) {}
                }
            }
        }.start()
    }

    private fun launchBgPicker(card: CardState) {
        pendingBgCardId = card.id
        getSharedPreferences("card_browser", Context.MODE_PRIVATE).edit()
            .putString("pending_bg_card", card.id).commit()
        try {
            bgPicker.launch(
                PickVisualMediaRequest(
                    ActivityResultContracts.PickVisualMedia.ImageOnly
                )
            )
        } catch (_: Exception) {
            try {
                bgDocPicker.launch(arrayOf("image/*"))
            } catch (_: Exception) {
                Toast.makeText(this, "Pemilih foto tidak tersedia di HP ini.", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun onAvatarPicked(uri: Uri?) {
        // pendingAvatarCardId disimpan persisten: proses bisa mati saat
        // pemilih foto terbuka, dan pilihan king tidak boleh hilang.
        val prefs = getSharedPreferences("card_browser", Context.MODE_PRIVATE)
        val cardId = pendingAvatarCardId
            ?: prefs.getString("pending_avatar_card", null)
        pendingAvatarCardId = null
        prefs.edit().remove("pending_avatar_card").apply()
        if (uri != null && cardId != null) {
            val card = cards.firstOrNull { it.id == cardId }
            if (card != null) {
                val oldManual = card.avatarManual
                val oldSource = card.avatarSource
                // Tandai manual SEBELUM menyimpan supaya deteksi otomatis
                // yang sedang berjalan tidak menimpa pilihan pemilik.
                card.avatarManual = true
                card.avatarSource = ""
                if (saveAvatarFromUri(card, uri)) {
                    saveState(durable = true)
                    Toast.makeText(this, "Avatar ${card.name} diganti.", Toast.LENGTH_SHORT).show()
                    refreshCurrentUi()
                } else {
                    card.avatarManual = oldManual
                    card.avatarSource = oldSource
                    Toast.makeText(this, "Foto avatar gagal disimpan.", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun launchAvatarPicker(card: CardState) {
        pendingAvatarCardId = card.id
        getSharedPreferences("card_browser", Context.MODE_PRIVATE).edit()
            .putString("pending_avatar_card", card.id).commit()
        try {
            avatarPicker.launch(
                PickVisualMediaRequest(
                    ActivityResultContracts.PickVisualMedia.ImageOnly
                )
            )
        } catch (_: Exception) {
            // Sebagian HP tidak punya pemilih foto bawaan; jatuh ke dokumen.
            try {
                avatarDocPicker.launch(arrayOf("image/*"))
            } catch (_: Exception) {
                Toast.makeText(this, "Pemilih foto tidak tersedia di HP ini.", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private val multiProfileSupported: Boolean
        get() = WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
    private fun dpF(v: Float): Float = v * resources.displayMetrics.density

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        migrateAutoPresetV5()
        migrateAutoPresetV6()
        adBlockEnabled = getSharedPreferences("card_browser", Context.MODE_PRIVATE)
            .getBoolean("adblock_enabled", true)
        ytAutoplayNext = getSharedPreferences("card_browser", Context.MODE_PRIVATE)
            .getBoolean("yt_autoplay_next", false)
        tabSleepMs = getSharedPreferences("card_browser", Context.MODE_PRIVATE)
            .getLong("tab_sleep_ms", 30000L)
        loadState()
        PlaybackService.controlListener = playbackControlListener
        root = FrameLayout(this).apply { setBackgroundColor(bg) }
        setContentView(root)
        showHome()
        startApprovalPolling()
        tabReaperHandler.postDelayed(tabReaper, 5000L)
        ytHandler.postDelayed(ytPoll, 2000)
    }

    // ---------- Adblocker + YouTube tetap nyala ----------
    private fun isYouTubeUrl(url: String): Boolean = AdBlocker.isYouTubeHost(hostOf(url))

    private fun tabSleepLabel(): String = when (tabSleepMs) {
        30000L -> "30 detik"
        1800000L -> "30 menit"
        3600000L -> "1 jam"
        else -> "Tidak pernah"
    }

    /** Pengaturan waktu tab tidak aktif mati sendiri, tertanam di
     *  panel Izin Muse (shield) supaya bisa diubah kapan saja dari
     *  dashboard maupun dari dalam halaman. Berlaku langsung untuk
     *  semua card, tersimpan persisten. YouTube/Spotify playing
     *  tetap dikecualikan di semua pilihan. */
    private fun addTabSleepSetting(sheet: LinearLayout) {
        val options = listOf(
            "30 dtk" to 30000L,
            "30 mnt" to 1800000L,
            "1 jam" to 3600000L,
            "Tak pernah" to -1L
        )
        // Ringkas hemat tempat di bagian atas panel: satu baris berisi
        // label kecil + empat tombol sejajar. Yang aktif berbingkai
        // terang, ketuk langsung ganti + tersimpan. YouTube/Spotify
        // yang lagi bunyi tetap dikecualikan (di tabReaper).
        val buttons = mutableListOf<android.widget.TextView>()
        fun paint() {
            for ((i, b) in buttons.withIndex()) {
                val on = options[i].second == tabSleepMs
                b.setTextColor(if (on) Color.WHITE else textMuted)
                b.background = GradientDrawable().apply {
                    cornerRadius = dpF(999f)
                    setColor(if (on) Color.parseColor("#262626") else surface)
                    setStroke(
                        dp(if (on) 2 else 1),
                        if (on) Color.WHITE else border
                    )
                }
            }
        }
        val rowLayout = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(12) }
        }
        rowLayout.addView(label("Tab tidur", 12f, textMain, bold = true).apply {
            maxLines = 1
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { marginEnd = dp(8) }
        })
        for ((idx, option) in options.withIndex()) {
            val b = label(option.first, 11f, textMain, bold = true).apply {
                gravity = Gravity.CENTER
                maxLines = 1
                setPadding(dp(2), dp(7), dp(2), dp(7))
                isClickable = true
                isFocusable = true
                contentDescription = "Tab tidur: " +
                    if (option.second < 0) "Tidak pernah" else option.first
                layoutParams = LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
                ).apply { if (idx < options.lastIndex) marginEnd = dp(4) }
                setOnClickListener {
                    tabSleepMs = option.second
                    getSharedPreferences("card_browser", Context.MODE_PRIVATE)
                        .edit().putLong("tab_sleep_ms", tabSleepMs).apply()
                    val now = System.currentTimeMillis()
                    for (tabId in webViews.keys) lastTabActiveAt[tabId] = now
                    paint()
                    Toast.makeText(
                        this@MainActivity,
                        "Tab tidur: ${tabSleepLabel()}.",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
            buttons += b
            rowLayout.addView(b)
        }
        sheet.addView(rowLayout)
        paint()
    }

    private fun toggleAdBlock() {
        adBlockEnabled = !adBlockEnabled
        getSharedPreferences("card_browser", Context.MODE_PRIVATE)
            .edit().putBoolean("adblock_enabled", adBlockEnabled).apply()
        Toast.makeText(
            this,
            if (adBlockEnabled) "Adblocker nyala." else "Adblocker mati.",
            Toast.LENGTH_SHORT
        ).show()
        // Skrip adblock YouTube dipasang/dicabut mengikuti toggle.
        for ((tabId, wv) in webViews) {
            if (adBlockEnabled) registerYtAdblock(tabId, wv)
            else ytAdblockHandlers.remove(tabId)?.remove()
        }
        webViews[currentTabId]?.reload()
    }

    private fun toggleYtAutoplay() {
        ytAutoplayNext = !ytAutoplayNext
        getSharedPreferences("card_browser", Context.MODE_PRIVATE)
            .edit().putBoolean("yt_autoplay_next", ytAutoplayNext).apply()
        Toast.makeText(
            this,
            if (ytAutoplayNext) "Autoplay video berikutnya nyala."
            else "Autoplay video berikutnya mati. Pratinjau feed tetap nyala.",
            Toast.LENGTH_SHORT
        ).show()
        for ((_, wv) in webViews) {
            if (isYouTubeUrl(wv.url ?: "")) {
                wv.evaluateJavascript(youtubeAutoplayJs(), null)
            }
        }
    }

    /** Matikan autoplay video berikutnya di halaman watch YouTube:
     *  klik toggle autoplay player bila masih nyala, dan tahan video
     *  tepat sebelum ended supaya player tidak lanjut ke rekomendasi.
     *  Pratinjau feed tidak disentuh (hanya halaman /watch). */
    private fun youtubeAutoplayJs(): String = """
        (function(){
          window.__cbAutoplayNext = $ytAutoplayNext;
          if (window.__cbAutoplayGuard) {
            if (window.__cbAutoplayTick) window.__cbAutoplayTick();
            return;
          }
          window.__cbAutoplayGuard = true;
          var heldSrc = '', allowFinish = false;
          function isWatch(){
            return location.pathname.indexOf('/watch') === 0 ||
              location.hostname === 'youtu.be';
          }
          function mainVideo(){
            return document.querySelector('#movie_player video') ||
              document.querySelector('ytm-player video') ||
              (isWatch() ? document.querySelector('video') : null);
          }
          function tick(){
            try {
              if (window.__cbAutoplayNext || !isWatch()) return;
              var t = document.querySelector(
                '.ytp-autonav-toggle-button[aria-checked="true"]');
              if (t) t.click();
              var btns = document.querySelectorAll(
                'button[aria-label*="Autoplay"],button[aria-label*="Putar otomatis"]');
              for (var i = 0; i < btns.length; i++) {
                var a = (btns[i].getAttribute('aria-label') || '').toLowerCase();
                if (/(on|nyala|aktif)/.test(a) && !/(off|mati)/.test(a)) btns[i].click();
              }
            } catch (e) {}
          }
          window.__cbAutoplayTick = tick;
          setInterval(tick, 1000);
          document.addEventListener('timeupdate', function(e){
            try {
              if (window.__cbAutoplayNext || !isWatch()) return;
              var v = e.target;
              if (!v || v.tagName !== 'VIDEO' || v !== mainVideo()) return;
              if (!isFinite(v.duration) || v.duration < 5) return;
              var src = v.currentSrc || location.href;
              if (src !== heldSrc) { heldSrc = src; allowFinish = false; }
              if (!allowFinish && v.duration - v.currentTime < 0.35 &&
                  v.currentTime > 1) {
                v.pause();
                window.__cbAutoplayHeld = src;
              }
            } catch (err) {}
          }, true);
          document.addEventListener('play', function(e){
            try {
              var v = e.target;
              if (v && v.tagName === 'VIDEO' &&
                  window.__cbAutoplayHeld &&
                  (v.currentSrc || location.href) === window.__cbAutoplayHeld &&
                  isFinite(v.duration) && v.duration - v.currentTime < 1) {
                // King menekan play lagi sesudah ditahan: izinkan selesai.
                allowFinish = true;
                window.__cbAutoplayHeld = '';
              }
            } catch (err) {}
          }, true);
          tick();
        })();
    """.trimIndent()

    /** Pasang adblock YouTube sejak document-start (sebelum skrip halaman
     *  jalan) khusus origin YouTube. Fallback injeksi biasa di
     *  onPageStarted/onPageFinished bila fitur ini tidak didukung. */
    private fun registerYtAdblock(tabId: String, wv: WebView) {
        if (ytAdblockHandlers.containsKey(tabId)) return
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) return
        try {
            ytAdblockHandlers[tabId] = WebViewCompat.addDocumentStartJavaScript(
                wv, AdBlocker.youtubeAdblockJs,
                setOf(
                    "https://youtube.com", "https://*.youtube.com",
                    "https://youtube-nocookie.com", "https://*.youtube-nocookie.com"
                )
            )
        } catch (_: Exception) {
        }
    }

    /** Cek berkala tab YouTube mana yang sedang memutar; jaga foreground
     *  service hanya selama ada yang playing (atau paused dari notifikasi),
     *  dan cegah dua audio YT bunyi barengan (yang belakangan playing
     *  menang, yang lain di-pause). */
    private fun pollYouTubePlayback() {
        val ytTabs = webViews.entries.filter { isYouTubeUrl(it.value.url ?: "") }
        if (ytTabs.isEmpty()) {
            if (playingYtTabs.isNotEmpty() || ytPausedByUser) {
                playingYtTabs.clear()
                ytPausedByUser = false
                updatePlaybackService()
            }
            return
        }
        for ((tabId, wv) in ytTabs) {
            wv.evaluateJavascript(
                "(function(){var v=document.querySelector('video');" +
                    "return !!(v && !v.paused && !v.ended && v.readyState>2);})()"
            ) { result ->
                val playing = result == "true"
                val wasPlaying = tabId in playingYtTabs
                if (playing && System.currentTimeMillis() < ytSuppressPollUntil) {
                    // Baru saja Pause/Stop dari notifikasi; abaikan sisa
                    // status playing sampai video benar-benar berhenti.
                    return@evaluateJavascript
                }
                if (playing && !wasPlaying) {
                    // King memutar manual (atau menekan Play): status
                    // paused-dari-notifikasi selesai.
                    ytPausedByUser = false
                    for (otherId in playingYtTabs.toList()) {
                        if (otherId != tabId) {
                            pauseYouTubeTab(otherId)
                            playingYtTabs.remove(otherId)
                        }
                    }
                    playingYtTabs += tabId
                    lastYtTabId = tabId
                    updatePlaybackService()
                } else if (!playing && wasPlaying) {
                    playingYtTabs.remove(tabId)
                    updatePlaybackService()
                }
            }
        }
    }

    private fun pauseYouTubeTab(tabId: String) {
        webViews[tabId]?.evaluateJavascript(
            "(function(){try{var p=document.getElementById('movie_player');" +
                "if(p&&p.pauseVideo)p.pauseVideo();}catch(e){}" +
                "document.querySelectorAll('video').forEach(function(v){v.pause();});})()",
            null
        )
    }

    private fun playYouTubeTab(tabId: String) {
        webViews[tabId]?.evaluateJavascript(
            "(function(){try{var p=document.getElementById('movie_player');" +
                "if(p&&p.playVideo){p.playVideo();return;}}catch(e){}" +
                "var v=document.querySelector('video');" +
                "if(v){var r=v.play();if(r&&r.catch)r.catch(function(){" +
                "var b=document.querySelector('.ytp-play-button,.ytm-play-button');" +
                "if(b)b.click();});}})()",
            null
        )
    }

    /** Aksi Pause/Play/Stop dari notifikasi + MediaSession status bar. */
    private fun handlePlaybackControl(action: String) {
        when (action) {
            PlaybackService.ACTION_PAUSE -> {
                ytSuppressPollUntil = System.currentTimeMillis() + 4000
                ytPausedByUser = true
                for (tabId in playingYtTabs.toList()) pauseYouTubeTab(tabId)
                // Tab terakhir yang bunyi diingat untuk tombol Play.
                if (lastYtTabId == null) lastYtTabId = playingYtTabs.firstOrNull()
                playingYtTabs.clear()
                updatePlaybackService()
            }
            PlaybackService.ACTION_PLAY -> {
                ytSuppressPollUntil = 0L
                ytPausedByUser = false
                val tabId = lastYtTabId?.takeIf { webViews.containsKey(it) }
                    ?: webViews.entries
                        .firstOrNull { isYouTubeUrl(it.value.url ?: "") }?.key
                if (tabId != null) {
                    lastYtTabId = tabId
                    playingYtTabs += tabId
                    playYouTubeTab(tabId)
                }
                updatePlaybackService()
            }
            PlaybackService.ACTION_STOP -> {
                ytSuppressPollUntil = System.currentTimeMillis() + 4000
                ytPausedByUser = false
                for (tabId in playingYtTabs.toList()) pauseYouTubeTab(tabId)
                lastYtTabId?.let { pauseYouTubeTab(it) }
                playingYtTabs.clear()
                updatePlaybackService()
            }
        }
    }

    private fun updatePlaybackService() {
        val intent = Intent(this, PlaybackService::class.java)
        if (playingYtTabs.isNotEmpty() || ytPausedByUser) {
            if (Build.VERSION.SDK_INT >= 33 && !askedNotificationPermission &&
                checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
                PackageManager.PERMISSION_GRANTED
            ) {
                askedNotificationPermission = true
                requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 77)
            }
            val titleTabId = playingYtTabs.firstOrNull() ?: lastYtTabId
            val title = cards.flatMap { it.tabs }
                .firstOrNull { it.id == titleTabId }?.title
            intent.putExtra(PlaybackService.EXTRA_TITLE, title)
            intent.putExtra(
                PlaybackService.EXTRA_PLAYING,
                playingYtTabs.isNotEmpty() && !ytPausedByUser
            )
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    startForegroundService(intent)
                } else {
                    startService(intent)
                }
                ytServiceRunning = true
            } catch (_: Exception) {
                // Service gagal start (mis. aplikasi sudah di-background):
                // pemutaran di dalam aplikasi tetap jalan seperti biasa.
            }
        } else if (ytServiceRunning) {
            stopService(intent)
            ytServiceRunning = false
        }
    }

    // ---------- Penyimpanan card/tab ----------
    private fun loadState() {
        val prefs = getSharedPreferences("card_browser", Context.MODE_PRIVATE)
        val raw = prefs.getString("cards", null)
        if (raw.isNullOrBlank()) {
            repeat(3) { i -> cards += CardState(name = "Card ${i + 1}", used = i == 0) }
            saveState()
            return
        }
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val cardId = o.optString("id", UUID.randomUUID().toString())
                val tabsArr = o.optJSONArray("tabs") ?: JSONArray()
                val tabs = mutableListOf<TabState>()
                for (j in 0 until tabsArr.length()) {
                    val t = tabsArr.getJSONObject(j)
                    val tabId = t.optString("id", UUID.randomUUID().toString())
                    // Migrasi sesi per card -> per tab: tab pertama
                    // mewarisi profil card lama persis (cookie/cache/
                    // storage login lama tidak hilang), tab lain yang
                    // sudah ada dapat profil sendiri dan mungkin perlu
                    // login ulang. Profil lama tidak dihapus di sini.
                    val savedProfile = t.optString("profileName", "")
                    val profileName = when {
                        savedProfile.isNotBlank() -> savedProfile
                        j == 0 -> "card_$cardId"
                        else -> "tab_$tabId"
                    }
                    tabs += TabState(
                        id = tabId,
                        url = t.optString("url", ""),
                        title = t.optString("title", "Tab baru"),
                        desktopMode = t.optBoolean("desktopMode", false),
                        iconPath = t.optString("iconPath", ""),
                        profileName = profileName
                    )
                }
                if (tabs.isEmpty()) {
                    tabs += TabState(profileName = "card_$cardId")
                }
                val cardName = o.optString("name", "Card ${i + 1}")
                // Data lama belum punya tanda terpakai: card yang sudah diganti
                // namanya dianggap terpakai. Card bawaan kosong disembunyikan
                // di layar awal, datanya tetap disimpan dan bisa dimunculkan lagi.
                val inferredUsed = !cardName.matches(Regex("Card \\d+"))
                cards += CardState(
                    id = cardId,
                    name = cardName,
                    tabs = tabs,
                    activeTabId = o.optString("activeTabId", tabs.first().id),
                    used = o.optBoolean("used", inferredUsed),
                    avatarPath = o.optString("avatarPath", ""),
                    avatarSource = o.optString("avatarSource", ""),
                    avatarManual = o.optBoolean("avatarManual", false),
                    bgPath = o.optString("bgPath", ""),
                    bgOverlay = o.optBoolean("bgOverlay", false)
                )
            }
        } catch (_: Exception) {
            cards.clear()
            repeat(3) { i -> cards += CardState(name = "Card ${i + 1}", used = i == 0) }
        }
        if (cards.isEmpty()) repeat(3) { i -> cards += CardState(name = "Card ${i + 1}", used = i == 0) }
        var recoveredAvatar = false
        for (card in cards) {
            val fallback = File(filesDir, "avatar_${card.id}.png")
            if (card.avatarPath.isBlank() && fallback.isFile) {
                card.avatarPath = fallback.absolutePath
                recoveredAvatar = true
            }
            val bgFallback = File(filesDir, "cardbg_${card.id}.jpg")
            if (card.bgPath.isBlank() && bgFallback.isFile) {
                card.bgPath = bgFallback.absolutePath
                recoveredAvatar = true
            }
        }
        if (recoveredAvatar) saveState(durable = true)
    }

    private fun saveState(durable: Boolean = false) {
        val arr = JSONArray()
        for (card in cards) {
            val tabsArr = JSONArray()
            for (tab in card.tabs) {
                tabsArr.put(
                    JSONObject()
                        .put("id", tab.id)
                        .put("url", tab.url)
                        .put("title", tab.title)
                        .put("desktopMode", tab.desktopMode)
                        .put("iconPath", tab.iconPath)
                        .put("profileName", tab.profileName)
                )
            }
            arr.put(
                JSONObject()
                    .put("id", card.id)
                    .put("name", card.name)
                    .put("used", card.used)
                    .put("activeTabId", card.activeTabId)
                    .put("avatarPath", card.avatarPath)
                    .put("avatarSource", card.avatarSource)
                    .put("avatarManual", card.avatarManual)
                    .put("bgPath", card.bgPath)
                    .put("bgOverlay", card.bgOverlay)
                    .put("tabs", tabsArr)
            )
        }
        val editor = getSharedPreferences("card_browser", Context.MODE_PRIVATE)
            .edit().putString("cards", arr.toString())
        // Avatar harus tahan app ditutup paksa: commit, bukan apply async.
        if (durable) editor.commit() else editor.apply()
    }

    // ---------- Avatar akun per card ----------
    private fun avatarFile(card: CardState): File = File(filesDir, "avatar_${card.id}.png")

    private fun avatarBitmap(card: CardState): Bitmap? {
        avatarBitmaps[card.id]?.takeIf { !it.isRecycled }?.let { return it }
        // Pulihkan path bila preferensi lama kehilangan avatarPath padahal
        // file avatar card ini masih ada di penyimpanan internal.
        val fallback = avatarFile(card)
        if (card.avatarPath.isBlank() && fallback.isFile) {
            card.avatarPath = fallback.absolutePath
            saveState(durable = true)
        }
        val candidates = listOf(card.avatarPath, fallback.absolutePath)
            .filter { it.isNotBlank() }.distinct()
        for (path in candidates) {
            val bmp = try {
                BitmapFactory.decodeFile(path)
            } catch (_: Exception) {
                null
            }
            if (bmp != null) {
                if (card.avatarPath != path) {
                    card.avatarPath = path
                    saveState(durable = true)
                }
                avatarBitmaps[card.id] = bmp
                return bmp
            }
        }
        // Jangan hapus avatarPath/manual hanya karena decode sesaat gagal;
        // UI boleh jatuh ke ikon M, tetapi data pemilik tidak dibuang.
        return null
    }

    private fun saveAvatarBitmap(card: CardState, source: Bitmap): Boolean {
        return try {
            if (source.width <= 0 || source.height <= 0) return false
            val side = minOf(source.width, source.height)
            val square = Bitmap.createBitmap(
                source, (source.width - side) / 2, (source.height - side) / 2, side, side
            )
            val scaled = Bitmap.createScaledBitmap(square, 256, 256, true)
            val target = avatarFile(card)
            val temp = File(filesDir, "avatar_${card.id}.tmp.png")
            // Tulis ke file sementara lalu ganti atomik. Cara lama menimpa
            // PNG aktif langsung; bila proses mati di tengah, file rusak
            // dan avatar hilang diam-diam saat cache bitmap kosong.
            FileOutputStream(temp).use { out ->
                if (!scaled.compress(Bitmap.CompressFormat.PNG, 100, out)) {
                    temp.delete()
                    return false
                }
                out.flush()
                out.channel.force(true)
            }
            if (BitmapFactory.decodeFile(temp.absolutePath) == null) {
                temp.delete()
                return false
            }
            if (target.exists() && !target.delete()) {
                temp.delete()
                return false
            }
            if (!temp.renameTo(target)) {
                temp.delete()
                return false
            }
            card.avatarPath = target.absolutePath
            avatarBitmaps[card.id] = scaled
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun saveAvatarFromUri(card: CardState, uri: Uri): Boolean {
        val bmp = decodePickedImage(uri, 512) ?: return false
        return saveAvatarBitmap(card, bmp)
    }

    // ---------- Background custom per card ----------
    private fun bgFile(card: CardState): File = File(filesDir, "cardbg_${card.id}.jpg")

    private fun bgBitmap(card: CardState): Bitmap? {
        bgBitmaps[card.id]?.takeIf { !it.isRecycled }?.let { return it }
        val fallback = bgFile(card)
        if (card.bgPath.isBlank() && fallback.isFile) {
            card.bgPath = fallback.absolutePath
            saveState(durable = true)
        }
        for (path in listOf(card.bgPath, fallback.absolutePath)
            .filter { it.isNotBlank() }.distinct()) {
            val bmp = try { BitmapFactory.decodeFile(path) } catch (_: Exception) { null }
            if (bmp != null) {
                bgBitmaps[card.id] = bmp
                return bmp
            }
        }
        return null
    }

    /** Tulis JPEG ke file temp + verifikasi bounds saja (hemat memori:
     *  tidak decode bitmap penuh). Null bila gagal apa pun. */
    private fun writeBitmapJpegTemp(target: File, bmp: Bitmap, quality: Int): File? {
        val temp = File(target.parentFile, target.name + ".tmp")
        return try {
            FileOutputStream(temp).use { out ->
                if (!bmp.compress(Bitmap.CompressFormat.JPEG, quality, out)) {
                    temp.delete(); return null
                }
                out.flush(); out.channel.force(true)
            }
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(temp.absolutePath, opts)
            if (opts.outWidth <= 0 || opts.outHeight <= 0) {
                temp.delete(); return null
            }
            temp
        } catch (_: Throwable) {
            try { temp.delete() } catch (_: Throwable) {}
            null
        }
    }

    /** Ganti target dengan temp; file lama dicadangkan dulu dan
     *  dipulihkan bila penggantian gagal di tengah. */
    private fun commitTempFile(temp: File, target: File): Boolean {
        val backup = File(target.parentFile, target.name + ".bak")
        return try {
            try { backup.delete() } catch (_: Throwable) {}
            val hadOld = target.exists()
            if (hadOld && !target.renameTo(backup)) {
                temp.delete(); return false
            }
            if (!temp.renameTo(target)) {
                if (hadOld) backup.renameTo(target)
                temp.delete(); return false
            }
            try { backup.delete() } catch (_: Throwable) {}
            true
        } catch (_: Throwable) {
            try { temp.delete() } catch (_: Throwable) {}
            false
        }
    }

    private fun writeBitmapJpeg(target: File, bmp: Bitmap, quality: Int): Boolean {
        val temp = writeBitmapJpegTemp(target, bmp, quality) ?: return false
        return commitTempFile(temp, target)
    }

    private fun deleteBgFiles(card: CardState) {
        if (card.bgPath.isNotBlank()) {
            try { File(card.bgPath).delete() } catch (_: Throwable) {}
        }
        try { bgFile(card).delete() } catch (_: Throwable) {}
        // Bersihkan file gambar asli sisa editor lama, bila ada.
        try { File(filesDir, "cardbgorig_${card.id}.jpg").delete() } catch (_: Throwable) {}
        card.bgPath = ""
        bgBitmaps.remove(card.id)
    }

    private fun refreshCurrentUi() {
        val card = currentCard()
        val tab = currentTab()
        if (card != null && tab != null) openBrowser(card, tab) else showHome()
    }

    private fun deliverFileChooser(uris: List<Uri>) {
        val callback = fileCallback ?: return
        fileCallback = null
        val tabId = fileCallbackTabId
        fileCallbackTabId = null
        if (uris.isNotEmpty() && tabId != null) {
            // Jaga tab tetap hidup selama halaman menyiapkan/mengirim
            // media; reaper tab tidur melewati tab sibuk ini.
            busyTabsUntil[tabId] =
                System.currentTimeMillis() + 10 * 60 * 1000L
            lastTabActiveAt[tabId] = System.currentTimeMillis()
        }
        callback.onReceiveValue(
            if (uris.isEmpty()) null else uris.toTypedArray()
        )
    }

    private fun iconButton(
        kind: String, desc: String, sizeDp: Int = 38,
        enabledLook: Boolean = true, onClick: () -> Unit
    ): View = NavIconView(this, kind, enabledLook).apply {
        contentDescription = desc
        layoutParams = LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp))
        setOnClickListener { onClick() }
    }

    // ---------- Pembantu tampilan hitam ----------
    private fun clayCard(radiusDp: Int = 20): GradientDrawable =
        GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(surfaceRaised, surface)
        ).apply {
            cornerRadius = dpF(radiusDp.toFloat())
            setStroke(dp(1), border)
        }

    private fun clayMint(radiusDp: Int = 999): GradientDrawable =
        GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(Color.WHITE, Color.parseColor("#D9D9D9"))
        ).apply { cornerRadius = dpF(radiusDp.toFloat()) }

    private fun label(
        text: String, size: Float, color: Int = textMain,
        bold: Boolean = false
    ): TextView = TextView(this).apply {
        this.text = text
        textSize = size
        setTextColor(color)
        if (bold) typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        includeFontPadding = false
    }

    private fun pillButton(text: String, onClick: () -> Unit): TextView =
        label(text, 14f, accentDark, bold = true).apply {
            gravity = Gravity.CENTER
            background = clayMint()
            elevation = dpF(2f)
            setPadding(dp(16), dp(12), dp(16), dp(12))
            isClickable = true
            isFocusable = true
            setOnClickListener { onClick() }
        }

    /** Aksen pixel kecil seperlunya, mengikuti tema ikon aplikasi. */
    private fun pixelAccent(): View = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(14) }
        for (color in listOf(Color.WHITE, Color.parseColor("#737373"), Color.parseColor("#404040"))) {
            addView(View(this@MainActivity).apply {
                setBackgroundColor(color)
                layoutParams = LinearLayout.LayoutParams(dp(8), dp(8)).apply {
                    marginEnd = dp(6)
                }
            })
        }
    }

    private fun smallTileButton(
        symbol: String, desc: String,
        widthDp: Int = 46, heightDp: Int = 46,
        onClick: () -> Unit
    ): TextView =
        label(symbol, 18f, textMain, bold = true).apply {
            gravity = Gravity.CENTER
            contentDescription = desc
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(surfaceRaised, surface)
            ).apply {
                cornerRadius = dpF(14f)
                setStroke(dp(1), border)
            }
            elevation = dpF(2f)
            layoutParams = LinearLayout.LayoutParams(dp(widthDp), dp(heightDp))
            isClickable = true
            isFocusable = true
            setOnClickListener { onClick() }
        }

    private fun tabTile(
        card: CardState, tab: TabState, active: Boolean,
        showLabel: Boolean, tileDp: Int = 44,
        labelColor: Int = textMuted, onClick: () -> Unit
    ): View {
        val wrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                dp(if (showLabel) 52 else tileDp), ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { marginEnd = dp(if (showLabel) 6 else 4) }
        }
        val isMuseTab = isMuseUrl(tab.url) ||
            tab.title.equals("Muse", true)
        val icon = SiteIconView(
            this, tab.url, tab.title, active,
            avatar = tabIconBitmap(card, tab)
                ?: if (isMuseTab) avatarBitmap(card) else null
        ).apply {
            layoutParams = LinearLayout.LayoutParams(dp(tileDp), dp(tileDp))
            elevation = dpF(2f)
            setOnClickListener { onClick() }
            setOnLongClickListener {
                showTabMenu(card, tab, isMuseTab)
                true
            }
        }
        // Tekan lama di mana pun pada tile (ikon/label) membuka menu yang
        // sama; sebelumnya hanya ikon kecilnya, gampang meleset ke card.
        wrap.setOnLongClickListener {
            showTabMenu(card, tab, isMuseTab)
            true
        }
        wrap.addView(icon)
        if (showLabel) {
            wrap.addView(label(shortTitle(tab), 10f, labelColor).apply {
                gravity = Gravity.CENTER
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                layoutParams = LinearLayout.LayoutParams(dp(52), ViewGroup.LayoutParams.WRAP_CONTENT)
                    .apply { topMargin = dp(3) }
            })
        }
        return wrap
    }

    private fun addTabTile(tileDp: Int = 44, showLabel: Boolean = true, labelColor: Int = textMuted, onClick: () -> Unit): View {
        val wrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                dp(if (showLabel) 52 else tileDp), ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { marginEnd = dp(if (showLabel) 0 else 4) }
        }
        wrap.addView(label("+", if (showLabel) 22f else 16f, accent).apply {
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                cornerRadius = dpF(if (showLabel) 14f else 8f)
                setColor(surface)
                // Garis putus-putus abu-abu untuk tile tambah tab.
                setStroke(dp(1), Color.parseColor("#737373"), dpF(4f), dpF(3f))
            }
            layoutParams = LinearLayout.LayoutParams(dp(tileDp), dp(tileDp))
            isClickable = true
            isFocusable = true
            contentDescription = "Tambah tab"
            setOnClickListener { onClick() }
        })
        if (showLabel) {
            wrap.addView(label("Tab baru", 10f, labelColor).apply {
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(dp(52), ViewGroup.LayoutParams.WRAP_CONTENT)
                    .apply { topMargin = dp(3) }
            })
        }
        return wrap
    }

    /** Tekan lama ikon tab: menu edit ikon/profil yang jelas untuk
     *  semua tab, bukan hanya Muse. */
    private fun showTabMenu(card: CardState, tab: TabState, isMuseTab: Boolean) {
        val options = mutableListOf("Ganti ikon dari galeri")
        if (tab.iconPath.isNotBlank()) options += "Hapus ikon custom"
        if (isMuseTab) {
            options += "Pilih avatar akun ${card.name} dari foto"
            if (card.avatarPath.isNotBlank()) options += "Hapus avatar ${card.name}"
        }
        options += "Tutup tab"
        AlertDialog.Builder(this)
            .setTitle("${shortTitle(tab)} · ${card.name}")
            .setItems(options.toTypedArray()) { _, which ->
                when (options[which]) {
                    "Ganti ikon dari galeri" -> launchTabIconPicker(card, tab)
                    "Hapus ikon custom" -> {
                        try { File(tab.iconPath).delete() } catch (_: Exception) {}
                        try { tabIconFile(card, tab).delete() } catch (_: Exception) {}
                        tab.iconPath = ""
                        tabIconBitmaps.remove(tab.id)
                        saveState(durable = true)
                        refreshCurrentUi()
                    }
                    "Tutup tab" -> confirmCloseTab(card, tab)
                    "Hapus avatar ${card.name}" -> {
                        try { File(card.avatarPath).delete() } catch (_: Exception) {}
                        try { avatarFile(card).delete() } catch (_: Exception) {}
                        card.avatarPath = ""
                        card.avatarSource = ""
                        card.avatarManual = false
                        avatarBitmaps.remove(card.id)
                        saveState(durable = true)
                        refreshCurrentUi()
                    }
                    else -> launchAvatarPicker(card)
                }
            }
            .show()
    }

    // ---------- Ikon custom per tab ----------
    private fun tabIconFile(card: CardState, tab: TabState): File =
        File(filesDir, "tabicon_${card.id}_${tab.id}.png")

    private fun tabIconBitmap(card: CardState, tab: TabState): Bitmap? {
        tabIconBitmaps[tab.id]?.takeIf { !it.isRecycled }?.let { return it }
        val fallback = tabIconFile(card, tab)
        if (tab.iconPath.isBlank() && fallback.isFile) {
            tab.iconPath = fallback.absolutePath
            saveState(durable = true)
        }
        for (path in listOf(tab.iconPath, fallback.absolutePath)
            .filter { it.isNotBlank() }.distinct()) {
            val bmp = try { BitmapFactory.decodeFile(path) } catch (_: Exception) { null }
            if (bmp != null) {
                tabIconBitmaps[tab.id] = bmp
                return bmp
            }
        }
        return null
    }

    private fun decodePickedImage(uri: Uri, maxSide: Int): Bitmap? {
        // Jalur 1: decode bertahap dengan downsample (foto galeri besar).
        try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, bounds)
            }
            if (bounds.outWidth > 0 && bounds.outHeight > 0) {
                var sample = 1
                while (bounds.outWidth / (sample * 2) >= maxSide &&
                    bounds.outHeight / (sample * 2) >= maxSide
                ) sample *= 2
                val options = BitmapFactory.Options().apply { inSampleSize = sample }
                val bmp = contentResolver.openInputStream(uri)?.use {
                    BitmapFactory.decodeStream(it, null, options)
                }
                if (bmp != null) return bmp
            }
        } catch (_: Throwable) {
        }
        // Jalur 2: ImageDecoder (format yang BitmapFactory gagal baca,
        // misalnya sebagian WebP/HEIC dari galeri).
        if (Build.VERSION.SDK_INT >= 28) {
            try {
                val source = android.graphics.ImageDecoder.createSource(
                    contentResolver, uri
                )
                return android.graphics.ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                    decoder.allocator =
                        android.graphics.ImageDecoder.ALLOCATOR_SOFTWARE
                    val w = info.size.width
                    val h = info.size.height
                    if (w > maxSide * 2 || h > maxSide * 2) {
                        val scale = (maxSide * 2).toFloat() / maxOf(w, h)
                        decoder.setTargetSize(
                            (w * scale).toInt().coerceAtLeast(1),
                            (h * scale).toInt().coerceAtLeast(1)
                        )
                    }
                }
            } catch (_: Throwable) {
            }
        }
        return null
    }

    private fun saveTabIconFromUri(card: CardState, tab: TabState, uri: Uri): Boolean {
        return try {
            val bmp = decodePickedImage(uri, 512) ?: return false
            if (bmp.width <= 0 || bmp.height <= 0) return false
            val side = minOf(bmp.width, bmp.height)
            val square = Bitmap.createBitmap(
                bmp, (bmp.width - side) / 2, (bmp.height - side) / 2, side, side
            )
            val scaled = Bitmap.createScaledBitmap(square, 256, 256, true)
            val target = tabIconFile(card, tab)
            val temp = File(filesDir, "tabicon_${card.id}_${tab.id}.tmp.png")
            FileOutputStream(temp).use { out ->
                if (!scaled.compress(Bitmap.CompressFormat.PNG, 100, out)) {
                    temp.delete(); return false
                }
                out.flush(); out.channel.force(true)
            }
            if (BitmapFactory.decodeFile(temp.absolutePath) == null) {
                temp.delete(); return false
            }
            if (target.exists() && !target.delete()) { temp.delete(); return false }
            if (!temp.renameTo(target)) { temp.delete(); return false }
            tab.iconPath = target.absolutePath
            tabIconBitmaps[tab.id] = scaled
            true
        } catch (_: Exception) {
            false
        }
    }

    /** Kotak kecil untuk membuka situs baru di tab baru, tanpa kolom alamat tetap. */
    private fun promptNewTab(card: CardState) {
        val input = EditText(this).apply {
            hint = "Ketik alamat atau kata pencarian…"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            imeOptions = EditorInfo.IME_ACTION_GO
            setSingleLine(true)
        }
        val quick = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(6), dp(20), dp(4))
            addView(input)
        }
        lateinit var dialog: AlertDialog
        fun open(raw: String) {
            val url = normalizeUrl(raw)
            if (url.isBlank()) return
            val tab = TabState(url = url)
            card.used = true
            card.tabs += tab
            card.activeTabId = tab.id
            saveState()
            dialog.dismiss()
            openBrowser(card, tab)
        }
        for ((name, url) in listOf(
            "Instagram" to "https://www.instagram.com/",
            "Muse" to "https://muse.ai/",
            "PR.SOCIAL" to "https://pr.social/"
        )) {
            quick.addView(label(name, 15f, accent, bold = true).apply {
                setPadding(dp(2), dp(13), dp(2), dp(13))
                isClickable = true
                isFocusable = true
                setOnClickListener { open(url) }
            })
        }
        dialog = AlertDialog.Builder(this)
            .setTitle("Tab baru")
            .setView(quick)
            .setNegativeButton("Batal", null)
            .setPositiveButton("Buka") { _, _ -> open(input.text.toString()) }
            .create()
        input.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_GO) {
                open(input.text.toString())
                true
            } else false
        }
        dialog.show()
    }

    private fun shortTitle(tab: TabState): String {
        val host = hostOf(tab.url)
        return when {
            host.contains("instagram") -> "Instagram"
            isMuseUrl(tab.url) -> "Muse"
            host.contains("pr.social") -> "PR.SOCIAL"
            tab.title.isNotBlank() && tab.title != "Tab baru" -> tab.title
            host.isNotBlank() -> host.removePrefix("www.")
            else -> "Tab baru"
        }
    }

    private fun hostOf(url: String): String = try {
        URI(url).host?.lowercase() ?: ""
    } catch (_: Exception) {
        ""
    }

    /** Tombol shield approval satu style: lingkaran gelap, shield garis
     *  putih, centang aksen ungu, badge merah jumlah kartu menunggu. */
    private fun shieldApprovalButton(sizeDp: Int): FrameLayout {
        val container = FrameLayout(this).apply {
            contentDescription = "Kartu izin Muse dan pengaturan auto-approval"
            isClickable = true
            isFocusable = false
            isFocusableInTouchMode = false
            layoutParams = LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp))
            setOnClickListener { showApprovalPanel() }
        }
        container.addView(ShieldIconView(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        })
        val badgeSize = if (sizeDp >= 34) 16 else 13
        val badge = label("1", if (sizeDp >= 34) 9f else 8f, Color.WHITE, bold = true).apply {
            visibility = View.GONE
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#FF5A4E"))
                setStroke(dp(2), bg)
            }
            layoutParams = FrameLayout.LayoutParams(dp(badgeSize), dp(badgeSize)).apply {
                gravity = Gravity.TOP or Gravity.END
            }
        }
        container.addView(badge)
        shieldButton = container
        shieldBadge = badge
        return container
    }

    // ---------- Layar awal card ----------
    private fun showHome() {
        // Lepaskan fokus/IME dari WebView sebelum dashboard menggantikannya.
        // Fokus lama yang menunjuk view terlepas membuat kolom chat tidak
        // memunculkan kursor/keyboard saat browser dibuka lagi.
        currentFocus?.clearFocus()
        root.findFocus()?.clearFocus()
        webViews.values.forEach { it.clearFocus() }
        (getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager)
            ?.hideSoftInputFromWindow(root.windowToken, 0)
        approvalPanel = null
        currentTabId?.let { lastTabActiveAt[it] = System.currentTimeMillis() }
        currentCardId = null
        currentTabId = null
        browserFrame = null
        webContainer = null
        tabStrip = null
        cookiePanel = null
        root.removeAllViews()

        val scroll = ScrollView(this).apply {
            setBackgroundColor(bg)
            isFillViewport = true
        }
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(16), dp(14), dp(20))
        }
        scroll.addView(column)

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val titles = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        titles.addView(label("Card Browser", 23f, textMain, bold = true))
        titles.addView(label("${cards.count { it.used }} card terpakai · sesi tiap tab terpisah", 12f, textMuted).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(2) }
        })
        header.addView(titles)
        header.addView(shieldApprovalButton(38).apply {
            (layoutParams as LinearLayout.LayoutParams).marginEnd = dp(8)
        })
        // Tambah card: logo grid + badge plus ungu, satu style shield.
        header.addView(AddCardIconView(this).apply {
            contentDescription = "Tambah card baru, sesi baru"
            layoutParams = LinearLayout.LayoutParams(dp(38), dp(38))
            isClickable = true
            isFocusable = true
            setOnClickListener { addCard() }
            setOnLongClickListener {
                showHiddenCards()
                true
            }
        })
        column.addView(header)

        if (!multiProfileSupported) {
            column.addView(label(
                "WebView di HP ini belum mendukung profil terpisah. " +
                    "Browser tidak dibuka supaya sesi tiap tab tidak kecampur.",
                13f, warning
            ).apply {
                background = clayCard(16)
                elevation = dpF(2f)
                setPadding(dp(12), dp(10), dp(12), dp(10))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(12) }
            })
        }

        // Hanya card terpakai yang ditampilkan. Card kosong tetap disimpan,
        // tidak dihapus, dan bisa dimunculkan lagi lewat tekan lama ikon tambah card.
        if (cards.none { it.used } && cards.isNotEmpty()) {
            cards.first().used = true
            saveState()
        }
        cards.forEachIndexed { index, card ->
            if (card.used) column.addView(cardView(card, index))
        }

        column.addView(label(
            "Tekan ikon tambah card untuk card sesi baru. Tekan lama card untuk ganti background atau menghapusnya. Tekan lama ikon Muse untuk ganti avatar akun atau tutup tab.",
            10f, textMuted
        ).apply {
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(14) }
        })

        root.addView(scroll)
        addGlobalApprovalOverlays()
        startApprovalPolling()
    }

    private fun addCard() {
        val nextNumber = (cards.mapNotNull {
            Regex("Card (\\d+)").matchEntire(it.name)?.groupValues?.get(1)?.toIntOrNull()
        }.maxOrNull() ?: cards.size) + 1
        val card = CardState(name = "Card $nextNumber", used = true)
        cards += card
        saveState()
        showHome()
        Toast.makeText(this, "Card baru dibuat, sesinya beda.", Toast.LENGTH_SHORT).show()
    }

    private fun showHiddenCards() {
        val hidden = cards.filter { !it.used }
        if (hidden.isEmpty()) {
            Toast.makeText(this, "Tidak ada card tersembunyi.", Toast.LENGTH_SHORT).show()
            return
        }
        AlertDialog.Builder(this)
            .setTitle("Munculkan card tersembunyi")
            .setItems(hidden.map { it.name }.toTypedArray()) { _, which ->
                hidden[which].used = true
                saveState()
                showHome()
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun cardView(card: CardState, index: Int): View {
        // Bungkus FrameLayout: CardBgView polos gelap secara bawaan;
        // gambar hanya tampil bila king memasang background custom.
        val wrapper = CardFrameView(this, bgBitmap(card), card.bgOverlay).apply {
            elevation = dpF(3f)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10) }
            isClickable = true
            isFocusable = true
            setOnClickListener { openBrowser(card, card.activeTab()) }
            setOnLongClickListener {
                showCardMenu(card)
                true
            }
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(11), dp(12), dp(12))
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        avatarBitmap(card)?.let { bmp ->
            header.addView(SiteIconView(this, "https://muse.ai", card.name, false, bmp).apply {
                layoutParams = LinearLayout.LayoutParams(dp(32), dp(32)).apply {
                    marginEnd = dp(8)
                }
                setOnClickListener { openBrowser(card, card.activeTab()) }
            })
        }
        header.addView(label(card.name, 16f, textMain, bold = true))
        // Pensil kecil tanpa lingkaran
        header.addView(label("✎", 13f, textMuted).apply {
            setPadding(dp(6), dp(2), dp(6), dp(2))
            contentDescription = "Edit nama ${card.name}"
            isClickable = true
            isFocusable = true
            setOnClickListener { editCardName(card) }
        })
        header.addView(View(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
        })
        box.addView(header)
        box.addView(label(
            "Sesi ${('A' + index)} · ${card.tabs.size} tab · beda login dari card lain",
            11f, Color.parseColor("#D8D0E8")
        ).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(3) }
        })

        val stripScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10) }
        }
        val strip = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for (tab in card.tabs) {
            strip.addView(tabTile(
                card, tab, tab.id == card.activeTabId, showLabel = true,
                labelColor = Color.parseColor("#E6E0F5")
            ) {
                openBrowser(card, tab)
            })
        }
        strip.addView(addTabTile(labelColor = Color.parseColor("#E6E0F5")) { promptNewTab(card) })
        stripScroll.addView(strip)
        box.addView(stripScroll)
        wrapper.addView(box)
        return wrapper
    }

    /** Menu tekan lama card: background custom + edit + hapus, satu pintu. */
    private fun showCardMenu(card: CardState) {
        val options = mutableListOf(
            "Ganti background ${card.name}",
            "Overlay gradient + pixel: " + if (card.bgOverlay) "nyala" else "mati"
        )
        if (card.bgPath.isNotBlank()) {
            options += "Hapus background ${card.name}"
        }
        options += "Edit nama card"
        options += "Hapus card"
        AlertDialog.Builder(this)
            .setTitle(card.name)
            .setItems(options.toTypedArray()) { _, which ->
                when (options[which]) {
                    "Ganti background ${card.name}" -> launchBgPicker(card)
                    "Hapus background ${card.name}" -> {
                        deleteBgFiles(card)
                        saveState(durable = true)
                        refreshCurrentUi()
                    }
                    "Edit nama card" -> editCardName(card)
                    "Hapus card" -> confirmDeleteCard(card)
                    else -> {
                        card.bgOverlay = !card.bgOverlay
                        saveState(durable = true)
                        refreshCurrentUi()
                    }
                }
            }
            .show()
    }

    private fun editCardName(card: CardState) {
        val input = EditText(this).apply {
            setText(card.name)
            setSelection(text.length)
            inputType = InputType.TYPE_CLASS_TEXT
            hint = "Nama card"
        }
        lateinit var dialog: AlertDialog
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(6), dp(20), dp(4))
            addView(input)
            fun row(text: String, action: () -> Unit) {
                addView(label(text, 15f, accent, bold = true).apply {
                    setPadding(dp(2), dp(13), dp(2), dp(13))
                    isClickable = true
                    isFocusable = true
                    setOnClickListener { dialog.dismiss(); action() }
                })
            }
            row("Ganti background") { launchBgPicker(card) }
            row("Overlay gradient + pixel: " + if (card.bgOverlay) "nyala" else "mati") {
                card.bgOverlay = !card.bgOverlay
                saveState(durable = true)
                refreshCurrentUi()
            }
            if (card.bgPath.isNotBlank()) {
                row("Hapus background") {
                    deleteBgFiles(card)
                    saveState(durable = true)
                    refreshCurrentUi()
                }
            }
        }
        dialog = AlertDialog.Builder(this)
            .setTitle("Edit card")
            .setView(content)
            .setNegativeButton("Batal", null)
            .setNeutralButton("Hapus card") { _, _ -> confirmDeleteCard(card) }
            .setPositiveButton("Simpan") { _, _ ->
                val name = input.text.toString().trim()
                if (name.isNotEmpty()) {
                    card.name = name
                    card.used = true
                    saveState()
                    if (currentCardId == null) showHome()
                }
            }
            .create()
        dialog.show()
    }

    private fun confirmDeleteCard(card: CardState) {
        AlertDialog.Builder(this)
            .setTitle("Hapus card ${card.name}?")
            .setMessage(
                "Card ini beserta ${card.tabs.size} tab dan sesi loginnya akan dihapus " +
                    "dari aplikasi ini. Card lain tidak terpengaruh."
            )
            .setNegativeButton("Batal", null)
            .setPositiveButton("Hapus") { _, _ -> deleteCard(card) }
            .show()
    }

    private fun deleteCard(card: CardState) {
        for (tab in card.tabs) {
            try { File(tab.iconPath).delete() } catch (_: Exception) {}
            try { tabIconFile(card, tab).delete() } catch (_: Exception) {}
            tabIconBitmaps.remove(tab.id)
            approvalsByTab.remove(tab.id)
            webViews.remove(tab.id)?.let { wv ->
                (wv.parent as? ViewGroup)?.removeView(wv)
                wv.stopLoading()
                wv.destroy()
            }
        }
        if (card.avatarPath.isNotBlank()) {
            try { File(card.avatarPath).delete() } catch (_: Exception) {}
        }
        deleteBgFiles(card)
        avatarBitmaps.remove(card.id)
        bgBitmaps.remove(card.id)
        val profileNames = card.tabs.map { it.profileName }
            .filter { it.isNotBlank() }.toMutableSet()
        profileNames += "card_${card.id}"
        cards.remove(card)
        if (multiProfileSupported) {
            // Hapus semua profil tab card ini, kecuali profil yang
            // masih dirujuk tab card lain (seharusnya tidak terjadi,
            // tetapi jangan pernah menghapus sesi yang masih dipakai).
            val stillUsed = cards.flatMap { it.tabs }
                .map { it.profileName }.toSet()
            for (name in profileNames - stillUsed) {
                try {
                    ProfileStore.getInstance().deleteProfile(name)
                } catch (_: Exception) {
                }
            }
        }
        if (cards.isEmpty()) {
            cards += CardState(name = "Card 1", used = true)
        }
        if (currentCardId == card.id) {
            currentCardId = null
            currentTabId = null
        }
        saveState()
        Toast.makeText(this, "Card ${card.name} dihapus.", Toast.LENGTH_SHORT).show()
        showHome()
    }

    private fun confirmCloseTab(card: CardState, tab: TabState) {
        if (card.tabs.size <= 1) {
            Toast.makeText(this, "Tab terakhir di card tidak bisa ditutup.", Toast.LENGTH_SHORT).show()
            return
        }
        AlertDialog.Builder(this)
            .setTitle("Tutup tab?")
            .setMessage(
                shortTitle(tab) +
                    "\nSesi login tab ini ikut dihapus. Tab lain aman."
            )
            .setNegativeButton("Batal", null)
            .setPositiveButton("Tutup") { _, _ -> closeTab(card, tab) }
            .show()
    }

    private fun closeTab(card: CardState, tab: TabState) {
        if (tab.id in playingYtTabs || tab.id == lastYtTabId) {
            playingYtTabs.remove(tab.id)
            if (lastYtTabId == tab.id) lastYtTabId = null
            ytPausedByUser = false
            updatePlaybackService()
        }
        webViews.remove(tab.id)?.let { wv ->
            (wv.parent as? ViewGroup)?.removeView(wv)
            wv.stopLoading()
            wv.destroy()
        }
        card.tabs.remove(tab)
        approvalsByTab.remove(tab.id)
        lastTabActiveAt.remove(tab.id)
        backFloorByTab.remove(tab.id)
        navStackByTab.remove(tab.id)
        museMainUrlByTab.remove(tab.id)
        playingSpotifyTabs.remove(tab.id)
        ytAdblockHandlers.remove(tab.id)
        if (multiProfileSupported && tab.profileName.isNotBlank() &&
            cards.flatMap { it.tabs }.none { it.profileName == tab.profileName }
        ) {
            // Tutup tab = sesi tab itu dibuang. Popup yang mewarisi
            // profil pembuka tidak menghapusnya selama masih dirujuk.
            try {
                ProfileStore.getInstance().deleteProfile(tab.profileName)
            } catch (_: Exception) {
            }
        }
        if (card.activeTabId == tab.id) card.activeTabId = card.tabs.first().id
        saveState()
        if (currentCardId == card.id) {
            openBrowser(card, card.activeTab())
        } else {
            showHome()
        }
    }

    // ---------- Layar browser ----------
    private fun currentCard(): CardState? = cards.firstOrNull { it.id == currentCardId }
    private fun currentTab(): TabState? =
        currentCard()?.tabs?.firstOrNull { it.id == currentTabId }

    /** Catat halaman awal sesi tab ini sebagai batas tombol kembali. */
    private fun resetBackBoundary(tab: TabState) {
        val wv = webViews[tab.id]
        val index = try {
            wv?.copyBackForwardList()?.currentIndex ?: 0
        } catch (_: Exception) {
            0
        }
        backFloorByTab[tab.id] = maxOf(0, index)
        val startUrl = wv?.url?.takeIf { it.startsWith("http") }
            ?: tab.url.takeIf { it.startsWith("http") }
        navStackByTab[tab.id] =
            if (startUrl.isNullOrBlank()) mutableListOf()
            else mutableListOf(startUrl)
        if (!startUrl.isNullOrBlank() && isMuseUrl(startUrl)) {
            // Halaman awal root = obrolan utama. Dibuka langsung di
            // obrolan sampingan/halaman lain: obrolan utama adalah
            // root Muse akun itu, kecuali sudah pernah dipelajari.
            if (isMuseRootUrl(startUrl) || museMainUrlByTab[tab.id] == null) {
                museMainUrlByTab[tab.id] =
                    if (isMuseRootUrl(startUrl)) startUrl
                    else museRootUrl(startUrl)
            }
        }
        if (backLoadTabId == tab.id) {
            backLoadTabId = null
            backLoadUrl = null
        }
        if (manualBackAtStartTabId == tab.id) {
            manualBackAtStartTabId = null
        }
    }

    /** Lacak URL sesi tab ini untuk back SPA tanpa indeks riwayat. */
    private fun trackNavigation(tab: TabState, view: WebView?, url: String?) {
        if (url.isNullOrBlank() || !url.startsWith("http")) return
        if (backLoadTabId == tab.id) {
            // Muat ulang halaman sebelumnya oleh tombol kembali sendiri:
            // jangan dorong URL baru, batas digeser ke entri hasil muat.
            backLoadTabId = null
            backLoadUrl = null
            val index = try {
                view?.copyBackForwardList()?.currentIndex ?: 0
            } catch (_: Exception) {
                0
            }
            backFloorByTab[tab.id] = maxOf(0, index)
            manualBackAtStartTabId = tab.id
            return
        }
        if (isMuseUrl(url) && isMuseRootUrl(url)) {
            museMainUrlByTab[tab.id] = url
        }
        val stack = navStackByTab.getOrPut(tab.id) { mutableListOf() }
        when {
            stack.isEmpty() -> stack.add(url)
            stack.last() == url -> Unit
            // URL yang sudah ada di tumpukan: potong sampai titik itu,
            // jangan catat siklus A-B-A-B sebagai navigasi maju baru.
            stack.contains(url) -> {
                while (stack.size > 1 && stack.last() != url) {
                    stack.removeAt(stack.size - 1)
                }
            }
            else -> {
                stack.add(url)
                if (stack.size > 50) stack.removeAt(0)
                if (manualBackAtStartTabId == tab.id) {
                    manualBackAtStartTabId = null
                }
            }
        }
    }

    private fun museRootUrl(url: String): String =
        "https://" + hostOf(url).ifBlank { "muse.ai" } + "/"

    private fun isMuseRootUrl(url: String): Boolean {
        if (!isMuseUrl(url)) return false
        val path = try { URI(url).path ?: "" } catch (_: Exception) { "" }
        return path.isBlank() || path == "/"
    }

    private fun openBrowser(card: CardState, tab: TabState) {
        if (!multiProfileSupported) {
            AlertDialog.Builder(this)
                .setTitle("Profil terpisah belum didukung")
                .setMessage(
                    "WebView di HP ini belum mendukung profil terpisah, jadi browser " +
                        "tidak dibuka supaya sesi antar-tab tidak kecampur."
                )
                .setPositiveButton("Mengerti", null)
                .show()
            return
        }
        card.used = true
        val nowMs = System.currentTimeMillis()
        currentTabId?.let { if (it != tab.id) lastTabActiveAt[it] = nowMs }
        lastTabActiveAt[tab.id] = nowMs
        if (currentCardId == null || currentTabId != tab.id) {
            resetBackBoundary(tab)
        }
        currentCardId = card.id
        currentTabId = tab.id
        card.activeTabId = tab.id
        saveState()
        cookiePanel = null
        approvalPanel = null
        root.removeAllViews()

        val frame = FrameLayout(this).apply { setBackgroundColor(bg) }
        browserFrame = frame
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }

        // Header super ramping satu baris (~34dp): tab kecil + tile
        // tambah, spacer, shield approval, menu titik tiga. Tombol
        // back/forward < > dihapus; back lewat tombol/gestur HP.
        // Shield di bar atas: posisi tetap di semua tab dan tidak
        // geser saat keyboard buka. Tanpa kolom URL.
        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(bg)
            setPadding(dp(6), dp(4), dp(6), dp(4))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(34)
            )
        }
        val stripScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            isFocusable = false
            isFocusableInTouchMode = false
            layoutParams = LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
            )
        }
        tabStrip = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isFocusable = false
            isFocusableInTouchMode = false
        }
        stripScroll.addView(tabStrip)
        top.addView(stripScroll)
        refreshTabStrip()

        top.addView(shieldApprovalButton(26).apply {
            (layoutParams as LinearLayout.LayoutParams).apply {
                marginStart = dp(2)
                marginEnd = dp(4)
            }
        })
        top.addView(label("⋮", 18f, textMain, bold = true).apply {
            gravity = Gravity.CENTER
            contentDescription = "Menu browser"
            background = GradientDrawable().apply {
                cornerRadius = dpF(8f)
                setColor(surfaceRaised)
                setStroke(dp(1), border)
            }
            layoutParams = LinearLayout.LayoutParams(dp(26), dp(26))
            isClickable = true
            isFocusable = false
            isFocusableInTouchMode = false
            setOnClickListener { showBrowserMenu(card) }
        })
        column.addView(top)
        updateNavButtons()

        progressBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progress = 0
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(2)
            )
        }
        column.addView(progressBar)

        // Halaman website penuh selebar layar, tanpa margin/bingkai bulat.
        val container = FrameLayout(this).apply {
            setBackgroundColor(bg)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
            )
        }
        webContainer = container
        column.addView(container)
        frame.addView(column)

        attachWebView(card, tab)
        updateNavButtons()
        root.addView(frame)
        addGlobalApprovalOverlays()
        // Minta fokus sesudah frame benar-benar terpasang; overlay latar
        // tidak boleh mencuri fokus dari WebView aktif.
        frame.post { webViews[tab.id]?.requestFocus() }
        startApprovalPolling()
    }

    private fun updateNavButtons() {
        // Tombol back/forward < > sudah dihapus dari header (diganti
        // shield approval). Navigasi back tetap lewat onBackPressed.
    }

    private fun promptEditUrl() {
        val card = currentCard() ?: return
        val tab = currentTab() ?: return
        val input = EditText(this).apply {
            setText(webViews[tab.id]?.url?.takeIf { it.startsWith("http") } ?: tab.url)
            setSelection(text.length)
            hint = "Ketik alamat atau kata pencarian…"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            imeOptions = EditorInfo.IME_ACTION_GO
            setSingleLine(true)
        }
        AlertDialog.Builder(this)
            .setTitle("Buka alamat")
            .setView(input)
            .setNegativeButton("Batal", null)
            .setPositiveButton("Buka") { _, _ ->
                val url = normalizeUrl(input.text.toString())
                if (url.isNotBlank()) {
                    tab.url = url
                    card.used = true
                    saveState()
                    ensureWebView(card, tab).loadUrl(url)
                }
            }
            .show()
    }

    /** Menu titik tiga header. Auto-approval lewat shield bar atas. */
    private fun showBrowserMenu(card: CardState) {
        val tab = currentTab()
        val dialog = Dialog(this)
        val sheet = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(6), dp(6), dp(6), dp(6))
            background = GradientDrawable().apply {
                cornerRadius = dpF(18f)
                setColor(surfaceRaised)
                setStroke(dp(1), border)
            }
        }
        fun row(icon: String, text: String, action: () -> Unit) {
            val r = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(10), 0, dp(12), 0)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(48)
                )
                isClickable = true
                isFocusable = true
                contentDescription = text
                setOnClickListener {
                    dialog.dismiss()
                    action()
                }
            }
            r.addView(label(icon, 16f, textMain).apply {
                gravity = Gravity.CENTER
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(chip)
                }
                layoutParams = LinearLayout.LayoutParams(dp(34), dp(34)).apply {
                    marginEnd = dp(12)
                }
            })
            r.addView(label(text, 15f, textMain))
            sheet.addView(r)
        }
        // Baris toggle ala Chrome "Situs desktop": kotak ceklis di
        // kanan, kuning tercentang saat nyala, kosong saat mati.
        // Ketuk baris mengubah toggle + ceklis langsung, menu tetap
        // terbuka. Fungsi toggle tidak berubah.
        fun toggleRow(icon: String, text: String, checked: () -> Boolean, action: () -> Unit) {
            lateinit var box: android.widget.TextView
            fun paintBox() {
                val on = checked()
                box.text = if (on) "\u2713" else ""
                box.setTextColor(Color.BLACK)
                box.background = GradientDrawable().apply {
                    cornerRadius = dpF(5f)
                    if (on) setColor(Color.parseColor("#FFC107"))
                    else {
                        setColor(Color.TRANSPARENT)
                        setStroke(dp(2), Color.parseColor("#8A8A8A"))
                    }
                }
                box.contentDescription = text + if (on) " nyala" else " mati"
            }
            val r = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(10), 0, dp(12), 0)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(48)
                )
                isClickable = true
                isFocusable = true
                contentDescription = text
                setOnClickListener {
                    action()
                    paintBox()
                }
            }
            r.addView(label(icon, 16f, textMain).apply {
                gravity = Gravity.CENTER
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(chip)
                }
                layoutParams = LinearLayout.LayoutParams(dp(34), dp(34)).apply {
                    marginEnd = dp(12)
                }
            })
            r.addView(label(text, 15f, textMain).apply {
                layoutParams = LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
                )
            })
            box = label("", 16f, Color.BLACK, bold = true).apply {
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(dp(24), dp(24))
            }
            paintBox()
            r.addView(box)
            sheet.addView(r)
        }
        row("🍪", "Cookie") { showCookiePanel() }
        row("⌂", "Home / daftar card") {
            syncCurrentTab()
            showHome()
        }
        row("↻", "Refresh") { webViews[currentTabId]?.reload() }
        row("🔗", "Buka alamat…") { promptEditUrl() }
        toggleRow("⛶", "Mode desktop", { tab?.desktopMode == true }) {
            if (tab != null) toggleDesktopMode(card, tab)
        }
        toggleRow("🛡", "Adblocker", { adBlockEnabled }) {
            toggleAdBlock()
        }
        toggleRow("▶", "Autoplay video berikutnya", { ytAutoplayNext }) {
            toggleYtAutoplay()
        }
        dialog.setContentView(sheet)
        dialog.setCanceledOnTouchOutside(true)
        dialog.window?.apply {
            setBackgroundDrawableResource(android.R.color.transparent)
            setGravity(Gravity.TOP or Gravity.END)
            addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            attributes = attributes.apply {
                width = dp(250)
                height = ViewGroup.LayoutParams.WRAP_CONTENT
                x = dp(8)
                y = dp(40)
                dimAmount = 0.25f
            }
        }
        dialog.show()
    }

    private fun toggleDesktopMode(card: CardState, tab: TabState) {
        tab.desktopMode = !tab.desktopMode
        saveState()
        val wv = ensureWebView(card, tab)
        applyDesktopMode(wv, tab)
        Toast.makeText(
            this,
            if (tab.desktopMode) "Mode desktop nyala." else "Mode desktop mati.",
            Toast.LENGTH_SHORT
        ).show()
        wv.reload()
    }

    private fun applyDesktopMode(wv: WebView, tab: TabState) {
        wv.settings.apply {
            // Spotify web player menolak browser mobile/WebView untuk
            // playback terproteksi: tab Spotify selalu UA desktop.
            if (tab.desktopMode || isSpotifyUrl(tab.url)) {
                userAgentString =
                    "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 " +
                    "(KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"
                useWideViewPort = true
                loadWithOverviewMode = true
                // Skala awal: halaman selebar desktop 1280px dimuat
                // pas selebar layar HP, bisa dicubit zoom sesudahnya.
                val screenW = resources.displayMetrics.widthPixels
                wv.setInitialScale((screenW * 100 / 1280).coerceIn(10, 100))
            } else if (isWebProxyUrl(tab.url) ||
                isWebProxyUrl(tab.openerUrlHint)
            ) {
                // Web proxy Shifter/Stealthy: UA Chrome mobile tanpa penanda
                // "; wv" WebView, sesi proxy-nya menolak/menggantung
                // browser yang terdeteksi WebView.
                userAgentString =
                    "Mozilla/5.0 (Linux; Android 14; Pixel 8) " +
                    "AppleWebKit/537.36 (KHTML, like Gecko) " +
                    "Chrome/126.0.0.0 Mobile Safari/537.36"
                useWideViewPort = true
                loadWithOverviewMode = true
                wv.setInitialScale(0)
            } else {
                // null mengembalikan user-agent bawaan WebView (mobile).
                userAgentString = null
                useWideViewPort = true
                loadWithOverviewMode = true
                wv.setInitialScale(0)
            }
        }
    }

    /** Mode desktop sungguhan: paksa viewport selebar desktop.
     *  UA desktop saja tidak cukup, layout responsif situs membaca
     *  lebar viewport HP. Meta viewport width=1280 disuntikkan tiap
     *  halaman selesai muat dan tiap navigasi SPA. Mati = tidak
     *  disuntikkan, reload mengembalikan viewport mobile situs. */
    private fun injectDesktopViewport(view: WebView, tab: TabState) {
        if (!tab.desktopMode) return
        view.evaluateJavascript(
            "(function(){try{" +
            "var m=document.querySelector('meta[name=viewport]');" +
            "if(!m){m=document.createElement('meta');m.name='viewport';" +
            "(document.head||document.documentElement).appendChild(m);}" +
            "m.setAttribute('content','width=1280');" +
            "}catch(e){}})();",
            null
        )
    }

    /**
     * Pilihan lampiran modern ala Grok: sheet gelap membulat di bawah,
     * baris ikon + teks, tanpa judul dan tanpa tombol BATAL. Ketuk di
     * luar / tombol back membatalkan dan mengirim daftar kosong sekali.
     */
    private fun showAttachmentSheet() {
        var handled = false
        val dialog = Dialog(this)
        val sheet = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8), dp(8), dp(8), dp(8))
            background = GradientDrawable().apply {
                cornerRadius = dpF(28f)
                setColor(surfaceRaised)
                setStroke(dp(1), border)
            }
        }
        fun row(icon: String, text: String, action: () -> Unit) {
            val r = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(12), 0, dp(12), 0)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(56)
                )
                isClickable = true
                isFocusable = true
                contentDescription = text
                setOnClickListener {
                    if (handled) return@setOnClickListener
                    handled = true
                    dialog.dismiss()
                    try {
                        action()
                    } catch (_: Exception) {
                        deliverFileChooser(emptyList())
                    }
                }
            }
            r.addView(label(icon, 18f).apply {
                gravity = Gravity.CENTER
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(chip)
                }
                layoutParams = LinearLayout.LayoutParams(dp(40), dp(40)).apply {
                    marginEnd = dp(14)
                }
            })
            r.addView(label(text, 16f, Color.WHITE))
            sheet.addView(r)
        }
        row("📷", "Kamera") {
            val dir = File(cacheDir, "camera").apply { mkdirs() }
            val file = File(dir, "IMG_${System.currentTimeMillis()}.jpg")
            val uri = FileProvider.getUriForFile(
                this, "$packageName.fileprovider", file
            )
            pendingCameraUri = uri
            cameraLauncher.launch(uri)
        }
        row("🖼", "Galeri") {
            mediaPicker.launch(
                PickVisualMediaRequest(
                    ActivityResultContracts.PickVisualMedia.ImageAndVideo
                )
            )
        }
        row("📄", "File") {
            documentPicker.launch(arrayOf("*/*"))
        }
        dialog.setContentView(sheet)
        dialog.setCanceledOnTouchOutside(true)
        dialog.setOnDismissListener {
            if (!handled) {
                handled = true
                deliverFileChooser(emptyList())
            }
        }
        dialog.window?.apply {
            setBackgroundDrawableResource(android.R.color.transparent)
            setGravity(Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL)
            addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            attributes = attributes.apply {
                width = resources.displayMetrics.widthPixels - dp(24)
                height = ViewGroup.LayoutParams.WRAP_CONTENT
                y = dp(12)
                dimAmount = 0.35f
            }
        }
        dialog.show()
    }

    private fun refreshTabStrip() {
        val card = currentCard() ?: return
        val strip = tabStrip ?: return
        strip.removeAllViews()
        for (tab in card.tabs) {
            strip.addView(tabTile(
                card, tab, tab.id == currentTabId, showLabel = false, tileDp = 24
            ) {
                if (tab.id != currentTabId) openBrowser(card, tab)
            })
        }
        strip.addView(addTabTile(tileDp = 24, showLabel = false) { promptNewTab(card) })
        // Header tidak boleh menyimpan fokus keyboard dari WebView.
        fun clearFocusable(view: View) {
            view.isFocusable = false
            view.isFocusableInTouchMode = false
            if (view is ViewGroup) {
                for (i in 0 until view.childCount) clearFocusable(view.getChildAt(i))
            }
        }
        clearFocusable(strip)
    }

    private fun syncCurrentTab() {
        val tab = currentTab() ?: return
        val wv = webViews[tab.id] ?: return
        val url = wv.url
        if (!url.isNullOrBlank() && !url.startsWith("data:")) tab.url = url
        if (!wv.title.isNullOrBlank()) tab.title = wv.title!!
        saveState()
    }

    private fun normalizeUrl(raw: String): String {
        val input = raw.trim()
        if (input.isEmpty()) return ""
        if (input.startsWith("http://") || input.startsWith("https://")) return input
        val looksLikeHost = !input.contains(' ') &&
            (input.contains('.') || input.startsWith("localhost"))
        return if (looksLikeHost) {
            "https://$input"
        } else {
            "https://www.google.com/search?q=" + URLEncoder.encode(input, "UTF-8")
        }
    }

    private fun startPageHtml(): String = """
        <!doctype html><html><head><meta name="viewport" content="width=device-width,initial-scale=1">
        <style>
        body{font-family:sans-serif;background:#000;color:#fff;margin:0;padding:28px 20px}
        h1{font-size:25px;margin:0 0 6px} p{color:#a3a3a3;margin:0 0 24px}
        a{display:block;background:#141414;color:#fff;border:1px solid #262626;text-decoration:none;
          padding:18px;border-radius:20px;margin:12px 0;font-weight:700;
          box-shadow:0 8px 18px rgba(0,0,0,.35)}
        span{color:#fff}
        </style></head><body>
        <h1>Tab baru</h1><p>Pilih situs, atau tekan tombol + untuk alamat lain.</p>
        <a href="https://www.instagram.com/"><span>●</span>&nbsp; Instagram</a>
        <a href="https://muse.ai/"><span>●</span>&nbsp; Muse</a>
        <a href="https://pr.social/"><span>●</span>&nbsp; PR.SOCIAL</a>
        </body></html>
    """.trimIndent()

    @SuppressLint("ClickableViewAccessibility")
    private fun prepareWebViewFocus(wv: WebView) {
        wv.visibility = View.VISIBLE
        wv.alpha = 1f
        wv.isClickable = true
        wv.isFocusable = true
        wv.isFocusableInTouchMode = true
        wv.descendantFocusability = ViewGroup.FOCUS_BEFORE_DESCENDANTS
        // Sentuhan pertama sesudah kembali dari dashboard harus
        // mengembalikan fokus Android ke WebView, tanpa menelan sentuhan
        // yang membuka keyboard di kolom chat halaman.
        wv.setOnTouchListener { view, event ->
            if (event.actionMasked == MotionEvent.ACTION_DOWN && !view.hasFocus()) {
                view.requestFocus()
            }
            false
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun ensureWebView(card: CardState, tab: TabState): WebView {
        webViews[tab.id]?.let { return it }
        lastTabActiveAt[tab.id] = System.currentTimeMillis()
        val wv = KeepAliveWebView(this)
        // Profil tab ini dipasang sebelum halaman apa pun dimuat.
        // Cookie/cache/storage tiap tab terpisah, tidak berbagi
        // dalam satu card. Nama profil persisten di TabState.
        if (tab.profileName.isBlank()) tab.profileName = "tab_${tab.id}"
        ProfileStore.getInstance().getOrCreateProfile(tab.profileName)
        WebViewCompat.setProfile(wv, tab.profileName)
        val cookieManager = WebViewCompat.getProfile(wv).cookieManager
        cookieManager.setAcceptCookie(true)
        cookieManager.setAcceptThirdPartyCookies(wv, true)
        prepareWebViewFocus(wv)

        wv.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            loadsImagesAutomatically = true
            mediaPlaybackRequiresUserGesture = false
            setSupportMultipleWindows(true)
            javaScriptCanOpenWindowsAutomatically = true
            builtInZoomControls = true
            displayZoomControls = false
            loadWithOverviewMode = true
            useWideViewPort = true
            cacheMode = WebSettings.LOAD_DEFAULT
            // Web proxy (Shifter/Stealthy) menyajikan sesi lewat iframe/
            // websocket yang bisa mencampur http di halaman https.
            // Mode kompatibilitas mengizinkan subresource campuran
            // yang aman; bawaan WebView menolaknya dan sesi proxy
            // nyangkut di "Preparing your browsing session...".
            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            allowContentAccess = true
            @Suppress("DEPRECATION")
            allowFileAccess = true
        }
        applyDesktopMode(wv, tab)
        // Bridge unduhan blob:/data:. Tanpa token sesi aktif (dibuat hanya
        // saat pengguna menekan unduh) semua panggilan bridge ditolak.
        wv.addJavascriptInterface(BlobDownloadBridge(), "CardBrowserDownload")
        registerBlobDownloadHook(wv)
        if (adBlockEnabled) registerYtAdblock(tab.id, wv)
        wv.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(
                view: WebView?, request: WebResourceRequest?
            ): Boolean {
                val url = request?.url?.toString() ?: return false
                if (view != null && looksLikeVideo(url, null) &&
                    !isExplicitDownload(url)
                ) {
                    showInlineVideo(view, url)
                    return true
                }
                if (url.startsWith("http://") || url.startsWith("https://") ||
                    url.startsWith("data:") || url.startsWith("about:")
                ) return false
                return try {
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                    true
                } catch (_: Exception) {
                    true
                }
            }

            override fun shouldInterceptRequest(
                view: WebView?, request: WebResourceRequest?
            ): WebResourceResponse? {
                if (adBlockEnabled && request != null &&
                    AdBlocker.shouldBlock(request.url, request.isForMainFrame)
                ) {
                    return WebResourceResponse(
                        "text/plain", "utf-8", ByteArrayInputStream(ByteArray(0))
                    )
                }
                return super.shouldInterceptRequest(view, request)
            }

            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                super.onPageStarted(view, url, favicon)
                // Masuk web proxy Shifter/Stealthy dari tab biasa:
                // ganti UA sekali (tanpa penanda WebView) lalu muat
                // ulang, sesudah itu UA bersih dan tidak reload lagi.
                // Penanda "; wv" bisa membuat reCAPTCHA/sesi Shifter
                // menggantung di "Preparing your browsing session...".
                if (view != null && isWebProxyUrl(url ?: "") &&
                    (view.settings.userAgentString ?: "").contains("; wv")
                ) {
                    tab.url = url ?: tab.url
                    applyDesktopMode(view, tab)
                    view.reload()
                    return
                }
                // Cadangan hook blob bila document-start tidak didukung:
                // dipasang sedini mungkin di tiap halaman baru.
                if (view != null && (url?.startsWith("http") == true)) {
                    view.evaluateJavascript(BLOB_DOWNLOAD_HOOK_JS, null)
                }
                if (view != null && isMuseUrl(url ?: "")) injectMuseKeepAlive(view)
                // Cadangan bila document-start script tidak didukung WebView.
                if (view != null && isYouTubeUrl(url ?: "")) {
                    view.evaluateJavascript(youtubeAutoplayJs(), null)
                    if (adBlockEnabled) {
                        view.evaluateJavascript(AdBlocker.youtubeAdblockJs, null)
                    }
                    view.evaluateJavascript(AdBlocker.youtubeKeepAliveJs, null)
                }
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                if (view != null) injectDesktopViewport(view, tab)
                onWebViewNavigated(card, tab, view, url)
                if (view != null && isMuseUrl(url ?: "")) {
                    injectEnterNewline(view)
                    injectMuseKeepAlive(view)
                    // Kartu izin bisa muncul tepat sesudah halaman/chat
                    // dimuat; pindai tanpa menunggu king membuka pratinjau.
                    approvalHandler.postDelayed({ pollApprovalCards() }, 600)
                }
                // Skrip kosmetik adblocker tidak disuntikkan ke web
                // proxy Shifter/Stealthy: wadah sesi/reCAPTCHA bisa
                // ikut disembunyikan dan sesinya tidak selesai.
                if (view != null && adBlockEnabled &&
                    !isWebProxyUrl(url ?: "")
                ) {
                    view.evaluateJavascript(AdBlocker.cosmeticJs, null)
                }
                if (view != null && isYouTubeUrl(url ?: "")) {
                    view.evaluateJavascript(youtubeAutoplayJs(), null)
                    view.evaluateJavascript(AdBlocker.youtubeKeepAliveJs, null)
                    if (adBlockEnabled) {
                        view.evaluateJavascript(AdBlocker.youtubeAdblockJs, null)
                    }
                }
                cookieManager.flush()
            }

            override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
                super.doUpdateVisitedHistory(view, url, isReload)
                if (view != null) injectDesktopViewport(view, tab)
                onWebViewNavigated(card, tab, view, url)
            }
        }
        wv.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                if (currentTabId == tab.id) {
                    progressBar?.progress = newProgress
                    progressBar?.visibility = if (newProgress in 1..99) View.VISIBLE else View.GONE
                }
            }

            override fun onReceivedTitle(view: WebView?, title: String?) {
                if (!title.isNullOrBlank()) {
                    tab.title = title
                    saveState()
                    if (currentTabId == tab.id) refreshTabStrip()
                }
            }

            override fun onShowFileChooser(
                webView: WebView?,
                filePathCallback: ValueCallback<Array<Uri>>?,
                fileChooserParams: FileChooserParams?
            ): Boolean {
                fileCallback?.onReceiveValue(null)
                fileCallback = filePathCallback
                fileCallbackTabId = tab.id
                busyTabsUntil[tab.id] =
                    System.currentTimeMillis() + 10 * 60 * 1000L
                // Metode Takome yang terbukti: intent bawaan halaman
                // menghormati accept/capture Muse; sheet/pemilih foto
                // sendiri mengabaikannya dan upload bisa nyangkut di
                // "menyiapkan upload media".
                val allowMultiple = fileChooserParams?.mode ==
                    FileChooserParams.MODE_OPEN_MULTIPLE
                val primary = try {
                    fileChooserParams?.createIntent()?.apply {
                        if (allowMultiple) {
                            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
                        }
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                } catch (_: Throwable) { null }
                if (primary != null &&
                    runCatching { takomeFileChooser.launch(primary) }.isSuccess
                ) return true
                val fallback = Intent(Intent.ACTION_GET_CONTENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "*/*"
                    if (allowMultiple) {
                        putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
                    }
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                if (runCatching { takomeFileChooser.launch(fallback) }.isSuccess) {
                    return true
                }
                fileCallback = null
                fileCallbackTabId = null
                filePathCallback?.onReceiveValue(null)
                return false
            }

            override fun onCreateWindow(
                view: WebView?, isDialog: Boolean, isUserGesture: Boolean,
                resultMsg: Message?
            ): Boolean {
                // Popup/window.open (termasuk tab sesi Shifter sesudah
                // reCAPTCHA) mewarisi profil tab pembukanya. Kalau
                // diberi profil kosong, cookie sesi proxy/login popup
                // putus dan halaman nyangkut menyiapkan sesi. Tab
                // manual dari tombol + tetap profil kosong sendiri.
                val newTab = TabState(
                    desktopMode = tab.desktopMode,
                    profileName = tab.profileName,
                    openerUrlHint = view?.url ?: tab.url
                )
                card.tabs += newTab
                val newWv = ensureWebView(card, newTab)
                val transport = resultMsg?.obj as? WebView.WebViewTransport
                transport?.webView = newWv
                resultMsg?.sendToTarget()
                card.activeTabId = newTab.id
                saveState()
                openBrowser(card, newTab)
                return true
            }

            override fun onGeolocationPermissionsShowPrompt(
                origin: String?, callback: GeolocationPermissions.Callback?
            ) {
                callback?.invoke(origin, false, false)
            }

            override fun onPermissionRequest(request: PermissionRequest?) {
                // DRM/EME (Widevine): izinkan HANYA protected media id
                // untuk origin media sah (Spotify/YouTube). Kamera,
                // mikrofon, MIDI dll tetap ditolak, tidak diam-diam.
                val origin = request?.origin?.toString() ?: ""
                val host = hostOf(origin)
                val mediaOrigin = AdBlocker.isSpotifyHost(host) ||
                    AdBlocker.isYouTubeHost(host)
                val wanted = request?.resources?.filter {
                    it == PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID
                }?.toTypedArray()
                if (mediaOrigin && !wanted.isNullOrEmpty()) {
                    request.grant(wanted)
                } else {
                    request?.deny()
                }
            }
        }
        wv.setDownloadListener(DownloadListener { url, userAgent, contentDisposition, mimeType, _ ->
            startDownload(card, tab, wv, url, userAgent, contentDisposition, mimeType)
        })

        webViews[tab.id] = wv
        if (tab.url.isBlank()) {
            wv.loadDataWithBaseURL(null, startPageHtml(), "text/html", "UTF-8", null)
        } else {
            wv.loadUrl(tab.url)
        }
        return wv
    }

    private fun onWebViewNavigated(
        card: CardState, tab: TabState, view: WebView?, url: String?
    ) {
        trackNavigation(tab, view, url)
        if (!url.isNullOrBlank() && !url.startsWith("data:")) {
            tab.url = url
        }
        // Masuk Spotify dari tab biasa: ganti UA desktop lalu muat
        // ulang sekali agar web player tidak menolak playback.
        if (view != null && isSpotifyUrl(url ?: "") &&
            !(view.settings.userAgentString ?: "").contains("X11; Linux")
        ) {
            applyDesktopMode(view, tab)
            view.reload()
        }
        if (!view?.title.isNullOrBlank()) tab.title = view!!.title!!
        saveState()
        if (currentCardId == card.id && currentTabId == tab.id) {
            refreshTabStrip()
            updateNavButtons()
        }
    }

    private fun attachWebView(card: CardState, tab: TabState) {
        val container = webContainer ?: return
        container.removeAllViews()
        val wv = ensureWebView(card, tab)
        // WebView ini mungkin baru diparkir di holder latar dengan
        // alpha 0 / tidak bisa disentuh / tidak fokus. Pulihkan semua.
        prepareWebViewFocus(wv)
        (wv.parent as? ViewGroup)?.removeView(wv)
        container.addView(
            wv,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )
        wv.post { wv.requestFocus() }
    }

    // ---------- Unduhan metode Takome (http sendiri, blob/data via bridge) ----------
    private class BlobDownloadSession(
        val token: String,
        var fileName: String,
        var mimeType: String?,
        val tempFile: File,
        val createdAt: Long = System.currentTimeMillis()
    ) {
        var out: FileOutputStream? = null
        var bytes: Long = 0
        var done: Boolean = false
    }

    /** Bridge hanya menerima data untuk token sesi yang dibuat
     *  DownloadListener saat pengguna menekan unduh. Token sekali pakai,
     *  kedaluwarsa 10 menit, nama berkas & tujuan ditentukan aplikasi
     *  (bukan halaman), ukuran dibatasi 256 MB. */
    // Harus publik: WebView memanggil metode bridge lewat refleksi.
    inner class BlobDownloadBridge {
        @JavascriptInterface
        fun markExplicitDownload(url: String?) {
            if (!url.isNullOrBlank()) {
                synchronized(explicitDownloads) {
                    explicitDownloads[url] = System.currentTimeMillis()
                }
            }
        }

        @JavascriptInterface
        fun suggestName(token: String?, name: String?) {
            val session = sessionFor(token) ?: return
            val clean = sanitizeFileName(name ?: "")
            // Nama atribut download dari halaman (nama file asli Muse)
            // prioritas utama, menimpa tebakan dari blob URL.
            if (clean.isNotBlank() && !isGenericFileName(clean)) {
                session.fileName = clean
            }
        }

        @JavascriptInterface
        fun chunk(token: String?, base64: String?): Boolean {
            val session = sessionFor(token) ?: return false
            if (base64.isNullOrEmpty()) return true
            return try {
                val bytes = Base64.decode(base64, Base64.DEFAULT)
                synchronized(session) {
                    if (session.done) return false
                    if (session.bytes + bytes.size > 256L * 1024 * 1024) {
                        failBlobDownload(session, "berkas terlalu besar")
                        return false
                    }
                    val out = session.out ?: FileOutputStream(session.tempFile)
                        .also { session.out = it }
                    out.write(bytes)
                    session.bytes += bytes.size
                }
                true
            } catch (_: Exception) {
                false
            }
        }

        @JavascriptInterface
        fun finish(token: String?, ok: Boolean, mimeType: String?, error: String?) {
            val session = sessionFor(token) ?: return
            if (!mimeType.isNullOrBlank() && mimeType != "application/octet-stream") {
                session.mimeType = mimeType
            }
            if (ok) finishBlobDownload(session)
            else failBlobDownload(session, error ?: "gagal mengambil berkas")
        }
    }

    private fun sessionFor(token: String?): BlobDownloadSession? {
        if (token.isNullOrBlank()) return null
        val session = synchronized(blobDownloads) { blobDownloads[token] } ?: return null
        if (System.currentTimeMillis() - session.createdAt > 10 * 60 * 1000L) {
            failBlobDownload(session, "sesi unduhan kedaluwarsa")
            return null
        }
        return session
    }

    private fun isGenericFileName(name: String): Boolean {
        if (name.isBlank() || name == "download" || name == "download.bin" ||
            name.startsWith("download.")) return true
        val base = name.substringBeforeLast('.')
        // Nama kode acak (UUID / hex panjang) bukan nama file asli.
        if (Regex("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$")
                .matches(base)) return true
        if (base.length >= 24 && Regex("^[0-9a-fA-F_-]+$").matches(base) &&
            base.any { it.isDigit() }) return true
        return false
    }

    private fun sanitizeFileName(raw: String): String {
        var name = raw.substringAfterLast('/').substringAfterLast('\\').trim()
        name = name.replace(Regex("[\\u0000-\\u001F<>:\"|?*]"), "_")
        if (name.startsWith(".")) name = "_$name"
        if (name.length > 120) {
            val dot = name.lastIndexOf('.')
            name = if (dot > 0) name.take(100) + name.substring(dot).take(20)
            else name.take(120)
        }
        return name
    }

    private fun downloadFileName(
        url: String, contentDisposition: String?, mimeType: String?
    ): String {
        // Nama dari Content-Disposition paling bisa dipercaya.
        val cd = contentDisposition ?: ""
        val star = Regex("filename\\*=UTF-8''([^;]+)", RegexOption.IGNORE_CASE)
            .find(cd)?.groupValues?.get(1)
        val plain = Regex("filename=\"?([^\";]+)\"?", RegexOption.IGNORE_CASE)
            .find(cd)?.groupValues?.get(1)
        val fromCd = sanitizeFileName(
            try {
                java.net.URLDecoder.decode(star ?: plain ?: "", "UTF-8")
            } catch (_: Exception) {
                star ?: plain ?: ""
            }
        )
        if (fromCd.isNotBlank() && !isGenericFileName(fromCd)) return fromCd
        val guessed = sanitizeFileName(URLUtil.guessFileName(url, contentDisposition, mimeType))
        if (guessed.isNotBlank() && !isGenericFileName(guessed)) return guessed
        val ext = MimeTypeMap.getSingleton().getExtensionFromMimeType(mimeType ?: "")
        return if (!ext.isNullOrBlank()) "download.$ext" else "download.bin"
    }

    private fun isExplicitDownload(url: String): Boolean {
        synchronized(explicitDownloads) {
            val at = explicitDownloads.remove(url) ?: return false
            return System.currentTimeMillis() - at < 30000L
        }
    }

    private fun looksLikeVideo(url: String, mimeType: String?): Boolean {
        if (mimeType?.startsWith("video/") == true) return true
        val path = url.substringBefore('?').substringBefore('#').lowercase()
        return listOf(".mp4", ".webm", ".mov", ".m4v", ".3gp")
            .any { path.endsWith(it) }
    }

    /** Putar video sebagai pratinjau overlay di halaman yang sama,
     *  bukan unduhan dan bukan navigasi meninggalkan chat. */
    private fun showInlineVideo(wv: WebView, url: String) {
        val quoted = org.json.JSONObject.quote(url)
        wv.evaluateJavascript(
            "(function(){try{" +
            "var old=document.getElementById('cb-video-preview');" +
            "if(old)old.remove();" +
            "var d=document.createElement('div');d.id='cb-video-preview';" +
            "d.style.cssText='position:fixed;inset:0;z-index:2147483647;" +
            "background:rgba(0,0,0,.92);display:flex;align-items:center;" +
            "justify-content:center;';" +
            "var v=document.createElement('video');" +
            "v.src=" + quoted + ";v.controls=true;v.autoplay=true;" +
            "v.playsInline=true;" +
            "v.style.cssText='max-width:100%;max-height:100%;';" +
            "var x=document.createElement('button');x.textContent='\u2715';" +
            "x.style.cssText='position:absolute;top:14px;right:14px;" +
            "width:42px;height:42px;border-radius:50%;border:0;" +
            "background:rgba(255,255,255,.16);color:#fff;font-size:20px;';" +
            "x.onclick=function(){v.pause();d.remove();};" +
            "d.onclick=function(e){if(e.target===d){v.pause();d.remove();}};" +
            "d.appendChild(v);d.appendChild(x);document.body.appendChild(d);" +
            "v.play().catch(function(){});" +
            "}catch(e){}})();",
            null
        )
    }

    private fun startDownload(
        card: CardState, tab: TabState, wv: WebView, url: String,
        userAgent: String?,
        contentDisposition: String?, mimeType: String?
    ) {
        // Klik pratinjau video (tanpa atribut download dan tanpa
        // Content-Disposition attachment) diputar inline, tidak
        // diunduh. Unduhan eksplisit tetap jalan nama asli.
        val attachment = contentDisposition
            ?.contains("attachment", ignoreCase = true) == true
        if (looksLikeVideo(url, mimeType) && !attachment &&
            !isExplicitDownload(url)
        ) {
            showInlineVideo(wv, url)
            return
        }
        val fileName = downloadFileName(url, contentDisposition, mimeType)
        when {
            url.startsWith("blob:", ignoreCase = true) ->
                startBlobDownload(wv, url, fileName, mimeType)
            url.startsWith("data:", ignoreCase = true) ->
                startDataDownload(url, fileName, mimeType)
            url.startsWith("http://", ignoreCase = true) ||
                url.startsWith("https://", ignoreCase = true) ->
                startHttpDownload(card, tab, wv, url, fileName, userAgent, mimeType)
            else -> Toast.makeText(
                this, "Unduhan gagal: protokol tautan tidak didukung.",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    private fun shortFileName(name: String): String =
        if (name.length <= 42) name else name.take(20) + "…" + name.takeLast(18)

    private fun downloadFailedToast(fileName: String, reason: String) {
        runOnUiThread {
            Toast.makeText(
                this,
                "Unduhan gagal: $reason (${shortFileName(fileName)})",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    private fun downloadSavedToast(savedName: String) {
        runOnUiThread {
            Toast.makeText(
                this, "Tersimpan di Download: ${shortFileName(savedName)}",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    private fun resolveDownloadMime(fileName: String, declared: String?): String {
        val clean = declared?.substringBefore(';')?.trim()?.lowercase().orEmpty()
        if (clean.isNotBlank() && clean != "application/octet-stream") return clean
        val ext = fileName.substringAfterLast('.', "").lowercase()
        if (ext.isNotBlank()) {
            MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)?.let { return it }
        }
        return clean.ifBlank { "application/octet-stream" }
    }

    /** Host sama atau induk/subdomain satu sama lain. Cookie + Referer
     *  hanya dikirim ke host yang terkait dengan URL awal/halaman,
     *  supaya sesi tidak bocor ke domain lain saat redirect. */
    private fun hostsRelated(a: String?, b: String?): Boolean {
        val x = a?.lowercase()?.trim().orEmpty()
        val y = b?.lowercase()?.trim().orEmpty()
        if (x.isBlank() || y.isBlank()) return false
        return x == y || x.endsWith(".$y") || y.endsWith(".$x")
    }

    /** Unduhan http/https cara Takome: HttpURLConnection sendiri, redirect
     *  diikuti manual maks 10 hop, cookie profil + Referer + User-Agent
     *  dikirim (hanya ke host terkait), nama berkas dari
     *  Content-Disposition server, isi di-stream ke folder Download.
     *  DownloadManager bawaan gampang gagal di URL ber-auth/redirect. */
    private fun startHttpDownload(
        card: CardState, tab: TabState, wv: WebView, rawUrl: String,
        initialName: String,
        userAgent: String?, declaredMime: String?
    ) {
        Toast.makeText(
            this, "Mengunduh: ${shortFileName(initialName)}", Toast.LENGTH_SHORT
        ).show()
        val referer = wv.url?.takeIf { it.startsWith("http") }
        val ua = userAgent?.takeIf { it.isNotBlank() } ?: wv.settings.userAgentString
        val cookieManager = cookieManagerFor(tab)
        Thread {
            var conn: HttpURLConnection? = null
            try {
                val initialHost = hostOf(rawUrl)
                var current = URL(rawUrl)
                var response: HttpURLConnection? = null
                for (hop in 0 until 10) {
                    val scheme = current.protocol.lowercase()
                    if (scheme != "http" && scheme != "https") {
                        throw IllegalArgumentException("protokol redirect tidak didukung")
                    }
                    val connection = (current.openConnection() as HttpURLConnection).apply {
                        connectTimeout = 20_000
                        readTimeout = 60_000
                        requestMethod = "GET"
                        instanceFollowRedirects = false
                        if (!ua.isNullOrBlank()) setRequestProperty("User-Agent", ua)
                        if (hostsRelated(initialHost, current.host)) {
                            cookieManager?.getCookie(current.toString())
                                ?.takeIf { it.isNotBlank() }
                                ?.let { setRequestProperty("Cookie", it) }
                            if (!referer.isNullOrBlank() &&
                                hostsRelated(hostOf(referer), current.host)
                            ) {
                                setRequestProperty("Referer", referer)
                            }
                        }
                    }
                    conn = connection
                    val code = connection.responseCode
                    if (code == HttpURLConnection.HTTP_MOVED_PERM ||
                        code == HttpURLConnection.HTTP_MOVED_TEMP ||
                        code == HttpURLConnection.HTTP_SEE_OTHER ||
                        code == 307 || code == 308
                    ) {
                        val loc = connection.getHeaderField("Location")
                        connection.disconnect()
                        conn = null
                        if (loc.isNullOrBlank()) {
                            throw IllegalStateException("redirect tanpa alamat tujuan")
                        }
                        current = URL(current, loc)
                        continue
                    }
                    response = connection
                    break
                }
                val resp = response
                    ?: throw IllegalStateException("redirect terlalu banyak")
                val status = resp.responseCode
                if (status !in 200..299) {
                    throw IllegalStateException("server menjawab HTTP $status")
                }
                val serverCd = resp.getHeaderField("Content-Disposition")
                val serverMime = resp.contentType ?: declaredMime
                val finalName = downloadFileName(
                    current.toString(), serverCd, serverMime
                ).let { if (isGenericFileName(it)) initialName else it }
                val finalMime = resolveDownloadMime(finalName, serverMime)
                val saved = resp.inputStream.use { input ->
                    saveToDownloads(finalName, finalMime) { out ->
                        val buf = ByteArray(64 * 1024)
                        var total = 0L
                        while (true) {
                            val n = input.read(buf)
                            if (n <= 0) break
                            total += n
                            if (total > 256L * 1024 * 1024) {
                                throw IllegalStateException(
                                    "berkas melebihi batas 256 MB"
                                )
                            }
                            out.write(buf, 0, n)
                        }
                        out.flush()
                    }
                }
                if (saved != null) downloadSavedToast(saved)
                else downloadFailedToast(finalName, "gagal disimpan ke folder Download")
            } catch (e: Exception) {
                downloadFailedToast(
                    initialName, e.message?.takeIf { it.isNotBlank() }
                        ?: "jaringan gagal"
                )
            } finally {
                try { conn?.disconnect() } catch (_: Exception) {}
            }
        }.start()
    }

    /** data: di-decode langsung di aplikasi (cara Takome), bukan fetch. */
    private fun startDataDownload(url: String, fileName: String, mimeType: String?) {
        val comma = url.indexOf(',')
        if (comma <= 5) {
            downloadFailedToast(fileName, "tautan data tidak valid")
            return
        }
        val meta = url.substring(5, comma)
        val payload = url.substring(comma + 1)
        val isBase64 = meta.split(';').any { it.trim().equals("base64", true) }
        val dataMime = meta.substringBefore(';').trim()
            .ifBlank { mimeType ?: "application/octet-stream" }
        Toast.makeText(
            this, "Mengunduh: ${shortFileName(fileName)}", Toast.LENGTH_SHORT
        ).show()
        Thread {
            try {
                val bytes = if (isBase64) {
                    Base64.decode(payload, Base64.DEFAULT)
                } else {
                    java.net.URLDecoder.decode(payload, "UTF-8")
                        .toByteArray(Charsets.UTF_8)
                }
                if (bytes.size > 256 * 1024 * 1024) {
                    throw IllegalStateException("berkas melebihi batas 256 MB")
                }
                val saved = saveToDownloads(
                    fileName, resolveDownloadMime(fileName, dataMime)
                ) { out -> out.write(bytes) }
                if (saved != null) downloadSavedToast(saved)
                else downloadFailedToast(fileName, "gagal disimpan ke folder Download")
            } catch (e: Exception) {
                downloadFailedToast(
                    fileName, e.message?.takeIf { it.isNotBlank() }
                        ?: "data gagal dibaca"
                )
            }
        }.start()
    }

    /** Pasang hook blob sejak document-start di semua origin (cara
     *  Takome). Tanpa ini, blob URL yang sudah di-revoke halaman sesudah
     *  klik unduh tidak bisa lagi di-fetch — penyebab PNG Muse gagal. */
    private fun registerBlobDownloadHook(wv: WebView) {
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            return
        }
        try {
            WebViewCompat.addDocumentStartJavaScript(
                wv, BLOB_DOWNLOAD_HOOK_JS, setOf("*")
            )
        } catch (_: Exception) {
        }
    }

    /** blob: diambil dari objek Blob asli yang disimpan hook document-
     *  start; fetch(blobUrl) hanya cadangan bila hook belum terpasang. */
    private fun startBlobDownload(
        wv: WebView, url: String, fileName: String, mimeType: String?
    ) {
        synchronized(blobDownloads) {
            blobDownloads.values
                .filter { System.currentTimeMillis() - it.createdAt > 10 * 60 * 1000L }
                .forEach { it.tempFile.delete() }
            blobDownloads.entries.removeAll {
                System.currentTimeMillis() - it.value.createdAt > 10 * 60 * 1000L
            }
        }
        val token = UUID.randomUUID().toString()
        val temp = File(cacheDir, "blob_download_$token.tmp")
        try { temp.createNewFile() } catch (_: Exception) {}
        val session = BlobDownloadSession(token, fileName, mimeType, temp)
        synchronized(blobDownloads) { blobDownloads[token] = session }
        Toast.makeText(
            this, "Mengunduh: ${shortFileName(fileName)}", Toast.LENGTH_SHORT
        ).show()
        val jsUrl = JSONObject.quote(url)
        val jsToken = JSONObject.quote(token)
        val script = """
            (function(){
              var token = $jsToken, url = $jsUrl;
              var bridge = window.CardBrowserDownload;
              if (!bridge) return;
              function fail(msg){ try { bridge.finish(token, false, '', String(msg)); } catch (e) {} }
              (async function(){
                try {
                  var pending = window.__cbBlobDownloads;
                  var request = pending ? pending.get(url) : null;
                  if (pending) pending.delete(url);
                  if (request && request.name) {
                    try { bridge.suggestName(token, request.name); } catch (e) {}
                  }
                  var blob = request ? request.blob : null;
                  if (!blob) {
                    var resp = await fetch(url);
                    if (!resp.ok) throw new Error('HTTP ' + resp.status);
                    blob = await resp.blob();
                  }
                  if (blob.size > 256 * 1024 * 1024) {
                    throw new Error('berkas melebihi batas 256 MB');
                  }
                  var CHUNK = 384 * 1024;
                  var offset = 0;
                  while (offset < blob.size) {
                    var slice = blob.slice(offset, offset + CHUNK);
                    var buf = await slice.arrayBuffer();
                    var bytes = new Uint8Array(buf);
                    var bin = '';
                    for (var j = 0; j < bytes.length; j += 32768) {
                      bin += String.fromCharCode.apply(
                        null, bytes.subarray(j, Math.min(j + 32768, bytes.length)));
                    }
                    if (!bridge.chunk(token, btoa(bin))) {
                      fail('potongan berkas ditolak aplikasi');
                      return;
                    }
                    offset += CHUNK;
                  }
                  bridge.finish(token, true, blob.type || '', '');
                } catch (err) {
                  fail(err && err.message ? err.message : err);
                }
              })();
            })();
        """.trimIndent()
        wv.evaluateJavascript(script, null)
    }

    private fun closeBlobSession(session: BlobDownloadSession) {
        synchronized(session) {
            session.done = true
            try { session.out?.close() } catch (_: Exception) {}
            session.out = null
        }
        synchronized(blobDownloads) { blobDownloads.remove(session.token) }
    }

    private fun failBlobDownload(session: BlobDownloadSession, reason: String) {
        if (session.done) return
        closeBlobSession(session)
        session.tempFile.delete()
        downloadFailedToast(session.fileName, reason)
    }

    private fun finishBlobDownload(session: BlobDownloadSession) {
        if (session.done) return
        closeBlobSession(session)
        Thread {
            val name = sanitizeFileName(session.fileName).ifBlank { "download.bin" }
            val saved = try {
                session.tempFile.inputStream().use { input ->
                    saveToDownloads(
                        name, resolveDownloadMime(name, session.mimeType)
                    ) { out -> input.copyTo(out) }
                }
            } catch (_: Exception) {
                null
            }
            session.tempFile.delete()
            if (saved != null) downloadSavedToast(saved)
            else downloadFailedToast(name, "gagal disimpan ke folder Download")
        }.start()
    }

    /** Simpan streaming ke folder Download publik (cara Takome
     *  AndroidDownloads). Android 10+ lewat MediaStore IS_PENDING lalu
     *  diterbitkan; nama akhir dibaca balik karena sistem bisa
     *  menambahkan nomor bila nama sudah ada. Versi lama: folder publik
     *  bila izin ada, selain itu folder unduhan aplikasi. */
    private fun saveToDownloads(
        rawName: String, mime: String, writer: (java.io.OutputStream) -> Unit
    ): String? {
        val name = sanitizeFileName(rawName).ifBlank { "download.bin" }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            var uri: Uri? = null
            try {
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, name)
                    put(MediaStore.Downloads.MIME_TYPE, mime)
                    put(
                        MediaStore.Downloads.RELATIVE_PATH,
                        Environment.DIRECTORY_DOWNLOADS + "/"
                    )
                    put(MediaStore.Downloads.IS_PENDING, 1)
                }
                val collection = MediaStore.Downloads.getContentUri(
                    MediaStore.VOLUME_EXTERNAL_PRIMARY
                )
                uri = contentResolver.insert(collection, values) ?: return null
                contentResolver.openOutputStream(uri, "w")?.use(writer)
                    ?: return null
                val published = contentResolver.update(
                    uri, ContentValues().apply {
                        put(MediaStore.Downloads.IS_PENDING, 0)
                    }, null, null
                )
                if (published <= 0) return null
                val actual = try {
                    contentResolver.query(
                        uri, arrayOf(OpenableColumns.DISPLAY_NAME),
                        null, null, null
                    )?.use { cursor ->
                        if (cursor.moveToFirst()) cursor.getString(0) else null
                    }
                } catch (_: Exception) {
                    null
                }
                return actual?.takeIf { it.isNotBlank() } ?: name
            } catch (_: Exception) {
                uri?.let {
                    try { contentResolver.delete(it, null, null) }
                    catch (_: Exception) {}
                }
                return null
            }
        }
        val publicDir = Environment.getExternalStoragePublicDirectory(
            Environment.DIRECTORY_DOWNLOADS
        )
        val appDir = getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
        for (dir in listOf(publicDir, appDir)) {
            try {
                if (dir == null) continue
                dir.mkdirs()
                val ext = name.substringAfterLast('.', "")
                var target = File(dir, name)
                var n = 1
                while (!target.createNewFile()) {
                    val base = name.substringBeforeLast('.')
                    val suffix = if (ext.isNotBlank()) ".$ext" else ""
                    target = File(dir, "$base ($n)$suffix")
                    n++
                }
                try {
                    FileOutputStream(target).use(writer)
                } catch (e: Exception) {
                    target.delete()
                    throw e
                }
                return target.name
            } catch (_: Exception) {
            }
        }
        return null
    }

    private fun profileCookieManager(tab: TabState): CookieManager? =
        if (multiProfileSupported) {
            if (tab.profileName.isBlank()) tab.profileName = "tab_${tab.id}"
            ProfileStore.getInstance()
                .getOrCreateProfile(tab.profileName).cookieManager
        } else null

    // ---------- Panel cookie tab ini (tombolnya di header) ----------
    private fun showCookiePanel() {
        val card = currentCard() ?: return
        val tab = currentTab() ?: return
        val frame = browserFrame ?: return
        cookiePanel?.let { frame.removeView(it) }

        val wv = webViews[tab.id]
        val url = wv?.url?.takeIf { it.startsWith("http") } ?: tab.url
        val header = if (url.startsWith("http")) {
            cookieManagerFor(tab)?.getCookie(url)?.trim().orEmpty()
        } else ""
        val pairs = parseCookieHeader(header)

        val overlay = FrameLayout(this).apply {
            setBackgroundColor(Color.argb(150, 0, 0, 0))
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            setOnClickListener { closeCookiePanel() }
        }
        val sheet = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = clayCard(28)
            elevation = dpF(14f)
            setPadding(dp(18), dp(16), dp(18), dp(18))
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM
            ).apply {
                marginStart = dp(10)
                marginEnd = dp(10)
                bottomMargin = dp(10)
            }
            isClickable = true
            setOnClickListener { /* tahan klik supaya panel tidak tertutup */ }
        }

        val head = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val headTitles = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        headTitles.addView(label("Cookie tab ini", 19f, textMain, bold = true))
        headTitles.addView(label(
            "${card.name} · ${hostOf(url).ifBlank { "belum ada situs" }} · ${pairs.size} cookie",
            12f, textMuted
        ).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(3) }
        })
        head.addView(headTitles)
        head.addView(smallTileButton("✕", "Tutup panel cookie") { closeCookiePanel() })
        sheet.addView(head)

        sheet.addView(label(
            "Cookie header adalah kunci login. Jangan dibagikan ke siapa pun.",
            12f, warning
        ).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(12) }
        })

        val listScroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(240)
            ).apply { topMargin = dp(12) }
        }
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        if (pairs.isEmpty()) {
            list.addView(label(
                if (url.startsWith("http")) {
                    "Belum ada cookie untuk situs ini di card tersebut."
                } else {
                    "Buka situs dulu, lalu tekan tombol cookie lagi."
                },
                14f, textMuted
            ).apply { setPadding(dp(4), dp(16), dp(4), dp(16)) })
        } else {
            for ((name, value) in pairs) {
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    background = GradientDrawable(
                        GradientDrawable.Orientation.TL_BR,
                        intArrayOf(surfaceRaised, surface)
                    ).apply {
                        cornerRadius = dpF(16f)
                        setStroke(dp(1), Color.argb(34, 255, 255, 255))
                    }
                    elevation = dpF(4f)
                    setPadding(dp(14), dp(12), dp(14), dp(12))
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = dp(8) }
                    isClickable = true
                    isFocusable = true
                }
                val nameRow = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                nameRow.addView(label(name, 14f, textMain, bold = true).apply {
                    layoutParams = LinearLayout.LayoutParams(
                        0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
                    )
                })
                val chevron = label("⌄", 17f, textMain)
                nameRow.addView(chevron)
                row.addView(nameRow)
                val valueView = label(value, 12f, textMuted).apply {
                    setTextIsSelectable(true)
                    visibility = View.GONE
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = dp(8) }
                }
                row.addView(valueView)
                val actions = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = dp(10) }
                }
                actions.addView(pillButton("✎ Edit") {
                    showEditCookieDialog(card, tab, url, name, value)
                }.apply {
                    textSize = 12f
                    setPadding(dp(14), dp(8), dp(14), dp(8))
                    layoutParams = LinearLayout.LayoutParams(
                        0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
                    ).apply { marginEnd = dp(8) }
                })
                actions.addView(pillButton("🗑 Hapus") {
                    confirmDeleteCookie(card, tab, url, name)
                }.apply {
                    textSize = 12f
                    setPadding(dp(14), dp(8), dp(14), dp(8))
                    layoutParams = LinearLayout.LayoutParams(
                        0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
                    )
                })
                row.addView(actions)
                row.setOnClickListener {
                    val show = valueView.visibility != View.VISIBLE
                    valueView.visibility = if (show) View.VISIBLE else View.GONE
                    chevron.text = if (show) "⌃" else "⌄"
                }
                list.addView(row)
            }
        }
        listScroll.addView(list)
        sheet.addView(listScroll)

        sheet.addView(pillButton("Salin cookie header") {
            if (header.isBlank()) {
                Toast.makeText(this, "Belum ada cookie header untuk disalin.", Toast.LENGTH_SHORT)
                    .show()
            } else {
                val clipboard =
                    getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText("Cookie header", header))
                Toast.makeText(
                    this,
                    "Cookie header tersalin. Jangan dibagikan.",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }.apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(14) }
        })

        sheet.addView(pillButton("↻ Muat ulang halaman") {
            closeCookiePanel()
            wv?.reload()
            Toast.makeText(this, "Halaman dimuat ulang.", Toast.LENGTH_SHORT).show()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10) }
        })
        if (pairs.isNotEmpty()) {
            sheet.addView(pillButton("🗑 Hapus semua cookie situs ini") {
                confirmDeleteAllCookies(card, tab, url, pairs.map { it.first })
            }.apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(10) }
            })
        }

        overlay.addView(sheet)
        cookiePanel = overlay
        frame.addView(overlay)
    }

    private fun cookieManagerFor(tab: TabState): CookieManager? =
        profileCookieManager(tab) ?: CookieManager.getInstance()

    private fun showEditCookieDialog(
        card: CardState, tab: TabState, url: String,
        oldName: String, oldValue: String
    ) {
        val pad = dp(20)
        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, dp(8), pad, 0)
        }
        form.addView(label("Nama cookie", 12f, textMuted, bold = true))
        val nameInput = EditText(this).apply {
            setText(oldName)
            setSingleLine(true)
            setTextColor(textMain)
            hint = "nama_cookie"
        }
        form.addView(nameInput)
        form.addView(label("Nilai cookie", 12f, textMuted, bold = true).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(12) }
        })
        val valueInput = EditText(this).apply {
            setText(oldValue)
            setTextColor(textMain)
            hint = "nilai cookie"
            minLines = 2
            maxLines = 6
        }
        form.addView(valueInput)
        form.addView(label(
            "Disimpan untuk seluruh situs ini (Path=/) selama 1 tahun. " +
                "Tekan Muat ulang halaman di panel untuk menerapkan ke situs.",
            11f, textMuted
        ).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10) }
        })
        val dialog = AlertDialog.Builder(this)
            .setTitle("Edit cookie")
            .setView(form)
            .setPositiveButton("Simpan", null)
            .setNegativeButton("Batal", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val name = nameInput.text.toString().trim()
                val value = valueInput.text.toString()
                val validName = name.isNotEmpty() &&
                    name.all {
                        it.isLetterOrDigit() ||
                            it in setOf('!', '#', '$', '%', '&', '\'', '*', '+', '-', '.', '^', '_', '`', '|', '~')
                    }
                when {
                    !validName -> Toast.makeText(
                        this,
                        "Nama cookie tidak boleh kosong dan tidak boleh " +
                            "mengandung spasi, ; atau =.",
                        Toast.LENGTH_LONG
                    ).show()
                    value.any { it == ';' || it.code < 32 } -> Toast.makeText(
                        this,
                        "Nilai cookie tidak boleh mengandung ; atau baris baru.",
                        Toast.LENGTH_LONG
                    ).show()
                    else -> {
                        val cm = cookieManagerFor(tab)
                        if (cm == null || !url.startsWith("http")) {
                            Toast.makeText(
                                this, "Cookie tidak bisa disimpan di tab ini.",
                                Toast.LENGTH_LONG
                            ).show()
                        } else {
                            if (name != oldName) deleteCookieEverywhere(cm, url, oldName)
                            cm.setCookie(
                                url,
                                "$name=$value; Path=/; Max-Age=31536000"
                            )
                            cm.flush()
                            dialog.dismiss()
                            Toast.makeText(
                                this, "Cookie $name tersimpan.",
                                Toast.LENGTH_SHORT
                            ).show()
                            showCookiePanel()
                        }
                    }
                }
            }
        }
        dialog.show()
    }

    private fun confirmDeleteCookie(
        card: CardState, tab: TabState, url: String, name: String
    ) {
        AlertDialog.Builder(this)
            .setTitle("Hapus cookie?")
            .setMessage(
                "Cookie '$name' untuk ${hostOf(url)} akan dihapus dari " +
                    "tab ini di card ${card.name}. Situs bisa meminta login lagi."
            )
            .setPositiveButton("Hapus") { _, _ ->
                val cm = cookieManagerFor(tab)
                if (cm != null) {
                    deleteCookieEverywhere(cm, url, name)
                    cm.flush()
                }
                Toast.makeText(this, "Cookie $name dihapus.", Toast.LENGTH_SHORT).show()
                showCookiePanel()
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun confirmDeleteAllCookies(
        card: CardState, tab: TabState, url: String, names: List<String>
    ) {
        AlertDialog.Builder(this)
            .setTitle("Hapus semua cookie situs ini?")
            .setMessage(
                "${names.size} cookie untuk ${hostOf(url)} akan dihapus dari " +
                    "tab ini di card ${card.name}. Situs bisa meminta login lagi."
            )
            .setPositiveButton("Hapus semua") { _, _ ->
                val cm = cookieManagerFor(tab)
                if (cm != null) {
                    for (name in names) deleteCookieEverywhere(cm, url, name)
                    cm.flush()
                }
                Toast.makeText(
                    this,
                    "${names.size} cookie ${hostOf(url)} dihapus.",
                    Toast.LENGTH_SHORT
                ).show()
                showCookiePanel()
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    /** Hapus cookie di semua varian domain/path yang masuk akal.
     *  getCookie tidak memberi atribut domain/path asli cookie, jadi
     *  kedaluwarsa ditulis untuk host + domain induk dan path "/"
     *  + path halaman saat ini beserta induknya. */
    private fun deleteCookieEverywhere(cm: CookieManager, url: String, name: String) {
        val host = hostOf(url)
        if (host.isBlank()) return
        val labels = host.split(".")
        val domains = mutableListOf<String?>(null, host, ".$host")
        for (i in 1 until labels.size - 1) {
            val parent = labels.drop(i).joinToString(".")
            domains += parent
            domains += ".$parent"
        }
        val currentPath = try {
            URI(url).path?.takeIf { it.isNotBlank() } ?: "/"
        } catch (_: Exception) {
            "/"
        }
        val paths = mutableSetOf("/", currentPath)
        var p = currentPath
        while (p.length > 1) {
            p = p.substringBeforeLast('/', "")
            if (p.isBlank()) break
            paths += p
            paths += "$p/"
        }
        for (domain in domains) {
            for (path in paths) {
                for (secure in listOf("", "; Secure")) {
                    val domainAttr = if (domain == null) "" else "; Domain=$domain"
                    cm.setCookie(
                        url,
                        "$name=; Max-Age=0; " +
                            "Expires=Thu, 01 Jan 1970 00:00:00 GMT; " +
                            "Path=$path$domainAttr$secure"
                    )
                }
            }
        }
    }

    // ---------- Perisai biru Muse: jalan pintas kartu izin ----------
    // Perisai selalu tampil (redup bila tidak ada kartu) di layar awal dan
    // di semua card, supaya pengaturan auto-approval bisa dibuka kapan pun
    // dan kartu izin dari akun lain tetap kelihatan. Semua tab muse.ai di
    // semua card dipindai, bukan hanya tab yang sedang dibuka.
    // Menekan pilihan di panel menekan tombol asli di kartu itu.
    // Auto-approval hanya bila pemilik menyalakannya di panel.

    private fun startApprovalPolling() {
        // Navigasi/buka tab: mode cepat sesaat, lalu melambat sendiri.
        approvalFastUntil = System.currentTimeMillis() + 30000L
        approvalHandler.removeCallbacks(approvalPoll)
        tabReaperHandler.removeCallbacks(tabReaper)
        approvalHandler.postDelayed(approvalPoll, 800)
    }

    private fun isMuseUrl(url: String): Boolean {
        val host = hostOf(url)
        // muse.ai dapat redirect ke agent.meta.ai (domain aplikasi Muse
        // yang sama, dipakai juga link konektor). Pemindai lama hanya
        // mengakui muse.ai, jadi tab yang sudah redirect tidak pernah
        // dipindai dan kartu izinnya tidak tertekan otomatis.
        return host == "muse.ai" || host.endsWith(".muse.ai") ||
            host == "agent.meta.ai" || host.endsWith(".agent.meta.ai")
    }

    // Parkir WebView muse.ai yang tidak sedang dibuka di lapisan penuh
    // layar di belakang konten utama (transparan, tidak bisa disentuh),
    // supaya JavaScript halamannya tetap hidup dan bisa dipindai/diklik.
    private fun addGlobalApprovalOverlays() {
        val holder = FrameLayout(this).apply {
            isClickable = false
            isFocusable = false
            isFocusableInTouchMode = false
            descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }
        hiddenWebHolder = holder
        for (card in cards) {
            for (tab in card.tabs) {
                if (tab.id == currentTabId) continue
                val wv = webViews[tab.id] ?: continue
                // Tab Muse diparkir untuk pemindaian kartu izin; tab
                // YouTube diparkir (tetap terlihat bagi halaman, alpha 0)
                // supaya video/musiknya tidak pause saat pindah tab.
                if (!isMuseUrl(wv.url ?: "") && !isMuseUrl(tab.url) &&
                    !isYouTubeUrl(wv.url ?: tab.url) &&
                    !isSpotifyUrl(wv.url ?: tab.url)
                ) continue
                (wv.parent as? ViewGroup)?.removeView(wv)
                wv.clearFocus()
                wv.alpha = 0f
                wv.isClickable = false
                wv.isFocusable = false
                wv.isFocusableInTouchMode = false
                holder.addView(
                    wv,
                    FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                )
            }
        }
        root.addView(holder, 0)
        // Shield melayang lama dihapus: shield sekarang tetap di bar
        // atas header (dan dashboard), tidak geser kena keyboard.
        updateShieldVisibility()
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun addFloatingShieldButton(frame: FrameLayout) {
        val container = FrameLayout(this).apply {
            contentDescription = "Kartu izin Muse dan pengaturan auto-approval"
            isFocusable = false
            isFocusableInTouchMode = false
            visibility = View.VISIBLE
            alpha = 0.55f
            layoutParams = FrameLayout.LayoutParams(dp(32), dp(36)).apply {
                gravity = Gravity.BOTTOM or Gravity.END
                marginEnd = dp(10)
                bottomMargin = dp(96)
            }
        }
        val shield = object : View(this) {
            private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#0082FB")
                style = Paint.Style.FILL
            }
            private val check = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                style = Paint.Style.STROKE
                strokeWidth = dpF(3.2f)
                strokeCap = Paint.Cap.ROUND
                strokeJoin = Paint.Join.ROUND
            }
            override fun onDraw(canvas: Canvas) {
                super.onDraw(canvas)
                val w = width.toFloat()
                val h = height.toFloat()
                val path = Path().apply {
                    moveTo(w * 0.5f, h * 0.04f)
                    lineTo(w * 0.9f, h * 0.18f)
                    lineTo(w * 0.9f, h * 0.48f)
                    cubicTo(w * 0.9f, h * 0.72f, w * 0.72f, h * 0.88f, w * 0.5f, h * 0.97f)
                    cubicTo(w * 0.28f, h * 0.88f, w * 0.1f, h * 0.72f, w * 0.1f, h * 0.48f)
                    lineTo(w * 0.1f, h * 0.18f)
                    close()
                }
                canvas.drawPath(path, fill)
                val tick = Path().apply {
                    moveTo(w * 0.31f, h * 0.5f)
                    lineTo(w * 0.45f, h * 0.64f)
                    lineTo(w * 0.71f, h * 0.35f)
                }
                canvas.drawPath(tick, check)
            }
        }.apply {
            layoutParams = FrameLayout.LayoutParams(dp(23), dp(27)).apply {
                gravity = Gravity.CENTER
            }
            elevation = dpF(10f)
        }
        container.addView(shield)
        val badge = label("1", 9f, Color.WHITE, bold = true).apply {
            visibility = View.GONE
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#FF5A4E"))
                setStroke(dp(2), bg)
            }
            layoutParams = FrameLayout.LayoutParams(dp(16), dp(16)).apply {
                gravity = Gravity.TOP or Gravity.END
            }
        }
        container.addView(badge)
        shieldBadge = badge
        shieldButton = container

        var downRawX = 0f
        var downRawY = 0f
        var startX = 0f
        var startY = 0f
        var moved = false
        container.setOnTouchListener { view, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = event.rawX
                    downRawY = event.rawY
                    startX = view.x
                    startY = view.y
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - downRawX
                    val dy = event.rawY - downRawY
                    if (abs(dx) > dpF(8f) || abs(dy) > dpF(8f)) moved = true
                    if (moved) {
                        val parent = view.parent as? View
                        val maxX = ((parent?.width ?: view.width) - view.width).toFloat()
                        val maxY = ((parent?.height ?: view.height) - view.height).toFloat()
                        view.x = (startX + dx).coerceIn(0f, maxX.coerceAtLeast(0f))
                        view.y = (startY + dy).coerceIn(0f, maxY.coerceAtLeast(0f))
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved) showApprovalPanel()
                    true
                }
                else -> false
            }
        }
        frame.addView(container)
    }

    private fun approvalScanScript(): String = """
        (function(){
          function txt(e){
            return (e.getAttribute('aria-label')||e.innerText||e.textContent||e.title||'')
              .replace(/\s+/g,' ').trim();
          }
          function shown(e){
            // Jangan wajibkan rect > 0: kartu bisa di luar layar / WebView
            // diparkir. Cukup pastikan tidak display:none / hidden.
            try {
              var st=getComputedStyle(e);
              if(st.display==='none'||st.visibility==='hidden') return false;
            } catch(err) {}
            return true;
          }
          function deepAll(root, selector, out){
            out=out||[];
            try {
              var found=root.querySelectorAll(selector);
              for(var i=0;i<found.length;i++) out.push(found[i]);
              var all=root.querySelectorAll('*');
              for(var j=0;j<all.length;j++){
                if(all[j].shadowRoot) deepAll(all[j].shadowRoot, selector, out);
              }
            } catch(err) {}
            return out;
          }
          function buttons(card){
            return deepAll(card,'button,[role="button"]').filter(shown);
          }
          function classify(label){
            var t=label.toLowerCase();
            if(/don't allow|do not allow|deny|tolak|jangan izinkan|tidak izinkan/.test(t)) return 'deny';
            var wider=/all websites|all web|any website|every website|all actions|all connectors|semua situs|semua akses|semua tindakan|semua konektor/.test(t);
            if(/always|selalu/.test(t)) return wider?'wider':'always';
            if(/allow once|approve once|izinkan sekali|setujui sekali|allow|izinkan|setujui|approve/.test(t)) return 'once';
            return 'other';
          }
          function isCheckout(t){
            var x=t.toLowerCase();
            // Ketat: kata payment/pembayaran saja tidak cukup (kartu izin
            // konektor seperti GitHub push bisa menyebutnya di teks scope
            // dan dulu ikut tersaring sebagai kartu pembayaran).
            if(/checkout|pay now|place order|complete purchase|bayar sekarang|beli sekarang|selesaikan pembayaran|konfirmasi pembayaran/.test(x)) return true;
            return /(payment|pembayaran|purchase|belanja)/.test(x) &&
              /(total|rp\s?[0-9]|\$\s?[0-9]|€\s?[0-9]|£\s?[0-9])/.test(x);
          }
          function findCards(){
            function completed(card){
              var t=txt(card).toLowerCase();
              return /(telah disetujui|sudah disetujui|disetujui sekali|permintaan dikonfirmasi|telah dikonfirmasi|tidak dikonfirmasi|approved|request confirmed)/.test(t);
            }
            var cards=deepAll(document,'[data-testid="hatch-inline-approval-card"]')
              .filter(shown).filter(function(c){return !completed(c);});
            if(!cards.length){
              var all=deepAll(document,'div,section,article,li,form,[role="dialog"],[role="alertdialog"]')
                .filter(shown);
              cards=all.filter(function(e){
                var t=txt(e).toLowerCase();
                if(t.length>6000) return false;
                var kinds=buttons(e).map(function(b){return classify(txt(b));});
                return kinds.indexOf('deny')>=0 &&
                  (kinds.indexOf('once')>=0||kinds.indexOf('always')>=0) &&
                  /(approval|permission|allow|access|izin|persetujuan|akses|website|situs|setujui)/.test(t);
              });
              cards=cards.filter(function(e){
                return !cards.some(function(o){return o!==e&&e.contains(o);});
              });
            }
            return cards;
          }
          var cards=findCards();
          window.__cbApprovalCards=cards;
          window.__cbApprovalClassify=classify;
          window.__cbFindApprovalCards=findCards;
          window.__cbApprovalButtons=buttons;
          window.__cbApprovalTxt=txt;
          return JSON.stringify(cards.map(function(card,i){
            var kinds=buttons(card).map(function(b){return classify(txt(b));});
            var t=txt(card);
            var review=buttons(card).some(function(b){
              return /tinjau|review|lihat detail|detail/.test(txt(b).toLowerCase());
            });
            return {index:i,title:t.slice(0,220),
              checkout:isCheckout(t),
              once:kinds.indexOf('once')>=0,
              always:kinds.indexOf('always')>=0,
              deny:kinds.indexOf('deny')>=0,
              // Tinjau hanya bila tombol Tinjau benar-benar ada.
              // Dulu kartu tanpa tombol (mis. sisa overlay sesudah
              // diizinkan) ikut dianggap perlu Tinjau, jadi pemindai
              // terus membuka/menggulir kartu yang sudah selesai.
              review:review && kinds.indexOf('once')<0 && kinds.indexOf('always')<0};
          }));
        })()
    """.trimIndent()

    // Enter di kolom ketikan Muse = garis baru, bukan langsung kirim.
    // Kirim tetap lewat tombol kirim di halaman.
    private fun injectEnterNewline(wv: WebView) {
        val script = """
            (function(){
              if(window.__cbEnterNewline) return 'already';
              window.__cbEnterNewline = true;
              document.addEventListener('keydown', function(e){
                if(e.key !== 'Enter' || e.shiftKey || e.ctrlKey || e.metaKey ||
                   e.altKey || e.isComposing) return;
                var t = e.target;
                var ed = t && t.closest ?
                  t.closest('textarea,[contenteditable="true"],[role="textbox"]') : null;
                if(!ed) return;
                e.preventDefault();
                e.stopPropagation();
                e.stopImmediatePropagation();
                if(ed.tagName === 'TEXTAREA' || ed.tagName === 'INPUT'){
                  var start = ed.selectionStart || ed.value.length;
                  var end = ed.selectionEnd || start;
                  ed.setRangeText('\n', start, end, 'end');
                  ed.dispatchEvent(new InputEvent('input',
                    {bubbles:true, inputType:'insertLineBreak'}));
                } else {
                  document.execCommand('insertParagraph');
                }
              }, true);
              return 'injected';
            })()
        """.trimIndent()
        wv.evaluateJavascript(script, null)
    }

    /** Jaga halaman Muse tetap mengira dirinya terlihat, termasuk saat
     *  tabnya diparkir di latar (alpha 0 di belakang konten utama).
     *  Tanpa ini SPA Muse menunda render/pembaruan kartu izin sampai
     *  tab/pratinjaunya dibuka pemilik — pengamatan king 2026-12-25:
     *  auto-approval baru jalan saat kartunya di pratinjau. Dengan ini
     *  kartu yang baru muncul di tab latar pun terdeteksi pemindai
     *  berkala dan tertekan otomatis tanpa pratinjau. */
    private fun injectMuseKeepAlive(wv: WebView) {
        val script = """
            (function(){
              if(window.__cbMuseKeepAlive) return 'already';
              window.__cbMuseKeepAlive = true;
              try {
                Object.defineProperty(document, 'hidden',
                  {configurable:true, get:function(){ return false; }});
              } catch(e) {}
              try {
                Object.defineProperty(document, 'visibilityState',
                  {configurable:true, get:function(){ return 'visible'; }});
              } catch(e) {}
              try {
                Object.defineProperty(document, 'hasFocus',
                  {configurable:true, value:function(){ return true; }});
              } catch(e) {}
              window.addEventListener('visibilitychange', function(e){
                e.stopPropagation(); e.stopImmediatePropagation();
              }, true);
              document.addEventListener('visibilitychange', function(e){
                e.stopPropagation(); e.stopImmediatePropagation();
              }, true);
              return 'injected';
            })()
        """.trimIndent()
        wv.evaluateJavascript(script, null)
    }

    // Coba kenali avatar profil Muse di halaman akun ini. Bila pemilik
    // sudah memilih avatar manual, hasil deteksi tidak menimpanya.
    // Cara lama terlalu ketat (wajib kata "avatar" + unduh tanpa sesi),
    // jadi avatar tidak pernah muncul di dashboard. Sekarang: kandidat
    // gambar persegi kecil di area header dinilai longgar, digambar ke
    // canvas di halaman itu sendiri (membawa sesi login), dan hasilnya
    // dikirim sebagai data URL. Bila canvas ditolak (CORS), unduh ulang
    // dengan cookie + user-agent WebView.
    private fun maybeDetectAvatar(card: CardState, tab: TabState, wv: WebView) {
        if (card.avatarManual) return
        val now = System.currentTimeMillis()
        if (now - (lastAvatarCheckAt[tab.id] ?: 0L) < 30000) return
        lastAvatarCheckAt[tab.id] = now
        val script = """
            (function(){
              var best = null, bestScore = 0;
              function consider(img, src, r, hint){
                if(!src) return;
                if(r.width < 18 || r.width > 180 || r.height < 18 || r.height > 180) return;
                if(Math.abs(r.width - r.height) > 16) return;
                var score = 0;
                if(/avatar|headshot/.test(hint)) score += 5;
                if(/profile|profil|account|akun/.test(hint)) score += 3;
                if(r.top >= 0 && r.top < 260) score += 3;
                // Avatar akun biasanya di tengah atas header chat.
                var cx = r.left + r.width / 2;
                if(Math.abs(cx - window.innerWidth / 2) < 90 && r.top < 200) score += 3;
                try {
                  var br = getComputedStyle(img).borderRadius || '';
                  if(br.indexOf('50%') >= 0 || parseFloat(br) >= r.width / 2 - 2) score += 2;
                } catch(e) {}
                if(img.naturalWidth >= 48) score += 1;
                if(score > bestScore){ bestScore = score; best = {img: img, src: src}; }
              }
              Array.prototype.slice.call(document.images || []).forEach(function(img){
                var src = img.currentSrc || img.src || '';
                var hint = ((img.alt || '') + ' ' + (img.className || '') + ' ' +
                  (img.getAttribute('aria-label') || '') + ' ' + src).toLowerCase();
                var parent = img.closest ? img.closest('header,nav,button,a,[role=button]') : null;
                if(parent) hint += ' ' + ((parent.getAttribute('aria-label') || '') + ' ' +
                  (parent.className || '')).toLowerCase();
                consider(img, src, img.getBoundingClientRect(), hint);
              });
              if(!best || bestScore < 4) return '';
              var out = {src: best.src, data: ''};
              try {
                var c = document.createElement('canvas');
                c.width = 256; c.height = 256;
                var ctx = c.getContext('2d');
                var iw = best.img.naturalWidth || 256, ih = best.img.naturalHeight || 256;
                var side = Math.min(iw, ih);
                ctx.drawImage(best.img, (iw - side) / 2, (ih - side) / 2, side, side, 0, 0, 256, 256);
                out.data = c.toDataURL('image/png');
              } catch(e) { out.data = ''; }
              return JSON.stringify(out);
            })()
        """.trimIndent()
        wv.evaluateJavascript(script) { result ->
            try {
                val inner = JSONObject("{\"v\":$result}").optString("v")
                if (inner.isBlank()) return@evaluateJavascript
                val obj = JSONObject(inner)
                val src = obj.optString("src")
                val data = obj.optString("data")
                if (src.isNotBlank() && src == card.avatarSource &&
                    card.avatarPath.isNotBlank()
                ) return@evaluateJavascript
                Thread {
                    var bmp: Bitmap? = null
                    if (data.startsWith("data:image")) {
                        try {
                            val bytes = Base64.decode(
                                data.substringAfter(","), Base64.DEFAULT
                            )
                            bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                        } catch (_: Exception) {}
                    }
                    if (bmp == null && src.startsWith("https://")) {
                        try {
                            val conn = URL(src).openConnection() as HttpURLConnection
                            conn.connectTimeout = 8000
                            conn.readTimeout = 8000
                            conn.setRequestProperty(
                                "User-Agent", wv.settings.userAgentString ?: ""
                            )
                            profileCookieManager(tab)?.getCookie(src)?.let {
                                conn.setRequestProperty("Cookie", it)
                            }
                            conn.inputStream.use {
                                bmp = BitmapFactory.decodeStream(it)
                            }
                        } catch (_: Exception) {}
                    }
                    val found = bmp ?: return@Thread
                    runOnUiThread {
                        if (!card.avatarManual && saveAvatarBitmap(card, found)) {
                            card.avatarSource = src
                            saveState(durable = true)
                            // Dashboard/header langsung memakai avatar baru.
                            refreshCurrentUi()
                        }
                    }
                }.start()
            } catch (_: Exception) {
                // Avatar gagal dikenali; ikon M tetap dipakai.
            }
        }
    }

    private fun pollApprovalCards() {
        // Hanya tab Muse yang masih hidup; tab nonaktif >30 dtk sudah
        // dimatikan reaper dan tidak dihidupkan lagi di sini.
        // Pindai semua tab muse.ai di semua card/akun, bukan hanya tab
        // yang sedang dibuka. Inilah yang membuat ikon approval dan
        // auto-approval tetap bekerja saat membuka akun lain.
        val targets = mutableListOf<Triple<CardState, TabState, WebView>>()
        for (card in cards) {
            for (tab in card.tabs) {
                val wv = webViews[tab.id] ?: continue
                if (isMuseUrl(wv.url ?: "") || isMuseUrl(tab.url)) {
                    targets += Triple(card, tab, wv)
                }
            }
        }
        val targetIds = targets.map { it.second.id }.toSet()
        approvalsByTab.keys.retainAll(targetIds)
        if (targets.isEmpty()) {
            if (pendingApprovals.isNotEmpty()) {
                pendingApprovals = emptyList()
                updateShieldVisibility()
            }
            return
        }
        for ((card, tab, wv) in targets) {
            // Skrip penjaga cukup dipasang ulang tiap 60 dtk per tab
            // (halaman SPA tidak memuat ulang dokumen), bukan tiap poll.
            val nowMs = System.currentTimeMillis()
            if (nowMs - (approvalInjectedAt[tab.id] ?: 0L) > 60000L) {
                approvalInjectedAt[tab.id] = nowMs
                injectEnterNewline(wv)
                injectMuseKeepAlive(wv)
            }
            maybeDetectAvatar(card, tab, wv)
            wv.evaluateJavascript(
                "(function(){var t=(document.body?document.body.innerText:'')" +
                ".toLowerCase();return /menyiapkan upload|mengunggah|" +
                "uploading|sedang mengirim|sending/.test(t)?'busy':'ok';})()"
            ) { r ->
                if (r?.contains("busy") == true) {
                    busyTabsUntil[tab.id] =
                        System.currentTimeMillis() + 3 * 60 * 1000L
                    lastTabActiveAt[tab.id] = System.currentTimeMillis()
                }
            }
            wv.evaluateJavascript(approvalScanScript()) { result ->
                try {
                    if (result.isNullOrBlank() || result == "null") return@evaluateJavascript
                    val inner = JSONObject("{\"v\":$result}").optString("v")
                    val arr = JSONArray(inner)
                    val found = mutableListOf<ApprovalCard>()
                    for (i in 0 until arr.length()) {
                        val o = arr.getJSONObject(i)
                        found += ApprovalCard(
                            index = o.optInt("index", i),
                            title = o.optString("title"),
                            checkout = o.optBoolean("checkout"),
                            hasAllowOnce = o.optBoolean("once"),
                            hasScopedAlways = o.optBoolean("always"),
                            hasDeny = o.optBoolean("deny"),
                            needsReview = o.optBoolean("review"),
                            cardId = card.id,
                            cardName = card.name,
                            tabId = tab.id
                        )
                    }
                    val nowPoll = System.currentTimeMillis()
                    pruneDoneApprovals(nowPoll)
                    val actionable = found.filter {
                        approvalCardKey(it.tabId, it.title) !in doneApprovals
                    }
                    approvalsByTab[tab.id] = actionable
                    if (actionable.isNotEmpty()) {
                        // Cepat hanya selama kartu belum selesai;
                        // jangan perpanjang terus oleh kartu selesai.
                        approvalFastUntil = nowPoll + 15000L
                    }
                    // Kartu dari tab yang sedang dibuka didahulukan.
                    pendingApprovals = approvalsByTab.values.flatten()
                        .sortedBy { if (it.tabId == currentTabId) 0 else 1 }
                    updateShieldVisibility()
                    maybeAutoApprove()
                } catch (_: Exception) {
                    // Halaman sedang berpindah; pemindaian berikutnya mencoba lagi.
                }
            }
        }
    }

    // ---------- Auto-approval pilihan pemilik + catatan log ----------
    private fun autoPrefs() = getSharedPreferences("card_browser", Context.MODE_PRIVATE)

    /**
     * Preset pemilik v5 (sekali jalan, penanda baru): auto-approval
     * SELALU IZINKAN tanpa batas waktu, dengan cadangan SETUJUI
     * SEKALI untuk kartu izin yang tidak punya tombol
     * selalu-izinkan (mis. kartu izin GitHub yang cuma punya
     * "Setujui sekali / Tolak" — tanpa cadangan kartu seperti itu
     * nyangkut menunggu, kejadian nyata 2026-12-25). Penanda v5
     * sengaja baru supaya instalasi lama yang cadangannya mati
     * (preset v3 / centang terlepas) ikut diperbaiki sekali saat
     * update, tanpa pemilik utak-atik panel. Kunci v2-v4 ditandai
     * selesai supaya preset lama tidak bisa menimpa. Kartu
     * pembayaran tetap manual. Sesudah migrasi ini, pilihan
     * pemilik di panel dihormati apa adanya.
     */
    private fun migrateAutoPresetV5() {
        val prefs = autoPrefs()
        if (prefs.getBoolean("auto_preset_v5", false)) return
        prefs.edit()
            .putLong("auto_until", Long.MAX_VALUE)
            .putBoolean("auto_always", true)
            .putBoolean("auto_once", true)
            .putBoolean("auto_checkout", false)
            .putBoolean("auto_preset_v2", true)
            .putBoolean("auto_preset_v3", true)
            .putBoolean("auto_preset_v4", true)
            .putBoolean("auto_preset_v5", true)
            .commit()
    }

    /** Preset v6 (sekali jalan saat update ke 0.2.5): tegaskan lagi
     *  auto-approval aktif terus + selalu izinkan + cadangan setujui
     *  sekali, kartu pembayaran tetap manual. Tes nyata 2026-12-25:
     *  kartu GitHub push (hanya Setujui sekali/Tolak) tidak tertekan
     *  otomatis di APK lama. Sesudah migrasi ini pilihan pemilik di
     *  panel dihormati apa adanya. */
    private fun migrateAutoPresetV6() {
        val prefs = autoPrefs()
        if (prefs.getBoolean("auto_preset_v6", false)) return
        prefs.edit()
            .putLong("auto_until", Long.MAX_VALUE)
            .putBoolean("auto_always", true)
            .putBoolean("auto_once", true)
            .putBoolean("auto_checkout", false)
            .putBoolean("auto_preset_v6", true)
            .commit()
    }

    private fun autoLog(kind: String, title: String) {
        val prefs = autoPrefs()
        val arr = try { JSONArray(prefs.getString("auto_log", "[]")) } catch (_: Exception) { JSONArray() }
        val entry = JSONObject()
        entry.put("at", System.currentTimeMillis())
        entry.put("kind", kind)
        entry.put("title", title.take(220))
        arr.put(entry)
        while (arr.length() > 100) arr.remove(0)
        prefs.edit().putString("auto_log", arr.toString()).apply()
    }

    private fun maybeAutoApprove() {
        val prefs = autoPrefs()
        val until = prefs.getLong("auto_until", 0L)
        if (System.currentTimeMillis() > until) return
        val nowStart = System.currentTimeMillis()
        pruneDoneApprovals(nowStart)
        for (card in pendingApprovals) {
            val cardKey = approvalCardKey(card.tabId, card.title)
            if (cardKey in doneApprovals) continue
            if (card.checkout && !prefs.getBoolean("auto_checkout", false)) continue
            // Selalu izinkan dicari dulu. Bila kartu tidak punya
            // tombol selalu, setujui sekali jadi cadangan: nyala
            // bila dicentang, atau otomatis mengikuti mode
            // "selalu izinkan terus tanpa batas" supaya kartu
            // jenis itu tidak nyangkut hanya karena centang
            // cadangan terlepas. Tolak tidak pernah diklik di
            // sini, dan kartu pembayaran sudah disaring di atas.
            val fallbackOnce = prefs.getBoolean("auto_once", false) ||
                (prefs.getBoolean("auto_always", false) && until == Long.MAX_VALUE)
            val kind = when {
                !card.checkout && prefs.getBoolean("auto_always", false) && card.hasScopedAlways -> "always"
                fallbackOnce && card.hasAllowOnce -> "once"
                // Kartu masih terlipat (tombol Izinkan belum dirender
                // sampai Tinjau dibuka/digulir): buka tinjaunya sendiri
                // lalu pemindaian berikutnya menekan tombol aslinya.
                // Pembayaran tetap manual, Tolak tidak pernah auto.
                !card.checkout && card.needsReview &&
                    (fallbackOnce || prefs.getBoolean("auto_always", false)) -> "review"
                else -> continue
            }
            val key = cardKey
            val now = System.currentTimeMillis()
            if (kind == "review") {
                // Buka Tinjau+scroll maks 3x per kartu, jeda 3 dtk,
                // tidak loop menggulir kartu yang sama.
                val tries = reviewAttempts[key] ?: 0
                if (tries >= 3) continue
                if (now - (reviewAttemptAt[key] ?: 0L) < 3000L) continue
            } else {
                // Klik Izinkan maks 3x per kartu (bila klik pertama
                // gagal terkirim), jeda 5 dtk antar percobaan.
                val tries = autoClickAttempts[key] ?: 0
                if (tries >= 3) continue
                if (key == lastAutoApprovalKey &&
                    now - lastAutoApprovalAt < 5000) continue
            }
            // Catat hanya bila klik benar-benar terkirim, supaya kegagalan
            // sesaat tidak mengunci percobaan berikutnya selama 15 detik.
            val dispatched = pressApprovalButton(card, kind) {
                autoLog(kind, (card.cardName + " · " + card.title))
            }
            if (dispatched) {
                lastAutoApprovalKey = key
                lastAutoApprovalAt = now
                if (kind == "review") {
                    reviewAttempts[key] = (reviewAttempts[key] ?: 0) + 1
                    reviewAttemptAt[key] = now
                } else {
                    autoClickAttempts[key] =
                        (autoClickAttempts[key] ?: 0) + 1
                }
                return
            }
        }
    }

    private fun autoToggleRow(sheet: LinearLayout, labelText: String, key: String) {
        val prefs = autoPrefs()
        val on = prefs.getBoolean(key, false)
        sheet.addView(pillButton((if (on) "☑ " else "☐ ") + labelText) {
            val editor = prefs.edit().putBoolean(key, !on)
            // Menyalakan jenis auto-approval sekaligus menyalakan waktunya
            // bila belum aktif, supaya tidak ada keadaan
            // "sudah dicentang tapi tidak otomatis" karena waktu mati.
            if (!on && System.currentTimeMillis() > prefs.getLong("auto_until", 0L)) {
                // "Selalu izinkan" dinyalakan = tanpa batas waktu;
                // jenis lain cukup 2 jam.
                editor.putLong("auto_until",
                    if (key == "auto_always") Long.MAX_VALUE
                    else System.currentTimeMillis() + 2 * 60 * 60 * 1000L)
            }
            editor.apply()
            closeApprovalPanel()
            showApprovalPanel()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
        })
    }

    private fun updateShieldVisibility() {
        val count = pendingApprovals.size
        shieldBadge?.text = count.toString()
        shieldBadge?.visibility = if (count > 0) View.VISIBLE else View.GONE
        shieldButton?.visibility = View.VISIBLE
        shieldButton?.alpha = 1f
    }

    private fun showApprovalPanel() {
        // Panel bisa dibuka kapan pun lewat perisai, termasuk saat belum
        // ada kartu izin, supaya auto-approval bisa dinyalakan duluan.
        closeApprovalPanel()
        val card = pendingApprovals.firstOrNull()

        val overlay = FrameLayout(this).apply {
            setBackgroundColor(Color.argb(150, 0, 0, 0))
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            setOnClickListener { closeApprovalPanel() }
        }
        val sheet = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = clayCard(28)
            elevation = dpF(14f)
            setPadding(dp(18), dp(16), dp(18), dp(18))
            isClickable = true
        }
        val sheetScroll = ScrollView(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                gravity = Gravity.BOTTOM
                setMargins(dp(14), dp(14), dp(14), dp(14))
            }
            addView(sheet)
        }
        val head = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val headTitles = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
            )
        }
        headTitles.addView(label(
            if (card == null) "Izin Muse" else "Muse meminta izin",
            19f, textMain, bold = true
        ))
        headTitles.addView(
            label(
                when {
                    pendingApprovals.isEmpty() ->
                        "Belum ada kartu izin yang menunggu di akun mana pun."
                    pendingApprovals.size > 1 ->
                        "${pendingApprovals.size} kartu menunggu · ditangani satu per satu"
                    else -> "1 kartu menunggu"
                },
                12f, textMuted
            ).apply { setPadding(0, dp(4), 0, 0) }
        )
        head.addView(headTitles)
        head.addView(smallTileButton("✕", "Tutup panel izin") { closeApprovalPanel() })
        sheet.addView(head)
        // Tab tidur ringkas di bagian atas panel, hemat tempat.
        addTabSleepSetting(sheet)

        if (card != null) {
            if (card.cardName.isNotBlank()) {
                sheet.addView(label("Akun/card: ${card.cardName}", 13f, accent, bold = true).apply {
                    setPadding(0, dp(12), 0, 0)
                })
            }
            sheet.addView(label(card.title.ifBlank { "Kartu izin Muse" }, 14f, textMain).apply {
                setPadding(0, dp(10), 0, 0)
                setLineSpacing(0f, 1.25f)
            })
            if (card.checkout) {
                sheet.addView(
                    label(
                        "Ini kartu belanja/pembayaran. Periksa baik-baik sebelum menyetujui.",
                        13f, warning, bold = true
                    ).apply { setPadding(0, dp(12), 0, 0) }
                )
            }
            sheet.addView(
                label(
                    "Pilihan di bawah menekan tombol asli di kartu Muse, termasuk bila kartunya dari akun lain.",
                    12f, textMuted
                ).apply { setPadding(0, dp(10), 0, dp(6)) }
            )
            fun actionRow(labelText: String, kind: String) {
                sheet.addView(pillButton(labelText) {
                    pressApprovalButton(card, kind)
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = dp(10) }
                })
            }
            if (card.hasAllowOnce) actionRow("Setujui sekali", "once")
            if (card.hasScopedAlways && !card.checkout) actionRow("Selalu izinkan", "always")
            if (card.hasDeny) actionRow("Tolak", "deny")
            if (card.tabId != currentTabId) {
                sheet.addView(pillButton("Buka akun ${card.cardName}") {
                    val owner = cards.firstOrNull { it.id == card.cardId }
                    val tab = owner?.tabs?.firstOrNull { it.id == card.tabId }
                    closeApprovalPanel()
                    if (owner != null && tab != null) openBrowser(owner, tab)
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = dp(10) }
                })
            }
        }

        // Pengaturan auto-approval: pemilik memilih jenisnya sendiri.
        val prefs = autoPrefs()
        val until = prefs.getLong("auto_until", 0L)
        val active = System.currentTimeMillis() <= until
        val anyType = prefs.getBoolean("auto_once", false) ||
            prefs.getBoolean("auto_always", false)
        sheet.addView(label("Auto-approval", 15f, textMain, bold = true).apply {
            setPadding(0, dp(18), 0, dp(4))
        })
        sheet.addView(label(
            when {
                active && !anyType ->
                    "Waktunya aktif, tapi belum ada jenis yang dicentang, jadi izin BELUM otomatis. Centang \"setujui sekali\" di bawah."
                active && until == Long.MAX_VALUE && prefs.getBoolean("auto_always", false) &&
                    prefs.getBoolean("auto_once", false) ->
                    "Aktif terus tanpa batas waktu · selalu izinkan, cadangan setujui sekali, di semua akun/card Muse."
                active && until == Long.MAX_VALUE && prefs.getBoolean("auto_always", false) ->
                    "Aktif terus tanpa batas waktu · selalu izinkan, di semua akun/card Muse."
                active && until == Long.MAX_VALUE -> "Aktif terus sampai dimatikan, di semua akun/card Muse."
                active -> "Aktif sampai " + java.text.DateFormat.getTimeInstance(
                    java.text.DateFormat.SHORT).format(java.util.Date(until)) +
                    ", di semua akun/card Muse."
                else -> "Mati. Nyalakan di bawah; berlaku di semua akun/card Muse, walau kamu sedang membuka akun lain."
            },
            12f, if (active && !anyType) warning else textMuted))
        fun durationRow(labelText: String, untilValue: Long) {
            sheet.addView(pillButton(labelText) {
                val editor = prefs.edit().putLong("auto_until", untilValue)
                // Menyalakan waktu sekaligus mencentang "setujui sekali"
                // bila belum ada jenis terpilih, supaya sekali tekan
                // langsung benar-benar otomatis.
                if (untilValue > 0 && !anyType) editor.putBoolean("auto_once", true)
                editor.apply()
                closeApprovalPanel()
                showApprovalPanel()
                if (untilValue > 0) pollApprovalCards()
            }.apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(8) }
            })
        }
        // Pilihan durasi selalu tampil, juga saat aktif, supaya pemilik
        // bisa pindah 30 menit / 2 jam / Terus tanpa mematikan dulu.
        val nowMs = System.currentTimeMillis()
        val selectedDuration = when {
            !active -> ""
            until == Long.MAX_VALUE -> "terus"
            until - nowMs <= 35 * 60 * 1000L -> "30"
            else -> "2jam"
        }
        val chipRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10) }
        }
        fun durationChip(labelText: String, key: String, untilValue: Long) {
            val selected = key == selectedDuration
            chipRow.addView(label(
                (if (selected) "● " else "") + labelText, 13f,
                if (selected) accentDark else textMain, bold = true
            ).apply {
                gravity = Gravity.CENTER
                background = GradientDrawable().apply {
                    cornerRadius = dpF(999f)
                    setColor(if (selected) Color.WHITE else Color.parseColor("#262626"))
                    setStroke(dp(1), Color.parseColor("#3A3A3A"))
                }
                setPadding(dp(10), dp(10), dp(10), dp(10))
                isClickable = true
                isFocusable = true
                contentDescription = "Durasi auto-approval: $labelText" +
                    if (selected) " (terpilih)" else ""
                layoutParams = LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
                ).apply { marginEnd = dp(8) }
                setOnClickListener {
                    val editor = prefs.edit().putLong("auto_until", untilValue)
                    if (!anyType) editor.putBoolean("auto_once", true)
                    editor.apply()
                    closeApprovalPanel()
                    showApprovalPanel()
                    pollApprovalCards()
                }
            })
        }
        durationChip("30 menit", "30", nowMs + 30 * 60 * 1000L)
        durationChip("2 jam", "2jam", nowMs + 2 * 60 * 60 * 1000L)
        durationChip("Terus", "terus", Long.MAX_VALUE)
        // Chip terakhir tidak perlu margin kanan.
        (chipRow.getChildAt(chipRow.childCount - 1).layoutParams
            as LinearLayout.LayoutParams).marginEnd = 0
        sheet.addView(chipRow)
        if (active) {
            durationRow("Matikan auto-approval", 0L)
        }
        autoToggleRow(sheet, "Otomatis: setujui sekali", "auto_once")
        autoToggleRow(sheet, "Otomatis: selalu izinkan", "auto_always")
        autoToggleRow(sheet, "Otomatis: kartu pembayaran (hati-hati)", "auto_checkout")
        val logArr = try { JSONArray(prefs.getString("auto_log", "[]")) } catch (_: Exception) { JSONArray() }
        if (logArr.length() > 0) {
            sheet.addView(label("Catatan auto-approval terakhir", 13f, textMain, bold = true).apply {
                setPadding(0, dp(16), 0, dp(4))
            })
            for (i in maxOf(0, logArr.length() - 5) until logArr.length()) {
                val e = logArr.optJSONObject(i) ?: continue
                val time = java.text.DateFormat.getTimeInstance(
                    java.text.DateFormat.SHORT).format(java.util.Date(e.optLong("at")))
                sheet.addView(label(
                    time + " · " + e.optString("kind") + " · " + e.optString("title").take(90),
                    11f, textMuted).apply { setPadding(0, dp(3), 0, 0) })
            }
        }
        overlay.addView(sheetScroll)
        approvalPanel = overlay
        root.addView(overlay)
    }

    // Menekan tombol asli pada kartu izin di tab/akun pemilik kartu itu,
    // bukan tab yang sedang dibuka. Mengembalikan true bila klik terkirim.
    private fun pressApprovalButton(
        card: ApprovalCard,
        kind: String,
        onClicked: (() -> Unit)? = null
    ): Boolean {
        val now = System.currentTimeMillis()
        if (now - lastApprovalClickAt < 800) return false
        val wv = webViews[card.tabId] ?: return false
        val safeKind = when (kind) {
            "once", "always", "deny", "review" -> kind
            else -> return false
        }
        lastApprovalClickAt = now
        closeApprovalPanel()
        val index = card.index
        val script = """
            (function(){
              // Pindai ulang segar: elemen kartu lama bisa sudah diganti
              // React sejak pemindaian terakhir.
              var cards=(window.__cbFindApprovalCards?
                window.__cbFindApprovalCards():window.__cbApprovalCards)||[];
              var card=cards[$index];
              if(!card) return 'missing';
              var classify=window.__cbApprovalClassify;
              function deepAllSafe(){
                var out=[];
                try {
                  var ds=document.querySelectorAll(
                    '[role="dialog"],[role="alertdialog"]');
                  for(var q=0;q<ds.length;q++) out.push(ds[q]);
                } catch(e) {}
                return out;
              }
              var buttons=window.__cbApprovalButtons;
              var txt=window.__cbApprovalTxt;
              if(!classify||!buttons||!txt) return 'missing';
              try { card.scrollIntoView({block:'center'}); } catch(e) {}
              var bs=buttons(card);
              if('$safeKind'==='review'){
                for(var r=0;r<bs.length;r++){
                  if(/tinjau|review|lihat detail|detail/.test(txt(bs[r]).toLowerCase())){
                    bs[r].click();
                    return 'clicked';
                  }
                }
                // Tidak ada tombol Tinjau: gulir wadah chat ke bawah
                // supaya daftar virtual merender kartu+tombolnya.
                var el=card;
                while(el && el!==document.body){
                  if(el.scrollHeight>el.clientHeight+40){
                    el.scrollTop=el.scrollHeight;
                  }
                  el=el.parentElement;
                }
                try { window.scrollTo(0, document.body.scrollHeight); } catch(e) {}
                return 'clicked';
              }
              for(var i=0;i<bs.length;i++){
                if(classify(txt(bs[i]))==='$safeKind'){
                  if(bs[i].disabled) return 'missing';
                  try { bs[i].scrollIntoView({block:'center'}); } catch(e) {}
                  // Rangkaian event lengkap supaya handler React yang
                  // mendengarkan pointer/mouse ikut terpicu, bukan
                  // hanya click sintetis.
                  var types=['pointerdown','mousedown','pointerup','mouseup'];
                  for(var j=0;j<types.length;j++){
                    try {
                      var ev;
                      if(types[j].indexOf('pointer')===0 && window.PointerEvent){
                        ev=new PointerEvent(types[j],
                          {bubbles:true,cancelable:true,pointerId:1,pointerType:'touch'});
                      } else {
                        ev=new MouseEvent(types[j],{bubbles:true,cancelable:true});
                      }
                      bs[i].dispatchEvent(ev);
                    } catch(e) {}
                  }
                  bs[i].click();
                  // Tutup sendiri overlay Tinjauan sesudah pilihan
                  // terkirim, supaya pemindai tidak terus mencari
                  // tombol di kartu yang sudah selesai. Hanya tutup
                  // bila overlay tidak lagi punya tombol izinkan
                  // (kartu baru berikutnya tidak ikut tertutup).
                  setTimeout(function(){
                    try {
                      var dialogs=deepAllSafe();
                      for(var d=0;d<dialogs.length;d++){
                        var db=buttons(dialogs[d]);
                        var hasAllow=db.some(function(b){
                          var k=classify(txt(b));
                          return k==='once'||k==='always';
                        });
                        if(hasAllow) continue;
                        for(var c=0;c<db.length;c++){
                          var label=txt(db[c]).toLowerCase();
                          if(/^(tutup|close|×|✕|x)$/.test(label) ||
                             /tutup|close/.test(label)){
                            db[c].click(); return;
                          }
                        }
                      }
                      document.dispatchEvent(new KeyboardEvent('keydown',
                        {key:'Escape',code:'Escape',bubbles:true}));
                    } catch(e) {}
                  }, 800);
                  return 'clicked';
                }
              }
              return 'missing';
            })()
        """.trimIndent()
        wv.evaluateJavascript(script) { result ->
            if (result?.contains("clicked") == true) {
                if (safeKind == "once" || safeKind == "always" ||
                    safeKind == "deny") {
                    // Tandai selesai + buang dari daftar menunggu +
                    // redakan polling cepat: kartu ini tidak dipindai
                    // lagi, kartu baru berikutnya tetap ditangani.
                    val doneKey = approvalCardKey(card.tabId, card.title)
                    doneApprovals[doneKey] = System.currentTimeMillis()
                    reviewAttempts.remove(doneKey)
                    reviewAttemptAt.remove(doneKey)
                    approvalsByTab[card.tabId] =
                        (approvalsByTab[card.tabId] ?: emptyList()).filter {
                            approvalCardKey(it.tabId, it.title) != doneKey
                        }
                    pendingApprovals = approvalsByTab.values.flatten()
                        .sortedBy { if (it.tabId == currentTabId) 0 else 1 }
                    approvalFastUntil =
                        System.currentTimeMillis() + 4000L
                    updateShieldVisibility()
                }
                onClicked?.invoke()
                Toast.makeText(
                    this,
                    "Pilihanmu diteruskan ke kartu Muse" +
                        if (card.cardName.isNotBlank()) " (${card.cardName})." else ".",
                    Toast.LENGTH_SHORT
                ).show()
            } else {
                // Kartu sudah berubah: pindai ulang supaya daftar
                // terbaru. Kunci dedupe TIDAK dihapus, supaya
                // kegagalan tidak memicu loop klik/scroll berulang;
                // percobaan berikutnya dibatasi jeda+batas di
                // maybeAutoApprove.
                Toast.makeText(
                    this,
                    "Kartunya sudah berubah. Memindai ulang semua akun…",
                    Toast.LENGTH_LONG
                ).show()
            }
            // Verifikasi sekali sesudah klik, lalu polling kembali
            // hemat (6 dtk) bila tidak ada kartu baru.
            approvalHandler.postDelayed({ pollApprovalCards() }, 2500)
        }
        return true
    }

    private fun closeApprovalPanel() {
        approvalPanel?.let { (it.parent as? ViewGroup)?.removeView(it) }
        approvalPanel = null
    }

    private fun parseCookieHeader(header: String): List<Pair<String, String>> {
        if (header.isBlank()) return emptyList()
        return header.split(';').mapNotNull { part ->
            val item = part.trim()
            if (item.isEmpty()) return@mapNotNull null
            val eq = item.indexOf('=')
            if (eq <= 0) item to "" else item.substring(0, eq) to item.substring(eq + 1)
        }
    }

    private fun closeCookiePanel() {
        cookiePanel?.let { browserFrame?.removeView(it) }
        cookiePanel = null
    }

    // ---------- Siklus hidup ----------
    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == 4101) {
            val result = if (resultCode == RESULT_OK && data != null) {
                val clip = data.clipData
                if (clip != null) {
                    Array(clip.itemCount) { i -> clip.getItemAt(i).uri }
                } else {
                    data.data?.let { arrayOf(it) }
                }
            } else null
            fileCallback?.onReceiveValue(result)
            fileCallback = null
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        when {
            approvalPanel != null -> closeApprovalPanel()
            cookiePanel != null -> closeCookiePanel()
            currentCardId != null -> {
                val tabId = currentTabId
                val wv = webViews[tabId]
                val floor = if (tabId != null) backFloorByTab[tabId] ?: 0 else 0
                val index = try {
                    wv?.copyBackForwardList()?.currentIndex ?: 0
                } catch (_: Exception) {
                    0
                }
                val stack = if (tabId != null) navStackByTab[tabId] else null
                val tab = currentTab()
                val currentUrl = wv?.url?.takeIf { it.startsWith("http") }
                    ?: tab?.url ?: ""
                val museMain = if (tabId != null) museMainUrlByTab[tabId] else null
                when {
                    // Tab Muse: back hierarkis, bukan menelusuri semua
                    // riwayat. Selain obrolan utama -> langsung obrolan
                    // utama tab ini. Di obrolan utama -> dashboard.
                    tabId != null && isMuseUrl(currentUrl) -> {
                        val main = museMain ?: museRootUrl(currentUrl)
                        if (currentUrl == main || isMuseRootUrl(currentUrl) ||
                            manualBackAtStartTabId == tabId
                        ) {
                            manualBackAtStartTabId = null
                            syncCurrentTab()
                            showHome()
                        } else if (wv != null) {
                            navStackByTab[tabId] = mutableListOf(main)
                            backLoadTabId = tabId
                            backLoadUrl = main
                            wv.loadUrl(main)
                        } else {
                            syncCurrentTab()
                            showHome()
                        }
                    }
                    manualBackAtStartTabId == tabId &&
                        (stack == null || stack.size <= 1) -> {
                        manualBackAtStartTabId = null
                        syncCurrentTab()
                        showHome()
                    }
                    // Berurutan dalam satu tab saja, tidak melewati
                    // halaman awal saat tab dibuka.
                    wv != null && wv.canGoBack() && index > floor ->
                        wv.goBack()
                    // SPA mengganti URL tanpa indeks riwayat baru:
                    // kembali ke URL sesi sebelumnya secara manual.
                    wv != null && tabId != null && stack != null &&
                        stack.size >= 2 -> {
                        stack.removeAt(stack.size - 1)
                        val target = stack.last()
                        backLoadTabId = tabId
                        backLoadUrl = target
                        wv.loadUrl(target)
                    }
                    else -> {
                        syncCurrentTab()
                        showHome()
                    }
                }
            }
            else -> super.onBackPressed()
        }
    }

    override fun onResume() {
        super.onResume()
        appInForeground = true
        approvalFastUntil = System.currentTimeMillis() + 15000L
    }

    override fun onPause() {
        appInForeground = false
        super.onPause()
        syncCurrentTab()
        if (multiProfileSupported) {
            val flushed = mutableSetOf<String>()
            for (card in cards) for (tab in card.tabs) {
                if (flushed.add(tab.profileName)) {
                    profileCookieManager(tab)?.flush()
                }
            }
        }
        saveState()
    }

    override fun onDestroy() {
        if (PlaybackService.controlListener === playbackControlListener) {
            PlaybackService.controlListener = null
        }
        approvalHandler.removeCallbacks(approvalPoll)
        ytHandler.removeCallbacks(ytPoll)
        if (ytServiceRunning) {
            stopService(Intent(this, PlaybackService::class.java))
            ytServiceRunning = false
        }
        for (wv in webViews.values) {
            (wv.parent as? ViewGroup)?.removeView(wv)
            wv.stopLoading()
            wv.destroy()
        }
        webViews.clear()
        super.onDestroy()
    }
}


/** Hook blob cara Takome, dipasang sejak document-start: simpan objek
 *  Blob asli dari URL.createObjectURL dan ingat nama file dari klik
 *  anchor unduhan selama 15 detik, supaya unduhan tetap bisa diambil
 *  walau halaman sudah me-revoke blob URL-nya sesudah klik. */
private const val BLOB_DOWNLOAD_HOOK_JS = """
    (() => {
      try {
        if (window !== window.top || window.__cbBlobDownloads) return;
        const objectUrls = new Map();
        const downloads = new Map();
        window.__cbBlobDownloads = downloads;
        const createObjectURL = URL.createObjectURL.bind(URL);
        const revokeObjectURL = URL.revokeObjectURL.bind(URL);
        URL.createObjectURL = (object) => {
          const url = createObjectURL(object);
          if (object instanceof Blob) objectUrls.set(url, object);
          return url;
        };
        URL.revokeObjectURL = (url) => {
          objectUrls.delete(String(url));
          return revokeObjectURL(url);
        };
        const remember = (link) => {
          // Hanya klik unduhan eksplisit (atribut download). Klik
          // pratinjau video/media tanpa atribut itu bukan unduhan.
          if (!link || !link.hasAttribute('download')) return;
          const url = link.href;
          if (!url) return;
          try {
            if (window.CardBrowserDownload &&
                CardBrowserDownload.markExplicitDownload) {
              CardBrowserDownload.markExplicitDownload(url);
            }
          } catch (_) {}
          if (!url.startsWith('blob:')) return;
          const expiresAt = Date.now() + 15000;
          downloads.set(url, {
            name: link.download || '',
            blob: objectUrls.get(url),
            expiresAt: expiresAt
          });
          setTimeout(() => {
            const cur = downloads.get(url);
            if (cur && cur.expiresAt === expiresAt) downloads.delete(url);
          }, 15000);
        };
        const anchorClick = HTMLAnchorElement.prototype.click;
        HTMLAnchorElement.prototype.click = function () {
          remember(this);
          return anchorClick.call(this);
        };
        document.addEventListener('click', (event) => {
          const path = typeof event.composedPath === 'function'
            ? event.composedPath() : null;
          let link = path
            ? path.find((el) => el instanceof HTMLAnchorElement && el.hasAttribute('href'))
            : null;
          if (!link && event.target && event.target.closest) {
            link = event.target.closest('a[href]');
          }
          if (link instanceof HTMLAnchorElement) remember(link);
        }, true);
      } catch (_) {}
    })();
"""

/** WebView yang tidak meneruskan sinyal "jendela disembunyikan" ke
 *  halaman YouTube (player tidak auto-pause di background) dan ke
 *  halaman Muse (kartu izin tetap dirender/diperbarui walau tabnya
 *  diparkir di latar, jadi auto-approval jalan tanpa pratinjau).
 *  Tab lain berperilaku normal. */
class KeepAliveWebView(context: Context) : WebView(context) {
    private fun keepAliveHost(): Boolean {
        val host = try {
            URI(url ?: "").host?.lowercase() ?: ""
        } catch (_: Exception) {
            ""
        }
        return AdBlocker.isYouTubeHost(host) ||
            AdBlocker.isSpotifyHost(host) ||
            host == "muse.ai" || host.endsWith(".muse.ai") ||
            host == "agent.meta.ai" || host.endsWith(".agent.meta.ai")
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        if (keepAliveHost() && visibility != View.VISIBLE) return
        super.onWindowVisibilityChanged(visibility)
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        if (keepAliveHost() && visibility != View.VISIBLE) return
        super.onVisibilityChanged(changedView, visibility)
    }
}

/** Logo tambah card: grid empat kotak + lencana plus, digambar vektor. */
private class AddCardIconView(context: Context) : View(context) {
    private val density = resources.displayMetrics.density
    private fun dp(v: Float) = v * density
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        val rect = RectF(dp(1f), dp(1f), w - dp(1f), h - dp(1f))
        fill.color = Color.parseColor("#141414")
        canvas.drawRoundRect(rect, dp(11f), dp(11f), fill)
        stroke.color = Color.parseColor("#404040")
        stroke.strokeWidth = dp(1f)
        canvas.drawRoundRect(rect, dp(11f), dp(11f), stroke)
        val cell = w * 0.20f
        val gap = w * 0.07f
        val left = w * 0.20f
        val top = h * 0.20f
        fill.color = Color.WHITE
        for (row in 0..1) for (col in 0..1) {
            if (row == 1 && col == 1) fill.color = Color.parseColor("#737373")
            val x = left + col * (cell + gap)
            val y = top + row * (cell + gap)
            canvas.drawRoundRect(RectF(x, y, x + cell, y + cell), dp(3f), dp(3f), fill)
        }
        val cx = w * 0.72f
        val cy = h * 0.72f
        val r = w * 0.20f
        fill.color = Color.parseColor("#8B5CF6")
        canvas.drawCircle(cx, cy, r, fill)
        stroke.color = Color.WHITE
        stroke.strokeWidth = dp(2.2f)
        canvas.drawLine(cx - r * 0.45f, cy, cx + r * 0.45f, cy, stroke)
        canvas.drawLine(cx, cy - r * 0.45f, cx, cy + r * 0.45f, stroke)
    }
}

/** Ikon shield approval satu style dengan ikon tambah card:
 *  lingkaran gelap, shield garis putih, centang aksen ungu. */
private class ShieldIconView(context: Context) : View(context) {
    private val density = resources.displayMetrics.density
    private fun dp(v: Float) = v * density
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cx = width / 2f
        val cy = height / 2f
        val r = minOf(width, height) / 2f - dp(1f)
        fill.color = Color.parseColor("#1C1C22")
        canvas.drawCircle(cx, cy, r, fill)
        stroke.color = Color.parseColor("#46465A")
        stroke.strokeWidth = dp(1f)
        canvas.drawCircle(cx, cy, r, stroke)
        val s = r * 0.52f
        val path = Path().apply {
            moveTo(cx, cy - s)
            lineTo(cx + s * 0.78f, cy - s * 0.62f)
            lineTo(cx + s * 0.78f, cy + s * 0.15f)
            quadTo(cx + s * 0.78f, cy + s * 0.72f, cx, cy + s)
            quadTo(cx - s * 0.78f, cy + s * 0.72f, cx - s * 0.78f, cy + s * 0.15f)
            lineTo(cx - s * 0.78f, cy - s * 0.62f)
            close()
        }
        stroke.color = Color.WHITE
        stroke.strokeWidth = maxOf(dp(1.6f), r * 0.09f)
        canvas.drawPath(path, stroke)
        stroke.color = Color.parseColor("#A882FF")
        stroke.strokeWidth = maxOf(dp(2f), r * 0.13f)
        val check = Path().apply {
            moveTo(cx - s * 0.38f, cy)
            lineTo(cx - s * 0.08f, cy + s * 0.34f)
            lineTo(cx + s * 0.45f, cy - s * 0.34f)
        }
        canvas.drawPath(check, stroke)
    }
}

/** Background card dashboard. Bawaan POLOS gelap seperti sebelumnya.
 *  Gambar hanya tampil bila king memasang background custom manual;
 *  overlay gradient ungu + pola pixel hanya bila dinyalakan king. */
private class CardFrameView(
    context: Context,
    private val custom: Bitmap?,
    private val overlay: Boolean
) : FrameLayout(context) {
    init { setWillNotDraw(false) }
    private val density = resources.displayMetrics.density
    private fun dp(v: Float) = v * density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }

    // Background digambar wrapper sendiri (onDraw sebelum anak), jadi
    // tidak ada anak MATCH_PARENT yang mengembang setinggi layar di
    // ScrollView, dan tidak ada view 0x0 yang gagal menggambar.
    // Ukuran wrapper murni mengikuti isi (box) yang WRAP_CONTENT.

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0 || h <= 0) return
        val radius = dp(20f)
        val clip = Path().apply {
            addRoundRect(RectF(0f, 0f, w, h), radius, radius, Path.Direction.CW)
        }
        canvas.save()
        canvas.clipPath(clip)
        if (custom == null || custom.isRecycled) {
            // Default polos gelap, tanpa gradient ungu/pixel/karakter.
            paint.shader = LinearGradient(
                0f, 0f, w, h,
                Color.parseColor("#141414"), Color.parseColor("#0A0A0A"),
                Shader.TileMode.CLAMP
            )
            canvas.drawRect(0f, 0f, w, h, paint)
            paint.shader = null
        } else {
            // Gambar custom: crop tengah memenuhi card.
            val scale = maxOf(w / custom.width, h / custom.height)
            val dw = custom.width * scale
            val dh = custom.height * scale
            val left = (w - dw) / 2f
            val top = (h - dh) / 2f
            canvas.drawBitmap(
                custom, null,
                RectF(left, top, left + dw, top + dh), paint
            )
            // Gelapkan agar teks/tab tetap terbaca.
            paint.shader = LinearGradient(
                0f, 0f, w, 0f,
                Color.argb(175, 0, 0, 0), Color.argb(70, 0, 0, 0),
                Shader.TileMode.CLAMP
            )
            canvas.drawRect(0f, 0f, w, h, paint)
            paint.shader = LinearGradient(
                0f, h * 0.45f, 0f, h,
                Color.TRANSPARENT, Color.argb(150, 0, 0, 0),
                Shader.TileMode.CLAMP
            )
            canvas.drawRect(0f, 0f, w, h, paint)
            paint.shader = null
            if (overlay) {
                paint.shader = LinearGradient(
                    w * 0.35f, 0f, w, 0f,
                    Color.TRANSPARENT, Color.argb(120, 139, 92, 246),
                    Shader.TileMode.CLAMP
                )
                canvas.drawRect(0f, 0f, w, h, paint)
                paint.shader = null
                // Pola pixel deterministik di sisi kanan.
                val cell = dp(13f)
                var seed = 7
                var gx = w * 0.52f
                while (gx < w) {
                    var gy = 0f
                    while (gy < h) {
                        seed = (seed * 1103515245 + 12345) and 0x7fffffff
                        if (seed % 100 < 42) {
                            paint.color = Color.argb(
                                40 + seed % 70, 196, 160, 255
                            )
                            canvas.drawRect(
                                gx, gy, gx + cell * 0.72f, gy + cell * 0.72f, paint
                            )
                        }
                        gy += cell
                    }
                    gx += cell
                }
            }
        }
        canvas.restore()
        stroke.color = Color.parseColor("#262626")
        stroke.strokeWidth = dp(1f)
        canvas.drawRoundRect(
            RectF(dp(0.5f), dp(0.5f), w - dp(0.5f), h - dp(0.5f)),
            radius, radius, stroke
        )
    }
}
