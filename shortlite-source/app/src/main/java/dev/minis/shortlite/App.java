package dev.minis.shortlite;

import android.app.Application;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import dev.minis.shortlite.data.AppLog;
import dev.minis.shortlite.data.CacheStore;
import dev.minis.shortlite.data.CoverLoader;
import dev.minis.shortlite.data.DownloadStore;
import dev.minis.shortlite.data.FeedMemory;
import dev.minis.shortlite.data.HistoryStore;
import dev.minis.shortlite.data.Prefetcher;

/** 进程级单例：Api、缓存、预取、历史、下载只创建一次。 */
public final class App extends Application {

    public interface Ready {
        void onReady(boolean ok, String message);
    }

    public interface Work {
        void run() throws Exception;
    }

    private static App instance;

    private Api api;
    private CacheStore cache;
    private Prefetcher prefetcher;
    private HistoryStore history;
    private FeedMemory feedMemory;
    private DownloadStore downloads;
    private CoverLoader covers;
    private ExecutorService io;
    private Handler main;

    @Override
    public void onCreate() {
        super.onCreate();
        instance = this;
        AppLog.init(this);
        AppLog.i("App", "启动，SDK=" + android.os.Build.VERSION.SDK_INT
                + " 设备=" + android.os.Build.MANUFACTURER + " " + android.os.Build.MODEL);
        main = new Handler(Looper.getMainLooper());
        io = Executors.newFixedThreadPool(3);
        api = new Api(this);
        cache = new CacheStore(this);
        prefetcher = new Prefetcher(api);
        covers = new CoverLoader(this, api);
        history = new HistoryStore(this);
        feedMemory = new FeedMemory(this);
        downloads = new DownloadStore(this, api);
        io.submit(() -> {
            history.ensureLoaded();
            feedMemory.ensureLoaded();
        });
    }

    public static App get(Context context) {
        if (instance == null) {
            Context app = context.getApplicationContext();
            if (app instanceof App) instance = (App) app;
        }
        return instance;
    }

    public Api api() {
        return api;
    }

    public CacheStore cache() {
        return cache;
    }

    public Prefetcher prefetcher() {
        return prefetcher;
    }

    public HistoryStore history() {
        return history;
    }

    public FeedMemory feedMemory() {
        return feedMemory;
    }

    public DownloadStore downloads() {
        return downloads;
    }

    public CoverLoader covers() {
        return covers;
    }

    public ExecutorService io() {
        return io;
    }

    public void post(Runnable runnable) {
        main.post(runnable);
    }

    private final Object sessionGate = new Object();
    private boolean sessionPending;
    private final java.util.List<Ready> sessionWaiters = new java.util.ArrayList<>();

    /**
     * 首次进入或换线路后建立游客会话；已有会话直接返回。
     * 同一时刻只允许一个登录请求，其余调用等待同一结果（single-flight）。
     */
    public void ensureSession(final Ready ready) {
        if (hasSession()) {
            if (ready != null) main.post(() -> ready.onReady(true, ""));
            return;
        }
        synchronized (sessionGate) {
            if (hasSession()) {
                if (ready != null) main.post(() -> ready.onReady(true, ""));
                return;
            }
            if (ready != null) sessionWaiters.add(ready);
            if (sessionPending) return;
            sessionPending = true;
        }
        AppLog.i("会话", "检查会话：无有效凭据，开始登录请求");
        io.submit(() -> {
            boolean ok = true;
            String message = "";
            try {
                api.login("");
            } catch (Exception e) {
                ok = false;
                message = e.getMessage();
                if (message == null || message.isEmpty() || message.length() > 160) {
                    message = "游客会话建立失败（" + e.getClass().getSimpleName() + "）";
                }
            }
            final boolean resultOk = ok;
            final String resultMessage = message;
            if (resultOk) {
                AppLog.i("会话", "登录成功，复用给所有等待方");
            } else {
                AppLog.e("会话", "游客会话建立失败", new IllegalStateException(resultMessage));
            }
            java.util.List<Ready> waiters;
            synchronized (sessionGate) {
                sessionPending = false;
                waiters = new java.util.ArrayList<>(sessionWaiters);
                sessionWaiters.clear();
            }
            if (!waiters.isEmpty()) {
                main.post(() -> {
                    for (Ready waiter : waiters) waiter.onReady(resultOk, resultMessage);
                });
            }
        });
    }

    private boolean hasSession() {
        return api.base != null && !api.base.isEmpty()
                && api.token != null && !api.token.isEmpty();
    }
}
