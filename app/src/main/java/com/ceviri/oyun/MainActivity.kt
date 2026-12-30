package com.ceviri.oyun

import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import com.android.apksig.ApkSigner
import com.chaquo.python.Python
import com.chaquo.python.android.AndroidPlatform
import java.io.File
import java.io.FileOutputStream
import java.security.KeyPairGenerator
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.concurrent.thread
import rikka.shizuku.Shizuku

class MainActivity : AppCompatActivity() {

    private var selectedApkFile: File? = null
    private var lastBuiltApkFile: File? = null
    private var isDarkMode: Boolean = true
    private var activeTabIndex: Int = 0
    private var shizukuEnabledByUser: Boolean = true
    private var ignoreSwitchListener: Boolean = false
    private var selectedOfflineModelName: String? = null

    private lateinit var rootContainer: LinearLayout
    private lateinit var topHeaderBar: LinearLayout
    private lateinit var headerCard: LinearLayout
    private lateinit var titleText: TextView
    private lateinit var subtitleText: TextView
    private lateinit var storageBadgeBtn: Button
    private lateinit var themeToggleBtn: Button

    private lateinit var pageScroll: ScrollView
    private lateinit var pageTranslate: LinearLayout
    private lateinit var pageModels: LinearLayout
    private lateinit var pageReadyApks: LinearLayout
    private lateinit var pageSystem: LinearLayout

    // 1. Sekme: Çeviri
    private lateinit var gameInfoCard: LinearLayout
    private lateinit var gameIconView: ImageView
    private lateinit var gameNameText: TextView
    private lateinit var gameMetaText: TextView
    private lateinit var btnSelectApk: Button
    private lateinit var modeCard: LinearLayout
    private lateinit var modeTitleText: TextView
    private lateinit var modeGroup: RadioGroup
    private lateinit var radioOnline: RadioButton
    private lateinit var radioOffline: RadioButton
    private lateinit var btnStart: Button
    private lateinit var progressCard: LinearLayout
    private lateinit var progressPercentText: TextView
    private lateinit var progressBar: ProgressBar
    private lateinit var statusText: TextView
    private lateinit var btnInstallApk: Button

    // 2. Sekme: Modeller
    private lateinit var modelsHeaderCard: LinearLayout
    private lateinit var modelsDescText: TextView
    private lateinit var btnImportModel: Button
    private lateinit var modelsListContainer: LinearLayout

    // 3. Sekme: Hazır APK'lar
    private lateinit var readyHeaderCard: LinearLayout
    private lateinit var readyTitleText: TextView
    private lateinit var readyDescText: TextView
    private lateinit var readyApksContainer: LinearLayout

    // 4. Sekme: Sistem & Günlük
    private lateinit var shizukuCard: LinearLayout
    private lateinit var shizukuTitleText: TextView
    private lateinit var shizukuDescText: TextView
    private lateinit var shizukuSwitch: Switch
    private lateinit var storageCard: LinearLayout
    private lateinit var storageCardTitle: TextView
    private lateinit var storageCardDesc: TextView
    private lateinit var btnGrantStorage: Button
    private lateinit var logTitleText: TextView
    private lateinit var btnCopyLogs: Button
    private lateinit var logScrollView: ScrollView
    private lateinit var logTextView: TextView

    // Alt Gezinme Çubuğu (4 Sekme)
    private lateinit var bottomNavBar: LinearLayout
    private lateinit var navBtnTranslate: Button
    private lateinit var navBtnModels: Button
    private lateinit var navBtnReadyApks: Button
    private lateinit var navBtnSystem: Button

