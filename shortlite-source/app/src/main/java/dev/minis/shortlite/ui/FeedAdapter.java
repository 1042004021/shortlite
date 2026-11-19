package dev.minis.shortlite.ui;

import android.content.Context;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;
import androidx.viewpager2.widget.ViewPager2;

import java.util.ArrayList;
import java.util.List;

import dev.minis.shortlite.model.VideoItem;

/** 竖向分页适配器：复用 VideoPageView，滑出后释放播放器。 */
public final class FeedAdapter extends RecyclerView.Adapter<FeedAdapter.Holder> {

    static final class Holder extends RecyclerView.ViewHolder {
        final VideoPageView page;

        Holder(VideoPageView page) {
            super(page);
            this.page = page;
        }
    }

    private final Context context;
    private final VideoPageView.Host host;
    private final List<VideoItem> items = new ArrayList<>();
    private RecyclerView recyclerView;
    private int activePosition = 0;
    private boolean muted;

    public FeedAdapter(Context context, VideoPageView.Host host) {
        this.context = context;
        this.host = host;
        setHasStableIds(true);
    }

    public void attach(RecyclerView recyclerView) {
        this.recyclerView = recyclerView;
    }

    public List<VideoItem> items() {
        return items;
    }

    public void submit(List<VideoItem> newItems) {
        items.clear();
        if (newItems != null) items.addAll(newItems);
        activePosition = 0;
        notifyDataSetChanged();
    }

    public void append(List<VideoItem> more) {
        if (more == null || more.isEmpty()) return;
        int start = items.size();
        items.addAll(more);
        notifyItemRangeInserted(start, more.size());
    }

    public int indexOf(int videoId) {
        for (int i = 0; i < items.size(); i++) {
            if (items.get(i).id == videoId) return i;
        }
        return -1;
    }

    public void setActivePosition(int position) {
        int old = activePosition;
        activePosition = position;
        if (recyclerView != null) {
            RecyclerView.ViewHolder oldHolder = recyclerView.findViewHolderForAdapterPosition(old);
            if (oldHolder instanceof Holder) ((Holder) oldHolder).page.setActive(false);
            RecyclerView.ViewHolder newHolder = recyclerView.findViewHolderForAdapterPosition(position);
            if (newHolder instanceof Holder) ((Holder) newHolder).page.setActive(true);
        }
    }

    public void setMuted(boolean muted) {
        this.muted = muted;
        if (recyclerView == null) return;
        for (int i = 0; i < recyclerView.getChildCount(); i++) {
            RecyclerView.ViewHolder holder = recyclerView.getChildViewHolder(recyclerView.getChildAt(i));
            if (holder instanceof Holder) ((Holder) holder).page.setMuted(muted);
        }
    }

    public boolean muted() {
        return muted;
    }

    public void refreshDownloadStates() {
        if (recyclerView == null) return;
        for (int i = 0; i < recyclerView.getChildCount(); i++) {
            RecyclerView.ViewHolder holder = recyclerView.getChildViewHolder(recyclerView.getChildAt(i));
            if (holder instanceof Holder) ((Holder) holder).page.updateDownloadState();
        }
    }

    public void releaseAll() {
        if (recyclerView != null) {
            for (int i = 0; i < recyclerView.getChildCount(); i++) {
                RecyclerView.ViewHolder holder = recyclerView.getChildViewHolder(recyclerView.getChildAt(i));
                if (holder instanceof Holder) ((Holder) holder).page.release();
            }
        }
        items.clear();
        notifyDataSetChanged();
    }

    @Override
    public long getItemId(int position) {
        return items.get(position).id;
    }

    @NonNull
    @Override
    public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        VideoPageView page = new VideoPageView(context);
        page.setLayoutParams(new RecyclerView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        page.setHost(host);
        return new Holder(page);
    }

    @Override
    public void onBindViewHolder(@NonNull Holder holder, int position) {
        ViewPager2.LayoutParams params = new ViewPager2.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        holder.page.setLayoutParams(params);
        holder.page.bind(items.get(position), position == activePosition, muted);
    }

    @Override
    public void onViewRecycled(@NonNull Holder holder) {
        holder.page.release();
        super.onViewRecycled(holder);
    }

    @Override
    public int getItemCount() {
        return items.size();
    }
}
