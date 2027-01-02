package io.github.bcbuilds.acordes;

import android.Manifest;
import android.app.Activity;
import android.app.ActivityManager;
import android.content.ContentValues;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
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
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Arrays;

/** Muestra index.html, separa las pistas y se mantiene al día con la última versión publicada en GitHub. */
public class MainActivity extends Activity {
  // Dominio que Google reserva para contenido local; https hace falta para el micro
  static final String HOST = "appassets.androidplatform.net";
  static final int MICRO = 1, ARCHIVO = 2, DISCO = 3, AVISOS = 4;
  volatile boolean seVe;
  WebView web;
  final Pistas pistas = new Pistas();
  final Handler luego = new Handler(Looper.getMainLooper());
  Actualizador nueva;
  Letrista letra;
  PermissionRequest pideMicro;
  ValueCallback<Uri[]> pideArchivo;

  @Override protected void onCreate(Bundle b) {
    super.onCreate(b);
    getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    nueva = new Actualizador(this);
    letra = new Letrista(new File(getFilesDir(), "letra"), getCacheDir(), Runtime.getRuntime().availableProcessors(), () -> ((android.net.ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE)).isActiveNetworkMetered());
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
      @Override public boolean onRenderProcessGone(WebView v, RenderProcessGoneDetail d) { Trabajo.para(MainActivity.this); pistas.para(); recreate(); return true; }
      @Override public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest r) {
        if (!HOST.equals(r.getUrl().getHost())) return null;
        try {
          String p = String.valueOf(r.getUrl().getPath());
          if (p.equals("/")) return new WebResourceResponse("text/html", "utf-8", getAssets().open("index.html"));
          if (p.equals("/salida/letra.json")) return new WebResourceResponse("application/json", "utf-8", new FileInputStream(new File(getCacheDir(), "letra.json")));
          if (p.matches("/salida/\\w+\\.(pcm|json)")) return new WebResourceResponse("application/octet-stream", null, new FileInputStream(new File(pistas.carpeta, p.substring(8))));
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
  }

  @Override protected void onStart() { super.onStart(); seVe = true; Trabajo.quitaAviso(this); luego.removeCallbacksAndMessages(null); nueva.busca(false); }

  /** Al salir de la app, si no está haciendo nada, se pone la versión nueva. */
  @Override protected void onStop() {
    super.onStop();
    seVe = false;
    luego.postDelayed(() -> {
      if (pideArchivo == null && pideMicro == null && !pistas.trabaja() && !letra.trabaja()) web.evaluateJavascript("!!window.libre&&libre()", r -> { if ("true".equals(r)) nueva.instala(false); });
    }, 8000);
  }

  /** Atrás cierra el modo atril si está abierto; si no, sale como siempre. */
  @Override public void onBackPressed() { web.evaluateJavascript("!!window.atras&&atras()", r -> { if ("true".equals(r)) return; if (Trabajo.activo) moveTaskToBack(true); else super.onBackPressed(); }); }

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

  @Override protected void onDestroy() { Trabajo.para(this); luego.removeCallbacksAndMessages(null); nueva.cierra(); letra.para(); pistas.para(); web.destroy(); super.onDestroy(); }

  /** Separa en un hilo aparte. La canción entra a trozos y las pistas salen como archivos en /salida/. */
  class Pistas {
    File carpeta;
    OutputStream entra;
    Separador sep;
    Thread hilo;
    java.util.concurrent.FutureTask<Void> copias; // los modelos se van sacando del APK mientras entra la canción
    volatile String estado = "";
    int vez;

    synchronized boolean trabaja() { return hilo != null || entra != null; }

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
      final File c = carpeta;
      copias = new java.util.concurrent.FutureTask<>(() -> {
        for (String n : getAssets().list("pistas")) if (n.startsWith("demucs") || n.startsWith("instrumentos")) copia("pistas/" + n, new File(c, n));
        return null;
      });
      new Thread(copias).start();
    }

    void empieza() throws IOException {
      entra.close();
      entra = null;
      haz("oido", () -> {
        Separador.espera(copias);
        // cuántos núcleos van mejor en este móvil se mide una vez y se recuerda
        if (Separador.mejorHilos == 0) Separador.mejorHilos = getSharedPreferences("app", 0).getInt("hilos", 0);
        sep.separa();
        if (Separador.mejorHilos > 0) getSharedPreferences("app", 0).edit().putInt("hilos", Separador.mejorHilos).apply();
      });
    }

    void vientos(final String quita, String tramos) {
      String[] t = tramos.isEmpty() ? new String[0] : tramos.split(",");
      final int[] v = new int[t.length];
      for (int i = 0; i < t.length; i++) v[i] = Integer.parseInt(t[i]);
      haz("listo", () -> {
        if (v.length > 0) copia("pistas/vientos.onnx", new File(sep.modelos, "vientos.onnx"));
        sep.vientos(quita.isEmpty() ? new java.util.ArrayList<String>() : Arrays.asList(quita.split(",")), v);
      });
    }

    /** Hace un paso en su hilo; si va bien, el estado queda en «bien». */
    synchronized void haz(final String bien, final Separador.Paso paso) {
      final File c = carpeta;
      final int yo = vez;
      if (sep == null) sep = new Separador(c, c, Runtime.getRuntime().availableProcessors(), p -> { if (yo == vez) estado = "va " + p; });
      estado = "va 0";
      hilo = new Thread(() -> {
        String fin = bien;
        try { paso.haz(); } catch (Throwable t) { fin = "error " + t; }
        synchronized (Pistas.this) {
          File[] m = c.listFiles((d, n) -> n.endsWith(".onnx"));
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
    /** Esta versión limpia las pistas y deja el resto en la suya. */
    @JavascriptInterface public boolean sepLimpio() { return true; }
    /** quita: pistas que se quedan; tramos: principio y fin, en muestras, de donde suenan los vientos. */
    @JavascriptInterface public String sepVientos(String quita, String tramos) { try { pistas.vientos(quita, tramos); return "ok"; } catch (Exception e) { return String.valueOf(e); } }
    @JavascriptInterface public String sepAbre() { try { pistas.abre(); return "ok"; } catch (Exception e) { return String.valueOf(e); } }
    @JavascriptInterface public boolean sepEscribe(String b64) { try { pistas.entra.write(Base64.decode(b64, Base64.DEFAULT)); return true; } catch (Exception e) { return false; } }
    @JavascriptInterface public String sepEmpieza() { try { pistas.empieza(); return "ok"; } catch (Exception e) { return String.valueOf(e); } }
    @JavascriptInterface public String sepEstado() { return pistas.estado; }
    @JavascriptInterface public void sepPara() { pistas.para(); }
    /** Hay trabajo para rato: que siga aunque se salga de la app. */
    @JavascriptInterface public void fondo(String texto, int p) {
      if (!Trabajo.activo && Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
          && !getSharedPreferences("app", 0).getBoolean("avisos", false)) { // se pregunta una vez; sin permiso sigue igual, pero sin aviso
        getSharedPreferences("app", 0).edit().putBoolean("avisos", true).apply();
        runOnUiThread(() -> requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, AVISOS));
      }
      Trabajo.va(MainActivity.this, texto, p);
    }
    @JavascriptInterface public void fondoFin(String texto, String cancion) { Trabajo.para(MainActivity.this); if (!seVe && !texto.isEmpty()) Trabajo.avisa(MainActivity.this, cancion, texto); }
    @JavascriptInterface public String letraAbre() { try { letra.abre(); return "ok"; } catch (Exception e) { return String.valueOf(e); } }
    @JavascriptInterface public boolean letraEscribe(String b64) { try { letra.entra.write(Base64.decode(b64, Base64.DEFAULT)); return true; } catch (Exception e) { return false; } }
    @JavascriptInterface public String letraEmpieza(String base, String oido, String escribe, String trozos, String lenguas, String sup, boolean datos) { try { letra.empieza(base, oido, escribe, trozos, lenguas, sup, datos); return "ok"; } catch (Exception e) { return String.valueOf(e); } }
    @JavascriptInterface public String letraEstado() { return letra.estado; }
    @JavascriptInterface public void letraPara() { letra.para(); }
    @JavascriptInterface public String nueva() { return nueva.estado; }
    @JavascriptInterface public int nuevaVersion() { return nueva.version(); }
    @JavascriptInterface public String nuevaResultado() { return nueva.resultado; }
    @JavascriptInterface public void nuevaBusca() { nueva.busca(false); }
    @JavascriptInterface public boolean nuevaPermiso() { return nueva.permiso(); }
    @JavascriptInterface public boolean nuevaSola() { return nueva.sola(); }
    @JavascriptInterface public void nuevaPide() { runOnUiThread(nueva::pidePermiso); }
    @JavascriptInterface public void nuevaBaja() { nueva.busca(true); }
    @JavascriptInterface public void nuevaInstala() { runOnUiThread(() -> nueva.instala(true)); }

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
}
