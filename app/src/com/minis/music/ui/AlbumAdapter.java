package com.minis.music.ui;

import android.content.Context;
import android.graphics.Bitmap;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.TextView;

import com.minis.music.R;
import com.minis.music.data.Album;
import com.minis.music.util.CoverStore;

import java.util.ArrayList;
import java.util.List;

public class AlbumAdapter extends BaseAdapter {

    private final Context ctx;
    private final LayoutInflater inflater;
    private final List<Album> data = new ArrayList<>();
    private final int px;
    private final int coverH;

    public AlbumAdapter(Context c, int coverHeightPx) {
        ctx = c;
        inflater = LayoutInflater.from(c);
        coverH = coverHeightPx;
        // 超采样 1.35 倍再交给 View 缩下去：
        // 1) 非正方形封面 cover 之后短边仍有富余，不会被放大糊掉
        // 2) 缩放由 Canvas 双线性插值完成，比 1:1 直接贴更平滑
        px = Math.round(coverHeightPx * 1.35f);
    }

    public void setData(List<Album> list) {
        data.clear();
        if (list != null) data.addAll(list);
        notifyDataSetChanged();
    }

    @Override
    public int getCount() {
        return data.size();
    }

    @Override
    public Album getItem(int i) {
        return data.get(i);
    }

    @Override
    public long getItemId(int i) {
        return i;
    }

    @Override
    public View getView(int i, View convert, ViewGroup parent) {
        View v = convert;
        if (v == null) v = inflater.inflate(R.layout.row_album, parent, false);

        final Album a = data.get(i);
        CoverView cover = (CoverView) v.findViewById(R.id.cover);
        TextView name = (TextView) v.findViewById(R.id.name);
        TextView artist = (TextView) v.findViewById(R.id.artist);

        // 只在确实不一致时才改，避免每次 getView 都触发一次布局
        ViewGroup.LayoutParams lp = cover.getLayoutParams();
        if (lp.height != coverH) {
            lp.height = coverH;
            cover.setLayoutParams(lp);
        }

        name.setText(a.name);
        String sub = a.artist;
        if (a.count() > 0) sub += " · " + a.count() + " 首";
        artist.setText(sub);

        // Sona：4 宫格 / 专辑列表右上角无损角标
        TextView badge = (TextView) v.findViewById(R.id.albumBadge);
        if (badge != null) {
            String fmt = losslessFormat(a);
            if (fmt != null) {
                badge.setText("无损 · " + fmt);
                badge.setVisibility(View.VISIBLE);
            } else {
                badge.setVisibility(View.GONE);
            }
        }

        cover.setTag(R.id.cover, a.key);
        cover.setBitmap(null);
        final android.view.View cv = cover;
        final Album album = a;
        TrackArt.load(ctx, a, px, new TrackArt.Cb() {
            @Override
            public void onArt(Bitmap b) {
                Object tag = cv.getTag(R.id.cover);
                if (tag != null && tag.equals(album.key)) ((CoverView) cv).setBitmap(b);
            }
        });
        return v;
    }

    /** 专辑里只要有一首无损，就返回它的格式（FLAC / WAV / AIFF…），否则 null。 */
    static String losslessFormat(Album a) {
        if (a == null || a.tracks == null) return null;
        for (com.minis.music.data.Track t : a.tracks) {
            String p = (t.relPath != null && t.relPath.length() > 0) ? t.relPath : t.path;
            if (p == null) continue;
            String s = p.toLowerCase(java.util.Locale.US);
            String[] ext = {".flac", ".wav", ".aiff", ".ape", ".wv", ".dsf", ".dff"};
            for (String e : ext) {
                if (s.endsWith(e)) return e.substring(1).toUpperCase(java.util.Locale.US);
            }
        }
        return null;
    }

    /** 专辑封面 = 该专辑里第一张有图的曲目的图 */
    static final class TrackArt {
        interface Cb {
            void onArt(Bitmap b);
        }

        static void load(Context c, Album a, int px, final Cb cb) {
            for (com.minis.music.data.Track t : a.tracks) {
                if (!t.hasCover()) continue;
                CoverStore.load(c, t, px, new CoverStore.Cb() {
                    @Override
                    public void onCover(Bitmap bmp) {
                        cb.onArt(bmp);
                    }
                });
                return;
            }
            cb.onArt(null);
        }
    }
}
