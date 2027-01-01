package io.github.bcbuilds.acordes;

import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtSession;
import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.RandomAccessFile;
import java.io.Writer;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.nio.LongBuffer;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Escribe lo que se canta. Hace lo mismo que pistas/letra.js, con código nativo.
 * Los modelos se bajan una vez y se quedan en el aparato; deja el resultado en letra.json para la página.
 */
class Letrista {
  interface Red { boolean medida(); }
  static class Parado extends Exception { }

  static final int SOT = 50258, EOT = 50257, ESCRIBE = 50359, SIN_TIEMPOS = 50363, CALLA = 50362, LENGUAS = 50259, MAX = 200, AUDIO = 480000;
  static final String CLAVE = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_";

  final File modelos, carpeta;
  final int hilos;
  final Red red;
  /** "baja 0.5" · "letra 0.5" · "listo" · "datos" (solo hay datos móviles) · "error …" */
  volatile String estado = "";
  OutputStream entra;
  private volatile int vez;
  private volatile Thread hilo;

  Letrista(File modelos, File carpeta, int nucleos, Red red) {
    this.modelos = modelos;
    this.carpeta = carpeta;
    this.hilos = Math.min(4, nucleos);
    this.red = red;
  }

  boolean trabaja() { return entra != null || hilo != null && hilo.isAlive(); }

  synchronized void para() {
    vez++;
    if (entra != null) { try { entra.close(); } catch (IOException e) { /* da igual */ } entra = null; }
    estado = "";
  }

  synchronized void abre() throws Exception {
    para();
    Thread h = hilo;
    if (h != null) h.join(20000); // que el anterior suelte la memoria
    entra = new BufferedOutputStream(new FileOutputStream(new File(carpeta, "letra.pcm")));
  }

  /** partes: nombre, tamaño y huella de cada una; trozos: principio y fin en muestras; listas separadas por comas. */
  synchronized void empieza(final String base, final String oido, final String escribe, final String trozos, final String lenguas, final String sup, final boolean datos) throws IOException {
    entra.close();
    entra = null;
    final int yo = vez;
    estado = "baja 0";
    hilo = new Thread(() -> {
      String fin = "listo";
      try { haz(yo, base, oido.split(","), escribe.split(","), enteros(trozos), enteros(lenguas), enteros(sup), datos); }
      catch (Parado p) { return; }
      catch (Throwable t) { fin = t instanceof IOException && "datos".equals(t.getMessage()) ? "datos" : "error " + t; }
      pon(yo, fin);
    });
    hilo.start();
  }

  static int[] enteros(String s) {
    String[] t = s.split(",");
    int[] o = new int[t.length];
    for (int i = 0; i < t.length; i++) o[i] = Integer.parseInt(t[i]);
    return o;
  }

  synchronized void pon(int yo, String e) { if (yo == vez) estado = e; }
  void mira(int yo) throws Parado { if (yo != vez) throw new Parado(); }

  // ---- Los modelos ----
  static long tam(String[] p) { long s = 0; for (int i = 1; i < p.length; i += 3) s += Long.parseLong(p[i]); return s; }

  /** La huella de la primera parte va en el nombre: si cambia el modelo, se baja el nuevo. */
  File sitio(String[] p) { return new File(modelos, p[0].replaceAll("\\.\\d+$", "") + "-" + p[2].substring(0, 8) + ".onnx"); }

