package io.github.bcbuilds.acordes;

import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtSession;
import java.io.File;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.nio.ShortBuffer;
import java.nio.channels.FileChannel;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Future;

/**
 * Separa las pistas con código nativo. Hace lo mismo que pistas/calidad.js, pero lee y escribe en disco:
 * así una canción entera no tiene que caber en memoria.
 * Entrada y salidas: muestras de 16 bits, primero todo el canal izquierdo y luego todo el derecho.
 */
class Separador {
  interface Avance { void va(float p); }
  static class Parado extends Exception { }

  static final int N = 4096, HOP = 1024, NN = N / 2 + 1;
  static final double[][] GIROS = new double[5][]; // los de cada pasada de la FFT, seguidos en memoria: w, w² y w³
  static final float[] WIN = new float[N];
  static final int[] REV = new int[N];
  static {
    for (int i = 0; i < N; i++) {
      WIN[i] = (float) (.5 - .5 * Math.cos(2 * Math.PI * i / N));
      REV[i] = REV[i >> 1] >> 1 | ((i & 1) != 0 ? N >> 1 : 0);
    }
    for (int p = 0, h = 4; h < N; h *= 4, p++) {
      double[] g = GIROS[p] = new double[6 * h];
      for (int i = 0; i < g.length; i++) { double t = -2 * Math.PI * (i / 6) * (i % 6 / 2 + 1) / (4 * h); g[i] = (i & 1) == 1 ? Math.sin(t) : Math.cos(t); }
    }
  }

  final File modelos, carpeta;
  final int nucleos;
  final Avance avance;
  volatile boolean para;
  static final String[] PISTAS = {"voz", "bateria", "bajo", "guitarra", "piano", "resto"};
  static final int[] SALE = {3, 0, 1, 4, 5}; // el resto es lo que le falta a la suma para ser la mezcla
  static int mejorHilos; // los que han ido más rápido en este aparato
  int n;
  ShortBuffer izq, der;

  Separador(File modelos, File carpeta, int nucleos, Avance avance) {
    this.modelos = modelos;
    this.carpeta = carpeta;
    this.nucleos = nucleos;
    this.avance = avance;
  }

  /** FFT de 4096 puntos, de cuatro en cuatro. */
  static void fft(double[] re, double[] im) {
    for (int i = 0; i < N; i++) {
      int j = REV[i];
      if (i < j) { double t = re[i]; re[i] = re[j]; re[j] = t; t = im[i]; im[i] = im[j]; im[j] = t; }
    }
    for (int a = 0; a < N; a += 4) {
      double ar = re[a] + re[a + 1], ai = im[a] + im[a + 1], br = re[a] - re[a + 1], bi = im[a] - im[a + 1];
      double cr = re[a + 2] + re[a + 3], ci = im[a + 2] + im[a + 3], dr = re[a + 2] - re[a + 3], di = im[a + 2] - im[a + 3];
      re[a] = ar + cr; im[a] = ai + ci; re[a + 2] = ar - cr; im[a + 2] = ai - ci;
      re[a + 1] = br + di; im[a + 1] = bi - dr; re[a + 3] = br - di; im[a + 3] = bi + dr;
    }
    for (int p = 0, h = 4; h < N; h *= 4, p++) {
      double[] G = GIROS[p];
      for (int b = 0; b < N; b += 4 * h) for (int k = 0, g = 0; k < h; k++, g += 6) {
        int a = b + k, c = a + h, d = c + h, e = d + h;
        double pr = re[c] * G[g + 2] - im[c] * G[g + 3], pi = re[c] * G[g + 3] + im[c] * G[g + 2];
        double qr = re[d] * G[g] - im[d] * G[g + 1], qi = re[d] * G[g + 1] + im[d] * G[g];
        double sr = re[e] * G[g + 4] - im[e] * G[g + 5], si = re[e] * G[g + 5] + im[e] * G[g + 4];
        double ar = re[a] + pr, ai = im[a] + pi, br = re[a] - pr, bi = im[a] - pi, cr = qr + sr, ci = qi + si, dr = qr - sr, di = qi - si;
        re[a] = ar + cr; im[a] = ai + ci; re[d] = ar - cr; im[d] = ai - ci;
        re[c] = br + di; im[c] = bi - dr; re[e] = br - di; im[e] = bi + dr;
      }
    }
  }

