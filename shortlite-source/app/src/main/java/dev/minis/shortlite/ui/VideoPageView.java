package dev.minis.shortlite.ui;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.AttributeSet;
import android.view.GestureDetector;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.annotation.Nullable;
import androidx.media3.common.MediaItem;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.datasource.DefaultHttpDataSource;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.hls.HlsMediaSource;
import androidx.media3.ui.PlayerView;

import com.bumptech.glide.Glide;
import com.bumptech.glide.load.engine.DiskCacheStrategy;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Locale;
import java.util.Map;

import dev.minis.shortlite.App;
import dev.minis.shortlite.Api;
import dev.minis.shortlite.R;
import dev.minis.shortlite.data.AppLog;
import dev.minis.shortlite.data.DownloadStore;
import dev.minis.shortlite.data.Prefetcher;
import dev.minis.shortlite.model.VideoItem;

/**
 * 单页全屏播放器：ExoPlayer + 信息浮层 + 单击暂停/长按 2 倍速 + 进度条。
 * 播放地址来自 Prefetcher（不落盘），相邻页由 ViewPager2 预绑定。
 */
@UnstableApi
public final class VideoPageView extends FrameLayout {

    public interface Host {
        void onDownload(VideoItem item);

        void onWatch(VideoItem item);
    }

