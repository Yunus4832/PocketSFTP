package dev.yunus.pocket;

import android.app.*;
import android.content.*;
import android.net.*;
import android.os.*;
import java.io.*;
import java.net.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class Share extends Service {
  static final String UPDATE = "dev.yunus.pocket.UPDATE";

  // Published and read on the main thread. A stopped service leaves no credentials behind.
  static final class State {
    String address = "", password = "", fingerprint = "";
    boolean active, manage;
    Pairing pairing;
  }

  static State state = new State();
  static String error = "";

  // Ensure a quick stop/start finishes closing the old listener before rebinding.
  private static final ExecutorService lifecycle = Executors.newSingleThreadExecutor();
  private SftpServer server;
  private Tree tree;
  private volatile boolean stopped;
  private NetworkCallback monitor;
  private final Handler main = new Handler(Looper.getMainLooper());

  static String wifi(Context context) {
    ConnectivityManager cm = context.getSystemService(ConnectivityManager.class);
    for (Network n : cm.getAllNetworks()) {
      NetworkCapabilities caps = cm.getNetworkCapabilities(n);
      LinkProperties props = cm.getLinkProperties(n);
      if (caps == null || props == null || !caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI))
        continue;
      for (LinkAddress a : props.getLinkAddresses())
        if (a.getAddress() instanceof Inet4Address && a.getAddress().isSiteLocalAddress())
          return a.getAddress().getHostAddress();
    }
    return "";
  }

  private class NetworkCallback extends ConnectivityManager.NetworkCallback {
    private void check() {
      if (!stopped && !state.address.equals(wifi(Share.this))) {
        error = "Wi-Fi 地址已变化，请重新开启共享";
        stopSelf();
      }
    }

    @Override
    public void onLost(Network n) {
      main.post(this::check);
    }

    @Override
    public void onLinkPropertiesChanged(Network n, LinkProperties p) {
      main.post(this::check);
    }
  }

  private void update() {
    sendBroadcast(new Intent(UPDATE).setPackage(getPackageName()));
  }

  @Override
  public IBinder onBind(Intent intent) {
    return null;
  }

  @Override
  public int onStartCommand(Intent intent, int flags, int id) {
    if ("stop".equals(intent.getAction())) {
      stopSelf();
      return START_NOT_STICKY;
    }
    if (state.active)
      return START_NOT_STICKY;

    state = new State();
    state.active = true;
    state.manage = intent.getBooleanExtra("manage", false);
    error = "";
    state.address = wifi(this);

    NotificationManager nm = getSystemService(NotificationManager.class);
    nm.createNotificationChannel(
        new NotificationChannel("share", "文件共享", NotificationManager.IMPORTANCE_LOW));
    PendingIntent stop = PendingIntent.getService(
        this, 1, new Intent(this, Share.class).setAction("stop"), PendingIntent.FLAG_IMMUTABLE);
    startForeground(1,
        new Notification.Builder(this, "share")
            .setSmallIcon(android.R.drawable.stat_sys_upload)
            .setContentTitle("口袋 SFTP · 正在共享")
            .setContentText(state.address + " · 仅共享所选目录")
            .setContentIntent(PendingIntent.getActivity(
                this, 0, new Intent(this, Main.class), PendingIntent.FLAG_IMMUTABLE))
            .setOngoing(true)
            .addAction(new Notification.Action.Builder(null, "停止共享", stop).build())
            .build());

    if (state.address.isEmpty()) {
      error = "请先连接局域网 Wi-Fi";
      stopSelf();
      return START_NOT_STICKY;
    }

    monitor = new NetworkCallback();
    getSystemService(ConnectivityManager.class)
        .registerNetworkCallback(new NetworkRequest.Builder()
                                     .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                                     .build(),
            monitor);
    update();

    String ip = state.address;
    state.pairing = new Pairing(this, intent.getData(), this::update);
    boolean writable = state.manage;
    Pairing current = state.pairing;
    lifecycle.execute(() -> runServer(intent.getData(), ip, writable, current));
    return START_NOT_STICKY;
  }

  private void runServer(Uri uri, String ip, boolean writable, Pairing current) {
    if (stopped)
      return;

    String reason = "无法读取文件夹，请重新选择";
    try {
      tree = new Tree(getContentResolver(), uri, writable);
      tree.stat("/");

      reason = "无法启动 SFTP，请检查 Wi-Fi 和 8022 端口";
      server = new SftpServer(getApplicationContext(), ip, current, tree);
      if (stopped)
        return;
      if (!ip.equals(wifi(this)))
        throw new IOException("Wi-Fi changed");
      server.start();

      main.post(() -> {
        if (!stopped) {
          state.password = server.password;
          state.fingerprint = server.fingerprint;
          update();
        }
      });
    } catch (Exception | LinkageError ex) {
      android.util.Log.e("PocketSFTP", "Startup failed: " + ex.getClass().getName());
      String message = reason;
      main.post(() -> {
        if (!stopped) {
          error = message;
          stopSelf();
        }
      });
    }
  }

  @Override
  public void onDestroy() {
    stopped = true;
    if (monitor != null)
      getSystemService(ConnectivityManager.class).unregisterNetworkCallback(monitor);
    if (state.pairing != null)
      state.pairing.close();
    state = new State();

    lifecycle.execute(() -> {
      try {
        if (server != null)
          server.close();
      } catch (IOException ignored) {
      } finally {
        if (tree != null)
          tree.close();
      }
    });

    update();
    super.onDestroy();
  }
}
