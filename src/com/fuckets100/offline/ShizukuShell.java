package com.fuckets100.offline;

import android.content.pm.PackageManager;
import android.os.IBinder;
import android.os.ParcelFileDescriptor;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;

import moe.shizuku.server.IRemoteProcess;
import moe.shizuku.server.IShizukuService;
import rikka.shizuku.Shizuku;

/**
 * 通过 Shizuku 服务执行 sh 命令。
 *
 * 走 IShizukuService.newProcess（AIDL 直连），不依赖新版已移除的 Shizuku.newProcess 包装。
 */
public final class ShizukuShell {

    public static final class Result {
        public final int code;
        public final String out;

        Result(int code, String out) {
            this.code = code;
            this.out = out;
        }

        public boolean ok() {
            return code == 0;
        }
    }

    private ShizukuShell() {}

    public static boolean available() {
        try {
            return Shizuku.pingBinder();
        } catch (Throwable t) {
            return false;
        }
    }

    public static boolean granted() {
        try {
            return available() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED;
        } catch (Throwable t) {
            return false;
        }
    }

    public static int version() {
        try {
            return Shizuku.getVersion();
        } catch (Throwable t) {
            return -1;
        }
    }

    public static void requestPermission(int requestCode) {
        Shizuku.requestPermission(requestCode);
    }

    public static Result exec(String command) throws Exception {
        IBinder binder = Shizuku.getBinder();
        if (binder == null || !binder.pingBinder()) throw new IOException("Shizuku 服务未运行");
        IShizukuService service = IShizukuService.Stub.asInterface(binder);
        if (service == null) throw new IOException("无法连接 Shizuku 服务");

        final IRemoteProcess process = service.newProcess(new String[]{"sh", "-c", command}, null, null);
        if (process == null) throw new IOException("无法创建 shell 进程");

        final ByteArrayOutputStream out = new ByteArrayOutputStream();
        final ParcelFileDescriptor outFd = process.getInputStream();
        final ParcelFileDescriptor errFd = process.getErrorStream();

        Thread reader = new Thread(new Runnable() {
            @Override
            public void run() {
                InputStream in = null;
                try {
                    in = new ParcelFileDescriptor.AutoCloseInputStream(outFd);
                    byte[] buf = new byte[16384];
                    int n;
                    while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                } catch (Exception ignored) {
                } finally {
                    closeQuietly(in);
                }
            }
        }, "shizuku-stdout");
        reader.setDaemon(true);
        reader.start();

        Thread drain = new Thread(new Runnable() {
            @Override
            public void run() {
                InputStream in = null;
                try {
                    in = new ParcelFileDescriptor.AutoCloseInputStream(errFd);
                    byte[] buf = new byte[4096];
                    while (in.read(buf) > 0) {
                        // 丢弃 stderr
                    }
                } catch (Exception ignored) {
                } finally {
                    closeQuietly(in);
                }
            }
        }, "shizuku-stderr");
        drain.setDaemon(true);
        drain.start();

        reader.join(30000);
        int code = process.waitFor();
        return new Result(code, out.toString("UTF-8"));
    }

    private static void closeQuietly(InputStream in) {
        if (in != null) {
            try {
                in.close();
            } catch (IOException ignored) {
            }
        }
    }
}
