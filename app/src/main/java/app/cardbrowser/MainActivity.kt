package app.cardbrowser

import android.annotation.SuppressLint
import android.app.AlertDialog
import android.app.DownloadManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.os.Message
import android.text.InputType
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.webkit.CookieManager
import android.webkit.DownloadListener
import android.webkit.GeolocationPermissions
import android.webkit.PermissionRequest
import android.webkit.URLUtil
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.webkit.ProfileStore
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.net.URLEncoder
import java.util.UUID
import kotlin.math.abs

data class TabState(
    val id: String = UUID.randomUUID().toString(),
    var url: String = "",
    var title: String = "Tab baru"
)

data class CardState(
    val id: String = UUID.randomUUID().toString(),
    var name: String,
    val tabs: MutableList<TabState> = mutableListOf(TabState()),
    var activeTabId: String = "",
    var used: Boolean = false
) {
    init {
        if (activeTabId.isBlank() && tabs.isNotEmpty()) activeTabId = tabs.first().id
    }
    fun activeTab(): TabState = tabs.firstOrNull { it.id == activeTabId } ?: tabs.first()
}

class MainActivity : AppCompatActivity() {

    private val bg = Color.parseColor("#0D1715")
    private val cardTop = Color.parseColor("#1B3D35")
    private val cardBottom = Color.parseColor("#12241F")
    private val mint = Color.parseColor("#9FE8C9")
    private val mintDark = Color.parseColor("#12352A")
    private val gold = Color.parseColor("#D8B36A")
    private val textMain = Color.parseColor("#EEFAF4")
    private val textMuted = Color.parseColor("#A9CBBD")

    private lateinit var root: FrameLayout
    private val cards = mutableListOf<CardState>()
    private val webViews = mutableMapOf<String, WebView>()
    private var currentCardId: String? = null
    private var currentTabId: String? = null
    private var browserFrame: FrameLayout? = null
    private var webContainer: FrameLayout? = null
    private var tabStrip: LinearLayout? = null
    private var progressBar: ProgressBar? = null
    private var cookiePanel: View? = null
    private var fileCallback: ValueCallback<Array<Uri>>? = null

