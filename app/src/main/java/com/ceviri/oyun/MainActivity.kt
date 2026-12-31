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
import android.os.StatFs
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import com.android.apksig.ApkVerifier
import com.chaquo.python.PyObject
import com.chaquo.python.Python
import com.chaquo.python.android.AndroidPlatform
import java.io.File
import java.io.FileOutputStream
import java.security.KeyPairGenerator
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import org.json.JSONArray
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
    private var isTranslating: Boolean = false
    private var lastErrorCode: String = ""
    private var lastProgressPercent: Int = 0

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
    private lateinit var pageDiagnostics: LinearLayout
    private lateinit var pageLibrary: LinearLayout
    private lateinit var libraryStatsText: TextView
    private lateinit var librarySearchInput: EditText
    private lateinit var libraryFilterSpinner: Spinner
    private lateinit var libraryEntriesContainer: LinearLayout

    private lateinit var gameInfoCard: LinearLayout
    private lateinit var gameIconView: ImageView
    private lateinit var gameNameText: TextView
    private lateinit var gameMetaText: TextView
    private lateinit var btnSelectApk: Button
    private lateinit var languageCard: LinearLayout
    private lateinit var renpyMode: Spinner
    private lateinit var sourceLangSpinner: Spinner
    private lateinit var targetLangSpinner: Spinner
    private lateinit var onlineProviderSpinner: Spinner
    private lateinit var homeModelSpinner: Spinner
    private val languageOptions = listOf(
        "English" to "en", "Deutsch (Almanca)" to "de", "Türkçe" to "tr",
        "Français" to "fr", "Español" to "es", "Italiano" to "it",
        "Português" to "pt", "Русский" to "ru", "日本語" to "ja",
        "한국어" to "ko", "中文 (简体)" to "zh-CN", "العربية" to "ar"
    )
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
    private lateinit var liveDetailText: TextView

    private lateinit var errorSolverCard: LinearLayout
    private lateinit var errorSolverTitle: TextView
    private lateinit var errorSolverBody: TextView
    private lateinit var btnAutoFixRetry: Button
    private lateinit var btnInstallApk: Button

    private lateinit var modelsHeaderCard: LinearLayout
    private lateinit var modelsDescText: TextView
    private lateinit var btnImportModel: Button
    private lateinit var btnTestModel: Button
    private lateinit var modelsListContainer: LinearLayout

    private lateinit var readyHeaderCard: LinearLayout
    private lateinit var readyTitleText: TextView
    private lateinit var readyDescText: TextView
    private lateinit var readyApksContainer: LinearLayout

    private lateinit var shizukuCard: LinearLayout
    private lateinit var shizukuTitleText: TextView
    private lateinit var shizukuDescText: TextView
    private lateinit var shizukuSwitch: Switch
    private lateinit var storageCard: LinearLayout
    private lateinit var storageCardTitle: TextView
    private lateinit var storageCardDesc: TextView
    private lateinit var btnGrantStorage: Button
    private lateinit var bottomNavBar: LinearLayout
    private lateinit var navBtnTranslate: Button
    private lateinit var navBtnModels: Button
    private lateinit var navBtnReadyApks: Button
    private lateinit var navBtnSystem: Button
    private lateinit var navBtnDiagnostics: Button
    private lateinit var navBtnLibrary: Button
    private var libraryLoadToken: Int = 0
    private var showGlossaryView: Boolean = false
    private var showTechnicalView: Boolean = false
    private lateinit var diagnosticsSummaryText: TextView
    private lateinit var diagnosticsLogView: TextView
    private lateinit var diagnosticsLogScrollView: ScrollView

    private val pickApkLauncher = registerForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri == null) hideLoading()
        uri?.let {
            showLoading("APK hazırlanıyor...")
            selectedApkFile = null
            btnStart.visibility = View.GONE
            btnStart.isEnabled = false
            errorSolverCard.visibility = View.GONE
            btnInstallApk.visibility = View.GONE
            updateProgress(0, "APK dosyası çalışma alanına aktarılıyor...", "Ne Yapılıyor: Seçilen APK paketi güvenli geçici belleğe kopyalanıyor.")
            thread {
                try {
                    val dest = getBestInputApkTarget()
                    if (dest.exists()) dest.delete()
                    val totalBytes = contentResolver.openAssetFileDescriptor(it, "r")?.use { afd -> afd.length } ?: -1L

                    contentResolver.openInputStream(it)?.use { input ->
                        FileOutputStream(dest).use { output ->
                            val buf = ByteArray(1024 * 1024)
                            var copied = 0L
                            var lastUiUpdate = 0L
                            while (true) {
                                val read = input.read(buf)
                                if (read == -1) break
                                output.write(buf, 0, read)
                                copied += read
                                val now = System.currentTimeMillis()
                                if (now - lastUiUpdate > 250L) {
                                    lastUiUpdate = now
                                    val copiedMb = copied / (1024 * 1024)
                                    val pct = if (totalBytes > 0) ((copied * 100) / totalBytes).toInt().coerceIn(1, 99) else 50
                                    val totalStr = if (totalBytes > 0) " / ${totalBytes / (1024 * 1024)} MB" else ""
                                    showLoading("APK yükleniyor: $copiedMb$totalStr MB")
                                    updateProgress(pct, "APK kopyalanıyor: $copiedMb$totalStr MB", "Ne Yapılıyor: Paket disk üzerine aktarılıyor (${dest.parentFile?.name}).")
                                }
                            }
                        }
                    }

                    selectedApkFile = dest
                    lastBuiltApkFile = null
                    val sizeMb = dest.length() / (1024 * 1024)
                    showLoading("Oyun bilgileri okunuyor...")
                    updateGameInfoCard(dest) // ağır iş: arka planda çalışır
                    runOnUiThread {
                        hideLoading()
                        btnSelectApk.text = "APK değiştir"
                        btnStart.isEnabled = true
                        if (activeTabIndex == 0) btnStart.visibility = View.VISIBLE
                        errorSolverCard.visibility = View.GONE
                        btnInstallApk.visibility = View.GONE
                        updateProgress(0, "Çeviriye hazır", dest.name + "  •  " + sizeMb + " MB")
                        appendLog("[APK] Seçildi: ${gameNameText.text} ($sizeMb MB)")
                    }
                } catch (e: Exception) {
                    runOnUiThread {
                        hideLoading()
                        selectedApkFile = null
                        btnStart.isEnabled = false
                        showErrorSolver("STORAGE_COPY", "APK Kopyalama Hatası", "Dosya kopyalanırken depolama veya okuma hatası oluştu: ${e.message}")
                        appendLog("[HATA] APK okunamadı: ${e.message}")
                    }
                }
            }
        }
    }

    private val importModelLauncher = registerForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        uri?.let {
            updateProgress(5, "Model paketi kopyalanıyor...", "Ne Yapılıyor: Seçilen ZIP arşivi geçici alana aktarılıyor.")
            appendLog("[MODEL] Harici model ZIP paketi kopyalanıyor...")
            thread {
                try {
                    val zipFile = File(getBestTempDir(), "imported_model.zip")
                    if (zipFile.exists()) zipFile.delete()
                    contentResolver.openInputStream(it)?.use { input ->
                        FileOutputStream(zipFile).use { output -> input.copyTo(output) }
                    }
                    updateProgress(45, "Model dosyaları çıkartılıyor...", "Ne Yapılıyor: encoder_model.onnx, decoder_model.onnx ve vocab.json doğrulanıyor.")
                    val py = Python.getInstance()
                    val bridge = py.getModule("engine_bridge")
                    val modelsDir = File(filesDir, "ai_models").absolutePath
                    val manager = bridge.callAttr("OfflineModelManager", modelsDir)
                    manager.callAttr("import_model_zip", zipFile.absolutePath)
                    zipFile.delete()

                    runOnUiThread {
                        updateProgress(0, "Model paketi içe aktarıldı — gerçek test bekliyor", "Ne Yapılıyor: Dosya yapısı kontrol edildi. Modelin gerçekten çeviri yaptığı, Modeller sekmesindeki test tamamlanana kadar doğrulanmış sayılmayacak.")
                        appendLog("[MODEL] Paket içe aktarıldı. Gerçek çeviri testi henüz yapılmadı.")
                        refreshInstalledModelsList()
                    }
                } catch (e: Exception) {
                    runOnUiThread {
                        updateProgress(0, "Model Yükleme Başarısız!", e.message ?: "Bilinmeyen hata")
                        switchTab(0)
                        showErrorSolver("MODEL_IMPORT", "Model Paketi Hatası", e.message ?: "ZIP içinde desteklenen encoder/decoder ve tokenizer dosyaları bulunamadı.")
                        appendLog("[HATA] ${e.message ?: "Bilinmeyen model hatası."}")
                    }
                }
            }

        }
    }

    private val importLibraryLauncher = registerForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        uri?.let { source ->
            thread {
                try {
                    val payload = contentResolver.openInputStream(source)?.use { input ->
                        input.bufferedReader().readText()
                    } ?: throw IllegalStateException("Kütüphane dosyası okunamadı.")
                    val bridge = Python.getInstance().getModule("engine_bridge")
                    val result = bridge.callAttr(
                        "translation_library_import_json",
                        libraryDatabasePath(),
                        payload,
                    ).toString()
                    runOnUiThread {
                        val root = org.json.JSONObject(result)
                        val imported = root.optInt("imported_translations")
                        val terms = root.optInt("imported_glossary")
                        libraryStatsText.text = "İçe aktarıldı: $imported çeviri • $terms terim"
                        refreshLibraryEntries()
                        Toast.makeText(this, "Kütüphane içe aktarıldı.", Toast.LENGTH_LONG).show()
                    }
                } catch (e: Exception) {
                    runOnUiThread {
                        Toast.makeText(this, "Kütüphane içe aktarılamadı: ${e.message}", Toast.LENGTH_LONG).show()
                    }
                }
            }
        }
    }

    private fun getFreeSpaceMb(dir: File): Long {
        return try {
            if (!dir.exists()) dir.mkdirs()
            val stat = StatFs(dir.absolutePath)
            (stat.availableBlocksLong * stat.blockSizeLong) / (1024 * 1024)
        } catch (_: Exception) {
            0L
        }
    }

    private fun getBestTempDir(): File {
        val extDir = getExternalFilesDir("temp_workspace")
        val intFree = getFreeSpaceMb(cacheDir)
        val extFree = if (extDir != null) getFreeSpaceMb(extDir) else 0L
        val chosen = if (extDir != null && extFree > intFree) extDir else cacheDir
        if (!chosen.exists()) chosen.mkdirs()
        return chosen
    }

    private fun getBestInputApkTarget(): File {
        return File(getBestTempDir(), "input_game.apk")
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
        loadPersistedLogs()
        ensureBundledTozModel()
        applyTheme()
        switchTab(0)
        refreshInstalledModelsList()
        refreshReadyApksList()
        checkAllFilesPermission(openSettingsIfMissing = false)
        syncShizukuSwitchState(requestPermissionIfNeeded = shizukuEnabledByUser)
    }

    override fun onResume() {
        super.onResume()
        updateStorageStatusUI()
        if (shizukuEnabledByUser) {
            syncShizukuSwitchState(requestPermissionIfNeeded = false)
        }
    }

    private fun ensureBundledTozModel() {
        val modelName = "toz-cevir-1-android-onnx"
        val targetDir = File(filesDir, "ai_models/$modelName")
        val required = mapOf(
            "config.json" to "783f3b7647334c0576540b20609b98872c61c5ac44a98e84fb03c1ffdd4177a1",
            "encoder.int8.onnx" to "e9f35d14c0cfb9cf13f344a350ffe7e2dbe5f5d0bc9d76977be76259cb131699",
            "decoder.int8.onnx" to "ea453a0c5778ba5a28a06223a456583ace1c6c2240c1fbd904ba16e9c1f49b48",
            "tokenizer.model" to "1c41bf316152821dbb7e547cd7da306433149005f5e49e235b36eb623a3e8cb1",
        )
        try {
            if (!targetDir.isDirectory && !targetDir.mkdirs()) {
                throw IllegalStateException("Gömülü model klasörü oluşturulamadı.")
            }
            val assetPrefix = "toz-cevir-1-android-onnx"
            for ((name, expectedSha256) in required) {
                val target = File(targetDir, name)
                if (target.isFile && sha256(target) == expectedSha256) continue
                val temporary = File(targetDir, "$name.tmp")
                assets.open("$assetPrefix/$name").use { input ->
                    FileOutputStream(temporary).use { output -> input.copyTo(output) }
                }
                if (sha256(temporary) != expectedSha256) {
                    temporary.delete()
                    throw IllegalStateException("Gömülü model dosyasının bütünlüğü doğrulanamadı: $name")
                }
                if (target.exists() && !target.delete()) {
                    temporary.delete()
                    throw IllegalStateException("Eski model dosyası değiştirilemedi: $name")
                }
                if (!temporary.renameTo(target)) {
                    temporary.delete()
                    throw IllegalStateException("Model dosyası yerine taşınamadı: $name")
                }
            }

            if (required.all { (name, hash) ->
                    val file = File(targetDir, name)
                    file.isFile && sha256(file) == hash
                }) {
                selectedOfflineModelName = modelName
                getSharedPreferences("red_game_prefs", Context.MODE_PRIVATE)
                    .edit().putString("selected_offline_model", modelName).apply()
                appendLog("[MODEL] Töz-Çevir-1 uygulama içine gömülü model olarak hazırlandı.")
            }
        } catch (e: Exception) {
            targetDir.deleteRecursively()
            selectedOfflineModelName = null
            appendLog("[MODEL] Gömülü model çıkarılırken hata: ${e.message}")
            if (::modelsDescText.isInitialized) {
                modelsDescText.text = "Gömülü Töz-Çevir-1 modeli doğrulanamadı: ${e.message}"
            }
        }
    }

    private fun sha256(file: File): String {
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(1024 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { byte -> "%02x".format(byte) }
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
            setPadding(dp(16), dp(10), dp(10), dp(10))
        }

        storageBadgeBtn = Button(this).apply {
            text = "Depolama: Kontrol..."
            textSize = 11f
            isAllCaps = false
            setPadding(24, 8, 24, 8)
            setOnClickListener { checkAllFilesPermission(openSettingsIfMissing = true) }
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

        // Compact brand header: keep the app identity without wasting the first screen.
        headerCard = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(14, 12, 14, 12)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, 0, 0, 14) }
        }

        val appIconView = ImageView(this).apply {
            setImageResource(R.drawable.app_logo)
            (drawable as? android.graphics.drawable.BitmapDrawable)?.setMipMap(true)
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 14f
            }
            clipToOutline = true
            layoutParams = LinearLayout.LayoutParams(52, 52).apply {
                setMargins(0, 0, 14, 0)
            }
        }

        val titleCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

        titleText = TextView(this).apply {
            text = if (resources.configuration.screenWidthDp < 370) "Red Game" else "Red Game Translate"
            textSize = 17f
            setTypeface(null, Typeface.BOLD)
            maxLines = 1
        }

        subtitleText = TextView(this).apply {
            text = "APK Oyun Çeviri Stüdyosu"
            textSize = 11f
            maxLines = 1
            setPadding(0, 3, 0, 0)
        }

        titleCol.addView(titleText)
        titleCol.addView(subtitleText)
        headerCard.addView(appIconView)
        headerCard.addView(titleCol)
        topHeaderBar.setPadding(dp(16), dp(8), dp(8), dp(8))
        headerCard.setPadding(0,0,0,0)
        appIconView.layoutParams = LinearLayout.LayoutParams(dp(38),dp(38)).apply { marginEnd = dp(10) }
        titleText.textSize = 15f
        subtitleText.textSize = 12f
        topHeaderBar.addView(headerCard, LinearLayout.LayoutParams(0,-2,1f))
        scrollContent.setPadding(dp(16),dp(6),dp(16),dp(16))

        buildTranslateTab()
        buildModelsTab()
        buildReadyApksTab()
        buildSystemTab()
        buildDiagnosticsTab()
        buildLibraryTab()

        scrollContent.addView(pageTranslate)
        scrollContent.addView(pageModels)
        scrollContent.addView(pageReadyApks)
        scrollContent.addView(pageSystem)
        scrollContent.addView(pageDiagnostics)
        scrollContent.addView(pageLibrary)
        pageScroll.addView(scrollContent)
        rootContainer.addView(pageScroll)
        rootContainer.addView(btnStart, LinearLayout.LayoutParams(-1,-2).apply {
            setMargins(dp(16),dp(6),dp(16),dp(8))
        })

        bottomNavBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(16, 14, 16, 18)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        navBtnTranslate = createNavButton("⌂\nÇeviri", 0)
        navBtnModels = createNavButton("✧\nModeller", 1)
        navBtnReadyApks = createNavButton("▣\nAPK", 2)
        navBtnSystem = createNavButton("⚙\nSistem", 3)
        navBtnDiagnostics = createNavButton("⚠\nHata", 4)
        navBtnLibrary = createNavButton("▤\nKütüphane", 5)

        bottomNavBar.addView(navBtnTranslate)
        bottomNavBar.addView(navBtnModels)
        bottomNavBar.addView(navBtnReadyApks)
        listOf(navBtnDiagnostics, navBtnSystem, themeToggleBtn).forEach {
            topHeaderBar.addView(it, LinearLayout.LayoutParams(dp(48),dp(48)))
        }
        bottomNavBar.addView(navBtnLibrary)
        rootContainer.addView(bottomNavBar)

        setContentView(rootContainer)
    }

    private fun createNavButton(label: String, index: Int): Button {
        return Button(this).apply {
            text = label
            textSize = 9f
            gravity = Gravity.CENTER
            isAllCaps = false
            setPadding(2, 0, 2, 0)
            minWidth = 0
            layoutParams = LinearLayout.LayoutParams(0, 104, 1f).apply {
                setMargins(3, 0, 3, 0)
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
        pageDiagnostics.visibility = if (index == 4) View.VISIBLE else View.GONE
        pageLibrary.visibility = if (index == 5) View.VISIBLE else View.GONE
        btnStart.visibility = if (index == 0 && selectedApkFile != null) View.VISIBLE else View.GONE
        pageScroll.scrollTo(0,0)
        if (index == 4) diagnosticsLogScrollView.post { diagnosticsLogScrollView.fullScroll(View.FOCUS_DOWN) }

        applyTheme()
    }

    private fun buildLibraryTab() {
        pageLibrary = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(22, 20, 22, 18)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, 0, 0, 14) }
        }
        val title = TextView(this).apply {
            text = "Çeviri Kütüphanesi"
            textSize = 17f
            setTypeface(null, Typeface.BOLD)
        }
        val description = TextView(this).apply {
            text = "Kaydedilen cümleleri ara, düzelt ve onayla. Onaylanan kayıtlar aynı dil çiftindeki diğer oyunlarda otomatik kullanılabilir."
            textSize = 12f
            setPadding(0, 7, 0, 10)
        }
        libraryStatsText = TextView(this).apply {
            text = "Kayıtlar yükleniyor..."
            textSize = 12f
        }
        header.addView(title)
        header.addView(description)
        header.addView(libraryStatsText)
        val libraryModes = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 12, 0, 0)
        }
        val libraryModeRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val libraryBackupRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val sentencesButton = Button(this).apply {
            text = "Cümleler"
            isAllCaps = false
            setOnClickListener {
                showGlossaryView = false
                showTechnicalView = false
                refreshLibraryEntries()
            }
        }
        val glossaryButton = Button(this).apply {
            text = "Terimler"
            isAllCaps = false
            setOnClickListener {
                showGlossaryView = true
                showTechnicalView = false
                refreshGlossaryEntries()
            }
        }
        val addTermButton = Button(this).apply {
            text = "+ Terim"
            isAllCaps = false
            setOnClickListener {
                showGlossaryView = true
                showTechnicalView = false
                showGlossaryEditDialog(null)
            }
        }
        val technicalButton = Button(this).apply {
            text = "Teknik Kaynaklar"
            textSize = 10f
            isAllCaps = false
            setOnClickListener {
                showGlossaryView = false
                showTechnicalView = true
                refreshTechnicalSources()
            }
        }
        val exportButton = Button(this).apply {
            text = "Yedekle"
            textSize = 10f
            isAllCaps = false
            setOnClickListener { exportLibraryBackup() }
        }
        val importButton = Button(this).apply {
            text = "Geri Yükle"
            textSize = 10f
            isAllCaps = false
            setOnClickListener { importLibraryLauncher.launch("application/json") }
        }
        libraryModeRow.addView(sentencesButton, LinearLayout.LayoutParams(0, 88, 1f))
        libraryModeRow.addView(glossaryButton, LinearLayout.LayoutParams(0, 88, 1f))
        libraryModeRow.addView(addTermButton, LinearLayout.LayoutParams(0, 88, 1f))
        libraryBackupRow.addView(technicalButton, LinearLayout.LayoutParams(0, 88, 1f))
        libraryBackupRow.addView(exportButton, LinearLayout.LayoutParams(0, 88, 1f))
        libraryBackupRow.addView(importButton, LinearLayout.LayoutParams(0, 88, 1f))
        libraryModes.addView(libraryModeRow)
        libraryModes.addView(libraryBackupRow)
        header.addView(libraryModes)
        pageLibrary.addView(header)

        val searchRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, 0, 0, 12) }
        }
        librarySearchInput = EditText(this).apply {
            hint = "Kaynak veya Türkçe çeviri ara"
            textSize = 13f
            setSingleLine(true)
            setPadding(16, 8, 16, 8)
            layoutParams = LinearLayout.LayoutParams(0, 104, 1f).apply { setMargins(0, 0, 8, 0) }
        }
        val searchButton = Button(this).apply {
            text = "Ara"
            textSize = 11f
            isAllCaps = false
            setOnClickListener {
                when {
                    showTechnicalView -> refreshTechnicalSources()
                    showGlossaryView -> refreshGlossaryEntries()
                    else -> refreshLibraryEntries()
                }
            }
        }
        searchRow.addView(librarySearchInput)
        searchRow.addView(searchButton)
        pageLibrary.addView(searchRow)

        libraryFilterSpinner = Spinner(this).apply {
            adapter = ArrayAdapter(
                this@MainActivity, android.R.layout.simple_spinner_item,
                listOf("Tüm kayıtlar", "Onaylı", "Otomatik", "Eski kayıtlar")
            ).also { it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 92
            ).apply { setMargins(0, 0, 0, 12) }
            onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onNothingSelected(parent: AdapterView<*>?) {}
                override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                    if (::libraryEntriesContainer.isInitialized) {
                        when {
                            showTechnicalView -> refreshTechnicalSources()
                            showGlossaryView -> refreshGlossaryEntries()
                            else -> refreshLibraryEntries()
                        }
                    }
                }
            }
        }
        pageLibrary.addView(libraryFilterSpinner)

        libraryEntriesContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        pageLibrary.addView(libraryEntriesContainer)
    }

    private fun libraryDatabasePath(): String = File(filesDir, "translation_memory.db").absolutePath

    private fun exportLibraryBackup() {
        thread {
            try {
                val bridge = Python.getInstance().getModule("engine_bridge")
                val payload = bridge.callAttr(
                    "translation_library_export_json",
                    libraryDatabasePath(),
                ).toString()
                val output = File(getExternalFilesDir(null), "translation-library-${System.currentTimeMillis()}.json")
                output.writeText(payload, Charsets.UTF_8)
                runOnUiThread {
                    val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", output)
                    val intent = Intent(Intent.ACTION_SEND).apply {
                        type = "application/json"
                        putExtra(Intent.EXTRA_STREAM, uri)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    startActivity(Intent.createChooser(intent, "Çeviri kütüphanesini paylaş"))
                    appendLog("[KÜTÜPHANE] Yedek oluşturuldu: ${output.name}")
                }
            } catch (e: Exception) {
                runOnUiThread {
                    Toast.makeText(this, "Kütüphane yedeklenemedi: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun refreshLibraryEntries() {
        if (!::libraryEntriesContainer.isInitialized) return
        val token = ++libraryLoadToken
        val query = if (::librarySearchInput.isInitialized) librarySearchInput.text.toString() else ""
        val filter = when (if (::libraryFilterSpinner.isInitialized) libraryFilterSpinner.selectedItemPosition else 0) {
            1 -> "approved"
            2 -> "machine"
            3 -> "legacy"
            else -> "all"
        }
        libraryStatsText.text = "Kütüphane okunuyor..."
        thread {
            try {
                val bridge = Python.getInstance().getModule("engine_bridge")
                val jsonText = bridge.callAttr(
                    "translation_library_list_json", libraryDatabasePath(), query, filter, 250
                ).toString()
                runOnUiThread {
                    if (token != libraryLoadToken || isFinishing) return@runOnUiThread
                    val root = org.json.JSONObject(jsonText)
                    libraryStatsText.text =
                        "Toplam: ${root.optInt("total")}  •  Onaylı: ${root.optInt("approved")}  •  Otomatik: ${root.optInt("machine")}  •  Eski: ${root.optInt("legacy")}"
                    libraryEntriesContainer.removeAllViews()
                    val entries = root.optJSONArray("entries") ?: JSONArray()
                    if (entries.length() == 0) {
                        val empty = TextView(this).apply {
                            text = if (query.isBlank()) "Henüz kayıt yok. İlk çeviri tamamlandığında cümleler burada görünecek."
                                   else "Aramanla eşleşen kayıt bulunamadı."
                            textSize = 13f
                            setPadding(18, 24, 18, 24)
                        }
                        libraryEntriesContainer.addView(empty)
                    } else {
                        for (i in 0 until entries.length()) {
                            val item = entries.getJSONObject(i)
                            addLibraryEntryCard(item)
                        }
                    }
                }
            } catch (e: Exception) {
                runOnUiThread {
                    if (token == libraryLoadToken) {
                        libraryStatsText.text = "Kütüphane okunamadı: ${e.message ?: "bilinmeyen hata"}"
                    }
                }
            }
        }
    }


    private fun refreshTechnicalSources() {
        if (!::libraryEntriesContainer.isInitialized) return
        val token = ++libraryLoadToken
        val query = if (::librarySearchInput.isInitialized) librarySearchInput.text.toString() else ""
        libraryStatsText.text = "Teknik kaynak arşivi okunuyor..."
        thread {
            try {
                val bridge = Python.getInstance().getModule("engine_bridge")
                val jsonText = bridge.callAttr(
                    "translation_technical_sources_list_json", libraryDatabasePath(), query, 250
                ).toString()
                runOnUiThread {
                    if (token != libraryLoadToken || isFinishing) return@runOnUiThread
                    val root = org.json.JSONObject(jsonText)
                    libraryStatsText.text = "Teknik kayıt: ${root.optInt("total")}  •  Çeviriye dahil edilmez"
                    libraryEntriesContainer.removeAllViews()
                    val entries = root.optJSONArray("entries") ?: JSONArray()
                    if (entries.length() == 0) {
                        libraryEntriesContainer.addView(TextView(this).apply {
                            text = if (query.isBlank()) "Henüz teknik kaynak kaydı yok. APK tarandıkça çevrilmemesi gereken kod ve kaynak adları burada birikecek."
                                   else "Aramayla eşleşen teknik kayıt bulunamadı."
                            textSize = 13f
                            setPadding(18, 24, 18, 24)
                        })
                    } else {
                        for (i in 0 until entries.length()) addTechnicalSourceCard(entries.getJSONObject(i))
                    }
                }
            } catch (e: Exception) {
                runOnUiThread {
                    if (token == libraryLoadToken) libraryStatsText.text = "Teknik arşiv okunamadı: ${e.message}"
                }
            }
        }
    }

    private fun addTechnicalSourceCard(item: org.json.JSONObject) {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(18, 16, 18, 14)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, 0, 0, 12) }
            background = makeRoundedCard(
                if (isDarkMode) "#1D1D25" else "#FFFFFF",
                if (isDarkMode) "#2E323B" else "#DFDFEB", 18f
            )
        }
        card.addView(TextView(this).apply {
            text = "KORUNAN TEKNİK İÇERİK • ${item.optString("reason")}"
            textSize = 10f
            setTypeface(null, Typeface.BOLD)
        })
        card.addView(TextView(this).apply {
            text = item.optString("snippet")
            textSize = 14f
            setTypeface(null, Typeface.BOLD)
            setPadding(0, 8, 0, 6)
            setTextIsSelectable(true)
        })
        val sourceFile = item.optString("source_file")
        if (sourceFile.isNotBlank()) card.addView(TextView(this).apply {
            text = "Dosya: $sourceFile"
            textSize = 11f
        })
        val context = item.optString("context")
        if (context.isNotBlank()) card.addView(TextView(this).apply {
            text = "Bağlam: $context"
            textSize = 11f
            setTextIsSelectable(true)
        })
        card.addView(TextView(this).apply {
            text = "Bu kayıt çeviri belleğine yazılmaz ve çeviri motoruna metin olarak gönderilmez."
            textSize = 10f
            setPadding(0, 8, 0, 0)
        })
        libraryEntriesContainer.addView(card)
    }

    private fun refreshGlossaryEntries() {
        if (!::libraryEntriesContainer.isInitialized) return
        val token = ++libraryLoadToken
        val query = if (::librarySearchInput.isInitialized) librarySearchInput.text.toString() else ""
        val filter = when (if (::libraryFilterSpinner.isInitialized) libraryFilterSpinner.selectedItemPosition else 0) {
            1 -> "approved"
            2 -> "machine"
            else -> "all"
        }
        libraryStatsText.text = "Terim sözlüğü okunuyor..."
        thread {
            try {
                val bridge = Python.getInstance().getModule("engine_bridge")
                val jsonText = bridge.callAttr(
                    "translation_glossary_list_json", libraryDatabasePath(), query, filter, "all", 250
                ).toString()
                runOnUiThread {
                    if (token != libraryLoadToken || isFinishing) return@runOnUiThread
                    val root = org.json.JSONObject(jsonText)
                    libraryStatsText.text = "Terim: ${root.optInt("total")}  •  Onaylı: ${root.optInt("approved")}"
                    libraryEntriesContainer.removeAllViews()
                    val entries = root.optJSONArray("entries") ?: JSONArray()
                    if (entries.length() == 0) {
                        libraryEntriesContainer.addView(TextView(this).apply {
                            text = "Henüz terim yok. + Terim ile karakter adı veya oyun terimi ekleyebilirsin."
                            textSize = 13f
                            setPadding(18, 24, 18, 24)
                        })
                    } else {
                        for (i in 0 until entries.length()) addGlossaryEntryCard(entries.getJSONObject(i))
                    }
                }
            } catch (e: Exception) {
                runOnUiThread {
                    if (token == libraryLoadToken) libraryStatsText.text = "Sözlük okunamadı: ${e.message}"
                }
            }
        }
    }

    private fun addGlossaryEntryCard(item: org.json.JSONObject) {
        val id = item.optInt("id")
        val source = item.optString("source")
        val translation = item.optString("translation")
        val category = item.optString("category", "contextual")
        val status = item.optString("status", "machine")
        val categoryLabel = when (category) {
            "name" -> "Karakter / özel ad"
            "fixed" -> "Sabit oyun terimi"
            else -> "Bağlama bağlı öneri"
        }
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(18, 16, 18, 14)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, 0, 0, 12) }
            background = makeRoundedCard(
                if (isDarkMode) "#1D1D25" else "#FFFFFF",
                if (isDarkMode) "#2E323B" else "#DFDFEB", 18f
            )
        }
        card.addView(TextView(this).apply {
            text = "${categoryLabel.uppercase(Locale.getDefault())} • ${if (status == "approved") "ONAYLI" else "ONAY BEKLİYOR"}"
            textSize = 10f
            setTypeface(null, Typeface.BOLD)
        })
        card.addView(TextView(this).apply {
            text = "$source  →  $translation"
            textSize = 14f
            setTypeface(null, Typeface.BOLD)
            setPadding(0, 8, 0, 6)
            setTextIsSelectable(true)
        })
        val context = item.optString("context")
        if (context.isNotBlank()) card.addView(TextView(this).apply {
            text = "Bağlam: $context"
            textSize = 11f
        })
        val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val edit = Button(this).apply {
            text = "Düzenle"
            isAllCaps = false
            setOnClickListener { showGlossaryEditDialog(item) }
        }
        val approve = Button(this).apply {
            text = if (status == "approved") "Onaylı" else "Onayla"
            isAllCaps = false
            isEnabled = status != "approved"
            setOnClickListener {
                saveGlossaryTerm(
                    source, translation, item.optString("source_lang", "en"),
                    item.optString("target_lang", "tr"), item.optString("scope", "global"),
                    category, item.optBoolean("case_sensitive"), true, context
                )
            }
        }
        val delete = Button(this).apply {
            text = "Sil"
            isAllCaps = false
            setOnClickListener {
                AlertDialog.Builder(this@MainActivity)
                    .setTitle("Terimi sil")
                    .setMessage("`$source` sözlükten silinsin mi?")
                    .setNegativeButton("Vazgeç", null)
                    .setPositiveButton("Sil") { _, _ -> deleteGlossaryTerm(id) }
                    .show()
            }
        }
        actions.addView(edit, LinearLayout.LayoutParams(0, 84, 1f))
        actions.addView(approve, LinearLayout.LayoutParams(0, 84, 1f))
        actions.addView(delete, LinearLayout.LayoutParams(0, 84, 1f))
        card.addView(actions)
        libraryEntriesContainer.addView(card)
    }

    private fun showGlossaryEditDialog(existing: org.json.JSONObject?) {
        val source = EditText(this).apply {
            hint = "Kaynak terim (ör. Moonlight)"
            setText(existing?.optString("source") ?: "")
            textSize = 14f
        }
        val target = EditText(this).apply {
            hint = "Türkçe karşılığı (ör. Ay Işığı)"
            setText(existing?.optString("translation") ?: "")
            textSize = 14f
        }
        val context = EditText(this).apply {
            hint = "Bağlam notu (isteğe bağlı)"
            setText(existing?.optString("context") ?: "")
            textSize = 13f
        }
        val category = Spinner(this).apply {
            adapter = ArrayAdapter(
                this@MainActivity, android.R.layout.simple_spinner_item,
                listOf("Bağlama bağlı öneri", "Karakter / özel ad", "Sabit oyun terimi")
            ).also { it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }
            setSelection(when (existing?.optString("category")) {
                "name" -> 1
                "fixed" -> 2
                else -> 0
            })
        }
        val scope = Spinner(this).apply {
            adapter = ArrayAdapter(
                this@MainActivity, android.R.layout.simple_spinner_item,
                listOf("Genel kütüphane")
            ).also { it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }
            setSelection(0)
        }
        val caseSensitive = CheckBox(this).apply {
            text = "Büyük/küçük harfe duyarlı"
            isChecked = existing?.optBoolean("case_sensitive") ?: false
        }
        val approved = CheckBox(this).apply {
            text = "Onayla (karakter adı / sabit terimse kullanılır)"
            isChecked = existing?.optString("status") == "approved"
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(28, 12, 28, 4)
            addView(source)
            addView(target)
            addView(context)
            addView(category)
            addView(scope)
            addView(caseSensitive)
            addView(approved)
        }
        AlertDialog.Builder(this)
            .setTitle(if (existing == null) "Sözlüğe terim ekle" else "Terimi düzenle")
            .setView(ScrollView(this).apply { addView(content) })
            .setNegativeButton("İptal", null)
            .setPositiveButton("Kaydet") { _, _ ->
                val categoryValue = when (category.selectedItemPosition) {
                    1 -> "name"
                    2 -> "fixed"
                    else -> "contextual"
                }
                saveGlossaryTerm(
                    source.text.toString(), target.text.toString(), "en", "tr",
                    "global",
                    categoryValue, caseSensitive.isChecked, approved.isChecked,
                    context.text.toString()
                )
            }
            .show()
    }

    private fun saveGlossaryTerm(
        source: String, target: String, sourceLang: String, targetLang: String,
        scope: String, category: String, caseSensitive: Boolean, approved: Boolean, context: String
    ) {
        thread {
            try {
                val bridge = Python.getInstance().getModule("engine_bridge")
                bridge.callAttr(
                    "translation_glossary_upsert", libraryDatabasePath(), source, target,
                    sourceLang, targetLang, scope, category, caseSensitive, approved, context
                )
                runOnUiThread {
                    Toast.makeText(this, "Terim kaydedildi.", Toast.LENGTH_SHORT).show()
                    showGlossaryView = true
                    refreshGlossaryEntries()
                }
            } catch (e: Exception) {
                runOnUiThread {
                    Toast.makeText(this, "Terim kaydedilemedi: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun deleteGlossaryTerm(id: Int) {
        thread {
            try {
                Python.getInstance().getModule("engine_bridge")
                    .callAttr("translation_glossary_delete", libraryDatabasePath(), id)
                runOnUiThread {
                    Toast.makeText(this, "Terim silindi.", Toast.LENGTH_SHORT).show()
                    refreshGlossaryEntries()
                }
            } catch (e: Exception) {
                runOnUiThread {
                    Toast.makeText(this, "Silinemedi: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun addLibraryEntryCard(item: org.json.JSONObject) {
        val hash = item.optString("hash")
        val source = item.optString("source")
        val translation = item.optString("translation")
        val status = item.optString("status", "legacy")
        val scope = item.optString("scope")
        val statusLabel = when (status) {
            "approved" -> if (scope.startsWith("library:global:")) {
                "ONAYLI • Diğer oyunlarda kullanılabilir"
            } else {
                "ONAYLI • Bu motor/model için"
            }
            "machine" -> "OTOMATİK • Kontrol bekliyor"
            else -> "ESKİ KAYIT • Dil kapsamı bilinmiyor"
        }
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(18, 16, 18, 14)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, 0, 0, 12) }
            background = makeRoundedCard(
                if (isDarkMode) "#1D1D25" else "#FFFFFF",
                if (isDarkMode) "#2E323B" else "#DFDFEB", 18f
            )
        }
        val statusText = TextView(this).apply {
            text = statusLabel
            textSize = 10f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor(if (status == "approved") "#36A269" else "#D18A35"))
        }
        val sourceText = TextView(this).apply {
            text = "KAYNAK\n$source"
            textSize = 12f
            setPadding(0, 9, 0, 7)
            setTextColor(Color.parseColor(if (isDarkMode) "#ADB5BD" else "#5C534B"))
            setTextIsSelectable(true)
        }
        val translatedText = TextView(this).apply {
            text = "TÜRKÇE\n$translation"
            textSize = 14f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor(if (isDarkMode) "#F8F9FA" else "#1F1B18"))
            setTextIsSelectable(true)
        }
        val actions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 10, 0, 0)
        }
        val edit = Button(this).apply {
            text = "Düzenle"
            textSize = 10f
            isAllCaps = false
            layoutParams = LinearLayout.LayoutParams(0, 84, 1f).apply { setMargins(0, 0, 5, 0) }
            setOnClickListener { showLibraryEditDialog(hash, translation) }
        }
        val approve = Button(this).apply {
            text = when (status) {
                "approved" -> "Onaylandı"
                "legacy" -> "Kapsam yok"
                else -> "Onayla"
            }
            textSize = 10f
            isAllCaps = false
            isEnabled = status == "machine"
            layoutParams = LinearLayout.LayoutParams(0, 84, 1f).apply { setMargins(5, 0, 5, 0) }
            setOnClickListener { updateLibraryEntry(hash, translation, true) }
        }
        val delete = Button(this).apply {
            text = "Sil"
            textSize = 10f
            isAllCaps = false
            layoutParams = LinearLayout.LayoutParams(0, 84, 0.65f).apply { setMargins(5, 0, 0, 0) }
            setOnClickListener {
                AlertDialog.Builder(this@MainActivity)
                    .setTitle("Kaydı sil")
                    .setMessage("Bu çeviri kütüphane kaydından silinsin mi?")
                    .setNegativeButton("Vazgeç", null)
                    .setPositiveButton("Sil") { _, _ -> deleteLibraryEntry(hash) }
                    .show()
            }
        }
        actions.addView(edit)
        actions.addView(approve)
        actions.addView(delete)
        card.addView(statusText)
        card.addView(sourceText)
        card.addView(translatedText)
        card.addView(actions)
        libraryEntriesContainer.addView(card)
    }

    private fun showLibraryEditDialog(hash: String, currentTranslation: String) {
        val input = EditText(this).apply {
            setText(currentTranslation)
            setSelection(text.length)
            minLines = 2
            maxLines = 6
            textSize = 14f
            setPadding(24, 16, 24, 16)
        }
        AlertDialog.Builder(this)
            .setTitle("Türkçe çeviriyi düzenle")
            .setView(input)
            .setNegativeButton("İptal", null)
            .setPositiveButton("Kaydet ve onayla") { _, _ ->
                updateLibraryEntry(hash, input.text.toString(), true)
            }
            .show()
    }

    private fun updateLibraryEntry(hash: String, translation: String, approved: Boolean) {
        thread {
            try {
                val bridge = Python.getInstance().getModule("engine_bridge")
                val saved = bridge.callAttr(
                    "translation_library_update", libraryDatabasePath(), hash, translation, approved
                ).toString().toBoolean()
                runOnUiThread {
                    Toast.makeText(
                        this,
                        if (saved) "Kütüphane kaydı güncellendi." else "Kayıt bulunamadı.",
                        Toast.LENGTH_SHORT
                    ).show()
                    refreshLibraryEntries()
                }
            } catch (e: Exception) {
                runOnUiThread {
                    Toast.makeText(this, "Kaydedilemedi: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun deleteLibraryEntry(hash: String) {
        thread {
            try {
                val bridge = Python.getInstance().getModule("engine_bridge")
                bridge.callAttr("translation_library_delete", libraryDatabasePath(), hash)
                runOnUiThread {
                    Toast.makeText(this, "Kayıt silindi.", Toast.LENGTH_SHORT).show()
                    refreshLibraryEntries()
                }
            } catch (e: Exception) {
                runOnUiThread {
                    Toast.makeText(this, "Silinemedi: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }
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
            visibility = View.GONE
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
            text = "Oyununu seç"
            textSize = 23f
            textSize = 15f
            setTypeface(null, Typeface.BOLD)
        }

        gameMetaText = TextView(this).apply {
            text = "Başlamak için bir oyun APK’sı ekle."
            textSize = 12f
            setPadding(0, 4, 0, 0)
        }

        gameTextCol.addView(gameNameText)
        gameTextCol.addView(gameMetaText)
        gameInfoCard.addView(gameIconView)
        gameInfoCard.addView(gameTextCol)


        btnSelectApk = Button(this).apply {
            text = "＋   APK seç"
            textSize = 14f
            isAllCaps = false
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                112
            ).apply { setMargins(0, 0, 0, 18) }
            setOnClickListener {
                if (isTranslating) {
                    Toast.makeText(this@MainActivity, "Çeviri sürerken yeni APK seçilemez.", Toast.LENGTH_SHORT).show()
                } else {
                    showLoading("Dosya seçici açılıyor...")
                    pickApkLauncher.launch("application/vnd.android.package-archive")
                }
            }
        }
        val hero = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR,
                intArrayOf(Color.parseColor("#252140"),Color.parseColor("#49399D"),Color.parseColor("#8460F6"))
            ).apply { cornerRadius = dp(26).toFloat() }
            setPadding(dp(16),dp(14),dp(16),dp(12))
        }
        gameInfoCard.setPadding(0,0,0,0)
        gameNameText.textSize = 22f
        gameMetaText.textSize = 13f
        gameIconView.layoutParams = LinearLayout.LayoutParams(dp(48),dp(48)).apply { marginEnd = dp(12) }
        hero.addView(gameInfoCard)
        hero.addView(btnSelectApk, LinearLayout.LayoutParams(-1,dp(48)))
        pageTranslate.addView(hero,LinearLayout.LayoutParams(-1,-2).apply { bottomMargin = dp(12) })

        languageCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 20, 24, 20)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, 0, 0, 16) }
        }
        val languageTitle = TextView(this).apply {
            text = "Diller"
            textSize = 16f
            setTypeface(null, Typeface.BOLD)
            setPadding(0, 0, 0, 12)
            setTextColor(Color.parseColor(if (isDarkMode) "#ADB5BD" else "#5C534B"))
        }
        val languageRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val sourceColumn = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val targetColumn = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        sourceLangSpinner = Spinner(this)
        targetLangSpinner = Spinner(this)
        val languageNames = languageOptions.map { it.first }
        val languageAdapter = choiceAdapter(this, android.R.layout.simple_spinner_item, languageNames).also {
            it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        }
        sourceLangSpinner.adapter = languageAdapter
        targetLangSpinner.adapter = languageAdapter
        val savedPrefs = getSharedPreferences("red_game_prefs", Context.MODE_PRIVATE)
        sourceLangSpinner.setSelection(savedPrefs.getInt("source_lang_index", 0).coerceIn(languageOptions.indices))
        targetLangSpinner.setSelection(savedPrefs.getInt("target_lang_index", 2).coerceIn(languageOptions.indices))
        sourceColumn.addView(TextView(this).apply {
            text = "Kaynak"
            textSize = 11f
            setTextColor(Color.parseColor(if (isDarkMode) "#ADB5BD" else "#5C534B"))
        })
        sourceColumn.addView(sourceLangSpinner)
        targetColumn.addView(TextView(this).apply {
            text = "Hedef"
            textSize = 11f
            setTextColor(Color.parseColor(if (isDarkMode) "#ADB5BD" else "#5C534B"))
        })
        targetColumn.addView(targetLangSpinner)
        languageRow.addView(sourceColumn)
        languageRow.addView(Button(this).apply {
            text = "⇄"
            textSize = 22f
            contentDescription = "Dilleri değiştir"
            setPadding(0,0,0,0)
            setOnClickListener {
                val source = sourceLangSpinner.selectedItemPosition
                sourceLangSpinner.setSelection(targetLangSpinner.selectedItemPosition)
                targetLangSpinner.setSelection(source)
            }
        },LinearLayout.LayoutParams(dp(48),dp(48)))
        languageRow.addView(targetColumn)
        languageCard.addView(languageTitle)
        languageCard.addView(languageRow)
        renpyMode = Spinner(this).apply {
            adapter = choiceAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item,
                listOf("Ren’Py • Otomatik", "Ren’Py • Bağımsız Türkçe", "Ren’Py • İngilizceyi Türkçeye yönlendir"))
            setSelection(savedPrefs.getInt("renpy_mode", 0).coerceIn(0, 2))
        }
        languageCard.addView(renpyMode)
        pageTranslate.addView(languageCard)

        modeCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 20, 24, 20)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, 0, 0, 20) }
        }

        modeTitleText = TextView(this).apply {
            text = "Çeviri motoru"
            textSize = 16f
            setTypeface(null, Typeface.BOLD)
            setPadding(0, 0, 0, 8)
        }

        modeGroup = RadioGroup(this).apply {
            orientation = RadioGroup.HORIZONTAL
            radioOnline = RadioButton(this@MainActivity).apply {
                id = 1
                text = "Çevrimiçi"
                isChecked = true
            }
            radioOffline = RadioButton(this@MainActivity).apply {
                id = 2
                text = "Cihazda"
            }
            listOf(radioOnline,radioOffline).forEach {
                it.buttonDrawable = null
                it.gravity = Gravity.CENTER
                it.setPadding(0,0,0,0)
                it.textSize = 14f
                addView(it,RadioGroup.LayoutParams(0,dp(48),1f))
            }
        }

        modeCard.addView(modeTitleText)
        modeCard.addView(modeGroup)


        onlineProviderSpinner = Spinner(this)
        val providerAdapter = choiceAdapter(
            this, android.R.layout.simple_spinner_item,
            listOf("Google Translate — ücretsiz", "MyMemory — ücretsiz")
        ).also { it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }
        onlineProviderSpinner.adapter = providerAdapter
        onlineProviderSpinner.setSelection(savedPrefs.getInt("online_provider_index", 0).coerceIn(0, 1))


        homeModelSpinner = Spinner(this)
        homeModelSpinner.adapter = choiceAdapter(
            this, android.R.layout.simple_spinner_item, listOf("Model yükleniyor…")
        ).also { it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }
        homeModelSpinner.isEnabled = false
        homeModelSpinner.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) = Unit
            override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: View?, position: Int, id: Long) {
                val chosen = parent?.getItemAtPosition(position)?.toString().orEmpty()
                if (chosen.isNotBlank() && !chosen.startsWith("Model yok") && !chosen.startsWith("Model yükleniyor")) {
                    selectedOfflineModelName = chosen
                }
            }
        }
        modeCard.addView(onlineProviderSpinner)
        modeCard.addView(homeModelSpinner)
        modeGroup.setOnCheckedChangeListener { _, _ -> styleMode() }
        val translationNote = TextView(this).apply {
            text = "Özel isimler ve oyun değişkenleri korunur."
            textSize = 11f
            setPadding(0, 12, 0, 0)
            setTextColor(Color.parseColor(if (isDarkMode) "#ADB5BD" else "#5C534B"))
        }
        modeCard.addView(translationNote)
        pageTranslate.addView(modeCard)

        btnStart = Button(this).apply {
            text = "Çeviriyi başlat"
            isAllCaps = false
            textSize = 14f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                120
            ).apply { setMargins(0, 0, 0, 18) }
            setOnClickListener {
                if (!isTranslating) startTranslationProcess()
            }
        }
        btnStart.isEnabled = selectedApkFile != null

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
            setTypeface(null, Typeface.BOLD)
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
            ).apply { setMargins(0, 10, 0, 8) }
        }

        liveDetailText = TextView(this).apply {
            text = "Ne Yapılıyor: Sistem hazır. APK seçip başlattığınızda her adım burada canlı açıklanır."
            textSize = 12f
            maxLines = 4
            setPadding(18, 14, 18, 14)
            background = makeRoundedCard("#14161B", "#2A2E37", 14f)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, 6, 0, 0) }
        }

        progressCard.addView(progTopRow)
        progressCard.addView(progressBar)
        progressCard.addView(liveDetailText)
        progressCard.visibility = View.GONE
        hero.addView(progressCard,LinearLayout.LayoutParams(-1,-2))

        errorSolverCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(24, 20, 24, 20)
            background = makeRoundedCard("#2B1416", "#E05252", 22f)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, 0, 0, 16) }
        }

        errorSolverTitle = TextView(this).apply {
            text = "⚠ Hata Tespit Edildi"
            textSize = 14f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#FF8787"))
        }

        errorSolverBody = TextView(this).apply {
            text = ""
            textSize = 12f
            setPadding(0, 8, 0, 14)
            setTextColor(Color.parseColor("#F8F9FA"))
        }

        btnAutoFixRetry = Button(this).apply {
            text = "🔧 OTOMATİK ONAR VE TEKRAR DENE"
            textSize = 13f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            background = makeRoundedCard("#D9480F", "#A63608", 16f)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                104
            )
            setOnClickListener { runAutoFixAndRetry() }
        }

        errorSolverCard.addView(errorSolverTitle)
        errorSolverCard.addView(errorSolverBody)
        errorSolverCard.addView(Button(this).apply {
            text = "Teknik ayrıntılar"
            isAllCaps = false
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.TRANSPARENT)
            setOnClickListener { switchTab(4) }
        })
        errorSolverCard.addView(btnAutoFixRetry)
        pageTranslate.addView(errorSolverCard,1)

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
        pageTranslate.addView(btnInstallApk,1)
    }

    private fun showErrorSolver(code: String, title: String, detail: String) {
        lastErrorCode = code
        errorSolverTitle.text = title
        val reason = detail.lineSequence().firstOrNull { it.contains("SEBEP:") }
            ?.substringAfter("SEBEP:")?.substringAfter("->")?.trim()
        errorSolverBody.text = (reason ?: detail.lineSequence().firstOrNull { it.isNotBlank() }.orEmpty()).take(220)
        btnAutoFixRetry.isAllCaps = false
        btnAutoFixRetry.text = when (code) {
            "NO_MODEL", "MODEL_ERR" -> "Çevrimiçi çeviriyi dene"
            "LOW_SPACE" -> "Geçici dosyaları temizle ve dene"
            "NET_ERR" -> "Kayıtları koru ve yeniden dene"
            "SIGN_ERR" -> "Tekrar imzala"
            "ARCHIVE_ERR", "STORAGE_COPY" -> "Başka APK seç"
            "MODEL_IMPORT" -> "Model dosyası seç"
            "ENGINE_ERR" -> "Motor desteğini göster"
            "TRANSLATION_ERR" -> "Günlüğü aç"
            else -> "Çalışma alanını temizle ve dene"
        }
        if (::diagnosticsSummaryText.isInitialized) {
            diagnosticsSummaryText.text = "$title\n\n$detail"
        }
        errorSolverCard.visibility = View.VISIBLE
        if (activeTabIndex == 0) pageScroll.post { pageScroll.smoothScrollTo(0,0) }
    }

    private fun runAutoFixAndRetry() {
        if (lastErrorCode == "TRANSLATION_ERR") {
            errorSolverCard.visibility = View.GONE
            appendLog("[DURDURULDU] Gerçek çeviri doğrulanmadı; otomatik onarım veya APK oluşturma yapılmadı.")
            switchTab(4)
            Toast.makeText(this, "Gerçek çeviri üretilmedi; APK oluşturulmadı. Otomatik düzeltme uygulanmadı.", Toast.LENGTH_LONG).show()
            return
        }

        errorSolverCard.visibility = View.GONE
        appendLog("[ONARIM] Otomatik hata çözücü başlatıldı (Kod: $lastErrorCode)...")

        if (lastErrorCode == "SIGN_ERR") {
            val retryWorkDir = File(getBestTempDir(), "work_dir")
            val retryMarker = File(getBestTempDir(), "translated_unsigned.apk.stored.txt")
            if (retryWorkDir.isDirectory) {
                val safeName = gameNameText.text.toString().replace(Regex("[^a-zA-Z0-9_-]"), "_").take(24).ifBlank { "Oyun" }
                val finalApk = File(getExternalFilesDir(null), "${safeName}_TR_${System.currentTimeMillis()}.apk")
                thread {
                    try {
                        signWorkDir(retryWorkDir, retryMarker, finalApk)
                        retryWorkDir.deleteRecursively()
                        retryMarker.delete()
                        lastBuiltApkFile = finalApk
                        runOnUiThread {
                            updateProgress(100, "64-bit V2 imzalama tamamlandı!", "Ne Yapılıyor: ${finalApk.name} kuruluma hazır.")
                            btnInstallApk.visibility = View.VISIBLE
                            refreshReadyApksList()
                        }
                    } catch (e: Exception) {
                        runOnUiThread { showErrorSolver("SIGN_ERR", "İmzalama Tekrar Başarısız", e.message ?: "") }
                    }
                }
                return
            }
        }

        if (lastErrorCode == "MODEL_IMPORT") {
            importModelLauncher.launch("application/zip")
            return
        }
        if (lastErrorCode == "STORAGE_COPY") {
            selectedApkFile = null
            btnStart.visibility = View.GONE
            btnStart.isEnabled = false
            pickApkLauncher.launch("application/vnd.android.package-archive")
            return
        }
        if (lastErrorCode == "ARCHIVE_ERR") {
            selectedApkFile = null
            btnStart.visibility = View.GONE
            btnStart.isEnabled = false
            showLoading("APK dosyasını yeniden seçin...")
            pickApkLauncher.launch("application/vnd.android.package-archive")
            return
        }
        if (lastErrorCode == "ENGINE_ERR") {
            switchTab(4)
            Toast.makeText(this, "Bu APK'nın kaynak yapısı henüz desteklenmiyor. Tanı günlüğü açıldı.", Toast.LENGTH_LONG).show()
            return
        }

        File(cacheDir, "work_dir").deleteRecursively()
        File(cacheDir, "translated_unsigned.apk").delete()
        getExternalFilesDir("temp_workspace")?.listFiles()?.forEach {
            if (it.isDirectory) it.deleteRecursively()
        }

        when (lastErrorCode) {
            "NO_MODEL", "MODEL_ERR" -> {
                radioOnline.isChecked = true
                appendLog("[ONARIM] Çevrimdışı model doğrulanamadı; kullanıcı onayıyla Çevrimiçi Motora geçildi.")
            }
            "LOW_SPACE" -> {
                val freeMb = getFreeSpaceMb(getBestTempDir())
                appendLog("[ONARIM] Çalışma alanı temizlendi ve en geniş diske taşındı (Boş: $freeMb MB).")
            }
            "NET_ERR" -> {
                appendLog("[ONARIM] SQLite çeviri önbelleği korundu; kalınan satırdan devam ediliyor.")
            }
        }

        if (selectedApkFile != null && selectedApkFile!!.exists()) {
            startTranslationProcess()
        } else {
            Toast.makeText(this, "Onarım tamamlandı, lütfen APK seçip başlatın.", Toast.LENGTH_SHORT).show()
        }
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
            text = "Model paketini içe aktarın, seçin ve gerçek İngilizce → Türkçe örnek çeviriyle test edin. Dosyaların bulunması tek başına çalıştığını kanıtlamaz."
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

        btnTestModel = Button(this).apply {
            text = "✓ Seçili Modeli Gerçek Çeviriyle Test Et"
            textSize = 13f
            isAllCaps = false
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                96
            ).apply { setMargins(0, 10, 0, 0) }
            setOnClickListener { testSelectedOfflineModel() }
        }

        modelsHeaderCard.addView(mTitle)
        modelsHeaderCard.addView(modelsDescText)
        modelsHeaderCard.addView(btnImportModel)
        val btnDownloadToz = Button(this).apply {
            text = "↓ Töz-Çevir-1 Modelini İndir (Ücretsiz)"
            textSize = 13f
            isAllCaps = false
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                96
            ).apply { setMargins(0, 10, 0, 0) }
            setOnClickListener { downloadTozModel() }
        }
        modelsHeaderCard.addView(btnDownloadToz)
        modelsHeaderCard.addView(btnTestModel)
        pageModels.addView(modelsHeaderCard)

        modelsListContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        pageModels.addView(modelsListContainer)
    }

    private fun downloadTozModel() {
        val modelName = "toz-cevir-1-android-onnx"
        val modelsDir = File(filesDir, "ai_models")
        val installedDir = File(modelsDir, modelName)
        if (modelKind(installedDir)?.startsWith("ONNX") == true) {
            selectedOfflineModelName = modelName
            refreshInstalledModelsList()
            Toast.makeText(this, "Töz-Çevir-1 zaten yüklü.", Toast.LENGTH_SHORT).show()
            return
        }

        btnTestModel.isEnabled = false
        showLoading("Töz-Çevir-1 modeli indiriliyor...")
        appendLog("[MODEL] Töz-Çevir-1 ONNX paketi indiriliyor.")
        thread {
            val zipFile = File(cacheDir, "toz-cevir-1-android-onnx.zip")
            var connection: java.net.HttpURLConnection? = null
            try {
                val url = java.net.URL(
                    "https://github.com/yasinenesoguz-del/oyun-cevirici/releases/download/toz-onnx-v1.0.0/toz-cevir-1-android-onnx.zip"
                )
                val conn = (url.openConnection() as java.net.HttpURLConnection).apply {
                    connectTimeout = 20000
                    readTimeout = 120000
                    instanceFollowRedirects = true
                    requestMethod = "GET"
                }
                connection = conn
                conn.connect()
                val code = conn.responseCode
                if (code !in 200..299) {
                    throw IllegalStateException(
                        "Model paketi henüz yayınlanmamış veya indirilemiyor (HTTP $code)."
                    )
                }
                conn.inputStream.use { input ->
                    FileOutputStream(zipFile).use { output ->
                        val buffer = ByteArray(1024 * 1024)
                        var copied = 0L
                        val total = conn.contentLengthLong
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            output.write(buffer, 0, count)
                            copied += count
                            if (total > 0) {
                                val percent = (copied * 100 / total).toInt().coerceIn(1, 99)
                                runOnUiThread { showLoading("Töz-Çevir-1 indiriliyor: %$percent") }
                            }
                        }
                    }
                }
                val digest = sha256(zipFile)
                if (digest != "3fbe6ab0bcf6b0d7d5f3c02f6108efe0d3b5bc5a0ac23cfa897e89484f5b1a5f") {
                    throw IllegalStateException("İndirilen model paketi checksum doğrulamasından geçmedi.")
                }

                val bridge = Python.getInstance().getModule("engine_bridge")
                val manager = bridge.callAttr("OfflineModelManager", modelsDir.absolutePath)
                manager.callAttr("import_model_zip", zipFile.absolutePath)
                manager.callAttr("close")
                selectedOfflineModelName = modelName
                getSharedPreferences("red_game_prefs", Context.MODE_PRIVATE)
                    .edit().putString("selected_offline_model", modelName).apply()
                runOnUiThread {
                    hideLoading()
                    btnTestModel.isEnabled = true
                    refreshInstalledModelsList()
                    modelsDescText.text = "Töz-Çevir-1 dosyaları indirildi. Çalıştığı henüz doğrulanmadı; önce model testini çalıştırın."
                    appendLog("[MODEL] Töz-Çevir-1 paketi indirildi ve dosya yapısı doğrulandı.")
                    Toast.makeText(this, "Töz-Çevir-1 yüklendi. Şimdi test edebilirsiniz.", Toast.LENGTH_LONG).show()
                }
            } catch (e: Exception) {
                zipFile.delete()
                val detail = e.message ?: "Bilinmeyen indirme hatası."
                runOnUiThread {
                    hideLoading()
                    btnTestModel.isEnabled = true
                    modelsDescText.text = "Töz modeli indirilemedi: $detail"
                    appendLog("[MODEL HATASI] Töz-Çevir-1: $detail")
                    Toast.makeText(this, detail, Toast.LENGTH_LONG).show()
                }
            } finally {
                connection?.disconnect()
            }
        }
    }

    private fun testSelectedOfflineModel() {
        val modelName = selectedOfflineModelName
        if (modelName.isNullOrBlank()) {
            Toast.makeText(this, "Önce bir çevrimdışı model içe aktarın.", Toast.LENGTH_SHORT).show()
            return
        }
        btnTestModel.isEnabled = false
        modelsDescText.text = "Model oturumu yükleniyor ve örnek girdi üzerinde çıkarım çalıştırılıyor..."
        appendLog("[MODEL TEST] $modelName için gerçek çeviri testi başlatıldı.")
        thread {
            try {
                val bridge = Python.getInstance().getModule("engine_bridge")
                val modelsDir = File(filesDir, "ai_models").absolutePath
                val result = bridge.callAttr("test_offline_model", modelsDir, modelName).toString()
                runOnUiThread {
                    modelsDescText.text = result
                    appendLog("[MODEL TEST BAŞARILI] $result")
                    Toast.makeText(this, "Model çıkarımı tamamlandı; örnek çıktıyı gözden geçirin.", Toast.LENGTH_LONG).show()
                    btnTestModel.isEnabled = true
                }
            } catch (e: Exception) {
                val detail = e.message ?: "Model testinde bilinmeyen hata."
                runOnUiThread {
                    modelsDescText.text = "Model doğrulanamadı: $detail"
                    appendLog("[MODEL TEST BAŞARISIZ] $detail")
                    Toast.makeText(this, "Model testi başarısız. Ayrıntılar Günlükte.", Toast.LENGTH_LONG).show()
                    btnTestModel.isEnabled = true
                }
            }
        }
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
            text = "Dev APK kurulumu ve Android/data erişimi için şalteri sağa kaydırın."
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

    }

    private fun buildDiagnosticsTab() {
        pageDiagnostics = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }

        val summaryCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 20, 24, 20)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, 0, 0, 14) }
        }

        val heading = TextView(this).apply {
            text = "Hata Merkezi ve Sistem Günlüğü"
            textSize = 16f
            setTypeface(null, Typeface.BOLD)
        }
        diagnosticsSummaryText = TextView(this).apply {
            text = "Henüz hata yok. İşlem adımları ve gerçek sayaçlar burada görüntülenecek."
            textSize = 12f
            setPadding(0, 8, 0, 14)
        }

        val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val copyButton = Button(this).apply {
            text = "Günlüğü Kopyala"
            textSize = 11f
            isAllCaps = false
            layoutParams = LinearLayout.LayoutParams(0, 88, 1f).apply { setMargins(0, 0, 6, 0) }
            setOnClickListener {
                val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText("RedGameTranslateLogs", diagnosticsLogView.text))
                Toast.makeText(this@MainActivity, "Günlük panoya kopyalandı.", Toast.LENGTH_SHORT).show()
            }
        }
        val clearButton = Button(this).apply {
            text = "Günlüğü Temizle"
            textSize = 11f
            isAllCaps = false
            layoutParams = LinearLayout.LayoutParams(0, 88, 1f).apply { setMargins(6, 0, 0, 0) }
            setOnClickListener {
                diagnosticsLogView.text = "[SİSTEM] Günlük kullanıcı tarafından temizlendi.\n"
                File(filesDir, "logs/red_game_translate.log").delete()
                appendLog("[SİSTEM] Yeni günlük oturumu başlatıldı.")
            }
        }
        actions.addView(copyButton)
        actions.addView(clearButton)
        summaryCard.addView(heading)
        summaryCard.addView(diagnosticsSummaryText)
        summaryCard.addView(actions)
        pageDiagnostics.addView(summaryCard)

        diagnosticsLogScrollView = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 560)
            setPadding(20, 18, 20, 18)
        }
        diagnosticsLogView = TextView(this).apply {
            text = "[SİSTEM] Red Game Translate tanı günlüğü hazır.\n"
            textSize = 11f
            typeface = Typeface.MONOSPACE
            setTextIsSelectable(true)
        }
        diagnosticsLogScrollView.addView(diagnosticsLogView)
        pageDiagnostics.addView(diagnosticsLogScrollView)
    }

    private fun updateGameInfoCard(apkFile: File) {
        val sizeMb = apkFile.length() / (1024 * 1024)
        var label = apkFile.name
        var meta = "Boyut: $sizeMb MB"
        var icon: Drawable? = null
        try {
            val info = packageManager.getPackageArchiveInfo(apkFile.absolutePath, 0)
            val app = info?.applicationInfo
            if (info != null && app != null) {
                app.sourceDir = apkFile.absolutePath
                app.publicSourceDir = apkFile.absolutePath
                label = app.loadLabel(packageManager).toString()
                icon = app.loadIcon(packageManager)
                meta = "${info.packageName} • v${info.versionName ?: "1.0"} • $sizeMb MB"
            }
        } catch (_: Exception) {
        }
        runOnUiThread {
            val drawable = icon
            if (drawable != null) gameIconView.setImageDrawable(drawable)
            else gameIconView.setImageResource(R.drawable.app_logo)
            gameIconView.visibility = View.VISIBLE
            gameNameText.text = label
            gameMetaText.text = meta
        }
    }

    private var loadingOverlay: LinearLayout? = null
    private var loadingText: TextView? = null

    private fun showLoading(message: String) {
        runOnUiThread {
            if (loadingOverlay == null) {
                val label = TextView(this).apply {
                    textSize = 15f
                    gravity = Gravity.CENTER
                    setPadding(48, 32, 48, 0)
                }
                val box = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER
                    isClickable = true // alttaki düğmelere dokunmayı engeller
                    elevation = 100f
                    addView(ProgressBar(this@MainActivity))
                    addView(label)
                }
                addContentView(box, android.view.ViewGroup.LayoutParams(-1, -1))
                loadingOverlay = box
                loadingText = label
            }
            loadingOverlay?.setBackgroundColor(Color.parseColor(if (isDarkMode) "#121317" else "#F4EFE6"))
            loadingText?.setTextColor(Color.parseColor(if (isDarkMode) "#FFFFFF" else "#2B2621"))
            loadingText?.text = message
            loadingOverlay?.visibility = View.VISIBLE
        }
    }

    private fun hideLoading() {
        runOnUiThread { loadingOverlay?.visibility = View.GONE }
    }

    private fun refreshReadyApksList() {
        if (!::readyApksContainer.isInitialized) return
        readyApksContainer.removeAllViews()

        val outDir = getExternalFilesDir(null)
        val apks = outDir?.listFiles { file ->
            file.isFile && file.name.endsWith(".apk", ignoreCase = true)
        }?.sortedByDescending { it.lastModified() } ?: emptyList()

        if (::navBtnReadyApks.isInitialized) {
            navBtnReadyApks.contentDescription = "Hazır APK sayısı " + apks.size
        }

        if (apks.isEmpty()) {
            val emptyCard = TextView(this).apply {
                text = "Henüz çevirisi tamamlanmış bir APK bulunmuyor. İlk oyununuzu çevirdiğinizde burada listelenecek."
                textSize = 12f
                setPadding(24, 24, 24, 24)
                background = makeRoundedCard(
                    if (isDarkMode) "#1D1D25" else "#FFFFFF",
                    if (isDarkMode) "#2E323B" else "#DFDFEB",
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
                    if (isDarkMode) "#1D1D25" else "#FFFFFF",
                    if (index == 0) "#2F9E44" else (if (isDarkMode) "#2E323B" else "#DFDFEB"),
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
            modelsDir.listFiles()?.filter { it.isDirectory && modelKind(it) != null } ?: emptyList()
        } else emptyList()

        val models = if (folders.isNotEmpty()) folders else {
            if (modelKind(modelsDir) != null) listOf(modelsDir) else emptyList()
        }

        if (models.isEmpty()) {
            val emptyCard = TextView(this).apply {
                text = "Henüz yüklü çevrimdışı model bulunmuyor. Yukarıdaki butondan ONNX .zip paketi içe aktarabilirsiniz."
                textSize = 12f
                setPadding(24, 24, 24, 24)
                background = makeRoundedCard(
                    if (isDarkMode) "#1D1D25" else "#FFFFFF",
                    if (isDarkMode) "#2E323B" else "#DFDFEB",
                    20f
                )
                setTextColor(Color.parseColor(if (isDarkMode) "#ADB5BD" else "#5C534B"))
            }
            modelsListContainer.addView(emptyCard)
            radioOffline.text = "Model yok"
            radioOnline.isChecked = true
            radioOffline.isEnabled = false
            if (::homeModelSpinner.isInitialized) {
                homeModelSpinner.adapter = choiceAdapter(
                    this, android.R.layout.simple_spinner_item,
                    listOf("Model yok — Modeller sekmesinden ekleyin")
                ).also { it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }
                homeModelSpinner.isEnabled = false
            }
            return
        }

        val savedModel = getSharedPreferences("red_game_prefs", Context.MODE_PRIVATE)
            .getString("selected_offline_model", null)
        if (selectedOfflineModelName == null) selectedOfflineModelName = savedModel
        if (selectedOfflineModelName == null || models.none { it.name == selectedOfflineModelName }) {
            selectedOfflineModelName = models.first().name
        }
        radioOffline.text = "Cihazda"
        radioOffline.isEnabled = true
        if (::homeModelSpinner.isInitialized) {
            val modelNames = models.map { it.name }
            homeModelSpinner.adapter = choiceAdapter(
                this, android.R.layout.simple_spinner_item, modelNames
            ).also { it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }
            homeModelSpinner.isEnabled = true
            homeModelSpinner.setSelection(modelNames.indexOf(selectedOfflineModelName).coerceAtLeast(0))
        }

        for (dir in models) {
            val sizeMb = dir.walkTopDown().filter { it.isFile }.sumOf { it.length() } / (1024 * 1024)
            val isSelected = dir.name == selectedOfflineModelName

            val card = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(22, 18, 18, 18)
                background = makeRoundedCard(
                    if (isSelected) (if (isDarkMode) "#2A1719" else "#FDECEC") else (if (isDarkMode) "#1D1D25" else "#FFFFFF"),
                    if (isSelected) "#E05252" else (if (isDarkMode) "#2E323B" else "#DFDFEB"),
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
                text = "${modelKind(dir)} • $sizeMb MB • Çalışma testi gerekli"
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

    private fun modelKind(dir: File): String? {
        if (!dir.isDirectory) return null
        val files = dir.walkTopDown().filter { it.isFile }.toList()
        val onnxFiles = files.filter { it.extension.equals("onnx", ignoreCase = true) }
        val hasEncoder = onnxFiles.any { it.name.contains("encoder", ignoreCase = true) }
        val hasDecoder = onnxFiles.any {
            it.name.contains("decoder", ignoreCase = true) &&
                !it.name.contains("with_past", ignoreCase = true)
        }
        val hasTozTokenizer = files.any { it.name == "tokenizer.model" } &&
            files.filter { it.name.equals("config.json", ignoreCase = true) }.any { config ->
                runCatching {
                    org.json.JSONObject(config.readText()).optString("model") == "TozAI/Toz-Cevir-1"
                }.getOrDefault(false)
            }
        val hasJsonTokenizer = files.any {
            it.name.equals("vocab.json", ignoreCase = true) ||
                it.name.equals("tokenizer.json", ignoreCase = true)
        }
        if (hasEncoder && hasDecoder && (hasTozTokenizer || hasJsonTokenizer)) {
            return "ONNX çeviri modeli bulundu; gerçek çıkarım testi gerekli"
        }
        val hasDictionary = files.filter { it.extension.equals("json", ignoreCase = true) }.any { file ->
            runCatching {
                val json = org.json.JSONObject(file.readText())
                val keys = json.keys()
                var allStrings = json.length() > 0
                while (keys.hasNext()) {
                    if (json.opt(keys.next()) !is String) allStrings = false
                }
                allStrings
            }.getOrDefault(false)
        }
        return if (hasDictionary) "Sözlük eşlemesi; yapay zekâ modeli değil" else null
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density + .5f).toInt()

    private fun styleMode() {
        val offline = modeGroup.checkedRadioButtonId == 2
        onlineProviderSpinner.visibility = if (offline) View.GONE else View.VISIBLE
        homeModelSpinner.visibility = if (offline) View.VISIBLE else View.GONE
        val base = if (isDarkMode) "#101016" else "#ECECF6"
        modeGroup.background = makeRoundedCard(base,base,dp(22).toFloat())
        listOf(radioOnline,radioOffline).forEach {
            it.background = if (it.isChecked) makeRoundedCard("#6351D5","#6351D5",dp(22).toFloat()) else null
            it.setTextColor(if (it.isChecked) Color.WHITE else Color.parseColor(if (isDarkMode) "#BFBED1" else "#514F63"))
        }
    }

    private fun choiceAdapter(context: Context, layout: Int, items: List<String>) =
        object : ArrayAdapter<String>(context,layout,items) {
            override fun getView(position: Int, convertView: View?, parent: android.view.ViewGroup): View {
                return (super.getView(position,convertView,parent) as TextView).apply {
                    setTextColor(if (isDarkMode) Color.WHITE else Color.parseColor("#252334"))
                    textSize = 14f
                    setPadding(0,0,0,0)
                    maxLines = 1
                    ellipsize = android.text.TextUtils.TruncateAt.END
                }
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
        val accent = "#6652D9"
        btnStart.background = android.graphics.drawable.StateListDrawable().apply {
            addState(intArrayOf(-android.R.attr.state_enabled),makeRoundedCard("#575569","#575569",dp(26).toFloat()))
            addState(intArrayOf(android.R.attr.state_pressed),makeRoundedCard("#4331B6","#4331B6",dp(26).toFloat()))
            addState(intArrayOf(),makeRoundedCard(accent,accent,dp(26).toFloat()))
        }
        btnStart.minimumHeight = dp(52)
        btnInstallApk.background = makeRoundedCard("#167055","#167055",dp(20).toFloat())
        shizukuSwitch.trackTintList = ColorStateList(arrayOf(intArrayOf(android.R.attr.state_checked),intArrayOf()),
            intArrayOf(Color.parseColor("#917EFA"),Color.parseColor("#888897")))
        shizukuSwitch.thumbTintList = ColorStateList.valueOf(Color.WHITE)

        val cardBg = if (isDarkMode) "#1D1D25" else "#FFFFFF"
        val cardBorder = if (isDarkMode) "#2E323B" else "#DFDFEB"
        val titleCol = Color.parseColor(if (isDarkMode) "#F8F9FA" else "#1F1B18")
        val subCol = Color.parseColor(if (isDarkMode) "#ADB5BD" else "#5C534B")

        window.statusBarColor = Color.parseColor(if (isDarkMode) "#101014" else "#F5F5FA")
        rootContainer.setBackgroundColor(Color.parseColor(if (isDarkMode) "#101014" else "#F5F5FA"))
        bottomNavBar.setBackgroundColor(Color.parseColor(if (isDarkMode) "#19191F" else "#E9E9F3"))

        headerCard.background = null
        titleText.setTextColor(titleCol)
        subtitleText.setTextColor(subCol)
        gameNameText.setTextColor(Color.WHITE)
        gameMetaText.setTextColor(Color.parseColor("#E2DEFF"))
        btnSelectApk.setTextColor(Color.parseColor("#352978"))
        btnSelectApk.background = makeRoundedCard("#FFFFFF","#FFFFFF",dp(20).toFloat())
        listOf(languageCard,modeCard).forEach {
            it.background = makeRoundedCard(cardBg,cardBorder,dp(20).toFloat())
            it.setPadding(dp(16),dp(14),dp(16),dp(6))
            (it.layoutParams as LinearLayout.LayoutParams).bottomMargin = dp(12)
        }
        fun tintLabels(group: LinearLayout) {
            for (i in 0 until group.childCount) {
                when (val child = group.getChildAt(i)) {
                    is Spinner -> {
                        child.minimumHeight = dp(48)
                        child.backgroundTintList = ColorStateList.valueOf(subCol)
                        (child.adapter as? ArrayAdapter<*>)?.notifyDataSetChanged()
                    }
                    is Button -> {
                        child.setTextColor(titleCol)
                        child.background = null
                    }
                    is TextView -> child.setTextColor(if (child.textSize >= 15 * resources.displayMetrics.scaledDensity) titleCol else subCol)
                    is RadioGroup -> Unit
                    is LinearLayout -> tintLabels(child)
                }
            }
        }
        tintLabels(languageCard)
        tintLabels(modeCard)
        styleMode()
        progressCard.setPadding(0,dp(8),0,0)
        statusText.setTextColor(Color.WHITE)
        progressPercentText.setTextColor(Color.WHITE)
        progressPercentText.textSize = 30f
        progressBar.progressTintList = ColorStateList.valueOf(Color.WHITE)
        progressBar.progressBackgroundTintList = ColorStateList.valueOf(Color.parseColor("#50FFFFFF"))
        liveDetailText.setTextColor(Color.WHITE)
        liveDetailText.background = null
        liveDetailText.setPadding(0,0,0,0)

        modelsHeaderCard.background = makeRoundedCard(cardBg, cardBorder, 22f)
        (modelsHeaderCard.getChildAt(0) as? TextView)?.setTextColor(titleCol)
        modelsDescText.setTextColor(subCol)
        btnImportModel.setTextColor(titleCol)
        btnImportModel.background = makeRoundedCard(if (isDarkMode) "#222630" else "#F5F5FA", cardBorder, 18f)
        btnTestModel.setTextColor(Color.WHITE)
        btnTestModel.background = makeRoundedCard("#1F6F4A", "#18583B", 18f)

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
        btnGrantStorage.background = makeRoundedCard(if (isDarkMode) "#252830" else "#E9E9F3", cardBorder, 16f)

        if (::diagnosticsSummaryText.isInitialized) diagnosticsSummaryText.setTextColor(subCol)
        if (::diagnosticsLogView.isInitialized) {
            diagnosticsLogView.setTextColor(Color.parseColor("#D8DEE9"))
            diagnosticsLogScrollView.background = makeRoundedCard("#0D0E11", "#2B303A", 20f)
        }

        if (::libraryStatsText.isInitialized) libraryStatsText.setTextColor(subCol)
        if (::librarySearchInput.isInitialized) {
            librarySearchInput.setTextColor(titleCol)
            librarySearchInput.setHintTextColor(subCol)
            librarySearchInput.background = makeRoundedCard(cardBg, cardBorder, 14f)
        }
        val navButtons = listOf(navBtnTranslate, navBtnModels, navBtnReadyApks, navBtnSystem, navBtnDiagnostics, navBtnLibrary)
        val names = listOf("Çeviri","Modeller","APK’lar","Sistem","Günlük","Kütüphane")
        subtitleText.text = names[activeTabIndex]
        bottomNavBar.setPadding(dp(6),dp(6),dp(6),dp(8))
        val icons = listOf(
            "M3 5H15 M9 3V5 M13 5Q12 13 4 17 M6 8L12 14 M13 21L17 11L21 21 M15 17H19",
            "M3 7L12 2L21 7L12 12Z M3 12L12 17L21 12 M3 17L12 22L21 17",
            "M3 7L12 2L21 7V17L12 22L3 17Z M3 7L12 12L21 7 M12 12V22",
            "M3 7H8 M12 7H21 M3 17H13 M17 17H21 M8 7a2 2 0 1 0 4 0a2 2 0 1 0 -4 0 M13 17a2 2 0 1 0 4 0a2 2 0 1 0 -4 0",
            "M2 12H7L10 4L14 20L17 12H22",
            "M4 4V20 M9 4V20 M14 5L20 20",
            if (isDarkMode) "M8 12a4 4 0 1 0 8 0a4 4 0 1 0 -8 0 M12 2V4 M12 20V22 M2 12H4 M20 12H22 M5 5L6 6 M18 18L19 19 M5 19L6 18 M18 6L19 5"
            else "M20 15A9 9 0 0 1 9 3A9 9 0 1 0 20 15Z"
        )
        (navButtons + themeToggleBtn).forEachIndexed { index, button ->
            val active = index == activeTabIndex
            val top = index == 3 || index == 4 || index == 6
            val ink = if (active) Color.WHITE else if (top) titleCol else subCol
            button.background = if (active) makeRoundedCard(accent,accent,dp(22).toFloat()) else null
            button.isSelected = active
            button.setTextColor(ink)
            button.text = if (top) "" else names[index]
            button.contentDescription = names.getOrNull(index) ?: if (isDarkMode) "Açık tema" else "Koyu tema"
            button.textSize = 11f
            button.setPadding(0,if(top) dp(13) else dp(6),0,if(top) dp(13) else dp(6))
            button.compoundDrawablePadding = if (top) 0 else dp(3)
            button.setCompoundDrawables(null, StudioIcon(icons[index],ink,dp(22)),null,null)
            if (!top) button.layoutParams = LinearLayout.LayoutParams(0,-2,1f).apply {
                setMargins(dp(2),0,dp(2),0)
            }
        }

        updateStorageStatusUI()
        if (activeTabIndex == 1) refreshInstalledModelsList()
        if (activeTabIndex == 2) refreshReadyApksList()
        if (activeTabIndex == 5 && ::libraryEntriesContainer.isInitialized) when {
            showTechnicalView -> refreshTechnicalSources()
            showGlossaryView -> refreshGlossaryEntries()
            else -> refreshLibraryEntries()
        }
    }

    private fun appendLog(message: String) {
        val time = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date())
        val line = "[$time] $message\n"
        synchronized(this) {
            try {
                val dir = File(filesDir, "logs")
                if (!dir.exists()) dir.mkdirs()
                val file = File(dir, "red_game_translate.log")
                if (file.exists() && file.length() > 1024L * 1024L) {
                    val previous = File(dir, "red_game_translate.log.1")
                    if (previous.exists()) previous.delete()
                    file.renameTo(previous)
                }
                file.appendText(line, Charsets.UTF_8)
            } catch (_: Exception) { }
        }
        runOnUiThread {
            if (::diagnosticsLogView.isInitialized) {
                diagnosticsLogView.append(line)
                diagnosticsLogScrollView.post { diagnosticsLogScrollView.fullScroll(View.FOCUS_DOWN) }
            }
        }
    }

    private fun loadPersistedLogs() {
        try {
            val file = File(filesDir, "logs/red_game_translate.log")
            if (!file.exists()) return
            val content = file.readText(Charsets.UTF_8).takeLast(100_000)
            diagnosticsLogView.text = content
        } catch (e: Exception) {
            appendLog("[UYARI] Önceki günlük okunamadı: ${e.message}")
        }
    }

    private fun updateProgress(percent: Int, text: String, detail: String = "") {
        runOnUiThread {
            progressCard.visibility = View.VISIBLE
            if (isTranslating && percent in 0..99 && percent < lastProgressPercent) {
                // Some engines report a new file's local counter. Show an honest spinner
                // instead of making the overall progress bar jump backwards or lie.
                progressBar.isIndeterminate = true
                progressPercentText.text = "…"
            } else {
                progressBar.isIndeterminate = false
                val safePct = percent.coerceIn(0, 100)
                progressBar.progress = safePct
                progressPercentText.text = "%$safePct"
                lastProgressPercent = safePct
            }
            statusText.text = text
            if (::diagnosticsSummaryText.isInitialized) {
                diagnosticsSummaryText.text = if (detail.isBlank()) text else "$text\n\n$detail"
            }
            if (detail.isNotBlank()) {
                liveDetailText.text = detail
            }
        }
    }

    private fun startTranslationProcess() {
        val inputApk = selectedApkFile
        if (inputApk == null || !inputApk.exists()) {
            appendLog("[UYARI] Önce 'APK seç' butonundan bir oyun seçin.")
            Toast.makeText(this, "Önce bir APK dosyası seçmelisiniz!", Toast.LENGTH_SHORT).show()
            return
        }

        val apkMb = inputApk.length() / (1024 * 1024)
        val workspaceRoot = getBestTempDir()
        val freeMb = getFreeSpaceMb(workspaceRoot)
        if (freeMb > 0 && freeMb < (apkMb * 2.2).toLong()) {
            showErrorSolver(
                "LOW_SPACE",
                "Yetersiz Çalışma Alanı (${freeMb} MB Boş)",
                "${apkMb} MB boyutundaki bu APK'yı açıp yeniden paketlemek için en az ${(apkMb * 2.2).toLong()} MB boş alan gerekiyor."
            )
            return
        }

        val mode = if (modeGroup.checkedRadioButtonId == 2) "offline" else "online"
        val prefs = getSharedPreferences("red_game_prefs", Context.MODE_PRIVATE)
        prefs.edit()
            .putInt("renpy_mode", renpyMode.selectedItemPosition)
            .putInt("source_lang_index", sourceLangSpinner.selectedItemPosition)
            .putInt("target_lang_index", targetLangSpinner.selectedItemPosition)
            .putInt("online_provider_index", onlineProviderSpinner.selectedItemPosition)
            .apply()
        val sourceCode = languageOptions.getOrNull(sourceLangSpinner.selectedItemPosition)?.second ?: "en"
        val targetCode = languageOptions.getOrNull(targetLangSpinner.selectedItemPosition)?.second ?: "tr"
        val providerCode = if (onlineProviderSpinner.selectedItemPosition == 1) "mymemory" else "google"
        val providerName = if (providerCode == "mymemory") "MyMemory" else "Google Translate"
        val activation = listOf("auto", "separate", "redirect").getOrElse(renpyMode.selectedItemPosition) { "auto" }
        val modelNameForRun = selectedOfflineModelName ?: ""
        if (mode == "offline" && (sourceCode != "en" || targetCode != "tr")) {
            showErrorSolver(
                "MODEL_LANGUAGE",
                "Bu model dil çiftini desteklemiyor",
                "Şu an doğrulanmış yerel model İngilizce → Türkçe içindir. $sourceCode → $targetCode için çevrimiçi motoru seçin veya uygun dil çiftine ait bir model yükleyin."
            )
            return
        }
        val rawOutput = File(workspaceRoot, "translated_unsigned.apk")
        val safeGameName = gameNameText.text.toString()
            .replace(Regex("[^a-zA-Z0-9_-]"), "_")
            .take(24)
            .ifBlank { "Oyun" }
        val finalSignedApk = File(getExternalFilesDir(null), "${safeGameName}_TR_${System.currentTimeMillis()}.apk")
        val workDir = File(workspaceRoot, "work_dir").absolutePath
        val modelsDir = File(filesDir, "ai_models").absolutePath

        isTranslating = true
        lastProgressPercent = 0
        progressBar.isIndeterminate = false
        rootContainer.keepScreenOn = true
        btnStart.isEnabled = false
        pageScroll.smoothScrollTo(0,0)
        errorSolverCard.visibility = View.GONE
        btnInstallApk.visibility = View.GONE
        updateProgress(1, "Çeviri motoru hazırlanıyor...", "Ne Yapılıyor: $sourceCode → $targetCode çeviri hattı hazırlanıyor; ${mode.uppercase()} motoru ve çalışma alanı kontrol ediliyor.")
        appendLog("[İŞLEM] Çeviri başladı ($sourceCode → $targetCode, Mod: ${mode.uppercase()}, Motor: $providerName, APK: $apkMb MB)...")

        thread {
            try {
                val py = Python.getInstance()
                val bridge = py.getModule("engine_bridge")

                val progressCallback = PyObject.fromJava(object : Any() {
                    @Suppress("unused")
                    fun onProgress(pct: Int, title: String, detail: String) {
                        updateProgress(pct, title, detail)
                        if (pct in listOf(5, 25, 31, 85)) {
                            appendLog("[AŞAMA %$pct] $title — $detail")
                        }
                    }
                })

                val summary = bridge.callAttr(
                    "start_apk_translation",
                    inputApk.absolutePath,
                    rawOutput.absolutePath,
                    mode,
                    workDir,
                    modelsDir,
                    progressCallback,
                    modelNameForRun,
                    sourceCode,
                    targetCode,
                    providerCode, activation
                ).toString()

                updateProgress(88, "APK dijital olarak imzalanıyor...", "Ne Yapılıyor: 64-bit güvenlik sertifikası APK paketine yazılıyor.")
                appendLog("[İMZA] $summary — APK imzalanıyor...")

                val storedMarker = File(rawOutput.absolutePath + ".stored.txt")
                signWorkDir(File(workDir), storedMarker, finalSignedApk)
                updateProgress(96, "APK doğrulanıyor...", "Ne Yapılıyor: Android paket yapısı ve V2/V3 dijital imzası kontrol ediliyor.")
                verifyBuiltApk(finalSignedApk)
                appendLog("[APK] Paket yapısı ve dijital imza doğrulandı.")
                File(workDir).deleteRecursively()
                storedMarker.delete()
                lastBuiltApkFile = finalSignedApk

                runOnUiThread {
                    isTranslating = false
                    rootContainer.keepScreenOn = false
                    btnStart.isEnabled = true
                    val skipped = summary.substringAfter("Sınır nedeniyle korunan: ", "0").takeWhile { it.isDigit() }.toIntOrNull() ?: 0
                    updateProgress(100, if (skipped > 0) "Kısmi çeviri" else "APK hazır",
                        if (skipped > 0) "Model sınırı nedeniyle orijinal dilde kalan satır sayısı: " + skipped else finalSignedApk.name)
                    pageScroll.smoothScrollTo(0,0)
                    btnInstallApk.visibility = View.VISIBLE
                    refreshReadyApksList()
                    appendLog("[BAŞARILI] Çevrilmiş APK oluşturuldu!\nKayıt Yolu: ${finalSignedApk.absolutePath}")
                }
            } catch (e: Exception) {
                val rawErr = e.message ?: "Bilinmeyen hata oluştu."
                val code = when {
                    rawErr.contains("Gerçek çeviri çıktısı yok") || rawErr.contains("Gerçek Türkçe çeviri") -> "TRANSLATION_ERR"
                    rawErr.contains("Model Seçilmedi") -> "NO_MODEL"
                    rawErr.contains("Çevrimdışı Model") || rawErr.contains("ONNX") || rawErr.contains("tokenizer", true) -> "MODEL_ERR"
                    rawErr.contains("Bozuk Arşiv") || rawErr.contains("BadZipFile") -> "ARCHIVE_ERR"
                    rawErr.contains("Uyumsuz Oyun Motoru") || rawErr.contains("Desteklenmeyen APK yapısı") -> "ENGINE_ERR"
                    rawErr.contains("RAM") || rawErr.contains("No space") || rawErr.contains("ENOSPC") -> "LOW_SPACE"
                    rawErr.contains("Bağlantı") || rawErr.contains("Timeout") || rawErr.contains("Sunucusuna Erişilemiyor") -> "NET_ERR"
                    rawErr.contains("İmzalama") -> "SIGN_ERR"
                    else -> "GENERIC"
                }
                runOnUiThread {
                    isTranslating = false
                    rootContainer.keepScreenOn = false
                    btnStart.isEnabled = true
                    val progressTitle = if (code == "TRANSLATION_ERR") {
                        "Çeviri doğrulanmadı — APK oluşturulmadı"
                    } else {
                        "İşlem durdu — hata ayrıntıları hazır"
                    }
                    updateProgress(0, "İşlem durdu", "Ayrıntılar için hata kartını aç.")
                    showErrorSolver(code, "Çeviri İşlemi Durduruldu", rawErr)
                    appendLog("[HATA] $rawErr")
                }
            }
        }
    }

        private fun installSpecificApk(apk: File) {
        AlertDialog.Builder(this)
            .setTitle("APK Kurulum Seçenekleri")
            .setMessage("${apk.name} (${apk.length() / (1024 * 1024)} MB)\n\nEğer daha önce oluşturulmuş bir APK sertifika/ayrıştırma hatası verirse '4-Bayt Hizala & V2 İmzala' seçeneğiyle çeviriyi tekrarlamadan 15 saniyede onarabilirsiniz.")
            .setPositiveButton("Shizuku ile Kur") { _, _ ->
                installViaShizukuStream(apk)
            }
            .setNeutralButton("Onar (Hizala + V2 İmzala) & Kur") { _, _ ->
                repairAndReSignExistingApk(apk)
            }
            .setNegativeButton("Android Yükleyici") { _, _ ->
                launchStandardPackageInstaller(apk)
            }
            .show()
    }

    private fun repairAndReSignExistingApk(oldApk: File) {
        updateProgress(88, "Mevcut APK 4-bayt hizalanıp V2 imzalanıyor...", "Ne Yapılıyor: ${oldApk.name} yeniden çevrilmeden onarılıyor...")
        appendLog("[ONARIM] Mevcut APK üzerinde 4-bayt zipalign + V2 imza başlatıldı: ${oldApk.name}")
        thread {
            try {
                val fixedFile = File(oldApk.parentFile, oldApk.nameWithoutExtension + "_V2.apk")
                signWithAppKey(oldApk, fixedFile) { pct, msg ->
                    updateProgress(pct, "APK Onarılıyor...", "Ne Yapılıyor: $msg")
                }
                lastBuiltApkFile = fixedFile
                runOnUiThread {
                    updateProgress(100, "Onarım tamamlandı! Kurulum başlatılıyor...", "Ne Yapılıyor: ${fixedFile.name} V2 sertifikasıyla imzalandı.")
                    appendLog("[BAŞARILI] APK onarıldı ve V2 imzalandı: ${fixedFile.name}")
                    refreshReadyApksList()
                    installViaShizukuStream(fixedFile)
                }
            } catch (e: Exception) {
                runOnUiThread {
                    appendLog("[HATA] Onarım başarısız: ${e.message}")
                    Toast.makeText(this, "Onarım hatası: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }


    private fun launchStandardPackageInstaller(apk: File) {
        try {
            val uri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                FileProvider.getUriForFile(this, "$packageName.fileprovider", apk)
            } else {
                Uri.fromFile(apk)
            }
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(intent)
        } catch (_: Exception) {
            try {
                val fallback = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(Uri.fromFile(apk), "application/vnd.android.package-archive")
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                startActivity(fallback)
            } catch (_: Exception) {
                AlertDialog.Builder(this)
                    .setTitle("Yüklemeye Hazır APK")
                    .setMessage("Dosya yolu:\n\n${apk.absolutePath}\n\nDosya yöneticinizden bu konuma gidip dokunarak kurabilirsiniz.")
                    .setPositiveButton("Tamam", null)
                    .show()
            }
        }
    }

        private fun runShizukuCommand(cmd: Array<String>): Process {
        val method = Shizuku::class.java.getDeclaredMethod(
            "newProcess",
            Array<String>::class.java,
            Array<String>::class.java,
            String::class.java
        )
        method.isAccessible = true
        return method.invoke(null, cmd, null, null) as Process
    }

    private fun installViaShizukuStream(apk: File) {
        updateProgress(95, "Shizuku üzerinden paket kuruluyor...", "Ne Yapılıyor: ${apk.name} sistem paket yöneticisine aktarılıyor...")
        appendLog("[SHIZUKU] Kurulum başlatıldı: ${apk.absolutePath}")
        thread {
            try {
                val size = apk.length()
                val createProc = runShizukuCommand(arrayOf("pm", "install-create", "-S", size.toString()))
                val createOut = createProc.inputStream.bufferedReader().readText()
                createProc.waitFor()

                val sessionId = Regex("\\[(\\d+)]").find(createOut)?.groupValues?.get(1)
                    ?: throw IllegalStateException("Kurulum oturumu açılamadı: $createOut")

                val writeProc = runShizukuCommand(
                    arrayOf("pm", "install-write", "-S", size.toString(), sessionId, "base.apk", "-")
                )
                apk.inputStream().use { input ->
                    writeProc.outputStream.use { out ->
                        input.copyTo(out, 1024 * 1024)
                    }
                }
                val writeOut = writeProc.inputStream.bufferedReader().readText() +
                        writeProc.errorStream.bufferedReader().readText()
                if (writeProc.waitFor() != 0) {
                    runShizukuCommand(arrayOf("pm", "install-abandon", sessionId)).waitFor()
                    throw IllegalStateException("APK aktarılamadı: $writeOut")
                }

                val commitProc = runShizukuCommand(arrayOf("pm", "install-commit", sessionId))
                val commitOut = commitProc.inputStream.bufferedReader().readText()
                val commitErr = commitProc.errorStream.bufferedReader().readText()
                val exitCode = commitProc.waitFor()

                runOnUiThread {
                    if (exitCode == 0 && commitOut.contains("Success", ignoreCase = true)) {
                        updateProgress(100, "Oyun başarıyla kuruldu!", "Ne Yapılıyor: ${apk.name} cihazınıza yüklendi.")
                        appendLog("[BAŞARILI] Shizuku kurulumu tamamlandı: $commitOut")
                        Toast.makeText(this, "Oyun başarıyla kuruldu!", Toast.LENGTH_LONG).show()
                    } else {
                        appendLog("[UYARI] Shizuku çıktısı: $commitOut $commitErr — Standart yükleyici açılıyor...")
                        launchStandardPackageInstaller(apk)
                    }
                }
            } catch (e: Exception) {
                runOnUiThread {
                    appendLog("[UYARI] Shizuku kurulumu yönlendirildi (${e.message}), standart yükleyici açılıyor...")
                    launchStandardPackageInstaller(apk)
                }
            }
        }
    }


    private fun signApkFile(inputApk: File, outputApk: File) {
        try {
            signWithAppKey(inputApk, outputApk) { pct, detail ->
                updateProgress(pct, "APK imzalanıyor...", "Ne Yapılıyor: $detail")
            }
        } catch (e: Exception) {
            throw RuntimeException("[HATA TÜRÜ: APK İmzalama Hatası]\n• SEBEP: ${e.message}", e)
        }
    }

    private fun signWorkDir(workDir: File, storedMarker: File, outputApk: File) {
        try {
            signDirWithAppKey(workDir, storedMarker, outputApk) { pct, detail ->
                updateProgress(pct, "APK imzalanıyor...", "Ne Yapılıyor: $detail")
            }
        } catch (e: Exception) {
            throw RuntimeException("[HATA TÜRÜ: APK İmzalama Hatası]\n• SEBEP: ${e.message}", e)
        }
    }

    private fun verifyBuiltApk(apk: File) {
        if (!apk.isFile || apk.length() < 1024L) {
            throw IllegalStateException("Derlenen APK eksik veya beklenenden küçük.")
        }
        if (apk.length() >= 0xFFFFFFFFL) {
            throw IllegalStateException("APK ZIP32 boyut sınırını aşıyor; paket oluşturulamadı.")
        }
        java.util.zip.ZipFile(apk).use { zip ->
            if (zip.getEntry("AndroidManifest.xml") == null) {
                throw IllegalStateException("Derlenen APK içinde AndroidManifest.xml bulunamadı.")
            }
        }
        val verification = ApkVerifier.Builder(apk).build().verify()
        if (!verification.isVerified) {
            val reasons = verification.errors.joinToString(" | ") { it.toString() }
            throw IllegalStateException("APK imza doğrulaması başarısız: $reasons")
        }
    }

    // Anahtar bir kez üretilip saklanır; böylece yeni çeviri eskisinin üzerine güncelleme olarak kurulabilir.
    @Synchronized
    private fun loadSigningKey(): Pair<java.security.PrivateKey, java.security.cert.X509Certificate> {
        val storeFile = File(filesDir, "signing.p12")
        val password = "ceviri".toCharArray()
        val store = java.security.KeyStore.getInstance("PKCS12")
        if (storeFile.exists()) {
            storeFile.inputStream().use { store.load(it, password) }
        } else {
            store.load(null, null)
            val pair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
            val cert = SelfSignedCertGenerator.generate(pair.private, pair.public)
            store.setKeyEntry("ceviri", pair.private, password, arrayOf(cert))
            storeFile.outputStream().use { store.store(it, password) }
        }
        return Pair(
            store.getKey("ceviri", password) as java.security.PrivateKey,
            store.getCertificate("ceviri") as java.security.cert.X509Certificate
        )
    }

    // Hazır bir APK dosyasını (onarım akışı) hizalayıp imzalar.
    private fun signWithAppKey(inputApk: File, outputApk: File, onProgress: (Int, String) -> Unit) {
        val (key, cert) = loadSigningKey()
        LargeApkSigner.sign(inputApk, outputApk, key, cert) { pct, msg -> onProgress(pct, msg) }
    }

    // Açılmış çalışma klasöründen doğrudan hizalı ZIP32 + V2/V3 imzalı APK yazar.
    private fun signDirWithAppKey(workDir: File, storedMarker: File, outputApk: File, onProgress: (Int, String) -> Unit) {
        val stored: Set<String> = if (storedMarker.exists())
            storedMarker.readLines().filter { it.isNotEmpty() }.toHashSet() else HashSet()
        val (key, cert) = loadSigningKey()
        LargeApkSigner.signDir(workDir, stored, outputApk, key, cert) { pct, msg -> onProgress(pct, msg) }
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
                } catch (_: Exception) {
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

        
