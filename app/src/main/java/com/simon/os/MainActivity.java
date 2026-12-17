package com.simon.os;

import android.Manifest;
import android.app.Activity;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.app.Notification;
import android.os.Build;
import android.os.Bundle;
import android.provider.ContactsContract;
import android.util.Base64;
import android.util.SparseArray;
import android.view.View;
import android.view.WindowManager;
import android.webkit.GeolocationPermissions;
import android.webkit.JavascriptInterface;
import android.webkit.PermissionRequest;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;

/** Hosts Simon OS in a WebView and asks Android itself for each permission. */
public class MainActivity extends Activity {
    private static final String HOST = "appassets.simon.local";
    private static final String CHANNEL = "simon";
    private WebView web;
    private ValueCallback<Uri[]> chooser;
    private final SparseArray<Result> pending = new SparseArray<Result>();
    private int nextCode = 100;

    private interface Result { void done(boolean granted); }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        if (Build.VERSION.SDK_INT >= 28) {
            WindowManager.LayoutParams lp = getWindow().getAttributes();
            lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            getWindow().setAttributes(lp);
        }
        web = new WebView(this);
        web.setBackgroundColor(Color.BLACK);
        setContentView(web);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setGeolocationEnabled(true);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        web.addJavascriptInterface(new Bridge(), "SimonAndroid");
        web.setWebViewClient(new WebViewClient() {
            @Override
            public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest r) {
                Uri u = r.getUrl();
                if (!HOST.equals(u.getHost())) return null;
                String path = u.getPath();
                if (path == null || path.equals("/")) path = "/index.html";
                try {
                    InputStream in = getAssets().open(path.substring(1));
                    return new WebResourceResponse(mime(path), "utf-8", in);
                } catch (IOException e) {
                    return new WebResourceResponse("text/plain", "utf-8", 404, "Not found",
                            new HashMap<String, String>(), new ByteArrayInputStream(new byte[0]));
                }
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                Uri u = r.getUrl();
                if (HOST.equals(u.getHost())) return false;
                try { startActivity(new Intent(Intent.ACTION_VIEW, u)); } catch (Exception ignored) { }
                return true;
            }
        });
        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onPermissionRequest(final PermissionRequest req) {
                runOnUiThread(new Runnable() {
                    public void run() {
                        if (!HOST.equals(req.getOrigin().getHost())) { req.deny(); return; }
                        boolean video = false;
                        for (String r : req.getResources()) {
                            if (PermissionRequest.RESOURCE_VIDEO_CAPTURE.equals(r)) video = true;
                        }
                        if (!video) { req.deny(); return; }
                        ask(permsFor("camera"), false, new Result() {
                            public void done(boolean ok) {
                                if (ok) req.grant(new String[]{PermissionRequest.RESOURCE_VIDEO_CAPTURE});
                                else req.deny();
                            }
                        });
                    }
                });
            }

            @Override
            public void onGeolocationPermissionsShowPrompt(final String origin, final GeolocationPermissions.Callback cb) {
                ask(permsFor("location"), true, new Result() {
                    public void done(boolean ok) { cb.invoke(origin, ok, false); }
                });
            }

            @Override
            public boolean onShowFileChooser(WebView w, ValueCallback<Uri[]> cb, FileChooserParams p) {
                if (chooser != null) chooser.onReceiveValue(null);
                chooser = cb;
                try {
                    startActivityForResult(p.createIntent(), 7);
                } catch (Exception e) {
                    chooser = null;
                    return false;
                }
                return true;
            }
        });
        web.loadUrl("https://" + HOST + "/index.html");
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        if (req == 7 && chooser != null) {
            chooser.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(res, data));
            chooser = null;
        }
    }

    @Override
    public void onWindowFocusChanged(boolean focus) {
        super.onWindowFocusChanged(focus);
        if (focus) {
            getWindow().getDecorView().setSystemUiVisibility(
                    View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                            | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                            | View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
        }
    }

    @Override
    public void onBackPressed() {
        web.evaluateJavascript("window.__simonBack?window.__simonBack():'exit'", new ValueCallback<String>() {
            public void onReceiveValue(String v) {
                if (v != null && v.contains("handled")) return;
                moveTaskToBack(true);
            }
        });
    }

    // ---- permissions: always the system's own dialog ----
    private String[] permsFor(String kind) {
        if ("camera".equals(kind)) return new String[]{Manifest.permission.CAMERA};
        if ("location".equals(kind)) return new String[]{Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION};
        if ("contacts".equals(kind)) return new String[]{Manifest.permission.READ_CONTACTS};
        if ("notifications".equals(kind)) {
            return Build.VERSION.SDK_INT >= 33 ? new String[]{Manifest.permission.POST_NOTIFICATIONS} : new String[0];
        }
        if ("photos".equals(kind)) {
            return Build.VERSION.SDK_INT >= 33 ? new String[]{Manifest.permission.READ_MEDIA_IMAGES}
                    : new String[]{Manifest.permission.READ_EXTERNAL_STORAGE};
        }
        return new String[0];
    }

    private boolean has(String p) { return checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED; }

    private void ask(String[] perms, final boolean anyIsEnough, Result r) {
        List<String> need = new ArrayList<String>();
        boolean any = false;
        for (String p : perms) { if (has(p)) any = true; else need.add(p); }
        if (need.isEmpty() || (anyIsEnough && any)) { r.done(true); return; }
        int code = nextCode++;
        pending.put(code, new AnyResult(r, anyIsEnough));
        requestPermissions(need.toArray(new String[0]), code);
    }

    private static class AnyResult implements Result {
        final Result inner; final boolean any;
        AnyResult(Result r, boolean a) { inner = r; any = a; }
        public void done(boolean g) { inner.done(g); }
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] perms, int[] res) {
        Result r = pending.get(code);
        pending.remove(code);
        if (r == null) return;
        boolean any = false, all = res.length > 0;
        for (int g : res) { if (g == PackageManager.PERMISSION_GRANTED) any = true; else all = false; }
        boolean wantAny = (r instanceof AnyResult) && ((AnyResult) r).any;
        r.done(wantAny ? any : all);
    }

    private void js(final String code) {
        web.post(new Runnable() { public void run() { web.evaluateJavascript(code, null); } });
    }

    private static String mime(String p) {
        if (p.endsWith(".html")) return "text/html";
        if (p.endsWith(".js")) return "application/javascript";
        if (p.endsWith(".css")) return "text/css";
        if (p.endsWith(".json")) return "application/json";
        if (p.endsWith(".png")) return "image/png";
        if (p.endsWith(".svg")) return "image/svg+xml";
        if (p.endsWith(".woff2")) return "font/woff2";
        return "application/octet-stream";
    }

    /** Methods the page can call. Only the bundled page is ever loaded, so only it can reach this. */
    private class Bridge {
        @JavascriptInterface
        public void requestPermission(final String kind, final String id) {
            runOnUiThread(new Runnable() {
                public void run() {
                    ask(permsFor(kind), "location".equals(kind), new Result() {
                        public void done(boolean ok) {
                            js("window.__simonPerm(" + JSONObject.quote(id) + "," + JSONObject.quote(ok ? "granted" : "denied") + ")");
                        }
                    });
                }
            });
        }

        @JavascriptInterface
        public String listApps() {
            try {
                PackageManager pm = getPackageManager();
                Intent i = new Intent(Intent.ACTION_MAIN);
                i.addCategory(Intent.CATEGORY_LAUNCHER);
                List<ResolveInfo> l = pm.queryIntentActivities(i, 0);
                final HashMap<String, String> names = new HashMap<String, String>();
                List<String> pkgs = new ArrayList<String>();
                for (ResolveInfo r : l) {
                    String pkg = r.activityInfo.packageName;
                    if (pkg.equals(getPackageName()) || names.containsKey(pkg)) continue;
                    names.put(pkg, String.valueOf(r.loadLabel(pm)));
                    pkgs.add(pkg);
                }
                Collections.sort(pkgs, new Comparator<String>() {
                    public int compare(String a, String b) { return names.get(a).compareToIgnoreCase(names.get(b)); }
                });
                JSONArray out = new JSONArray();
                for (String p : pkgs) out.put(new JSONObject().put("label", names.get(p)).put("pkg", p));
                return out.toString();
            } catch (Exception e) { return "[]"; }
        }

        @JavascriptInterface
        public String appIcon(String pkg) {
            try {
                Drawable d = getPackageManager().getApplicationIcon(pkg);
                Bitmap bm = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888);
                Canvas c = new Canvas(bm);
                d.setBounds(0, 0, 96, 96);
                d.draw(c);
                ByteArrayOutputStream o = new ByteArrayOutputStream();
                bm.compress(Bitmap.CompressFormat.PNG, 100, o);
                return "data:image/png;base64," + Base64.encodeToString(o.toByteArray(), Base64.NO_WRAP);
            } catch (Exception e) { return ""; }
        }

        @JavascriptInterface
        public void launchApp(final String pkg) {
            runOnUiThread(new Runnable() {
                public void run() {
                    Intent li = getPackageManager().getLaunchIntentForPackage(pkg);
                    if (li != null) startActivity(li);
                }
            });
        }

        @JavascriptInterface
        public String getContacts() {
            JSONArray out = new JSONArray();
            if (!has(Manifest.permission.READ_CONTACTS)) return out.toString();
            Cursor c = null;
            try {
                c = getContentResolver().query(ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                        new String[]{ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER},
                        null, null, ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME + " COLLATE NOCASE ASC");
                while (c != null && c.moveToNext() && out.length() < 100) {
                    out.put(new JSONObject().put("name", c.getString(0)).put("tel", c.getString(1)));
                }
            } catch (Exception ignored) {
            } finally { if (c != null) c.close(); }
            return out.toString();
        }

        @JavascriptInterface
        public void notify(String title, String body) {
            if (Build.VERSION.SDK_INT >= 33 && !has(Manifest.permission.POST_NOTIFICATIONS)) return;
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            Notification.Builder nb;
            if (Build.VERSION.SDK_INT >= 26) {
                nm.createNotificationChannel(new NotificationChannel(CHANNEL, "Simon OS", NotificationManager.IMPORTANCE_DEFAULT));
                nb = new Notification.Builder(MainActivity.this, CHANNEL);
            } else {
                nb = new Notification.Builder(MainActivity.this);
            }
            nb.setSmallIcon(android.R.drawable.ic_dialog_info).setContentTitle(title).setContentText(body).setAutoCancel(true);
            nm.notify((int) (System.currentTimeMillis() & 0xfffffff), nb.build());
        }
    }
}
