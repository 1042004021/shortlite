package dev.minis.shortlite.ui;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.cardview.widget.CardView;
import androidx.recyclerview.widget.RecyclerView;


import java.util.ArrayList;
import java.util.List;

import dev.minis.shortlite.App;
import dev.minis.shortlite.R;
import dev.minis.shortlite.model.VideoItem;

/** 双列卡片：封面、时长、播放量、标题、作者，带进入动画。 */
public final class CardAdapter extends RecyclerView.Adapter<CardAdapter.Holder> {

    public interface OnItemClick {
        void onItemClick(VideoItem item);
    }

    static final class Holder extends RecyclerView.ViewHolder {
        final CardView card;
        final ImageView cover;
        final TextView title;
        final TextView author;
        final TextView duration;
        final TextView playCount;

        Holder(View view) {
            super(view);
            card = view.findViewById(R.id.card);
            cover = view.findViewById(R.id.cover);
            title = view.findViewById(R.id.title);
            author = view.findViewById(R.id.author);
            duration = view.findViewById(R.id.duration);
            playCount = view.findViewById(R.id.play_count);
        }
    }

    private final Context context;
    private final OnItemClick onItemClick;
    private final List<VideoItem> items = new ArrayList<>();
    private int lastAnimated = -1;

    public CardAdapter(Context context, OnItemClick onItemClick) {
        this.context = context;
        this.onItemClick = onItemClick;
        setHasStableIds(true);
    }

    public List<VideoItem> items() {
        return items;
    }

    public void submit(List<VideoItem> newItems) {
        items.clear();
        if (newItems != null) items.addAll(newItems);
        lastAnimated = -1;
        notifyDataSetChanged();
    }

    public void append(List<VideoItem> more) {
        if (more == null || more.isEmpty()) return;
        int start = items.size();
        items.addAll(more);
        notifyItemRangeInserted(start, more.size());
    }

    @Override
    public long getItemId(int position) {
        return items.get(position).id;
    }

    @NonNull
    @Override
    public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(context).inflate(R.layout.item_video_card, parent, false);
        return new Holder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull Holder holder, int position) {
        final VideoItem item = items.get(position);
        holder.title.setText(item.displayTitle());
        holder.author.setText(item.displayAuthor());
        holder.duration.setText(Ui.duration(item.durationSec));
        holder.playCount.setText(Ui.count(item.playCount) + " 播放");

        App.get(context).covers().load(holder.cover, item);

        holder.card.setOnClickListener(v -> {
            if (onItemClick != null) onItemClick.onItemClick(item);
        });
        Ui.pressScale(holder.card);

        if (position > lastAnimated) {
            lastAnimated = position;
            View view = holder.itemView;
            view.setAlpha(0f);
            view.setTranslationY(Ui.dp(context, 14));
            view.animate().alpha(1f).translationY(0f)
                    .setDuration(260)
                    .setStartDelay(Math.min(position, 6) * 28L)
                    .start();
        } else {
            holder.itemView.setAlpha(1f);
            holder.itemView.setTranslationY(0f);
        }
    }

    @Override
    public int getItemCount() {
        return items.size();
    }
}
