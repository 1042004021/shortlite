package dev.minis.shortlite.ui;

import android.Manifest;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.core.content.ContextCompat;
import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.bumptech.glide.Glide;
import com.bumptech.glide.load.engine.DiskCacheStrategy;

import java.net.URI;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import dev.minis.shortlite.App;
import dev.minis.shortlite.Api;
import dev.minis.shortlite.R;
import dev.minis.shortlite.data.DownloadStore;
import dev.minis.shortlite.data.HistoryStore;
import dev.minis.shortlite.data.HlsDownloader;
import dev.minis.shortlite.model.VideoItem;

/** 我的：观看历史、下载管理、线路与缓存设置。 */
public final class MineFragment extends Fragment {

    private static final int REQUEST_EXPORT = 1001;

    private App app;
    private Api api;
    private HistoryAdapter historyAdapter;
    private RecyclerView historyList;
    private TextView historyEmpty;
    private LinearLayout downloadList;
    private TextView downloadEmpty;
    private LinearLayout settingsList;
    private TextView cacheDesc;
    private TextView lineDesc;

    private final Map<Integer, View> downloadViews = new HashMap<>();
    private DownloadStore.Task pendingExport;
    private boolean destroyed;

    private final DownloadStore.Listener downloadListener = () -> {
        if (!destroyed) renderDownloads();
    };
    private final HistoryStore.Listener historyListener = () -> {
        if (!destroyed) reloadHistory();
    };

