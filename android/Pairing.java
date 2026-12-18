package dev.yunus.pocket;

import android.content.*;
import android.net.Uri;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

final class Pairing {
    static final class Request {
        final String fingerprint, peer;
        final CountDownLatch result = new CountDownLatch(1);
        boolean allowed;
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

    synchronized boolean decide(Request request, boolean allow, boolean remember, String name) {
        if (closed || request != pending)
            return false;
        boolean saved = !allow || !remember
            || prefs.edit()
                   .putString(scope + request.fingerprint, name.isEmpty() ? request.peer : name)
                   .commit();
        request.allowed = allow && saved;
        pending = null;
        request.result.countDown();
        update.run();
        return saved;
    }

    // Called only after the SSH transport verified the signature.
    boolean authorize(String fingerprint, String peer) throws InterruptedException {
        Request r = new Request(fingerprint, peer);
        synchronized (this) {
            if (closed)
                return false;
            if (prefs.contains(scope + fingerprint))
                return true;
            if (pending != null)
                return false;
            pending = r;
        }
        update.run();
        try {
            boolean answered = r.result.await(40, TimeUnit.SECONDS);
            synchronized (this) {
                return answered && !closed && r.allowed;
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