  static FloatBuffer directo(int k) { return ByteBuffer.allocateDirect(k * 4).order(ByteOrder.nativeOrder()).asFloatBuffer(); }

  static ShortBuffer[] mapa(File f, int n, boolean escribe) throws Exception {
    try (RandomAccessFile r = new RandomAccessFile(f, escribe ? "rw" : "r")) {
      if (escribe) r.setLength(n * 4L);
      FileChannel.MapMode m = escribe ? FileChannel.MapMode.READ_WRITE : FileChannel.MapMode.READ_ONLY;
      ShortBuffer[] o = new ShortBuffer[2];
      for (int c = 0; c < 2; c++) o[c] = r.getChannel().map(m, c * 2L * n, n * 2L).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer();
      return o;
    }
  }

  static short corta(float v) { return (short) (Math.max(-1f, Math.min(1f, v)) * 32767); }

  OrtSession abre(OrtEnvironment env, String modelo, int hilos) throws Exception {
    try (OrtSession.SessionOptions o = new OrtSession.SessionOptions()) {
      o.setIntraOpNumThreads(hilos);
      o.setInterOpNumThreads(1);
      // sin reservas de memoria de más: cada operación devuelve lo que usa
      o.setCPUArenaAllocator(false);
      o.setMemoryPatternOptimization(false);
      // los núcleos de un móvil no son iguales: que los rápidos cojan más trabajo en vez de esperar a los lentos
      o.addConfigEntry("session.dynamic_block_base", "4");
      o.addConfigEntry("session.set_denormal_as_zero", "1");
      o.addConfigEntry("session.intra_op.allow_spinning", "0"); // que no estorben a los que montan el sonido
      return env.createSession(new File(modelos, modelo).getPath(), o);
    }
  }

  void mira() throws Parado { if (para) throw new Parado(); }

  void abreEntrada() throws Exception {
    File e = new File(carpeta, "entrada.pcm");
    n = (int) (e.length() / 4);
    ShortBuffer[] m = mapa(e, n, false);
    izq = m[0];
    der = m[1];
  }

  /** Primer paso: saca las seis pistas y escribe en oido.json cuánto suena cada una y a qué se parece. */
  void separa() throws Exception {
    abreEntrada();
    demucs();
    oye();
  }

  /** Lee muestras desde la posición a; fuera de la canción hay silencio. */
  void lee(float[] l, float[] r, int a) { lee(izq, der, l, r, a); }

  /** Se puede llamar desde varios hilos: cada lectura lleva su propia posición. */
  void lee(ShortBuffer izq, ShortBuffer der, float[] l, float[] r, int a) {
    izq = izq.duplicate();
    der = der.duplicate();
    int k0 = Math.max(0, -a), k1 = Math.min(l.length, n - a);
    java.util.Arrays.fill(l, 0);
    java.util.Arrays.fill(r, 0);
    if (k1 <= k0) return;
    short[] t = new short[k1 - k0];
    izq.position(a + k0); izq.get(t); for (int i = 0; i < t.length; i++) l[k0 + i] = t[i] / 32768f;
    der.position(a + k0); der.get(t); for (int i = 0; i < t.length; i++) r[k0 + i] = t[i] / 32768f;
  }

  // ---- Demucs: recibe la onda y el espectro y devuelve las dos cosas para cada pista. Va en etapas para gastar menos memoria ----
  static final int ETAPAS = 11, L = 343980, DF = 2048, DT = 336, SOLAPE = Math.round(L * .1f);

  static int refleja(int i) { return i < 0 ? -i : i >= L ? 2 * (L - 1) - i : i; }

  /** Un trozo de la canción camino de la red, y el sitio donde la red deja el resultado. */
  static class Trozo {
    int a, sig, v;
    boolean ultimo, suena;
    float[] x, e;
    FloatBuffer f, t;
  }

  double med, des;

