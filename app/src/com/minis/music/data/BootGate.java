package com.minis.music.data;

/**
 * 「两件事都准备好了再做」的开关。
 *
 * 解决的问题：恢复上次播放的功能需要两个异步条件同时成立 ——
 *   1. 曲库扫描完成（要知道每首歌的真实元信息）
 *   2. 播放服务连接上（要能拿到队列）
 * 它们的先后顺序**不确定**：服务可能先连上（BIND_AUTO_CREATE 很快），
 * 也可能扫描先完成（有缓存时很快）。
 *
 * 之前是在两个地方各写一句 `if (xxx != null) patchQueue()`，
 * 靠"两边都试一次"糊过去 —— 结果两边都可能跑在对方还没就绪的时候，
 * 就出现"歌名显示成路径、封面空白"（用户实际遇到过）。
 *
 * 这里把「等两个都到齐」显式化：谁后到谁触发，只执行一次。
 */
public final class BootGate {

    private boolean libraryReady;
    private boolean serviceReady;
    private Runnable action;

    /** 每次 reset 递增，用来保证"同一个就绪窗口只执行一次" */
    private int generation;
    private int firedInGeneration = -1;

    /** 设置两个条件都满足时要跑的动作（可以重复设置，会替换掉旧的） */
    public void setAction(Runnable r) {
        action = r;
        fire();          // 可能设置时就已经满足条件了
    }

    public void libraryReady() {
        libraryReady = true;
        fire();
    }

    public void serviceReady() {
        serviceReady = true;
        fire();
    }

    /** 服务被杀 —— 下次连上要重新跑一遍（新服务会重新恢复队列） */
    public void resetService() {
        serviceReady = false;
        generation++;
    }

    /** 重新扫描曲库 —— 元信息变了，队列需要重新对齐 */
    public void resetLibrary() {
        libraryReady = false;
        generation++;
    }

    public boolean isReady() {
        return libraryReady && serviceReady;
    }

    public boolean hasFired() {
        return firedInGeneration == generation;
    }

    private void fire() {
        if (!libraryReady || !serviceReady) return;
        if (action == null) return;
        if (firedInGeneration == generation) return;     // 这一轮已经跑过

        firedInGeneration = generation;
        try {
            action.run();
        } catch (Throwable e) {
            com.minis.music.util.CrashLog.soft("BootGate.fire", e);
        }
    }
}
