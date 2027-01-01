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
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

/**
 * Separa las pistas con código nativo. Hace lo mismo que pistas/worker.js (Spleeter) y pistas/calidad.js (Demucs),
 * pero lee y escribe en disco: así una canción entera no tiene que caber en memoria.
 * Entrada y salidas: muestras de 16 bits, primero todo el canal izquierdo y luego todo el derecho.
 */
class Separador {
  interface Avance { void va(float p); }
  static class Parado extends Exception { }

  static final int N = 4096, HOP = 1024, NN = N / 2 + 1;
  static final double[] COS = new double[N / 2], SIN = new double[N / 2];
  static final float[] WIN = new float[N];
  static final int[] REV = new int[N];
  static {
    for (int i = 0; i < N; i++) {
      WIN[i] = (float) (.5 - .5 * Math.cos(2 * Math.PI * i / N));
      REV[i] = REV[i >> 1] >> 1 | ((i & 1) != 0 ? N >> 1 : 0);
      if (i < N / 2) { COS[i] = Math.cos(2 * Math.PI * i / N); SIN[i] = -Math.sin(2 * Math.PI * i / N); }
    }
  }

  final File modelos, carpeta;
  final int hilos;
  final Avance avance;
  volatile boolean para;
  final double[] re = new double[N], im = new double[N];
  int n;
  ShortBuffer izq, der;

  Separador(File modelos, File carpeta, int hilos, Avance avance) {
    this.modelos = modelos;
    this.carpeta = carpeta;
    this.hilos = hilos;
    this.avance = avance;
  }