  void demucs() throws Exception {
    final int B = DF * DT;
    OrtEnvironment env = OrtEnvironment.getEnvironment();
    OrtSession[] red = new OrtSession[ETAPAS];
    java.util.concurrent.ExecutorService obra = java.util.concurrent.Executors.newFixedThreadPool(Math.max(2, Math.min(5, nucleos)));
    List<OnnxTensor> tensores = new ArrayList<>();
    try {
      // con más de cuatro núcleos no se sabe cuántos conviene usar: se prueban dos opciones sobre la marcha
      int pocos = Math.min(4, nucleos), muchos = nucleos > 4 ? Math.max(5, nucleos - 2) : pocos, hilos = mejorHilos > 0 ? mejorHilos : pocos;
      abreTodas(env, red, hilos);
      float[] l = new float[L], r = new float[L];
      for (int a = 0; a < n; a += L) { lee(l, r, a); for (int i = 0; i < L; i++) med += (l[i] + r[i]) / 2; }
      med /= n;
      for (int a = 0; a < n; a += L) { lee(l, r, a); for (int i = 0, k = Math.min(L, n - a); i < k; i++) { double v = (l[i] + r[i]) / 2 - med; des += v * v; } }
      des = Math.sqrt(des / n) + 1e-6;
      final ShortBuffer[][] out = new ShortBuffer[PISTAS.length][];
      for (int p = 0; p < PISTAS.length; p++) out[p] = mapa(new File(carpeta, PISTAS[p] + ".pcm"), n, true);
      final float[][][] cola = new float[PISTAS.length][2][];

      // el último trozo acaba justo al final, para que la red tenga música a la que agarrarse
      List<Trozo> T = new ArrayList<>();
      for (int a = 0, antes = 0; ; ) {
        Trozo t = new Trozo();
        t.a = a;
        t.ultimo = a + L >= n;
        t.sig = t.ultimo ? n : Math.min(a + L - SOLAPE, n - L);
        t.v = a > 0 ? antes + L - a : 0;
        T.add(t);
        if (t.ultimo) break;
        antes = a;
        a = t.sig;
      }

      FloatBuffer mix = directo(2 * L), esp = directo(4 * B);
      Map<String, OnnxTensor> ent = new HashMap<>();
      ent.put("mix", OnnxTensor.createTensor(env, mix, new long[]{1, 2, L}));
      ent.put("esp", OnnxTensor.createTensor(env, esp, new long[]{1, 4, DF, DT}));
      tensores.addAll(ent.values());
      // dos juegos de salida: mientras la red llena uno, del otro se montan las pistas
      FloatBuffer[] fb = new FloatBuffer[2], tb = new FloatBuffer[2];
      List<Map<String, OnnxTensor>> sale = new ArrayList<>();
      for (int i = 0; i < 2; i++) {
        fb[i] = directo(6 * 4 * B);
        tb[i] = directo(6 * 2 * L);
        Map<String, OnnxTensor> m = new HashMap<>();
        m.put("f", OnnxTensor.createTensor(env, fb[i], new long[]{1, 6, 4, DF, DT}));
        m.put("t", OnnxTensor.createTensor(env, tb[i], new long[]{1, 6, 2, L}));
        sale.add(m);
        tensores.addAll(m.values());
      }

      List<Future<?>> monta = new ArrayList<>();
      Future<?> limpiando = null;
      Future<?> lista = obra.submit(tarea(() -> prepara(T.get(0))));
      double conPocos = 0;
      for (int i = 0; i < T.size(); i++) {
        final Trozo t = T.get(i);
        espera(lista);
        if (i + 1 < T.size()) { final Trozo s = T.get(i + 1); lista = obra.submit(tarea(() -> prepara(s))); }
        if (t.suena) {
          mix.clear(); mix.put(t.x); mix.clear();
          esp.clear(); esp.put(t.e); esp.clear();
          t.f = fb[i % 2];
          t.t = tb[i % 2];
          long c0 = System.nanoTime();
          etapas(red, ent, sale.get(i % 2), t.a / (float) n, (t.sig - t.a) / (float) n);
          double c = (System.nanoTime() - c0) / 1e9;
          if (mejorHilos == 0 && muchos > pocos && T.size() > 5) {
            if (conPocos == 0 && hilos == pocos && i > 0) { conPocos = c; hilos = muchos; cierra(red); abreTodas(env, red, hilos); }
            else if (conPocos > 0) { mejorHilos = c < conPocos ? muchos : pocos; if (mejorHilos != hilos) { hilos = mejorHilos; cierra(red); abreTodas(env, red, hilos); } }
          }
        }
        t.x = t.e = null;
        for (Future<?> f : monta) espera(f);
        monta.clear();
        if (i > 0) { // lo anterior ya está montado: se limpia mientras tanto
          if (limpiando != null) espera(limpiando);
          final int hasta = t.a;
          limpiando = obra.submit(tarea(() -> limpia(out, hasta, false)));
        }
        for (int p = 0; p < SALE.length; p++) { final int q = p; monta.add(obra.submit(tarea(() -> monta(t, q, out[q], cola[q])))); }
        avance.va(Math.min(1f, t.sig / (float) n));
      }
      for (Future<?> f : monta) espera(f);
      if (limpiando != null) espera(limpiando);
      limpia(out, n, true);
    } finally {
      obra.shutdown();
      obra.awaitTermination(60, java.util.concurrent.TimeUnit.SECONDS);
      for (OnnxTensor t : tensores) t.close();
      cierra(red);
    }
  }

