package dev.minis.shortlite.ui;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;


import java.util.ArrayList;
import java.util.List;

import dev.minis.shortlite.App;
import dev.minis.shortlite.R;
import dev.minis.shortlite.model.VideoItem;

/** 观看历史横滑卡片。 */
public final class HistoryAdapter extends RecyclerView.Adapter<HistoryAdapter.Holder> {

    public interface OnClick {
        void onClick(VideoItem item);
    }

    static final class Holder extends RecyclerView.ViewHolder {
        final ImageView cover;
        final TextView title;
        final TextView duration;

        Holder(View view) {
            super(view);
            cover = view.findViewById(R.id.cover);
            title = view.findViewById(R.id.title);
            duration = view.findViewById(R.id.duration);
        }
    }

    private final Context context;
    private final OnClick onClick;
    private final List<VideoItem> items = new ArrayList<>();

    public HistoryAdapter(Context context, OnClick onClick) {
        this.context = context;
        this.onClick = onClick;
        setHasStableIds(true);
    }

    public void submit(List<VideoItem> list) {
        items.clear();
        if (list != null) items.addAll(list);
        notifyDataSetChanged();
    }

    @Override
    public long getItemId(int position) {
        return items.get(position).id;
    }

    @NonNull
    @Override
    public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        return new Holder(LayoutInflater.from(context).inflate(R.layout.item_history, parent, false));
    }

    @Override
    public void onBindViewHolder(@NonNull Holder holder, int position) {
        VideoItem item = items.get(position);
        holder.title.setText(item.displayTitle());
        holder.duration.setText(Ui.duration(item.durationSec));
        App.get(context).covers().load(holder.cover, item);
        holder.itemView.setOnClickListener(v -> {
            if (onClick != null) onClick.onClick(item);
        });
        Ui.pressScale(holder.itemView);
    }

    @Override
    public int getItemCount() {
        return items.size();
    }
}
