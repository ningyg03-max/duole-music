package com.minis.music.data;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 一位艺人：名下全部曲目与专辑。 */
public class Artist {
    public String name = "";
    public final List<Track> tracks = new ArrayList<>();
    public final List<Album> albums = new ArrayList<>();

    public Track cover() {
        for (Track t : tracks) if (t.hasArt) return t;
        return tracks.isEmpty() ? null : tracks.get(0);
    }

    public String subtitle() {
        StringBuilder sb = new StringBuilder();
        sb.append(tracks.size()).append(" 首歌");
        if (!albums.isEmpty()) sb.append(" · ").append(albums.size()).append(" 张专辑");
        return sb.toString();
    }

    public static Map<String, Artist> group(List<Track> tracks) {
        Map<String, Artist> map = new LinkedHashMap<>();
        for (Track t : tracks) {
            String name = t.displayArtist();
            Artist a = map.get(name);
            if (a == null) {
                a = new Artist();
                a.name = name;
                map.put(name, a);
            }
            a.tracks.add(t);
        }
        // 回填专辑
        for (Artist a : map.values()) {
            Map<String, Album> am = new HashMap<>();
            for (Track t : a.tracks) {
                String k = t.albumKey();
                Album al = am.get(k);
                if (al == null) {
                    al = new Album();
                    al.key = k;
                    al.name = t.displayAlbum();
                    al.artist = a.name;
                    am.put(k, al);
                }
                al.tracks.add(t);
            }
            for (Album al : am.values()) {
                al.sortTracks();
                a.albums.add(al);
            }
        }
        return map;
    }
}
