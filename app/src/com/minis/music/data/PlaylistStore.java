package com.minis.music.data;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * 播放列表仓库：内存 + JSON 持久化。
 * 写文件用「先写 .tmp 再 rename」，避免写一半被杀导致文件损坏。
 */
public final class PlaylistStore {

    private static final int VERSION = 1;
    private static final String FILE_NAME = "playlists.json";

    private final List<Playlist> lists = new ArrayList<>();

    public static File file(Context c) {
        return new File(c.getFilesDir(), FILE_NAME);
    }

    public List<Playlist> all() {
        return lists;
    }

    public boolean isEmpty() {
        return lists.isEmpty();
    }

    public Playlist byId(String id) {
        for (Playlist p : lists) {
            if (p.id.equals(id)) return p;
        }
        return null;
    }

    public Playlist create(String name) {
        String n = (name == null ? "" : name.trim());
        if (n.length() == 0) n = "新建播放列表";
        n = uniqueName(n);
        Playlist p = new Playlist(n);
        lists.add(0, p);          // 新的排最前面
        return p;
    }

    /** 「我喜欢」是内置列表，固定 ID，不会被重命名或删除 */
    public static final String FAVORITES_ID = "favorites";
    public static final String FAVORITES_NAME = "我喜欢";

    /** 取「我喜欢」列表，没有就创建 */
    public Playlist favorites() {
        Playlist p = byId(FAVORITES_ID);
        if (p != null) return p;
        p = new Playlist(FAVORITES_NAME);
        p.id = FAVORITES_ID;
        lists.add(0, p);
        return p;
    }

    /** 是否已收藏 */
    public boolean isFavorite(String path) {
        Playlist p = byId(FAVORITES_ID);
        return p != null && p.contains(path);
    }

    /** 收藏 / 取消收藏，返回新的收藏状态 */
    public boolean toggleFavorite(String path) {
        Playlist p = favorites();
        if (p.contains(path)) {
            p.remove(path);
            return false;
        }
        p.addAll(java.util.Collections.singletonList(path));
        return true;
    }

    /** 重名自动加序号：我的歌单 / 我的歌单 2 / 我的歌单 3 */
    private String uniqueName(String base) {
        if (findByName(base) == null) return base;
        for (int i = 2; i < 1000; i++) {
            String cand = base + " " + i;
            if (findByName(cand) == null) return cand;
        }
        return base + " " + System.currentTimeMillis();
    }

    public Playlist findByName(String name) {
        for (Playlist p : lists) {
            if (p.name.equals(name)) return p;
        }
        return null;
    }

    public boolean delete(String id) {
        if (FAVORITES_ID.equals(id)) return false;   // 内置列表不能删
        Playlist p = byId(id);
        if (p == null) return false;
        return lists.remove(p);
    }

    public boolean rename(String id, String newName) {
        if (FAVORITES_ID.equals(id)) return false;   // 内置列表不能改名
        Playlist p = byId(id);
        if (p == null) return false;
        String n = newName == null ? "" : newName.trim();
        if (n.length() == 0) return false;
        if (!n.equals(p.name) && findByName(n) != null) return false;   // 重名拒绝
        p.name = n;
        p.updatedAt = System.currentTimeMillis();
        return true;
    }

    /** 移到首位（最近使用优先） */
    public void bump(String id) {
        Playlist p = byId(id);
        if (p == null) return;
        lists.remove(p);
        lists.add(0, p);
    }

    // ---------------------------------------------------------------- 持久化
    public void load(Context c) {
        lists.clear();
        File f = file(c);
        if (!f.exists()) return;
        try {
            JSONObject root = new JSONObject(readAll(f));
            if (root.optInt("v") != VERSION) return;
            JSONArray arr = root.optJSONArray("lists");
            if (arr == null) return;
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                Playlist p = new Playlist();
                p.id = o.optString("id");
                p.name = o.optString("name");
                p.createdAt = o.optLong("createdAt");
                p.updatedAt = o.optLong("updatedAt");
                if (p.id.length() == 0) p.id = java.util.UUID.randomUUID().toString();
                if (p.name.length() == 0) p.name = "未命名";
                JSONArray ps = o.optJSONArray("paths");
                if (ps != null) {
                    for (int j = 0; j < ps.length(); j++) {
                        String path = ps.optString(j);
                        if (path != null && path.length() > 0) p.paths.add(path);
                    }
                }
                lists.add(p);
            }
        } catch (Exception ignored) {
            lists.clear();
        }
    }

    public void save(Context c) {
        try {
            JSONArray arr = new JSONArray();
            for (Playlist p : lists) {
                JSONObject o = new JSONObject();
                o.put("id", p.id);
                o.put("name", p.name);
                o.put("createdAt", p.createdAt);
                o.put("updatedAt", p.updatedAt);
                JSONArray ps = new JSONArray();
                for (String path : p.paths) ps.put(path);
                o.put("paths", ps);
                arr.put(o);
            }
            JSONObject root = new JSONObject();
            root.put("v", VERSION);
            root.put("lists", arr);
            writeAll(file(c), root.toString());
        } catch (Exception ignored) {
        }
    }

    private static String readAll(File f) throws Exception {
        FileInputStream in = new FileInputStream(f);
        try {
            ByteArrayOutputStream bo = new ByteArrayOutputStream(
                    (int) Math.max(1024, f.length()));
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
            return new String(bo.toByteArray(), "UTF-8");
        } finally {
            in.close();
        }
    }

    private static void writeAll(File f, String s) throws Exception {
        File tmp = new File(f.getAbsolutePath() + ".tmp");
        FileOutputStream out = new FileOutputStream(tmp);
        try {
            out.write(s.getBytes("UTF-8"));
            out.flush();
        } finally {
            out.close();
        }
        if (f.exists() && !f.delete()) {
            // 删不掉就直接覆盖
        }
        if (!tmp.renameTo(f)) {
            FileOutputStream o2 = new FileOutputStream(f);
            try {
                o2.write(s.getBytes("UTF-8"));
            } finally {
                o2.close();
            }
            tmp.delete();
        }
    }
}
