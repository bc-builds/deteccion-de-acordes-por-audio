package io.github.bcbuilds.acordes;

import android.Manifest;
import android.app.Activity;
import android.app.ActivityManager;
import android.content.ContentValues;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.MediaStore;
import android.util.Base64;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.PermissionRequest;
import android.webkit.RenderProcessGoneDetail;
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
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Arrays;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Muestra index.html y lo mantiene al día con la última versión publicada en GitHub. */
public class MainActivity extends Activity {
  // Dominio que Google reserva para contenido local; https hace falta para el micro
  static final String HOST = "appassets.androidplatform.net";
  static final String NUEVA = "https://github.com/bc-builds/deteccion-de-acordes-por-audio/releases/latest/download/index.html";
  static final int MICRO = 1, ARCHIVO = 2, DISCO = 3;
  WebView web;
  final Pistas pistas = new Pistas();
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
    web.addJavascriptInterface(new Puente(), "MozartAndroid"); // aquí solo se carga nuestra página
    // solo en el emulador de las pruebas
    if (Build.HARDWARE.equals("ranchu")) WebView.setWebContentsDebuggingEnabled(true);
    web.setWebViewClient(new WebViewClient() {
      // si el sistema cierra la página por falta de memoria, se vuelve a abrir en vez de quedarse colgada
      @Override public boolean onRenderProcessGone(WebView v, RenderProcessGoneDetail d) { pistas.para(); recreate(); return true; }
      @Override public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest r) {
        if (!HOST.equals(r.getUrl().getHost())) return null;
        try {
          String p = String.valueOf(r.getUrl().getPath());
          if (p.equals("/")) return new WebResourceResponse("text/html", "utf-8", pagina());
          if (p.matches("/salida/\\w+\\.pcm")) return new WebResourceResponse("application/octet-stream", null, new FileInputStream(new File(pistas.carpeta, p.substring(8))));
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

  @Override protected void onDestroy() { pistas.para(); web.destroy(); super.onDestroy(); }

  /** Separa en un hilo aparte. La canción entra a trozos y las pistas salen como archivos en /salida/. */
  class Pistas {
    File carpeta;
    OutputStream entra;
    Separador sep;
    Thread hilo;
    volatile String estado = "";
    int vez;

    synchronized void para() {
      if (sep != null) sep.para = true;
      vez++;
      if (entra != null) { try { entra.close(); } catch (IOException e) { /* da igual */ } entra = null; }
      if (carpeta != null && hilo == null) borra(carpeta);
      sep = null;
      hilo = null;
      carpeta = null;
      estado = "";
    }

    synchronized void abre() throws IOException {
      para();
      File[] viejas = getCacheDir().listFiles((d, n) -> n.startsWith("sep-"));
      if (viejas != null) for (File f : viejas) borra(f);
      carpeta = new File(getCacheDir(), "sep-" + System.nanoTime());
      if (!carpeta.mkdirs()) throw new IOException("sin sitio");
      entra = new java.io.BufferedOutputStream(new FileOutputStream(new File(carpeta, "entrada.pcm")));
    }

    synchronized void empieza(boolean calidad) throws IOException {
      entra.close();
      entra = null;
      final File c = carpeta;
      final int yo = vez;
      final Separador s = sep = new Separador(c, c, Math.max(1, Math.min(4, (Runtime.getRuntime().availableProcessors() + 1) / 2)), p -> { if (yo == vez) estado = "va " + p; });
      estado = "va 0";
      hilo = new Thread(() -> {
        String fin;
        try {
          for (String n : getAssets().list("pistas")) if (n.endsWith(".onnx") && n.startsWith("demucs") == calidad) copia("pistas/" + n, new File(c, n));
          s.separa(calidad);
          fin = "listo";
        } catch (Throwable t) { fin = "error " + t; }
        synchronized (Pistas.this) {
          File[] m = c.listFiles((d, n) -> n.endsWith(".onnx") || n.equals("entrada.pcm"));
          if (m != null) for (File f : m) f.delete();
          if (yo == vez) { estado = fin; hilo = null; } else borra(c);
        }
      });
      hilo.start();
    }

    void copia(String de, File a) throws IOException {
      try (InputStream in = getAssets().open(de); OutputStream o = new FileOutputStream(a)) {
        byte[] b = new byte[1 << 16];
        for (int n; (n = in.read(b)) > 0; ) o.write(b, 0, n);
      }
    }

    void borra(File d) {
      File[] f = d.listFiles();
      if (f != null) for (File x : f) x.delete();
      d.delete();
    }
  }

  /** Lo que la página puede pedirle a la app: separar pistas y guardar archivos en Descargas/Mozart. */
  class Puente {
    @JavascriptInterface public boolean sepCalidad() {
      ActivityManager.MemoryInfo m = new ActivityManager.MemoryInfo();
      ((ActivityManager) getSystemService(ACTIVITY_SERVICE)).getMemoryInfo(m);
      return m.totalMem > 3300000000L;
    }
    @JavascriptInterface public String sepAbre() { try { pistas.abre(); return "ok"; } catch (Exception e) { return String.valueOf(e); } }
    @JavascriptInterface public boolean sepEscribe(String b64) { try { pistas.entra.write(Base64.decode(b64, Base64.DEFAULT)); return true; } catch (Exception e) { return false; } }
    @JavascriptInterface public String sepEmpieza(boolean calidad) { try { pistas.empieza(calidad); return "ok"; } catch (Exception e) { return String.valueOf(e); } }
    @JavascriptInterface public String sepEstado() { return pistas.estado; }
    @JavascriptInterface public void sepPara() { pistas.para(); }

    OutputStream sale;
    Uri uri;

    @JavascriptInterface public String abre(String nombre) {
      try {
        if (sale != null) { sale.close(); sale = null; }
        if (nombre.contains("/") || nombre.contains("\\") || !nombre.endsWith(".wav")) return "nombre";
        if (Build.VERSION.SDK_INT >= 29) {
          ContentValues v = new ContentValues();
          v.put(MediaStore.MediaColumns.DISPLAY_NAME, nombre);
          v.put(MediaStore.MediaColumns.MIME_TYPE, "audio/x-wav");
          v.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/Mozart");
          v.put(MediaStore.MediaColumns.IS_PENDING, 1);
          uri = getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
          sale = getContentResolver().openOutputStream(uri);
        } else {
          if (checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
            runOnUiThread(() -> requestPermissions(new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE}, DISCO));
            return "permiso";
          }
          File d = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "Mozart");
          d.mkdirs();
          uri = null;
          sale = new FileOutputStream(new File(d, nombre));
        }
        return "ok";
      } catch (Exception e) { return "error"; }
    }

    @JavascriptInterface public boolean escribe(String b64) {
      try { sale.write(Base64.decode(b64, Base64.DEFAULT)); return true; } catch (Exception e) { return false; }
    }

    @JavascriptInterface public boolean cierra() {
      try {
        sale.close();
        sale = null;
        if (uri != null) {
          ContentValues v = new ContentValues();
          v.put(MediaStore.MediaColumns.IS_PENDING, 0);
          getContentResolver().update(uri, v, null, null);
        }
        return true;
      } catch (Exception e) { return false; }
    }
  }

  File descargada() { return new File(getFilesDir(), "index.html"); }

  InputStream pagina() throws IOException {
    return descargada().exists() ? new FileInputStream(descargada()) : getAssets().open("index.html");
  }

  /** Si se instala un APK nuevo, manda la página que trae dentro. */
  void olvidaDescargaVieja() {
    int v = version();
    SharedPreferences p = getSharedPreferences("app", 0);
    if (p.getInt("version", 0) != v) { descargada().delete(); p.edit().putInt("version", v).apply(); }
  }

  int version() {
    try { return getPackageManager().getPackageInfo(getPackageName(), 0).versionCode; }
    catch (PackageManager.NameNotFoundException e) { throw new IllegalStateException(e); }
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
      Matcher m = Pattern.compile("name=\"mozart-version\" content=\"(\\d{1,8})\"").matcher(s);
      if (!m.find() || Integer.parseInt(m.group(1)) <= version()) return; // no es más nueva que la del APK
      File t = new File(getFilesDir(), "index.tmp");
      try (FileOutputStream f = new FileOutputStream(t)) { o.writeTo(f); }
      t.renameTo(descargada());
    } catch (IOException e) { /* sin internet: sigue con la que hay */ }
  }
}
