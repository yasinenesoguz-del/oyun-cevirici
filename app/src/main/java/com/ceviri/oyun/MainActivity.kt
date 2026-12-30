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
import com.android.apksig.ApkSigner
import com.chaquo.python.PyObject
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
    private var isTranslating: Boolean = false
    private var lastErrorCode: String = ""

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
    private lateinit var liveDetailText: TextView

    private lateinit var errorSolverCard: LinearLayout
    private lateinit var errorSolverTitle: TextView
    private lateinit var errorSolverBody: TextView
    private lateinit var btnAutoFixRetry: Button
    private lateinit var btnInstallApk: Button

    private lateinit var modelsHeaderCard: LinearLayout
    private lateinit var modelsDescText: TextView
    private lateinit var btnImportModel: Button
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
    private lateinit var logTitleText: TextView
    private lateinit var btnCopyLogs: Button
    private lateinit var logScrollView: ScrollView
    private lateinit var logTextView: TextView

    private lateinit var bottomNavBar: LinearLayout
    private lateinit var navBtnTranslate: Button
    private lateinit var navBtnModels: Button
    private lateinit var navBtnReadyApks: Button
    private lateinit var navBtnSystem: Button

    private val pickApkLauncher = registerForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        uri?.let {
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
                                    updateProgress(pct, "APK kopyalanıyor: $copiedMb$totalStr MB", "Ne Yapılıyor: Paket disk üzerine aktarılıyor (${dest.parentFile?.name}).")
                                }
                            }
                        }
                    }

                    selectedApkFile = dest
                    lastBuiltApkFile = null
                    val sizeMb = dest.length() / (1024 * 1024)
                    runOnUiThread {
                        updateGameInfoCard(dest)
                        updateProgress(0, "Hazır • Çeviri başlatılabilir ($sizeMb MB)", "Ne Yapılıyor: Dosya doğrulandı (${dest.name}). Başlatmak için 3. butona dokunun.")
                        appendLog("[APK] Seçildi: ${gameNameText.text} ($sizeMb MB)")
                    }
                } catch (e: Exception) {
                    runOnUiThread {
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
                        updateProgress(100, "Çevrimdışı model başarıyla kuruldu!", "Ne Yapılıyor: Yapay zeka modeli kuruldu ve kullanıma hazır.")
                        appendLog("[BAŞARILI] Çevrimdışı yapay zeka modeli doğrulandı ve kuruldu.")
                        refreshInstalledModelsList()
                    }
                } catch (e: Exception) {
                    runOnUiThread {
                        updateProgress(0, "Model Yükleme Başarısız!", e.message ?: "Bilinmeyen hata")
                        showErrorSolver("MODEL_IMPORT", "Model Paketi Hatası", e.message ?: "ZIP içinde encoder_model.onnx, decoder_model.onnx, vocab.json ve config.json bulunamadı.")
                        appendLog("[HATA] ${e.message ?: "Bilinmeyen model hatası."}")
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
            text = "Ren'Py, HTML, RPG Maker & Kirikiri APK Çeviri Stüdyosu"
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
            setOnClickListener {
                if (!isTranslating) pickApkLauncher.launch("application/vnd.android.package-archive")
            }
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
                text = "Çevrimdışı Yerel AI (OPUS-MT / ONNX)"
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
            setOnClickListener {
                if (!isTranslating) startTranslationProcess()
            }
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
        pageTranslate.addView(progressCard)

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
        errorSolverCard.addView(btnAutoFixRetry)
        pageTranslate.addView(errorSolverCard)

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

    private fun showErrorSolver(code: String, title: String, detail: String) {
        lastErrorCode = code
        errorSolverTitle.text = "⚠ $title"
        errorSolverBody.text = detail
        btnAutoFixRetry.text = when (code) {
            "NO_MODEL" -> "🌐 ÇEVRİMİÇİ MOTORA GEÇ VE DEVAM ET"
            "LOW_SPACE" -> "🧹 ARTIKLARI TEMİZLE, HARİCİ DİSKE TAŞI VE DENE"
            "NET_ERR" -> "🔄 ÖNBELLEKTEN DEVAM ET VE TEKRAR DENE"
            "SIGN_ERR" -> "🔏 SERTİFİKAYI YENİLE VE TEKRAR İMZALA"
            else -> "🔧 OTOMATİK ONAR VE TEKRAR DENE"
        }
        errorSolverCard.visibility = View.VISIBLE
    }

    private fun runAutoFixAndRetry() {
        errorSolverCard.visibility = View.GONE
        appendLog("[ONARIM] Otomatik hata çözücü başlatıldı (Kod: $lastErrorCode)...")

        File(cacheDir, "work_dir").deleteRecursively()
        File(cacheDir, "translated_unsigned.apk").delete()
        getExternalFilesDir("temp_workspace")?.listFiles()?.forEach {
            if (it.isDirectory) it.deleteRecursively()
        }

        when (lastErrorCode) {
            "NO_MODEL" -> {
                radioOnline.isChecked = true
                appendLog("[ONARIM] Çevrimdışı model eksik olduğu için Çevrimiçi Motora geçildi.")
            }
            "LOW_SPACE" -> {
                val freeMb = getFreeSpaceMb(getBestTempDir())
                appendLog("[ONARIM] Çalışma alanı temizlendi ve en geniş diske taşındı (Boş: $freeMb MB).")
            }
            "NET_ERR" -> {
                appendLog("[ONARIM] SQLite çeviri önbelleği korundu; kalınan satırdan devam ediliyor.")
            }
            "SIGN_ERR" -> {
                val rawOut = File(getBestTempDir(), "translated_unsigned.apk")
                if (rawOut.exists()) {
                    val safeName = gameNameText.text.toString().replace(Regex("[^a-zA-Z0-9_-]"), "_").take(24).ifBlank { "Oyun" }
                    val finalApk = File(getExternalFilesDir(null), "${safeName}_TR_${System.currentTimeMillis()}.apk")
                    thread {
                        try {
                            signApkFile(rawOut, finalApk)
                            lastBuiltApkFile = finalApk
                            runOnUiThread {
                                updateProgress(100, "İmzalama onarıldı ve tamamlandı!", "Ne Yapılıyor: ${finalApk.name} kuruluma hazır.")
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
            text = "İnternetsiz çeviri için ONNX formatındaki OPUS-MT .zip paketlerini içe aktarın ve yönetin."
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
        } catch (_: Exception) {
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
        liveDetailText.setTextColor(subCol)
        liveDetailText.background = makeRoundedCard(
            if (isDarkMode) "#14161B" else "#F3EFEA",
            cardBorder,
            14f
        )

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

    private fun updateProgress(percent: Int, text: String, detail: String = "") {
        runOnUiThread {
            val safePct = percent.coerceIn(0, 100)
            progressBar.progress = safePct
            progressPercentText.text = "%$safePct"
            statusText.text = text
            if (detail.isNotBlank()) {
                liveDetailText.text = detail
            }
        }
    }

    private fun startTranslationProcess() {
        val inputApk = selectedApkFile
        if (inputApk == null || !inputApk.exists()) {
            appendLog("[UYARI] Önce '1. Oyun APK Dosyası Seç' butonundan bir oyun seçin.")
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
        val rawOutput = File(workspaceRoot, "translated_unsigned.apk")
        val safeGameName = gameNameText.text.toString()
            .replace(Regex("[^a-zA-Z0-9_-]"), "_")
            .take(24)
            .ifBlank { "Oyun" }
        val finalSignedApk = File(getExternalFilesDir(null), "${safeGameName}_TR_${System.currentTimeMillis()}.apk")
        val workDir = File(workspaceRoot, "work_dir").absolutePath
        val modelsDir = File(filesDir, "ai_models").absolutePath

        isTranslating = true
        btnStart.isEnabled = false
        errorSolverCard.visibility = View.GONE
        btnInstallApk.visibility = View.GONE
        updateProgress(1, "Çeviri motoru hazırlanıyor...", "Ne Yapılıyor: ${mode.uppercase()} motoru başlatılıyor ve disk alanı hazırlanıyor.")
        appendLog("[İŞLEM] Çeviri başladı (Mod: ${mode.uppercase()}, APK: $apkMb MB)...")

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
                    progressCallback
                ).toString()

                updateProgress(88, "APK dijital olarak imzalanıyor...", "Ne Yapılıyor: Android v1 + v2 güvenlik sertifikası APK paketine yazılıyor.")
                appendLog("[İMZA] $summary — APK imzalanıyor...")

                signApkFile(rawOutput, finalSignedApk)
                rawOutput.delete()
                lastBuiltApkFile = finalSignedApk

                runOnUiThread {
                    isTranslating = false
                    btnStart.isEnabled = true
                    updateProgress(100, "Tamamlandı! Hazır APK'lar sekmesine eklendi.", "Ne Yapılıyor: ${finalSignedApk.name} imzalandı ve kuruluma hazır.")
                    btnInstallApk.visibility = View.VISIBLE
                    refreshReadyApksList()
                    appendLog("[BAŞARILI] Çevrilmiş APK oluşturuldu!\nKayıt Yolu: ${finalSignedApk.absolutePath}")
                }
            } catch (e: Exception) {
                val rawErr = e.message ?: "Bilinmeyen hata oluştu."
                val code = when {
                    rawErr.contains("Model Seçilmedi") || rawErr.contains("Eksik Çevrimdışı") -> "NO_MODEL"
                    rawErr.contains("RAM") || rawErr.contains("No space") || rawErr.contains("ENOSPC") -> "LOW_SPACE"
                    rawErr.contains("Bağlantı") || rawErr.contains("Timeout") -> "NET_ERR"
                    rawErr.contains("İmzalama") -> "SIGN_ERR"
                    else -> "GENERIC"
                }
                runOnUiThread {
                    isTranslating = false
                    btnStart.isEnabled = true
                    updateProgress(0, "İşlem durdu — Hata Çözücü hazır", "Ne Yapılıyor: Hata analiz edildi. Aşağıdaki turuncu butona basarak otomatik onarın.")
                    showErrorSolver(code, "Çeviri İşlemi Durduruldu", rawErr)
                    appendLog("[HATA] $rawErr")
                }
            }
        }
    }

    private fun installSpecificApk(apk: File) {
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
import os
import re
import glob
import json
import time
import shutil
import zipfile
import sqlite3
import hashlib
import traceback
from concurrent.futures import ThreadPoolExecutor, as_completed
from deep_translator import GoogleTranslator

from renpy_handler import process_renpy_game
from html_handler import process_html_game
from classic_engines_handler import detect_and_process_classic_engines
from apk_signer import repack_and_sign_apk

COMMON_GAME_TERMS = {
    "continue": "Devam Et",
    "new game": "Yeni Oyun",
    "load": "Yükle",
    "load game": "Oyun Yükle",
    "save": "Kaydet",
    "save game": "Oyunu Kaydet",
    "quick save": "Hızlı Kaydet",
    "quick load": "Hızlı Yükle",
    "auto": "Otomatik",
    "skip": "Atla",
    "history": "Geçmiş",
    "backlog": "Diyalog Geçmişi",
    "settings": "Ayarlar",
    "preferences": "Tercihler",
    "options": "Seçenekler",
    "controls": "Kontroller",
    "audio": "Ses",
    "music": "Müzik",
    "sound": "Ses Efektleri",
    "voice": "Seslendirme",
    "volume": "Ses Düzeyi",
    "display": "Görüntü",
    "fullscreen": "Tam Ekran",
    "windowed": "Pencereli",
    "language": "Dil",
    "gallery": "Galeri",
    "extras": "Ekstralar",
    "credits": "Emeği Geçenler",
    "help": "Yardım",
    "about": "Hakkında",
    "main menu": "Ana Menü",
    "return": "Geri Dön",
    "back": "Geri",
    "next": "İleri",
    "close": "Kapat",
    "cancel": "İptal",
    "confirm": "Onayla",
    "ok": "Tamam",
    "yes": "Evet",
    "no": "Hayır",
    "exit": "Çıkış",
    "quit": "Oyundan Çık",
    "quit game": "Oyundan Çık",
    "pause": "Duraklat",
    "resume": "Sürdür",
    "restart": "Yeniden Başlat",
    "retry": "Tekrar Dene",
    "inventory": "Envanter",
    "items": "Eşyalar",
    "equipment": "Ekipman",
    "skills": "Yetenekler",
    "status": "Durum",
    "stats": "İstatistikler",
    "map": "Harita",
    "quests": "Görevler",
    "journal": "Günlük",
    "shop": "Mağaza",
    "buy": "Satın Al",
    "sell": "Sat",
    "use": "Kullan",
    "equip": "Kuşan",
    "drop": "Bırak",
    "locked": "Kilitli",
    "unlocked": "Kilidi Açık",
    "loading...": "Yükleniyor...",
    "please wait...": "Lütfen bekleyin...",
    "game over": "Oyun Bitti",
    "victory": "Zafer",
    "defeat": "Yenilgi",
    "chapter": "Bölüm",
    "episode": "Kısım",
    "day": "Gün",
    "night": "Gece",
    "morning": "Sabah",
    "afternoon": "Öğleden Sonra",
    "evening": "Akşam",
}

COMMON_ENGLISH_STARTERS = {
    "I", "The", "A", "An", "This", "That", "These", "Those", "It", "He", "She",
    "They", "We", "You", "My", "Your", "His", "Her", "Their", "Our", "In", "On",
    "At", "To", "For", "With", "By", "From", "Of", "As", "If", "When", "Where",
    "Why", "How", "What", "Who", "Which", "Yes", "No", "Oh", "Ah", "Hey", "Well",
    "Now", "Then", "Here", "There", "Please", "Thank", "Thanks", "Sorry", "Wait",
    "Stop", "Look", "Come", "Go", "Let", "Do", "Did", "Does", "Have", "Has", "Had",
    "Can", "Could", "Will", "Would", "Should", "Must", "May", "Might", "Are", "Is",
    "Was", "Were", "Be", "Been", "Not", "Never", "Always", "Just", "Only", "Even",
    "Still", "Already", "Maybe", "Perhaps", "Really", "Very", "So", "Too", "More",
    "Most", "Some", "Any", "All", "Every", "Each", "Both", "Few", "Many", "Much",
    "One", "Two", "Three", "First", "Last", "Next", "New", "Old", "Good", "Bad",
    "Great", "Little", "Big", "Right", "Left", "Up", "Down", "Out", "Off", "Over",
    "Under", "Again", "Back", "Away", "Home", "Time", "Day", "Night", "Way", "Man",
    "Woman", "Girl", "Boy", "People", "Life", "World", "Game", "Chapter", "Episode",
    "Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday",
    "January", "February", "March", "April", "June", "July", "August", "September",
    "October", "November", "December", "Mr", "Mrs", "Ms", "Dr", "Sir", "Madam", "Miss"
}


class TranslationMemoryDB:
    def __init__(self, db_path):
        os.makedirs(os.path.dirname(db_path), exist_ok=True)
        self.conn = sqlite3.connect(db_path, check_same_thread=False)
        self.conn.execute(
            "CREATE TABLE IF NOT EXISTS translations (src_hash TEXT PRIMARY KEY, src TEXT, dst TEXT)"
        )
        self.conn.commit()

    def _hash(self, text):
        return hashlib.sha256(text.encode("utf-8")).hexdigest()

    def get_many(self, texts):
        found = {}
        for t in texts:
            h = self._hash(t)
            cur = self.conn.execute("SELECT dst FROM translations WHERE src_hash = ?", (h,))
            row = cur.fetchone()
            if row:
                found[t] = row[0]
        return found

    def save_many(self, pairs):
        if not pairs:
            return
        rows = [(self._hash(s), s, d) for s, d in pairs.items() if s and d]
        self.conn.executemany(
            "INSERT OR REPLACE INTO translations (src_hash, src, dst) VALUES (?, ?, ?)",
            rows
        )
        self.conn.commit()

    def close(self):
        try:
            self.conn.close()
        except Exception:
            pass
def diagnose_exception(exc):
    raw = str(exc)
    err_type = type(exc).__name__

    if isinstance(exc, zipfile.BadZipFile) or "not a zip file" in raw.lower():
        return (
            f"[HATA TÜRÜ: Bozuk Arşiv ({err_type})]\n"
            "• SEBEP: Seçtiğiniz APK veya model ZIP dosyası yarım inmiş, bozulmuş ya da gerçek bir arşiv formatında değil.\n"
            "• ÇÖZÜM: Dosyayı yeniden indirin ve ZIP/APK boyutunun 0 MB olmadığından emin olun."
        )
    if ".onnx" in raw or "sözlük" in raw.lower() or "vocab" in raw.lower():
        return (
            "[HATA TÜRÜ: Eksik Çevrimdışı Model Dosyası]\n"
            "• SEBEP: İçe aktarılan ZIP paketinde '.onnx' model dosyaları veya 'vocab.json' sözlük dosyası bulunamadı.\n"
            "• ÇÖZÜM: encoder_model.onnx, decoder_model.onnx, vocab.json ve config.json dosyalarını ZIP içine koyup tekrar yükleyin."
        )
    if "Henüz harici bir model" in raw:
        return (
            "[HATA TÜRÜ: Model Seçilmedi]\n"
            "• SEBEP: 'Çevrimdışı Yerel AI' seçeneğini işaretlediniz ancak cihaz hafızasında henüz yüklü bir model yok.\n"
            "• ÇÖZÜM: Önce 'Modeller' sekmesinden model ZIP dosyasını yükleyin veya alttaki butondan 'Çevrimiçi Motor'a geçin."
        )
    if "Desteklenmeyen APK yapısı" in raw:
        return (
            "[HATA TÜRÜ: Uyumsuz Oyun Motoru]\n"
            "• SEBEP: Bu APK içinde desteklenen motor klasörleri bulunamadı.\n"
            "• ÇÖZÜM: Desteklenenler: Ren'Py, HTML/RPG Maker MV-MZ, TyranoScript, Kirikiri (.xp3), RPG Maker XP/VX/Ace."
        )
    if "Connection" in err_type or "Timeout" in err_type or "Max retries" in raw or "NameResolutionError" in raw:
        return (
            f"[HATA TÜRÜ: İnternet Bağlantı Sorunu ({err_type})]\n"
            "• SEBEP: Çevrimiçi çeviri sunucusuna ulaşılamadı veya bağlantınız işlem sırasında koptu.\n"
            "• ÇÖZÜM: O ana kadar çevrilen satırlar SQLite önbelleğine kaydedildi; alttaki butondan kaldığınız yerden devam edin."
        )
    if isinstance(exc, MemoryError) or "OutOfMemory" in raw or "No space" in raw or "ENOSPC" in raw:
        return (
            "[HATA TÜRÜ: Yetersiz RAM veya Depolama Belleği]\n"
            "• SEBEP: Büyük boyutlu oyun dosyası çıkartılırken telefon belleği veya geçici alan doldu.\n"
            "• ÇÖZÜM: Alttaki 'Artıkları Temizle ve Harici Diske Taşı' butonuna basarak devam edin."
        )
    if isinstance(exc, PermissionError) or "Permission denied" in raw:
        return (
            "[HATA TÜRÜ: Depolama İzin Hatası]\n"
            "• SEBEP: Uygulamanın geçici çalışma klasörüne veya hedef APK dizinine yazma izni engellendi.\n"
            "• ÇÖZÜM: Üstteki 'Depolama: İzin Ver' butonundan 'Tüm Dosyalara Erişim' iznini onaylayın."
        )

    return (
        f"[HATA TÜRÜ: Beklenmeyen Sistem Hatası ({err_type})]\n"
        f"• SEBEP: İşlem sırasında teknik bir istisna oluştu -> {raw}\n"
        "• ÇÖZÜM: Alttaki 'Otomatik Onar ve Tekrar Dene' butonuna basın veya teknik dökümü inceleyin.\n"
        f"• DETAY: {traceback.format_exc(limit=2).strip()}"
    )


class TagAndNameProtector:
    def __init__(self, extra_names=None):
        self.tag_pattern = re.compile(r'(\[[^\[\]]+\]|\{[^{}]+\}|<[^>]+>|\\n|\\r|\\t|%[sdif])')
        self.extra_names = set(extra_names or [])

    def _mask_proper_nouns(self, text, tokens):
        for name in sorted(self.extra_names, key=len, reverse=True):
            if len(name) >= 2:
                pat = re.compile(rf'\b{re.escape(name)}\b')
                def _rep_known(m):
                    tokens.append(m.group(0))
                    return f" __XTAG{len(tokens)-1}__ "
                text = pat.sub(_rep_known, text)

        word_pat = re.compile(r'(?<=[a-z,;:\s"\'])\b([A-Z][a-z]{2,})\b')
        def _rep_cap(m):
            w = m.group(1)
            if w in COMMON_ENGLISH_STARTERS or w.lower() in COMMON_GAME_TERMS:
                return w
            tokens.append(w)
            return f" __XTAG{len(tokens)-1}__ "

        return word_pat.sub(_rep_cap, text)

    def mask(self, text):
        tokens = []

        def replacer(match):
            tokens.append(match.group(0))
            return f" __XTAG{len(tokens)-1}__ "

        masked = self.tag_pattern.sub(replacer, text)
        masked = self._mask_proper_nouns(masked, tokens)
        return masked, tokens

    def unmask(self, text, tokens):
        for i, tok in enumerate(tokens):
            text = re.sub(rf'\s*__XTAG{i}__\s*', tok, text)
        return text.strip()
class OfflineModelManager:
    def __init__(self, models_dir):
        self.models_dir = models_dir
        os.makedirs(self.models_dir, exist_ok=True)
        self.vocab = {}
        self.id_to_token = {}
        self.simple_dict = {}
        self.encoder_path = None
        self.decoder_path = None
        self.eos_id = 0
        self.pad_id = 58100
        self.decoder_start_id = 58100
        self.unk_id = 1
        self.max_piece_len = 16

    def import_model_zip(self, zip_path):
        try:
            base_name = os.path.splitext(os.path.basename(zip_path))[0]
            if base_name == "imported_model":
                base_name = "opus_mt_en_tr"
            target_dir = os.path.join(self.models_dir, base_name)
            if os.path.exists(target_dir):
                shutil.rmtree(target_dir)
            os.makedirs(target_dir, exist_ok=True)

            with zipfile.ZipFile(zip_path, 'r') as zf:
                zf.extractall(target_dir)

            onnx_files = glob.glob(os.path.join(target_dir, "**", "*.onnx"), recursive=True)
            json_files = glob.glob(os.path.join(target_dir, "**", "*.json"), recursive=True)
            if not onnx_files and not json_files:
                raise FileNotFoundError("Seçilen pakette '.onnx' model veya '.json' sözlük dosyası bulunamadı!")
            if onnx_files and not json_files:
                raise FileNotFoundError("ONNX modelinin yanında 'vocab.json' ve 'config.json' dosyaları bulunamadı!")
            return target_dir
        except Exception as e:
            raise RuntimeError(diagnose_exception(e))

    def load_active_model(self):
        onnx_files = glob.glob(os.path.join(self.models_dir, "**", "*.onnx"), recursive=True)
        json_files = glob.glob(os.path.join(self.models_dir, "**", "*.json"), recursive=True)

        if not onnx_files and not json_files:
            raise FileNotFoundError("Henüz harici bir model içe aktarılmadı.")

        for of in onnx_files:
            low = os.path.basename(of).lower()
            if "encoder" in low:
                self.encoder_path = of
            elif "decoder" in low and "with_past" not in low:
                self.decoder_path = of

        for jf in json_files:
            low = os.path.basename(jf).lower()
            try:
                with open(jf, "r", encoding="utf-8") as f:
                    data = json.load(f)
                if "config" in low and isinstance(data, dict):
                    self.eos_id = int(data.get("eos_token_id", self.eos_id))
                    self.pad_id = int(data.get("pad_token_id", self.pad_id))
                    self.decoder_start_id = int(data.get("decoder_start_token_id", self.pad_id))
                elif "vocab" in low and isinstance(data, dict):
                    for k, v in data.items():
                        if isinstance(v, int):
                            self.vocab[str(k)] = int(v)
                            self.id_to_token[int(v)] = str(k)
                elif "tokenizer" in low and isinstance(data, dict):
                    model_vocab = data.get("model", {}).get("vocab", {})
                    if isinstance(model_vocab, dict):
                        for k, v in model_vocab.items():
                            if isinstance(v, int):
                                self.vocab[str(k)] = int(v)
                                self.id_to_token[int(v)] = str(k)
                elif isinstance(data, dict):
                    self.simple_dict.update({k.lower(): str(v) for k, v in data.items() if isinstance(v, str)})
            except Exception:
                pass

        if self.vocab:
            self.unk_id = self.vocab.get("<unk>", 1)
            self.max_piece_len = min(20, max((len(k) for k in self.vocab.keys()), default=16))

    def _encode_text(self, text):
        normalized = "▁" + re.sub(r"\s+", "▁", text.strip())
        ids = []
        i = 0
        n = len(normalized)
        while i < n:
            matched_id = None
            end_limit = min(n, i + self.max_piece_len)
            for j in range(end_limit, i, -1):
                sub = normalized[i:j]
                if sub in self.vocab:
                    matched_id = self.vocab[sub]
                    i = j
                    break
            if matched_id is None:
                ids.append(self.unk_id)
                i += 1
            else:
                ids.append(matched_id)
        return ids + [self.eos_id]

    def _decode_ids(self, ids):
        skip_ids = {self.eos_id, self.pad_id, self.decoder_start_id}
        pieces = [self.id_to_token.get(i, "") for i in ids if i not in skip_ids]
        raw = "".join(pieces)
        raw = raw.replace("</s>", "").replace("<pad>", "").replace("<unk>", "")
        return raw.replace("▁", " ").strip()

    def _run_onnx_translate(self, lines):
        from java import jclass

        OrtEnvironment = jclass("ai.onnxruntime.OrtEnvironment")
        OnnxTensor = jclass("ai.onnxruntime.OnnxTensor")
        LongBuffer = jclass("java.nio.LongBuffer")

        env = OrtEnvironment.getEnvironment()
        enc_session = env.createSession(self.encoder_path)
        dec_session = env.createSession(self.decoder_path)

        results = []
        try:
            for line in lines:
                if not line.strip():
                    results.append(line)
                    continue
                input_ids = self._encode_text(line)
                seq_len = len(input_ids)
                shape = [1, seq_len]

                inp_tensor = OnnxTensor.createTensor(env, LongBuffer.wrap(input_ids), shape)
                mask_tensor = OnnxTensor.createTensor(env, LongBuffer.wrap([1] * seq_len), shape)

                enc_inputs = jclass("java.util.HashMap")()
                enc_inputs.put("input_ids", inp_tensor)
                enc_inputs.put("attention_mask", mask_tensor)

                enc_out = enc_session.run(enc_inputs)
                hidden_state = enc_out.get(0)

                generated = [self.decoder_start_id]
                for _ in range(96):
                    dec_ids_tensor = OnnxTensor.createTensor(
                        env, LongBuffer.wrap(generated), [1, len(generated)]
                    )
                    dec_inputs = jclass("java.util.HashMap")()
                    dec_inputs.put("input_ids", dec_ids_tensor)
                    dec_inputs.put("encoder_hidden_states", hidden_state)
                    dec_inputs.put("encoder_attention_mask", mask_tensor)

                    dec_out = dec_session.run(dec_inputs)
                    logits = dec_out.get(0).getValue()
                    last_row = list(logits[0][-1])
                    next_id = max(range(len(last_row)), key=last_row.__getitem__)

                    dec_out.close()
                    dec_ids_tensor.close()

                    if next_id == self.eos_id:
                        break
                    generated.append(next_id)

                enc_out.close()
                inp_tensor.close()
                mask_tensor.close()

                decoded = self._decode_ids(generated)
                results.append(decoded if decoded else line)
        finally:
            enc_session.close()
            dec_session.close()

        return results

    def translate_lines(self, lines):
        if not self.encoder_path and not self.simple_dict:
            self.load_active_model()
        if self.encoder_path and self.decoder_path and self.vocab:
            return self._run_onnx_translate(lines)

        translated = []
        for line in lines:
            key = line.strip().lower()
            if key in self.simple_dict:
                translated.append(self.simple_dict[key])
            else:
                translated.append(line)
        return translated
def _emit_progress(log_cb, pct, title, detail=""):
    if log_cb is None:
        return
    try:
        log_cb.onProgress(int(pct), str(title), str(detail))
    except Exception:
        pass


def _translate_online_batch_resilient(batch_items):
    translator = GoogleTranslator(source='auto', target='tr')
    sep = "\n|||S|||\n"
    joined = sep.join(item[1] for item in batch_items)
    results = {}

    for attempt in range(3):
        try:
            if len(joined) <= 4500:
                res = translator.translate(joined)
                parts = [p.strip() for p in re.split(r'\|\|\|\s*S\s*\|\|\|', res)]
                if len(parts) == len(batch_items):
                    for (orig, _), tr_text in zip(batch_items, parts):
                        results[orig] = tr_text if tr_text else orig
                    return results
            break
        except Exception:
            time.sleep(1.5 * (attempt + 1))

    for orig, masked in batch_items:
        done = False
        for attempt in range(2):
            try:
                r = translator.translate(masked)
                results[orig] = r if r else masked
                done = True
                break
            except Exception:
                time.sleep(1.0)
        if not done:
            results[orig] = masked
    return results


def translate_text_list(lines, mode="online", models_dir="/sdcard/OyunCevirici/models", log_cb=None):
    if not lines:
        return []

    db_path = os.path.join(os.path.dirname(models_dir), "translation_memory.db")
    tm_db = TranslationMemoryDB(db_path)

    _emit_progress(
        log_cb,
        29,
        "Karakter isimleri ve kod etiketleri taranıyor...",
        f"Ne Yapılıyor: {len(lines)} satır içindeki özel karakter adları ve oyun içi değişkenler korunuyor."
    )

    detected_names = set()
    for ln in lines:
        for m in re.findall(r'Character\s*\(\s*["\']([A-Z][a-zA-Z0-9_-]{1,20})["\']', ln):
            detected_names.add(m)

    protector = TagAndNameProtector(extra_names=detected_names)
    unique_lines = list(dict.fromkeys(lines))
    cached_map = tm_db.get_many(unique_lines)

    to_translate = []
    new_pairs = {}

    for u_line in unique_lines:
        if u_line in cached_map:
            continue
        stripped = u_line.strip()
        if not stripped:
            cached_map[u_line] = u_line
            continue
        low = stripped.lower()
        if low in COMMON_GAME_TERMS:
            tr_term = COMMON_GAME_TERMS[low]
            cached_map[u_line] = tr_term
            new_pairs[u_line] = tr_term
            continue
        to_translate.append(u_line)

    total_new = len(to_translate)
    cached_count = len(unique_lines) - total_new
    _emit_progress(
        log_cb,
        31,
        f"Metin havuzu hazırlandı ({total_new} yeni cümle)",
        f"Ne Yapılıyor: {cached_count} kalıp/önceki çeviri hafızadan çekildi; {total_new} yeni cümle çeviri kuyruğuna alındı."
    )
    if to_translate:
        masked_items = []
        tokens_map = {}
        for orig in to_translate:
            m_text, toks = protector.mask(orig)
            masked_items.append((orig, m_text))
            tokens_map[orig] = toks

        if mode == "offline":
            _emit_progress(
                log_cb,
                32,
                "Çevrimdışı yapay zeka beyni belleğe yükleniyor...",
                "Ne Yapılıyor: ONNX encoder/decoder ağı ve Türkçe sözlük tabloları hazırlanıyor."
            )
            manager = OfflineModelManager(models_dir)
            manager.load_active_model()
            chunk_size = 8
            completed = 0
            for i in range(0, len(masked_items), chunk_size):
                chunk = masked_items[i:i + chunk_size]
                try:
                    raw_list = manager.translate_lines([m for _, m in chunk])
                except Exception:
                    raw_list = []
                    for _, m_single in chunk:
                        try:
                            raw_list.extend(manager.translate_lines([m_single[:220]]))
                        except Exception:
                            raw_list.append(m_single)

                for (orig, _), raw_tr in zip(chunk, raw_list):
                    final_tr = protector.unmask(raw_tr, tokens_map[orig])
                    cached_map[orig] = final_tr
                    new_pairs[orig] = final_tr

                completed += len(chunk)
                tm_db.save_many(new_pairs)
                new_pairs.clear()
                pct = 32 + int((completed / max(1, total_new)) * 50)
                sample_tr = cached_map[chunk[-1][0]][:55]
                _emit_progress(
                    log_cb,
                    pct,
                    f"Yerel AI Çeviriyor: {completed} / {total_new}",
                    f"Ne Yapılıyor: Cihaz işlemcisinde nöral çeviri yapılıyor ve SQLite'a kaydediliyor.\nSon Çeviri: \"{sample_tr}\""
                )
        else:
            batches = [masked_items[i:i + 25] for i in range(0, len(masked_items), 25)]
            completed = 0
            with ThreadPoolExecutor(max_workers=5) as pool:
                futures = {pool.submit(_translate_online_batch_resilient, b): b for b in batches}
                for fut in as_completed(futures):
                    batch = futures[fut]
                    batch_res = fut.result()
                    for orig, raw_tr in batch_res.items():
                        final_tr = protector.unmask(raw_tr, tokens_map[orig])
                        cached_map[orig] = final_tr
                        new_pairs[orig] = final_tr

                    completed += len(batch)
                    if len(new_pairs) >= 50:
                        tm_db.save_many(new_pairs)
                        new_pairs.clear()

                    pct = 32 + int((completed / max(1, total_new)) * 50)
                    sample_tr = cached_map.get(batch[-1][0], "")[:55]
                    _emit_progress(
                        log_cb,
                        pct,
                        f"Çevrimiçi Çevriliyor: {completed} / {total_new}",
                        f"Ne Yapılıyor: 5 paralel kanal ile cümleler çevrilip etiketler geri yerleştiriliyor.\nSon Çeviri: \"{sample_tr}\""
                    )

        tm_db.save_many(new_pairs)

    tm_db.close()
    return [cached_map.get(ln, ln) for ln in lines]


def start_apk_translation(apk_path, output_apk_path, mode="online", work_dir="/data/local/tmp/ceviri_work", models_dir="/sdcard/OyunCevirici/models", log_cb=None):
    try:
        if os.path.exists(work_dir):
            shutil.rmtree(work_dir, ignore_errors=True)
        os.makedirs(work_dir, exist_ok=True)

        _emit_progress(
            log_cb,
            2,
            "APK paketi açılıyor...",
            f"Ne Yapılıyor: {os.path.basename(apk_path)} arşivinin içindekiler listesi okunuyor."
        )
        with zipfile.ZipFile(apk_path, 'r') as zf:
            members = zf.infolist()
            total_files = max(1, len(members))
            for idx, member in enumerate(members, start=1):
                zf.extract(member, work_dir)
                if idx % 100 == 0 or idx == total_files:
                    pct = 2 + int((idx / total_files) * 23)
                    short_name = member.filename[-44:]
                    _emit_progress(
                        log_cb,
                        pct,
                        f"APK çıkartılıyor: {idx} / {total_files} dosya",
                        f"Ne Yapılıyor: Oyun kaynakları geçici klasöre açılıyor ({short_name})."
                    )

        _emit_progress(
            log_cb,
            26,
            "Oyun motoru algılanıyor...",
            "Ne Yapılıyor: Klasör yapısı taranarak Ren'Py, HTML, RPG Maker veya Kirikiri motoru aranıyor."
        )

        renpy_dir = os.path.join(work_dir, "assets", "x-game")
        www_dir = os.path.join(work_dir, "assets", "www")

        def translator_fn(lines):
            return translate_text_list(lines, mode=mode, models_dir=models_dir, log_cb=log_cb)

        if os.path.exists(renpy_dir):
            engine = "Ren'Py"
            _emit_progress(
                log_cb,
                28,
                "Motor bulundu: Ren'Py",
                "Ne Yapılıyor: assets/x-game altındaki .rpy ve derlenmiş .rpyc senaryo dosyaları açılıyor."
            )
            process_renpy_game(renpy_dir, translator_fn)
        elif os.path.exists(www_dir):
            _emit_progress(
                log_cb,
                28,
                "Motor bulundu: HTML / RPG Maker / Tyrano",
                "Ne Yapılıyor: assets/www altındaki diyalog JSON, HTML ve .ks sahne dosyaları okunuyor."
            )
            engine = process_html_game(www_dir, translator_fn)
        else:
            classic_engine = detect_and_process_classic_engines(work_dir, translator_fn)
            if classic_engine:
                engine = classic_engine
            else:
                raise ValueError("Desteklenmeyen APK yapısı! Desteklenenler: Ren'Py, HTML/RPG Maker MV-MZ, TyranoScript, Kirikiri (.xp3), RPG Maker XP/VX/Ace.")

        _emit_progress(
            log_cb,
            83,
            f"{engine} yeniden paketleniyor...",
            "Ne Yapılıyor: Türkçeleştirilen senaryo dosyaları yeni APK arşivi içine sıkıştırılıyor."
        )
        repack_and_sign_apk(work_dir, output_apk_path)
        shutil.rmtree(work_dir, ignore_errors=True)
        _emit_progress(
            log_cb,
            87,
            "Paketleme bitti, imzaya geçiliyor...",
            "Ne Yapılıyor: Geçici çalışma dosyaları temizlendi; Android güvenlik sertifikası hazırlanıyor."
        )
        return f"{engine} oyunu başarıyla Türkçeleştirildi."
    except Exception as e:
        shutil.rmtree(work_dir, ignore_errors=True)
        raise RuntimeError(diagnose_exception(e))


                