    private PlayerView playerView;
    private ImageView cover;
    private ProgressBar buffering;
    private ImageView centerIcon;
    private TextView playError;
    private TextView authorView;
    private TextView titleView;
    private TextView tagsView;
    private TextView statsView;
    private TextView downloadLabel;
    private ImageButton downloadButton;
    private View progressTrack;
    private View progressValue;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            updateProgress();
            handler.postDelayed(this, 500);
        }
    };

    private ExoPlayer player;
    private DefaultHttpDataSource.Factory httpFactory;
    private boolean usedCachedUrl, retriedFresh, diagnosing;
    private String preparedUrl = "";
    private VideoItem item;
    private Host host;
    private boolean active;
    private boolean muted;
    private boolean longPressed;
    private boolean prepared;
    private Map<String, String> preparedHeaders;
    private boolean tickerRunning;

    public VideoPageView(Context context) {
        super(context);
        init(context);
    }

    public VideoPageView(Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        init(context);
    }

    public VideoPageView(Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        init(context);
    }

    private void init(Context context) {
        LayoutInflater.from(context).inflate(R.layout.item_video_page, this, true);
        playerView = findViewById(R.id.player);
        cover = findViewById(R.id.cover);
        buffering = findViewById(R.id.buffering);
        centerIcon = findViewById(R.id.center_icon);
        playError = findViewById(R.id.play_error);
        authorView = findViewById(R.id.author);
        titleView = findViewById(R.id.video_title);
        tagsView = findViewById(R.id.tags);
        statsView = findViewById(R.id.stats);
        downloadLabel = findViewById(R.id.download_label);
        downloadButton = findViewById(R.id.download);
        progressTrack = findViewById(R.id.progress_track);
        progressValue = findViewById(R.id.progress_value);

        playerView.setClickable(false);
        setBackgroundColor(0xFF05070A);

        final GestureDetector gestures = new GestureDetector(context,
                new GestureDetector.SimpleOnGestureListener() {
                    @Override
                    public boolean onSingleTapConfirmed(MotionEvent e) {
                        togglePlay();
                        return true;
                    }

                    @Override
                    public void onLongPress(MotionEvent e) {
                        longPressed = true;
                        if (player != null) {
                            player.setPlaybackSpeed(2f);
                            showCenterIcon(R.drawable.ic_play, R.string.speed_2x);
                        }
                    }

                    @Override
                    public boolean onDown(MotionEvent e) {
                        return true;
                    }
                });
        setOnTouchListener((v, event) -> {
            gestures.onTouchEvent(event);
            if (event.getActionMasked() == MotionEvent.ACTION_UP
                    || event.getActionMasked() == MotionEvent.ACTION_CANCEL) {
                if (longPressed) {
                    longPressed = false;
                    if (player != null) player.setPlaybackSpeed(1f);
                    hideCenterIcon();
                }
            }
            return false;
        });

        playError.setOnClickListener(v -> {
            playError.setVisibility(GONE);
            prepared = false;
            resolveAndPrepare();
        });
        downloadButton.setOnClickListener(v -> {
            if (host != null && item != null) host.onDownload(item);
        });
    }

    public void setHost(Host host) {
        this.host = host;
    }

    public VideoItem item() {
        return item;
    }

    public void bind(VideoItem video, boolean isActive, boolean isMuted) {
        this.item = video;
        this.active = isActive;
        this.muted = isMuted;
        this.prepared = false;
        this.preparedHeaders = null;
        this.usedCachedUrl = false;
        this.retriedFresh = false;
        this.diagnosing = false;
        this.preparedUrl = "";
        hideCenterIcon();
        playError.setVisibility(GONE);
        if (video == null) return;

        authorView.setText(video.displayAuthor());
        titleView.setText(video.displayTitle());
        tagsView.setText(video.tagsText());
        tagsView.setVisibility(video.tagsText().isEmpty() ? GONE : VISIBLE);
        statsView.setText(String.format(Locale.US, "%s 播放 · %s 赞 · %s 评论",
                Ui.count(video.playCount), Ui.count(video.likeCount), Ui.count(video.commentCount)));

        AppLog.i("播放页", "绑定 id=" + video.id + " 标题长度=" + video.title.length()
                + " 激活=" + isActive + " 封面=" + (video.coverUrl().isEmpty() ? "缺省" : "有"));
        cover.setVisibility(VISIBLE);
        cover.setAlpha(1f);
        App.get(getContext()).covers().load(cover, video);

        cover.animate().cancel();
        Ui.fadeInUp(findViewById(R.id.info), 60);
        updateDownloadState();
        if (isActive) {
            resolveAndPrepare();
        } else {
            // 预绑定页只显示封面，不创建 MediaSource、不 prepare。
            showBuffering(false);
        }

        if (isActive && host != null) host.onWatch(video);
        if (player != null) player.setPlayWhenReady(isActive);
    }

    public void setActive(boolean isActive) {
        active = isActive;
        if (player != null) {
            player.setPlayWhenReady(isActive);
            if (!isActive) player.setPlaybackSpeed(1f);
        }
        if (isActive) {
            if (item != null && !prepared) resolveAndPrepare();
            if (host != null && item != null) host.onWatch(item);
        }
    }

    public void setMuted(boolean isMuted) {
        muted = isMuted;
        if (player != null) player.setVolume(isMuted ? 0f : 1f);
    }

    private void resolveAndPrepare() {
        if (item == null) return;
        final VideoItem target = item;
        Prefetcher.Result cached = App.get(getContext()).prefetcher().cached(target.id);
        if (cached != null) {
            AppLog.i("播放页", "使用已缓存播放地址 id=" + target.id);
            prepare(cached, true);
            return;
        }
        AppLog.i("播放页", "等待播放地址 id=" + target.id);
        showBuffering(true);
        App.get(getContext()).prefetcher().requestNow(target.id, result -> {
            if (item != target || !active) return;
            if (!result.ok) {
                AppLog.w("播放页", "获取播放地址失败 id=" + target.id + " 原因=" + result.message);
                showBuffering(false);
                showError(result.message);
                return;
            }
            prepare(result, false);
        });
    }

    private void prepare(Prefetcher.Result result, boolean fromCache) {
        if (item == null || result == null || result.url == null || result.url.isEmpty()) return;
        ensurePlayer(result.headers);
        if (player == null) return;
        prepared = true;
        preparedHeaders = result.headers;
        usedCachedUrl = fromCache;
        preparedUrl = result.url;
        diagnosing = false;
        AppLog.i("播放页", "开始载入 HLS id=" + item.id + " 来源=" + (fromCache ? "缓存签名" : "新签名")
                + " 媒体源=HlsMediaSource 地址主机=" + AppLog.sanitize(result.url));
        showBuffering(true);
        playError.setVisibility(GONE);
        MediaItem mediaItem = new MediaItem.Builder()
                .setUri(result.url)
                .setMimeType(androidx.media3.common.MimeTypes.APPLICATION_M3U8)
                .build();
        player.setMediaSource(new HlsMediaSource.Factory(httpFactory).createMediaSource(mediaItem));
        player.prepare();
        player.setPlayWhenReady(active);
    }

    private void ensurePlayer(Map<String, String> headers) {
        if (player != null) return;
        httpFactory = new DefaultHttpDataSource.Factory()
                .setUserAgent(Api.USER_AGENT)
                .setConnectTimeoutMs(15000)
                .setReadTimeoutMs(15000)
                .setAllowCrossProtocolRedirects(false)
                .setDefaultRequestProperties(headers == null
                        ? new java.util.HashMap<>() : headers);
        player = new ExoPlayer.Builder(getContext()).build();
        playerView.setPlayer(player);
        player.setRepeatMode(Player.REPEAT_MODE_ONE);
        player.setVolume(muted ? 0f : 1f);
        player.addListener(new Player.Listener() {
            @Override
            public void onPlaybackStateChanged(int state) {
                AppLog.i("播放器", "状态=" + stateName(state) + " id=" + (item == null ? 0 : item.id));
                if (state == Player.STATE_READY) {
                    showBuffering(false);
                    if (cover.getVisibility() == VISIBLE) {
                        cover.animate().alpha(0f).setDuration(220).withEndAction(() -> {
                            if (cover != null) cover.setVisibility(GONE);
                        }).start();
                    }
                } else if (state == Player.STATE_BUFFERING) {
                    showBuffering(true);
                }
            }

            @Override
            public void onIsLoadingChanged(boolean isLoading) {
                if (isLoading) showBuffering(true);
            }

            @Override
            public void onPlayerError(PlaybackException error) {
                showBuffering(false);
                AppLog.e("播放器", "播放失败 id=" + (item == null ? 0 : item.id)
                        + " code=" + error.getErrorCodeName(), error);
                if (item != null && usedCachedUrl && !retriedFresh) {
                    // 缓存签名可能已过期：作废后只重新签名一次。
                    retriedFresh = true;
                    AppLog.w("播放器", "缓存签名播放失败，重新签名一次 id=" + item.id);
                    App.get(getContext()).prefetcher().invalidate(item.id);
                    prepared = false;
                    resolveAndPrepare();
                    return;
                }
                showError(getContext().getString(R.string.play_failed)
                        + "（" + error.getErrorCodeName() + "）");
                if (item != null && !diagnosing) {
                    diagnosing = true;
                    diagnose(item.id);
                }
            }
        });
        startTicker();
    }

    private void startTicker() {
        if (tickerRunning) return;
        tickerRunning = true;
        handler.post(ticker);
    }

    private void stopTicker() {
        tickerRunning = false;
        handler.removeCallbacks(ticker);
    }

    private void updateProgress() {
        if (player == null || item == null) return;
        long duration = player.getDuration();
        long position = player.getCurrentPosition();
        float ratio = duration > 0 ? Math.min(1f, Math.max(0f, position / (float) duration)) : 0f;
        int width = progressTrack.getWidth();
        if (width <= 0) return;
        ViewGroup.LayoutParams params = progressValue.getLayoutParams();
        int next = (int) (width * ratio);
        if (params.width != next) {
            params.width = next;
            progressValue.setLayoutParams(params);
        }
        if (active && position > 0 && position / 1000 > 2 && host != null) {
            // 观看进度只用于本地历史刷新，节流由 ticker 保证。
            host.onWatch(item);
        }
    }

    private void togglePlay() {
        if (player == null) return;
        if (player.isPlaying()) {
            player.pause();
            showCenterIcon(R.drawable.ic_play, R.string.pause);
        } else {
            if (!prepared) resolveAndPrepare();
            player.setPlayWhenReady(true);
            player.play();
            showCenterIcon(R.drawable.ic_pause, R.string.resume);
        }
    }

    private void showCenterIcon(int resId, int descriptionRes) {
        centerIcon.setImageResource(resId);
        centerIcon.setContentDescription(getContext().getString(descriptionRes));
        centerIcon.setVisibility(VISIBLE);
        Ui.popIn(centerIcon);
        handler.removeCallbacks(hideIconRunnable);
        handler.postDelayed(hideIconRunnable, 620);
    }

    private final Runnable hideIconRunnable = this::hideCenterIcon;

    private void hideCenterIcon() {
        if (centerIcon == null) return;
        centerIcon.animate().alpha(0f).setDuration(160).withEndAction(() -> {
            if (centerIcon != null) {
                centerIcon.setVisibility(GONE);
                centerIcon.setAlpha(1f);
            }
        }).start();
    }

    private void showBuffering(boolean show) {
        if (buffering != null) buffering.setVisibility(show ? VISIBLE : GONE);
    }

    private void showError(String message) {
        if (playError == null) return;
        playError.setText(message == null || message.isEmpty()
                ? getContext().getString(R.string.play_failed) : message);
        playError.setVisibility(VISIBLE);
    }

    public void updateDownloadState() {
        if (item == null || downloadLabel == null) return;
        DownloadStore.Task task = App.get(getContext()).downloads().find(item.id);
        if (task == null) {
            downloadLabel.setText(R.string.download);
        } else if (DownloadStore.STATUS_DONE.equals(task.status)) {
            downloadLabel.setText(R.string.download_done);
        } else if (task.running()) {
            downloadLabel.setText(task.progress + "%");
        } else if (DownloadStore.STATUS_FAILED.equals(task.status)) {
            downloadLabel.setText(R.string.retry);
        } else {
            downloadLabel.setText(R.string.download);
        }
    }

    public void release() {
        stopTicker();
        handler.removeCallbacks(hideIconRunnable);
        if (player != null) {
            playerView.setPlayer(null);
            player.release();
            player = null;
        }
        prepared = false;
        preparedHeaders = null;
        preparedUrl = "";
        usedCachedUrl = false;
        retriedFresh = false;
        item = null;
    }

    @Override
    protected void onDetachedFromWindow() {
        stopTicker();
        super.onDetachedFromWindow();
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (player != null) startTicker();
    }

    /** 播放失败时仅诊断一次：HTTP 状态、Content-Type、响应开头，用于区分线路/签名/内容问题。 */
    private void diagnose(final int videoId) {
        final String url = lastPreparedUrl();
        final Map<String, String> headers = preparedHeaders;
        App.get(getContext()).io().submit(() -> {
            HttpURLConnection connection = null;
            InputStream input = null;
            try {
                connection = (HttpURLConnection) new URL(url).openConnection();
                connection.setInstanceFollowRedirects(false);
                connection.setConnectTimeout(8000);
                connection.setReadTimeout(8000);
                connection.setUseCaches(false);
                if (headers != null) {
                    for (Map.Entry<String, String> entry : headers.entrySet()) {
                        if (entry.getKey() == null || entry.getValue() == null) continue;
                        connection.setRequestProperty(entry.getKey(), entry.getValue());
                    }
                }
                int code = connection.getResponseCode();
                String type = connection.getContentType();
                input = code >= 400 ? connection.getErrorStream() : connection.getInputStream();
                StringBuilder head = new StringBuilder();
                if (input != null) {
                    byte[] buffer = new byte[48];
                    int count = input.read(buffer);
                    if (count > 0) {
                        head.append(new String(buffer, 0, count, java.nio.charset.StandardCharsets.UTF_8));
                    }
                }
                String snippet = AppLog.sanitize(head.toString()).replaceAll("\\s+", " ").trim();
                AppLog.w("播放器", "媒体诊断 id=" + videoId + " HTTP=" + code
                        + " 类型=" + type + " 开头=" + snippet
                        + " 是M3U8=" + snippet.startsWith("#EXTM3U"));
            } catch (Exception e) {
                AppLog.w("播放器", "媒体诊断失败 id=" + videoId + "："
                        + e.getClass().getSimpleName());
            } finally {
                if (input != null) {
                    try { input.close(); } catch (Exception ignored) { }
                }
                if (connection != null) connection.disconnect();
            }
        });
    }

    private String lastPreparedUrl() {
        return preparedUrl == null ? "" : preparedUrl;
    }

    private static String stateName(int state) {
        switch (state) {
            case Player.STATE_IDLE: return "IDLE";
            case Player.STATE_BUFFERING: return "BUFFERING";
            case Player.STATE_READY: return "READY";
            case Player.STATE_ENDED: return "ENDED";
            default: return String.valueOf(state);
        }
    }
}
