package com.miaomiao.footprint;

import android.Manifest;
import android.app.Activity;
import android.content.ContentValues;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.provider.MediaStore;
import android.view.View;
import android.webkit.GeolocationPermissions;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.webkit.JavascriptInterface;
import android.app.AlertDialog;
import android.app.PendingIntent;
import android.app.ProgressDialog;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.DialogInterface;
import android.content.IntentFilter;
import android.content.pm.PackageInstaller;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.widget.Toast;
import org.json.JSONObject;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;

public class MainActivity extends Activity {
    private WebView webView;
    private ValueCallback<Uri[]> fileCallback;
    private Uri cameraUri;
    private static final int REQ_FILE = 1001;
    private static final int REQ_EXPORT = 1003;
    private static final int REQ_IMPORT = 1004;
    private String pendingExportText;
    private byte[] pendingExportBytes;
    private static final int REQ_PERM = 1002;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        if (Build.VERSION.SDK_INT >= 23) {
            if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[]{
                        Manifest.permission.ACCESS_FINE_LOCATION,
                        Manifest.permission.ACCESS_COARSE_LOCATION
                }, REQ_PERM);
            }
        }

        webView = new WebView(this);
        webView.setLayoutParams(new android.view.ViewGroup.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.MATCH_PARENT));
        setContentView(webView);

        WebSettings s = webView.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setGeolocationEnabled(true);
        s.setAllowFileAccess(true);
        try { s.setAllowFileAccessFromFileURLs(true); } catch (Exception ignored) {} // MapLibre worker 同目录加载
        try { s.setAllowUniversalAccessFromFileURLs(true); } catch (Exception ignored) {}
        s.setAllowContentAccess(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setLoadWithOverviewMode(true);
        s.setUseWideViewPort(true);
        s.setSupportZoom(false);
        if (Build.VERSION.SDK_INT >= 21) {
            s.setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);
        }
        s.setUserAgentString(s.getUserAgentString() + " FootprintMap/1.4");
        webView.addJavascriptInterface(new UpdateBridge(), "AndroidUpdate");
        webView.addJavascriptInterface(new TrackBridge(), "AndroidTrack");
        webView.addJavascriptInterface(new FileBridge(), "AndroidFile");
        webView.addJavascriptInterface(new NotifyBridge(), "AndroidNotify");

        webView.setWebViewClient(new WebViewClient());
        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onGeolocationPermissionsShowPrompt(String origin,
                    GeolocationPermissions.Callback callback) {
                callback.invoke(origin, true, false);
            }

            @Override
            public boolean onShowFileChooser(WebView view,
                    ValueCallback<Uri[]> callback,
                    FileChooserParams params) {
                if (fileCallback != null) {
                    fileCallback.onReceiveValue(null);
                }
                fileCallback = callback;
                cameraUri = null;

                Intent gallery = new Intent(Intent.ACTION_GET_CONTENT);
                gallery.addCategory(Intent.CATEGORY_OPENABLE);
                gallery.setType("image/*");
                gallery.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);

                Intent chooser = Intent.createChooser(gallery, "选照片");

                // 拍照选项：照片存入系统相册，拿到 Uri 回传给网页
                try {
                    ContentValues values = new ContentValues();
                    values.put(MediaStore.Images.Media.TITLE, "footprint_" + System.currentTimeMillis());
                    values.put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg");
                    cameraUri = getContentResolver().insert(
                            MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values);
                    if (cameraUri != null) {
                        Intent camera = new Intent(MediaStore.ACTION_IMAGE_CAPTURE);
                        camera.putExtra(MediaStore.EXTRA_OUTPUT, cameraUri);
                        camera.addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                                | Intent.FLAG_GRANT_READ_URI_PERMISSION);
                        chooser.putExtra(Intent.EXTRA_INITIAL_INTENTS, new Intent[]{camera});
                    }
                } catch (Exception ignored) {
                    cameraUri = null;
                }

                try {
                    startActivityForResult(chooser, REQ_FILE);
                } catch (Exception e) {
                    fileCallback = null;
                    return false;
                }
                return true;
            }
        });

        webView.loadUrl("file:///android_asset/index.html");
        checkForUpdate(false);
        if (TrackService.isEnabled(this) && hasFineLocation()) startTrackService();
    }

    /* ---------- 备份文件导出/导入（不依赖服务器） ---------- */
    public class FileBridge {
        @JavascriptInterface public void save(final String name, final String text) {
            ui.post(new Runnable() { @Override public void run() {
                pendingExportText = text;
                pendingExportBytes = null;
                Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
                i.addCategory(Intent.CATEGORY_OPENABLE);
                String lower = name == null ? "" : name.toLowerCase();
                i.setType(lower.endsWith(".gpx") ? "application/gpx+xml"
                        : lower.endsWith(".kml") ? "application/vnd.google-earth.kml+xml"
                        : "application/json");
                i.putExtra(Intent.EXTRA_TITLE, name);
                try { startActivityForResult(i, REQ_EXPORT); }
                catch (Exception e) { toast("打不开文件保存界面"); }
            }});
        }
        /* 1.33 分享图（年度报告/海报）保存 PNG */
        @JavascriptInterface public void saveImage(final String name, final String base64) {
            ui.post(new Runnable() { @Override public void run() {
                try {
                    pendingExportBytes = android.util.Base64.decode(base64, android.util.Base64.DEFAULT);
                } catch (Exception e) { toast("图片生成失败，再试一次"); return; }
                pendingExportText = null;
                Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
                i.addCategory(Intent.CATEGORY_OPENABLE);
                i.setType("image/png");
                i.putExtra(Intent.EXTRA_TITLE, name);
                try { startActivityForResult(i, REQ_EXPORT); }
                catch (Exception e) { toast("打不开文件保存界面"); }
            }});
        }
        @JavascriptInterface public void pick() {
            ui.post(new Runnable() { @Override public void run() {
                Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                i.addCategory(Intent.CATEGORY_OPENABLE);
                i.setType("*/*");
                try { startActivityForResult(i, REQ_IMPORT); }
                catch (Exception e) { toast("打不开文件选择界面"); }
            }});
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        if (requestCode == REQ_EXPORT) {
            if (resultCode == RESULT_OK && data != null && data.getData() != null
                    && (pendingExportText != null || pendingExportBytes != null)) {
                try {
                    OutputStream os = getContentResolver().openOutputStream(data.getData());
                    if (pendingExportBytes != null) os.write(pendingExportBytes);
                    else os.write(pendingExportText.getBytes("UTF-8"));
                    os.close();
                    toast(pendingExportBytes != null ? "图片已保存" : "已导出，存好这个文件");
                } catch (Exception e) { toast("导出失败，换个位置再试"); }
            }
            pendingExportText = null;
            pendingExportBytes = null;
            return;
        }
        if (requestCode == REQ_IMPORT) {
            if (resultCode == RESULT_OK && data != null && data.getData() != null) {
                final Uri uri = data.getData();
                new Thread(new Runnable() { @Override public void run() {
                    try {
                        InputStream in = getContentResolver().openInputStream(uri);
                        java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
                        byte[] buf = new byte[65536]; int len;
                        while ((len = in.read(buf)) > 0) bos.write(buf, 0, len);
                        in.close();
                        final String text = new String(bos.toByteArray(), "UTF-8");
                        ui.post(new Runnable() { @Override public void run() {
                            webView.evaluateJavascript(
                                "window.__importBackup&&window.__importBackup("
                                + org.json.JSONObject.quote(text) + ")", null);
                        }});
                    } catch (Exception e) { toast("导入失败：文件读不了"); }
                }}).start();
            }
            return;
        }
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_FILE && fileCallback != null) {
            Uri[] results = null;
            if (resultCode == RESULT_OK) {
                if (data != null && data.getClipData() != null && data.getClipData().getItemCount() > 0) {
                    int n = data.getClipData().getItemCount();
                    results = new Uri[n];
                    for (int i = 0; i < n; i++) results[i] = data.getClipData().getItemAt(i).getUri();
                } else if (data != null && data.getData() != null) {
                    results = new Uri[]{data.getData()};
                } else if (cameraUri != null) {
                    results = new Uri[]{cameraUri};
                }
            }
            fileCallback.onReceiveValue(results);
            fileCallback = null;
            cameraUri = null;
        }
    }



    /* ---------- 好友动态本地通知桥（1.33） ---------- */
    public class NotifyBridge {
        @JavascriptInterface public void requestPermission() {
            ui.post(new Runnable() { @Override public void run() {
                if (Build.VERSION.SDK_INT >= 33
                        && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                                != PackageManager.PERMISSION_GRANTED) {
                    requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQ_PERM);
                }
            }});
        }
        @JavascriptInterface public void notify(final String title, final String text) {
            ui.post(new Runnable() { @Override public void run() {
                try {
                    android.app.NotificationManager nm =
                            (android.app.NotificationManager) getSystemService(NOTIFICATION_SERVICE);
                    if (nm == null) return;
                    if (Build.VERSION.SDK_INT >= 26) {
                        android.app.NotificationChannel ch = new android.app.NotificationChannel(
                                "friend_feed", "好友动态",
                                android.app.NotificationManager.IMPORTANCE_DEFAULT);
                        nm.createNotificationChannel(ch);
                    }
                    Intent open = new Intent(MainActivity.this, MainActivity.class);
                    open.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
                    PendingIntent pi = PendingIntent.getActivity(MainActivity.this, 7, open,
                            PendingIntent.FLAG_UPDATE_CURRENT
                                    | (Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0));
                    android.app.Notification.Builder b = Build.VERSION.SDK_INT >= 26
                            ? new android.app.Notification.Builder(MainActivity.this, "friend_feed")
                            : new android.app.Notification.Builder(MainActivity.this);
                    b.setSmallIcon(android.R.drawable.ic_dialog_map)
                     .setContentTitle(title)
                     .setContentText(text)
                     .setStyle(new android.app.Notification.BigTextStyle().bigText(text))
                     .setContentIntent(pi)
                     .setAutoCancel(true);
                    nm.notify(7001, b.build());
                } catch (Exception ignored) {}
            }});
        }
    }

    /* ---------- 后台轨迹记录桥 ---------- */
    private boolean hasFineLocation() {
        return Build.VERSION.SDK_INT < 23
                || checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)
                        == PackageManager.PERMISSION_GRANTED;
    }
    private boolean hasBackgroundLocation() {
        return Build.VERSION.SDK_INT < 29
                || checkSelfPermission(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
                        == PackageManager.PERMISSION_GRANTED;
    }
    private void startTrackService() {
        try {
            Intent svc = new Intent(this, TrackService.class);
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(svc);
            else startService(svc);
        } catch (Exception ignored) {}
    }
    private void guideBackgroundPermission() {
        new AlertDialog.Builder(this)
                .setTitle("还差一步：定位选「始终允许」")
                .setMessage("后台记录需要把定位权限改成「始终允许」。\n\n"
                        + "点「去设置」→ 权限 → 位置 → 选「始终允许」。\n"
                        + "回来后再点一次开启后台记录。\n\n"
                        + "没改之前，打开软件时照常记录，只是关掉就不记了。")
                .setPositiveButton("去设置", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) {
                        try {
                            startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                    Uri.parse("package:" + getPackageName())));
                        } catch (Exception ignored) {}
                    }
                })
                .setNegativeButton("先不", null).show();
    }
    private void guideBatteryWhitelist() {
        try {
            android.os.PowerManager pm = (android.os.PowerManager) getSystemService(POWER_SERVICE);
            if (pm != null && Build.VERSION.SDK_INT >= 23
                    && !pm.isIgnoringBatteryOptimizations(getPackageName())) {
                new AlertDialog.Builder(this)
                        .setTitle("建议允许后台运行")
                        .setMessage("为了关掉软件后不被系统杀掉记录，建议把「足迹地图」加入电池优化白名单（允许后台活动）。")
                        .setPositiveButton("去允许", new DialogInterface.OnClickListener() {
                            @Override public void onClick(DialogInterface d, int w) {
                                try {
                                    // 不声明敏感的电池优化权限，改跳系统电池优化设置列表手动选
                                    startActivity(new Intent(
                                            Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
                                } catch (Exception ignored) {}
                            }
                        })
                        .setNegativeButton("以后再说", null).show();
            }
        } catch (Exception ignored) {}
    }

    public class TrackBridge {
        @JavascriptInterface public boolean isEnabled() { return TrackService.isEnabled(MainActivity.this); }
        @JavascriptInterface public boolean hasBackground() { return hasBackgroundLocation(); }
        @JavascriptInterface public void setEnabled(final boolean on) {
            ui.post(new Runnable() { @Override public void run() {
                if (!on) {
                    TrackService.setEnabledPref(MainActivity.this, false);
                    stopService(new Intent(MainActivity.this, TrackService.class));
                    toast("后台记录已暂停");
                    return;
                }
                if (!hasFineLocation()) {
                    if (Build.VERSION.SDK_INT >= 23) requestPermissions(new String[]{
                            Manifest.permission.ACCESS_FINE_LOCATION,
                            Manifest.permission.ACCESS_COARSE_LOCATION}, REQ_PERM);
                    toast("先允许定位权限，再开启后台记录");
                    return;
                }
                if (Build.VERSION.SDK_INT >= 33
                        && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                                != PackageManager.PERMISSION_GRANTED) {
                    requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQ_PERM);
                }
                TrackService.setEnabledPref(MainActivity.this, true);
                startTrackService();
                if (!hasBackgroundLocation()) guideBackgroundPermission();
                else {
                    toast("后台记录已开启，关掉软件也会点亮");
                    guideBatteryWhitelist();
                }
            }});
        }
        /** 取走原生侧记的点（JSON 数组 [[lat,lng,ts],...]）并清空文件，JS 侧合并去重。 */
        @JavascriptInterface public String drainPoints() {
            try {
                File f = TrackService.trackFile(MainActivity.this);
                if (!f.exists()) return "[]";
                BufferedReader br = new BufferedReader(new InputStreamReader(
                        new FileInputStream(f), "UTF-8"));
                StringBuilder sb = new StringBuilder("[");
                String line; boolean first = true;
                while ((line = br.readLine()) != null) {
                    String[] parts = line.trim().split(",");
                    if (parts.length != 3) continue;
                    if (!first) sb.append(",");
                    first = false;
                    sb.append("[").append(parts[0]).append(",").append(parts[1])
                      .append(",").append(parts[2]).append("]");
                }
                br.close();
                // 清空（服务可能同时在写，极小概率丢一两个点，可接受）
                new FileOutputStream(f).close();
                return sb.append("]").toString();
            } catch (Exception e) { return "[]"; }
        }
    }

    /* ---------- 应用内更新 ----------
       更新源容错：依次尝试 UPDATE_URLS 里的地址，第一个成功的为准，
       全部失败只提示、不影响正常使用（记录都在手机本地）。
       主地址挂在用户阿里云 ECS（2027-03-20 到期）+ Tailscale Funnel 上；
       服务器到期/换托管时，把新托管的 version.json 地址填进备用位
       （或替换主地址），发一版新 APK 即可，旧版本靠备用位也能找到新版。
       version.json 里除 apkUrl 外还可带 apkUrls 数组，下载依次尝试。 */
    private static final String[] UPDATE_URLS = {
            "https://miaomiao-ecs.tail28f3b2.ts.net/version.json", // 主：ECS+Funnel
            "", // 备用1：换托管后填这里，如 GitHub Releases / 对象存储的 version.json
            ""  // 备用2：同上
    };
    private final Handler ui = new Handler(Looper.getMainLooper());

    public class UpdateBridge {
        @JavascriptInterface
        public void checkUpdate() { checkForUpdate(true); }
        @JavascriptInterface
        public String versionName() {
            try { return getPackageManager().getPackageInfo(getPackageName(), 0).versionName; }
            catch (Exception e) { return ""; }
        }
    }

    private int localVersionCode() {
        try {
            android.content.pm.PackageInfo pi = getPackageManager().getPackageInfo(getPackageName(), 0);
            return Build.VERSION.SDK_INT >= 28 ? (int) pi.getLongVersionCode() : pi.versionCode;
        } catch (Exception e) { return 0; }
    }

    private JSONObject fetchVersionJson(String url) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(8000); c.setReadTimeout(8000);
        c.setRequestProperty("Cache-Control", "no-cache");
        if (c.getResponseCode() != 200) throw new Exception("HTTP " + c.getResponseCode());
        BufferedReader br = new BufferedReader(new InputStreamReader(c.getInputStream(), "UTF-8"));
        StringBuilder sb = new StringBuilder(); String line;
        while ((line = br.readLine()) != null) sb.append(line);
        br.close();
        return new JSONObject(sb.toString());
    }

    private void checkForUpdate(final boolean manual) {
        new Thread(new Runnable() {
            @Override public void run() {
                JSONObject found = null;
                for (String url : UPDATE_URLS) {
                    if (url == null || url.isEmpty()) continue; // 备用位未填，跳过
                    try { found = fetchVersionJson(url); break; }
                    catch (Exception ignored) { /* 这个地址不行，试下一个 */ }
                }
                if (found == null) {
                    if (manual) toast("检查更新失败：更新源暂时连不上，不影响正常使用，记录都在手机里，稍后再试");
                    return;
                }
                final JSONObject j = found;
                final int remote = j.optInt("versionCode", 0);
                ui.post(new Runnable() {
                    @Override public void run() {
                        if (remote > localVersionCode()) showUpdateDialog(j);
                        else if (manual) toast("已经是最新版本了");
                    }
                });
            }
        }).start();
    }

    private void showUpdateDialog(final JSONObject j) {
        String msg = "新版本 " + j.optString("versionName", "") + "\n\n" + j.optString("notes", "");
        new AlertDialog.Builder(this)
                .setTitle("足迹地图有新版本")
                .setMessage(msg)
                .setPositiveButton("立即更新", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) {
                        java.util.List<String> urls = new ArrayList<String>();
                        org.json.JSONArray arr = j.optJSONArray("apkUrls");
                        if (arr != null) for (int i = 0; i < arr.length(); i++) {
                            String u = arr.optString(i, ""); if (!u.isEmpty()) urls.add(u);
                        }
                        String main = j.optString("apkUrl", "");
                        if (!main.isEmpty() && !urls.contains(main)) urls.add(0, main);
                        downloadAndInstall(urls, 0);
                    }
                })
                .setNegativeButton("以后再说", null)
                .show();
    }

    private void downloadAndInstall(final java.util.List<String> apkUrls, final int idx) {
        final String apkUrl = idx < apkUrls.size() ? apkUrls.get(idx) : "";
        if (apkUrl == null || apkUrl.isEmpty()) { toast("更新地址为空"); return; }
        if (Build.VERSION.SDK_INT >= 26 && !getPackageManager().canRequestPackageInstalls()) {
            new AlertDialog.Builder(this)
                    .setTitle("需要允许安装")
                    .setMessage("请先允许「足迹地图」安装应用，回来再点一次检查更新。")
                    .setPositiveButton("去设置", new DialogInterface.OnClickListener() {
                        @Override public void onClick(DialogInterface d, int w) {
                            try {
                                startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                        Uri.parse("package:" + getPackageName())));
                            } catch (Exception ignored) {}
                        }
                    })
                    .setNegativeButton("取消", null).show();
            return;
        }
        final ProgressDialog pd = new ProgressDialog(this);
        pd.setTitle("正在下载新版本");
        pd.setProgressStyle(ProgressDialog.STYLE_HORIZONTAL);
        pd.setCancelable(false);
        pd.show();
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    HttpURLConnection c = (HttpURLConnection) new URL(apkUrl).openConnection();
                    c.setConnectTimeout(15000); c.setReadTimeout(30000);
                    if (c.getResponseCode() != 200) throw new Exception("HTTP " + c.getResponseCode());
                    int total = c.getContentLength();
                    File out = new File(getCacheDir(), "footprint-update.apk");
                    InputStream in = c.getInputStream();
                    OutputStream os = new FileOutputStream(out);
                    byte[] buf = new byte[65536]; int len; long done = 0;
                    while ((len = in.read(buf)) > 0) {
                        os.write(buf, 0, len); done += len;
                        if (total > 0) {
                            final int pct = (int) (done * 100 / total);
                            ui.post(new Runnable() { @Override public void run() { pd.setProgress(pct); } });
                        }
                    }
                    os.close(); in.close();
                    ui.post(new Runnable() { @Override public void run() { pd.dismiss(); } });
                    installApk(out);
                } catch (final Exception e) {
                    if (idx + 1 < apkUrls.size()) { // 这个下载地址不行，自动换下一个
                        ui.post(new Runnable() { @Override public void run() { pd.dismiss(); } });
                        downloadAndInstall(apkUrls, idx + 1);
                        return;
                    }
                    ui.post(new Runnable() {
                        @Override public void run() {
                            pd.dismiss();
                            new AlertDialog.Builder(MainActivity.this)
                                    .setTitle("下载失败")
                                    .setMessage("新版本没下载下来，检查网络后重试。不影响现在这版正常使用。")
                                    .setPositiveButton("重试", new DialogInterface.OnClickListener() {
                                        @Override public void onClick(DialogInterface d, int w) { downloadAndInstall(apkUrls, 0); }
                                    })
                                    .setNegativeButton("取消", null).show();
                        }
                    });
                }
            }
        }).start();
    }

    private void installApk(File apk) {
        try {
            PackageInstaller installer = getPackageManager().getPackageInstaller();
            PackageInstaller.SessionParams params = new PackageInstaller.SessionParams(
                    PackageInstaller.SessionParams.MODE_FULL_INSTALL);
            int sessionId = installer.createSession(params);
            PackageInstaller.Session session = installer.openSession(sessionId);
            OutputStream os = session.openWrite("footprint.apk", 0, apk.length());
            InputStream in = new FileInputStream(apk);
            byte[] buf = new byte[65536]; int len;
            while ((len = in.read(buf)) > 0) os.write(buf, 0, len);
            session.fsync(os); os.close(); in.close();
            Intent intent = new Intent(this, MainActivity.class);
            intent.setAction("com.miaomiao.footprint.INSTALL_RESULT");
            PendingIntent pi = PendingIntent.getActivity(this, sessionId, intent,
                    PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0));
            session.commit(pi.getIntentSender());
            session.close();
        } catch (final Exception e) {
            ui.post(new Runnable() { @Override public void run() { toast("拉起安装失败，请重试"); } });
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        if (intent != null && "com.miaomiao.footprint.INSTALL_RESULT".equals(intent.getAction())) {
            int status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
            if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
                Intent confirm = intent.getParcelableExtra(Intent.EXTRA_INTENT);
                if (confirm != null) startActivity(confirm);
            } else if (status != PackageInstaller.STATUS_SUCCESS) {
                toast("安装未完成，可以再点检查更新重试");
            }
        }
    }

    private void toast(final String msg) {
        ui.post(new Runnable() {
            @Override public void run() { Toast.makeText(MainActivity.this, msg, Toast.LENGTH_LONG).show(); }
        });
    }

    @Override
    protected void onPause() {
        // 1.55：退后台/关软件前强制落盘（打卡日志+IndexedDB），防刚打卡就退出丢失
        if (webView != null) {
            try { webView.evaluateJavascript("window.__footprintFlush&&window.__footprintFlush()", null); }
            catch (Exception ignored) {}
        }
        super.onPause();
    }

    @Override
    public void onBackPressed() {
        // 先问网页当前界面：地球是主界面（返回=退出），平面图返回回地球，
        // 面板/选点/大图先关一层。网页说没处理（false）才真正退出。
        if (webView == null) { super.onBackPressed(); return; }
        webView.evaluateJavascript(
                "(function(){try{return window.__footprintBack?window.__footprintBack():false}catch(e){return false}})()",
                new android.webkit.ValueCallback<String>() {
                    @Override public void onReceiveValue(String value) {
                        if (!"true".equals(value)) finish();
                    }
                });
    }
}