  void baja(int yo, String base, String[] p, boolean datos, long antes, long total) throws Exception {
    File f = sitio(p);
    if (f.length() == tam(p)) return;
    modelos.mkdirs();
    File t = new File(modelos, f.getName() + ".tmp");
    long van = 0;
    try (RandomAccessFile o = new RandomAccessFile(t, "rw")) {
      for (int i = 0; i < p.length; i += 3) {
        long n = Long.parseLong(p[i + 1]), ini = van;
        van += n;
        if (o.length() >= van) continue; // esta parte ya se bajó y se comprobó
        if (!datos && red.medida()) throw new IOException("datos");
        o.setLength(ini);
        o.seek(ini);
        MessageDigest h = MessageDigest.getInstance("SHA-256");
        boolean bien = false;
        try {
          HttpURLConnection c = (HttpURLConnection) new URL(base + p[i]).openConnection();
          c.setConnectTimeout(15000);
          c.setReadTimeout(30000);
          try (InputStream in = c.getInputStream()) {
            byte[] b = new byte[1 << 16];
            long k = 0;
            for (int q; (q = in.read(b)) > 0; ) {
              mira(yo);
              if (k + q > n) throw new IOException("sobra");
              // el último trozo no se escribe hasta comprobar la huella: así el tamaño dice si la parte es buena
              h.update(b, 0, q);
              k += q;
              if (k == n) { StringBuilder s = new StringBuilder(); for (byte x : h.digest()) s.append(String.format("%02x", x)); if (!s.toString().equals(p[i + 2])) throw new IOException("huella"); bien = true; }
              o.write(b, 0, q);
              pon(yo, "baja " + (antes + ini + k) / (float) total);
            }
          } finally { c.disconnect(); }
          if (!bien) throw new IOException("cortada");
        } catch (IOException e) { o.setLength(ini); throw new IOException("sinred " + e.getMessage()); }
      }
    }
    if (!t.renameTo(f)) throw new IOException("sin sitio");
  }

  OrtSession abreRed(OrtEnvironment env, File f) throws Exception {
    try (OrtSession.SessionOptions o = new OrtSession.SessionOptions()) {
      o.setIntraOpNumThreads(hilos);
      o.setInterOpNumThreads(1);
      o.setCPUArenaAllocator(false);
      o.setMemoryPatternOptimization(false);
      o.addConfigEntry("session.dynamic_block_base", "4");
      o.addConfigEntry("session.intra_op.allow_spinning", "0");
      return env.createSession(f.getPath(), o);
    }
  }

  // ---- Escribir ----
  /** Lo que lleva escrito: las dos memorias crecen con cada palabra. */
  class Pluma implements AutoCloseable {
    final OrtEnvironment env;
    final OrtSession d;
    final OrtSession.Result oido;
    OrtSession.Result antes;
    final float[] l = new float[51865], mira = new float[1500];
    Pluma(OrtEnvironment env, OrtSession d, OrtSession.Result oido) { this.env = env; this.d = d; this.oido = oido; }

    void sigue(long... tokens) throws Exception {
      OnnxTensor k0 = null, v0 = null;
      Map<String, OnnxTensor> e = new HashMap<>();
      try (OnnxTensor t = OnnxTensor.createTensor(env, LongBuffer.wrap(tokens), new long[]{tokens.length})) {
        if (antes == null) {
          k0 = OnnxTensor.createTensor(env, FloatBuffer.allocate(0), new long[]{12, 0, 768});
          v0 = OnnxTensor.createTensor(env, FloatBuffer.allocate(0), new long[]{12, 0, 768});
        }
        e.put("tokens", t);
        e.put("k", antes == null ? k0 : (OnnxTensor) antes.get("nk").get());
        e.put("v", antes == null ? v0 : (OnnxTensor) antes.get("nv").get());
        e.put("ak", (OnnxTensor) oido.get("ak").get());
        e.put("av", (OnnxTensor) oido.get("av").get());
        OrtSession.Result r = d.run(e);
        if (antes != null) antes.close();
        antes = r;
        ((OnnxTensor) r.get("sigue").get()).getFloatBuffer().get(l);
        ((OnnxTensor) r.get("mira").get()).getFloatBuffer().get(mira);
      } finally { if (k0 != null) k0.close(); if (v0 != null) v0.close(); }
    }

    @Override public void close() { if (antes != null) antes.close(); }
  }

  /** El mismo giro una y otra vez: se prohíbe seguirlo. */
  static void bucle(List<Integer> r, Set<Integer> no) {
    int n = r.size();
    for (int p = 1; p <= 12; p++) {
      int g = p == 1 ? 6 : p < 4 ? 4 : 3;
      if (n < p * g) continue;
      boolean si = true;
      for (int i = 1; si && i <= p * (g - 1); i++) si = r.get(n - i).equals(r.get(n - i - p));
      if (si) no.add(r.get(n - p));
    }
  }