  interface Paso { void haz() throws Exception; }
  static java.util.concurrent.Callable<Void> tarea(Paso p) { return () -> { p.haz(); return null; }; }

  static void espera(Future<?> f) throws Exception {
    try { f.get(); } catch (java.util.concurrent.ExecutionException e) { throw e.getCause() instanceof Exception ? (Exception) e.getCause() : new Exception(e.getCause()); }
  }

  void abreTodas(OrtEnvironment env, OrtSession[] red, int hilos) throws Exception {
    for (int i = 0; i < ETAPAS; i++) { red[i] = abre(env, String.format(java.util.Locale.ROOT, "demucs-%02d.onnx", i), hilos); mira(); }
  }

  static void cierra(OrtSession[] red) throws Exception { for (int i = 0; i < red.length; i++) if (red[i] != null) { red[i].close(); red[i] = null; } }

  // los cuadros van de ocho en ocho: el espectro está guardado por frecuencias y así se aprovecha la caché
  static final int OCHO = 8;

  /** Normaliza un trozo y calcula su espectro. */
  void prepara(Trozo t) {
    final int B = DF * DT;
    final double R64 = Math.sqrt(N);
    float[] l = new float[L], r = new float[L];
    lee(l, r, t.a);
    int c = Math.min(L, n - t.a);
    float pico = 0;
    float[] x = t.x = new float[2 * L];
    for (int i = 0; i < c; i++) {
      pico = Math.max(pico, Math.max(Math.abs(l[i]), Math.abs(r[i])));
      x[i] = (float) ((l[i] - med) / des);
      x[L + i] = (float) ((r[i] - med) / des);
    }
    t.suena = pico >= .0005f;
    if (!t.suena) return;
    float[] e = t.e = new float[4 * B];
    double[][] re = new double[OCHO][N], im = new double[OCHO][N];
    for (int f0 = 0; f0 < DT; f0 += OCHO) {
      for (int g = 0; g < OCHO; g++) {
        int o = (f0 + g) * HOP - HOP * 3 / 2;
        for (int i = 0; i < N; i++) { int j = refleja(o + i); double w = WIN[i] / R64; re[g][i] = x[j] * w; im[g][i] = x[L + j] * w; }
        fft(re[g], im[g]);
      }
      for (int k = 0; k < DF; k++) {
        int m = (N - k) % N, q = k * DT + f0;
        for (int g = 0; g < OCHO; g++, q++) { // separa los dos canales de una sola FFT
          double[] R = re[g], I = im[g];
          e[q] = (float) (R[k] + R[m]) / 2; e[B + q] = (float) (I[k] - I[m]) / 2; e[2 * B + q] = (float) (I[k] + I[m]) / 2; e[3 * B + q] = (float) (R[m] - R[k]) / 2;
        }
      }
    }
  }

