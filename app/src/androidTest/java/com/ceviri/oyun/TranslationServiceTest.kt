package com.ceviri.oyun

import android.app.NotificationManager
import android.app.Notification
import android.content.Context
import android.content.Intent
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Test
import org.junit.Assert.*
import java.io.File
import java.util.zip.*

class TranslationServiceTest {
    @Test fun runawayNeedsSustainedRepetition() {
        val repeated = LongArray(65) { (it % 4).toLong() }
        assertTrue(OnnxGreedy.runaway(repeated,64,10))
        assertFalse(OnnxGreedy.runaway(repeated,64,40))
        assertFalse(OnnxGreedy.runaway(repeated,20,3))
        repeated[61] = 123
        assertFalse(OnnxGreedy.runaway(repeated,64,10))
    }

    @Test fun backgroundTranslationAndHistory() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val dir = File(ctx.cacheDir,"translation-test").apply { mkdirs() }
        val input = File(dir,"input.apk")
        val output = File(dir,"result.apk")
        output.delete()
        val manifest = ZipFile(ctx.applicationInfo.sourceDir).use { zip ->
            zip.getInputStream(zip.getEntry("AndroidManifest.xml")).use { it.readBytes() }
        }
        ZipOutputStream(input.outputStream()).use { zip ->
            zip.putNextEntry(ZipEntry("AndroidManifest.xml"))
            zip.write(manifest)
            zip.closeEntry()
            zip.putNextEntry(ZipEntry("assets/www/index.html"))
            val samples = (1..15).joinToString("") { "<p>I waited for the train for $it minutes.</p>" }
            zip.write("<html><body><p>Hello, how are you?</p><p>You wake up.</p><p>How are you feeling after waking up?</p>$samples</body></html>".toByteArray())
            zip.closeEntry()
        }
        val request = Intent(ctx,TranslationService::class.java).apply {
            putExtra("input",input.path)
            putExtra("output",output.path)
            putExtra("raw",File(dir,"unsigned.apk").path)
            putExtra("work",File(dir,"work").path)
            putExtra("mode","offline")
            putExtra("model","toz-cevir-1-android-onnx")
            putExtra("from","en")
            putExtra("to","tr")
            putExtra("provider","google")
            putExtra("activation","auto")
        }
        val nm = ctx.getSystemService(NotificationManager::class.java)
        val screen = ActivityScenario.launch(MainActivity::class.java)
        try {
            screen.onActivity { it.startForegroundService(request) }
            val deadline = System.currentTimeMillis() + 15000
            while (nm.activeNotifications.none { it.id == 143 } && System.currentTimeMillis() < deadline) Thread.sleep(25)
            val note = nm.activeNotifications.firstOrNull { it.id == 143 }?.notification
                ?: error("No progress notification. " + nm.activeNotifications.map { it.id } + TranslationLog.read(ctx).takeLast(1800))
            assertEquals(100,note.extras.getInt(Notification.EXTRA_PROGRESS_MAX))
        } finally {
            screen.close()
        }
        val end = System.currentTimeMillis() + 120000
        while (nm.activeNotifications.none { it.id == 144 } && System.currentTimeMillis() < end) Thread.sleep(100)
        assertTrue(TranslationLog.read(ctx).takeLast(1600),output.isFile)
        ZipFile(output).use { zip ->
            val html = zip.getInputStream(zip.getEntry("assets/www/index.html")).bufferedReader().use { it.readText() }
            assertFalse(html,html.contains("Hello, how are you?"))
            android.util.Log.i("TozProbe","Background output: " + html)
        }
        TranslationLog.saveError(ctx,"test-history")
        ActivityScenario.launch(MainActivity::class.java).use {
            assertEquals("test-history",TranslationLog.lastError(ctx))
            assertTrue(TranslationLog.read(ctx).contains("[BAŞARILI]"))
            TranslationLog.clear(ctx)
            assertNull(TranslationLog.lastError(ctx))
            assertEquals("",TranslationLog.read(ctx))
        }
    }
}
