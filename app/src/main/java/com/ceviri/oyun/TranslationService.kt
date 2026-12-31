package com.ceviri.oyun

import android.app.*
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.*
import com.android.apksig.ApkVerifier
import com.chaquo.python.PyObject
import com.chaquo.python.Python
import java.io.File
import java.security.KeyPairGenerator
import java.text.SimpleDateFormat
import java.util.*
import kotlin.concurrent.thread

internal object TranslationLog {
    private fun file(context: Context) = File(context.filesDir, "logs/red_game_translate.log")
    private fun archive(context: Context) = File(file(context).path + ".1")
    private fun prefs(context: Context) = context.getSharedPreferences("translation_status", Context.MODE_PRIVATE)

    @Synchronized fun append(context: Context, message: String): String {
        val time = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date())
        val line = "[$time] $message\n"
        try {
            val current = file(context)
            current.parentFile?.mkdirs()
            if (current.length() > 1024L * 1024L) {
                val previous = archive(context)
                previous.delete()
                current.renameTo(previous)
            }
            current.appendText(line)
        } catch (e: Exception) {
            android.util.Log.e("TranslationLog","Günlük yazılamadı",e)
        }
        return line
    }

    @Synchronized fun read(context: Context): String {
        val recent = file(context).takeIf { it.isFile }?.readText().orEmpty().takeLast(100000)
        val old = if (recent.length < 100000) archive(context).takeIf { it.isFile }
            ?.readText().orEmpty().takeLast(100000 - recent.length) else ""
        return old + recent
    }

    fun saveError(context: Context, message: String) {
        prefs(context).edit().putString("lastError",message.take(16000)).apply()
    }
    fun lastError(context: Context) = prefs(context).getString("lastError",null)
    @Synchronized fun clear(context: Context) {
        file(context).delete()
        archive(context).delete()
        prefs(context).edit().remove("lastError").apply()
    }
}

internal class ApkWork(private val filesDir: File, private val updateProgress: (Int,String,String) -> Unit) {
    fun signApkFile(inputApk: File, outputApk: File) {
        try {
            signWithAppKey(inputApk, outputApk) { pct, detail ->
                updateProgress(pct, "APK imzalanıyor...", "Ne Yapılıyor: $detail")
            }
        } catch (e: Exception) {
            throw RuntimeException("[HATA TÜRÜ: APK İmzalama Hatası]\n• SEBEP: ${e.message}", e)
        }
    }

    fun signWorkDir(workDir: File, storedMarker: File, outputApk: File) {
        try {
            signDirWithAppKey(workDir, storedMarker, outputApk) { pct, detail ->
                updateProgress(pct, "APK imzalanıyor...", "Ne Yapılıyor: $detail")
            }
        } catch (e: Exception) {
            throw RuntimeException("[HATA TÜRÜ: APK İmzalama Hatası]\n• SEBEP: ${e.message}", e)
        }
    }

