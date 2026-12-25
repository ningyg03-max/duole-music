package com.minis.music.ui;

import android.content.Context;
import android.graphics.Bitmap;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.TextView;

import com.minis.music.R;
import com.minis.music.data.Artist;
import com.minis.music.data.Track;
import com.minis.music.util.CoverStore;

import java.util.ArrayList;
import java.util.List;

public class ArtistAdapter extends BaseAdapter {

    private final Context ctx;
    private final LayoutInflater inflater;
    private final List<Artist> data = new ArrayList<>();
    private final int px;

    public ArtistAdapter(Context c) {
        ctx = c;
        inflater = LayoutInflater.from(c);
        px = Math.round(46 * c.getResources().getDisplayMetrics().density);
    }

    public void setData(List<Artist> list) {
        data.clear();
        if (list != null) data.addAll(list);
        notifyDataSetChanged();
    }

    @Override
    public int getCount() {
        return data.size();
    }

    @Override
    public Artist getItem(int i) {
        return data.get(i);
    }

    @Override
    public long getItemId(int i) {
        return i;
    }

    @Override
    public View getView(int i, View convert, ViewGroup parent) {
        View v = convert;
        if (v == null) v = inflater.inflate(R.layout.row_artist, parent, false);

        final Artist a = data.get(i);
        final CoverView cover = (CoverView) v.findViewById(R.id.cover);
        TextView name = (TextView) v.findViewById(R.id.name);
        TextView sub = (TextView) v.findViewById(R.id.sub);

        name.setText(a.name);
        sub.setText(a.subtitle());

        cover.setTag(R.id.cover, a.name);
        cover.setBitmap(null);
        for (Track t : a.tracks) {
            if (!t.hasCover()) continue;
            final String key = a.name;
            CoverStore.load(ctx, t, px, new CoverStore.Cb() {
                @Override
                public void onCover(Bitmap bmp) {
                    Object tag = cover.getTag(R.id.cover);
                    if (tag != null && tag.equals(key)) cover.setBitmap(bmp);
                }
            });
            break;
        }
        return v;
    }
}
