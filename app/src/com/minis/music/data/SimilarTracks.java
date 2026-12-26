package com.minis.music.data;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Random;
import java.util.Set;

/**
 * 自动播放相似歌曲：当队列播到最后一首时，从曲库挑一批和当前曲目气质接近的歌接在后面。
 *
 * 纯算法（不依赖 Android），方便在 JVM 单测里验证。评分维度只用本地元信息：
 * 同艺人、同流派、同专辑、听过的歌，避免引入任何联网推荐。
 */
public final class SimilarTracks {

    private SimilarTracks() {}

    public static List<Track> pick(List<Track> lib, Track seed,
                                   Set<String> excludePaths, int limit, Random rnd) {
        List<Track> out = new ArrayList<Track>();
        if (lib == null || seed == null || limit <= 0) return out;
        final String artist = norm(seed.artist, "未知艺人");
        final String genre = norm(seed.genre, "未知");
        final String album = norm(seed.album, "未知专辑");

        List<Track> cands = new ArrayList<Track>();
        for (Track t : lib) {
            if (t == null || t.path == null || t.path.length() == 0) continue;
            if (t.path.equals(seed.path)) continue;
            if (excludePaths != null && excludePaths.contains(t.path)) continue;
            cands.add(t);
        }
        if (cands.isEmpty()) return out;

        // 先打乱，再做稳定排序：同分的歌每次顺序不同，自动续播不会永远同一批
        if (rnd != null) Collections.shuffle(cands, rnd);
        Collections.sort(cands, new Comparator<Track>() {
            @Override
            public int compare(Track a, Track b) {
                int d = score(b, artist, genre, album) - score(a, artist, genre, album);
                if (d != 0) return d;
                if (a.playCount != b.playCount) return b.playCount - a.playCount;
                return a.displayTitle().compareToIgnoreCase(b.displayTitle());
            }
        });

        for (int i = 0; i < cands.size() && out.size() < limit; i++) out.add(cands.get(i));
        return out;
    }

    private static int score(Track t, String artist, String genre, String album) {
        int s = 0;
        if (artist.length() > 0 && artist.equals(norm(t.artist, "未知艺人"))) s += 4;
        if (genre.length() > 0 && genre.equals(norm(t.genre, "未知"))) s += 3;
        if (album.length() > 0 && album.equals(norm(t.album, "未知专辑"))) s += 1;
        if (t.playCount > 0) s += 1;
        return s;
    }

    private static String norm(String s, String unknown) {
        if (s == null) return "";
        String v = s.trim().toLowerCase(java.util.Locale.US);
        if (v.length() == 0 || v.equals(unknown.toLowerCase(java.util.Locale.US))) return "";
        return v;
    }
}
