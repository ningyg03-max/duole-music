package com.minis.music.ui;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.CheckBox;
import android.widget.TextView;

import com.minis.music.R;
import com.minis.music.data.Track;

import java.util.ArrayList;
import java.util.List;

/**
 * 「选择歌曲加入播放列表」的适配器：每行一个复选框。
 *
 * 勾选状态存在外部传进来的 boolean[]（按库内下标），不是存这个列表里 ——
 * 因为搜索会改变可见行，勾选状态必须跨筛选保持。
 */
public class PickTrackAdapter extends BaseAdapter {

    private final LayoutInflater inflater;
    private final List<Track> data = new ArrayList<>();
    /** 每首歌在完整曲库里的下标 → 是否勾选 */
    private final boolean[] checked;
    /** 每首歌在完整曲库里的下标（用于回查 checked） */
    private final List<Integer> indexOf = new ArrayList<>();

    public PickTrackAdapter(Context c, boolean[] checked) {
        this.inflater = LayoutInflater.from(c);
        this.checked = checked;
    }

    public void setData(List<Track> tracks, List<Integer> indices) {
        data.clear();
        indexOf.clear();
        if (tracks != null) data.addAll(tracks);
        if (indices != null) indexOf.addAll(indices);
        notifyDataSetChanged();
    }

    public boolean[] checkedRef() {
        return checked;
    }

    public List<Integer> indicesRef() {
        return indexOf;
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
        if (v == null) v = inflater.inflate(R.layout.row_pick_track, parent, false);

        Track t = data.get(i);
        int realIdx = indexOf.size() > i ? indexOf.get(i) : i;

        TextView title = (TextView) v.findViewById(R.id.pickTitle);
        TextView artist = (TextView) v.findViewById(R.id.pickArtist);
        CheckBox cb = (CheckBox) v.findViewById(R.id.pickCheck);

        title.setText(t.displayTitle());
        artist.setText(t.displayArtist());
        cb.setChecked(realIdx < checked.length && checked[realIdx]);

        // 点击整行都能切换勾选（复选框本身不接收事件，交给行处理）
        final int idx = realIdx;
        final CheckBox box = cb;
        v.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                if (idx < checked.length) {
                    checked[idx] = !checked[idx];
                    box.setChecked(checked[idx]);
                }
            }
        });
        return v;
    }
}
