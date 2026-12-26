package com.minis.music.play;

import com.minis.music.data.Track;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;

/**
 * 播放队列：负责顺序、随机、循环。纯逻辑，不碰 Android，可在 JVM 单测。
 *
 * repeat: 0 = 关（播完停在最后）, 1 = 全部循环, 2 = 单曲循环
 */
public class Queue {

    public static final int REPEAT_OFF = 0;
    public static final int REPEAT_ALL = 1;
    public static final int REPEAT_ONE = 2;

    private final List<Track> order = new ArrayList<>();
    /** 未随机时的稳定顺序；关闭随机时恢复它，而不是按路径重新排序。 */
    private final List<Track> original = new ArrayList<>();
    private final Random random;
    private int pos = -1;
    private boolean shuffle = false;
    private int repeat = REPEAT_ALL;

    public Queue() {
        this(new Random());
    }

    public Queue(Random r) {
        random = r;
    }

    /**
     * 换队列。
     *
     * @param keepShuffle 是否保留随机模式。
     *
     * 这里的选择很关键：如果无条件 `if (shuffle) applyShuffle()`，
     * 那用户开着随机时从列表点某一首歌，队列会被立刻打乱 ——
     * 他点的是"播放这一首"，结果"下一首"变成随机的另一首，完全不符合预期。
     *
     * 所以：**用户明确点了某首歌播放 → 释放随机**（他想要的是"从这里往后顺序播"）；
     * 只有"随机播放全部"这种入口才显式开随机。
     */
    public void setList(List<Track> tracks, int startIndex, boolean keepShuffle) {
        order.clear();
        original.clear();
        if (tracks != null) {
            order.addAll(tracks);
            original.addAll(tracks);
        }
        pos = (startIndex >= 0 && startIndex < order.size())
                ? startIndex : (order.isEmpty() ? -1 : 0);
        shuffle = keepShuffle;
        if (shuffle) applyShuffle();
    }

    /** 兼容旧调用：默认释放随机（点歌播放的语义） */
    public void setList(List<Track> tracks, int startIndex) {
        setList(tracks, startIndex, false);
    }

    public int size() {
        return order.size();
    }

    public boolean isEmpty() {
        return order.isEmpty();
    }

    public int index() {
        return pos;
    }

    public Track current() {
        return (pos >= 0 && pos < order.size()) ? order.get(pos) : null;
    }

    public List<Track> list() {
        return Collections.unmodifiableList(order);
    }

    public Track at(int i) {
        return (i >= 0 && i < order.size()) ? order.get(i) : null;
    }

    /** 用户点「下一首」：即使单曲循环也要换歌 */
    /** 队列增强：插入到当前歌曲之后。 */
    public void insertNext(Track t) {
        if (t == null) return;
        if (order.isEmpty()) { order.add(t); original.add(t); pos = 0; return; }
        int at = Math.min(order.size(), Math.max(0, pos + 1));
        order.add(at, t);
        int oi = identityIndex(original, current());
        if (oi >= 0) original.add(Math.min(original.size(), oi + 1), t); else original.add(t);
    }

    /** 从队列移除指定位置；当前播放歌曲不可移除。 */
    public Track removeAt(int i) {
        if (i < 0 || i >= order.size() || i == pos) return null;
        Track removed = order.remove(i);
        int oi = identityIndex(original, removed);
        if (oi >= 0) original.remove(oi);
        if (i < pos) pos--;
        return removed;
    }

    public Track removeNext() {
        return (pos >= 0 && pos + 1 < order.size()) ? removeAt(pos + 1) : null;
    }

    /** 队列增强：添加到队列末尾。 */
    public void append(Track t) {
        if (t == null) return;
        order.add(t);
        original.add(t);
        if (pos < 0) pos = 0;
    }

    /** 仅预览下一首，不移动队列位置。 */
    public Track peekNext() {
        if (order.isEmpty() || pos < 0) return null;
        if (pos + 1 < order.size()) return order.get(pos + 1);
        return repeat == REPEAT_OFF ? null : order.get(0);
    }

