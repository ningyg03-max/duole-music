package com.minis.music.data;

import android.content.Context;

import com.minis.music.util.AppExecutors;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * 应用级曲库与用户数据仓库。
 *
 * 它只保存「状态」和「持久化入口」，不持有 Activity/View：
 *   - Library：扫描结果与专辑/艺人索引
 *   - PlaylistStore：播放列表与“我喜欢”
 *   - 索引缓存、响度分析的持久化
 *
 * MainActivity 和 PlayerService 通过这里共享同一份曲目对象；扫描结果替换后
 * 由监听器通知 UI 刷新，避免界面、服务和磁盘缓存各维护一份状态。
 */
public final class MusicRepository {
    public static final int CHANGE_LIBRARY = 1;
    public static final int CHANGE_PLAYLISTS = 2;

    public interface Listener {
        void onRepositoryChanged(int flags);
    }

    private final Context appContext;
    private final Library library = new Library();
    private final PlaylistStore playlists = new PlaylistStore();
    private final LibraryScanController scanner;
    private final CopyOnWriteArrayList<Listener> listeners = new CopyOnWriteArrayList<>();
    private final Object indexLock = new Object();

    public MusicRepository(Context context) {
        appContext = context.getApplicationContext();
        scanner = new LibraryScanController(appContext, this);
    }

    public void initialize() {
        playlists.load(appContext);
        installLoudnessHolder();
    }

    public Library library() {
        return library;
    }

    public PlaylistStore playlists() {
        return playlists;
    }

    public LibraryScanController scanner() {
        return scanner;
    }

    public boolean isScanning() {
        return scanner.isRunning();
    }

    /** 扫描完成：一次性替换曲库、刷新派生索引并写回缓存。主线程调用。 */
    public void replaceTracks(List<Track> tracks) {
        synchronized (indexLock) {
            library.setTracks(tracks);
            TrackIndex.save(appContext, library.tracks);
        }
        notifyChanged(CHANGE_LIBRARY);
    }

    /** 元信息/封面/响度变化后重建专辑与艺人索引，不重新扫描。 */
    public void refreshDerived() {
        synchronized (indexLock) {
            library.setTracks(library.tracks);
            TrackIndex.save(appContext, library.tracks);
        }
        notifyChanged(CHANGE_LIBRARY);
    }

    public void persistIndex() {
        synchronized (indexLock) {
            TrackIndex.save(appContext, library.tracks);
        }
    }

    public void savePlaylists() {
        playlists.save(appContext);
        notifyChanged(CHANGE_PLAYLISTS);
    }

    /** 后台线程可安全调用：按路径找当前曲目。 */
    public Track findTrack(String path) {
        if (path == null) return null;
        synchronized (indexLock) {
            for (Track t : library.tracks) {
                if (path.equals(t.path)) return t;
            }
        }
        return null;
    }

    public void addListener(Listener l) {
        if (l != null && !listeners.contains(l)) listeners.add(l);
    }

    public void removeListener(Listener l) {
        listeners.remove(l);
    }

    private void notifyChanged(final int flags) {
        AppExecutors.main(new Runnable() {
            @Override
            public void run() {
                for (Listener l : listeners) {
                    try {
                        l.onRepositoryChanged(flags);
                    } catch (Throwable e) {
                        com.minis.music.util.CrashLog.soft("Repository.notify", e);
                    }
                }
            }
        });
    }

    private void installLoudnessHolder() {
        Loudness.setHolder(new Loudness.Holder() {
            @Override
            public Track find(Context c, String path) {
                return findTrack(path);
            }

            @Override
            public void persist(Context c) {
                persistIndex();
            }
        });
    }
}
