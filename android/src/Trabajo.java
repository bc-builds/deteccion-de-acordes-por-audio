package io.github.bcbuilds.acordes;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;
import android.util.Log;

/**
 * Le dice a Android que Mozart está trabajando, para que no lo pare al salir de la app ni al apagar la pantalla.
 * El trabajo lo hacen la página y Separador; esto solo mantiene la app despierta y enseña cómo va.
 */
public class Trabajo extends Service {
  static final int VA = 1, FIN = 2;
  static volatile boolean activo;
  private static String texto = "";
  private static int parte;
  private PowerManager.WakeLock vela;

  static NotificationManager avisos(Context c) { return (NotificationManager) c.getSystemService(NOTIFICATION_SERVICE); }

  @SuppressWarnings("deprecation")
  static Notification.Builder nota(Context c, String canal, String nombre, int importancia) {
    Notification.Builder b;
    if (Build.VERSION.SDK_INT >= 26) {
      avisos(c).createNotificationChannel(new NotificationChannel(canal, nombre, importancia));
      b = new Notification.Builder(c, canal);
    } else b = new Notification.Builder(c);
    Intent i = new Intent(c, MainActivity.class).setAction(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
    return b.setSmallIcon(icono(c)).setColor(0xffd63d28).setContentIntent(PendingIntent.getActivity(c, 0, i, PendingIntent.FLAG_IMMUTABLE));
  }

  // los APK se construyen sin generar la clase R
  static int icono(Context c) { return c.getResources().getIdentifier("aviso", "drawable", c.getPackageName()); }

  static Notification comoVa(Context c) {
    Notification.Builder b = nota(c, "trabajo", "Separando pistas", NotificationManager.IMPORTANCE_LOW)
        .setContentTitle("Mozart").setContentText(texto).setProgress(100, parte, parte <= 0).setOngoing(true).setOnlyAlertOnce(true);
    if (Build.VERSION.SDK_INT >= 31) b.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE);
    return b.build();
  }

  static synchronized void va(Context c, String t, int p) {
    if (activo && t.equals(texto) && p == parte) return;
    texto = t;
    parte = p;
    if (activo) { avisos(c).notify(VA, comoVa(c)); return; }
    // se empieza siempre con la app a la vista; si no se puede, el trabajo sigue igual mientras Android lo deje
    try { c.startService(new Intent(c, Trabajo.class)); activo = true; } catch (RuntimeException e) { Log.i("Mozart", "segundo plano: " + e); }
  }

  static synchronized void para(Context c) {
    activo = false;
    c.stopService(new Intent(c, Trabajo.class));
    avisos(c).cancel(VA);
  }

  static void avisa(Context c, String titulo, String t) {
    avisos(c).notify(FIN, nota(c, "fin", "Pistas listas", NotificationManager.IMPORTANCE_DEFAULT).setContentTitle(titulo).setContentText(t).setAutoCancel(true).build());
  }

  static void quitaAviso(Context c) { avisos(c).cancel(FIN); }

  @Override public int onStartCommand(Intent i, int f, int id) {
    synchronized (Trabajo.class) {
      if (!activo) { stopSelf(); return START_NOT_STICKY; }
      try {
        if (Build.VERSION.SDK_INT >= 29) startForeground(VA, comoVa(this), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC); else startForeground(VA, comoVa(this));
      } catch (RuntimeException e) { Log.i("Mozart", "segundo plano: " + e); }
    }
    if (vela == null) {
      vela = ((PowerManager) getSystemService(POWER_SERVICE)).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "mozart:pistas");
      vela.acquire(60 * 60 * 1000L);
    }
    return START_NOT_STICKY;
  }

  @Override public void onDestroy() {
    if (vela != null && vela.isHeld()) vela.release();
    super.onDestroy();
  }

  @Override public IBinder onBind(Intent i) { return null; }
}
