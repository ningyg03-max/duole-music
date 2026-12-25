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

/** 播放队列适配器：正在播放的那一行加序号和强调色 */
public class QueueAdapter extends BaseAdapter {

    private final Context ctx;
    private final LayoutInflater inflater;
    private final List<Track> data = new ArrayList<>();
    private final int px;
    private String playingPath = "";
    private int accent, primary, secondary;

    public QueueAdapter(Context c) {
        ctx = c;
        inflater = LayoutInflater.from(c);
        px = Math.round(50 * c.getResources().getDisplayMetrics().density);
        accent = c.getColor(R.color.accent);
        primary = c.getColor(R.color.text_primary);
        secondary = c.getColor(R.color.text_secondary);
    }

    public void setData(List<Track> list) {
        data.clear();
        if (list != null) data.addAll(list);
        notifyDataSetChanged();
    }

    public void setPlaying(String path) {
        playingPath = path == null ? "" : path;
        notifyDataSetChanged();
    }

    @Override
    public int getCount() {
        return data.size();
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
        sub.setText(t.displayArtist());
        sub.setTextColor(secondary);
        dur.setText(Track.formatDuration(t.durationMs));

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