    private val multiProfileSupported: Boolean
        get() = WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
    private fun dpF(v: Float): Float = v * resources.displayMetrics.density

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        loadState()
        root = FrameLayout(this).apply { setBackgroundColor(bg) }
        setContentView(root)
        showHome()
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
                val tabsArr = o.optJSONArray("tabs") ?: JSONArray()
                val tabs = mutableListOf<TabState>()
                for (j in 0 until tabsArr.length()) {
                    val t = tabsArr.getJSONObject(j)
                    tabs += TabState(
                        id = t.optString("id", UUID.randomUUID().toString()),
                        url = t.optString("url", ""),
                        title = t.optString("title", "Tab baru")
                    )
                }
                if (tabs.isEmpty()) tabs += TabState()
                val cardName = o.optString("name", "Card ${i + 1}")
                // Data lama belum punya tanda terpakai: card yang sudah diganti
                // namanya dianggap terpakai. Card bawaan kosong disembunyikan
                // di layar awal, datanya tetap disimpan dan bisa dimunculkan lagi.
                val inferredUsed = !cardName.matches(Regex("Card \\d+"))
                cards += CardState(
                    id = o.optString("id", UUID.randomUUID().toString()),
                    name = cardName,
                    tabs = tabs,
                    activeTabId = o.optString("activeTabId", tabs.first().id),
                    used = o.optBoolean("used", inferredUsed)
                )
            }
        } catch (_: Exception) {
            cards.clear()
            repeat(3) { i -> cards += CardState(name = "Card ${i + 1}", used = i == 0) }
        }
        if (cards.isEmpty()) repeat(3) { i -> cards += CardState(name = "Card ${i + 1}", used = i == 0) }
    }

    private fun saveState() {
        val arr = JSONArray()
        for (card in cards) {
            val tabsArr = JSONArray()
            for (tab in card.tabs) {
                tabsArr.put(
                    JSONObject()
                        .put("id", tab.id)
                        .put("url", tab.url)
                        .put("title", tab.title)
                )
            }
            arr.put(
                JSONObject()
                    .put("id", card.id)
                    .put("name", card.name)
                    .put("used", card.used)
                    .put("activeTabId", card.activeTabId)
                    .put("tabs", tabsArr)
            )
        }
        getSharedPreferences("card_browser", Context.MODE_PRIVATE)
            .edit().putString("cards", arr.toString()).apply()
    }

    // ---------- Pembantu tampilan clay 3D ----------
    private fun clayCard(radiusDp: Int = 26): GradientDrawable =
        GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(cardTop, cardBottom)
        ).apply {
            cornerRadius = dpF(radiusDp.toFloat())
            setStroke(dp(1), Color.argb(52, 159, 232, 201))
        }

    private fun clayMint(radiusDp: Int = 999): GradientDrawable =
        GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(Color.parseColor("#B8F4DC"), Color.parseColor("#62C9A5"))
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
        label(text, 15f, mintDark, bold = true).apply {
            gravity = Gravity.CENTER
            background = clayMint()
            elevation = dpF(7f)
            setPadding(dp(18), dp(14), dp(18), dp(14))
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
        for (color in listOf(mint, Color.parseColor("#0A7A5C"), gold)) {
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
                intArrayOf(Color.parseColor("#1D3A34"), Color.parseColor("#12231F"))
            ).apply {
                cornerRadius = dpF(16f)
                setStroke(dp(1), Color.argb(52, 159, 232, 201))
            }
            elevation = dpF(6f)
            layoutParams = LinearLayout.LayoutParams(dp(widthDp), dp(heightDp))
            isClickable = true
            isFocusable = true
            setOnClickListener { onClick() }
        }

    private fun tabTile(
        card: CardState, tab: TabState, active: Boolean,
        showLabel: Boolean, tileDp: Int = 58, onClick: () -> Unit
    ): View {
        val wrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                dp(if (showLabel) 68 else tileDp + 4), ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { marginEnd = dp(if (showLabel) 8 else 6) }
        }
        val icon = SiteIconView(this, tab.url, tab.title, active).apply {
            layoutParams = LinearLayout.LayoutParams(dp(tileDp), dp(tileDp))
            elevation = dpF(7f)
            setOnClickListener { onClick() }
            setOnLongClickListener {
                confirmCloseTab(card, tab)
                true
            }
        }
        wrap.addView(icon)
        if (showLabel) {
            wrap.addView(label(shortTitle(tab), 11f, textMuted).apply {
                gravity = Gravity.CENTER
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                layoutParams = LinearLayout.LayoutParams(dp(68), ViewGroup.LayoutParams.WRAP_CONTENT)
                    .apply { topMargin = dp(5) }
            })
        }
        return wrap
    }

    private fun addTabTile(tileDp: Int = 58, showLabel: Boolean = true, onClick: () -> Unit): View {
        val wrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                dp(if (showLabel) 68 else tileDp + 4), ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { marginEnd = dp(if (showLabel) 0 else 2) }
        }
        wrap.addView(label("+", if (showLabel) 26f else 20f, mint).apply {
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                cornerRadius = dpF(if (showLabel) 18f else 13f)
                setColor(Color.parseColor("#12241F"))
                setStroke(dp(2), Color.argb(140, 159, 232, 201))
            }
            layoutParams = LinearLayout.LayoutParams(dp(tileDp), dp(tileDp))
            isClickable = true
            isFocusable = true
            contentDescription = "Tambah tab"
            setOnClickListener { onClick() }
        })
        if (showLabel) {
            wrap.addView(label("Tab baru", 11f, textMuted).apply {
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(dp(68), ViewGroup.LayoutParams.WRAP_CONTENT)
                    .apply { topMargin = dp(5) }
            })
        }
        return wrap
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
            quick.addView(label(name, 15f, mint, bold = true).apply {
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
            host.contains("muse.ai") -> "Muse"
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

    // ---------- Layar awal card ----------
    private fun showHome() {
        currentCardId = null
        currentTabId = null
        browserFrame = null
        webContainer = null
        cookiePanel = null
        root.removeAllViews()

        val scroll = ScrollView(this).apply {
            setBackgroundColor(bg)
            isFillViewport = true
        }
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(22), dp(18), dp(26))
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
        titles.addView(label("Card Browser", 27f, textMain, bold = true))
        titles.addView(label("${cards.count { it.used }} profil terpakai · sesi terpisah", 13f, textMuted).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(4) }
        })
        header.addView(titles)
        // Tambah card cukup ikon kecil di atas; bawah layar tetap bersih.
        header.addView(label("▦+", 17f, mint, bold = true).apply {
            gravity = Gravity.CENTER
            contentDescription = "Tambah card baru, sesi baru"
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(Color.parseColor("#17352E"), Color.parseColor("#101F1C"))
            ).apply {
                cornerRadius = dpF(14f)
                setStroke(dp(1), Color.parseColor("#3F8A6D"))
            }
            elevation = dpF(6f)
            layoutParams = LinearLayout.LayoutParams(dp(42), dp(42)).apply {
                marginEnd = dp(8)
            }
            isClickable = true
            isFocusable = true
            setOnClickListener { addCard() }
            setOnLongClickListener {
                showHiddenCards()
                true
            }
        })
        header.addView(label("🍪", 20f).apply {
            gravity = Gravity.CENTER
            background = clayMint(14)
            elevation = dpF(7f)
            layoutParams = LinearLayout.LayoutParams(dp(42), dp(42))
        })
        column.addView(header)

        if (!multiProfileSupported) {
            column.addView(label(
                "WebView di HP ini belum mendukung profil terpisah. " +
                    "Browser tidak dibuka supaya sesi card tidak kecampur.",
                14f, Color.parseColor("#FFD28A")
            ).apply {
                background = clayCard(20)
                elevation = dpF(6f)
                setPadding(dp(16), dp(14), dp(16), dp(14))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(18) }
            })
        }

        // Hanya card terpakai yang ditampilkan. Card kosong tetap disimpan,
        // tidak dihapus, dan bisa dimunculkan lagi lewat tekan lama ikon ▦+.
        if (cards.none { it.used } && cards.isNotEmpty()) {
            cards.first().used = true
            saveState()
        }
        cards.forEachIndexed { index, card ->
            if (card.used) column.addView(cardView(card, index))
        }

        column.addView(label(
            "Tekan ikon ▦+ di atas untuk card sesi baru. Tekan lama ikon itu untuk memunculkan card tersembunyi.",
            11f, textMuted
        ).apply {
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(20) }
        })

        root.addView(scroll)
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
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = clayCard(26)
            elevation = dpF(10f)
            setPadding(dp(17), dp(16), dp(17), dp(17))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(16) }
            isClickable = true
            isFocusable = true
            setOnClickListener { openBrowser(card, card.activeTab()) }
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(label(card.name, 19f, textMain, bold = true))
        // Pensil kecil tanpa lingkaran
        header.addView(label("✎", 15f, gold).apply {
            setPadding(dp(8), dp(2), dp(8), dp(2))
            contentDescription = "Edit nama ${card.name}"
            isClickable = true
            isFocusable = true
            setOnClickListener { editCardName(card) }
        })
        header.addView(View(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
        })
        if (index == 0) {
            header.addView(label("AKTIF", 11f, mintDark, bold = true).apply {
                gravity = Gravity.CENTER
                background = clayMint()
                elevation = dpF(4f)
                setPadding(dp(11), dp(6), dp(11), dp(6))
            })
        }
        box.addView(header)
        box.addView(label(
            "Sesi ${('A' + index)} · ${card.tabs.size} tab · beda login dari card lain",
            12f, textMuted
        ).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(3) }
        })

        val stripScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(15) }
        }
        val strip = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for (tab in card.tabs) {
            strip.addView(tabTile(card, tab, tab.id == card.activeTabId, showLabel = true) {
                openBrowser(card, tab)
            })
        }
        strip.addView(addTabTile { promptNewTab(card) })
        stripScroll.addView(strip)
        box.addView(stripScroll)
        box.addView(pixelAccent())
        return box
    }

    private fun editCardName(card: CardState) {
        val input = EditText(this).apply {
            setText(card.name)
            setSelection(text.length)
            inputType = InputType.TYPE_CLASS_TEXT
            hint = "Nama card"
        }
        AlertDialog.Builder(this)
            .setTitle("Edit card")
            .setView(input)
            .setNegativeButton("Batal", null)
            .setPositiveButton("Simpan") { _, _ ->
                val name = input.text.toString().trim()
                if (name.isNotEmpty()) {
                    card.name = name
                    card.used = true
                    saveState()
                    if (currentCardId == null) showHome()
                }
            }
            .show()
    }

    private fun confirmCloseTab(card: CardState, tab: TabState) {
        if (card.tabs.size <= 1) {
            Toast.makeText(this, "Tab terakhir di card tidak bisa ditutup.", Toast.LENGTH_SHORT).show()
            return
        }
        AlertDialog.Builder(this)
            .setTitle("Tutup tab?")
            .setMessage(shortTitle(tab))
            .setNegativeButton("Batal", null)
            .setPositiveButton("Tutup") { _, _ -> closeTab(card, tab) }
            .show()
    }

    private fun closeTab(card: CardState, tab: TabState) {
        webViews.remove(tab.id)?.let { wv ->
            (wv.parent as? ViewGroup)?.removeView(wv)
            wv.stopLoading()
            wv.destroy()
        }
        card.tabs.remove(tab)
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

    private fun openBrowser(card: CardState, tab: TabState) {
        if (!multiProfileSupported) {
            AlertDialog.Builder(this)
                .setTitle("Profil terpisah belum didukung")
                .setMessage(
                    "WebView di HP ini belum mendukung profil terpisah, jadi browser " +
                        "tidak dibuka supaya sesi antar-card tidak kecampur."
                )
                .setPositiveButton("Mengerti", null)
                .show()
            return
        }
        card.used = true
        currentCardId = card.id
        currentTabId = tab.id
        card.activeTabId = tab.id
        saveState()
        cookiePanel = null
        root.removeAllViews()

        val frame = FrameLayout(this).apply { setBackgroundColor(bg) }
        browserFrame = frame
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }

        // Satu baris atas ramping: card, ikon tab, tambah, home, refresh.
        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(8), dp(10), dp(8))
        }
        val titleBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { marginEnd = dp(8) }
        }
        titleBox.addView(label(card.name, 15f, textMain, bold = true).apply {
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        })
        titleBox.addView(label("Sesi ini saja", 10f, textMuted))
        top.addView(titleBox)

        val stripScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        tabStrip = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        stripScroll.addView(tabStrip)
        top.addView(stripScroll)
        refreshTabStrip()

        top.addView(smallTileButton("⌂", "Kembali ke daftar card", 34, 38) {
            syncCurrentTab()
            showHome()
        }.apply {
            (layoutParams as LinearLayout.LayoutParams).marginStart = dp(6)
        })
        top.addView(smallTileButton("↻", "Muat ulang", 34, 38) {
            webViews[currentTabId]?.reload()
        }.apply {
            (layoutParams as LinearLayout.LayoutParams).marginStart = dp(6)
        })
        column.addView(top)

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
            setBackgroundColor(Color.WHITE)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
            )
        }
        webContainer = container
        column.addView(container)
        frame.addView(column)

        attachWebView(card, tab)
        addFloatingCookieButton(frame)
        root.addView(frame)
    }

    private fun refreshTabStrip() {
        val card = currentCard() ?: return
        val strip = tabStrip ?: return
        strip.removeAllViews()
        for (tab in card.tabs) {
            strip.addView(tabTile(
                card, tab, tab.id == currentTabId, showLabel = false, tileDp = 38
            ) {
                if (tab.id != currentTabId) openBrowser(card, tab)
            })
        }
        strip.addView(addTabTile(tileDp = 38, showLabel = false) { promptNewTab(card) })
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
        body{font-family:sans-serif;background:#0d1715;color:#eefaf4;margin:0;padding:28px 20px}
        h1{font-size:25px;margin:0 0 6px} p{color:#a9cbbd;margin:0 0 24px}
        a{display:block;background:#17352e;color:#eefaf4;text-decoration:none;
          padding:18px;border-radius:20px;margin:12px 0;font-weight:700;
          box-shadow:0 8px 18px rgba(0,0,0,.35)}
        span{color:#9fe8c9}
        </style></head><body>
        <h1>Tab baru</h1><p>Pilih situs, atau tekan tombol + untuk alamat lain.</p>
        <a href="https://www.instagram.com/"><span>●</span>&nbsp; Instagram</a>
        <a href="https://muse.ai/"><span>●</span>&nbsp; Muse</a>
        <a href="https://pr.social/"><span>●</span>&nbsp; PR.SOCIAL</a>
        </body></html>
    """.trimIndent()

    @SuppressLint("SetJavaScriptEnabled")
    private fun ensureWebView(card: CardState, tab: TabState): WebView {
        webViews[tab.id]?.let { return it }
        val wv = WebView(this)
        // Profil card dipasang sebelum halaman apa pun dimuat.
        ProfileStore.getInstance().getOrCreateProfile("card_${card.id}")
        WebViewCompat.setProfile(wv, "card_${card.id}")
        val cookieManager = WebViewCompat.getProfile(wv).cookieManager
        cookieManager.setAcceptCookie(true)
        cookieManager.setAcceptThirdPartyCookies(wv, true)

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
        }
        wv.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(
                view: WebView?, request: WebResourceRequest?
            ): Boolean {
                val url = request?.url?.toString() ?: return false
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

            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                onWebViewNavigated(card, tab, view, url)
                cookieManager.flush()
            }

            override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
                super.doUpdateVisitedHistory(view, url, isReload)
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
                val intent = fileChooserParams?.createIntent()
                    ?: Intent(Intent.ACTION_GET_CONTENT).apply {
                        type = "*/*"
                        addCategory(Intent.CATEGORY_OPENABLE)
                    }
                return try {
                    @Suppress("DEPRECATION")
                    startActivityForResult(intent, 4101)
                    true
                } catch (_: Exception) {
                    fileCallback = null
                    false
                }
            }

            override fun onCreateWindow(
                view: WebView?, isDialog: Boolean, isUserGesture: Boolean,
                resultMsg: Message?
            ): Boolean {
                val newTab = TabState()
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
                request?.deny()
            }
        }
        wv.setDownloadListener(DownloadListener { url, userAgent, contentDisposition, mimeType, _ ->
            startDownload(card, url, userAgent, contentDisposition, mimeType)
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
        if (!url.isNullOrBlank() && !url.startsWith("data:")) {
            tab.url = url
        }
        if (!view?.title.isNullOrBlank()) tab.title = view!!.title!!
        saveState()
        if (currentCardId == card.id && currentTabId == tab.id) {
            refreshTabStrip()
        }
    }

    private fun attachWebView(card: CardState, tab: TabState) {
        val container = webContainer ?: return
        container.removeAllViews()
        val wv = ensureWebView(card, tab)
        (wv.parent as? ViewGroup)?.removeView(wv)
        container.addView(
            wv,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )
    }

    private fun startDownload(
        card: CardState, url: String, userAgent: String?,
        contentDisposition: String?, mimeType: String?
    ) {
        try {
            val fileName = URLUtil.guessFileName(url, contentDisposition, mimeType)
            val request = DownloadManager.Request(Uri.parse(url)).apply {
                setMimeType(mimeType)
                addRequestHeader("User-Agent", userAgent ?: "")
                profileCookieManager(card)?.getCookie(url)?.let {
                    addRequestHeader("Cookie", it)
                }
                setTitle(fileName)
                setDescription("Mengunduh berkas")
                setNotificationVisibility(
                    DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED
                )
                setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, fileName)
            }
            val manager = getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
            manager.enqueue(request)
            Toast.makeText(this, "Unduhan dimulai: $fileName", Toast.LENGTH_SHORT).show()
        } catch (_: Exception) {
            try {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
            } catch (_: Exception) {
                Toast.makeText(this, "Unduhan tidak bisa dimulai.", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun profileCookieManager(card: CardState): CookieManager? =
        if (multiProfileSupported) {
            ProfileStore.getInstance().getOrCreateProfile("card_${card.id}").cookieManager
        } else null

    // ---------- Tombol cookie melayang di dalam halaman website ----------
    @SuppressLint("ClickableViewAccessibility")
    private fun addFloatingCookieButton(frame: FrameLayout) {
        val button = label("🍪", 20f).apply {
            gravity = Gravity.CENTER
            contentDescription = "Lihat cookie tab ini"
            background = clayMint(999)
            elevation = dpF(10f)
            layoutParams = FrameLayout.LayoutParams(dp(44), dp(44)).apply {
                gravity = Gravity.BOTTOM or Gravity.END
                marginEnd = dp(14)
                bottomMargin = dp(58)
            }
        }
        var downRawX = 0f
        var downRawY = 0f
        var startX = 0f
        var startY = 0f
        var moved = false
        button.setOnTouchListener { view, event ->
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
                    if (!moved) showCookiePanel()
                    true
                }
                else -> false
            }
        }
        frame.addView(button)
    }

    private fun showCookiePanel() {
        val card = currentCard() ?: return
        val tab = currentTab() ?: return
        val frame = browserFrame ?: return
        cookiePanel?.let { frame.removeView(it) }

        val wv = webViews[tab.id]
        val url = wv?.url?.takeIf { it.startsWith("http") } ?: tab.url
        val header = if (url.startsWith("http")) {
            profileCookieManager(card)?.getCookie(url)?.trim().orEmpty()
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
            12f, Color.parseColor("#FFD28A")
        ).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(12) }
        })

        val listScroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(300)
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
                        intArrayOf(Color.parseColor("#1D3A34"), Color.parseColor("#142A24"))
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
                val chevron = label("⌄", 17f, mint)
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

        overlay.addView(sheet)
        cookiePanel = overlay
        frame.addView(overlay)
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
            cookiePanel != null -> closeCookiePanel()
            currentCardId != null -> {
                val wv = webViews[currentTabId]
                if (wv?.canGoBack() == true) {
                    wv.goBack()
                } else {
                    syncCurrentTab()
                    showHome()
                }
            }
            else -> super.onBackPressed()
        }
    }

    override fun onPause() {
        super.onPause()
        syncCurrentTab()
        if (multiProfileSupported) {
            for (card in cards) profileCookieManager(card)?.flush()
        }
        saveState()
    }

    override fun onDestroy() {
        for (wv in webViews.values) {
            (wv.parent as? ViewGroup)?.removeView(wv)
            wv.stopLoading()
            wv.destroy()
        }
        webViews.clear()
        super.onDestroy()
    }
}