  /** Onda final de una pista: la parte de onda de la red más su espectro devuelto a onda. */
  void monta(Trozo t, int p, ShortBuffer[] out, float[][] cola) {
    final int B = DF * DT;
    final double R64 = Math.sqrt(N);
    float[][] y = {new float[L], new float[L]};
    if (t.suena) {
      FloatBuffer tb = t.t.duplicate(), fb = t.f.duplicate();
      for (int ch = 0; ch < 2; ch++) { tb.clear(); tb.position((SALE[p] * 2 + ch) * L); tb.get(y[ch]); }
      float[] E = new float[4 * B];
      fb.clear(); fb.position(SALE[p] * 4 * B); fb.get(E);
      double[][] re = new double[OCHO][N], im = new double[OCHO][N];
      for (int f0 = 0; f0 < DT; f0 += OCHO) {
        for (int k = 0; k < DF; k++) {
          int q = k * DT + f0;
          for (int g = 0; g < OCHO; g++, q++) { // conjugada, para invertir con la misma FFT
            double A = E[q], D = k > 0 ? E[B + q] : 0, U = E[2 * B + q], V = k > 0 ? E[3 * B + q] : 0;
            re[g][k] = A - V; im[g][k] = -(D + U);
            if (k > 0) { re[g][N - k] = A + V; im[g][N - k] = -(U - D); }
          }
        }
        for (int g = 0; g < OCHO; g++) {
          double[] R = re[g], I = im[g];
          R[DF] = I[DF] = 0;
          fft(R, I);
          int o = (f0 + g) * HOP - HOP * 3 / 2;
          for (int i = Math.max(0, -o), fin = Math.min(N, L - o); i < fin; i++) { double w = WIN[i] * R64 / (N * 1.5); y[0][o + i] += R[i] * w; y[1][o + i] -= I[i] * w; }
        }
      }
      for (float[] q : y) for (int i = 0; i < L; i++) q[i] = (float) (q[i] * des + med);
    }
    short[] sal = new short[t.sig - t.a];
    for (int ch = 0; ch < 2; ch++) {
      float[] q = y[ch];
      for (int j = 0; j < t.v; j++) { float u = (j + .5f) / t.v; q[j] = cola[ch][j] * (1 - u) + q[j] * u; }
      for (int j = 0; j < sal.length; j++) sal[j] = corta(q[j]);
      out[ch].position(t.a); out[ch].put(sal);
      cola[ch] = t.ultimo ? null : java.util.Arrays.copyOfRange(q, t.sig - t.a, L);
    }
  }

  // ---- Limpieza: en cada frecuencia, la pista que menos suena ahí baja, porque casi siempre es lo que se le ha colado de otra. Igual que en calidad.js ----
  static final int MH = N / 2;
  int limO = -MH, limResto;
  double[][][] limC; // por pista: lo que falta por sumar del cuadro anterior, izquierda y derecha