    fun verifyBuiltApk(apk: File) {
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
    private fun loadSigningKey(): Pair<java.security.PrivateKey, java.security.cert.X509Certificate> = synchronized(ApkWork::class.java) {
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
        Pair(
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
}

internal data class TranslationState(
    val input: File, val percent: Int, val title: String, val detail: String,
    val output: File? = null, val error: String? = null
) {
    val running get() = output == null && error == null
}

class TranslationService : Service() {
    companion object {
        private const val CHANNEL = "translation_progress"
        private const val ID = 143
        internal var latest: TranslationState? = null
            private set
        internal var observer: ((TranslationState) -> Unit)? = null
        internal fun dismiss() {
            if (latest?.running != true) latest = null
        }
    }

    private val main = Handler(Looper.getMainLooper())
    private var busy = false
    private var notified = 0L
    private lateinit var input: File
    private lateinit var notifications: NotificationManager
    private var lock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?) = null
    override fun onCreate() {
        super.onCreate()
        notifications = getSystemService(NotificationManager::class.java)
        notifications.createNotificationChannel(NotificationChannel(
            CHANNEL, "Çeviri ilerlemesi", NotificationManager.IMPORTANCE_LOW))
    }

    private fun notification(state: TranslationState): Notification {
        val open = Intent(this, MainActivity::class.java).addFlags(
            Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val builder = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_translation)
            .setContentIntent(PendingIntent.getActivity(this,0,open,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            .setOnlyAlertOnce(true).setOngoing(state.running).setAutoCancel(!state.running)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setContentTitle(if (state.running) "Oyun çevirisi  %${state.percent}" else state.title)
            .setContentText(if (state.running) state.title else "Ayrıntılar için uygulamayı aç")
        if (state.running) builder.setProgress(100,state.percent,false)
        return builder.build()
    }

    private fun publish(state: TranslationState) {
        latest = state
        val now = SystemClock.elapsedRealtime()
        if (!state.running || now - notified >= 1000) {
            notified = now
            try {
                notifications.notify(if (state.running) ID else ID + 1, notification(state))
            } catch (_: SecurityException) { /* Bildirim izni kapalı. */ }
        }
        observer?.invoke(state)
    }

    private fun report(pct: Int, title: String, detail: String) {
        main.post {
            val p = maxOf(latest?.percent ?: 0, pct.coerceIn(0,99))
            publish(TranslationState(input,p,title,detail))
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (busy) return START_NOT_STICKY
        if (intent == null || !intent.hasExtra("input")) {
            stopSelf()
            return START_NOT_STICKY
        }
        busy = true
        input = File(requireNotNull(intent.getStringExtra("input")))
        val initial = TranslationState(input,1,"Çeviri hazırlanıyor","APK okunuyor.")
        notifications.cancel(ID + 1)
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(ID, notification(initial),ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else startForeground(ID, notification(initial))
        publish(initial)
        thread(name="apk-translation") {
            val result = try {
                lock = getSystemService(PowerManager::class.java)
                    .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "RedGame:Translation")
                    .apply { acquire(6 * 60 * 60 * 1000L) }
                translate(intent)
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
                TranslationLog.append(this,"[HATA] $rawErr")
                TranslationLog.saveError(this,"Çeviri durdu\n$rawErr")
                TranslationState(input,0,"Çeviri durdu",rawErr,error=code)
            } finally {
                lock?.let { if (it.isHeld) it.release() }
            }
            main.post {
                publish(result)
                busy = false
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    private fun translate(request: Intent): TranslationState {
        fun arg(key: String) = requireNotNull(request.getStringExtra(key))
        val rawOutput = File(arg("raw"))
        val workDir = arg("work")
        val finalSignedApk = File(arg("output"))
        val bridge = Python.getInstance().getModule("engine_bridge")
        val progress = PyObject.fromJava(object : Any() {
            @Suppress("unused")
            fun onProgress(pct: Int, title: String, detail: String) {
                report(pct,title,detail)
                if (pct in listOf(5,25,31,85)) TranslationLog.append(this@TranslationService,"[AŞAMA %$pct] $title — $detail")
            }
        })
        val summary = bridge.callAttr("start_apk_translation",input.absolutePath,rawOutput.absolutePath,
            arg("mode"),workDir,File(filesDir,"ai_models").absolutePath,progress,
            arg("model"),arg("from"),arg("to"),arg("provider"),arg("activation")).toString()
        report(88,"APK imzalanıyor","Paket oluşturuluyor.")
        TranslationLog.append(this,"[İMZA] $summary")
        val marker = File(rawOutput.absolutePath + ".stored.txt")
        val signer = ApkWork(filesDir,::report)
        val pending = File(finalSignedApk.path + ".pending")
        try {
            signer.signWorkDir(File(workDir),marker,pending)
            report(96,"APK doğrulanıyor","Paket ve imza kontrol ediliyor.")
            signer.verifyBuiltApk(pending)
            check(pending.renameTo(finalSignedApk)) { "APK kaydedilemedi." }
        } finally {
            pending.delete()
        }
        File(workDir).deleteRecursively()
        marker.delete()
        val skipped = summary.substringAfter("Sınır nedeniyle korunan: ", "0").takeWhile { it.isDigit() }.toIntOrNull() ?: 0
        TranslationLog.append(this,"[BAŞARILI] APK doğrulandı. $finalSignedApk")
        return TranslationState(input,100,if (skipped > 0) "Kısmi çeviri" else "APK hazır",
            if (skipped > 0) "Model sınırı nedeniyle orijinal dilde kalan satır sayısı: $skipped" else finalSignedApk.name,
            output=finalSignedApk)
    }
}
