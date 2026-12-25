package com.minis.music.data;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * 一个播放列表。只存路径，不存 Track 对象——
 * 曲库重扫后 Track 会重建，存路径才能保证引用不失效。
 */
public class Playlist {

    public String id = "";
    public String name = "";
    public long createdAt;
    public long updatedAt;
    /** 按加入顺序保存的音频文件绝对路径 */
    public final List<String> paths = new ArrayList<>();

    public Playlist() {}

    public Playlist(String name) {
        this.id = UUID.randomUUID().toString();
        this.name = name;
        this.createdAt = System.currentTimeMillis();
        this.updatedAt = this.createdAt;
    }

    public int size() {
        return paths.size();
    }

    public boolean isEmpty() {
        return paths.isEmpty();
    }

    public boolean contains(String path) {
        return path != null && paths.contains(path);
    }

    /**
     * 添加曲目，返回实际加入的数量（重复的不加）。
     * 这样界面可以区分「加进去了」和「本来就有」。
     */
    public int addAll(List<String> newPaths) {
        if (newPaths == null || newPaths.isEmpty()) return 0;
        int added = 0;
        for (String p : newPaths) {
            if (p == null || p.length() == 0) continue;
            if (paths.contains(p)) continue;
            paths.add(p);
            added++;
        }
        if (added > 0) updatedAt = System.currentTimeMillis();
        return added;
    }

    /** 拖动重排：把 from 位置的歌移到 to */
    public void moveItem(int from, int to) {
        if (from < 0 || to < 0 || from >= paths.size() || to >= paths.size()) return;
        if (from == to) return;
        String p = paths.remove(from);
        paths.add(to, p);
        updatedAt = System.currentTimeMillis();
    }

    public boolean remove(String path) {
        boolean ok = paths.remove(path);
        if (ok) updatedAt = System.currentTimeMillis();
        return ok;
    }

    /** 按当前顺序把路径映射成曲目列表；曲库里已不存在的路径自动跳过 */
    public List<Track> resolve(Library library) {
        List<Track> out = new ArrayList<>(paths.size());
        for (String p : paths) {
            Track t = library.findByPath(p);
            if (t != null) out.add(t);
        }
        return out;
    }

    /** 曲库里已失效（文件被删/移走）的条目数 */
    public int missingCount(Library library) {
        int n = 0;
        for (String p : paths) {
            if (library.findByPath(p) == null) n++;
        }
        return n;
    }

    public int totalMs(Library library) {
        int sum = 0;
        for (Track t : resolve(library)) sum += Math.max(0, t.durationMs);
        return sum;
    }
}
