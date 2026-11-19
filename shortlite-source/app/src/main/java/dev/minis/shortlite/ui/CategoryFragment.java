package dev.minis.shortlite.ui;

import android.content.Context;
import android.os.Bundle;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.HorizontalScrollView;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;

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
import dev.minis.shortlite.model.Category;
import dev.minis.shortlite.model.VideoItem;

/** 分类页：服务端分类 Chip + 双列卡片 + 缓存秒开 + 无限滚动。 */
public final class CategoryFragment extends Fragment implements CardAdapter.OnItemClick {

    private static final class Channel {
        final String title;
        final int loadType;
        final String classifyId;

        Channel(String title, int loadType, String classifyId) {
            this.title = title;
            this.loadType = loadType;
            this.classifyId = classifyId;
        }

        String key() {
            return loadType + "_" + classifyId;
        }
    }

    private App app;
    private Api api;
    private CardAdapter adapter;
    private SwipeRefreshLayout refreshLayout;
    private RecyclerView grid;
    private SkeletonView skeleton;
    private View statePanel;
    private TextView stateText;
    private LinearLayout chips;
    private HorizontalScrollView chipScroll;

    private final List<Channel> channels = new ArrayList<>();
    private int selectedIndex = 0;
    private int page = 1;
    private int generation;
    private boolean loadingPage;
    private boolean ended;
    private boolean destroyed;
    private long loadMoreFailedAt;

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
        return inflater.inflate(R.layout.fragment_category, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        destroyed = false;
        refreshLayout = view.findViewById(R.id.refresh_layout);
        grid = view.findViewById(R.id.grid);
        skeleton = view.findViewById(R.id.skeleton);
        statePanel = view.findViewById(R.id.state_panel);
        stateText = view.findViewById(R.id.state_text);
        chips = view.findViewById(R.id.chips);
        chipScroll = view.findViewById(R.id.chip_scroll);

        adapter = new CardAdapter(requireContext(), this);
        grid.setLayoutManager(new GridLayoutManager(requireContext(), 2));
        grid.setAdapter(adapter);
        grid.setItemAnimator(null);

        refreshLayout.setColorSchemeResources(R.color.primary);
        refreshLayout.setOnRefreshListener(() -> loadList(true));
        view.findViewById(R.id.refresh).setOnClickListener(v -> loadList(true));
        view.findViewById(R.id.state_retry).setOnClickListener(v -> {
            loadCategories();
            loadList(true);
        });

        grid.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrolled(@NonNull RecyclerView recyclerView, int dx, int dy) {
                if (dy <= 0) return;
                RecyclerView.LayoutManager manager = recyclerView.getLayoutManager();
                if (!(manager instanceof GridLayoutManager)) return;
                int last = ((GridLayoutManager) manager).findLastVisibleItemPosition();
                if (last >= adapter.getItemCount() - 5) loadMore();
            }
        });

        buildChannels(null);
        loadCategories();
        loadList(true);
    }

    private String currentKey() {
        if (channels.isEmpty()) return "feed_3_";
        Channel channel = channels.get(Math.min(selectedIndex, channels.size() - 1));
        return "feed_" + channel.loadType + "_" + channel.classifyId;
    }

    private void loadCategories() {
        app.io().submit(() -> {
            JSONObject cached = app.cache().getStale("categories");
            if (cached != null) {
                List<Category> list = Category.parse(cached);
                if (!list.isEmpty()) app.post(() -> applyCategories(list));
            }
            app.ensureSession((ok, message) -> {
                if (!ok || destroyed) return;
                app.io().submit(() -> {
                    try {
                        JSONObject response = api.categories();
                        if (response.optInt("code", -1) == 200) {
                            app.cache().put("categories", response);
                            List<Category> list = Category.parse(response);
                            app.post(() -> applyCategories(list));
                        }
                    } catch (Exception ignored) {
                        // 分类失败时保留固定频道与缓存。
                    }
                });
            });
        });
    }

    private void applyCategories(List<Category> list) {
        if (destroyed || list == null || list.isEmpty()) return;
        StringBuilder before = new StringBuilder();
        for (Channel c : channels) before.append(c.key()).append('|');
        List<Channel> next = new ArrayList<>();
        next.add(new Channel("最新", 3, ""));
        next.add(new Channel("最热", 4, ""));
        next.add(new Channel("关注", 2, ""));
        for (Category category : list) next.add(new Channel(category.title, 5, category.id));
        StringBuilder after = new StringBuilder();
        for (Channel c : next) after.append(c.key()).append('|');
        if (before.toString().equals(after.toString())) return;
        String selectedKey = channels.isEmpty() ? "" : channels.get(selectedIndex).key();
        channels.clear();
        channels.addAll(next);
        selectedIndex = 0;
        for (int i = 0; i < channels.size(); i++) {
            if (channels.get(i).key().equals(selectedKey)) {
                selectedIndex = i;
                break;
            }
        }
        buildChannels(null);
    }

    private void buildChannels(String ignored) {
        if (chips == null) return;
        if (channels.isEmpty()) {
            channels.add(new Channel("最新", 3, ""));
            channels.add(new Channel("最热", 4, ""));
            channels.add(new Channel("关注", 2, ""));
        }
        chips.removeAllViews();
        for (int i = 0; i < channels.size(); i++) {
            final int index = i;
            Channel channel = channels.get(i);
            TextView chip = createChip(channel.title, i == selectedIndex);
            chip.setOnClickListener(v -> selectChannel(index));
            chips.addView(chip);
        }
        chipScroll.post(() -> {
            if (chips.getChildAt(selectedIndex) != null) {
                chipScroll.smoothScrollTo(chips.getChildAt(selectedIndex).getLeft()
                        - Ui.dp(requireContext(), 16), 0);
            }
        });
    }

    private TextView createChip(String title, boolean selected) {
        Context context = requireContext();
        TextView chip = new TextView(context);
        chip.setText(title);
        chip.setTextSize(13);
        chip.setGravity(Gravity.CENTER);
        chip.setMinHeight(Ui.dp(context, 38));
        chip.setPadding(Ui.dp(context, 16), Ui.dp(context, 9), Ui.dp(context, 16), Ui.dp(context, 9));
        chip.setBackgroundResource(R.drawable.bg_chip);
        chip.setTextColor(Ui.color(context, selected ? R.color.white : R.color.ink_dim));
        chip.setSelected(selected);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.rightMargin = Ui.dp(context, 8);
        chip.setLayoutParams(params);
        chip.setClickable(true);
        chip.setFocusable(true);
        return chip;
    }

    private void selectChannel(int index) {
        if (index < 0 || index >= channels.size() || index == selectedIndex) return;
        selectedIndex = index;
        for (int i = 0; i < chips.getChildCount(); i++) {
            View child = chips.getChildAt(i);
            boolean selected = i == selectedIndex;
            if (child instanceof TextView) {
                ((TextView) child).setSelected(selected);
                ((TextView) child).setTextColor(Ui.color(requireContext(),
                        selected ? R.color.white : R.color.ink_dim));
            }
            if (selected) Ui.popIn(child);
        }
        chipScroll.smoothScrollTo(Math.max(0, chips.getChildAt(index).getLeft()
                - Ui.dp(requireContext(), 16)), 0);
        loadList(true);
    }

    private void loadList(final boolean reset) {
        final int g = ++generation;
        AppLog.i("分类", (reset ? "刷新" : "加载") + " 分类=" + currentKey());
        if (reset) {
            page = 1;
            ended = false;
            loadingPage = false;
            adapter.submit(new ArrayList<>());
            statePanel.setVisibility(View.GONE);
            skeleton.setVisibility(View.VISIBLE);
        }
        final String key = currentKey();

        if (reset) {
            app.io().submit(() -> {
                JSONObject cached = app.cache().getStale(key);
                if (cached == null) return;
                VideoItem.Page parsed = VideoItem.parsePage(cached);
                if (parsed.items.isEmpty()) return;
                app.post(() -> {
                    if (destroyed || g != generation || !adapter.items().isEmpty()) return;
                    adapter.submit(parsed.items);
                    page = 2;
                    skeleton.setVisibility(View.GONE);
                    refreshLayout.setRefreshing(false);
                });
            });
        }

        app.ensureSession((ok, message) -> {
            if (destroyed || g != generation) return;
            if (!ok) {
                finishLoading(null, message);
                return;
            }
            app.io().submit(() -> {
                try {
                    JSONObject response = fetchPage(1);
                    VideoItem.Page parsed = VideoItem.parsePage(response);
                    AppLog.i("分类", "第一页完成 条数=" + parsed.items.size());
                    app.cache().put(key, response);
                    app.post(() -> {
                        if (destroyed || g != generation) return;
                        if (parsed.items.isEmpty()) {
                            finishLoading(new ArrayList<>(), null);
                        } else {
                            adapter.submit(parsed.items);
                            page = 2;
                            finishLoading(parsed.items, null);
                        }
                    });
                } catch (final Exception e) {
                    app.post(() -> {
                        if (destroyed || g != generation) return;
                        finishLoading(null, readable(e));
                    });
                }
            });
        });
    }

    private void finishLoading(List<VideoItem> items, String error) {
        skeleton.setVisibility(View.GONE);
        refreshLayout.setRefreshing(false);
        if (error != null) {
            if (!adapter.items().isEmpty()) {
                Ui.toast(requireContext(), error);
                return;
            }
            statePanel.setVisibility(View.VISIBLE);
            stateText.setText(error);
            return;
        }
        if (items != null && items.isEmpty()) {
            statePanel.setVisibility(View.VISIBLE);
            stateText.setText(R.string.no_data);
        } else {
            statePanel.setVisibility(View.GONE);
        }
    }

    private JSONObject fetchPage(int targetPage) throws Exception {
        Channel channel = channels.get(Math.min(selectedIndex, channels.size() - 1));
        JSONObject response = api.videos(targetPage, channel.loadType, channel.classifyId);
        if (response.optInt("code", -1) == 401) {
            api.login(api.base);
            response = api.videos(targetPage, channel.loadType, channel.classifyId);
        }
        if (response.optInt("code", -1) != 200) {
            throw new IOException(response.optString("msg", "服务返回异常"));
        }
        return response;
    }

    private void loadMore() {
        if (loadingPage || ended || destroyed) return;
        if (System.currentTimeMillis() - loadMoreFailedAt < 3000) return;
        if (adapter.getItemCount() == 0) return;
        loadingPage = true;
        final int target = page;
        final int g = generation;
        app.io().submit(() -> {
            try {
                JSONObject response = fetchPage(target);
                final VideoItem.Page parsed = VideoItem.parsePage(response);
                app.post(() -> {
                    loadingPage = false;
                    if (destroyed || g != generation) return;
                    List<VideoItem> fresh = new ArrayList<>();
                    Set<Integer> existing = new HashSet<>();
                    for (VideoItem item : adapter.items()) existing.add(item.id);
                    for (VideoItem item : parsed.items) {
                        if (existing.add(item.id)) fresh.add(item);
                    }
                    if (fresh.isEmpty()) {
                        ended = true;
                        Ui.toast(requireContext(), getString(R.string.no_more));
                    } else {
                        adapter.append(fresh);
                        page = target + 1;
                    }
                });
            } catch (final Exception e) {
                app.post(() -> {
                    loadingPage = false;
                    loadMoreFailedAt = System.currentTimeMillis();
                });
            }
        });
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
    public void onItemClick(VideoItem item) {
        if (item == null || channels.isEmpty()) return;
        Channel channel = channels.get(Math.min(selectedIndex, channels.size() - 1));
        if (getActivity() instanceof MainActivity) {
            ((MainActivity) getActivity()).openFeed(
                    channel.loadType, channel.classifyId, channel.title, item.id);
        }
    }

    @Override
    public void onDestroyView() {
        destroyed = true;
        generation++;
        super.onDestroyView();
    }
}
