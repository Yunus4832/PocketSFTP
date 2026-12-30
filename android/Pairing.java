package dev.yunus.pocket;

import android.content.*;
import android.net.Uri;
import java.util.concurrent.*;

final class Pairing {
  // Serialize trust decisions across service restarts, including reads during a commit.
  private static final ExecutorService storage = Executors.newSingleThreadExecutor();

  static final class Request {
    final String fingerprint, peer;
    final CountDownLatch result = new CountDownLatch(1);
    boolean allowed;
    final long expires = android.os.SystemClock.elapsedRealtime() + 40_000;

    Request(String fingerprint, String peer) {
      this.fingerprint = fingerprint;
      this.peer = peer;
    }
  }

  private final SharedPreferences prefs;
  private final String scope;
  private final Runnable update;
  private Request pending;

  Pairing(Context context, Uri tree, Runnable update) {
    prefs = context.getSharedPreferences("trusted", 0);
    scope = tree.toString() + "|";
    this.update = update;
  }

  private boolean closed;

  synchronized Request current() {
    return pending;
  }

  synchronized boolean decide(Request request, boolean allow) {
    if (closed || request != pending || android.os.SystemClock.elapsedRealtime() >= request.expires)
      return false;
    request.allowed = allow;
    pending = null;
    request.result.countDown();
    update.run();
    return true;
  }

  void remember(Request request, String name, Runnable failed) {
    storage.execute(() -> {
      if (current() != request) {
        failed.run();
        return;
      }
      String key = scope + request.fingerprint;
      boolean saved = prefs.edit().putString(key, name.isEmpty() ? request.peer : name).commit();
      if (!decide(request, saved) || !saved) {
        // commit() updates the in-memory map even on disk failure. Undo late approvals too.
        prefs.edit().remove(key).commit();
        failed.run();
      }
    });
  }

  static void revoke(SharedPreferences prefs, String key, Runnable failed) {
    storage.execute(() -> {
      if (!prefs.edit().remove(key).commit())
        failed.run();
    });
  }

  // Called only after the SSH transport verified the signature.
  boolean authorize(String fingerprint, String peer) throws InterruptedException {
    boolean trusted;
    try {
      trusted = storage.submit(() -> prefs.contains(scope + fingerprint)).get();
    } catch (ExecutionException failed) {
      return false;
    }
    Request r = new Request(fingerprint, peer);
    synchronized (this) {
      if (closed)
        return false;
      if (trusted)
        return true;
      if (pending != null)
        return false;
      pending = r;
    }

    update.run();
    try {
      r.result.await(40, TimeUnit.SECONDS);
      synchronized (this) {
        return !closed && r.allowed;
      }
    } finally {
      synchronized (this) {
        if (pending == r) {
          pending = null;
          update.run();
        }
      }
    }
  }

  synchronized void close() {
    closed = true;
    if (pending != null)
      pending.result.countDown();
    pending = null;
  }
}
