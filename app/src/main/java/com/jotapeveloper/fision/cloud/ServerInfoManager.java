package com.jotapeveloper.fision.cloud;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import java.util.concurrent.CopyOnWriteArrayList;

import retrofit2.Call;
import retrofit2.Callback;
import retrofit2.Response;

/**
 * Cache and refresh facade for GET /server/info. Most fields only change
 * across server reboots; the free VRAM changes all the time, so it is
 * refreshed when Settings opens and when the song list comes to the front
 * (never polled: each request runs nvidia-smi on the server). The fields are
 * stored in SharedPreferences. Any UI that depends on the GPU flag
 * (Settings row, Import warning, submitted config_json) reads it from here.
 *
 * A listener bus notifies the toolbar/import/settings as soon as a fresh
 * fetch lands so screens can enable their controls without polling.
 */
public class ServerInfoManager {

    private static final String TAG = "ServerInfoManager";

    private static final String PREFS = "fision_server_info";
    private static final String KEY_LOADED  = "loaded";
    private static final String KEY_GPU     = "gpu";
    private static final String KEY_NAME    = "gpu_name";
    private static final String KEY_VRAM_MB = "vram_total_mb";
    private static final String KEY_DRIVER  = "driver";
    private static final String KEY_VERSION = "version";
    private static final String KEY_VRAM_FREE_MB = "vram_free_mb";
    private static final String KEY_VRAM_MIN_MB  = "vram_min_mb";

    public interface Listener { void onServerInfoChanged(); }

    private static ServerInfoManager INSTANCE;
    public static synchronized ServerInfoManager get(Context ctx) {
        if (INSTANCE == null) INSTANCE = new ServerInfoManager(ctx.getApplicationContext());
        return INSTANCE;
    }

    private final Context appCtx;
    private final SharedPreferences prefs;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final CopyOnWriteArrayList<Listener> listeners = new CopyOnWriteArrayList<>();
    private volatile boolean inFlight = false;