  static void fft(double[] re, double[] im) {
    for (int i = 0; i < N; i++) {
      int j = REV[i];
      if (i < j) { double t = re[i]; re[i] = re[j]; re[j] = t; t = im[i]; im[i] = im[j]; im[j] = t; }
    }
    for (int h = 1; h < N; h <<= 1) {
      int st = N / 2 / h;
      for (int k = 0; k < h; k++) {
        double wr = COS[k * st], wi = SIN[k * st];
        for (int a = k; a < N; a += 2 * h) {
          int b = a + h;
          double xr = re[b] * wr - im[b] * wi, xi = re[b] * wi + im[b] * wr;
          re[b] = re[a] - xr; im[b] = im[a] - xi; re[a] += xr; im[a] += xi;
        }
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

  OrtSession abre(OrtEnvironment env, String modelo) throws Exception {
    try (OrtSession.SessionOptions o = new OrtSession.SessionOptions()) {
      o.setIntraOpNumThreads(hilos);
      o.setInterOpNumThreads(1);
      // sin reservas de memoria de más: cada operación devuelve lo que usa
      o.setCPUArenaAllocator(false);
      o.setMemoryPatternOptimization(false);
      return env.createSession(new File(modelos, modelo).getPath(), o);
    }
  }

  void mira() throws Parado { if (para) throw new Parado(); }

  void separa(boolean calidad) throws Exception {
    File e = new File(carpeta, "entrada.pcm");
    n = (int) (e.length() / 4);
    ShortBuffer[] m = mapa(e, n, false);
    izq = m[0];
    der = m[1];
    if (calidad) demucs(); else spleeter();
  }

  // ---- Spleeter: cuatro redes que estiman el espectro de cada pista ----
  void spleeter() throws Exception {
    final int T = 512, F = 1024, frames = (n + HOP - 1) / HOP + 3; // el cuadro f empieza en (f-3)*HOP
    final String[] P = {"voz", "bateria", "bajo", "resto"};
    OrtEnvironment env = OrtEnvironment.getEnvironment();
    OrtSession[] red = new OrtSession[4];
    try {
      for (int p = 0; p < 4; p++) { red[p] = abre(env, P[p] + ".onnx"); mira(); }
      float[][] ola = new float[6][N], est = new float[4][2 * T * F], z = new float[4][T * NN];
      float[] x = new float[2 * T * F], l = new float[T * HOP + N], r = new float[T * HOP + N];
      FloatBuffer xb = directo(2 * T * F), yb = directo(2 * T * F);
      short[] sl = new short[HOP], sr = new short[HOP];
      ShortBuffer[][] out = new ShortBuffer[3][];
      for (int p = 0; p < 3; p++) out[p] = mapa(new File(carpeta, P[p] + ".pcm"), n, true);
      try (OnnxTensor tx = OnnxTensor.createTensor(env, xb, new long[]{1, 2, T, F}); OnnxTensor ty = OnnxTensor.createTensor(env, yb, new long[]{1, 2, T, F})) {
        for (int s = 0; s < frames; s += T) {
          mira();
          int c = Math.min(T, frames - s);
          lee(l, r, (s - 3) * HOP);
          java.util.Arrays.fill(x, 0);
          float pico = 0;
          for (int f = 0; f < c; f++) {
            int o = f * HOP;
            for (int i = 0; i < N; i++) { re[i] = l[o + i] * WIN[i]; im[i] = r[o + i] * WIN[i]; }
            fft(re, im);
            for (int k = 0, q = f * NN; k < NN; k++, q++) {
              int m = (N - k) % N; // separa los dos canales de una sola FFT
              float a = z[0][q] = (float) (re[k] + re[m]) / 2, d = z[1][q] = (float) (im[k] - im[m]) / 2;
              float e = z[2][q] = (float) (im[k] + im[m]) / 2, g = z[3][q] = (float) (re[m] - re[k]) / 2;
              if (k < F) {
                float u = x[f * F + k] = (float) Math.sqrt(a * a + d * d), v = x[T * F + f * F + k] = (float) Math.sqrt(e * e + g * g);
                pico = Math.max(pico, Math.max(u, v));
              }
            }
          }
          boolean suena = pico > .05f;
          if (suena) {
            xb.clear(); xb.put(x); xb.clear();
            for (int p = 0; p < 4; p++) {
              mira();
              red[p].run(Collections.singletonMap("x", tx), Collections.singletonMap("mascara", ty)).close();
              yb.clear(); yb.get(est[p]); yb.clear();
              avance.va((s + c * (p + 1) / 5f) / frames);
            }
            // máscaras proporcionales a la energía estimada de cada pista (siempre suman 1)
            for (int i = 0; i < 2 * T * F; i++) {
              float A = est[0][i] * est[0][i], B = est[1][i] * est[1][i], C = est[2][i] * est[2][i], S = A + B + C + est[3][i] * est[3][i] + 1e-9f;
              est[0][i] = A / S; est[1][i] = B / S; est[2][i] = C / S;
            }
          }
          for (int p = 0; p < 3; p++) {
            float[] ol = ola[p * 2], or = ola[p * 2 + 1], m = est[p];
            for (int f = 0; f < c; f++) {
              if (suena) {
                int ml = f * F, mr = T * F + f * F;
                float al = 0, ar = 0;
                for (int k = F - 128; k < F; k++) { al += m[ml + k] / 128; ar += m[mr + k] / 128; } // por encima de 11 kHz
                for (int k = 0, q = f * NN; k < NN; k++, q++) {
                  float gl = k < F ? m[ml + k] : al, gr = k < F ? m[mr + k] : ar, a = z[0][q] * gl, b = z[1][q] * gl, u = z[2][q] * gr, v = z[3][q] * gr;
                  re[k] = a - v; im[k] = -(b + u); // conjugada, para invertir con la misma FFT
                  if (k > 0 && k < N / 2) { re[N - k] = a + v; im[N - k] = -(u - b); }
                }
                fft(re, im);
                for (int i = 0; i < N; i++) { double w = WIN[i] / (N * 1.5); ol[i] += re[i] * w; or[i] -= im[i] * w; }
              }
              int o = (s + f - 3) * HOP, k0 = Math.max(0, -o), k1 = Math.min(HOP, n - o);
              if (k1 > k0) {
                for (int i = k0; i < k1; i++) { sl[i] = corta(ol[i]); sr[i] = corta(or[i]); }
                out[p][0].position(o + k0); out[p][0].put(sl, k0, k1 - k0);
                out[p][1].position(o + k0); out[p][1].put(sr, k0, k1 - k0);
              }
              System.arraycopy(ol, HOP, ol, 0, N - HOP); java.util.Arrays.fill(ol, N - HOP, N, 0);
              System.arraycopy(or, HOP, or, 0, N - HOP); java.util.Arrays.fill(or, N - HOP, N, 0);
            }
          }
          avance.va(Math.min(1f, (s + c) / (float) frames));
        }
      }
    } finally { for (OrtSession s : red) if (s != null) s.close(); }
  }

  /** Lee muestras desde la posición a; fuera de la canción hay silencio. */
  void lee(float[] l, float[] r, int a) {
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

  void demucs() throws Exception {
    final String[] P = {"voz", "bateria", "bajo", "guitarra", "piano"};
    final int[] SALE = {3, 0, 1, 4, 5}; // el resto es la mezcla menos estas
    final int B = DF * DT;
    final double R64 = Math.sqrt(N);
    OrtEnvironment env = OrtEnvironment.getEnvironment();
    OrtSession[] red = new OrtSession[ETAPAS];
    try {
      for (int i = 0; i < ETAPAS; i++) { red[i] = abre(env, String.format(java.util.Locale.ROOT, "demucs-%02d.onnx", i)); mira(); }
      double med = 0, des = 0;
      float[] l = new float[L], r = new float[L];
      for (int a = 0; a < n; a += L) { lee(l, r, a); for (int i = 0; i < L; i++) med += (l[i] + r[i]) / 2; }
      med /= n;
      for (int a = 0; a < n; a += L) { lee(l, r, a); for (int i = 0, k = Math.min(L, n - a); i < k; i++) { double v = (l[i] + r[i]) / 2 - med; des += v * v; } }
      des = Math.sqrt(des / n) + 1e-6;
      ShortBuffer[][] out = new ShortBuffer[P.length][];
      for (int p = 0; p < P.length; p++) out[p] = mapa(new File(carpeta, P[p] + ".pcm"), n, true);
      FloatBuffer mix = directo(2 * L), esp = directo(4 * B), fb = directo(6 * 4 * B), tb = directo(6 * 2 * L);
      float[] x = new float[2 * L], e = new float[4 * B], E = new float[4 * B];
      float[][][] cola = new float[P.length][2][];
      short[] sal = new short[L];
      Map<String, OnnxTensor> ent = new HashMap<>(), sale = new HashMap<>();
      try {
        ent.put("mix", OnnxTensor.createTensor(env, mix, new long[]{1, 2, L}));
        ent.put("esp", OnnxTensor.createTensor(env, esp, new long[]{1, 4, DF, DT}));
        sale.put("f", OnnxTensor.createTensor(env, fb, new long[]{1, 6, 4, DF, DT}));
        sale.put("t", OnnxTensor.createTensor(env, tb, new long[]{1, 6, 2, L}));
        int a = 0, antes = 0;
        while (true) {
          mira();
          // el último trozo acaba justo al final, para que la red tenga música a la que agarrarse
          boolean ultimo = a + L >= n;
          int sig = ultimo ? n : Math.min(a + L - SOLAPE, n - L), v = a > 0 ? antes + L - a : 0, c = Math.min(L, n - a);
          lee(l, r, a);
          float pico = 0;
          for (int i = 0; i < L; i++) {
            pico = Math.max(pico, Math.max(Math.abs(l[i]), Math.abs(r[i])));
            x[i] = i < c ? (float) ((l[i] - med) / des) : 0; x[L + i] = i < c ? (float) ((r[i] - med) / des) : 0;
          }
          boolean suena = pico >= .0005f;
          if (suena) {
            for (int f = 0; f < DT; f++) {
              int o = f * HOP - HOP * 3 / 2;
              for (int i = 0; i < N; i++) { int j = refleja(o + i); double w = WIN[i] / R64; re[i] = x[j] * w; im[i] = x[L + j] * w; }
              fft(re, im);
              for (int k = 0; k < DF; k++) {
                int m = (N - k) % N, q = k * DT + f;
                e[q] = (float) (re[k] + re[m]) / 2; e[B + q] = (float) (im[k] - im[m]) / 2; e[2 * B + q] = (float) (im[k] + im[m]) / 2; e[3 * B + q] = (float) (re[m] - re[k]) / 2;
              }
            }
            mix.clear(); mix.put(x); mix.clear();
            esp.clear(); esp.put(e); esp.clear();
            etapas(red, ent, sale, a / (float) n, (sig - a) / (float) n);
          }
          for (int p = 0; p < P.length; p++) {
            float[][] y = {new float[L], new float[L]};
            if (suena) {
              for (int ch = 0; ch < 2; ch++) { tb.clear(); tb.position((SALE[p] * 2 + ch) * L); tb.get(y[ch]); }
              fb.clear(); fb.position(SALE[p] * 4 * B); fb.get(E);
              for (int f = 0; f < DT; f++) {
                re[DF] = im[DF] = 0;
                for (int k = 0; k < DF; k++) {
                  int q = k * DT + f;
                  double A = E[q], D = k > 0 ? E[B + q] : 0, U = E[2 * B + q], V = k > 0 ? E[3 * B + q] : 0;
                  re[k] = A - V; im[k] = -(D + U);
                  if (k > 0) { re[N - k] = A + V; im[N - k] = -(U - D); }
                }
                fft(re, im);
                int o = f * HOP - HOP * 3 / 2;
                for (int i = Math.max(0, -o), fin = Math.min(N, L - o); i < fin; i++) { double w = WIN[i] * R64 / (N * 1.5); y[0][o + i] += re[i] * w; y[1][o + i] -= im[i] * w; }
              }
              for (float[] q : y) for (int i = 0; i < L; i++) q[i] = (float) (q[i] * des + med);
            }
            for (int ch = 0; ch < 2; ch++) {
              float[] q = y[ch];
              for (int j = 0; j < v; j++) { float t = (j + .5f) / v; q[j] = cola[p][ch][j] * (1 - t) + q[j] * t; }
              for (int j = 0; j < sig - a; j++) sal[j] = corta(q[j]);
              out[p][ch].position(a); out[p][ch].put(sal, 0, sig - a);
              cola[p][ch] = ultimo ? null : java.util.Arrays.copyOfRange(q, sig - a, L);
            }
          }
          avance.va(Math.min(1f, sig / (float) n));
          if (ultimo) break;
          antes = a;
          a = sig;
        }
      } finally {
        for (OnnxTensor t : ent.values()) t.close();
        for (OnnxTensor t : sale.values()) t.close();
      }
    } finally { for (OrtSession s : red) if (s != null) s.close(); }
  }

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
}
