package com.minis.music.ui;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.ImageView;
import android.widget.TextView;

import com.minis.music.R;
import com.minis.music.data.Library;
import com.minis.music.data.Playlist;
import com.minis.music.data.PlaylistStore;

import java.util.ArrayList;
import java.util.List;

/** 播放列表行：名字 + 「N 首 · M 分钟」，失效条目会单独提示 */
public class PlaylistAdapter extends BaseAdapter {

    private final LayoutInflater inflater;
    private final List<Playlist> data = new ArrayList<>();
    private Library library;

    public PlaylistAdapter(Context c) {
        inflater = LayoutInflater.from(c);
    }

    public void setLibrary(Library lib) {
        library = lib;
    }

    public void setData(List<Playlist> list) {
        data.clear();
        if (list != null) data.addAll(list);
        notifyDataSetChanged();
    }

    @Override
    public int getCount() {
        return data.size();
    }

    @Override
    public Playlist getItem(int i) {
        return data.get(i);
    }

    @Override
    public long getItemId(int i) {
        return i;
    }

    @Override
    public View getView(int i, View convert, ViewGroup parent) {
        View v = convert;
        if (v == null) v = inflater.inflate(R.layout.row_playlist, parent, false);

        Playlist p = data.get(i);

        // 每行一个图标：「我喜欢」用红心，其他用列表图标。
        // 之前这里是块空白灰底，列表看着像没加载完。
        ImageView icon = (ImageView) v.findViewById(R.id.plIcon);
        if (icon != null) {
            icon.setImageResource(PlaylistStore.FAVORITES_ID.equals(p.id)
                    ? R.drawable.ic_pl_heart : R.drawable.ic_pl_list);
        }

        TextView name = (TextView) v.findViewById(R.id.plName);
        TextView info = (TextView) v.findViewById(R.id.plInfo);
        name.setText(p.name);

        StringBuilder sb = new StringBuilder();
        sb.append(p.size()).append(" 首");
        if (library != null) {
            int missing = p.missingCount(library);
            int ms = p.totalMs(library);
            if (ms > 0) {
                int min = ms / 60000;
                if (min >= 60) {
                    sb.append(" · ").append(min / 60).append(" 小时 ")
                            .append(min % 60).append(" 分钟");
                } else {
                    sb.append(" · ").append(min).append(" 分钟");
                }
            }
            if (missing > 0) sb.append(" · ").append(missing).append(" 首已失效");
        }
        info.setText(sb.toString());
        return v;
    }
}