    private val pickApkLauncher = registerForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        uri?.let {
            try {
                val dest = File(cacheDir, "input_game.apk")
                contentResolver.openInputStream(it)?.use { input ->
                    FileOutputStream(dest).use { output -> input.copyTo(output) }
                }
                selectedApkFile = dest
                lastBuiltApkFile = null
                btnInstallApk.visibility = View.GONE
                updateGameInfoCard(dest)
                val sizeMb = dest.length() / (1024 * 1024)
                statusText.text = "Hazır • Çeviri başlatılabilir ($sizeMb MB)"
                appendLog("[APK] Seçildi: ${gameNameText.text} ($sizeMb MB)")
            } catch (e: Exception) {
                appendLog("[HATA] APK okunamadı: ${e.message}")
            }
        }
    }

    private val importModelLauncher = registerForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        uri?.let {
            statusText.text = "Harici yapay zeka modeli içe aktarılıyor..."
            appendLog("[MODEL] Harici model ZIP paketi kopyalanıyor...")
            Toast.makeText(this, "Model aktarılıyor, lütfen bekleyin...", Toast.LENGTH_SHORT).show()
            thread {
                try {
                    val zipFile = File(cacheDir, "imported_model.zip")
                    contentResolver.openInputStream(it)?.use { input ->
                        FileOutputStream(zipFile).use { output -> input.copyTo(output) }
                    }
                    val py = Python.getInstance()
                    val bridge = py.getModule("engine_bridge")
                    val modelsDir = File(filesDir, "ai_models").absolutePath
                    val manager = bridge.callAttr("OfflineModelManager", modelsDir)
                    manager.callAttr("import_model_zip", zipFile.absolutePath)

                    runOnUiThread {
                        statusText.text = "Harici Çevrimdışı Model başarıyla yüklendi!"
                        appendLog("[BAŞARILI] Çevrimdışı yapay zeka modeli doğrulandı ve kuruldu.")
                        Toast.makeText(this, "Model İçe Aktarıldı!", Toast.LENGTH_SHORT).show()
                        refreshInstalledModelsList()
                    }
                } catch (e: Exception) {
                    runOnUiThread {
                        statusText.text = "Model Yükleme Başarısız!"
                        appendLog("[HATA] ${e.message ?: "Bilinmeyen model hatası."}")
                    }
                }
            }
        }
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        if (!Python.isStarted()) {
            Python.start(AndroidPlatform(this))
        }

        val prefs = getSharedPreferences("red_game_prefs", Context.MODE_PRIVATE)
        isDarkMode = prefs.getBoolean("dark_mode", true)
        shizukuEnabledByUser = prefs.getBoolean("shizuku_enabled", true)

        buildUI()
        applyTheme()
        switchTab(0)
        refreshInstalledModelsList()
        refreshReadyApksList()
        checkAllFilesPermission(openSettingsIfMissing = true)
        syncShizukuSwitchState(requestPermissionIfNeeded = shizukuEnabledByUser)
    }

    override fun onResume() {
        super.onResume()
        updateStorageStatusUI()
        if (shizukuEnabledByUser) {
            syncShizukuSwitchState(requestPermissionIfNeeded = false)
        }
    }

    private fun buildUI() {
        rootContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.MATCH_PARENT
            )
        }

        topHeaderBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(36, 28, 36, 12)
        }

        storageBadgeBtn = Button(this).apply {
            text = "Depolama: Kontrol..."
            textSize = 11f
            isAllCaps = false
            setPadding(24, 8, 24, 8)
            setOnClickListener { checkAllFilesPermission(openSettingsIfMissing = true) }
        }

        val spacer = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
        }

        themeToggleBtn = Button(this).apply {
            textSize = 11f
            isAllCaps = false
            setPadding(24, 8, 24, 8)
            setOnClickListener {
                isDarkMode = !isDarkMode
                getSharedPreferences("red_game_prefs", Context.MODE_PRIVATE)
                    .edit().putBoolean("dark_mode", isDarkMode).apply()
                applyTheme()
            }
        }

        topHeaderBar.addView(storageBadgeBtn)
        topHeaderBar.addView(spacer)
        topHeaderBar.addView(themeToggleBtn)
        rootContainer.addView(topHeaderBar)

        pageScroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
            isFillViewport = true
        }

        val scrollContent = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(36, 8, 36, 28)
        }

        headerCard = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(24, 20, 24, 20)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, 0, 0, 20) }
        }

        val appIconView = ImageView(this).apply {
            setImageResource(R.drawable.app_logo)
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 28f
            }
            clipToOutline = true
            layoutParams = LinearLayout.LayoutParams(116, 116).apply {
                setMargins(0, 0, 24, 0)
            }
        }

        val titleCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

        titleText = TextView(this).apply {
            text = "Red Game Translate"
            textSize = 19f
            setTypeface(null, Typeface.BOLD)
        }

        subtitleText = TextView(this).apply {
            text = "Ren'Py & HTML APK Türkçe Çeviri Stüdyosu"
            textSize = 12f
            setPadding(0, 4, 0, 0)
        }

        titleCol.addView(titleText)
        titleCol.addView(subtitleText)
        headerCard.addView(appIconView)
        headerCard.addView(titleCol)
        scrollContent.addView(headerCard)

        buildTranslateTab()
        buildModelsTab()
        buildReadyApksTab()
        buildSystemTab()

        scrollContent.addView(pageTranslate)
        scrollContent.addView(pageModels)
        scrollContent.addView(pageReadyApks)
        scrollContent.addView(pageSystem)
        pageScroll.addView(scrollContent)
        rootContainer.addView(pageScroll)

        bottomNavBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(16, 14, 16, 18)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        navBtnTranslate = createNavButton("Çeviri", 0)
        navBtnModels = createNavButton("Modeller", 1)
        navBtnReadyApks = createNavButton("Hazır APK", 2)
        navBtnSystem = createNavButton("Sistem", 3)

        bottomNavBar.addView(navBtnTranslate)
        bottomNavBar.addView(navBtnModels)
        bottomNavBar.addView(navBtnReadyApks)
        bottomNavBar.addView(navBtnSystem)
        rootContainer.addView(bottomNavBar)

        setContentView(rootContainer)
    }

    private fun createNavButton(label: String, index: Int): Button {
        return Button(this).apply {
            text = label
            textSize = 11f
            isAllCaps = false
            setPadding(6, 0, 6, 0)
            layoutParams = LinearLayout.LayoutParams(0, 96, 1f).apply {
                setMargins(6, 0, 6, 0)
            }
            setOnClickListener { switchTab(index) }
        }
    }

    private fun switchTab(index: Int) {
        activeTabIndex = index
        pageTranslate.visibility = if (index == 0) View.VISIBLE else View.GONE
        pageModels.visibility = if (index == 1) View.VISIBLE else View.GONE
        pageReadyApks.visibility = if (index == 2) View.VISIBLE else View.GONE
        pageSystem.visibility = if (index == 3) View.VISIBLE else View.GONE
        if (index == 1) refreshInstalledModelsList()
        if (index == 2) refreshReadyApksList()
        if (index == 3) updateStorageStatusUI()
        applyTheme()
    }
    private fun buildTranslateTab() {
        pageTranslate = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }

        gameInfoCard = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(24, 20, 24, 20)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, 0, 0, 16) }
        }

        gameIconView = ImageView(this).apply {
            setImageResource(R.drawable.app_logo)
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 22f
            }
            clipToOutline = true
            layoutParams = LinearLayout.LayoutParams(96, 96).apply {
                setMargins(0, 0, 20, 0)
            }
        }

        val gameTextCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

        gameNameText = TextView(this).apply {
            text = "Henüz Oyun Seçilmedi"
            textSize = 15f
            setTypeface(null, Typeface.BOLD)
        }

        gameMetaText = TextView(this).apply {
            text = "Aşağıdaki butondan çevirmek istediğiniz .apk dosyasını seçin"
            textSize = 12f
            setPadding(0, 4, 0, 0)
        }

        gameTextCol.addView(gameNameText)
        gameTextCol.addView(gameMetaText)
        gameInfoCard.addView(gameIconView)
        gameInfoCard.addView(gameTextCol)
        pageTranslate.addView(gameInfoCard)

        btnSelectApk = Button(this).apply {
            text = "1. Oyun APK Dosyası Seç"
            textSize = 14f
            isAllCaps = false
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                112
            ).apply { setMargins(0, 0, 0, 18) }
            setOnClickListener { pickApkLauncher.launch("application/vnd.android.package-archive") }
        }
        pageTranslate.addView(btnSelectApk)

        modeCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 20, 24, 20)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, 0, 0, 20) }
        }

        modeTitleText = TextView(this).apply {
            text = "2. ÇEVİRİ MOTORU SEÇİMİ"
            textSize = 12f
            setTypeface(null, Typeface.BOLD)
            setPadding(0, 0, 0, 8)
        }

        modeGroup = RadioGroup(this).apply {
            orientation = RadioGroup.VERTICAL
            radioOnline = RadioButton(this@MainActivity).apply {
                id = 1
                text = "Çevrimiçi Motor (Ücretsiz & Hızlı)"
                isChecked = true
            }
            radioOffline = RadioButton(this@MainActivity).apply {
                id = 2
                text = "Çevrimdışı Yerel AI (NLLB-200 / OPUS)"
            }
            addView(radioOnline)
            addView(radioOffline)
        }

        modeCard.addView(modeTitleText)
        modeCard.addView(modeGroup)
        pageTranslate.addView(modeCard)

        btnStart = Button(this).apply {
            text = "3. TÜRKÇEYE ÇEVİR VE APK OLUŞTUR"
            textSize = 14f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                120
            ).apply { setMargins(0, 0, 0, 18) }
            setOnClickListener { startTranslationProcess() }
        }
        pageTranslate.addView(btnStart)

        progressCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 20, 24, 20)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, 0, 0, 16) }
        }

        val progTopRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        statusText = TextView(this).apply {
            text = "Hazır. Lütfen bir oyun APK'sı seçin."
            textSize = 13f
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

        progressPercentText = TextView(this).apply {
            text = "%0"
            textSize = 14f
            setTypeface(null, Typeface.BOLD)
        }

        progTopRow.addView(statusText)
        progTopRow.addView(progressPercentText)

        progressBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progress = 0
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, 12, 0, 0) }
        }

        progressCard.addView(progTopRow)
        progressCard.addView(progressBar)
        pageTranslate.addView(progressCard)

        btnInstallApk = Button(this).apply {
            text = "Çevrilen APK'yı Şimdi Kur"
            textSize = 14f
            isAllCaps = false
            visibility = View.GONE
            setTextColor(Color.WHITE)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                112
            )
            setOnClickListener {
                lastBuiltApkFile?.let { installSpecificApk(it) }
            }
        }
        pageTranslate.addView(btnInstallApk)
    }
    private fun buildModelsTab() {
        pageModels = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }

        modelsHeaderCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 20, 24, 20)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, 0, 0, 16) }
        }

        val mTitle = TextView(this).apply {
            text = "Çevrimdışı Yapay Zeka Modelleri"
            textSize = 16f
            setTypeface(null, Typeface.BOLD)
        }

        modelsDescText = TextView(this).apply {
            text = "İnternetsiz çeviri için ONNX formatındaki OPUS-MT veya NLLB-200 .zip paketlerini içe aktarın ve yönetin."
            textSize = 12f
            setPadding(0, 6, 0, 14)
        }

        btnImportModel = Button(this).apply {
            text = "+ Harici Yapay Zeka Modeli İçe Aktar (.zip)"
            textSize = 13f
            isAllCaps = false
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                108
            )
            setOnClickListener { importModelLauncher.launch("application/zip") }
        }

        modelsHeaderCard.addView(mTitle)
        modelsHeaderCard.addView(modelsDescText)
        modelsHeaderCard.addView(btnImportModel)
        pageModels.addView(modelsHeaderCard)

        modelsListContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        pageModels.addView(modelsListContainer)
    }

    private fun buildReadyApksTab() {
        pageReadyApks = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }

        readyHeaderCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 20, 24, 20)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, 0, 0, 16) }
        }

        readyTitleText = TextView(this).apply {
            text = "Çevrilmiş ve Yüklemeye Hazır APK'lar"
            textSize = 16f
            setTypeface(null, Typeface.BOLD)
        }

        readyDescText = TextView(this).apply {
            text = "Türkçeleştirilip imzalanan tüm oyun paketleri en yeniden en eskiye sırayla burada saklanır."
            textSize = 12f
            setPadding(0, 6, 0, 0)
        }

        readyHeaderCard.addView(readyTitleText)
        readyHeaderCard.addView(readyDescText)
        pageReadyApks.addView(readyHeaderCard)

        readyApksContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        pageReadyApks.addView(readyApksContainer)
    }

    private fun buildSystemTab() {
        pageSystem = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }

        shizukuCard = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(24, 20, 24, 20)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, 0, 0, 14) }
        }

        val shizukuTextCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                setMargins(0, 0, 16, 0)
            }
        }

        shizukuTitleText = TextView(this).apply {
            text = "Shizuku Gelişmiş Erişim"
            textSize = 15f
            setTypeface(null, Typeface.BOLD)
        }

        shizukuDescText = TextView(this).apply {
            text = "Android/data korumalı klasör erişimi için şalteri sağa kaydırın."
            textSize = 12f
            setPadding(0, 4, 0, 0)
        }

        shizukuSwitch = Switch(this).apply {
            isChecked = shizukuEnabledByUser
            scaleX = 1.15f
            scaleY = 1.15f
            setOnCheckedChangeListener { _, isChecked ->
                if (ignoreSwitchListener) return@setOnCheckedChangeListener
                shizukuEnabledByUser = isChecked
                getSharedPreferences("red_game_prefs", Context.MODE_PRIVATE)
                    .edit().putBoolean("shizuku_enabled", isChecked).apply()

                if (isChecked) {
                    syncShizukuSwitchState(requestPermissionIfNeeded = true)
                } else {
                    shizukuDescText.text = "Shizuku bağlantısı kullanıcı tarafından kapatıldı."
                    appendLog("[SHIZUKU] Kullanıcı tarafından devre dışı bırakıldı.")
                }
            }
        }

        shizukuTextCol.addView(shizukuTitleText)
        shizukuTextCol.addView(shizukuDescText)
        shizukuCard.addView(shizukuTextCol)
        shizukuCard.addView(shizukuSwitch)
        pageSystem.addView(shizukuCard)

        storageCard = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(24, 20, 24, 20)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, 0, 0, 18) }
        }

        val storageTextCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                setMargins(0, 0, 12, 0)
            }
        }

        storageCardTitle = TextView(this).apply {
            text = "Tüm Dosyalara Erişim"
            textSize = 15f
            setTypeface(null, Typeface.BOLD)
        }

        storageCardDesc = TextView(this).apply {
            text = "Durum kontrol ediliyor..."
            textSize = 12f
            setPadding(0, 4, 0, 0)
        }

        btnGrantStorage = Button(this).apply {
            text = "Ayarları Aç"
            textSize = 11f
            isAllCaps = false
            setPadding(20, 8, 20, 8)
            setOnClickListener { checkAllFilesPermission(openSettingsIfMissing = true) }
        }

        storageTextCol.addView(storageCardTitle)
        storageTextCol.addView(storageCardDesc)
        storageCard.addView(storageTextCol)
        storageCard.addView(btnGrantStorage)
        pageSystem.addView(storageCard)

        val logHeaderRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, 0, 0, 10) }
        }

        logTitleText = TextView(this).apply {
            text = "Tanı ve İşlem Günlüğü"
            textSize = 14f
            setTypeface(null, Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

        btnCopyLogs = Button(this).apply {
            text = "Logları Kopyala"
            textSize = 11f
            isAllCaps = false
            setOnClickListener {
                val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText("RedGameTranslateLogs", logTextView.text))
                Toast.makeText(this@MainActivity, "Günlük panoya kopyalandı!", Toast.LENGTH_SHORT).show()
            }
        }

        logHeaderRow.addView(logTitleText)
        logHeaderRow.addView(btnCopyLogs)
        pageSystem.addView(logHeaderRow)

        logScrollView = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                560
            )
            setPadding(24, 20, 24, 20)
        }

        logTextView = TextView(this).apply {
            text = "[SİSTEM] Red Game Translate hazır.\n"
            textSize = 12f
            typeface = Typeface.MONOSPACE
            setTextIsSelectable(true)
        }

        logScrollView.addView(logTextView)
        pageSystem.addView(logScrollView)
    }
    private fun updateGameInfoCard(apkFile: File) {
        try {
            val pm = packageManager
            val pkgInfo = pm.getPackageArchiveInfo(apkFile.absolutePath, 0)
            val sizeMb = apkFile.length() / (1024 * 1024)
            if (pkgInfo != null) {
                pkgInfo.applicationInfo?.sourceDir = apkFile.absolutePath
                pkgInfo.applicationInfo?.publicSourceDir = apkFile.absolutePath
                val appLabel = pkgInfo.applicationInfo?.loadLabel(pm)?.toString() ?: apkFile.name
                val appDrawable: Drawable? = pkgInfo.applicationInfo?.loadIcon(pm)
                if (appDrawable != null) {
                    gameIconView.setImageDrawable(appDrawable)
                } else {
                    gameIconView.setImageResource(R.drawable.app_logo)
                }
                gameNameText.text = appLabel
                gameMetaText.text = "${pkgInfo.packageName} • v${pkgInfo.versionName ?: "1.0"} • $sizeMb MB"
            } else {
                gameIconView.setImageResource(R.drawable.app_logo)
                gameNameText.text = apkFile.name
                gameMetaText.text = "Boyut: $sizeMb MB"
            }
        } catch (e: Exception) {
            gameIconView.setImageResource(R.drawable.app_logo)
            gameNameText.text = apkFile.name
        }
    }

    private fun refreshReadyApksList() {
        if (!::readyApksContainer.isInitialized) return
        readyApksContainer.removeAllViews()

        val outDir = getExternalFilesDir(null)
        val apks = outDir?.listFiles { file ->
            file.isFile && file.name.endsWith(".apk", ignoreCase = true)
        }?.sortedByDescending { it.lastModified() } ?: emptyList()

        if (::navBtnReadyApks.isInitialized) {
            navBtnReadyApks.text = if (apks.isNotEmpty()) "Hazır (${apks.size})" else "Hazır APK"
        }

        if (apks.isEmpty()) {
            val emptyCard = TextView(this).apply {
                text = "Henüz çevirisi tamamlanmış bir APK bulunmuyor. İlk oyununuzu çevirdiğinizde burada listelenecek."
                textSize = 12f
                setPadding(24, 24, 24, 24)
                background = makeRoundedCard(
                    if (isDarkMode) "#1C1E24" else "#FFFFFF",
                    if (isDarkMode) "#2E323B" else "#DCD3C6",
                    20f
                )
                setTextColor(Color.parseColor(if (isDarkMode) "#ADB5BD" else "#5C534B"))
            }
            readyApksContainer.addView(emptyCard)
            return
        }

        val pm = packageManager
        val dateFormat = SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.getDefault())

        apks.forEachIndexed { index, apkFile ->
            val sizeMb = apkFile.length() / (1024 * 1024)
            val dateStr = dateFormat.format(Date(apkFile.lastModified()))
            var displayTitle = apkFile.name
            var iconDrawable: Drawable? = null

            try {
                val pkgInfo = pm.getPackageArchiveInfo(apkFile.absolutePath, 0)
                if (pkgInfo != null) {
                    pkgInfo.applicationInfo?.sourceDir = apkFile.absolutePath
                    pkgInfo.applicationInfo?.publicSourceDir = apkFile.absolutePath
                    displayTitle = pkgInfo.applicationInfo?.loadLabel(pm)?.toString() ?: apkFile.name
                    iconDrawable = pkgInfo.applicationInfo?.loadIcon(pm)
                }
            } catch (_: Exception) { }

            val card = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(20, 18, 16, 18)
                background = makeRoundedCard(
                    if (isDarkMode) "#1C1E24" else "#FFFFFF",
                    if (index == 0) "#2F9E44" else (if (isDarkMode) "#2E323B" else "#DCD3C6"),
                    20f
                )
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(0, 0, 0, 12) }
            }

            val iconIv = ImageView(this).apply {
                if (iconDrawable != null) setImageDrawable(iconDrawable) else setImageResource(R.drawable.app_logo)
                scaleType = ImageView.ScaleType.CENTER_CROP
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = 18f
                }
                clipToOutline = true
                layoutParams = LinearLayout.LayoutParams(88, 88).apply {
                    setMargins(0, 0, 16, 0)
                }
            }

            val infoCol = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    setMargins(0, 0, 10, 0)
                }
            }

            val nameTv = TextView(this).apply {
                text = "#${index + 1} • $displayTitle"
                textSize = 14f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.parseColor(if (isDarkMode) "#F8F9FA" else "#1F1B18"))
            }

            val metaTv = TextView(this).apply {
                text = "$sizeMb MB • $dateStr\n${apkFile.name}"
                textSize = 11f
                setPadding(0, 4, 0, 0)
                setTextColor(Color.parseColor(if (isDarkMode) "#ADB5BD" else "#5C534B"))
            }

            val btnCol = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
            }

            val btnKur = Button(this).apply {
                text = "Kur"
                textSize = 11f
                isAllCaps = false
                setTextColor(Color.WHITE)
                background = makeRoundedCard("#1E7E34", "#155724", 14f)
                layoutParams = LinearLayout.LayoutParams(132, 76).apply {
                    setMargins(0, 0, 0, 8)
                }
                setOnClickListener { installSpecificApk(apkFile) }
            }

            val btnSil = Button(this).apply {
                text = "Sil"
                textSize = 11f
                isAllCaps = false
                setTextColor(Color.parseColor("#FF6B6B"))
                background = makeRoundedCard(if (isDarkMode) "#252830" else "#F3EFEA", "#3A3F4B", 14f)
                layoutParams = LinearLayout.LayoutParams(132, 72)
                setOnClickListener {
                    apkFile.delete()
                    appendLog("[APK] Hazır listeden silindi: ${apkFile.name}")
                    refreshReadyApksList()
                }
            }

            infoCol.addView(nameTv)
            infoCol.addView(metaTv)
            btnCol.addView(btnKur)
            btnCol.addView(btnSil)

            card.addView(iconIv)
            card.addView(infoCol)
            card.addView(btnCol)
            readyApksContainer.addView(card)
        }
    }

    private fun refreshInstalledModelsList() {
        if (!::modelsListContainer.isInitialized) return
        modelsListContainer.removeAllViews()
        val modelsDir = File(filesDir, "ai_models")
        val folders = if (modelsDir.exists()) {
            modelsDir.listFiles()?.filter { it.isDirectory } ?: emptyList()
        } else emptyList()

        val models = if (folders.isNotEmpty()) folders else {
            if (modelsDir.exists() && (modelsDir.listFiles()?.isNotEmpty() == true)) listOf(modelsDir) else emptyList()
        }

        if (models.isEmpty()) {
            val emptyCard = TextView(this).apply {
                text = "Henüz yüklü çevrimdışı model bulunmuyor. Yukarıdaki butondan ONNX .zip paketi içe aktarabilirsiniz."
                textSize = 12f
                setPadding(24, 24, 24, 24)
                background = makeRoundedCard(
                    if (isDarkMode) "#1C1E24" else "#FFFFFF",
                    if (isDarkMode) "#2E323B" else "#DCD3C6",
                    20f
                )
                setTextColor(Color.parseColor(if (isDarkMode) "#ADB5BD" else "#5C534B"))
            }
            modelsListContainer.addView(emptyCard)
            radioOffline.text = "Çevrimdışı Yerel AI (Model Yok)"
            return
        }

        if (selectedOfflineModelName == null || models.none { it.name == selectedOfflineModelName }) {
            selectedOfflineModelName = models.first().name
        }
        radioOffline.text = "Çevrimdışı Yerel AI (Aktif: $selectedOfflineModelName)"

        for (dir in models) {
            val sizeMb = dir.walkTopDown().filter { it.isFile }.sumOf { it.length() } / (1024 * 1024)
            val isSelected = dir.name == selectedOfflineModelName

            val card = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(22, 18, 18, 18)
                background = makeRoundedCard(
                    if (isSelected) (if (isDarkMode) "#2A1719" else "#FDECEC") else (if (isDarkMode) "#1C1E24" else "#FFFFFF"),
                    if (isSelected) "#E05252" else (if (isDarkMode) "#2E323B" else "#DCD3C6"),
                    20f
                )
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(0, 0, 0, 12) }
            }

            val infoCol = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                setOnClickListener {
                    selectedOfflineModelName = dir.name
                    radioOffline.isChecked = true
                    appendLog("[MODEL] Aktif yerel model seçildi: ${dir.name}")
                    refreshInstalledModelsList()
                }
            }

            val nameTv = TextView(this).apply {
                text = (if (isSelected) "✔ [AKTİF] " else "") + dir.name
                textSize = 14f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.parseColor(if (isDarkMode) "#F8F9FA" else "#1F1B18"))
            }

            val sizeTv = TextView(this).apply {
                text = "Boyut: $sizeMb MB • Seçmek için dokunun"
                textSize = 11f
                setPadding(0, 4, 0, 0)
                setTextColor(Color.parseColor(if (isDarkMode) "#ADB5BD" else "#5C534B"))
            }

            val delBtn = Button(this).apply {
                text = "Sil"
                textSize = 11f
                isAllCaps = false
                setTextColor(Color.parseColor("#FF6B6B"))
                background = makeRoundedCard(if (isDarkMode) "#252830" else "#F3EFEA", "#3A3F4B", 14f)
                layoutParams = LinearLayout.LayoutParams(130, 84)
                setOnClickListener {
                    dir.deleteRecursively()
                    if (selectedOfflineModelName == dir.name) selectedOfflineModelName = null
                    appendLog("[MODEL] Silindi: ${dir.name}")
                    refreshInstalledModelsList()
                }
            }

            infoCol.addView(nameTv)
            infoCol.addView(sizeTv)
            card.addView(infoCol)
            card.addView(delBtn)
            modelsListContainer.addView(card)
        }
    }
    private fun makeRoundedCard(fillHex: String, strokeHex: String, radiusDp: Float = 22f): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radiusDp
            setColor(Color.parseColor(fillHex))
            setStroke(2, Color.parseColor(strokeHex))
        }
    }

    private fun applyTheme() {
        val redAccent = Color.parseColor("#B72424")
        progressBar.progressTintList = ColorStateList.valueOf(redAccent)
        btnStart.background = makeRoundedCard("#B72424", "#8E1919", 22f)
        btnInstallApk.background = makeRoundedCard("#1E7E34", "#155724", 22f)

        val cardBg = if (isDarkMode) "#1C1E24" else "#FFFFFF"
        val cardBorder = if (isDarkMode) "#2E323B" else "#DCD3C6"
        val titleCol = Color.parseColor(if (isDarkMode) "#F8F9FA" else "#1F1B18")
        val subCol = Color.parseColor(if (isDarkMode) "#ADB5BD" else "#5C534B")

        window.statusBarColor = Color.parseColor(if (isDarkMode) "#121316" else "#F5F1EB")
        rootContainer.setBackgroundColor(Color.parseColor(if (isDarkMode) "#121316" else "#F5F1EB"))
        bottomNavBar.setBackgroundColor(Color.parseColor(if (isDarkMode) "#181A20" else "#EAE3D9"))

        themeToggleBtn.text = if (isDarkMode) "☀ Gündüz" else "🌙 Gece"
        themeToggleBtn.setTextColor(titleCol)
        themeToggleBtn.background = makeRoundedCard(if (isDarkMode) "#22252B" else "#EAE3D9", cardBorder, 32f)

        headerCard.background = makeRoundedCard(if (isDarkMode) "#1C1E24" else "#EFE9E0", cardBorder, 24f)
        titleText.setTextColor(titleCol)
        subtitleText.setTextColor(subCol)

        gameInfoCard.background = makeRoundedCard(cardBg, cardBorder, 22f)
        gameNameText.setTextColor(titleCol)
        gameMetaText.setTextColor(subCol)

        btnSelectApk.setTextColor(titleCol)
        btnSelectApk.background = makeRoundedCard(if (isDarkMode) "#222630" else "#FFFFFF", cardBorder, 20f)

        modeCard.background = makeRoundedCard(cardBg, cardBorder, 22f)
        modeTitleText.setTextColor(subCol)
        radioOnline.setTextColor(titleCol)
        radioOffline.setTextColor(titleCol)
        radioOnline.buttonTintList = ColorStateList.valueOf(Color.parseColor("#E05252"))
        radioOffline.buttonTintList = ColorStateList.valueOf(Color.parseColor("#E05252"))

        progressCard.background = makeRoundedCard(cardBg, cardBorder, 22f)
        statusText.setTextColor(titleCol)
        progressPercentText.setTextColor(Color.parseColor("#E05252"))

        modelsHeaderCard.background = makeRoundedCard(cardBg, cardBorder, 22f)
        (modelsHeaderCard.getChildAt(0) as? TextView)?.setTextColor(titleCol)
        modelsDescText.setTextColor(subCol)
        btnImportModel.setTextColor(titleCol)
        btnImportModel.background = makeRoundedCard(if (isDarkMode) "#222630" else "#F5F1EB", cardBorder, 18f)

        readyHeaderCard.background = makeRoundedCard(cardBg, cardBorder, 22f)
        readyTitleText.setTextColor(titleCol)
        readyDescText.setTextColor(subCol)

        shizukuCard.background = makeRoundedCard(cardBg, cardBorder, 22f)
        shizukuTitleText.setTextColor(titleCol)
        shizukuDescText.setTextColor(subCol)

        storageCard.background = makeRoundedCard(cardBg, cardBorder, 22f)
        storageCardTitle.setTextColor(titleCol)
        storageCardDesc.setTextColor(subCol)
        btnGrantStorage.setTextColor(titleCol)
        btnGrantStorage.background = makeRoundedCard(if (isDarkMode) "#252830" else "#EAE3D9", cardBorder, 16f)

        logTitleText.setTextColor(titleCol)
        btnCopyLogs.setTextColor(titleCol)
        btnCopyLogs.background = makeRoundedCard(if (isDarkMode) "#22252B" else "#EAE3D9", cardBorder, 16f)
        logScrollView.background = makeRoundedCard("#0D0E11", "#2B303A", 20f)
        logTextView.setTextColor(Color.parseColor("#D8DEE9"))

        val navButtons = listOf(navBtnTranslate, navBtnModels, navBtnReadyApks, navBtnSystem)
        navButtons.forEachIndexed { idx, btn ->
            val active = idx == activeTabIndex
            btn.setTextColor(if (active) Color.WHITE else subCol)
            btn.background = makeRoundedCard(
                if (active) "#B72424" else (if (isDarkMode) "#22252B" else "#DFD6C9"),
                if (active) "#E05252" else cardBorder,
                18f
            )
        }

        updateStorageStatusUI()
        if (activeTabIndex == 1) refreshInstalledModelsList()
        if (activeTabIndex == 2) refreshReadyApksList()
    }

    private fun appendLog(message: String) {
        val time = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())
        runOnUiThread {
            logTextView.append("\n[$time] $message\n")
            logScrollView.post { logScrollView.fullScroll(View.FOCUS_DOWN) }
        }
    }

    private fun updateProgress(percent: Int, text: String) {
        runOnUiThread {
            progressBar.progress = percent
            progressPercentText.text = "%$percent"
            statusText.text = text
        }
    }

    private fun startTranslationProcess() {
        val inputApk = selectedApkFile
        if (inputApk == null || !inputApk.exists()) {
            appendLog("[UYARI] Önce '1. Oyun APK Dosyası Seç' butonundan bir oyun seçin.")
            Toast.makeText(this, "Önce bir APK dosyası seçmelisiniz!", Toast.LENGTH_SHORT).show()
            return
        }

        val mode = if (modeGroup.checkedRadioButtonId == 2) "offline" else "online"
        val rawOutput = File(cacheDir, "translated_unsigned.apk")
        val safeGameName = gameNameText.text.toString()
            .replace(Regex("[^a-zA-Z0-9_-]"), "_")
            .take(24)
            .ifBlank { "Oyun" }
        val finalSignedApk = File(getExternalFilesDir(null), "${safeGameName}_TR_${System.currentTimeMillis()}.apk")
        val workDir = File(cacheDir, "work_dir").absolutePath
        val modelsDir = File(filesDir, "ai_models").absolutePath

        btnInstallApk.visibility = View.GONE
        updateProgress(10, "Çeviri başlatıldı ($mode)...")
        appendLog("[İŞLEM] Çeviri başladı (Mod: ${mode.uppercase()})...")

        thread {
            try {
                val py = Python.getInstance()
                val bridge = py.getModule("engine_bridge")

                updateProgress(35, "Oyun metinleri ayrıştırılıyor ve çevriliyor...")
                bridge.callAttr(
                    "start_apk_translation",
                    inputApk.absolutePath,
                    rawOutput.absolutePath,
                    mode,
                    workDir,
                    modelsDir,
                    null
                )

                updateProgress(85, "APK dijital olarak imzalanıyor...")
                appendLog("[4/4] APK dosyasına Android v1+v2 dijital imzası atılıyor...")

                signApkFile(rawOutput, finalSignedApk)
                lastBuiltApkFile = finalSignedApk

                runOnUiThread {
                    updateProgress(100, "Tamamlandı! Hazır APK'lar sekmesine eklendi.")
                    btnInstallApk.visibility = View.VISIBLE
                    refreshReadyApksList()
                    appendLog("[BAŞARILI] Çevrilmiş APK oluşturuldu!\nKayıt Yolu: ${finalSignedApk.absolutePath}")
                }
            } catch (e: Exception) {
                runOnUiThread {
                    updateProgress(0, "İşlem hata ile durdu! Günlüğü kontrol edin.")
                    appendLog("[HATA] ${e.message ?: "Bilinmeyen hata oluştu."}")
                }
            }
        }
    }

    private fun installSpecificApk(apk: File) {
        try {
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(Uri.fromFile(apk), "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            startActivity(intent)
        } catch (e: Exception) {
            AlertDialog.Builder(this)
                .setTitle("Yüklemeye Hazır APK")
                .setMessage("Dosya yolu:\n\n${apk.absolutePath}\n\nDosya yöneticinizden bu konuma gidip dokunarak kurabilirsiniz.")
                .setPositiveButton("Tamam", null)
                .show()
        }
    }

    private fun signApkFile(inputApk: File, outputApk: File) {
        try {
            val keyGen = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }
            val keyPair = keyGen.generateKeyPair()
            val cert = SelfSignedCertGenerator.generate(keyPair.private, keyPair.public)

            val signerConfig = ApkSigner.SignerConfig.Builder(
                "ceviri_key",
                keyPair.private,
                listOf(cert)
            ).build()

            ApkSigner.Builder(listOf(signerConfig))
                .setInputApk(inputApk)
                .setOutputApk(outputApk)
                .setV1SigningEnabled(true)
                .setV2SigningEnabled(true)
                .build()
                .sign()
        } catch (e: Exception) {
            throw RuntimeException(
                "[HATA TÜRÜ: APK İmzalama Hatası]\n" +
                "• SEBEP: Çevrilen APK paketine dijital sertifika eklenirken hata oluştu (${e.message}).\n" +
                "• ÇÖZÜM: Telefon depolama alanınızda yeterli boş yer olduğundan emin olun."
            )
        }
    }

    private fun updateStorageStatusUI() {
        val granted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Environment.isExternalStorageManager()
        } else true

        if (granted) {
            storageBadgeBtn.text = "Depolama: Açık"
            storageBadgeBtn.setTextColor(Color.parseColor("#51CF66"))
            storageBadgeBtn.background = makeRoundedCard(if (isDarkMode) "#17261C" else "#E6F4EA", "#2F9E44", 32f)
            if (::storageCardDesc.isInitialized) {
                storageCardDesc.text = "Aktif • Tüm dahili depolama dizinlerine erişim açık."
            }
        } else {
            storageBadgeBtn.text = "Depolama: İzin Ver"
            storageBadgeBtn.setTextColor(Color.parseColor("#FF6B6B"))
            storageBadgeBtn.background = makeRoundedCard(if (isDarkMode) "#2B181A" else "#FDECEC", "#E05252", 32f)
            if (::storageCardDesc.isInitialized) {
                storageCardDesc.text = "Kapalı • İzin vermek için sağdaki butona dokunun."
            }
        }
    }

    private fun checkAllFilesPermission(openSettingsIfMissing: Boolean) {
        updateStorageStatusUI()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && !Environment.isExternalStorageManager()) {
            appendLog("[İZİN] Tüm dosyalara erişim izni kapalı.")
            if (openSettingsIfMissing) {
                try {
                    val intent = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION).apply {
                        data = Uri.parse("package:$packageName")
                    }
                    startActivity(intent)
                } catch (e: Exception) {
                    startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
                }
            }
        } else {
            appendLog("[SİSTEM] Tüm dosyalara erişim izni aktif.")
        }
    }

    private fun syncShizukuSwitchState(requestPermissionIfNeeded: Boolean) {
        try {
            if (Shizuku.pingBinder()) {
                if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) {
                    setSwitchSilently(true)
                    shizukuDescText.text = "Bağlı ve yetkili • Android/data erişimi aktif."
                    appendLog("[SHIZUKU] Bağlantı aktif ve yetki onaylı.")
                } else if (requestPermissionIfNeeded) {
                    shizukuDescText.text = "Yetki onayı bekleniyor..."
                    appendLog("[SHIZUKU] Shizuku servisi algılandı, yetki onayı isteniyor...")
                    Shizuku.requestPermission(1001)
                } else {
                    setSwitchSilently(false)
                    shizukuDescText.text = "Yetki onaylanmadı • Bağlanmak için şalteri açın."
                }
            } else {
                setSwitchSilently(false)
                shizukuDescText.text = "Arka planda çalışan Shizuku servisi bulunamadı."
                appendLog("[SHIZUKU] Arka planda çalışan Shizuku servisi bulunamadı.")
            }
        } catch (e: Exception) {
            setSwitchSilently(false)
            shizukuDescText.text = "Shizuku kontrol edilemedi: ${e.message}"
        }
    }

    private fun setSwitchSilently(checked: Boolean) {
        ignoreSwitchListener = true
        shizukuSwitch.isChecked = checked
        ignoreSwitchListener = false
    }
}