  void escribe(int yo, Pluma p, int lengua, int[] sup, double calla, Writer o) throws Exception {
    List<Integer> r = new ArrayList<>();
    StringBuilder m = new StringBuilder();
    double lp = 0;
    p.sigue(SOT, lengua, ESCRIBE, SIN_TIEMPOS);
    while (r.size() < MAX) {
      mira(yo);
      Set<Integer> no = new HashSet<>();
      bucle(r, no);
      if (r.isEmpty()) { no.add(220); no.add(EOT); }
      for (int s : sup) p.l[s] = -1e9f;
      for (int s : no) p.l[s] = -1e9f;
      int mejor = 0;
      for (int i = 1; i <= EOT; i++) if (p.l[i] > p.l[mejor]) mejor = i;
      double s = 0;
      for (int i = 0; i <= EOT; i++) s += Math.exp(p.l[i] - p.l[mejor]);
      lp -= Math.log(s);
      if (mejor == EOT) break;
      r.add(mejor);
      p.sigue(mejor);
      float a = 1e-9f;
      for (float x : p.mira) a = Math.max(a, x);
      m.append(r.size() > 1 ? ",\"" : "\"");
      for (float x : p.mira) m.append(CLAVE.charAt(Math.max(0, Math.min(63, (int) (x / a * 63)))));
      m.append('"');
    }
    o.write("{\"r\":" + r + ",\"lp\":" + lp / (r.size() + 1) + ",\"calla\":" + calla + ",\"mira\":[" + m + "]}");
  }

  static class Oido { OrtSession.Result q; double calla; }

  void haz(int yo, String base, String[] oido, String[] escribe, int[] trozos, int[] lenguas, int[] sup, boolean datos) throws Exception {
    long a1 = tam(oido), total = a1 + tam(escribe);
    baja(yo, base, oido, datos, 0, total);
    baja(yo, base, escribe, datos, a1, total);
    pon(yo, "letra 0");
    OrtEnvironment env = OrtEnvironment.getEnvironment();
    List<Oido> espera = new ArrayList<>();
    FloatBuffer x = ByteBuffer.allocateDirect(AUDIO * 4).order(ByteOrder.nativeOrder()).asFloatBuffer();
    try (OrtSession e = abreRed(env, sitio(oido)); OrtSession d = abreRed(env, sitio(escribe)); OnnxTensor tx = OnnxTensor.createTensor(env, x, new long[]{AUDIO});
         RandomAccessFile f = new RandomAccessFile(new File(carpeta, "letra.pcm"), "r"); Writer o = new OutputStreamWriter(new FileOutputStream(new File(carpeta, "letra.json")), "UTF-8")) {
      double[] P = new double[lenguas.length];
      int n = trozos.length / 2, hechos = 0, lengua = 0;
      o.write("[");
      for (int i = 0; i < n; i++) {
        mira(yo);
        int k = Math.min(AUDIO, trozos[2 * i + 1] - trozos[2 * i]);
        byte[] b = new byte[k * 2];
        f.seek(trozos[2 * i] * 2L);
        f.readFully(b, 0, (int) Math.min(b.length, f.length() - trozos[2 * i] * 2L));
        java.nio.ShortBuffer s = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer();
        for (int j = 0; j < AUDIO; j++) x.put(j, j < k ? s.get(j) / 32768f : 0);
        Oido q = new Oido();
        q.q = e.run(java.util.Collections.singletonMap("audio", tx));
        espera.add(q);
        mira(yo);
        try (Pluma p = new Pluma(env, d, q.q)) {
          p.sigue(SOT);
          float top = -1e9f;
          for (float v : p.l) top = Math.max(top, v);
          double z = 0;
          for (float v : p.l) z += Math.exp(v - top);
          q.calla = Math.exp(p.l[CALLA] - top) / z;
          for (int j = 0; j < P.length; j++) P[j] += (1 - q.calla) * Math.exp(p.l[LENGUAS + lenguas[j]] - top) / z;
        }
        if (i < Math.min(2, n - 1)) continue; // los primeros esperan a saber en qué idioma cantan
        if (lengua == 0) { int m = 0; for (int j = 1; j < P.length; j++) if (P[j] > P[m]) m = j; lengua = LENGUAS + lenguas[m]; }
        while (!espera.isEmpty()) {
          Oido g = espera.get(0);
          if (hechos > 0) o.write(",");
          try (Pluma p = new Pluma(env, d, g.q)) { escribe(yo, p, lengua, sup, g.calla, o); }
          espera.remove(0);
          g.q.close();
          pon(yo, "letra " + ++hechos / (float) n);
        }
      }
      o.write("]");
    } finally { for (Oido q : espera) q.q.close(); new File(carpeta, "letra.pcm").delete(); }
  }
}