    public Track next() {
        if (order.isEmpty()) return null;
        if (pos + 1 < order.size()) {
            pos++;
        } else if (repeat == REPEAT_OFF) {
            return null;
        } else {
            pos = 0;
        }
        return current();
    }

    /** 自动播完：单曲循环时原地重播 */
    public Track advanceAuto() {
        if (order.isEmpty()) return null;
        if (repeat == REPEAT_ONE) return current();
        return next();
    }

    public Track prev() {
        if (order.isEmpty()) return null;
        if (pos > 0) {
            pos--;
        } else if (repeat == REPEAT_OFF) {
            return null;
        } else {
            pos = order.size() - 1;
        }
        return current();
    }

    /**
     * 拖动重排。当前播放位置要跟着移动，否则重排后"下一首"会跳错。
     *
     * @return 重排后当前曲目的新下标（-1 表示队列为空）
     */
    public int moveItem(int from, int to) {
        if (from < 0 || to < 0 || from >= order.size() || to >= order.size()) return pos;
        Track cur = current();
        Track moved = order.remove(from);
        order.add(to, moved);
        // 修正 pos
        if (pos == from) {
            pos = to;
        } else if (from < pos && to >= pos) {
            pos--;
        } else if (from > pos && to <= pos) {
            pos++;
        }
        // 双保险：如果当前曲目还能找到，就用它的实际位置
        if (cur != null) {
            int idx = order.indexOf(cur);
            if (idx >= 0) pos = idx;
        }
        // 非随机状态下的手动重排就是新的稳定顺序。
        if (!shuffle) {
            original.clear();
            original.addAll(order);
        }
        return pos;
    }

    /** 替换第 i 首（元信息补齐用，不改变顺序和位置） */
    public void replaceAt(int i, Track t) {
        if (t == null || i < 0 || i >= order.size()) return;
        Track old = order.get(i);
        order.set(i, t);
        int oi = identityIndex(original, old);
        if (oi >= 0) original.set(oi, t);
    }

    /** 替换当前曲目对象（元信息补齐后用，不改变顺序和位置） */
    public void replaceCurrent(Track t) {
        if (t == null) return;
        int cur = index();
        if (cur < 0 || cur >= order.size()) return;
        Track old = order.get(cur);
        order.set(cur, t);
        int oi = identityIndex(original, old);
        if (oi >= 0) original.set(oi, t);
    }

    private static int identityIndex(List<Track> list, Track target) {
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i) == target) return i;
        }
        return target == null ? -1 : list.indexOf(target);
    }

    public Track jumpTo(int i) {
        if (i < 0 || i >= order.size()) return null;
        pos = i;
        return current();
    }

    public boolean isShuffle() {
        return shuffle;
    }

    public void setShuffle(boolean on) {
        if (shuffle == on) return;
        shuffle = on;
        if (on) {
            applyShuffle();
        } else {
            // 关随机时恢复进入随机前的稳定顺序，当前歌曲保持不变。
            Track cur = current();
            order.clear();
            order.addAll(original);
            int idx = identityIndex(order, cur);
            if (idx < 0 && cur != null) {
                // 极端情况：当前歌曲不在原始列表里（例如外部替换对象）。
                for (int i = 0; i < order.size(); i++) {
                    if (cur.path != null && cur.path.equals(order.get(i).path)) {
                        idx = i;
                        break;
                    }
                }
                if (idx < 0) {
                    order.add(cur);
                    idx = order.size() - 1;
                }
            }
            pos = cur == null ? (order.isEmpty() ? -1 : 0) : idx;
        }
    }

    private void applyShuffle() {
        Track cur = current();
        List<Track> rest = new ArrayList<>(order);
        if (cur != null) rest.remove(cur);
        Collections.shuffle(rest, random);
        order.clear();
        if (cur != null) order.add(cur);
        order.addAll(rest);
        pos = cur == null ? -1 : 0;
    }

    public int repeat() {
        return repeat;
    }

    public void setRepeat(int mode) {
        repeat = mode;
    }
}
