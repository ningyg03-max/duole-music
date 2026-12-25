package com.minis.music.data;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** 内存曲库视图：曲目 / 专辑 / 艺人 三份索引 + 搜索。 */
public class Library {

    public final List<Track> tracks = new ArrayList<>();
    public final List<Album> albums = new ArrayList<>();
    public final List<Artist> artists = new ArrayList<>();
    private final Map<String, Album> albumByKey = new LinkedHashMap<>();

    public void setTracks(List<Track> list) {
        // 传进来的可能就是 tracks 自己（调用方常写 setTracks(library.tracks)）。
        // 直接 clear 再 addAll(list) 会把曲库清空 —— 这个是真实的踩过的坑。
        if (list == tracks) {
            rebuild();      // 只重建派生数据，不动曲目本身
            return;
        }
        List<Track> copy = list == null ? new ArrayList<Track>() : new ArrayList<>(list);
        tracks.clear();
        tracks.addAll(copy);
        rebuild();
    }

    private void rebuild() {
        byPath = null;
        albumByKey.clear();
        albums.clear();
        for (Track t : tracks) {
            String k = t.albumKey();
            Album a = albumByKey.get(k);
            if (a == null) {
                a = new Album();
                a.key = k;
                a.name = t.displayAlbum();
                a.artist = t.albumArtist != null && t.albumArtist.length() > 0
                        ? t.albumArtist : t.displayArtist();
                albumByKey.put(k, a);
                albums.add(a);
            }
            a.tracks.add(t);
        }
        for (Album a : albums) a.sortTracks();

        // 专辑排序：标题
        Collections.sort(albums, new Comparator<Album>() {
            @Override
            public int compare(Album a, Album b) {
                return a.name.compareToIgnoreCase(b.name);
            }
        });

        Map<String, Artist> am = Artist.group(tracks);
        artists.clear();
        artists.addAll(am.values());
        Collections.sort(artists, new Comparator<Artist>() {
            @Override
            public int compare(Artist a, Artist b) {
                return a.name.compareToIgnoreCase(b.name);
            }
        });
    }

    public boolean isEmpty() {
        return tracks.isEmpty();
    }

    /** 按路径找曲目（播放列表靠路径引用曲目） */
    public Track findByPath(String path) {
        if (path == null) return null;
        if (byPath == null) {
            byPath = new HashMap<>();
            for (Track t : tracks) byPath.put(t.path, t);
        }
        return byPath.get(path);
    }

    private Map<String, Track> byPath;

    /** 最近添加：按文件 mtime 倒序 */
    public List<Album> recentAlbums(int limit) {
        List<Album> copy = new ArrayList<>(albums);
        Collections.sort(copy, new Comparator<Album>() {
            @Override
            public int compare(Album a, Album b) {
                return Long.compare(newest(b), newest(a));
            }
        });
        return copy.size() > limit ? copy.subList(0, limit) : copy;
    }

    private long newest(Album a) {
        long m = 0;
        for (Track t : a.tracks) m = Math.max(m, t.mtime);
        return m;
    }

    /** 三路合并搜索：歌名 / 艺人 / 专辑，按匹配强度排序 */
    /**
     * 常听曲目：只返回听过的（playCount > 0），按次数降序；
     * 次数相同按最后播放时间降序（最近听的靠前）。
     *
     * 听得多的在前、很久没听的在后 —— 这是"我常听什么"的答案。
     */
    public List<Track> mostPlayed() {
        List<Track> hits = new ArrayList<>();
        for (Track t : tracks) {
            if (t.playCount > 0) hits.add(t);
        }
        Collections.sort(hits, new Comparator<Track>() {
            @Override
            public int compare(Track a, Track b) {
                if (a.playCount != b.playCount) return b.playCount - a.playCount;
                if (a.lastPlayedAt != b.lastPlayedAt) {
                    return Long.compare(b.lastPlayedAt, a.lastPlayedAt);
                }
                return a.displayTitle().compareToIgnoreCase(b.displayTitle());
            }
        });
        return hits;
    }

    public List<Track> search(String q) {
        String k = q == null ? "" : q.trim().toLowerCase(Locale.ROOT);
        if (k.length() == 0) return new ArrayList<>();
        List<Scored> hits = new ArrayList<>();
        for (Track t : tracks) {
            double s = 0;
            String title = t.displayTitle().toLowerCase(Locale.ROOT);
            String artist = t.displayArtist().toLowerCase(Locale.ROOT);
            String album = t.displayAlbum().toLowerCase(Locale.ROOT);
            if (title.equals(k)) s = 100;
            else if (title.startsWith(k)) s = 80;
            else if (title.contains(k)) s = 60;
            else if (artist.equals(k)) s = 55;
            else if (artist.startsWith(k)) s = 45;
            else if (artist.contains(k)) s = 35;
            else if (album.equals(k)) s = 30;
            else if (album.contains(k)) s = 20;
            if (s > 0) hits.add(new Scored(t, s));
        }
        Collections.sort(hits, new Comparator<Scored>() {
            @Override
            public int compare(Scored a, Scored b) {
                if (a.score != b.score) return Double.compare(b.score, a.score);
                return a.track.displayTitle().compareToIgnoreCase(b.track.displayTitle());
            }
        });
        List<Track> out = new ArrayList<>(hits.size());
        for (Scored s : hits) out.add(s.track);
        return out;
    }

    /** 搜索结果里出现的专辑（去重，限 6 张） */
    /** 按艺人名搜索（只在本页范围内，不混入专辑/歌曲） */
    public List<Artist> searchArtists(String q) {
        String k = q == null ? "" : q.trim().toLowerCase(Locale.ROOT);
        if (k.length() == 0) return new ArrayList<>();
        List<Artist> hits = new ArrayList<>();
        for (Artist a : artists) {
            String name = a.name == null ? "" : a.name.toLowerCase(Locale.ROOT);
            if (name.contains(k)) hits.add(a);
        }
        return hits;
    }

    public List<Album> searchAlbums(String q) {
        String k = q == null ? "" : q.trim().toLowerCase(Locale.ROOT);
        List<Album> out = new ArrayList<>();
        if (k.length() == 0) return out;
        for (Album a : albums) {
            if (a.name.toLowerCase(Locale.ROOT).contains(k)
                    || a.artist.toLowerCase(Locale.ROOT).contains(k)) {
                out.add(a);
                if (out.size() >= 6) break;
            }
        }
        return out;
    }

    private static class Scored {
        final Track track;
        final double score;

        Scored(Track t, double s) {
            track = t;
            score = s;
        }
    }
}
