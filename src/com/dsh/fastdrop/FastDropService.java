package com.dsh.fastdrop;

import android.app.Notification;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.net.wifi.WifiManager;
import android.os.Environment;
import android.os.IBinder;
import android.os.PowerManager;
import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;

/** 常驻服务：持有 HTTP 服务端，保证回桌面后手机还能继续传。 */
public class FastDropService extends Service {

    private static final String TAG = "FastDrop";
    private static volatile FastDropService instance;

    private HttpCore core;
    private Status status;
    private File dir;
    private int port = -1;
    private String error = "";
    private WifiManager.WifiLock wifiLock;
    private PowerManager.WakeLock wakeLock;

    public static FastDropService get() {
        return instance;
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        return START_STICKY;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        instance = this;
        status = new Status();
        dir = pickDir();

        String page = readAsset("index.html");
        core = new HttpCore(new UploadRouter(dir, page, status));
        try {
            port = core.start(8080);
            Log.i(TAG, "listening on " + port + " dir=" + dir);
        } catch (IOException e) {
            error = "端口启动失败：" + e.getMessage();
            port = -1;
            Log.e(TAG, "start failed", e);
        }

        startForeground(1001, buildNotification());
        holdLocks();
    }

    private File pickDir() {
        File base = null;
        try {
            base = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
        } catch (Throwable ignored) {
        }
        File d = new File(base != null ? base : getFilesDir(), "FastDrop");
        if (!d.exists() && !d.mkdirs() && !d.exists()) {
            d = new File(getFilesDir(), "FastDrop");
            d.mkdirs();
        }
        return d;
    }

    private Notification buildNotification() {
        Intent i = new Intent(this, MainActivity.class);
        PendingIntent pi = PendingIntent.getActivity(this, 0, i, PendingIntent.FLAG_UPDATE_CURRENT);
        Notification.Builder b = new Notification.Builder(this)
                .setSmallIcon(R.drawable.ic_stat)
                .setContentTitle("文件快传正在运行")
                .setContentText(port > 0 ? "手机可以往这台电视传文件" : "服务启动失败")
                .setContentIntent(pi)
                .setOngoing(true);
        return b.getNotification();
    }

    private void holdLocks() {
        try {
            PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "fastdrop:server");
            wakeLock.setReferenceCounted(false);
            wakeLock.acquire();
        } catch (Throwable ignored) {
        }
        try {
            WifiManager wm = (WifiManager) getSystemService(Context.WIFI_SERVICE);
            if (wm != null) {
                wifiLock = wm.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "fastdrop:wifi");
                wifiLock.setReferenceCounted(false);
                wifiLock.acquire();
            }
        } catch (Throwable ignored) {
        }
    }

    private String readAsset(String name) {
        try {
            InputStream in = getAssets().open(name);
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) {
                b.write(buf, 0, n);
            }
            in.close();
            return new String(b.toByteArray(), "UTF-8");
        } catch (IOException e) {
            return "<h1>页面资源缺失</h1>";
        }
    }

    public Status status() {
        return status;
    }

    public int port() {
        return port;
    }

    public String serverError() {
        return error;
    }

    public File dir() {
        return dir;
    }

    public String saveDirName() {
        return "保存在 " + dir.getAbsolutePath();
    }

    @Override
    public void onDestroy() {
        instance = null;
        if (core != null) {
            core.stop();
            core = null;
        }
        try {
            if (wakeLock != null && wakeLock.isHeld()) {
                wakeLock.release();
            }
        } catch (Throwable ignored) {
        }
        try {
            if (wifiLock != null && wifiLock.isHeld()) {
                wifiLock.release();
            }
        } catch (Throwable ignored) {
        }
        super.onDestroy();
    }
}
