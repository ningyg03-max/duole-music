package com.minis.music.ui;

import android.content.Context;
import android.graphics.Bitmap;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.RecyclerView;

import com.minis.music.R;
import com.minis.music.data.Track;
import com.minis.music.util.CoverStore;

import java.util.ArrayList;
import java.util.List;

/**
 * 歌曲列表（RecyclerView 版）。
 *
 * 相比 ListView 的收益：
 *   - ViewHolder 模式自带，不用手写 convertView 判断
 *   - DiffUtil 增量更新：切歌时只重绘变化的行，不整体闪烁
 *   - ItemTouchHelper 可以直接挂上去做拖动重排
 *   - 滚动性能明显更好（预取 + 复用池）
 */
public class TrackRecyclerAdapter extends RecyclerView.Adapter<TrackRecyclerAdapter.VH> {

    public interface OnTrackClick {
        void onClick(Track t, int position);

        void onLongClick(Track t, int position);
    }

    private final Context ctx;
    private final List<Track> data = new ArrayList<>();
    private final int coverPx;
    private String playingPath = "";
    private OnTrackClick listener;
    private boolean showIndex = false;

    // 缓存颜色，避免每次 getView 都调 getColor
    private final int accent, primary, secondary, tertiary;

    public TrackRecyclerAdapter(Context c) {
        ctx = c;
        coverPx = Math.round(50 * c.getResources().getDisplayMetrics().density);
        accent = c.getColor(R.color.accent);
        primary = c.getColor(R.color.text_primary);
        secondary = c.getColor(R.color.text_secondary);
        tertiary = c.getColor(R.color.text_tertiary);
    }

    public void setOnTrackClick(OnTrackClick l) {
        listener = l;
    }

    public void setShowIndex(boolean b) {
        showIndex = b;
    }

    /** 全量替换（带 DiffUtil 动画） */
    public void submit(List<Track> list) {
        final List<Track> old = new ArrayList<>(data);
        final List<Track> now = list == null ? new ArrayList<Track>() : new ArrayList<>(list);

        DiffUtil.DiffResult diff = DiffUtil.calculateDiff(new DiffUtil.Callback() {
            @Override
            public int getOldListSize() {
                return old.size();
            }

            @Override
            public int getNewListSize() {
                return now.size();
            }

            @Override
            public boolean areItemsTheSame(int o, int n) {
                return old.get(o).path.equals(now.get(n).path);
            }

            @Override
            public boolean areContentsTheSame(int o, int n) {
                Track a = old.get(o), b = now.get(n);
                // 注意括号：&& 优先级高于三元运算符，不括起来整行会被解析成
                // (前面的全部条件) ? b.artPath == null : a.artPath.equals(...)
                return eq(a.title, b.title) && eq(a.artist, b.artist)
                        && eq(a.album, b.album) && a.durationMs == b.durationMs
                        && eq(a.artPath, b.artPath);
            }
        });

        data.clear();
        data.addAll(now);
        diff.dispatchUpdatesTo(this);
    }

    private static boolean eq(String a, String b) {
        if (a == null) return b == null;
        return a.equals(b);
    }

    public void setPlaying(String path) {
        String old = playingPath;
        playingPath = path == null ? "" : path;
        // 只刷新两行：原来的和新的
        for (int i = 0; i < data.size(); i++) {
            String p = data.get(i).path;
            if (p.equals(old) || p.equals(playingPath)) {
                notifyItemChanged(i, "playing");
            }
        }
    }

    public List<Track> items() {
        return data;
    }

    public Track get(int i) {
        return (i >= 0 && i < data.size()) ? data.get(i) : null;
    }

    /** 拖动重排后同步数据 */
    public void move(int from, int to) {
        if (from < 0 || to < 0 || from >= data.size() || to >= data.size()) return;
        Track t = data.remove(from);
        data.add(to, t);
        notifyItemMoved(from, to);
    }

    @NonNull
    @Override
    public VH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View v = LayoutInflater.from(ctx).inflate(R.layout.row_track, parent, false);
        return new VH(v);
    }

    @Override
    public void onBindViewHolder(@NonNull VH h, int position) {
        Track t = data.get(position);
        boolean playing = t.path.equals(playingPath);
        h.itemView.setBackgroundResource(playing
                ? R.drawable.bg_track_playing_flat : R.drawable.bg_track_flat);

        h.title.setText(t.displayTitle());
        h.title.setTextColor(playing ? accent : primary);
        String al = t.displayAlbum();
        String artist = t.displayArtist();
        h.sub.setText("未知专辑".equals(al) ? artist : artist + " · " + al);
        h.sub.setTextColor(secondary);
        h.dur.setText(Track.formatDuration(t.durationMs));
        h.dur.setTextColor(tertiary);

        h.cover.setTag(R.id.cover, t.path);
        h.cover.setBitmap(null);
        if (t.hasCover()) {
            final String path = t.path;
            CoverStore.load(ctx, t, coverPx, new CoverStore.Cb() {
                @Override
                public void onCover(Bitmap bmp) {
                    Object tag = h.cover.getTag(R.id.cover);
                    if (tag != null && tag.equals(path)) h.cover.setBitmap(bmp);
                }
            });
        }

        // ★ 按「这首歌本身」定位，不按任何下标。
        //
        //   为什么下标全不可靠：
        //     1) 列表被 HeaderAdapter 包了一层，bindingAdapterPosition 是外层坐标（含头部偏移）
        //     2) 过滤/排序后，holder 上记的旧下标就失效了（DiffUtil 只换内容不换对象）
        //   唯一可靠的事实是：这一行显示的就是 t 这首歌。
        //   点击时把它放回当前数据里重新找位置 —— 用户点哪首就播哪首。
        final String boundPath = t.path;
        h.itemView.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                int p = indexOfPath(boundPath);
                if (listener != null && p >= 0) listener.onClick(data.get(p), p);
            }
        });
        h.itemView.setOnLongClickListener(new View.OnLongClickListener() {
            @Override
            public boolean onLongClick(View v) {
                int p = indexOfPath(boundPath);
                if (listener != null && p >= 0) {
                    listener.onLongClick(data.get(p), p);
                    return true;
                }
                return false;
            }
        });
    }

    /** 这首歌在当前显示数据里的位置；不在列表里返回 -1 */
    private int indexOfPath(String path) {
        if (path == null) return -1;
        for (int i = 0; i < data.size(); i++) {
            if (path.equals(data.get(i).path)) return i;
        }
        return -1;
    }

    @Override
    public void onBindViewHolder(@NonNull VH h, int position,
                                 @NonNull List<Object> payloads) {
        if (!payloads.isEmpty()) {
            // 只更新"是否正在播放"相关的高亮，不重载封面
            Track t = data.get(position);
            boolean playing = t.path.equals(playingPath);
            h.itemView.setBackgroundResource(playing
                    ? R.drawable.bg_track_playing_flat : R.drawable.bg_track_flat);
            h.title.setTextColor(playing ? accent : primary);
            return;
        }
        super.onBindViewHolder(h, position, payloads);
    }

    @Override
    public int getItemCount() {
        return data.size();
    }

    static class VH extends RecyclerView.ViewHolder {
        final CoverView cover;
        final TextView title, sub, dur;

        VH(View v) {
            super(v);
            cover = v.findViewById(R.id.cover);
            title = v.findViewById(R.id.title);
            sub = v.findViewById(R.id.sub);
            dur = v.findViewById(R.id.dur);
        }
    }
}