  void limpia(ShortBuffer[][] out, int fin, boolean ultimo) throws Parado {
    final int K = out.length;
    if (limC == null) limC = new double[K][2][MH];
    double[] seno = new double[N], pot = new double[K];
    for (int i = 0; i < N; i++) seno[i] = Math.sin(Math.PI * (i + .5) / N);
    double[][] re = new double[K][N], im = new double[K][N];
    short[] l = new short[N], r = new short[N];
    for (int c = 0; c < 2; c++) {
      short[] x = new short[1 << 16], y = new short[1 << 16];
      int[] s = new int[1 << 16];
      for (int a = limResto; a < fin; a += s.length) {
        int z = Math.min(s.length, fin - a);
        ShortBuffer m = (c == 0 ? izq : der).duplicate();
        m.position(a); m.get(x, 0, z);
        for (int i = 0; i < z; i++) s[i] = x[i];
        for (int p = 0; p < SALE.length; p++) { ShortBuffer b = out[p][c].duplicate(); b.position(a); b.get(y, 0, z); for (int i = 0; i < z; i++) s[i] -= y[i]; }
        for (int i = 0; i < z; i++) x[i] = redondea(s[i]);
        ShortBuffer b = out[K - 1][c].duplicate();
        b.position(a); b.put(x, 0, z);
      }
    }
    limResto = fin;
    for (; ultimo ? limO < n : limO + N <= fin; limO += MH) {
      mira();
      final int o = limO, k0 = Math.max(0, -o), k1 = Math.min(N, n - o);
      for (int p = 0; p < K; p++) {
        java.util.Arrays.fill(l, (short) 0); java.util.Arrays.fill(r, (short) 0);
        ShortBuffer a = out[p][0].duplicate(), b = out[p][1].duplicate();
        a.position(o + k0); a.get(l, k0, k1 - k0);
        b.position(o + k0); b.get(r, k0, k1 - k0);
        for (int i = 0; i < N; i++) { re[p][i] = l[i] * seno[i]; im[p][i] = r[i] * seno[i]; }
        fft(re[p], im[p]);
      }
      for (int k = 0; k <= MH; k++) {
        int m = (N - k) % N;
        double t = 1e-3;
        for (int p = 0; p < K; p++) { double[] R = re[p], I = im[p]; t += pot[p] = R[k] * R[k] + I[k] * I[k] + R[m] * R[m] + I[m] * I[m]; }
        for (int p = 0; p < K; p++) {
          double g = Math.sqrt(Math.sqrt(pot[p] / t)) / N;
          re[p][k] *= g; im[p][k] *= -g;
          if (m != k) { re[p][m] *= g; im[p][m] *= -g; }
        }
      }
      for (int p = 0; p < K; p++) {
        double[] R = re[p], I = im[p], cl = limC[p][0], cr = limC[p][1];
        fft(R, I);
        for (int i = 0; i < MH; i++) {
          l[i] = redondea(cl[i] + R[i] * seno[i]); r[i] = redondea(cr[i] - I[i] * seno[i]);
          cl[i] = R[MH + i] * seno[MH + i]; cr[i] = -I[MH + i] * seno[MH + i];
        }
        int z = Math.min(MH, n - o);
        if (z > k0) {
          ShortBuffer a = out[p][0].duplicate(), b = out[p][1].duplicate();
          a.position(o + k0); a.put(l, k0, z - k0);
          b.position(o + k0); b.put(r, k0, z - k0);
        }
      }
    }
  }

  static short redondea(double v) { return (short) Math.round(Math.max(-32767, Math.min(32767, v))); }

  /** Pasa un trozo por todas las etapas, soltando cada dato en cuanto nadie más lo necesita. */
  void etapas(OrtSession[] red, Map<String, OnnxTensor> ent, Map<String, OnnxTensor> sale, float p0, float dp) throws Exception {
    Map<String, OnnxTensor> v = new HashMap<>();
    try {
      for (int i = 0; i < red.length; i++) {
        mira();
        Map<String, OnnxTensor> e = new HashMap<>(), fija = new HashMap<>();
        for (String k : red[i].getInputNames()) e.put(k, ent.containsKey(k) ? ent.get(k) : v.get(k));
        java.util.Set<String> pide = new java.util.HashSet<>();
        for (String k : red[i].getOutputNames()) if (sale.containsKey(k)) fija.put(k, sale.get(k)); else pide.add(k);
        OrtSession.Result r = red[i].run(e, pide, fija);
        for (String k : pide) v.put(k, (OnnxTensor) r.get(k).get());
        for (String k : new java.util.ArrayList<>(v.keySet())) {
          boolean falta = false;
          for (int j = i + 1; j < red.length && !falta; j++) falta = red[j].getInputNames().contains(k);
          if (!falta) v.remove(k).close();
        }
        avance.va(p0 + dp * (i + 1) / (red.length + 1));
      }
    } finally { for (OnnxTensor t : v.values()) t.close(); }
  }

  // ---- Qué suena en cada pista ----
  static final int MEDIO = 22050, VENTANAS = 19, OIDO = 441662;

  static float alto(float[] v) { float m = 0; for (float x : v) m = Math.max(m, x); return m; }

  /** Lee un tramo de la mezcla (-1) o de una pista. */
  void tramo(List<ShortBuffer[]> todas, int p, float[] l, float[] r, int a) {
    if (p == -1) lee(l, r, a); else lee(todas.get(p)[0], todas.get(p)[1], l, r, a);
  }

