package io.github.bcbuilds.acordes;

import android.app.Activity;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageInfo;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.net.ConnectivityManager;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.util.Log;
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

/**
 * Baja la última versión publicada y la instala encima. Android solo lo permite si lleva la misma firma.
 * Desde Android 12 se instala sin preguntar al salir de la app; antes, el sistema pide confirmarlo.
 */
class Actualizador {
  static final String SITIO = "https://github.com/bc-builds/deteccion-de-acordes-por-audio/releases/", HECHO = "io.github.bcbuilds.acordes.INSTALADA";
  final Activity app;
  /** "" nada · "datos" hay una nueva y se espera al wifi · "baja 0.5" · "lista" · "instala" · "error …" */
  volatile String estado = "";
  /** Cómo ha ido la última búsqueda: "" · "busca" · "nada" (no hay más nueva) · "sinred" (no ha podido) */
  volatile String resultado = "";
  boolean trabaja, aMano, pregunta;

  final BroadcastReceiver aviso = new BroadcastReceiver() {
    @Override public void onReceive(Context c, Intent i) {
      int r = i.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
      Log.i("Mozart", "instalación: " + r + " " + i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE));
      estado = "lista";
      if (!aMano && r != PackageInstaller.STATUS_SUCCESS) pregunta = true; // sola no ha podido: que la instale la persona
      if (r == PackageInstaller.STATUS_PENDING_USER_ACTION) {
        Intent p = i.getParcelableExtra(Intent.EXTRA_INTENT);
        if (aMano && p != null) app.startActivity(p);
        else app.getPackageManager().getPackageInstaller().abandonSession(i.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, 0));
      } else if (r != PackageInstaller.STATUS_SUCCESS && r != PackageInstaller.STATUS_FAILURE_ABORTED) estado = "error " + r;
    }
  };

  Actualizador(Activity app) {
    this.app = app;
    IntentFilter f = new IntentFilter(HECHO);
    if (Build.VERSION.SDK_INT >= 33) app.registerReceiver(aviso, f, Context.RECEIVER_NOT_EXPORTED); else app.registerReceiver(aviso, f);
  }

  void cierra() { app.unregisterReceiver(aviso); }

  int version() {
    try { return app.getPackageManager().getPackageInfo(app.getPackageName(), 0).versionCode; }
    catch (PackageManager.NameNotFoundException e) { throw new IllegalStateException(e); }
  }

  File archivo(int v) { return new File(app.getFilesDir(), "Mozart-" + v + ".apk"); }

  static int numero(File f) {
    Matcher m = Pattern.compile("Mozart-(\\d{1,8})\\.(apk|tmp)").matcher(f.getName());
    return m.matches() ? Integer.parseInt(m.group(1)) : -1;
  }

  /** La versión más nueva ya bajada, o 0. Borra las que ya no sirven. */
  int bajada() {
    int mejor = 0, v = version();
    File[] t = app.getFilesDir().listFiles();
    if (t != null) for (File f : t) {
      int n = numero(f);
      if (n >= 0 && n <= v) f.delete();
      else if (f.getName().endsWith(".apk")) mejor = Math.max(mejor, n);
    }
    return mejor;
  }

  /** ¿Ha dado permiso para que Mozart instale sus versiones nuevas? */
  boolean permiso() { return Build.VERSION.SDK_INT < 26 || app.getPackageManager().canRequestPackageInstalls(); }

  /** ¿Puede instalarse sin preguntar? */
  boolean sola() { return Build.VERSION.SDK_INT >= 31 && permiso() && !pregunta; }

  void pidePermiso() {
    if (Build.VERSION.SDK_INT >= 26) app.startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + app.getPackageName())));
  }

  void busca(final boolean conDatos) {
    synchronized (this) { if (trabaja) return; trabaja = true; }
    resultado = "busca";
    new Thread(() -> {
      try { mira(conDatos); resultado = "nada"; }
      catch (Exception e) { Log.i("Mozart", "actualización: " + e); estado = bajada() > 0 ? "lista" : ""; resultado = "sinred"; } // sin internet: otra vez será
      finally { synchronized (Actualizador.this) { trabaja = false; } }
    }).start();
  }

  static HttpURLConnection abre(String u) throws IOException {
    HttpURLConnection c = (HttpURLConnection) new URL(u).openConnection();
    c.setConnectTimeout(15000);
    c.setReadTimeout(30000);
    return c;
  }

  void mira(boolean conDatos) throws Exception {
    int hay = bajada();
    if (hay > 0) estado = "lista";
    new File(app.getFilesDir(), "index.html").delete(); // de cuando solo se actualizaba la página
    HttpURLConnection c = abre(SITIO + "latest/download/index.html");
    String s;
    try (InputStream in = c.getInputStream()) {
      ByteArrayOutputStream o = new ByteArrayOutputStream();
      byte[] b = new byte[4096];
      for (int n; o.size() < 4096 && (n = in.read(b)) > 0; ) o.write(b, 0, n);
      s = o.toString("UTF-8");
    } finally { c.disconnect(); }
    Matcher m = Pattern.compile("name=\"mozart-version\" content=\"(\\d{1,8})\"").matcher(s);
    if (!m.find()) throw new IOException("no dice la versión");
    int v = Integer.parseInt(m.group(1));
    Log.i("Mozart", "publicada " + v + ", instalada " + version() + ", bajada " + hay);
    if (v <= Math.max(version(), hay)) { if (hay == 0) estado = ""; return; }
    if (v == app.getSharedPreferences("app", 0).getInt("descartada", 0)) throw new IOException("la versión " + v + " ya se descartó");
    if (!conDatos && ((ConnectivityManager) app.getSystemService(Context.CONNECTIVITY_SERVICE)).isActiveNetworkMetered()) { if (hay == 0) estado = "datos"; return; }
    baja(v, hay);
  }

  void baja(int v, int hay) throws Exception {
    File t = new File(app.getFilesDir(), "Mozart-" + v + ".tmp");
    long van = t.length(); // si se cortó, sigue por donde iba
    HttpURLConnection c = abre(SITIO + "download/v1.0." + v + "/Mozart-Android.apk");
    if (van > 0) c.setRequestProperty("Range", "bytes=" + van + "-");
    try {
      int r = c.getResponseCode();
      if (r == 416) { t.delete(); throw new IOException("trozo inválido"); }
      if (r != 200 && r != 206) throw new IOException("respuesta " + r);
      if (r == 200) van = 0;
      long total = van + c.getContentLengthLong();
      try (InputStream in = c.getInputStream(); OutputStream o = new FileOutputStream(t, r == 206)) {
        byte[] b = new byte[1 << 16];
        for (int n; (n = in.read(b)) > 0; ) { o.write(b, 0, n); van += n; if (hay == 0) estado = "baja " + (float) van / total; }
      }
      if (van != total) throw new IOException("cortada");
    } finally { c.disconnect(); }
    if (!sirve(t, v)) {
      t.delete();
      app.getSharedPreferences("app", 0).edit().putInt("descartada", v).apply();
      throw new IOException("la versión " + v + " no lleva la misma firma");
    }
    if (!t.renameTo(archivo(v))) throw new IOException("sin sitio");
    if (hay > 0) archivo(hay).delete();
    Log.i("Mozart", "bajada la versión " + v);
    estado = "lista";
  }

  /** Mismo programa y misma firma; lo demás lo comprueba Android al instalar. */
  @SuppressWarnings("deprecation")
  boolean sirve(File f, int v) throws Exception {
    PackageManager pm = app.getPackageManager();
    PackageInfo n = pm.getPackageArchiveInfo(f.getPath(), PackageManager.GET_SIGNATURES), y = pm.getPackageInfo(app.getPackageName(), PackageManager.GET_SIGNATURES);
    return n != null && n.versionCode == v && n.packageName.equals(app.getPackageName()) && (n.signatures == null || Arrays.equals(n.signatures, y.signatures));
  }

  /** aMano: lo ha pedido la persona, y el sistema le enseña su ventana. Si no, solo se instala si puede ser sin preguntar. */
  void instala(final boolean aMano) {
    final int v = bajada();
    if (v == 0 || !aMano && !sola()) return;
    synchronized (this) { if (trabaja) return; trabaja = true; }
    this.aMano = aMano;
    estado = "instala";
    new Thread(() -> {
      PackageInstaller pi = app.getPackageManager().getPackageInstaller();
      try {
        for (PackageInstaller.SessionInfo i : pi.getMySessions()) try { pi.abandonSession(i.getSessionId()); } catch (RuntimeException e) { /* ya no está */ }
        PackageInstaller.SessionParams p = new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        p.setAppPackageName(app.getPackageName());
        if (Build.VERSION.SDK_INT >= 31) p.setRequireUserAction(aMano ? PackageInstaller.SessionParams.USER_ACTION_REQUIRED : PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED);
        int id = pi.createSession(p);
        File f = archivo(v);
        try (PackageInstaller.Session s = pi.openSession(id)) {
          try (InputStream in = new FileInputStream(f); OutputStream o = s.openWrite("mozart", 0, f.length())) {
            byte[] b = new byte[1 << 16];
            for (int n; (n = in.read(b)) > 0; ) o.write(b, 0, n);
            s.fsync(o);
          }
          s.commit(PendingIntent.getBroadcast(app, id, new Intent(HECHO).setPackage(app.getPackageName()), PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0)).getIntentSender());
        }
      } catch (Exception e) { Log.i("Mozart", "instalar: " + e); estado = "error " + e; }
      finally { synchronized (Actualizador.this) { trabaja = false; } }
    }).start();
  }
}
