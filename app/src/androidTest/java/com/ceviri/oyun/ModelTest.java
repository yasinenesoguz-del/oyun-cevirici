package com.ceviri.oyun;

import android.content.Context;
import androidx.test.platform.app.InstrumentationRegistry;
import com.chaquo.python.Python;
import com.chaquo.python.android.AndroidPlatform;
import java.io.*;
import org.junit.Test;
import static org.junit.Assert.*;

public class ModelTest {
    @Test public void bundledGameTInference() {
        Context ctx = InstrumentationRegistry.getInstrumentation().getTargetContext();
        if (!Python.isStarted()) Python.start(new AndroidPlatform(ctx));
        com.chaquo.python.PyObject model = Python.getInstance().getModule("gamet_mobile").callAttr("GameT");
        try {
            assertEquals("Boş yuva", model.callAttr("try_translate", "Empty slot").toString());
            assertNull(model.callAttr("try_translate", "Hello [hero]"));
            assertEquals(1, model.get("hits").toInt());
        } finally {
            model.callAttr("close");
        }
    }

    @Test public void actualTozInference() throws Exception {
        Context ctx = InstrumentationRegistry.getInstrumentation().getTargetContext();
        if (!Python.isStarted()) Python.start(new AndroidPlatform(ctx));
        String model = "toz-cevir-1-android-onnx";
        File root = new File(ctx.getCacheDir(), "test_models");
        File folder = new File(root, model);
        assertTrue(folder.mkdirs() || folder.isDirectory());
        for (String file : ctx.getAssets().list(model)) {
            try (InputStream in = ctx.getAssets().open(model + "/" + file);
                 OutputStream out = new FileOutputStream(new File(folder, file))) {
                byte[] buf = new byte[65536];
                int n;
                while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
            }
        }
        String report = Python.getInstance().getModule("engine_bridge")
                .callAttr("test_offline_model", root.getAbsolutePath(), model).toString();
        android.util.Log.i("TozProbe", report);
        assertTrue(report, report.matches("(?isu).*(merhaba|selam|nasıl|naber|iyi misin).*"));
    }
}
