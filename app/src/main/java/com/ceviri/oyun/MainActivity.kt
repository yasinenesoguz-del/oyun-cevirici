package com.ceviri.oyun

import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.widget.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import com.android.apksig.ApkSigner
import com.chaquo.python.Python
import com.chaquo.python.android.AndroidPlatform
import java.io.File
import java.io.FileOutputStream
import java.security.KeyPairGenerator
import kotlin.concurrent.thread

class MainActivity : AppCompatActivity() {

    private var selectedApkFile: File? = null
    private lateinit var statusText: TextView
    private lateinit var progressBar: ProgressBar
    private lateinit var modeGroup: RadioGroup

    private val pickApkLauncher = registerForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        uri?.let {
            val dest = File(cacheDir, "input_game.apk")
            contentResolver.openInputStream(it)?.use { input ->
                FileOutputStream(dest).use { output -> input.copyTo(output) }
            }
            selectedApkFile = dest
            statusText.text = "Seçilen Oyun APK: ${dest.name} (${dest.length() / (1024 * 1024)} MB)"
        }
    }

    private val importModelLauncher = registerForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        uri?.let {
            statusText.text = "Harici yapay zeka modeli içe aktarılıyor..."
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
                        statusText.text = "Harici Çevrimdışı Model başarıyla yüklendi ve aktif!"
                        Toast.makeText(this, "Model İçe Aktarıldı!", Toast.LENGTH_SHORT).show()
                    }
                } catch (e: Exception) {
                    runOnUiThread {
                        statusText.text = "Model Yükleme Hatası: ${e.message}"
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

        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 64, 48, 48)
            gravity = Gravity.CENTER_HORIZONTAL
        }

        val title = TextView(this).apply {
            text = "Ren'Py & HTML APK Türkçe Çevirici"
            textSize = 20f
            setPadding(0, 0, 0, 32)
        }

        val btnSelectApk = Button(this).apply {
            text = "1. Oyun APK Dosyası Seç"
            setOnClickListener { pickApkLauncher.launch("application/vnd.android.package-archive") }
        }

        val btnImportModel = Button(this).apply {
            text = "2. Harici Yapay Zeka Modeli İçe Aktar (.zip)"
            setOnClickListener { importModelLauncher.launch("application/zip") }
        }

        modeGroup = RadioGroup(this).apply {
            orientation = RadioGroup.HORIZONTAL
            setPadding(0, 24, 0, 24)
            addView(RadioButton(this@MainActivity).apply {
                id = 1
                text = "Çevrimiçi Motor (Ücretsiz)"
                isChecked = true
            })
            addView(RadioButton(this@MainActivity).apply {
                id = 2
                text = "Çevrimdışı Yerel AI"
            })
        }

        val btnStart = Button(this).apply {
            text = "3. Türkçeye Çevir ve APK Oluştur"
            setOnClickListener { startTranslationProcess() }
        }

        progressBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            setPadding(0, 32, 0, 16)
        }

        statusText = TextView(this).apply {
            text = "Hazır. Lütfen bir oyun APK'sı seçin."
            setPadding(0, 16, 0, 0)
        }

        layout.addView(title)
        layout.addView(btnSelectApk)
        layout.addView(btnImportModel)
        layout.addView(modeGroup)
        layout.addView(btnStart)
        layout.addView(progressBar)
        layout.addView(statusText)

        setContentView(layout)
    }

    private fun startTranslationProcess() {
        val inputApk = selectedApkFile
        if (inputApk == null || !inputApk.exists()) {
            Toast.makeText(this, "Önce bir APK dosyası seçmelisiniz!", Toast.LENGTH_SHORT).show()
            return
        }

        val mode = if (modeGroup.checkedRadioButtonId == 2) "offline" else "online"
        val rawOutput = File(cacheDir, "translated_unsigned.apk")
        val finalSignedApk = File(getExternalFilesDir(null), "Turkce_Oyun_${System.currentTimeMillis()}.apk")
        val workDir = File(cacheDir, "work_dir").absolutePath
        val modelsDir = File(filesDir, "ai_models").absolutePath

        statusText.text = "Oyun ayrıştırılıyor ve çeviri başlıyor ($mode)..."
        progressBar.progress = 5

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
                    modelsDir
                )

                runOnUiThread {
                    statusText.text = "APK dijital olarak imzalanıyor..."
                    progressBar.progress = 90
                }

                signApkFile(rawOutput, finalSignedApk)

                runOnUiThread {
                    progressBar.progress = 100
                    statusText.text = "Tamamlandı!\nKayıt Yeri: ${finalSignedApk.absolutePath}"
                }
            } catch (e: Exception) {
                runOnUiThread {
                    statusText.text = "Hata: ${e.message}"
                }
            }
        }
    }

    private fun signApkFile(inputApk: File, outputApk: File) {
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
    }
}
