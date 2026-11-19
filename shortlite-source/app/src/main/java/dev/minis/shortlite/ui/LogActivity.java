package dev.minis.shortlite.ui;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;

import java.util.List;

import dev.minis.shortlite.R;
import dev.minis.shortlite.data.AppLog;

/** 运行日志页：展示已脱敏的运行记录，支持复制、分享与清空。 */
public final class LogActivity extends AppCompatActivity {

    private static final long REFRESH_MS = 1000L;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private ScrollView scroll;
    private TextView text;
    private boolean resumed;

    private final Runnable refresh = new Runnable() {
        @Override
        public void run() {
            if (!resumed) return;
            render();
            handler.postDelayed(this, REFRESH_MS);
        }
    };

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_log);
        scroll = findViewById(R.id.scroll);
        text = findViewById(R.id.text);
        findViewById(R.id.back).setOnClickListener(v -> finish());
        findViewById(R.id.copy).setOnClickListener(v -> copyLogs(false));
        findViewById(R.id.share).setOnClickListener(v -> copyLogs(true));
        findViewById(R.id.clear).setOnClickListener(v -> confirmClear());
    }

    @Override
    protected void onResume() {
        super.onResume();
        resumed = true;
        handler.removeCallbacks(refresh);
        handler.post(refresh);
    }

    @Override
    protected void onPause() {
        resumed = false;
        handler.removeCallbacks(refresh);
        super.onPause();
    }

    private void render() {
        AppLog log = AppLog.get();
        if (log == null) return;
        List<String> lines = log.tail();
        StringBuilder sb = new StringBuilder();
        for (String line : lines) sb.append(line).append('\n');
        if (sb.length() == 0) sb.append("暂无日志。先刷几条视频，再回来看。\n");
        if (!sb.toString().contentEquals(text.getText())) {
            boolean atBottom = isAtBottom();
            text.setText(sb.toString());
            if (atBottom) scroll.post(() -> scroll.fullScroll(View.FOCUS_DOWN));
        }
    }

    private boolean isAtBottom() {
        View child = scroll.getChildAt(0);
        if (child == null) return true;
        return scroll.getScrollY() + scroll.getHeight() >= child.getHeight() - 8;
    }

    private void copyLogs(boolean share) {
        AppLog log = AppLog.get();
        String content = log == null ? "" : log.dump();
        if (content.isEmpty()) content = "暂无日志";
        ClipboardManager clipboard =
                (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (clipboard != null) {
            clipboard.setPrimaryClip(ClipData.newPlainText("ShortLite 日志", content));
        }
        if (share) {
            Intent intent = new Intent(Intent.ACTION_SEND);
            intent.setType("text/plain");
            intent.putExtra(Intent.EXTRA_SUBJECT, getString(R.string.log_title));
            intent.putExtra(Intent.EXTRA_TEXT, content);
            try {
                startActivity(Intent.createChooser(intent, getString(R.string.log_share)));
            } catch (Exception e) {
                Ui.toast(this, "没有可用的分享应用，日志已复制");
            }
            return;
        }
        Ui.toast(this, "日志已复制");
    }

    private void confirmClear() {
        new AlertDialog.Builder(this)
                .setTitle(R.string.log_clear)
                .setMessage("清空后无法恢复，确定要清空运行日志吗？")
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.delete, (dialog, which) -> {
                    AppLog log = AppLog.get();
                    if (log != null) log.clear();
                    render();
                    Ui.toast(this, "日志已清空");
                })
                .show();
    }
}
