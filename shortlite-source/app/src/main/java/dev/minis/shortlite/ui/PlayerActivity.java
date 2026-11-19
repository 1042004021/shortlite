package dev.minis.shortlite.ui;

import android.app.Activity;
import android.net.Uri;
import android.os.Bundle;
import android.view.View;
import android.widget.ImageButton;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.annotation.Nullable;
import androidx.media3.common.MediaItem;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.datasource.DefaultHttpDataSource;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory;
import androidx.media3.ui.PlayerView;

import java.io.File;
import java.util.Map;

import dev.minis.shortlite.App;
import dev.minis.shortlite.Api;
import dev.minis.shortlite.R;
import dev.minis.shortlite.data.Prefetcher;

/** 单条播放：本地下载文件或网络视频（含游客校验），供历史与下载页复用。 */
@UnstableApi
public final class PlayerActivity extends Activity {

    public static final String EXTRA_VIDEO_ID = "videoId";
    public static final String EXTRA_PATH = "path";
    public static final String EXTRA_TITLE = "title";

    private PlayerView playerView;
    private ProgressBar buffering;
    private TextView errorView;
    private TextView titleView;
    private ExoPlayer player;
    private boolean released;

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_player);
        getWindow().setStatusBarColor(0xFF05070A);
        getWindow().setNavigationBarColor(0xFF05070A);

        playerView = findViewById(R.id.player);
        buffering = findViewById(R.id.buffering);
        errorView = findViewById(R.id.error);
        titleView = findViewById(R.id.title);

        String title = getIntent().getStringExtra(EXTRA_TITLE);
        if (title != null) titleView.setText(title);
        ImageButton back = findViewById(R.id.back);
        back.setOnClickListener(v -> finish());

        String path = getIntent().getStringExtra(EXTRA_PATH);
        int videoId = getIntent().getIntExtra(EXTRA_VIDEO_ID, 0);
        if (path != null && !path.isEmpty()) {
            File file = new File(path);
            if (!file.exists()) {
                showError("本地文件不存在");
                return;
            }
            play(Uri.fromFile(file), null);
        } else if (videoId > 0) {
            resolveNetwork(videoId);
        } else {
            showError("缺少播放参数");
        }
    }

    private void resolveNetwork(final int videoId) {
        showBuffering(true);
        App app = App.get(this);
        app.ensureSession((ok, message) -> {
            if (released) return;
            if (!ok) {
                showError(message);
                return;
            }
            app.prefetcher().request(videoId, this::handleResult);
        });
    }

    private void handleResult(Prefetcher.Result result) {
        if (released) return;
        if (!result.ok) {
            showError(result.message);
            return;
        }
        play(Uri.parse(result.url), result.headers);
    }

    private void play(Uri uri, Map<String, String> headers) {
        DefaultHttpDataSource.Factory http = new DefaultHttpDataSource.Factory()
                .setUserAgent(Api.USER_AGENT)
                .setConnectTimeoutMs(15000)
                .setReadTimeoutMs(15000)
                .setAllowCrossProtocolRedirects(false);
        if (headers != null) http.setDefaultRequestProperties(headers);
        player = new ExoPlayer.Builder(this)
                .setMediaSourceFactory(new DefaultMediaSourceFactory(http))
                .build();
        playerView.setPlayer(player);
        player.setRepeatMode(Player.REPEAT_MODE_ONE);
        player.addListener(new Player.Listener() {
            @Override
            public void onPlaybackStateChanged(int state) {
                if (state == Player.STATE_READY) showBuffering(false);
                else if (state == Player.STATE_BUFFERING) showBuffering(true);
            }

            @Override
            public void onPlayerError(PlaybackException error) {
                showBuffering(false);
                showError("播放失败");
            }
        });
        player.setMediaItem(MediaItem.fromUri(uri));
        player.prepare();
        player.setPlayWhenReady(true);
    }

    private void showBuffering(boolean show) {
        if (buffering != null) buffering.setVisibility(show ? View.VISIBLE : View.GONE);
    }

    private void showError(String message) {
        showBuffering(false);
        if (errorView == null) return;
        errorView.setText(message == null || message.isEmpty() ? "播放失败" : message);
        errorView.setVisibility(View.VISIBLE);
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (player != null) player.pause();
    }

    @Override
    protected void onDestroy() {
        released = true;
        if (player != null) {
            playerView.setPlayer(null);
            player.release();
            player = null;
        }
        super.onDestroy();
    }
}
