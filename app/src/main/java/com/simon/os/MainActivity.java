package com.simon.os;

import android.Manifest;
import android.app.Activity;
import android.app.ActivityManager;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.ResolveInfo;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.Uri;
import android.app.Notification;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Environment;
import android.os.StatFs;
import android.os.SystemClock;
import android.os.Bundle;
import android.provider.ContactsContract;
import android.provider.MediaStore;
import android.provider.Telephony;
import android.provider.Settings;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.speech.tts.TextToSpeech;
import android.speech.tts.Voice;
import android.telephony.TelephonyManager;
import android.util.DisplayMetrics;
import android.util.Base64;
import android.util.SparseArray;
import android.view.DisplayCutout;
import android.view.View;
import android.view.WindowInsets;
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
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Locale;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;

/** Hosts Simon OS in a WebView and asks Android itself for each permission. */
public class MainActivity extends Activity {
    private static final String HOST = "appassets.simon.local";
    private static final String CHANNEL = "simon";
    static MainActivity inst;
    private WebView web;
    private ValueCallback<Uri[]> chooser;
    private final SparseArray<Result> pending = new SparseArray<Result>();
    private int nextCode = 100;
    private SpeechRecognizer recognizer;
    private TextToSpeech tts;
    private boolean ttsReady = false;
    private String voiceStyle = "deep";
    private final BroadcastReceiver battery = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) { pushBattery(i); }
    };

    private interface Result { void done(boolean granted); }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        inst = this;
        if (Build.VERSION.SDK_INT >= 28) {
            WindowManager.LayoutParams lp = getWindow().getAttributes();
            lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            getWindow().setAttributes(lp);
        }
        tts = new TextToSpeech(this, new TextToSpeech.OnInitListener() {
            @Override public void onInit(int status) {
                if (status == TextToSpeech.SUCCESS) { tts.setLanguage(Locale.getDefault()); ttsReady = true; applyVoice(); }
            }
        });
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
            js("window.__simonCutout&&window.__simonCutout()");
            getWindow().getDecorView().setSystemUiVisibility(
                    View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                            | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                            | View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
        }
    }

    /** Camera cut-out (punch hole or notch) in screen pixels, so the island can sit on it. */
    private String cutoutJson() {
        try {
            if (Build.VERSION.SDK_INT < 28) return "{}";
            WindowInsets wi = getWindow().getDecorView().getRootWindowInsets();
            if (wi == null) return "{}";
            DisplayCutout dc = wi.getDisplayCutout();
            if (dc == null) return "{}";
            Rect best = null;
            for (Rect r : dc.getBoundingRects()) { if (best == null || r.top < best.top) best = r; }
            if (best == null) return "{}";
            return new JSONObject().put("l", best.left).put("t", best.top).put("w", best.width()).put("h", best.height())
                    .put("dpr", getResources().getDisplayMetrics().density).toString();
        } catch (Exception e) { return "{}"; }
    }

    @Override
    public void onConfigurationChanged(android.content.res.Configuration c) {
        super.onConfigurationChanged(c);
        js("window.__simonCutout&&setTimeout(window.__simonCutout,300)");
    }

    @Override
    protected void onResume() {
        super.onResume();
        pushBattery(registerReceiver(battery, new IntentFilter(Intent.ACTION_BATTERY_CHANGED)));
        js("window.__simonResume&&window.__simonResume()");
    }

    /** Called by the notification listener when the phone's notifications change. */
    static void notifsChanged() {
        MainActivity a = inst;
        if (a == null || a.web == null) return;
        a.js("window.__simonNotifs&&window.__simonNotifs(" + SimonNotifService.snapshot() + ")");
    }

    @Override
    protected void onPause() {
        super.onPause();
        try { unregisterReceiver(battery); } catch (Exception ignored) { }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        if (intent != null && intent.hasCategory(Intent.CATEGORY_HOME)) js("window.__simonHome&&window.__simonHome()");
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (inst == this) inst = null;
        if (recognizer != null) { recognizer.destroy(); recognizer = null; }
        if (tts != null) { tts.stop(); tts.shutdown(); }
    }

    /** Deeper, calmer voice: prefers a male-sounding on-device voice and lowers the pitch. */
    private void applyVoice() {
        if (!ttsReady) return;
        float pitch = 0.72f, rate = 0.95f;
        if ("normal".equals(voiceStyle)) { pitch = 0.9f; rate = 1.0f; }
        else if ("bright".equals(voiceStyle)) { pitch = 1.1f; rate = 1.05f; }
        tts.setPitch(pitch);
        tts.setSpeechRate(rate);
        try {
            Voice best = null;
            String lang = Locale.getDefault().getLanguage();
            for (Voice v : tts.getVoices()) {
                if (!v.getLocale().getLanguage().equals(lang)) continue;
                String n = v.getName().toLowerCase(Locale.ROOT);
                boolean male = n.contains("male") && !n.contains("female") || n.contains("-iom-") || n.contains("-iol-") || n.contains("-tpd-");
                boolean wantMale = "deep".equals(voiceStyle);
                if (wantMale && male && !v.isNetworkConnectionRequired()) { best = v; break; }
                if (wantMale && male && best == null) best = v;
            }
            if (best != null) tts.setVoice(best);
        } catch (Exception ignored) { }
    }

    private void pushBattery(Intent i) {
        if (i == null || web == null) return;
        int level = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1), scale = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
        int status = i.getIntExtra(BatteryManager.EXTRA_STATUS, -1);
        boolean charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL;
        if (level >= 0) js("window.__simonBatt&&window.__simonBatt(" + (level * 100.0 / scale) + "," + charging + ")");
    }

    private void startListening(boolean preferOffline) {
        if (!SpeechRecognizer.isRecognitionAvailable(this)) { js("window.__simonListenEnd('unavailable')"); return; }
        if (recognizer != null) recognizer.destroy();
        recognizer = SpeechRecognizer.createSpeechRecognizer(this);
        recognizer.setRecognitionListener(new RecognitionListener() {
            public void onReadyForSpeech(Bundle p) { }
            public void onBeginningOfSpeech() { }
            public void onRmsChanged(float v) { }
            public void onBufferReceived(byte[] b) { }
            public void onEndOfSpeech() { }
            public void onEvent(int t, Bundle p) { }
            public void onError(int e) { js("window.__simonListenEnd(" + e + ")"); }
            public void onPartialResults(Bundle b) { deliver(b, false); }
            public void onResults(Bundle b) { deliver(b, true); }
            private void deliver(Bundle b, boolean fin) {
                ArrayList<String> r = b == null ? null : b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                if (r != null && !r.isEmpty()) js("window.__simonHeard(" + JSONObject.quote(r.get(0)) + "," + fin + ")");
                else if (fin) js("window.__simonListenEnd(7)");
            }
        });
        Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        i.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true);
        i.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1);
        i.putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, preferOffline);
        i.putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, getPackageName());
        recognizer.startListening(i);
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
        if ("mic".equals(kind)) return new String[]{Manifest.permission.RECORD_AUDIO};
        if ("phone".equals(kind)) return new String[]{Manifest.permission.CALL_PHONE};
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
        public String appIconPx(String pkg, int px) {
            try {
                if (px < 48) px = 48;
                if (px > 192) px = 192;
                PackageManager pm = getPackageManager();
                Intent li = pm.getLaunchIntentForPackage(pkg);
                Drawable d = li != null ? pm.getActivityIcon(li) : pm.getApplicationIcon(pkg);
                Bitmap bm = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888);
                Canvas c = new Canvas(bm);
                d.setBounds(0, 0, px, px);
                d.draw(c);
                ByteArrayOutputStream o = new ByteArrayOutputStream();
                bm.compress(Bitmap.CompressFormat.PNG, 100, o);
                bm.recycle();
                return "data:image/png;base64," + Base64.encodeToString(o.toByteArray(), Base64.NO_WRAP);
            } catch (Exception e) { return ""; }
        }

        /** The phone's own default app for messages, browser or camera, if it has one. */
        @JavascriptInterface
        public String defaultApp(String kind) {
            try {
                PackageManager pm = getPackageManager();
                String pkg = null;
                if ("sms".equals(kind)) {
                    pkg = Telephony.Sms.getDefaultSmsPackage(MainActivity.this);
                } else {
                    Intent i;
                    if ("browser".equals(kind)) i = new Intent(Intent.ACTION_VIEW, Uri.parse("https://www.example.com"));
                    else if ("camera".equals(kind)) i = new Intent(MediaStore.ACTION_IMAGE_CAPTURE);
                    else return "{}";
                    ResolveInfo ri = pm.resolveActivity(i, PackageManager.MATCH_DEFAULT_ONLY);
                    if (ri != null && ri.activityInfo != null) pkg = ri.activityInfo.packageName;
                }
                if (pkg == null || pkg.equals("android") || pkg.equals(getPackageName())) return "{}";
                if (pm.getLaunchIntentForPackage(pkg) == null) return "{}";
                String label = String.valueOf(pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)));
                return new JSONObject().put("pkg", pkg).put("label", label).toString();
            } catch (Exception e) { return "{}"; }
        }

        /** Details about this phone, read from Android itself. */
        @JavascriptInterface
        public String getDeviceInfo() {
            try {
                JSONObject o = new JSONObject();
                String name = null;
                try { name = Settings.Global.getString(getContentResolver(), "device_name"); } catch (Exception ignored) { }
                if (name == null || name.length() == 0) name = Build.MODEL;
                o.put("name", name).put("maker", Build.MANUFACTURER).put("model", Build.MODEL)
                        .put("android", Build.VERSION.RELEASE).put("sdk", Build.VERSION.SDK_INT)
                        .put("patch", Build.VERSION.SECURITY_PATCH == null ? "" : Build.VERSION.SECURITY_PATCH)
                        .put("abi", Build.SUPPORTED_ABIS.length > 0 ? Build.SUPPORTED_ABIS[0] : "")
                        .put("cores", Runtime.getRuntime().availableProcessors())
                        .put("uptime", SystemClock.elapsedRealtime());
                try {
                    StatFs sf = new StatFs(Environment.getDataDirectory().getPath());
                    o.put("storeTotal", sf.getTotalBytes()).put("storeFree", sf.getAvailableBytes());
                } catch (Exception ignored) { }
                try {
                    ActivityManager am = (ActivityManager) getSystemService(ACTIVITY_SERVICE);
                    ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
                    am.getMemoryInfo(mi);
                    o.put("ramTotal", mi.totalMem).put("ramFree", mi.availMem);
                } catch (Exception ignored) { }
                DisplayMetrics dm = getResources().getDisplayMetrics();
                o.put("w", dm.widthPixels).put("h", dm.heightPixels).put("dpi", dm.densityDpi);
                String net = "Offline";
                try {
                    ConnectivityManager cm = (ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
                    Network n = cm == null ? null : cm.getActiveNetwork();
                    NetworkCapabilities nc = n == null ? null : cm.getNetworkCapabilities(n);
                    if (nc != null) {
                        net = nc.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ? "Wi-Fi"
                                : nc.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) ? "Mobile data"
                                : nc.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) ? "Ethernet" : "Connected";
                    }
                } catch (Exception ignored) { }
                o.put("net", net);
                try {
                    TelephonyManager tm = (TelephonyManager) getSystemService(TELEPHONY_SERVICE);
                    if (tm != null) o.put("carrier", tm.getNetworkOperatorName());
                } catch (Exception ignored) { }
                Intent bi = registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
                if (bi != null) o.put("temp", bi.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) / 10.0);
                return o.toString();
            } catch (Exception e) { return "{}"; }
        }

        @JavascriptInterface
        public void openSms(final String number) {
            final String n = number == null ? "" : number.replaceAll("[^0-9+]", "");
            runOnUiThread(new Runnable() {
                public void run() {
                    try { startActivity(new Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:" + n))); } catch (Exception ignored) { }
                }
            });
        }

        @JavascriptInterface
        public void uninstallApp(final String pkg) {
            runOnUiThread(new Runnable() {
                public void run() {
                    try { startActivity(new Intent(Intent.ACTION_DELETE, Uri.parse("package:" + pkg))); } catch (Exception ignored) { }
                }
            });
        }

        // ---- the phone's own notifications (needs the person to allow it in Android's settings) ----
        @JavascriptInterface
        public boolean hasNotifAccess() {
            String e = Settings.Secure.getString(getContentResolver(), "enabled_notification_listeners");
            return e != null && e.contains(getPackageName());
        }

        @JavascriptInterface
        public void openNotifAccess() {
            runOnUiThread(new Runnable() {
                public void run() {
                    try { startActivity(new Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS")); } catch (Exception ignored) { }
                }
            });
        }

        @JavascriptInterface
        public String getNotifications() { return SimonNotifService.snapshot(); }

        @JavascriptInterface
        public void dismissNotif(final String key) { SimonNotifService.dismiss(key); }

        @JavascriptInterface
        public void openNotif(final String key, final String pkg) {
            runOnUiThread(new Runnable() {
                public void run() {
                    if (SimonNotifService.open(key)) return;
                    Intent li = getPackageManager().getLaunchIntentForPackage(pkg);
                    if (li != null) startActivity(li);
                }
            });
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
            HashSet<String> seen = new HashSet<String>();
            try {
                c = getContentResolver().query(ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                        new String[]{ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER},
                        null, null, ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME + " COLLATE NOCASE ASC");
                while (c != null && c.moveToNext() && out.length() < 3000) {
                    String nm = c.getString(0), tel = c.getString(1);
                    if (tel == null) continue;
                    String k = (nm == null ? "" : nm) + "|" + tel.replaceAll("[^0-9+]", "");
                    if (!seen.add(k)) continue;
                    out.put(new JSONObject().put("name", nm).put("tel", tel));
                }
            } catch (Exception ignored) {
            } finally { if (c != null) c.close(); }
            return out.toString();
        }

        @JavascriptInterface
        public void listen(final boolean preferOffline) {
            runOnUiThread(new Runnable() {
                public void run() {
                    ask(permsFor("mic"), false, new Result() {
                        public void done(boolean ok) {
                            if (ok) startListening(preferOffline); else js("window.__simonListenEnd('denied')");
                        }
                    });
                }
            });
        }

        @JavascriptInterface
        public void stopListening() {
            runOnUiThread(new Runnable() { public void run() { if (recognizer != null) recognizer.stopListening(); } });
        }

        @JavascriptInterface
        public void speak(final String text) {
            runOnUiThread(new Runnable() {
                public void run() {
                    if (ttsReady && text != null) tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "simon");
                }
            });
        }

        @JavascriptInterface
        public String getCutout() { return cutoutJson(); }

        @JavascriptInterface
        public void setVoiceStyle(final String style) {
            runOnUiThread(new Runnable() { public void run() { voiceStyle = style == null ? "deep" : style; applyVoice(); } });
        }

        @JavascriptInterface
        public boolean isDefaultHome() {
            Intent h = new Intent(Intent.ACTION_MAIN);
            h.addCategory(Intent.CATEGORY_HOME);
            ResolveInfo ri = getPackageManager().resolveActivity(h, PackageManager.MATCH_DEFAULT_ONLY);
            return ri != null && ri.activityInfo != null && getPackageName().equals(ri.activityInfo.packageName);
        }

        @JavascriptInterface
        public String appInfo(String pkg) {
            try {
                PackageManager pm = getPackageManager();
                PackageInfo pi = pm.getPackageInfo(pkg, PackageManager.GET_PERMISSIONS);
                ApplicationInfo ai = pm.getApplicationInfo(pkg, 0);
                return new JSONObject().put("label", String.valueOf(pm.getApplicationLabel(ai)))
                        .put("perms", pi.requestedPermissions == null ? 0 : pi.requestedPermissions.length)
                        .put("target", ai.targetSdkVersion)
                        .put("system", (ai.flags & ApplicationInfo.FLAG_SYSTEM) != 0)
                        .put("version", pi.versionName == null ? "" : pi.versionName)
                        .put("installed", pi.firstInstallTime).put("updated", pi.lastUpdateTime)
                        .put("size", new File(ai.sourceDir).length()).toString();
            } catch (Exception e) { return "{}"; }
        }

        @JavascriptInterface
        public void openAppSettings(final String pkg) {
            runOnUiThread(new Runnable() {
                public void run() {
                    try { startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + pkg))); } catch (Exception ignored) { }
                }
            });
        }

        @JavascriptInterface
        public void stopSpeaking() {
            runOnUiThread(new Runnable() { public void run() { if (ttsReady) tts.stop(); } });
        }

        @JavascriptInterface
        public String getBattery() {
            Intent i = registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            try {
                int level = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1), scale = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
                int st = i.getIntExtra(BatteryManager.EXTRA_STATUS, -1);
                boolean ch = st == BatteryManager.BATTERY_STATUS_CHARGING || st == BatteryManager.BATTERY_STATUS_FULL;
                return new JSONObject().put("level", level * 100.0 / scale).put("charging", ch).toString();
            } catch (Exception e) { return "{}"; }
        }

        @JavascriptInterface
        public void call(final String number) {
            final String n = number == null ? "" : number.replaceAll("[^0-9+*#]", "");
            if (n.length() == 0) return;
            runOnUiThread(new Runnable() {
                public void run() {
                    ask(permsFor("phone"), false, new Result() {
                        public void done(boolean ok) {
                            Uri u = Uri.parse("tel:" + Uri.encode(n));
                            try { startActivity(new Intent(ok ? Intent.ACTION_CALL : Intent.ACTION_DIAL, u)); } catch (Exception ignored) { }
                        }
                    });
                }
            });
        }

        @JavascriptInterface
        public void openUrl(String url) {
            if (url == null || !(url.startsWith("https://") || url.startsWith("http://"))) return;
            try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url))); } catch (Exception ignored) { }
        }

        @JavascriptInterface
        public void openHomeSettings() {
            try { startActivity(new Intent(Settings.ACTION_HOME_SETTINGS)); }
            catch (Exception e) { try { startActivity(new Intent(Settings.ACTION_SETTINGS)); } catch (Exception ignored) { } }
        }

        /** Web lookups for the assistant. Only these hosts are allowed. */
        @JavascriptInterface
        public void httpGet(final String url, final String id) {
            new Thread(new Runnable() {
                public void run() {
                    int status = 0; String body = "";
                    HttpURLConnection c = null;
                    try {
                        URL u = new URL(url);
                        String h = u.getHost();
                        if (!"https".equals(u.getProtocol()) || !(h.equals("en.wikipedia.org") || h.equals("api.duckduckgo.com"))) throw new IOException("blocked");
                        c = (HttpURLConnection) u.openConnection();
                        c.setConnectTimeout(8000); c.setReadTimeout(8000);
                        c.setRequestProperty("User-Agent", "SimonOS/27 (Android)");
                        status = c.getResponseCode();
                        InputStream in = status == 200 ? c.getInputStream() : null;
                        if (in != null) {
                            ByteArrayOutputStream o = new ByteArrayOutputStream();
                            byte[] buf = new byte[4096]; int r, total = 0;
                            while ((r = in.read(buf)) > 0 && total < 200000) { o.write(buf, 0, r); total += r; }
                            body = o.toString("UTF-8");
                        }
                    } catch (Exception e) { status = 0; }
                    finally { if (c != null) c.disconnect(); }
                    js("window.__simonHttp(" + JSONObject.quote(id) + "," + status + "," + JSONObject.quote(body) + ")");
                }
            }).start();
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