    private ServerInfoManager(Context ctx) {
        this.appCtx = ctx;
        this.prefs  = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public void addListener(Listener l)    { listeners.add(l); }
    public void removeListener(Listener l) { listeners.remove(l); }

    private void notifyChanged() {
        main.post(() -> {
            for (Listener l : listeners) {
                try { l.onServerInfoChanged(); }
                catch (Throwable t) { Log.w(TAG, "listener threw", t); }
            }
        });
    }

    /** True when a successful fetch has been persisted at least once. */
    public boolean isLoaded()   { return prefs.getBoolean(KEY_LOADED, false); }
    public boolean hasGpu()     { return prefs.getBoolean(KEY_GPU, false); }
    public String  getGpuName() { return prefs.getString(KEY_NAME, ""); }
    public int     getVramMb()  { return prefs.getInt(KEY_VRAM_MB, 0); }
    public String  getDriver()  { return prefs.getString(KEY_DRIVER, ""); }
    /** Server version string reported by /server/info (e.g. "1.1.0"). Returns
     *  null when the server did not report it (pre-1.1.0). */
    public String  getVersion() {
        String v = prefs.getString(KEY_VERSION, null);
        return (v == null || v.isEmpty()) ? null : v;
    }

    /** Server MAJOR versions whose HTTP API this client speaks (JSON keys and
     *  states). Server 3.0.0 changed only its command line, not the API. */
    public static final int MIN_SUPPORTED_MAJOR = 2;
    public static final int MAX_SUPPORTED_MAJOR = 3;

    /** Supported range for display, e.g. "2.x–3.x". */
    public static String supportedRangeLabel() {
        return MIN_SUPPORTED_MAJOR == MAX_SUPPORTED_MAJOR
                ? MIN_SUPPORTED_MAJOR + ".x"
                : MIN_SUPPORTED_MAJOR + ".x–" + MAX_SUPPORTED_MAJOR + ".x";
    }

    /** The server reported a MAJOR version outside the supported range: app
     *  or server needs an update. False when the version is unknown or
     *  unreadable. */
    public boolean isIncompatible() {
        String v = getVersion();
        if (v == null) return false;
        try {
            int major = Integer.parseInt(v.trim().split("\\.")[0]);
            return major < MIN_SUPPORTED_MAJOR || major > MAX_SUPPORTED_MAJOR;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    /** True when the reported server version is at least major.minor.patch.
     *  False when the version is unknown or unreadable. */
    public boolean isAtLeast(int major, int minor, int patch) {
        String v = getVersion();
        if (v == null) return false;
        String[] parts = v.trim().split("[.\\-+]");
        int[] want = {major, minor, patch};
        try {
            for (int i = 0; i < 3; i++) {
                int have = i < parts.length ? Integer.parseInt(parts[i]) : 0;
                if (have != want[i]) return have > want[i];
            }
            return true;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    /** The server separates the trombone on its own (server 3.2.0). */
    public boolean supportsTrombone() { return isAtLeast(3, 2, 0); }

    /** The server separates bowed strings on their own (server 3.3.0). */
    public boolean supportsStrings() { return isAtLeast(3, 3, 0); }

    /** Free VRAM at the last fetch, in MB; -1 when unknown (server before 1.4.0). */
    public int getVramFreeMb() { return prefs.getInt(KEY_VRAM_FREE_MB, -1); }
    /** Minimum free VRAM the server needs for a GPU job, in MB; -1 when unknown. */
    public int getVramMinMb()  { return prefs.getInt(KEY_VRAM_MIN_MB, -1); }

    /** The server has a GPU but, at the last fetch, less free VRAM than its
     *  own minimum: GPU jobs would wait or fail. False when unknown. */
    public boolean isVramLow() {
        int free = getVramFreeMb(), min = getVramMinMb();
        return isLoaded() && hasGpu() && free >= 0 && min > 0 && free < min;
    }

    /** Wipes the cache on logout / server switch so the next session refetches. */
    public void clear() {
        prefs.edit().clear().apply();
        notifyChanged();
    }

    /** Fires a GET /server/info in the background. When it lands, the fields
     *  are persisted and every listener is notified on the main thread. */
    public void refresh() { refresh(null); }

    public void refresh(Runnable onDone) {
        if (inFlight) return;
        FisionApi api = ApiClient.get(appCtx).api();
        if (api == null) {
            if (onDone != null) main.post(onDone);
            return;
        }
        inFlight = true;
        api.getServerInfo().enqueue(new Callback<ServerInfoResponse>() {
            @Override public void onResponse(Call<ServerInfoResponse> c,
                                             Response<ServerInfoResponse> r) {
                inFlight = false;
                if (r.isSuccessful() && r.body() != null) {
                    ServerInfoResponse info = r.body();
                    prefs.edit()
                            .putBoolean(KEY_LOADED, true)
                            .putBoolean(KEY_GPU, info.gpu)
                            .putString(KEY_NAME, info.gpuName == null ? "" : info.gpuName)
                            .putInt(KEY_VRAM_MB, info.vramTotalMb)
                            .putString(KEY_DRIVER, info.driver == null ? "" : info.driver)
                            .putString(KEY_VERSION, info.version == null ? "" : info.version)
                            .putInt(KEY_VRAM_FREE_MB, info.vramFreeMb == null ? -1 : info.vramFreeMb)
                            .putInt(KEY_VRAM_MIN_MB, info.vramMinMb == null ? -1 : info.vramMinMb)
                            .apply();
                    notifyChanged();
                } else {
                    Log.w(TAG, "getServerInfo HTTP " + r.code());
                }
                if (onDone != null) main.post(onDone);
            }
            @Override public void onFailure(Call<ServerInfoResponse> c, Throwable t) {
                inFlight = false;
                Log.w(TAG, "getServerInfo network failure", t);
                if (onDone != null) main.post(onDone);
            }
        });
    }
}
