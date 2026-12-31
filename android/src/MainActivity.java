package io.github.bcbuilds.acordes;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Bundle;
import android.view.WindowManager;
import android.webkit.PermissionRequest;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Arrays;

/** Muestra index.html y lo mantiene al día con la última versión publicada en GitHub. */
public class MainActivity extends Activity {
  // Dominio que Google reserva para contenido local; https hace falta para el micro
  static final String HOST = "appassets.androidplatform.net";
  static final String NUEVA = "https://github.com/bc-builds/deteccion-de-acordes-por-audio/releases/latest/download/index.html";
  static final int MICRO = 1, ARCHIVO = 2;
  WebView web;
  PermissionRequest pideMicro;
  ValueCallback<Uri[]> pideArchivo;

  @Override protected void onCreate(Bundle b) {
    super.onCreate(b);
    getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    olvidaDescargaVieja();
    web = new WebView(this);
    setContentView(web);
    web.getSettings().setJavaScriptEnabled(true);
    web.getSettings().setDomStorageEnabled(true);
    web.getSettings().setAllowFileAccess(false);
    web.setWebViewClient(new WebViewClient() {
      @Override public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest r) {
        if (!HOST.equals(r.getUrl().getHost())) return null;
        try {
          String p = String.valueOf(r.getUrl().getPath());
          if (p.equals("/")) return new WebResourceResponse("text/html", "utf-8", pagina());
          if (p.matches("/pistas/[\\w.-]+")) return new WebResourceResponse(p.endsWith("js") ? "text/javascript" : p.endsWith(".wasm") ? "application/wasm" : "application/octet-stream", null, getAssets().open(p.substring(1)));
        } catch (IOException e) { /* sigue abajo */ }
        return new WebResourceResponse("text/plain", "utf-8", 404, "No existe", null, null);
      }
      @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) { return true; }
    });
    web.setWebChromeClient(new WebChromeClient() {
      @Override public void onPermissionRequest(PermissionRequest r) {
        if (!HOST.equals(r.getOrigin().getHost()) || !Arrays.asList(r.getResources()).contains(PermissionRequest.RESOURCE_AUDIO_CAPTURE)) { r.deny(); return; }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) { concede(r); return; }
        pideMicro = r;
        requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, MICRO);
      }
      @Override public boolean onShowFileChooser(WebView v, ValueCallback<Uri[]> cb, FileChooserParams p) {
        if (pideArchivo != null) pideArchivo.onReceiveValue(null);
        pideArchivo = cb;
        Intent i = new Intent(Intent.ACTION_GET_CONTENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
            .putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"audio/*", "video/mp4"});
        try { startActivityForResult(i, ARCHIVO); } catch (Exception e) { pideArchivo = null; return false; }
        return true;
      }
    });
    web.loadUrl("https://" + HOST + "/");
    new Thread(this::actualiza).start();
  }

  static void concede(PermissionRequest r) { r.grant(new String[]{PermissionRequest.RESOURCE_AUDIO_CAPTURE}); }

  @Override public void onRequestPermissionsResult(int c, String[] p, int[] r) {
    if (c != MICRO || pideMicro == null) return;
    if (r.length > 0 && r[0] == PackageManager.PERMISSION_GRANTED) concede(pideMicro); else pideMicro.deny();
    pideMicro = null;
  }

  @Override protected void onActivityResult(int c, int res, Intent d) {
    if (c != ARCHIVO || pideArchivo == null) return;
    pideArchivo.onReceiveValue(res == RESULT_OK && d != null && d.getData() != null ? new Uri[]{d.getData()} : null);
    pideArchivo = null;
  }

  @Override protected void onDestroy() { web.destroy(); super.onDestroy(); }

  File descargada() { return new File(getFilesDir(), "index.html"); }

  InputStream pagina() throws IOException {
    return descargada().exists() ? new FileInputStream(descargada()) : getAssets().open("index.html");
  }

  /** Si se instala un APK nuevo, manda la página que trae dentro. */
  void olvidaDescargaVieja() {
    try {
      int v = getPackageManager().getPackageInfo(getPackageName(), 0).versionCode;
      SharedPreferences p = getSharedPreferences("app", 0);
      if (p.getInt("version", 0) != v) { descargada().delete(); p.edit().putInt("version", v).apply(); }
    } catch (PackageManager.NameNotFoundException e) { throw new IllegalStateException(e); }
  }

  /** Baja la última página en segundo plano; se verá la próxima vez que se abra la app. */
  void actualiza() {
    try {
      HttpURLConnection c = (HttpURLConnection) new URL(NUEVA).openConnection();
      c.setConnectTimeout(15000);
      c.setReadTimeout(30000);
      if (c.getResponseCode() != 200) return;
      ByteArrayOutputStream o = new ByteArrayOutputStream();
      try (InputStream in = c.getInputStream()) {
        byte[] b = new byte[16384];
        for (int n; (n = in.read(b)) > 0; ) o.write(b, 0, n);
      }
      String s = o.toString("UTF-8");
      if (!s.contains("<script id=\"engine\">") || !s.trim().endsWith("</html>")) return; // incompleta
      File t = new File(getFilesDir(), "index.tmp");
      try (FileOutputStream f = new FileOutputStream(t)) { o.writeTo(f); }
      t.renameTo(descargada());
    } catch (IOException e) { /* sin internet: sigue con la que hay */ }
  }
}