  void oye() throws Exception {
    OrtEnvironment env = OrtEnvironment.getEnvironment();
    List<ShortBuffer[]> todas = new ArrayList<>();
    for (String p : PISTAS) todas.add(mapa(new File(carpeta, p + ".pcm"), n, false));
    StringBuilder j = new StringBuilder("{");
    // la red es pequeña: cunde más escuchar varios tramos a la vez, cada uno con un núcleo, que repartir cada tramo
    int manos = Math.max(1, Math.min(4, nucleos)), tramos = (n + VENTANAS * MEDIO - 1) / (VENTANAS * MEDIO);
    java.util.concurrent.ExecutorService obra = java.util.concurrent.Executors.newFixedThreadPool(manos);
    try (OrtSession s = abre(env, "instrumentos.onnx", 1)) {
      float ref = 0; // lo más alto de la mezcla
      for (int p0 = -1; p0 < PISTAS.length; p0++) {
        mira();
        final int p = p0;
        // primero el volumen, de medio en medio segundo; luego se escucha con el volumen igualado
        final float[] nivel = new float[(n + MEDIO - 1) / MEDIO], picos = new float[tramos];
        final String[] oido = new String[tramos];
        reparte(obra, manos, tramos, (q, l, r) -> {
          tramo(todas, p, l, r, q * VENTANAS * MEDIO);
          for (int k = 0, w = q * VENTANAS; k < VENTANAS && w < nivel.length; k++, w++) {
            double e = 0;
            for (int i = k * MEDIO; i < (k + 1) * MEDIO; i++) { e += l[i] * l[i] + r[i] * r[i]; picos[q] = Math.max(picos[q], Math.max(Math.abs(l[i]), Math.abs(r[i]))); }
            nivel[w] = (float) Math.sqrt(e / MEDIO / 2);
          }
        });
        final float pico = Math.max(1e-5f, alto(picos));
        if (p == -1) ref = alto(nivel);
        else if (alto(nivel) > ref * .02f) reparte(obra, manos, tramos, (q, l, r) -> {
          tramo(todas, p, l, r, q * VENTANAS * MEDIO);
          for (int i = 0; i < OIDO; i++) l[i] = (l[i] + r[i]) * .35f / pico;
          FloatBuffer xb = directo(OIDO);
          xb.put(l); xb.clear();
          StringBuilder cl = new StringBuilder();
          try (OnnxTensor tx = OnnxTensor.createTensor(env, xb, new long[]{OIDO}); OrtSession.Result o = s.run(Collections.singletonMap("x", tx))) {
            float[][] y = (float[][]) o.get(0).getValue();
            for (int k = 0, w = q * VENTANAS; k < VENTANAS && w < nivel.length; k++, w++) {
              cl.append(w > 0 ? ",[" : "[");
              for (int i = 0; i < y[k].length; i++) cl.append(i > 0 ? "," : "").append(Math.round(y[k][i] * 100));
              cl.append("]");
            }
          }
          oido[q] = cl.toString();
        });
        if (p > -1) j.append(",");
        j.append("\"").append(p == -1 ? "mezcla" : PISTAS[p]).append("\":{\"nivel\":[");
        for (int i = 0; i < nivel.length; i++) j.append(i > 0 ? "," : "").append(String.format(java.util.Locale.ROOT, "%.6f", nivel[i]));
        j.append("],\"oido\":[");
        for (String c : oido) if (c != null) j.append(c);
        j.append("]}");
      }
    } finally { obra.shutdownNow(); }
    try (java.io.FileOutputStream o = new java.io.FileOutputStream(new File(carpeta, "oido.json"))) { o.write(j.append("}").toString().getBytes("UTF-8")); }
  }

  interface Tramo { void haz(int q, float[] l, float[] r) throws Exception; }

  /** Hace todos los tramos entre varios hilos, cada uno con sus propias muestras, y espera a que acaben todos. */
  void reparte(java.util.concurrent.ExecutorService obra, int manos, int tramos, Tramo t) throws Exception {
    java.util.concurrent.atomic.AtomicInteger sig = new java.util.concurrent.atomic.AtomicInteger();
    List<Future<?>> van = new ArrayList<>();
    for (int m = 0; m < manos; m++) van.add(obra.submit(tarea(() -> {
      float[] l = new float[OIDO], r = new float[OIDO];
      for (int q; (q = sig.getAndIncrement()) < tramos; ) { mira(); t.haz(q, l, r); }
    })));
    Exception mal = null;
    for (Future<?> f : van) try { espera(f); } catch (Exception e) { mal = e; } // ninguno puede seguir usando la red cuando se cierre
    if (mal != null) throw mal;
  }

