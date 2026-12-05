package com.dsh.fastdrop;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.StateListDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

public class MainActivity extends Activity {

    private static final int REQ_STORAGE = 42;
    private static final int MAX_ROWS = 40;

    private final Handler ui = new Handler();
    private TextView urlView;
    private TextView tipView;
    private TextView stateView;
    private TextView progressText;
    private TextView emptyView;
    private ProgressBar progressBar;
    private ImageView qrView;
    private LinearLayout fileList;

    private String lastQrText = "";
    private String lastSignature = "";
    private int tickCount;
    private long lastDone;
    private long lastAt;

    private final Runnable tick = new Runnable() {
        public void run() {
            refreshStatus();
            tickCount++;
            if (tickCount % 3 == 0) {
                refreshFiles();
            }
            ui.postDelayed(this, 500);
        }
    };

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        getWindow().setFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN,
                WindowManager.LayoutParams.FLAG_FULLSCREEN);
        getWindow().getDecorView().setSystemUiVisibility(0x00000002 | 0x00000004 | 0x00001000);

        buildUi();
        ensurePermission();
        startService(new Intent(this, FastDropService.class));
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }

    private void buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xFF0F1115);
        root.setPadding(dp(28), dp(20), dp(28), dp(18));

        // ---------- 顶部：信息 + 二维码 ----------
        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.TOP);

        LinearLayout left = new LinearLayout(this);
        left.setOrientation(LinearLayout.VERTICAL);
        top.addView(left, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView tag = new TextView(this);
        tag.setText("FAST DROP");
        tag.setTextColor(0xFF3DDC84);
        tag.setTextSize(11);
        left.addView(tag);

        TextView title = new TextView(this);
        title.setText("文件快传");
        title.setTextColor(0xFFF2F4F8);
        title.setTextSize(22);
        title.setPadding(0, dp(2), 0, 0);
        left.addView(title);

        tipView = new TextView(this);
        tipView.setText("手机浏览器打开下面的网址，或直接扫码");
        tipView.setTextColor(0xFF8B93A1);
        tipView.setTextSize(13);
        tipView.setPadding(0, dp(6), 0, dp(6));
        left.addView(tipView);

        urlView = new TextView(this);
        urlView.setTextColor(0xFF3DDC84);
        urlView.setTextSize(24);
        urlView.setTypeface(android.graphics.Typeface.MONOSPACE);
        urlView.setText("正在获取地址…");
        left.addView(urlView);

        stateView = new TextView(this);
        stateView.setTextColor(0xFF8B93A1);
        stateView.setTextSize(15);
        stateView.setPadding(0, dp(8), 0, dp(4));
        left.addView(stateView);

        progressBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progressBar.setMax(1000);
        progressBar.setVisibility(View.GONE);
        left.addView(progressBar, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(6)));

        progressText = new TextView(this);
        progressText.setTextColor(0xFF6B7484);
        progressText.setTextSize(11);
        progressText.setVisibility(View.GONE);
        left.addView(progressText);

        qrView = new ImageView(this);
        qrView.setScaleType(ImageView.ScaleType.FIT_CENTER);
        LinearLayout.LayoutParams qrLp = new LinearLayout.LayoutParams(dp(190), dp(190));
        qrLp.leftMargin = dp(16);
        top.addView(qrView, qrLp);

        root.addView(top);

        View line = new View(this);
        line.setBackgroundColor(0xFF232A38);
        LinearLayout.LayoutParams lineLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(1));
        lineLp.topMargin = dp(10);
        lineLp.bottomMargin = dp(6);
        root.addView(line, lineLp);

        TextView listTitle = new TextView(this);
        listTitle.setText("已接收文件（遥控器选中后按确定打开）");
        listTitle.setTextColor(0xFF8B93A1);
        listTitle.setTextSize(12);
        listTitle.setPadding(0, 0, 0, dp(6));
        root.addView(listTitle);

        ScrollView scroll = new ScrollView(this);
        scroll.setFocusable(false);
        fileList = new LinearLayout(this);
        fileList.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(fileList);
        root.addView(scroll, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        emptyView = new TextView(this);
        emptyView.setText("还没有收到文件");
        emptyView.setTextColor(0xFF4D5563);
        emptyView.setTextSize(13);
        emptyView.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams emptyLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        emptyLp.topMargin = dp(24);
        root.addView(emptyView, emptyLp);

        LinearLayout buttons = new LinearLayout(this);
        buttons.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams btnLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        btnLp.topMargin = dp(10);
        root.addView(buttons, btnLp);

        Button refresh = new Button(this);
        refresh.setText("刷新地址");
        refresh.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                refreshStatus();
                refreshFiles();
            }
        });
        buttons.addView(refresh);

        Button quit = new Button(this);
        quit.setText("退出");
        quit.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                stopService(new Intent(MainActivity.this, FastDropService.class));
                finish();
            }
        });
        buttons.addView(quit);

        setContentView(root);
    }

    private void ensurePermission() {
        if (Build.VERSION.SDK_INT >= 23) {
            if (checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE)
                    != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[]{android.Manifest.permission.WRITE_EXTERNAL_STORAGE},
                        REQ_STORAGE);
            }
        }
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] perms, int[] res) {
        if (code == REQ_STORAGE && res.length > 0 && res[0] == PackageManager.PERMISSION_GRANTED) {
            stopService(new Intent(this, FastDropService.class));
            startService(new Intent(this, FastDropService.class));
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        ui.removeCallbacks(tick);
        ui.post(tick);
        refreshFiles();
    }

    @Override
    protected void onPause() {
        super.onPause();
        ui.removeCallbacks(tick);
    }

    // ---------- 状态 ----------

    private void refreshStatus() {
        FastDropService s = FastDropService.get();
        if (s == null) {
            urlView.setText("服务启动中…");
            stateView.setText("");
            return;
        }
        if (s.port() < 0) {
            urlView.setText("启动失败");
            stateView.setText(s.serverError());
            return;
        }

        List<String> ips = Lan.ipv4();
        String url;
        if (ips.isEmpty()) {
            url = "没检测到局域网地址";
            tipView.setText("请检查电视是否连上网线或 WiFi");
        } else {
            url = "http://" + ips.get(0) + ":" + s.port();
            StringBuilder extra = new StringBuilder();
            for (int i = 1; i < ips.size() && i < 3; i++) {
                extra.append("   http://").append(ips.get(i)).append(':').append(s.port());
            }
            urlView.setText(extra.length() > 0 ? url + "\n" + extra.substring(3) : url);
            tipView.setText("手机和电视连同一个 WiFi · " + s.saveDirName());
        }
        if (!url.equals(lastQrText) && ips.size() > 0) {
            lastQrText = url;
            qrView.setImageBitmap(buildQr(url));
        }

        Status st = s.status();
        if (st.state() == Status.BUSY) {
            long done = st.done();
            long total = st.total();
            long now = System.currentTimeMillis();
            String speed = "";
            if (lastAt > 0 && now > lastAt + 400 && done > lastDone) {
                speed = " · " + human((done - lastDone) * 1000 / (now - lastAt)) + "/s";
            }
            if (now > lastAt + 400) {
                lastDone = done;
                lastAt = now;
            }
            stateView.setTextColor(0xFF3DDC84);
            stateView.setText("正在接收 " + st.currentName());
            progressBar.setVisibility(View.VISIBLE);
            progressText.setVisibility(View.VISIBLE);
            if (total > 0) {
                int p = (int) Math.min(1000, done * 1000 / total);
                progressBar.setIndeterminate(false);
                progressBar.setProgress(p);
                progressText.setText(human(done) + " / " + human(total) + speed);
            } else {
                progressBar.setIndeterminate(true);
                progressText.setText(human(done) + speed);
            }
        } else {
            lastAt = 0;
            progressBar.setVisibility(View.GONE);
            progressText.setVisibility(View.GONE);
            String err = st.error();
            if (err != null && err.length() > 0) {
                stateView.setTextColor(0xFFFFB454);
                stateView.setText("上次中断：" + err);
            } else if (st.lastDone() != null && st.lastDone().length() > 0) {
                stateView.setTextColor(0xFFE8EAED);
                stateView.setText("已收到：" + st.lastDone());
            } else {
                stateView.setTextColor(0xFF8B93A1);
                stateView.setText("等待手机连接…");
            }
        }
    }

    // ---------- 文件列表 ----------

    private void refreshFiles() {
        FastDropService s = FastDropService.get();
        if (s == null || s.dir() == null) {
            return;
        }
        File[] all = s.dir().listFiles();
        List<File> files = new ArrayList<File>();
        if (all != null) {
            for (int i = 0; i < all.length; i++) {
                File f = all[i];
                if (f.isFile() && !f.getName().endsWith(".part")) {
                    files.add(f);
                }
            }
        }
        File[] arr = files.toArray(new File[0]);
        Arrays.sort(arr, new Comparator<File>() {
            public int compare(File a, File b) {
                long d = b.lastModified() - a.lastModified();
                return d > 0 ? 1 : (d < 0 ? -1 : 0);
            }
        });
        int n = Math.min(arr.length, MAX_ROWS);
        StringBuilder sig = new StringBuilder();
        for (int i = 0; i < n; i++) {
            sig.append(arr[i].getName()).append('|').append(arr[i].length()).append(';');
        }
        emptyView.setVisibility(n == 0 ? View.VISIBLE : View.GONE);
        if (sig.toString().equals(lastSignature)) {
            return;
        }
        lastSignature = sig.toString();

        fileList.removeAllViews();
        for (int i = 0; i < n; i++) {
            fileList.addView(buildRow(arr[i]));
        }
    }

    private View buildRow(final File f) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setFocusable(true);
        row.setClickable(true);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(10), dp(2), dp(10), dp(2));
        row.setBackgroundDrawable(rowBackground());

        TextView name = new TextView(this);
        name.setText(f.getName());
        name.setTextColor(0xFFE8EAED);
        name.setTextSize(15);
        name.setSingleLine(true);
        name.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
        row.addView(name, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView size = new TextView(this);
        size.setText(human(f.length()));
        size.setTextColor(0xFF6B7484);
        size.setTextSize(11);
        size.setPadding(dp(10), 0, 0, 0);
        row.addView(size);

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(42));
        row.setLayoutParams(lp);
        row.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                openFile(f);
            }
        });
        return row;
    }

    private StateListDrawable rowBackground() {
        StateListDrawable d = new StateListDrawable();
        d.addState(new int[]{android.R.attr.state_focused}, new ColorDrawable(0xFF1E2A38));
        d.addState(new int[]{android.R.attr.state_pressed}, new ColorDrawable(0xFF263445));
        d.addState(new int[]{}, new ColorDrawable(0x00000000));
        return d;
    }

    private void openFile(File f) {
        String mime = mimeOf(f.getName());
        Intent i = new Intent(Intent.ACTION_VIEW);
        i.setDataAndType(Uri.fromFile(f), mime);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            startActivity(i);
        } catch (ActivityNotFoundException e) {
            Toast.makeText(this, "这台电视上没有能打开 " + f.getName() + " 的应用", Toast.LENGTH_LONG).show();
        } catch (Exception e) {
            Toast.makeText(this, "打开失败：" + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private static String mimeOf(String name) {
        String n = name.toLowerCase(Locale.US);
        if (n.endsWith(".apk")) {
            return "application/vnd.android.package-archive";
        }
        if (n.endsWith(".jpg") || n.endsWith(".jpeg")) {
            return "image/jpeg";
        }
        if (n.endsWith(".png")) {
            return "image/png";
        }
        if (n.endsWith(".gif") || n.endsWith(".webp")) {
            return "image/*";
        }
        if (n.endsWith(".mp4") || n.endsWith(".mkv") || n.endsWith(".avi") || n.endsWith(".ts")
                || n.endsWith(".mov") || n.endsWith(".flv")) {
            return "video/*";
        }
        if (n.endsWith(".mp3") || n.endsWith(".flac") || n.endsWith(".wav") || n.endsWith(".m4a")) {
            return "audio/*";
        }
        if (n.endsWith(".pdf")) {
            return "application/pdf";
        }
        if (n.endsWith(".txt") || n.endsWith(".log")) {
            return "text/plain";
        }
        return "*/*";
    }

    // ---------- 二维码 ----------

    private Bitmap buildQr(String text) {
        try {
            QrCode qr = QrCode.encode(text);
            int target = dp(190);
            int modules = qr.size() + 8;
            int px = Math.max(1, target / modules);
            int size = modules * px;
            Bitmap bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
            Canvas c = new Canvas(bmp);
            c.drawColor(0xFFFFFFFF);
            Paint paint = new Paint();
            paint.setColor(0xFF000000);
            for (int y = 0; y < qr.size(); y++) {
                for (int x = 0; x < qr.size(); x++) {
                    if (qr.get(x, y)) {
                        c.drawRect((x + 4) * px, (y + 4) * px, (x + 5) * px, (y + 5) * px, paint);
                    }
                }
            }
            return bmp;
        } catch (Exception e) {
            return null;
        }
    }

    private static String human(long n) {
        if (n < 1024) {
            return n + " B";
        }
        if (n < 1048576) {
            return String.format(Locale.US, "%.1f KB", n / 1024.0);
        }
        if (n < 1073741824L) {
            return String.format(Locale.US, "%.1f MB", n / 1048576.0);
        }
        return String.format(Locale.US, "%.2f GB", n / 1073741824.0);
    }
}
