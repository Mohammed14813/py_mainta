package com.mikrolink.app.net;

import android.os.Handler;
import android.os.Looper;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Single shared connection. All network work runs on one background thread; callbacks on the main thread. */
public final class ConnectionManager {
    public interface Callback<T> {
        void onSuccess(T result);
        void onError(RouterOsException error);
    }

    private static final int CONNECT_TIMEOUT_MS = 8_000;
    private static ConnectionManager instance;

    public static synchronized ConnectionManager get() {
        if (instance == null) instance = new ConnectionManager();
        return instance;
    }

    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private RouterOsClient client = new RouterOsClient();
    private SessionManager.Params params;     // used for the one automatic reconnect
    private RouterSnapshot lastSnapshot;

    private ConnectionManager() { }

    public synchronized SessionManager.Params getParams() { return params; }
    public synchronized RouterSnapshot getLastSnapshot() { return lastSnapshot; }
    public synchronized boolean hasSession() { return params != null; }

    /** Connect + authenticate + read the device identity. */
    public void connect(final SessionManager.Params p, final Callback<RouterSnapshot> cb) {
        executor.execute(() -> {
            try {
                openAndLogin(p);
                RouterSnapshot s = readSnapshot();
                synchronized (this) { params = p; lastSnapshot = s; }
                post(cb, s, null);
            } catch (RouterOsException e) {
                client.close();
                post(cb, null, e);
            }
        });
    }

    /** Reads fresh data. If the link dropped, reconnects once automatically. */
    public void fetchSnapshot(final Callback<RouterSnapshot> cb) {
        executor.execute(() -> {
            try {
                RouterSnapshot s;
                try {
                    if (!client.isConnected()) throw new RouterOsException.Connection(
                            RouterOsException.Connection.Kind.OTHER, "closed", null);
                    s = readSnapshot();
                } catch (RouterOsException.Connection dropped) {
                    SessionManager.Params p = getParams();
                    if (p == null) throw dropped;
                    openAndLogin(p);          // single automatic retry
                    s = readSnapshot();
                }
                synchronized (this) { lastSnapshot = s; }
                post(cb, s, null);
            } catch (RouterOsException e) {
                post(cb, null, e);
            }
        });
    }

    public void disconnect() {
        synchronized (this) { params = null; lastSnapshot = null; }
        executor.execute(() -> client.close());
    }

    private void openAndLogin(SessionManager.Params p) throws RouterOsException {
        client.close();
        client = new RouterOsClient();
        client.connect(p.host, p.port, p.tls, p.trustAll, CONNECT_TIMEOUT_MS);
        client.login(p.username, p.password);   // password is never logged
    }

    private RouterSnapshot readSnapshot() throws RouterOsException {
        RouterSnapshot s = new RouterSnapshot();

        List<Map<String, String>> id = client.execute("/system/identity/print");
        if (!id.isEmpty()) s.identity = id.get(0).get("name");

        List<Map<String, String>> res = client.execute("/system/resource/print");
        if (!res.isEmpty()) {
            Map<String, String> r = res.get(0);
            s.version = r.get("version");
            s.boardName = r.get("board-name");
            s.uptime = r.get("uptime");
            s.cpuLoad = parseInt(r.get("cpu-load"));
            s.freeMemory = parseLong(r.get("free-memory"));
            s.totalMemory = parseLong(r.get("total-memory"));
        }

        try {
            List<Map<String, String>> active = client.execute("/ip/hotspot/active/print", "=.proplist=user");
            s.connectedUsers = active.size();
            s.activeBoxes = computeActiveBoxes(active);
        } catch (RouterOsException.Trap t) {
            // Hotspot package/service not present on this router: report honestly, do not invent numbers.
            s.hotspotAvailable = false;
        }
        return s;
    }

    /**
     * "Active boxes" = number of distinct hotspot user profiles that have at least one connected user now.
     * Kept in one place so the definition can be changed later.
     */
    private int computeActiveBoxes(List<Map<String, String>> active) throws RouterOsException {
        if (active.isEmpty()) return 0;
        Map<String, String> profileByUser = new HashMap<>();
        for (Map<String, String> u : client.execute("/ip/hotspot/user/print", "=.proplist=name,profile")) {
            String name = u.get("name");
            if (name != null) profileByUser.put(name, u.get("profile"));
        }
        Set<String> profiles = new HashSet<>();
        for (Map<String, String> a : active) {
            String profile = profileByUser.get(a.get("user"));
            if (profile != null) profiles.add(profile);
        }
        return profiles.size();
    }

    private static Integer parseInt(String v) {
        try { return v == null ? null : Integer.valueOf(v.trim()); } catch (NumberFormatException e) { return null; }
    }
    private static Long parseLong(String v) {
        try { return v == null ? null : Long.valueOf(v.trim()); } catch (NumberFormatException e) { return null; }
    }

    private <T> void post(final Callback<T> cb, final T ok, final RouterOsException err) {
        main.post(() -> { if (err != null) cb.onError(err); else cb.onSuccess(ok); });
    }
}