  // ---- Vientos: solo en los tramos donde suenan ----
  static final int VL = 245280, VM = 15360;

  /** Suma (o resta) una pista al resto. */
  void alResto(ShortBuffer[] resto, String pista, int signo) throws Exception {
    ShortBuffer[] x = mapa(new File(carpeta, pista + ".pcm"), n, false);
    short[] u = new short[1 << 16], v = new short[1 << 16];
    for (int c = 0; c < 2; c++) for (int a = 0; a < n; a += u.length) {
      int k = Math.min(u.length, n - a);
      resto[c].position(a); resto[c].get(u, 0, k);
      x[c].position(a); x[c].get(v, 0, k);
      for (int i = 0; i < k; i++) u[i] = (short) Math.max(-32767, Math.min(32767, u[i] + signo * v[i]));
      resto[c].position(a); resto[c].put(u, 0, k);
    }
  }

  /** Pasa al resto las pistas que no se quedan y, si hay tramos con vientos (principio y fin, en muestras), los saca de ahí. */
  void vientos(List<String> quedan, int[] tramos) throws Exception {
    abreEntrada();
    ShortBuffer[] resto = mapa(new File(carpeta, "resto.pcm"), n, true);
    for (String p : PISTAS) if (!p.equals("resto") && !quedan.contains(p)) alResto(resto, p, 1);
    if (tramos.length == 0) return;
    OrtEnvironment env = OrtEnvironment.getEnvironment();
    ShortBuffer[] out = mapa(new File(carpeta, "vientos.pcm"), n, true);
    long total = 0, hecho = 0;
    for (int i = 0; i < tramos.length; i += 2) total += tramos[i + 1] - tramos[i];
    FloatBuffer xb = directo(2 * VL), yb = directo(2 * VL), pb = directo(1);
    try (OrtSession s = abre(env, "vientos.onnx", mejorHilos > 0 ? mejorHilos : Math.min(4, nucleos));
         OnnxTensor tx = OnnxTensor.createTensor(env, xb, new long[]{2, VL}); OnnxTensor ty = OnnxTensor.createTensor(env, yb, new long[]{2, VL}); OnnxTensor tp = OnnxTensor.createTensor(env, pb, new long[]{})) {
      Map<String, OnnxTensor> ent = new HashMap<>();
      ent.put("x", tx);
      ent.put("pico", tp);
      float[] l = new float[VL], r = new float[VL], y = new float[VL];
      short[] sal = new short[VL];
      for (int i = 0; i < tramos.length; i += 2) {
        float pico = .02f;
        for (int a = tramos[i]; a < tramos[i + 1]; a += VL) { lee(resto[0], resto[1], l, r, a); for (int k = 0; k < VL && a + k < tramos[i + 1]; k++) pico = Math.max(pico, Math.max(Math.abs(l[k]), Math.abs(r[k]))); }
        pb.put(0, pico * 80);
        for (int a = tramos[i]; a < tramos[i + 1]; a += VL - 2 * VM) {
          mira();
          lee(resto[0], resto[1], l, r, a - VM);
          xb.clear(); xb.put(l); xb.put(r); xb.clear();
          s.run(ent, Collections.singletonMap("y", ty)).close();
          int c = Math.min(VL - 2 * VM, tramos[i + 1] - a);
          for (int ch = 0; ch < 2; ch++) {
            yb.clear(); yb.position(ch * VL); yb.get(y);
            for (int k = 0; k < c; k++) sal[k] = corta(y[VM + k] * Math.min(1f, Math.min(a + k - tramos[i], tramos[i + 1] - a - k) / 4410f)); // entra y sale sin chasquidos
            out[ch].position(a); out[ch].put(sal, 0, c);
          }
          hecho += c;
          avance.va(hecho / (float) total);
        }
      }
    }
    alResto(resto, "vientos", -1);
  }
}
