package com.miaomiao.footprint;

import android.Manifest;
import android.app.Activity;
import android.content.ContentValues;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.ImageDecoder;
import android.graphics.Matrix;
import android.media.ExifInterface;
import android.util.Base64;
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
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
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
    private static final int REQ_PHOTO = 1005;
    private boolean pageReady = false;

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
        webView.addJavascriptInterface(new PhotoBridge(), "AndroidPhoto");
        webView.addJavascriptInterface(new StoreBridge(), "AndroidStore");

        webView.setWebViewClient(new WebViewClient() {
            @Override public void onPageFinished(WebView view, String url) {
                pageReady = true;
                flushPhotoQueue();
            }
        });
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
                try {
                    startActivityForResult(makePhotoChooser(), REQ_FILE);
                } catch (Exception e) {
                    fileCallback = null;
                    deleteEmptyCameraEntry();
                    return false;
                }
                return true;
            }
        });

        webView.loadUrl("file:///android_asset/index.html");
        checkForUpdate(false);
        if (TrackService.isEnabled(this) && hasFineLocation()) startTrackService();
    }



    /* ---------- 1.60 原生耐久存储 ----------
       保存不能再只靠 WebView 的 localStorage/IndexedDB：IDB 没就绪/打开失败时
       旧版回退写 localStorage 全量记录（含照片必超配额），保存被整条挡住；
       IDB 异步写没提交就被杀也会丢。原生文件同步写+fsync+原子改名，
       日志（最近记录）同步落盘才算保存成功，全量快照后台写。 */
    public class StoreBridge {
        @JavascriptInterface public boolean saveJournal(String json) {
            return writeStoreFile("footprint-journal.json", json, true);
        }
        @JavascriptInterface public String loadJournal() {
            return readStoreFile("footprint-journal.json");
        }
        @JavascriptInterface public boolean saveSnapshot(final String json) {
            new Thread(new Runnable() { @Override public void run() {
                writeStoreFile("footprint-snapshot.json", json, true);
            }}).start();
            return true;
        }
        @JavascriptInterface public String loadSnapshot() {
            return readStoreFile("footprint-snapshot.json");
        }
    }
    private boolean writeStoreFile(String name, String text, boolean sync) {
        try {
            File dir = getFilesDir();
            File tmp = new File(dir, name + ".tmp");
            File dst = new File(dir, name);
            FileOutputStream os = new FileOutputStream(tmp);
            os.write(text.getBytes("UTF-8"));
            os.flush();
            if (sync) os.getFD().sync();
            os.close();
            if (!tmp.renameTo(dst)) {
                // 个别文件系统改名不覆盖：先删目标再改
                if (dst.exists()) dst.delete();
                return tmp.renameTo(dst);
            }
            return true;
        } catch (Exception e) { return false; }
    }
    private String readStoreFile(String name) {
        try {
            File f = new File(getFilesDir(), name);
            if (!f.exists()) return "";
            BufferedReader br = new BufferedReader(new InputStreamReader(
                    new FileInputStream(f), "UTF-8"));
            StringBuilder sb = new StringBuilder(); String line;
            while ((line = br.readLine()) != null) sb.append(line);
            br.close();
            return sb.toString();
        } catch (Exception e) { return ""; }
    }

    /* ---------- 1.57 原生选图/压缩 ----------
       旧链路：WebView 文件选择器把原图 File 交给网页，网页 createImageBitmap
       全尺寸解码（5000万像素约200MB位图）再 canvas 压缩，地球纹理常驻时
       极易爆内存/被系统回收；选图期间 Activity 被回收，回来结果直接丢，
       打卡草稿也没落盘，用户看到的就是“图片上传不了、打卡整体有问题”。
       新链路：原生选图 -> 采样解码（ImageDecoder，含 HEIC）-> 缩到1200长边
       JPEG 压缩 -> dataURL 回网页；结果先写队列文件，网页确认收到才删，
       选图期间进程被杀/页面没加载完，回来也能补送。 */
    public class PhotoBridge {
        @JavascriptInterface public void pick() {
            ui.post(new Runnable() { @Override public void run() {
                cameraUri = null;
                try { startActivityForResult(makePhotoChooser(), REQ_PHOTO); }
                catch (Exception e) {
                    deleteEmptyCameraEntry();
                    toast("打不开相册，请检查相册权限后重试");
                    deliverPhotoError("打不开相册");
                }
            }});
        }
        @JavascriptInterface public void ack(final String id) {
            try {
                File f = new File(photoQueueDir(), id + ".json");
                if (f.exists()) f.delete();
            } catch (Exception ignored) {}
        }
    }

    private Intent makePhotoChooser() {
        Intent gallery = new Intent(Intent.ACTION_GET_CONTENT);
        gallery.addCategory(Intent.CATEGORY_OPENABLE);
        gallery.setType("image/*");
        gallery.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        Intent chooser = Intent.createChooser(gallery, "选照片");
        try {
            ContentValues values = new ContentValues();
            values.put(MediaStore.Images.Media.TITLE, "footprint_" + System.currentTimeMillis());
            values.put(MediaStore.Images.Media.DISPLAY_NAME,
                    "footprint_" + System.currentTimeMillis() + ".jpg");
            values.put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg");
            if (Build.VERSION.SDK_INT >= 29)
                values.put(MediaStore.Images.Media.IS_PENDING, 1);
            cameraUri = getContentResolver().insert(
                    MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values);
            if (cameraUri != null) {
                Intent camera = new Intent(MediaStore.ACTION_IMAGE_CAPTURE);
                camera.putExtra(MediaStore.EXTRA_OUTPUT, cameraUri);
                camera.addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                        | Intent.FLAG_GRANT_READ_URI_PERMISSION);
                /* chooser 转发 initial intent 时 grant flag 不一定传到相机 App，
                   逐个相机包显式授权，否则拍照存不进去、回来是空图 */
                try {
                    List<ResolveInfo> cams = getPackageManager()
                            .queryIntentActivities(camera, PackageManager.MATCH_DEFAULT_ONLY);
                    for (ResolveInfo ri : cams) {
                        if (ri.activityInfo != null)
                            grantUriPermission(ri.activityInfo.packageName, cameraUri,
                                    Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                                    | Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    }
                } catch (Exception ignored) {}
                chooser.putExtra(Intent.EXTRA_INITIAL_INTENTS, new Intent[]{camera});
            }
        } catch (Exception ignored) {
            cameraUri = null;
        }
        return chooser;
    }

    private void deleteEmptyCameraEntry() {
        if (cameraUri == null) return;
        try { getContentResolver().delete(cameraUri, null, null); }
        catch (Exception ignored) {}
        cameraUri = null;
    }

    private void finishCameraEntry() {
        if (cameraUri == null) return;
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                ContentValues v = new ContentValues();
                v.put(MediaStore.Images.Media.IS_PENDING, 0);
                getContentResolver().update(cameraUri, v, null, null);
            }
        } catch (Exception ignored) {}
    }

    private File photoQueueDir() {
        File d = new File(getCacheDir(), "photoqueue");
        if (!d.exists()) d.mkdirs();
        return d;
    }

    private void flushPhotoQueue() {
        try {
            File[] fs = photoQueueDir().listFiles();
            if (fs == null) return;
            java.util.Arrays.sort(fs);
            for (File f : fs) {
                if (!f.getName().endsWith(".json")) continue;
                try {
                    BufferedReader br = new BufferedReader(new InputStreamReader(
                            new FileInputStream(f), "UTF-8"));
                    StringBuilder sb = new StringBuilder(); String line;
                    while ((line = br.readLine()) != null) sb.append(line);
                    br.close();
                    deliverPhotoPayload(sb.toString());
                } catch (Exception ignored) {}
            }
        } catch (Exception ignored) {}
    }

    private void deliverPhotoPayload(final String payload) {
        ui.post(new Runnable() { @Override public void run() {
            if (!pageReady || webView == null) return; // 页面好了 onPageFinished 会补送
            webView.evaluateJavascript(
                    "window.__photoPicked&&window.__photoPicked("
                    + JSONObject.quote(payload) + ")", null);
        }});
    }

    private void deliverPhotoError(final String msg) {
        ui.post(new Runnable() { @Override public void run() {
            if (!pageReady || webView == null) return;
            webView.evaluateJavascript(
                    "window.__photoPickError&&window.__photoPickError("
                    + JSONObject.quote(msg) + ")", null);
        }});
    }

    private void processPhotoUris(final List<Uri> uris) {
        if (uris == null || uris.isEmpty()) return;
        toast("正在处理照片…");
        new Thread(new Runnable() { @Override public void run() {
            JSONArray arr = new JSONArray();
            int failed = 0;
            for (Uri uri : uris) {
                try {
                    String dataUrl = decodeAndCompress(uri);
                    if (dataUrl != null) arr.put(dataUrl); else failed++;
                } catch (Exception e) { failed++; }
                catch (OutOfMemoryError e) { failed++; }
            }
            if (arr.length() == 0) {
                deliverPhotoError("照片读不出来，换一张试试");
                toast("照片读不出来，换一张试试");
                return;
            }
            try {
                String id = "p" + System.currentTimeMillis();
                JSONObject payload = new JSONObject();
                payload.put("id", id);
                payload.put("photos", arr);
                payload.put("failed", failed);
                String text = payload.toString();
                File f = new File(photoQueueDir(), id + ".json");
                OutputStream os = new FileOutputStream(f);
                os.write(text.getBytes("UTF-8")); os.close();
                deliverPhotoPayload(text);
            } catch (Exception e) {
                deliverPhotoError("照片处理失败，再试一次");
            }
        }}).start();
    }

    private String decodeAndCompress(Uri uri) throws Exception {
        Bitmap bmp = null;
        if (Build.VERSION.SDK_INT >= 28) {
            try {
                ImageDecoder.Source src = ImageDecoder.createSource(getContentResolver(), uri);
                bmp = ImageDecoder.decodeBitmap(src,
                        new ImageDecoder.OnHeaderDecodedListener() {
                    @Override public void onHeaderDecoded(ImageDecoder decoder,
                            ImageDecoder.ImageInfo info, ImageDecoder.Source source) {
                        decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
                        int w = info.getSize().getWidth(), h = info.getSize().getHeight();
                        int max = Math.max(w, h);
                        if (max > 1600) {
                            float sc = 1600f / max;
                            decoder.setTargetSize(Math.max(1, Math.round(w * sc)),
                                    Math.max(1, Math.round(h * sc)));
                        }
                    }
                });
            } catch (Exception e) { bmp = null; }
        }
        if (bmp == null) {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            InputStream in1 = getContentResolver().openInputStream(uri);
            BitmapFactory.decodeStream(in1, null, bounds);
            if (in1 != null) in1.close();
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null;
            int sample = 1;
            while (Math.max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= 1600)
                sample *= 2;
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inSampleSize = sample;
            opts.inPreferredConfig = Bitmap.Config.ARGB_8888;
            InputStream in2 = getContentResolver().openInputStream(uri);
            bmp = BitmapFactory.decodeStream(in2, null, opts);
            if (in2 != null) in2.close();
            if (bmp == null) return null;
            bmp = applyExifRotation(uri, bmp);
        }
        /* 缩到 1200 长边，JPEG 逐级压到约 230KB 内（dataURL 约 300KB，与旧版一致） */
        int w = bmp.getWidth(), h = bmp.getHeight();
        int max = Math.max(w, h);
        if (max > 1200) {
            float sc = 1200f / max;
            Bitmap scaled = Bitmap.createScaledBitmap(bmp,
                    Math.max(1, Math.round(w * sc)), Math.max(1, Math.round(h * sc)), true);
            if (scaled != bmp) { bmp.recycle(); bmp = scaled; }
        }
        int[] qualities = {80, 66, 58, 48};
        byte[] jpeg = null;
        for (int q : qualities) {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            bmp.compress(Bitmap.CompressFormat.JPEG, q, bos);
            jpeg = bos.toByteArray();
            if (jpeg.length <= 230 * 1024) break;
        }
        bmp.recycle();
        if (jpeg == null || jpeg.length == 0) return null;
        return "data:image/jpeg;base64," + Base64.encodeToString(jpeg, Base64.NO_WRAP);
    }

    private Bitmap applyExifRotation(Uri uri, Bitmap bmp) {
        try {
            InputStream in = getContentResolver().openInputStream(uri);
            if (in == null) return bmp;
            ExifInterface exif = new ExifInterface(in);
            int ori = exif.getAttributeInt(ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL);
            in.close();
            int deg = 0;
            if (ori == ExifInterface.ORIENTATION_ROTATE_90) deg = 90;
            else if (ori == ExifInterface.ORIENTATION_ROTATE_180) deg = 180;
            else if (ori == ExifInterface.ORIENTATION_ROTATE_270) deg = 270;
            if (deg == 0) return bmp;
            Matrix m = new Matrix(); m.postRotate(deg);
            Bitmap rotated = Bitmap.createBitmap(bmp, 0, 0, bmp.getWidth(), bmp.getHeight(), m, true);
            if (rotated != bmp) bmp.recycle();
            return rotated;
        } catch (Exception e) { return bmp; }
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
        if (requestCode == REQ_PHOTO) {
            List<Uri> uris = new ArrayList<Uri>();
            boolean fromCamera = false;
            if (resultCode == RESULT_OK) {
                if (data != null && data.getClipData() != null && data.getClipData().getItemCount() > 0) {
                    int n = data.getClipData().getItemCount();
                    for (int i = 0; i < n; i++) uris.add(data.getClipData().getItemAt(i).getUri());
                } else if (data != null && data.getData() != null) {
                    uris.add(data.getData());
                } else if (cameraUri != null) {
                    uris.add(cameraUri); fromCamera = true;
                }
            }
            if (fromCamera) { finishCameraEntry(); cameraUri = null; }
            else deleteEmptyCameraEntry();
            if (!uris.isEmpty()) processPhotoUris(uris);
            return;
        }
        if (requestCode == REQ_FILE && fileCallback != null) {
            Uri[] results = null;
            boolean fromCamera = false;
            if (resultCode == RESULT_OK) {
                if (data != null && data.getClipData() != null && data.getClipData().getItemCount() > 0) {
                    int n = data.getClipData().getItemCount();
                    results = new Uri[n];
                    for (int i = 0; i < n; i++) results[i] = data.getClipData().getItemAt(i).getUri();
                } else if (data != null && data.getData() != null) {
                    results = new Uri[]{data.getData()};
                } else if (cameraUri != null) {
                    results = new Uri[]{cameraUri}; fromCamera = true;
                }
            }
            if (fromCamera) { finishCameraEntry(); cameraUri = null; }
            else deleteEmptyCameraEntry();
            fileCallback.onReceiveValue(results);
            fileCallback = null;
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

    private volatile boolean downloadCancelled = false;

    private void showUpdateDialog(final JSONObject j) {
        String msg = "新版本 " + j.optString("versionName", "") + "\n\n" + j.optString("notes", "");
        long patchSize = j.optLong("patchSize", 0);
        long apkSize = j.optLong("apkSize", 0);
        boolean patchMatched = j.optInt("patchBaseVersionCode", -1) == localVersionCode();
        org.json.JSONArray patches = j.optJSONArray("patches");
        if (patches != null) for (int i = 0; i < patches.length(); i++) {
            JSONObject p = patches.optJSONObject(i);
            if (p != null && p.optInt("baseVersionCode", -1) == localVersionCode()) {
                patchSize = p.optLong("size", patchSize);
                patchMatched = true;
                break;
            }
        }
        if (patchSize > 0 && patchMatched) {
            msg += "\n\n增量更新，只需下载约 " + Math.max(1, patchSize / 1024) + "KB";
        } else if (apkSize > 0) {
            msg += "\n\n安装包约 " + (apkSize / 1024 / 1024) + "MB，支持断点续传";
        }
        new AlertDialog.Builder(this)
                .setTitle("足迹地图有新版本")
                .setMessage(msg)
                .setPositiveButton("立即更新", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) {
                        startUpdateDownload(j);
                    }
                })
                .setNegativeButton("以后再说", null)
                .show();
    }

    /* 更新下载（1.58）：优先增量补丁（几十~几百KB），基底校验不过/补丁失败
       自动回退全量；全量支持断点续传（.part 保留，取消/断网后重试接着下）、
       自动重试、多地址依次尝试，下载完校验 SHA256 再安装。 */
    private void startUpdateDownload(final JSONObject j) {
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
        final java.util.List<String> urls = new ArrayList<String>();
        String main = j.optString("apkUrl", "");
        if (!main.isEmpty()) urls.add(main);
        org.json.JSONArray arr = j.optJSONArray("apkUrls");
        if (arr != null) for (int i = 0; i < arr.length(); i++) {
            String u = arr.optString(i, "");
            if (!u.isEmpty() && !urls.contains(u)) urls.add(u);
        }
        downloadCancelled = false;
        final ProgressDialog pd = new ProgressDialog(this);
        pd.setTitle("正在下载新版本");
        pd.setMessage("连接中…");
        pd.setProgressStyle(ProgressDialog.STYLE_HORIZONTAL);
        pd.setMax(100);
        pd.setCancelable(true);
        pd.setCanceledOnTouchOutside(false);
        pd.setButton(DialogInterface.BUTTON_NEGATIVE, "取消（已下载部分保留）",
                new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) { downloadCancelled = true; }
                });
        pd.show();
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    File apk = tryPatchUpdate(j, pd);
                    if (apk == null && !downloadCancelled) apk = downloadFullApk(j, urls, pd);
                    final File ready = apk;
                    ui.post(new Runnable() { @Override public void run() { pd.dismiss(); } });
                    if (ready != null) installApk(ready);
                    else if (!downloadCancelled) showDownloadFailed(j);
                } catch (final Exception e) {
                    ui.post(new Runnable() { @Override public void run() { pd.dismiss(); } });
                    if (!downloadCancelled) showDownloadFailed(j);
                }
            }
        }).start();
    }

    private void showDownloadFailed(final JSONObject j) {
        ui.post(new Runnable() {
            @Override public void run() {
                new AlertDialog.Builder(MainActivity.this)
                        .setTitle("下载失败")
                        .setMessage("新版本没下载下来，已下载的部分保留着，检查网络后重试会接着下。不影响现在这版正常使用。")
                        .setPositiveButton("重试", new DialogInterface.OnClickListener() {
                            @Override public void onClick(DialogInterface d, int w) { startUpdateDownload(j); }
                        })
                        .setNegativeButton("取消", null).show();
            }
        });
    }

    private void reportProgress(final ProgressDialog pd, final long done, final long total,
                                final long startMs, final long startDone) {
        ui.post(new Runnable() {
            @Override public void run() {
                if (total > 0) pd.setProgress((int) (done * 100 / total));
                long elapsed = Math.max(1, System.currentTimeMillis() - startMs);
                long speed = (done - startDone) * 1000 / elapsed; // B/s
                String speedTxt = speed >= 1024 * 1024
                        ? String.format("%.1fMB/s", speed / 1048576.0)
                        : Math.max(1, speed / 1024) + "KB/s";
                pd.setMessage(currentSourceLabel + String.format("%.1f / %.1f MB · %s",
                        done / 1048576.0, total / 1048576.0, speedTxt));
            }
        });
    }

    /* 增量补丁：基底=已安装 APK，先校验其 SHA256 与补丁声明一致才用。
       1.59 起 version.json 可带 patches 数组（多基底版本各一份补丁），
       旧的单补丁字段 patchUrl/patchBaseVersionCode 仍兼容。 */
    private File tryPatchUpdate(JSONObject j, ProgressDialog pd) {
        try {
            int local = localVersionCode();
            java.util.List<JSONObject> candidates = new ArrayList<JSONObject>();
            org.json.JSONArray patches = j.optJSONArray("patches");
            if (patches != null) for (int i = 0; i < patches.length(); i++) {
                JSONObject p = patches.optJSONObject(i);
                if (p != null && p.optInt("baseVersionCode", -1) == local) candidates.add(p);
            }
            if (candidates.isEmpty() && j.optInt("patchBaseVersionCode", -1) == local) {
                JSONObject p = new JSONObject();
                p.put("url", j.optString("patchUrl", ""));
                p.put("baseSha256", j.optString("patchBaseSha256", ""));
                p.put("size", j.optLong("patchSize", 0));
                candidates.add(p);
            }
            if (candidates.isEmpty()) return null;
            File base = new File(getPackageCodePath());
            String expect = j.optString("apkSha256", "");
            for (JSONObject p : candidates) {
                try {
                    String baseSha = p.optString("baseSha256", "");
                    if (!baseSha.isEmpty() && !baseSha.equals(PatchUtil.sha256Hex(base))) continue;
                    java.util.List<String> purls = new ArrayList<String>();
                    String u = p.optString("url", "");
                    if (!u.isEmpty()) purls.add(u);
                    org.json.JSONArray ua = p.optJSONArray("urls");
                    if (ua != null) for (int i = 0; i < ua.length(); i++) {
                        String x = ua.optString(i, "");
                        if (!x.isEmpty() && !purls.contains(x)) purls.add(x);
                    }
                    File patch = new File(getCacheDir(), "footprint-patch.fpd");
                    Exception last = null;
                    for (String pu : purls) {
                        try { downloadToFile(pu, patch, p.optLong("size", 0), pd, false, false); last = null; break; }
                        catch (Exception e) { last = e; if (downloadCancelled) return null; }
                    }
                    if (last != null) continue;
                    File out = new File(getCacheDir(), "footprint-update.apk");
                    String sha = PatchUtil.applyPatch(base, patch, out);
                    if (!expect.isEmpty() && !expect.equals(sha)) continue;
                    return out;
                } catch (Exception ignored) { /* 试下一个补丁候选 */ }
            }
            return null;
        } catch (Exception e) {
            return null; // 补丁任何环节失败都回退全量
        }
    }

    private File downloadFullApk(JSONObject j, java.util.List<String> urls, ProgressDialog pd) {
        long apkSize = j.optLong("apkSize", 0);
        String expectSha = j.optString("apkSha256", "");
        int vc = j.optInt("versionCode", 0);
        File part = new File(getCacheDir(), "footprint-update-" + vc + ".part");
        for (int ui2 = 0; ui2 < urls.size(); ui2++) {
            String url = urls.get(ui2);
            boolean moreSources = ui2 + 1 < urls.size();
            int maxAttempts = moreSources ? 2 : 4; // 有备用源时尽快切
            for (int attempt = 0; attempt < maxAttempts && !downloadCancelled; attempt++) {
                try {
                    currentSourceLabel = "源" + (ui2 + 1) + "/" + urls.size() + " · ";
                    downloadToFile(url, part, apkSize, pd, true, moreSources);
                    if (downloadCancelled) return null;
                    if (apkSize > 0 && part.length() != apkSize) continue;
                    if (!expectSha.isEmpty() && !expectSha.equals(PatchUtil.sha256Hex(part))) {
                        part.delete(); // 内容不对，换地址重下
                        break;
                    }
                    File out = new File(getCacheDir(), "footprint-update.apk");
                    if (out.exists()) out.delete();
                    if (!part.renameTo(out)) {
                        // 跨文件系统等极端情况：复制
                        InputStream in = new FileInputStream(part);
                        OutputStream os = new FileOutputStream(out);
                        byte[] buf = new byte[65536]; int len;
                        while ((len = in.read(buf)) > 0) os.write(buf, 0, len);
                        os.close(); in.close(); part.delete();
                    }
                    return out;
                } catch (SlowSourceException e) {
                    break; // 这个源太慢且还有备用源，直接换源（.part 保留续传）
                } catch (Exception e) {
                    if (downloadCancelled) return null;
                    try { Thread.sleep(2000L * (attempt + 1)); } catch (Exception ignored) {}
                }
            }
        }
        return null;
    }

    private volatile String currentSourceLabel = "";
    private static class SlowSourceException extends Exception {}

    /* 下载到文件；resume=true 时带 Range 续传已有 .part。
       服务器不支持 Range（回 200）则从头写。
       allowSlowAbort=true（后面还有备用源）时，开下 12 秒后平均速度
       低于 60KB/s 就抛 SlowSourceException 换源，避免慢源把下载拖死
       （2027-01-02 实测：GitHub 直连/ECS 国内均约 20KB/s，33MB 要近半小时）。 */
    private void downloadToFile(String url, File out, long expectTotal,
                                ProgressDialog pd, boolean resume,
                                boolean allowSlowAbort) throws Exception {
        long done = (resume && out.exists()) ? out.length() : 0;
        if (expectTotal > 0 && done == expectTotal) return; // 已下完
        if (expectTotal > 0 && done > expectTotal) { out.delete(); done = 0; }
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(10000);
        c.setReadTimeout(20000);
        c.setRequestProperty("Accept-Encoding", "identity");
        if (done > 0) c.setRequestProperty("Range", "bytes=" + done + "-");
        int code = c.getResponseCode();
        long total = expectTotal;
        boolean append = false;
        if (code == 206) {
            append = done > 0;
            String cr = c.getHeaderField("Content-Range"); // bytes a-b/total
            if (cr != null && cr.contains("/")) {
                try { total = Long.parseLong(cr.substring(cr.indexOf('/') + 1).trim()); }
                catch (Exception ignored) {}
            }
        } else if (code == 200) {
            done = 0;
            long cl = c.getContentLengthLong();
            if (cl > 0) total = cl;
        } else if (code == 416 && expectTotal > 0 && done == expectTotal) {
            return;
        } else {
            throw new Exception("HTTP " + code);
        }
        InputStream in = c.getInputStream();
        OutputStream os = new FileOutputStream(out, append);
        byte[] buf = new byte[65536];
        int len;
        long startMs = System.currentTimeMillis();
        long startDone = done;
        long lastReport = 0;
        try {
            while ((len = in.read(buf)) > 0) {
                if (downloadCancelled) throw new Exception("cancelled");
                os.write(buf, 0, len);
                done += len;
                long now = System.currentTimeMillis();
                if (allowSlowAbort && now - startMs > 12000
                        && (done - startDone) * 1000 / (now - startMs) < 60 * 1024
                        && (total <= 0 || done < total)) {
                    throw new SlowSourceException();
                }
                if (now - lastReport > 400) {
                    lastReport = now;
                    reportProgress(pd, done, total, startMs, startDone);
                }
            }
            os.flush();
        } finally {
            os.close();
            in.close();
            c.disconnect();
        }
        reportProgress(pd, done, total, startMs, startDone);
        if (total > 0 && done < total) throw new Exception("incomplete " + done + "/" + total);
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
