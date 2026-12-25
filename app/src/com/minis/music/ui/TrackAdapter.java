package com.minis.music.ui;

import android.content.Context;
import android.graphics.Bitmap;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.TextView;

import com.minis.music.R;
import com.minis.music.data.Track;
import com.minis.music.util.CoverStore;

import java.util.ArrayList;
import java.util.List;

public class TrackAdapter extends BaseAdapter {

    private final Context ctx;
    private final LayoutInflater inflater;
    private final List<Track> data = new ArrayList<>();
    private final int px;
    private String playingPath = "";
    private int accent, primary, secondary, tertiary;

    public TrackAdapter(Context c) {
        ctx = c;
        inflater = LayoutInflater.from(c);
        px = Math.round(50 * c.getResources().getDisplayMetrics().density);
        accent = c.getColor(R.color.accent);
        primary = c.getColor(R.color.text_primary);
        secondary = c.getColor(R.color.text_secondary);
        tertiary = c.getColor(R.color.text_tertiary);
    }

    /** 右侧显示播放次数而不是时长（搜索页空态用） */
    private boolean showPlayCount = false;

    /**
     * @param show true = 右侧显示「N 次」，false = 显示时长
     */
    public void setShowPlayCount(boolean show) {
        if (showPlayCount == show) return;
        showPlayCount = show;
        notifyDataSetChanged();
    }

    public void setData(List<Track> list) {
        data.clear();
        if (list != null) data.addAll(list);
        notifyDataSetChanged();
    }

    public void setPlaying(String path) {
        String old = playingPath;
        playingPath = path == null ? "" : path;
        if (!old.equals(playingPath)) notifyDataSetChanged();
    }

    @Override
    public int getCount() {
        return data.size();
    }

    /** 当前显示的数据（只读），给"点击时建队列"用 */
    public List<Track> items() {
        return new ArrayList<>(data);
    }

    @Override
    public Track getItem(int i) {
        return data.get(i);
    }

    @Override
    public long getItemId(int i) {
        return i;
    }

    @Override
    public View getView(int i, View convert, ViewGroup parent) {
        View v = convert;
        if (v == null) v = inflater.inflate(R.layout.row_track, parent, false);

        final Track t = data.get(i);
        final CoverView cover = (CoverView) v.findViewById(R.id.cover);
        TextView title = (TextView) v.findViewById(R.id.title);
        TextView sub = (TextView) v.findViewById(R.id.sub);
        TextView dur = (TextView) v.findViewById(R.id.dur);

        boolean playing = t.path.equals(playingPath);
        title.setText(t.displayTitle());
        title.setTextColor(playing ? accent : primary);

        String a = t.displayArtist();
        String al = t.displayAlbum();
        sub.setText(al.length() > 0 && !"未知专辑".equals(al) ? a + " · " + al : a);
        sub.setTextColor(secondary);
        if (showPlayCount) {
            // 常听排行时右侧显示次数（"12 次"），否则显示时长。
            // 标题写着"按播放次数排序"，就得让用户看见排的是什么。
            dur.setText(t.playCount > 0 ? t.playCount + " 次" : "");
            dur.setTextColor(accent);
        } else {
            dur.setText(Track.formatDuration(t.durationMs));
            dur.setTextColor(tertiary);
        }

        // 异步封面：靠 tag 防串图
        cover.setTag(R.id.cover, t.path);
        cover.setBitmap(null);
        if (t.hasCover()) {
            CoverStore.load(ctx, t, px, new CoverStore.Cb() {
                @Override
                public void onCover(Bitmap bmp) {
                    Object tag = cover.getTag(R.id.cover);
                    if (tag != null && tag.equals(t.path)) cover.setBitmap(bmp);
                }
            });
        }
        return v;
    }
}
