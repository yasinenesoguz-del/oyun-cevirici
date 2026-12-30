package com.ceviri.oyun

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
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
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Environment
import android.provider.Settings
import rikka.shizuku.Shizuku

class MainActivity : AppCompatActivity() {

    private var selectedApkFile: File? = null
    private var isDarkMode: Boolean = false

    private lateinit var rootScroll: ScrollView
    private lateinit var mainLayout: LinearLayout
    private lateinit var headerCard: LinearLayout
    private lateinit var titleText: TextView
    private lateinit var subtitleText: TextView
    private lateinit var themeToggleBtn: Button
    private lateinit var btnSelectApk: Button
    private lateinit var btnImportModel: Button
    private lateinit var modeCard: LinearLayout
    private lateinit var modeTitleText: TextView
    private lateinit var radioOnline: RadioButton
    private lateinit var radioOffline: RadioButton
    private lateinit var btnStart: Button
    private lateinit var progressBar: ProgressBar
    private lateinit var statusText: TextView
    private lateinit var logTitleText: TextView
    private lateinit var btnCopyLogs: Button
    private lateinit var logScrollView: ScrollView
    private lateinit var logTextView: TextView
    private lateinit var modeGroup: RadioGroup

    private val pickApkLauncher = registerForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        uri?.let {
            try {
                val dest = File(cacheDir, "input_game.apk")
                contentResolver.openInputStream(it)?.use { input ->
                    FileOutputStream(dest).use { output -> input.copyTo(output) }
                }
                selectedApkFile = dest
                val sizeMb = dest.length() / (1024 * 1024)
                statusText.text = "Seçilen Oyun APK: ${dest.name} ($sizeMb MB)"
                appendLog("APK seçildi (${sizeMb} MB). Çeviriye hazır.")
            } catch (e: Exception) {
                appendLog("[HATA] APK okunamadı.\n• SEBEP: Dosya yöneticisi okuma izni vermedi veya dosya taşınmış (${e.message}).\n• ÇÖZÜM: Dosyayı telefonun 'Download' klasörüne alıp tekrar seçin.")
            }
        }
    }

    private val importModelLauncher = registerForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        uri?.let {
            statusText.text = "Harici yapay zeka modeli içe aktarılıyor..."
            appendLog("Harici model ZIP paketi kopyalanıyor...")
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
                    }
                } catch (e: Exception) {
                    runOnUiThread {
                        statusText.text = "Model Yükleme Başarısız!"
                        appendLog(e.message ?: "Bilinmeyen model hatası.")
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
        isDarkMode = prefs.getBoolean("dark_mode", false)

        rootScroll = ScrollView(this)
        mainLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(44, 48, 44, 48)
            gravity = Gravity.CENTER_HORIZONTAL
        }

        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, 0, 0, 16) }
        }

        themeToggleBtn = Button(this).apply {
            textSize = 12f
            isAllCaps = false
            setPadding(28, 12, 28, 12)
            setOnClickListener {
                isDarkMode = !isDarkMode
                prefs.edit().putBoolean("dark_mode", isDarkMode).apply()
                applyTheme()
            }
        }
        topBar.addView(themeToggleBtn)

        headerCard = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(28, 24, 28, 24)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, 0, 0, 24) }
        }

        val appIconView = ImageView(this).apply {
            setImageResource(R.drawable.app_logo)
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 32f
            }
            clipToOutline = true
            layoutParams = LinearLayout.LayoutParams(136, 136).apply {
                setMargins(0, 0, 28, 0)
            }
        }
        

        val titleColumn = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

        titleText = TextView(this).apply {
            text = "Red Game Translate"
            textSize = 20f
            setTypeface(null, Typeface.BOLD)
        }

        subtitleText = TextView(this).apply {
            text = "Ren'Py & HTML APK Türkçe Çevirici"
            textSize = 13f
            setPadding(0, 4, 0, 0)
        }

        titleColumn.addView(titleText)
        titleColumn.addView(subtitleText)
        headerCard.addView(appIconView)
        headerCard.addView(titleColumn)

        btnSelectApk = Button(this).apply {
            text = "1. Oyun APK Dosyası Seç"
            isAllCaps = false
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, 0, 0, 14) }
            setOnClickListener { pickApkLauncher.launch("application/vnd.android.package-archive") }
        }

        btnImportModel = Button(this).apply {
            text = "2. Harici Yapay Zeka Modeli İçe Aktar (.zip)"
            isAllCaps = false
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, 0, 0, 20) }
            setOnClickListener { importModelLauncher.launch("application/zip") }
        }

        modeCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(28, 20, 28, 20)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, 0, 0, 22) }
        }

        modeTitleText = TextView(this).apply {
            text = "ÇEVİRİ MOTORU"
            textSize = 12f
            setTypeface(null, Typeface.BOLD)
            setPadding(0, 0, 0, 8)
        }

        modeGroup = RadioGroup(this).apply {
            orientation = RadioGroup.VERTICAL
            radioOnline = RadioButton(this@MainActivity).apply {
                id = 1
                text = "Çevrimiçi Motor (Ücretsiz)"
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

        btnStart = Button(this).apply {
            text = "3. TÜRKÇEYE ÇEVİR VE APK OLUŞTUR"
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, 0, 0, 18) }
            setOnClickListener { startTranslationProcess() }
        }

        progressBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            setPadding(0, 8, 0, 8)
        }

        statusText = TextView(this).apply {
            text = "Hazır. Lütfen bir oyun APK'sı seçin."
            textSize = 13f
            setPadding(0, 4, 0, 22)
        }

        val logHeaderRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        logTitleText = TextView(this).apply {
            text = "Tanı ve Hata Günlüğü (Sebep-Çözüm)"
            textSize = 14f
            setTypeface(null, Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

        btnCopyLogs = Button(this).apply {
            text = "Logları Kopyala"
            textSize = 12f
            isAllCaps = false
            setOnClickListener {
                val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText("RedGameTranslateLogs", logTextView.text))
                Toast.makeText(this@MainActivity, "Hata günlükleri panoya kopyalandı!", Toast.LENGTH_SHORT).show()
            }
        }

        logHeaderRow.addView(logTitleText)
        logHeaderRow.addView(btnCopyLogs)

        logScrollView = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                480
            ).apply { setMargins(0, 12, 0, 0) }
            setPadding(24, 20, 24, 20)
        }

        logTextView = TextView(this).apply {
            text = "[SİSTEM] Red Game Translate başlatıldı. İşlem adımları ve olası hata sebepleri burada görünecek.\n"
            textSize = 12f
            typeface = Typeface.MONOSPACE
            setTextIsSelectable(true)
        }

        logScrollView.addView(logTextView)

        mainLayout.addView(topBar)
        mainLayout.addView(headerCard)
        mainLayout.addView(btnSelectApk)
        mainLayout.addView(btnImportModel)
        mainLayout.addView(modeCard)
        mainLayout.addView(btnStart)
        mainLayout.addView(progressBar)
        mainLayout.addView(statusText)
        mainLayout.addView(logHeaderRow)
        mainLayout.addView(logScrollView)

        rootScroll.addView(mainLayout)
        setContentView(rootScroll)

        applyTheme()
           checkAllFilesPermission()
        requestShizukuPermissionIfAvailable()
        
    }

    private fun makeRoundedCard(fillHex: String, strokeHex: String, radiusDp: Float = 24f): GradientDrawable {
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
        btnStart.background = makeRoundedCard("#B72424", "#8E1919", 24f)

        if (isDarkMode) {
            window.statusBarColor = Color.parseColor("#121316")
            rootScroll.setBackgroundColor(Color.parseColor("#121316"))
            mainLayout.setBackgroundColor(Color.parseColor("#121316"))

            themeToggleBtn.text = "☀️ Gündüz Modu"
            themeToggleBtn.setTextColor(Color.parseColor("#F1F3F5"))
            themeToggleBtn.background = makeRoundedCard("#22252B", "#343942", 40f)

            headerCard.background = makeRoundedCard("#1C1E24", "#2E323B", 28f)
            titleText.setTextColor(Color.parseColor("#F8F9FA"))
            subtitleText.setTextColor(Color.parseColor("#ADB5BD"))

            btnSelectApk.setTextColor(Color.parseColor("#F1F3F5"))
            btnSelectApk.background = makeRoundedCard("#1E2128", "#343A46", 20f)

            btnImportModel.setTextColor(Color.parseColor("#F1F3F5"))
            btnImportModel.background = makeRoundedCard("#1E2128", "#343A46", 20f)

            modeCard.background = makeRoundedCard("#1C1E24", "#2E323B", 24f)
            modeTitleText.setTextColor(Color.parseColor("#ADB5BD"))
            radioOnline.setTextColor(Color.parseColor("#F1F3F5"))
            radioOffline.setTextColor(Color.parseColor("#F1F3F5"))
            radioOnline.buttonTintList = ColorStateList.valueOf(Color.parseColor("#E05252"))
            radioOffline.buttonTintList = ColorStateList.valueOf(Color.parseColor("#E05252"))

            statusText.setTextColor(Color.parseColor("#CED4DA"))
            logTitleText.setTextColor(Color.parseColor("#E9ECEF"))

            btnCopyLogs.setTextColor(Color.parseColor("#F1F3F5"))
            btnCopyLogs.background = makeRoundedCard("#22252B", "#343942", 18f)

            logScrollView.background = makeRoundedCard("#0D0E11", "#2B303A", 20f)
            logTextView.setTextColor(Color.parseColor("#D8DEE9"))
        } else {
            window.statusBarColor = Color.parseColor("#F5F1EB")
            rootScroll.setBackgroundColor(Color.parseColor("#F5F1EB"))
            mainLayout.setBackgroundColor(Color.parseColor("#F5F1EB"))

            themeToggleBtn.text = "🌙 Gece Modu"
            themeToggleBtn.setTextColor(Color.parseColor("#2B2623"))
            themeToggleBtn.background = makeRoundedCard("#EAE3D9", "#D5CBBF", 40f)

            headerCard.background = makeRoundedCard("#EFE9E0", "#DFD6C9", 28f)
            titleText.setTextColor(Color.parseColor("#1F1B18"))
            subtitleText.setTextColor(Color.parseColor("#5C534B"))

            btnSelectApk.setTextColor(Color.parseColor("#1F1B18"))
            btnSelectApk.background = makeRoundedCard("#FFFFFF", "#DCD3C6", 20f)

            btnImportModel.setTextColor(Color.parseColor("#1F1B18"))
            btnImportModel.background = makeRoundedCard("#FFFFFF", "#DCD3C6", 20f)

            modeCard.background = makeRoundedCard("#FFFFFF", "#DCD3C6", 24f)
            modeTitleText.setTextColor(Color.parseColor("#5C534B"))
            radioOnline.setTextColor(Color.parseColor("#1F1B18"))
            radioOffline.setTextColor(Color.parseColor("#1F1B18"))
            radioOnline.buttonTintList = ColorStateList.valueOf(redAccent)
            radioOffline.buttonTintList = ColorStateList.valueOf(redAccent)

            statusText.setTextColor(Color.parseColor("#3D3630"))
            logTitleText.setTextColor(Color.parseColor("#1F1B18"))

            btnCopyLogs.setTextColor(Color.parseColor("#1F1B18"))
            btnCopyLogs.background = makeRoundedCard("#EAE3D9", "#D5CBBF", 18f)

            logScrollView.background = makeRoundedCard("#23252A", "#3A3E47", 20f)
            logTextView.setTextColor(Color.parseColor("#E6EAF0"))
        }
    }

    private fun appendLog(message: String) {
        val time = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())
        runOnUiThread {
            logTextView.append("\n[$time] $message\n")
            logScrollView.post { logScrollView.fullScroll(View.FOCUS_DOWN) }
        }
    }

    private fun startTranslationProcess() {
        val inputApk = selectedApkFile
        if (inputApk == null || !inputApk.exists()) {
            appendLog("[UYARI] İşlem başlatılamadı.\n• SEBEP: Henüz bir oyun APK dosyası seçilmedi.\n• ÇÖZÜM: '1. Oyun APK Dosyası Seç' butonuna basıp cihazınızdan bir APK seçin.")
            Toast.makeText(this, "Önce bir APK dosyası seçmelisiniz!", Toast.LENGTH_SHORT).show()
            return
        }

        val mode = if (modeGroup.checkedRadioButtonId == 2) "offline" else "online"
        val rawOutput = File(cacheDir, "translated_unsigned.apk")
        val finalSignedApk = File(getExternalFilesDir(null), "RedGameTranslate_${System.currentTimeMillis()}.apk")
        val workDir = File(cacheDir, "work_dir").absolutePath
        val modelsDir = File(filesDir, "ai_models").absolutePath

        statusText.text = "Çeviri işlemi sürüyor ($mode)..."
        progressBar.progress = 10
        appendLog("İşlem başlatıldı (Mod: ${mode.uppercase()})...")

        thread {
            try {
                val py = Python.getInstance()
                val bridge = py.getModule("engine_bridge")

                bridge.callAttr(
                    "start_apk_translation",
                    inputApk.absolutePath,
                    rawOutput.absolutePath,
                    mode,
                    workDir,
                    modelsDir,
                    null
                )

                runOnUiThread {
                    statusText.text = "APK dijital olarak imzalanıyor..."
                    progressBar.progress = 85
                }
                appendLog("[4/4] APK dosyasına Android v1+v2 dijital imzası atılıyor...")

                signApkFile(rawOutput, finalSignedApk)

                runOnUiThread {
                    progressBar.progress = 100
                    statusText.text = "Tamamlandı! APK hazır."
                    appendLog("[BAŞARILI] Çevrilmiş APK oluşturuldu!\nKayıt Yolu: ${finalSignedApk.absolutePath}")
                }
            } catch (e: Exception) {
                runOnUiThread {
                    progressBar.progress = 0
                    statusText.text = "İşlem hata ile durdu! Sebebi aşağıda listelendi."
                    appendLog(e.message ?: "Bilinmeyen hata oluştu.")
                }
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
                "• ÇÖZÜM: Telefon depolama alanınızda yeterli boş yer (en az oyun boyutunun 2 katı) olduğundan emin olun."
            )
        }
    }
    private fun checkAllFilesPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            if (!Environment.isExternalStorageManager()) {
                appendLog("[İZİN] Tüm dosyalara erişim izni kapalı. Ayarlar ekranı açılıyor...")
                try {
                    val intent = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION).apply {
                        data = Uri.parse("package:$packageName")
                    }
                    startActivity(intent)
                } catch (e: Exception) {
                    startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
                }
            } else {
                appendLog("[SİSTEM] Tüm dosyalara erişim izni aktif.")
            }
        }
    }

    private fun requestShizukuPermissionIfAvailable() {
        try {
            if (Shizuku.pingBinder()) {
                if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) {
                    appendLog("[SHIZUKU] Bağlantı aktif ve yetki onaylı (Android/data erişimi açık).")
                } else {
                    appendLog("[SHIZUKU] Shizuku servisi algılandı, yetki onayı isteniyor...")
                    Shizuku.requestPermission(1001)
                }
            } else {
                appendLog("[SHIZUKU] Arka planda çalışan Shizuku servisi bulunamadı (isteğe bağlı).")
            }
        } catch (e: Exception) {
            appendLog("[SHIZUKU] Kontrol uyarısı: ${e.message}")
        }
    }

}
