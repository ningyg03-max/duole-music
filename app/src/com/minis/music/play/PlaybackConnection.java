package com.minis.music.play;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.IBinder;

import com.minis.music.util.CrashLog;

import java.util.ArrayDeque;

/**
 * Activity 与 PlayerService 之间的绑定封装。
 *
 * 解决两个老问题：
 *   1. 服务尚未连上时用户点播放，旧逻辑只 toast 并丢弃操作；
 *      这里把操作排进 pending，连接成功后立即执行，无需再点一次。
 *   2. bind/unbind/断线重连逻辑散落在 MainActivity 生命周期里；
 *      现在由该类统一管理。
 */
public final class PlaybackConnection {
    public interface Listener {
        void onConnected(PlayerService service);
        void onDisconnected();
    }

    public interface Task {
        void run(PlayerService service) throws Exception;
    }

    private final Context appContext;
    private final ArrayDeque<Task> pending = new ArrayDeque<>();
    private Listener listener;
    private PlayerService service;
    private boolean bound;
    private boolean binding;
    private boolean open;

    private final ServiceConnection connection = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, IBinder binder) {
            binding = false;
            bound = true;
            if (!open) {
                try {
                    appContext.unbindService(this);
                } catch (Throwable ignored) {}
                bound = false;
                return;
            }
            service = ((PlayerService.LocalBinder) binder).service();
            CrashLog.log("UI", "onServiceConnected OK");
            if (listener != null) listener.onConnected(service);
            flushPending();
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            service = null;
            bound = false;
            binding = false;
            CrashLog.log("UI", "onServiceDisconnected —— 服务被杀");
            if (listener != null) listener.onDisconnected();
        }
    };

    public PlaybackConnection(Context context) {
        appContext = context.getApplicationContext();
    }

    public PlayerService service() {
        return service;
    }

    public void start(Listener l) {
        open = true;
        listener = l;
        ensureBound();
    }

    public void stop() {
        open = false;
        listener = null;
        pending.clear();
        if (bound || binding) {
            try {
                appContext.unbindService(connection);
            } catch (Throwable e) {
                CrashLog.soft("PlaybackConnection.stop", e);
            }
        }
        bound = false;
        binding = false;
        service = null;
    }

    public boolean ensureBound() {
        if (!open) return false;
        if (service != null) return true;
        if (binding) return false;
        binding = true;
        try {
            Intent intent = new Intent(appContext, PlayerService.class);
            boolean ok = appContext.bindService(intent, connection, Context.BIND_AUTO_CREATE);
            if (!ok) binding = false;
            return ok;
        } catch (Throwable e) {
            binding = false;
            CrashLog.log("UI", "bindService 失败: " + e);
            return false;
        }
    }

    /**
     * 服务已连接则立即执行并返回 true；否则排队等待连接后执行并返回 false。
     * 必须在主线程调用。
     */
    public boolean run(Task task) {
        if (task == null) return true;
        PlayerService s = service;
        if (s != null) {
            execute(task, s);
            return true;
        }
        pending.addLast(task);
        ensureBound();
        return false;
    }

    private void flushPending() {
        PlayerService s = service;
        if (s == null) return;
        while (!pending.isEmpty()) execute(pending.removeFirst(), s);
    }

    private void execute(Task task, PlayerService s) {
        try {
            task.run(s);
        } catch (Throwable e) {
            CrashLog.soft("PlaybackConnection.task", e);
        }
    }
}
