package dev.minis.shortlite.ui;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.RecyclerView;
import androidx.viewpager2.widget.ViewPager2;

import org.json.JSONObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import dev.minis.shortlite.App;
import dev.minis.shortlite.Api;
import dev.minis.shortlite.MainActivity;
import dev.minis.shortlite.R;
import dev.minis.shortlite.data.AppLog;
import dev.minis.shortlite.data.DownloadStore;
import dev.minis.shortlite.data.FeedMemory;
import dev.minis.shortlite.model.VideoItem;

/** 竖向无限流：首屏缓存秒开，滑到后段自动分页并预取播放地址。 */
public final class FeedFragment extends Fragment implements VideoPageView.Host,
        DownloadStore.Listener {

    private static final String ARG_LOAD_TYPE = "loadType";
    private static final String ARG_CLASSIFY = "classifyId";
    private static final String ARG_TITLE = "title";
    private static final String ARG_START_ID = "startVideoId";

    public static FeedFragment newInstance(int loadType, String classifyId, String title,
                                           int startVideoId) {
        FeedFragment fragment = new FeedFragment();
        Bundle args = new Bundle();
        args.putInt(ARG_LOAD_TYPE, loadType);
        args.putString(ARG_CLASSIFY, classifyId == null ? "" : classifyId);
        args.putString(ARG_TITLE, title == null ? "" : title);
        args.putInt(ARG_START_ID, startVideoId);
        fragment.setArguments(args);
        return fragment;
    }

    private App app;
    private Api api;
    private FeedAdapter adapter;
    private FeedMemory memory;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final Runnable saveTask = this::saveState;
    private final Set<Integer> knownIds = new HashSet<>();

    private ViewPager2 pager;
    private ProgressBar loading;
    private View errorPanel;
    private TextView errorText;
    private TextView emptyView;
    private TextView titleView;
    private ImageButton muteButton;

    private int loadType = 3;
    private String classifyId = "";
    private String categoryTitle = "推荐";
    private String feedKey = "";
    private int startVideoId;

    private int page = 1;
    private int generation;
    private boolean loadingPage;
    private boolean ended;
    private boolean destroyed;
    private boolean muted;
    private int currentPosition;
    private int lastWatchId;
    private long lastWatchAt;
    private long loadMoreFailedAt;
    private int emptyRounds;

    @Override
    public void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Bundle args = getArguments();
        if (args != null) {
            loadType = args.getInt(ARG_LOAD_TYPE, 3);
            classifyId = args.getString(ARG_CLASSIFY, "");
            categoryTitle = args.getString(ARG_TITLE, "");
            startVideoId = args.getInt(ARG_START_ID, 0);
        }
        app = App.get(requireContext());
        api = app.api();
        memory = app.feedMemory();
        feedKey = loadType + "|" + classifyId;
        SharedPreferences prefs = requireContext()
                .getSharedPreferences("shortlite_ui", Context.MODE_PRIVATE);
        muted = prefs.getBoolean("muted", false);
    }

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        return inflater.inflate(R.layout.fragment_feed, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        pager = view.findViewById(R.id.pager);
        loading = view.findViewById(R.id.loading);
        errorPanel = view.findViewById(R.id.error_panel);
        errorText = view.findViewById(R.id.error_text);
        emptyView = view.findViewById(R.id.empty);
        titleView = view.findViewById(R.id.title);
        muteButton = view.findViewById(R.id.mute);

        titleView.setText(categoryTitle.isEmpty() ? getString(R.string.tab_feed) : categoryTitle);

        adapter = new FeedAdapter(requireContext(), this);
        adapter.setMuted(muted);
        pager.setOrientation(ViewPager2.ORIENTATION_VERTICAL);
        pager.setOffscreenPageLimit(1);
        pager.setAdapter(adapter);
        if (pager.getChildAt(0) instanceof RecyclerView) {
            adapter.attach((RecyclerView) pager.getChildAt(0));
        }
        pager.registerOnPageChangeCallback(new ViewPager2.OnPageChangeCallback() {
            @Override
            public void onPageSelected(int position) {
                currentPosition = position;
                adapter.setActivePosition(position);
                app.prefetcher().prefetch(adapter.items(), position, 2);
                if (position >= adapter.getItemCount() - 4) loadMore();
                scheduleSave();
            }

            @Override
            public void onPageScrollStateChanged(int state) {
                if (state == ViewPager2.SCROLL_STATE_IDLE) {
                    adapter.setActivePosition(pager.getCurrentItem());
                }
            }
        });

        view.findViewById(R.id.back).setOnClickListener(v -> {
            if (getActivity() instanceof MainActivity) {
                ((MainActivity) getActivity()).closeFeed();
            }
        });
        if (categoryTitle.isEmpty()) {
            // 底部“推荐”Tab 是根页面，不显示返回键。
            view.findViewById(R.id.back).setVisibility(View.GONE);
        }
        view.findViewById(R.id.retry).setOnClickListener(v -> load(true));
        updateMuteIcon();
        muteButton.setOnClickListener(v -> {
            muted = !muted;
            adapter.setMuted(muted);
            updateMuteIcon();
            requireContext().getSharedPreferences("shortlite_ui", Context.MODE_PRIVATE)
                    .edit().putBoolean("muted", muted).apply();
        });

        app.downloads().addListener(this);
        load(true);
    }

    private void updateMuteIcon() {
        if (muteButton == null) return;
        muteButton.setImageResource(muted ? R.drawable.ic_mute : R.drawable.ic_sound);
        muteButton.setContentDescription(getString(muted ? R.string.unmute : R.string.mute));
    }

    private String cacheKey() {
        return "feed_" + loadType + "_" + classifyId;
    }

    private void load(final boolean reset) {
        final int g = ++generation;
        AppLog.i("推荐流", (reset ? "重置加载" : "继续加载") + " 入口=" + feedKey
                + " 起始视频=" + startVideoId);
        if (reset) {
            page = 1;
            ended = false;
            loadingPage = false;
            emptyRounds = 0;
            knownIds.clear();
            adapter.submit(new ArrayList<>());
            emptyView.setVisibility(View.GONE);
            errorPanel.setVisibility(View.GONE);
            loading.setVisibility(View.VISIBLE);
        }
        // 从分类卡片点进指定视频时不恢复记忆，直接去列表里找那一条。
        if (reset && startVideoId <= 0) {
            app.io().submit(() -> {
                final FeedMemory.State state = memory.load(feedKey);
                final boolean usable = state != null
                        && System.currentTimeMillis() - state.savedAt < 7L * 24 * 60 * 60 * 1000;
                app.post(() -> {
                    if (destroyed || g != generation) return;
                    if (usable) {
                        restore(state);
                    } else {
                        loadFirstPage(g);
                    }
                });
            });
            return;
        }
        loadFirstPage(g);
    }

    /** 恢复上次的列表和停留位置，重新打开时接着刷，不回到第一条。 */
    private void restore(FeedMemory.State state) {
        AppLog.i("推荐流", "恢复记忆 条数=" + state.items.size() + " 下一页=" + state.page
                + " 停留=" + state.positionId);
        adapter.submit(state.items);
        knownIds.clear();
        for (VideoItem item : state.items) knownIds.add(item.id);
        page = state.page;
        loading.setVisibility(View.GONE);
        errorPanel.setVisibility(View.GONE);
        int target = state.positionId > 0 ? adapter.indexOf(state.positionId) : -1;
        if (target < 0) target = 0;
        pager.setCurrentItem(target, false);
        currentPosition = target;
        adapter.setActivePosition(target);
        // 恢复时不请求首页，但先把游客会话准备好，滑到尾部再分页时可直接用。
        app.ensureSession(null);
        app.prefetcher().prefetch(adapter.items(), target, 2);
        if (adapter.getItemCount() < 8) loadMore();
    }

    private void loadFirstPage(final int g) {
        // 先展示磁盘缓存，再静默刷新。
        app.io().submit(() -> {
            JSONObject cached = app.cache().getStale(cacheKey());
            if (cached == null) return;
            VideoItem.Page cachedPage = VideoItem.parsePage(cached);
            final List<VideoItem> items = freshFirstPage(cachedPage.items);
            if (items.isEmpty()) return;
            app.post(() -> {
                if (destroyed || g != generation || adapter.getItemCount() > 0) return;
                showFirstPage(items);
            });
        });

        app.ensureSession((ok, message) -> {
            if (destroyed || g != generation) return;
            if (!ok) {
                showError(message);
                return;
            }
            app.io().submit(() -> {
                try {
                    JSONObject response = fetchPage(1);
                    VideoItem.Page parsed = VideoItem.parsePage(response);
                    app.cache().put(cacheKey(), response);
                    final List<VideoItem> items = freshFirstPage(parsed.items);
                    app.post(() -> {
                        if (destroyed || g != generation) return;
                        loading.setVisibility(View.GONE);
                        errorPanel.setVisibility(View.GONE);
                        if (items.isEmpty()) {
                            if (adapter.getItemCount() == 0) {
                                emptyView.setVisibility(View.VISIBLE);
                            }
                        } else if (adapter.getItemCount() == 0) {
                            showFirstPage(items);
                        } else {
                            int keepId = positionId();
                            adapter.submit(items);
                            knownIds.clear();
                            for (VideoItem item : items) knownIds.add(item.id);
                            page = 2;
                            int target = keepId > 0 ? adapter.indexOf(keepId) : -1;
                            if (target < 0) target = 0;
                            pager.setCurrentItem(target, false);
                            currentPosition = target;
                            adapter.setActivePosition(target);
                            app.prefetcher().prefetch(adapter.items(), target, 2);
                            if (startVideoId > 0) searchStartVideo();
                            scheduleSave();
                        }
                    });
                } catch (final Exception e) {
                    app.post(() -> {
                        if (destroyed || g != generation) return;
                        showError(readable(e));
                    });
                }
            });
        });
    }

    private void showFirstPage(List<VideoItem> items) {
        AppLog.i("推荐流", "首页完成 条数=" + items.size());
        adapter.submit(items);
        knownIds.clear();
        for (VideoItem item : items) knownIds.add(item.id);
        page = 2;
        loading.setVisibility(View.GONE);
        errorPanel.setVisibility(View.GONE);
        if (adapter.getItemCount() == 0) {
            emptyView.setVisibility(View.VISIBLE);
            return;
        }
        pager.setCurrentItem(0, false);
        currentPosition = 0;
        adapter.setActivePosition(0);
        if (startVideoId > 0) searchStartVideo();
        app.prefetcher().prefetch(adapter.items(), pager.getCurrentItem(), 2);
        scheduleSave();
    }

    /** 首页：先页内去重，再过滤最近看过的，但至少保留 8 条，避免过滤到没内容。 */
    private List<VideoItem> freshFirstPage(List<VideoItem> raw) {
        List<VideoItem> unique = dedupe(raw, null);
        List<VideoItem> fresh = filterSeen(unique);
        return fresh.size() >= 8 ? fresh : unique;
    }

    private List<VideoItem> dedupe(List<VideoItem> raw, Set<Integer> exclude) {
        List<VideoItem> out = new ArrayList<>();
        Set<Integer> ids = new HashSet<>();
        if (exclude != null) ids.addAll(exclude);
        if (raw != null) {
            for (VideoItem item : raw) {
                if (item == null || item.id <= 0) continue;
                if (!ids.add(item.id)) continue;
                out.add(item);
            }
        }
        return out;
    }

    private List<VideoItem> filterSeen(List<VideoItem> items) {
        List<VideoItem> fresh = new ArrayList<>();
        for (VideoItem item : items) {
            if (!memory.isSeen(item.id)) fresh.add(item);
        }
        return fresh;
    }

    /** 网络请求必须带 401 重登一次，避免游客 token 过期后整页失败。 */
    private JSONObject fetchPage(int targetPage) throws Exception {
        if (api.base == null || api.base.isEmpty() || api.token == null || api.token.isEmpty()) {
            api.login(api.base);
        }
        JSONObject response = api.videos(targetPage, loadType, classifyId);
        if (response.optInt("code", -1) == 401) {
            api.login(api.base);
            response = api.videos(targetPage, loadType, classifyId);
        }
        if (response.optInt("code", -1) != 200) {
            throw new IOException(response.optString("msg", "服务返回异常"));
        }
        return response;
    }

    /** 返回 true 表示已跳到指定视频。 */
    private boolean jumpToStart() {
        if (startVideoId <= 0) return false;
        int index = adapter.indexOf(startVideoId);
        if (index < 0) return false;
        startVideoId = 0;
        pager.setCurrentItem(index, false);
        currentPosition = index;
        adapter.setActivePosition(index);
        return true;
    }

    /** 从分类点进来的视频可能不在首页，最多再翻 3 页把它找出来。 */
    private void searchStartVideo() {
        final int want = startVideoId;
        if (want <= 0 || loadingPage || ended) return;
        loadingPage = true;
        final int g = generation;
        final Set<Integer> snapshot = new HashSet<>(knownIds);
        app.io().submit(() -> {
            List<VideoItem> collected = new ArrayList<>();
            int target = page;
            boolean found = false;
            boolean noMore = false;
            for (int attempt = 0; attempt < 3 && !found; attempt++) {
                try {
                    JSONObject response = fetchPage(target);
                    VideoItem.Page parsed = VideoItem.parsePage(response);
                    if (parsed.items.isEmpty()) {
                        noMore = true;
                        break;
                    }
                    List<VideoItem> unique = dedupe(parsed.items, snapshot);
                    for (VideoItem item : unique) {
                        snapshot.add(item.id);
                        collected.add(item);
                        if (item.id == want) found = true;
                    }
                    target++;
                } catch (Exception e) {
                    break;
                }
            }
            final List<VideoItem> more = collected;
            final int nextPage = target;
            final boolean hit = found;
            final boolean stop = noMore;
            app.post(() -> {
                loadingPage = false;
                if (destroyed || g != generation) return;
                appendItems(more, nextPage);
                if (stop) ended = true;
                if (hit) {
                    jumpToStart();
                    scheduleSave();
                }
            });
        });
    }

    private void loadMore() {
        if (loadingPage || ended || destroyed) return;
        if (System.currentTimeMillis() - loadMoreFailedAt < 3000) return;
        if (adapter.getItemCount() == 0) return;
        loadingPage = true;
        final int g = generation;
        final Set<Integer> snapshot = new HashSet<>(knownIds);
        app.io().submit(() -> {
            List<VideoItem> collected = new ArrayList<>();
            int target = page;
            boolean noMore = false;
            boolean failed = false;
            // 上游分页可能返回重复内容，连续翻 3 页都拿不到新条才算到底。
            for (int attempt = 0; attempt < 3 && collected.isEmpty(); attempt++) {
                try {
                    JSONObject response = fetchPage(target);
                    VideoItem.Page parsed = VideoItem.parsePage(response);
                    if (parsed.items.isEmpty()) {
                        noMore = true;
                        break;
                    }
                    List<VideoItem> unique = dedupe(parsed.items, snapshot);
                    for (VideoItem item : unique) snapshot.add(item.id);
                    target++;
                    if (unique.isEmpty()) continue;
                    List<VideoItem> fresh = filterSeen(unique);
                    collected.addAll(fresh.isEmpty() ? unique : fresh);
                } catch (Exception e) {
                    failed = true;
                    break;
                }
            }
            final List<VideoItem> more = collected;
            final int nextPage = target;
            final boolean stop = noMore;
            final boolean broken = failed;
            AppLog.i("推荐流", "分页请求 起始页=" + page + " 新增=" + more.size()
                    + " 下一页=" + nextPage + (stop ? " 已到末尾" : "")
                    + (broken ? " 请求失败" : ""));
            app.post(() -> {
                loadingPage = false;
                if (destroyed || g != generation) return;
                appendItems(more, nextPage);
                if (stop) {
                    ended = true;
                } else if (more.isEmpty()) {
                    emptyRounds++;
                    if (emptyRounds >= 3) ended = true;
                } else {
                    emptyRounds = 0;
                }
                if (broken && more.isEmpty()) {
                    loadMoreFailedAt = System.currentTimeMillis();
                }
                scheduleSave();
            });
        });
    }

    private void appendItems(List<VideoItem> items, int nextPage) {
        if (nextPage > page) page = nextPage;
        if (items == null || items.isEmpty()) return;
        for (VideoItem item : items) knownIds.add(item.id);
        adapter.append(items);
    }

    private int positionId() {
        if (adapter == null || adapter.items().isEmpty()) return 0;
        int index = pager != null ? pager.getCurrentItem() : currentPosition;
        index = Math.max(0, Math.min(index, adapter.items().size() - 1));
        return adapter.items().get(index).id;
    }

    private void scheduleSave() {
        ui.removeCallbacks(saveTask);
        ui.postDelayed(saveTask, 1200);
    }

    private void saveState() {
        ui.removeCallbacks(saveTask);
        if (adapter == null || adapter.items().isEmpty()) return;
        AppLog.i("推荐流", "保存记忆 条数=" + adapter.items().size() + " 页码=" + page
                + " 停留=" + positionId());
        final List<VideoItem> snapshot = new ArrayList<>(adapter.items());
        final int nextPage = page;
        final int posId = positionId();
        final String key = feedKey;
        app.io().submit(() -> memory.save(key, snapshot, nextPage, posId));
    }

    private void showError(String message) {
        AppLog.w("推荐流", "加载失败：" + (message == null ? "未知" : message));
        loading.setVisibility(View.GONE);
        if (adapter.getItemCount() > 0) {
            Ui.toast(requireContext(), message);
            return;
        }
        errorPanel.setVisibility(View.VISIBLE);
        errorText.setText(message == null || message.isEmpty()
                ? getString(R.string.net_error) : message);
    }

    private String readable(Exception e) {
        String message = e.getMessage();
        if (message == null || message.isEmpty() || message.length() > 120
                || message.contains("://")) {
            return "加载失败（" + e.getClass().getSimpleName() + "）";
        }
        return message;
    }

    @Override
    public void onDownload(VideoItem item) {
        if (item == null) return;
        DownloadStore.Task task = app.downloads().find(item.id);
        if (task != null && DownloadStore.STATUS_DONE.equals(task.status)) {
            Ui.toast(requireContext(), getString(R.string.download_done));
            return;
        }
        if (task != null && task.running()) {
            Ui.toast(requireContext(), getString(R.string.downloading) + " " + task.progress + "%");
            return;
        }
        app.downloads().enqueue(item);
        Ui.toast(requireContext(), getString(R.string.download_started));
        adapter.refreshDownloadStates();
    }

    @Override
    public void onWatch(VideoItem item) {
        if (item == null) return;
        long now = System.currentTimeMillis();
        if (item.id == lastWatchId && now - lastWatchAt < 5 * 60 * 1000L) return;
        lastWatchId = item.id;
        lastWatchAt = now;
        app.io().submit(() -> {
            app.history().record(item);
            // 记入近期已看集合，后面的分页优先过滤掉它，减少重复推荐。
            memory.markSeen(item.id);
        });
    }

    @Override
    public void onChanged() {
        if (adapter != null) adapter.refreshDownloadStates();
    }

    @Override
    public void onPause() {
        super.onPause();
        saveState();
        if (adapter != null) adapter.setActivePosition(-1);
    }

    @Override
    public void onResume() {
        super.onResume();
        if (adapter != null && pager != null) {
            adapter.setMuted(muted);
            adapter.setActivePosition(pager.getCurrentItem());
        }
    }

    @Override
    public void onHiddenChanged(boolean hidden) {
        super.onHiddenChanged(hidden);
        if (adapter == null) return;
        if (hidden) {
            saveState();
            adapter.setActivePosition(-1);
        } else if (pager != null) {
            adapter.setActivePosition(pager.getCurrentItem());
        }
    }

    @Override
    public void onDestroyView() {
        saveState();
        destroyed = true;
        generation++;
        ui.removeCallbacks(saveTask);
        app.downloads().removeListener(this);
        if (pager != null) {
            pager.setAdapter(null);
        }
        if (adapter != null) adapter.releaseAll();
        super.onDestroyView();
    }
}