    @Override
    public void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        app = App.get(requireContext());
        api = app.api();
    }

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        return inflater.inflate(R.layout.fragment_mine, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        destroyed = false;
        historyList = view.findViewById(R.id.history_list);
        historyEmpty = view.findViewById(R.id.history_empty);
        downloadList = view.findViewById(R.id.download_list);
        downloadEmpty = view.findViewById(R.id.download_empty);
        settingsList = view.findViewById(R.id.settings_list);

        historyAdapter = new HistoryAdapter(requireContext(), item -> openVideo(item.id,
                null, item.displayTitle()));
        historyList.setLayoutManager(new LinearLayoutManager(requireContext(),
                RecyclerView.HORIZONTAL, false));
        historyList.setAdapter(historyAdapter);

        view.findViewById(R.id.clear_history).setOnClickListener(v -> confirmClearHistory());
        buildSettings();

        app.downloads().addListener(downloadListener);
        app.history().addListener(historyListener);
        reloadHistory();
        renderDownloads();
        updateCacheSize();
        updateLineText();
    }

    private void buildSettings() {
        settingsList.removeAllViews();

        lineDesc = addSetting(R.drawable.ic_refresh, getString(R.string.line_setting),
                getString(R.string.line_setting_desc), this::showLineDialog);

        cacheDesc = addSetting(R.drawable.ic_trash, getString(R.string.cache_clean),
                getString(R.string.cache_clean_desc), this::confirmClearCache);

        addSetting(R.drawable.ic_check_circle, getString(R.string.api_usage),
                getString(R.string.api_usage_desc), this::showApiUsage);

        addSetting(R.drawable.ic_info, getString(R.string.about),
                getString(R.string.about_desc), this::showAbout);

        addSetting(R.drawable.ic_history, getString(R.string.log_entry),
                getString(R.string.log_entry_desc),
                () -> startActivity(new Intent(requireContext(), LogActivity.class)));
    }

    private TextView addSetting(int iconRes, String title, String desc, final Runnable action) {
        Context context = requireContext();
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(Ui.dp(context, 14), Ui.dp(context, 12),
                Ui.dp(context, 14), Ui.dp(context, 12));
        row.setBackgroundResource(android.R.drawable.list_selector_background);
        row.setClickable(true);
        row.setFocusable(true);
        Ui.pressScale(row);

        ImageView icon = new ImageView(context);
        LinearLayout.LayoutParams iconParams = new LinearLayout.LayoutParams(
                Ui.dp(context, 22), Ui.dp(context, 22));
        iconParams.rightMargin = Ui.dp(context, 12);
        icon.setLayoutParams(iconParams);
        icon.setImageResource(iconRes);
        icon.setColorFilter(Ui.color(context, R.color.ink_dim));
        row.addView(icon);

        LinearLayout texts = new LinearLayout(context);
        texts.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams textParams = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        texts.setLayoutParams(textParams);

        TextView titleView = new TextView(context);
        titleView.setText(title);
        titleView.setTextSize(14);
        titleView.setTextColor(Ui.color(context, R.color.ink));
        texts.addView(titleView);

        TextView descView = new TextView(context);
        descView.setText(desc);
        descView.setTextSize(11);
        descView.setTextColor(Ui.color(context, R.color.ink_faint));
        descView.setPadding(0, Ui.dp(context, 2), 0, 0);
        texts.addView(descView);
        row.addView(texts);

        TextView arrow = new TextView(context);
        arrow.setText("›");
        arrow.setTextSize(20);
        arrow.setTextColor(Ui.color(context, R.color.ink_faint));
        row.addView(arrow);

        row.setOnClickListener(v -> action.run());
        settingsList.addView(row);

        View divider = new View(context);
        divider.setBackgroundColor(Ui.color(context, R.color.line));
        LinearLayout.LayoutParams dividerParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 1);
        dividerParams.leftMargin = Ui.dp(context, 48);
        divider.setLayoutParams(dividerParams);
        settingsList.addView(divider);
        return descView;
    }

    private void reloadHistory() {
        app.io().submit(() -> {
            List<VideoItem> list = app.history().list();
            app.post(() -> {
                if (destroyed) return;
                historyAdapter.submit(list);
                historyEmpty.setVisibility(list.isEmpty() ? View.VISIBLE : View.GONE);
                historyList.setVisibility(list.isEmpty() ? View.GONE : View.VISIBLE);
            });
        });
    }

    private void confirmClearHistory() {
        new AlertDialog.Builder(requireContext())
                .setTitle(R.string.clear_history)
                .setMessage("清空后观看历史不可恢复，下载文件不受影响。")
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.delete, (dialog, which) -> app.history().clear())
                .show();
    }

    private void renderDownloads() {
        List<DownloadStore.Task> tasks = app.downloads().tasks();
        Context context = requireContext();
        boolean orderSame = downloadList.getChildCount() == tasks.size();
        if (orderSame) {
            for (int i = 0; i < tasks.size(); i++) {
                Object tag = downloadList.getChildAt(i).getTag();
                if (!(tag instanceof Integer) || (Integer) tag != tasks.get(i).videoId) {
                    orderSame = false;
                    break;
                }
            }
        }
        if (!orderSame) {
            downloadList.removeAllViews();
            downloadViews.clear();
            for (DownloadStore.Task task : tasks) {
                View item = LayoutInflater.from(context)
                        .inflate(R.layout.item_download, downloadList, false);
                item.setTag(task.videoId);
                downloadViews.put(task.videoId, item);
                downloadList.addView(item);
            }
        }
        for (DownloadStore.Task task : tasks) {
            View item = downloadViews.get(task.videoId);
            if (item != null) bindDownload(item, task);
        }
        boolean empty = tasks.isEmpty();
        downloadEmpty.setVisibility(empty ? View.VISIBLE : View.GONE);
        downloadList.setVisibility(empty ? View.GONE : View.VISIBLE);
    }

    private void bindDownload(View item, final DownloadStore.Task task) {
        ImageView cover = item.findViewById(R.id.cover);
        TextView title = item.findViewById(R.id.title);
        TextView meta = item.findViewById(R.id.meta);
        ProgressBar progress = item.findViewById(R.id.progress);
        ImageButton play = item.findViewById(R.id.play);
        ImageButton export = item.findViewById(R.id.export);
        ImageButton action = item.findViewById(R.id.action);

        title.setText(task.title);
        java.util.List<String> urls = new java.util.ArrayList<>();
        if (task.cover != null && !task.cover.isEmpty()) urls.add(task.cover);
        app.covers().load(cover, task.videoId, urls);

        boolean running = task.running();
        boolean done = DownloadStore.STATUS_DONE.equals(task.status);
        progress.setVisibility(running ? View.VISIBLE : View.GONE);
        progress.setProgress(task.progress);
        play.setVisibility(done ? View.VISIBLE : View.GONE);
        export.setVisibility(done ? View.VISIBLE : View.GONE);

        if (running) {
            meta.setText("下载中 " + task.progress + "%"
                    + (task.bytes > 0 ? " · " + HlsDownloader.humanSize(task.bytes) : ""));
        } else if (done) {
            meta.setText("已下载 · " + HlsDownloader.humanSize(task.bytes)
                    + (task.durationSec > 0 ? " · " + Ui.duration(task.durationSec) : ""));
        } else if (DownloadStore.STATUS_FAILED.equals(task.status)) {
            meta.setText("下载失败" + (task.error.isEmpty() ? "" : "：" + task.error));
        } else if (DownloadStore.STATUS_CANCELED.equals(task.status)) {
            meta.setText("已取消");
        } else {
            meta.setText("等待中");
        }

        play.setOnClickListener(v -> {
            if (done) openVideo(task.videoId, task.path, task.title);
        });
        export.setOnClickListener(v -> requestExport(task));
        action.setImageResource(running || done ? R.drawable.ic_trash : R.drawable.ic_refresh);
        action.setContentDescription(getString(running || done ? R.string.delete : R.string.retry));
        action.setOnClickListener(v -> {
            if (running) {
                app.downloads().remove(task.videoId);
            } else if (done) {
                app.downloads().remove(task.videoId);
            } else {
                VideoItem item2 = task.toVideoItem();
                if (item2 == null) {
                    Ui.toast(requireContext(), "缺少视频信息，请从播放页重新下载");
                } else {
                    app.downloads().enqueue(item2);
                }
            }
        });
    }

    private void requestExport(DownloadStore.Task task) {
        if (Build.VERSION.SDK_INT < 29
                && ContextCompat.checkSelfPermission(requireContext(),
                Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
            pendingExport = task;
            requestPermissions(new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE},
                    REQUEST_EXPORT);
            return;
        }
        doExport(task);
    }

    private void doExport(DownloadStore.Task task) {
        Ui.toast(requireContext(), "正在导出…");
        app.downloads().export(task, (ok, message) -> {
            if (destroyed) return;
            Ui.toast(requireContext(), ok ? getString(R.string.export_done) : message);
        });
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions,
                                           @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode != REQUEST_EXPORT) return;
        DownloadStore.Task task = pendingExport;
        pendingExport = null;
        if (task == null) return;
        if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
            doExport(task);
        } else {
            Ui.toast(requireContext(), getString(R.string.export_need_permission));
        }
    }

    private void openVideo(int videoId, String path, String title) {
        Intent intent = new Intent(requireContext(), PlayerActivity.class);
        intent.putExtra(PlayerActivity.EXTRA_VIDEO_ID, videoId);
        intent.putExtra(PlayerActivity.EXTRA_TITLE, title);
        if (path != null && !path.isEmpty()) intent.putExtra(PlayerActivity.EXTRA_PATH, path);
        startActivity(intent);
    }

    private void updateCacheSize() {
        app.io().submit(() -> {
            long size = app.cache().sizeBytes();
            app.post(() -> {
                if (destroyed || cacheDesc == null) return;
                cacheDesc.setText(size <= 0 ? getString(R.string.cache_clean_desc)
                        : "当前 " + HlsDownloader.humanSize(size) + "，点击清理");
            });
        });
    }

    private void confirmClearCache() {
        new AlertDialog.Builder(requireContext())
                .setTitle(R.string.cache_clean)
                .setMessage("将清理分类、列表第一页和封面缓存，下载文件不受影响。")
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.delete, (dialog, which) -> {
                    app.cache().clear();
                    app.prefetcher().clear();
                    app.covers().clear();
                    Glide.get(requireContext()).clearMemory();
                    final Context context = requireContext();
                    app.io().submit(() -> {
                        Glide.get(context).clearDiskCache();
                        app.post(() -> {
                            if (destroyed) return;
                            Ui.toast(context, getString(R.string.cache_cleared));
                            updateCacheSize();
                        });
                    });
                })
                .show();
    }

    private void updateLineText() {
        if (lineDesc == null) return;
        String base = api.base;
        String host = "";
        if (base != null && !base.isEmpty()) {
            try {
                URI uri = new URI(base);
                host = uri.getHost() == null ? "" : uri.getHost();
            } catch (Exception ignored) {
                host = "";
            }
        }
        lineDesc.setText(host.isEmpty()
                ? getString(R.string.line_setting_desc)
                : "当前线路：" + host);
    }

    private void showLineDialog() {
        Context context = requireContext();
        EditText input = new EditText(context);
        input.setSingleLine();
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        input.setHint("https://…");
        input.setText(api.base == null ? "" : api.base);
        LinearLayout wrapper = new LinearLayout(context);
        wrapper.setPadding(Ui.dp(context, 20), Ui.dp(context, 8),
                Ui.dp(context, 20), 0);
        wrapper.addView(input, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        new AlertDialog.Builder(context)
                .setTitle(R.string.line_setting)
                .setMessage("可填写自定义 HTTPS 线路，或自动发现。原版及其数据不受影响。")
                .setView(wrapper)
                .setNegativeButton(R.string.cancel, null)
                .setNeutralButton(R.string.auto_discover, (dialog, which) -> connectLine(""))
                .setPositiveButton(R.string.connect,
                        (dialog, which) -> connectLine(input.getText().toString().trim()))
                .show();
    }

    private void connectLine(final String base) {
        Ui.toast(requireContext(), "正在连接线路…");
        app.io().submit(() -> {
            String message;
            boolean ok;
            try {
                api.login(base);
                ok = true;
                message = "线路已连接";
            } catch (Exception e) {
                ok = false;
                message = e.getMessage();
                if (message == null || message.isEmpty() || message.length() > 120) {
                    message = "线路连接失败";
                }
            }
            final boolean resultOk = ok;
            final String resultMessage = message;
            app.post(() -> {
                if (destroyed) return;
                Ui.toast(requireContext(), resultMessage);
                updateLineText();
                if (resultOk) {
                    clearAllPageCaches();
                }
            });
        });
    }

    private void clearAllPageCaches() {
        app.cache().clear();
        app.prefetcher().clear();
        app.covers().clear();
        updateCacheSize();
    }

    private void showApiUsage() {
        new AlertDialog.Builder(requireContext())
                .setTitle(R.string.api_usage)
                .setMessage("接口清单共 218 条，本客户端仅使用短视频主链路 7 条：\n\n"
                        + "· /api/sys/live 线路探活\n"
                        + "· /api/user/traveler/{seed}/login 游客会话\n"
                        + "· /api/video/shortClassifyList 分类\n"
                        + "· /api/video/list 视频列表\n"
                        + "· /api/video/can/watch 观看校验\n"
                        + "· /api/v2/m3u8/play/signKey 与 play/time 播放签名\n"
                        + "· /api/m3u8/player/referer 媒体来源\n"
                        + "· /api/v2/m3u8/play 签名播放\n\n"
                        + "点赞、收藏、评论等接口未实测，本版本只展示已有统计，不发起写请求。")
                .setPositiveButton(R.string.ok, null)
                .show();
    }

    private void showAbout() {
        new AlertDialog.Builder(requireContext())
                .setTitle(R.string.about)
                .setMessage("短视频轻量版 v0.2\n\n"
                        + "播放器 Media3 ExoPlayer，图片 Glide，本地缓存与 HLS 下载均在应用内完成。\n\n"
                        + "本应用不包含内容版权，请在授权范围内学习和测试。")
                .setPositiveButton(R.string.ok, null)
                .show();
    }

    @Override
    public void onDestroyView() {
        destroyed = true;
        app.downloads().removeListener(downloadListener);
        app.history().removeListener(historyListener);
        super.onDestroyView();
    }
}
