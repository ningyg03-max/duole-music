package com.minis.music.data;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/** 一张专辑：由 albumKey 相同的曲目聚合而成。 */
public class Album {
    public String name = "";
    public String artist = "";
    public String key = "";
    public final List<Track> tracks = new ArrayList<>();

    public Track cover() {
        return tracks.isEmpty() ? null : tracks.get(0);
    }

    public int count() {
        return tracks.size();
    }

    public int totalMs() {
        int sum = 0;
        for (Track t : tracks) sum += Math.max(0, t.durationMs);
        return sum;
    }

    public String durationText() {
        int sec = totalMs() / 1000;
        int m = sec / 60;
        if (m >= 60) return (m / 60) + " 小时 " + (m % 60) + " 分钟";
        return m + " 分钟";
    }

    public void sortTracks() {
        Collections.sort(tracks, new Comparator<Track>() {
            @Override
            public int compare(Track a, Track b) {
                if (a.trackNo > 0 && b.trackNo > 0 && a.trackNo != b.trackNo) {
                    return a.trackNo - b.trackNo;
                }
                if (a.trackNo > 0 && b.trackNo == 0) return -1;
                if (a.trackNo == 0 && b.trackNo > 0) return 1;
                return a.displayTitle().compareToIgnoreCase(b.displayTitle());
            }
        });
    }
}
