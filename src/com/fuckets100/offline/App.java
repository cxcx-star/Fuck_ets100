package com.fuckets100.offline;

import android.app.Application;
import android.util.Log;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStreamWriter;
import java.io.Writer;

/** 记录未捕获异常，便于定位闪退。 */
public class App extends Application {

    static final String CRASH_FILE = "last_crash.txt";
    private static final String MARKER_FILE = "running.marker";

    /** 上一次进程没有走正常退出流程（崩溃或被系统/Shizuku 杀掉）。 */
    static boolean lastRunUnclean;

    @Override
    public void onCreate() {
        super.onCreate();
        try {
            File marker = new File(getFilesDir(), MARKER_FILE);
            lastRunUnclean = marker.exists();
            FileOutputStream mf = new FileOutputStream(marker);
            mf.write(String.valueOf(System.currentTimeMillis()).getBytes("UTF-8"));
            mf.close();
        } catch (Throwable ignored) {
        }
        final Thread.UncaughtExceptionHandler previous = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler(new Thread.UncaughtExceptionHandler() {
            @Override
            public void uncaughtException(Thread thread, Throwable throwable) {
                try {
                    String text = "thread=" + thread.getName() + "\n"
                            + "app=" + BuildInfo.VERSION + "\n\n"
                            + Log.getStackTraceString(throwable);
                    File f = new File(getFilesDir(), CRASH_FILE);
                    FileOutputStream fos = new FileOutputStream(f);
                    Writer w = new OutputStreamWriter(fos, "UTF-8");
                    w.write(text);
                    w.close();
                    fos.close();
                } catch (Throwable ignored) {
                }
                if (previous != null) {
                    previous.uncaughtException(thread, throwable);
                }
            }
        });
    }

    static String readCrash(android.content.Context context) {
        try {
            File f = new File(context.getFilesDir(), CRASH_FILE);
            if (!f.exists()) return null;
            byte[] buf = new byte[(int) f.length()];
            java.io.FileInputStream in = new java.io.FileInputStream(f);
            int n = in.read(buf);
            in.close();
            return new String(buf, 0, Math.max(0, n), "UTF-8");
        } catch (Throwable t) {
            return null;
        }
    }

    static void clearMarker(android.content.Context context) {
        try {
            new File(context.getFilesDir(), MARKER_FILE).delete();
        } catch (Throwable ignored) {
        }
    }

    static void clearCrash(android.content.Context context) {
        try {
            new File(context.getFilesDir(), CRASH_FILE).delete();
        } catch (Throwable ignored) {
        }
    }
}
