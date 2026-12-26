package com.minis.music.ui;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.view.GestureDetector;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.io.File;

import com.minis.music.R;
import com.minis.music.data.LrcParser;
import com.minis.music.data.Track;
import com.minis.music.play.PlayerService;
import com.minis.music.play.Queue;
import com.minis.music.util.Blur;
import com.minis.music.util.ColorPicker;
import com.minis.music.util.CoverStore;

/**
 * 全屏 Now Playing。整个页面是一个 ViewGroup，自己管背景、手势、进度刷新。
 *
 * 三个视觉关键：
 *  1. 背景 = 封面模糊 + 封面主色渐变（主色自己从 48x48 缩略图算）
 *  2. 进度条常态细线，按下变粗并显示滑块
 *  3. 下拉收起（跟手位移 + 缩放），封面左右滑切歌
 */
public class NowPlayingView extends FrameLayout {

    public interface Host {
        void onRequestClose();

        /** 点 ⋯ 打开菜单（队列 / 联网补全） */
        void onRequestQueue();

        /** 点 ☆ 收藏 / 取消收藏 */
        void onToggleFavorite();

        /** 打开正在播放更多菜单 */
        void onRequestMenu();
    }

    private Host host;
    private PlayerService svc;

    private ImageView bg;
    private View scrim;
    private LinearLayout content;
    private CoverView cover;
    private TextView title, artist, elapsed, remain, play, prev, next, source;
    private ImageView shuffleBtn, repeatBtn;
    private View close, more;
    private String lyricsLine = "";
    private Scrubber scrubber;
    private View upNextBar;
    private CoverView upNextCover;
    private TextView upNextTitle, upNextArtist;
    private LyricsView lyrics;
    private boolean lyricsMode = false;
    private int lyricUserOffset = 0;
    private LrcParser.Lrc loadedLrc;
    private String lrcForPath = "";


    private final Handler main = new Handler(Looper.getMainLooper());
    private Track boundTrack;

    // 时钟外推：某些机型 getCurrentPosition() 只按秒跳，直接读会让进度一顿一顿
    private int lastPos;
    private long lastPosNano;
    private boolean wasPlaying;

    // 手势
    private float downY, downX;
    private float lastY, velocityY;
    private long lastMoveTime;
    private boolean dragging;
    private int touchSlop;

    public NowPlayingView(Context c) {
        super(c);
        LayoutInflater.from(c).inflate(R.layout.page_nowplaying, this, true);
        init();
    }

    /** XML 里的自定义 View 必须提供这个构造，否则 LayoutInflater 直接崩 */
    public NowPlayingView(Context c, android.util.AttributeSet a) {
        super(c, a);
        LayoutInflater.from(c).inflate(R.layout.page_nowplaying, this, true);
        init();
    }

    private void init() {
        setClickable(true);
        // 播放页底色固定深色，不跟主题。
        // 浅色主题下 @color/bg 是纯白，而歌词是白字、封面渐变是深色 ——
        // 一旦封面没加载出来就会露出整屏白底，看起来像"白板"。
        setBackgroundColor(0xFF0B0B0F);
        touchSlop = ViewConfiguration.get(getContext()).getScaledTouchSlop();

        bg = (ImageView) findViewById(R.id.npBg);
        scrim = findViewById(R.id.npScrim);
        content = (LinearLayout) findViewById(R.id.npContent);
        cover = (CoverView) findViewById(R.id.npCover);
        title = (TextView) findViewById(R.id.npTitle);
        artist = (TextView) findViewById(R.id.npArtist);
        elapsed = (TextView) findViewById(R.id.npElapsed);
        remain = (TextView) findViewById(R.id.npRemain);
        play = (TextView) findViewById(R.id.npPlay);
        prev = (TextView) findViewById(R.id.npPrev);
        next = (TextView) findViewById(R.id.npNext);
        shuffleBtn = (ImageView) findViewById(R.id.npShuffle);
        repeatBtn = (ImageView) findViewById(R.id.npRepeat);
        close = findViewById(R.id.npClose);
        more = findViewById(R.id.npMore);
        source = (TextView) findViewById(R.id.npSource);
        scrubber = (Scrubber) findViewById(R.id.npScrubber);
        upNextBar = findViewById(R.id.npUpNextInfo);
        upNextTitle = (TextView) findViewById(R.id.npUpNextTitle);
        upNextArtist = (TextView) findViewById(R.id.npUpNextArtist);
        lyrics = (LyricsView) findViewById(R.id.npLyrics);
        outputLine = (TextView) findViewById(R.id.npOutput);
        if (cover != null && cover.getParent() instanceof View) {
            coverBox = (View) cover.getParent();
        }
        controlPanel = findViewById(R.id.npControlPanel);
        spacer = findViewById(R.id.npSpacer);
        spacerHead = findViewById(R.id.npSpacerHead);
        spacerMid = findViewById(R.id.npSpacerMid);
        topBar = findViewById(R.id.npTopBar);
        lyricHeader = findViewById(R.id.npLyricHeader);
        miniCover = (CoverView) findViewById(R.id.npMiniCover);
        headTitle = (TextView) findViewById(R.id.npHeadTitle);
        headArtist = (TextView) findViewById(R.id.npHeadArtist);
        starBtn = (TextView) findViewById(R.id.npStar);
        moreLyric = (TextView) findViewById(R.id.npMoreLyric);
        // 状态栏避让放在 onAttachedToWindow 里做 —— 构造阶段装 insets 监听器太早，
        // 系统分发 insets 时这个 View 还没进窗口，回调永远不会来（上次就栽在这）。
        alignLyricsToHeader();

        lyrics.setCb(new LyricsView.Cb() {
            @Override
            public void onSeekTo(int ms) {
                if (svc != null) {
                    svc.seekTo(ms);
                    resetClock();
                }
            }

            @Override
            public void onDoubleTap() {
                // 歌词模式下双击回到封面（单击留给跳转/唤出控件）
                setLyricsMode(false, true);
            }

            @Override
            public void onSingleTap(int row, int rowTimeMs) {
                // 控件隐藏时，点一下只唤出控件不跳转（避免误触改播放位置）
                if (controlsHidden) {
                    showControls();
                    return;
                }
                resetAutoHide();
                // 控件显示时，点到某一行就跳过去
                if (row >= 0 && rowTimeMs >= 0 && svc != null) {
                    svc.seekTo(rowTimeMs);
                    resetClock();
                }
            }
        });

        scrubber.setCb(new Scrubber.Cb() {
            @Override
            public void onScrubStart() {
                stopTicker();
                cancelAutoHide();          // 拖动时别隐藏
            }

            @Override
            public void onScrub(float progress) {
                if (svc == null) return;
                int dur = svc.duration();
                int pos = (int) (dur * progress);
                elapsed.setText(Track.formatDuration(pos));
                remain.setText("-" + Track.formatDuration(Math.max(0, dur - pos)));
            }

            @Override
            public void onScrubEnd(float progress) {
                if (svc != null) {
                    int dur = svc.duration();
                    svc.seekTo((int) (dur * progress));
                    resetClock();
                }
                startTicker();
                resetAutoHide();
            }
        });

        wireClick(close, new Runnable() {
            @Override
            public void run() {
                if (host != null) host.onRequestClose();
            }
        });
        wireClick(play, new Runnable() {
            @Override
            public void run() {
                if (svc != null) svc.toggle();
                updatePlayIcon();
                resetAutoHide();
            }
        });
        wireClick(prev, new Runnable() {
            @Override
            public void run() {
                if (svc != null) svc.prev();
                resetAutoHide();
            }
        });
        wireClick(next, new Runnable() {
            @Override
            public void run() {
                if (svc != null) svc.next();
                resetAutoHide();
            }
        });
        wireClick(shuffleBtn, new Runnable() {
            @Override
            public void run() {
                if (svc == null) return;
                svc.setShuffle(!svc.queue().isShuffle());
                updateToggles();
            }
        });
        wireClick(repeatBtn, new Runnable() {
            @Override
            public void run() {
                if (svc == null) return;
                svc.setRepeat((svc.queue().repeat() + 1) % 3);
                updateToggles();
            }
        });
        if (starBtn != null) {
            wireClick(starBtn, new Runnable() {
                @Override
                public void run() {
                    resetAutoHide();
                    if (host != null) host.onToggleFavorite();
                }
            });
        }
        if (moreLyric != null) {
            wireClick(moreLyric, new Runnable() {
                @Override
                public void run() {
                    resetAutoHide();
                    if (host != null) host.onRequestQueue();
                }
            });
        }

        wireClick(more, new Runnable() {
            @Override
            public void run() {
                if (host != null) host.onRequestQueue();
            }
        });

        setupCoverGestures();
        attachPressFeedback();
    }

    /** 按钮按下的弹性缩放：iOS 那种"软"的手感 */
    private void attachPressFeedback() {
        Press.attachSoft(play);
        Press.attachSoft(prev);
        Press.attachSoft(next);
        Press.attachSoft(close);
        Press.attachSoft(more);
        Press.attachSoft(starBtn);
        Press.attachSoft(moreLyric);
        Press.attachSoft(shuffleBtn);
        Press.attachSoft(repeatBtn);
    }

    private void wireClick(View v, final Runnable r) {
        v.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View view) {
                r.run();
            }
        });
    }

    /** 封面：双击播放/暂停，左右滑切歌 */
    /** 底部那些会淡出的控件（进度、时间、上一首/播放/下一首、随机/循环） */
    private View coverBox;
    private View controlPanel;  // 底部控制区整体（进度条→随机循环）
    /**
     * View 是否仍然挂在窗口上。
     * 延迟回调（postDelayed）在 detach 后仍会执行，此时碰 View 可能崩。
     */
    private boolean attachedAlive() {
        return isAttachedToWindow() && getWindowToken() != null;
    }

    private View spacer;        // 封面模式：留白在内容之后（最底部）
    private View spacerHead;    // 封面模式：封面之上留一点点（权重小于末尾）
    private View spacerMid;     // 歌词模式：把控件推到屏幕底部

    /** 顶部让开状态栏：头部栏、歌词层都要下移，否则会被状态栏压住 */
    /**
     * 歌词的绘制区域必须从「头部底边」开始，不能硬编码。
     * 头部高度会随状态栏高度、封面缩略图尺寸变化，写死 96dp 在某些机型上会压到头部。
     */
    private void alignLyricsToHeader() {
        if (lyrics == null) return;
        lyricHeader.post(new Runnable() {
            @Override
            public void run() {
                // ★ 必须用窗口坐标算，不能直接 getBottom()。
                // lyricHeader 在 npContent 里，getBottom() 是相对父容器的；
                // 而 lyrics 是铺满整屏的独立一层，两者坐标系不同 ——
                // 直接拿 getBottom() 会让歌词区顶部算小了，第一行压到头部上（截图就是这样）。
                int top;
                View header = (lyricHeader != null
                        && lyricHeader.getVisibility() == VISIBLE) ? lyricHeader : topBar;
                if (header != null && header.getHeight() > 0) {
                    int[] hp = new int[2];
                    int[] lp = new int[2];
                    header.getLocationInWindow(hp);
                    lyrics.getLocationInWindow(lp);
                    top = (hp[1] + header.getHeight()) - lp[1];
                } else {
                    top = Math.round(100 * getResources().getDisplayMetrics().density);
                }
                // 再多留一点，别让第一行紧贴头部。
                // 用户两次反馈"歌词顶部太靠上、部分字被遮盖"，所以从 10dp 加到 40dp；
                // 另外头部本身如果不是 VISIBLE（比如刚切过来还没布局完），
                // getHeight() 会是 0，这时用状态栏 + 头部名义高度兜底，不能让 top 变成 0。
                top += Math.round(40 * getResources().getDisplayMetrics().density);
                if (top < 0) top = 0;

                // 底部留白跟控件可见状态联动：
                // 控件显示时留出整块空间（否则歌词画到按钮后面）；
                // 控件隐藏后归零，让歌词铺到底部（此时那块空间不用再空着）。
                int bottom = controlsHidden ? bottomInsetWhenHidden() : controlsHeight();
                lyrics.setPadding(lyrics.getPaddingLeft(), top,
                        lyrics.getPaddingRight(), bottom);
            }
        });
    }

    /**
     * 播放控件区的高度（进度条 + 时间 + 上一首/播放/下一首 + 随机循环）。
     * 从控件实际位置量，不写死 —— 字号/屏幕密度变了这里跟着变。
     */
    /** 控件隐藏时底部只留一点点，让歌词铺满 */
    private int bottomInsetWhenHidden() {
        return Math.round(16 * getResources().getDisplayMetrics().density);
    }

    private int controlsHeight() {
        View content = findViewById(R.id.npContent);
        if (content == null || scrubber == null) {
            return Math.round(150 * getResources().getDisplayMetrics().density);
        }
        int h = content.getHeight();
        if (h <= 0) {
            return Math.round(150 * getResources().getDisplayMetrics().density);
        }
        // 进度条是控件区的最上沿，累加各级父容器的 top 得到它的绝对纵坐标
        int y = 0;
        View v = scrubber;
        while (v != null && v != content) {
            y += v.getTop();
            android.view.ViewParent p = v.getParent();
            if (!(p instanceof View)) break;
            v = (View) p;
        }
        int measured = h - y;
        if (measured <= 0 || measured > h) {
            measured = Math.round(150 * getResources().getDisplayMetrics().density);
        }
        // 只多留 8dp，别让最后一行贴住进度条；留太多会浪费掉整整一行歌词的空间
        return measured + Math.round(8 * getResources().getDisplayMetrics().density);
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        applyStatusBarInset();
    }

    @Override
    protected void onVisibilityChanged(View changedView, int visibility) {
        super.onVisibilityChanged(changedView, visibility);
        if (visibility == VISIBLE) {
            // 从 gone 变 visible 时系统会重新分发 insets；这里主动读一次，
            // 并允许"之前用的是兜底值、现在拿到真值"时再修正一次
            requestApplyInsets();
            postDelayed(new Runnable() {
                @Override
                public void run() {
                    if (!attachedAlive()) return;
                    refreshInsetFromWindow();
                }
            }, 60);
        }
    }

    /** 直接读系统栏高度并应用（不依赖回调） */
    private void refreshInsetFromWindow() {
        try {
            android.view.WindowInsets wi = getRootWindowInsets();
            if (wi == null) return;
            int top;
            if (Build.VERSION.SDK_INT >= 30) {
                top = wi.getInsets(android.view.WindowInsets.Type.statusBars()).top;
            } else {
                top = wi.getSystemWindowInsetTop();
            }
            if (top > 0) applyTopInset(top);
        } catch (Throwable ignored) {}
    }

    private void applyStatusBarInset() {
        if (insetApplied) return;
        insetApplied = true;

        // 直接用 WindowInsets 而不是 getIdentifier("status_bar_height")：
        // 后者在部分机型上返回 0 或与真实状态栏高度不一致（比如有刘海的机器），
        // 结果就是顶栏被状态栏压住 —— 截图上就是这样。
        // 24dp 在某些机型上明显不够（状态栏含挖孔通常 32~44dp），
        // 这里取 38dp 作为兜底下限
        final int fallback = Math.round(38 * getResources().getDisplayMetrics().density);
        View.OnApplyWindowInsetsListener listener = new View.OnApplyWindowInsetsListener() {
            @Override
            public android.view.WindowInsets onApplyWindowInsets(View v,
                                                                 android.view.WindowInsets insets) {
                int top = fallback;
                if (Build.VERSION.SDK_INT >= 30) {
                    android.graphics.Insets bars = insets.getInsets(
                            android.view.WindowInsets.Type.statusBars());
                    if (bars.top > 0) top = bars.top;
                } else {
                    int sysTop = insets.getSystemWindowInsetTop();
                    if (sysTop > 0) top = sysTop;
                }
                applyTopInset(top);
                return insets;
            }
        };
        setOnApplyWindowInsetsListener(listener);
        com.minis.music.util.CrashLog.log("Inset", "listener 已装（onAttachedToWindow）");
        // 主动拉一次系统栏尺寸，不完全依赖回调
        try {
            android.view.WindowInsets wi = getRootWindowInsets();
            if (wi != null) {
                int top = 0;
                if (Build.VERSION.SDK_INT >= 30) {
                    top = wi.getInsets(android.view.WindowInsets.Type.statusBars()).top;
                } else {
                    top = wi.getSystemWindowInsetTop();
                }
                com.minis.music.util.CrashLog.log("Inset", "getRootWindowInsets.top=" + top);
                if (top > 0) applyTopInset(top);
            } else {
                com.minis.music.util.CrashLog.log("Inset", "getRootWindowInsets() == null");
            }
        } catch (Throwable e) {
            com.minis.music.util.CrashLog.log("Inset", "读 insets 异常: " + e);
        }
        requestApplyInsets();

        // 兜底：某些机型的 insets 回调会晚来或不来
        postDelayed(new Runnable() {
            @Override
            public void run() {
                if (!attachedAlive()) return;
                if (appliedTop <= 0) applyTopInset(fallback);
            }
        }, 200);
    }

    private int appliedTop = 0;

    private void applyTopInset(int top) {
        com.minis.music.util.CrashLog.log("Inset", "applyTopInset(" + top
                + ") appliedTop=" + appliedTop);
        if (top <= 0 || top == appliedTop) return;
        int delta = top - appliedTop;
        if (delta < 0) return;      // 不允许往下缩，只允许补到真值
        appliedTop = top;
        if (topBar != null) {
            topBar.setPadding(topBar.getPaddingLeft(),
                    topBar.getPaddingTop() + delta, topBar.getPaddingRight(),
                    topBar.getPaddingBottom());
        }
        if (lyricHeader != null) {
            lyricHeader.setPadding(lyricHeader.getPaddingLeft(),
                    lyricHeader.getPaddingTop() + delta, lyricHeader.getPaddingRight(),
                    lyricHeader.getPaddingBottom());
        }
        if (lyrics != null) {
            lyrics.setPadding(lyrics.getPaddingLeft(),
                    lyrics.getPaddingTop() + delta, lyrics.getPaddingRight(),
                    lyrics.getPaddingBottom());
        }
        alignLyricsToHeader();
    }


    private void hideForLyrics(View v) {
        if (v != null) v.setVisibility(GONE);
    }

    private void showForCover(View v) {
        if (v == null) return;
        v.setVisibility(VISIBLE);
    }

    /**
     * 底部控件，按「从下往上」的顺序返回。
     *
     * 顺序决定了错峰动画的方向：淡出时下面的先走、上面的后走，
     * 淡入时反过来 —— 这样看起来是"从底部升起"而不是"整块开关"。
     */
    private View[] bottomViews() {
        int[] ids = {R.id.npShuffle, R.id.npRepeat,          // 最下：随机/循环
                R.id.npPrev, R.id.npPlay, R.id.npNext,       // 播放按钮行
                R.id.npElapsed, R.id.npRemain,               // 时间
                R.id.npScrubber};                            // 最上：进度条
        java.util.List<View> list = new java.util.ArrayList<>();
        for (int id : ids) {
            View v = findViewById(id);
            if (v != null) list.add(v);
        }
        return list.toArray(new View[0]);
    }

    // ------------------------------------------------------------ 控件自动隐藏
    private static final long AUTO_HIDE_MS = 3000;

    /** 重新开始计时：任何操作都算"还在用" */
    private void resetAutoHide() {
        autoHide.removeCallbacks(hideRunnable);
        if (lyricsMode) autoHide.postDelayed(hideRunnable, AUTO_HIDE_MS);
    }

    private final Runnable hideRunnable = new Runnable() {
        @Override
        public void run() {
            if (!attachedAlive()) return;
            if (lyricsMode && !scrubber.isDragging()) hideControls();
        }
    };

    private void hideControls() {
        if (controlsHidden) return;
        controlsHidden = true;
        // 只对"整块控制区"做动画
        Fade.outSingle(controlPanel, 0f, 200);
        // ★ 歌词区的 padding 必须等动画结束再改。
        // 之前在这里立刻调 alignLyricsToHeader()，控件还在淡出，
        // 歌词已经"啪"地重新铺满整个底部 —— 两个动作不同步，看着就是散的。
        postDelayed(new Runnable() {
            @Override
            public void run() {
                if (!attachedAlive()) return;
                if (controlsHidden) alignLyricsToHeader();
            }
        }, 240);
    }

    private void showControls() {
        if (!controlsHidden) {
            resetAutoHide();
            return;
        }
        controlsHidden = false;
        // 先让歌词区让开（控件还没显示，此时改 padding 不会看到跳变），
        // 再启动控件淡入 —— 顺序反过来就能避免"歌词被控件压住"的瞬间
        alignLyricsToHeader();
        Fade.inSingle(controlPanel, 0f, 180);
        resetAutoHide();
    }

    public void cancelAutoHide() {
        autoHide.removeCallbacks(hideRunnable);
    }

    /** 强制显示并立即归位（模式切换/页面关闭时用，避免残留透明或位移） */
    public void forceShowControls() {
        controlsHidden = false;
        autoHide.removeCallbacks(hideRunnable);
        Fade.resetSingle(controlPanel);
    }

    private void setupCoverGestures() {
        final GestureDetector gd = new GestureDetector(getContext(),
                new GestureDetector.SimpleOnGestureListener() {
                    @Override
                    public boolean onSingleTapConfirmed(MotionEvent e) {
                        toggleLyrics();
                        return true;
                    }

                    @Override
                    public boolean onDoubleTap(MotionEvent e) {
                        if (svc != null) svc.toggle();
                        updatePlayIcon();
                        return true;
                    }

                    @Override
                    public boolean onFling(MotionEvent e1, MotionEvent e2,
                                           float vx, float vy) {
                        if (e1 == null || e2 == null) return false;
                        float dx = e2.getX() - e1.getX();
                        if (Math.abs(dx) < 60 * getResources().getDisplayMetrics().density) {
                            return false;
                        }
                        if (dx < 0) {
                            if (svc != null) svc.next();
                        } else {
                            if (svc != null) svc.prev();
                        }
                        return true;
                    }
                });
        // 注意：这里必须无条件 return true。
        // gd.onTouchEvent() 在 ACTION_DOWN 时返回 false（onDown 默认返回 false），
        // View 收不到后续事件，单击/双击/滑动全都不会触发 —— 之前就是这样失效的。
        cover.setClickable(true);
        cover.setOnTouchListener(new OnTouchListener() {
            @Override
            public boolean onTouch(View v, MotionEvent e) {
                gd.onTouchEvent(e);
                return true;
            }
        });
    }

    // ------------------------------------------------------------ 绑定
    public void setHost(Host h) {
        host = h;
    }

    public void bind(PlayerService s) {
        svc = s;
        if (s != null && s.current() != null) setTrack(s.current());
        updateToggles();
        updatePlayIcon();
    }

    /** 在标题右侧显示下一首歌名和专辑；只展示，不可点击切歌。 */
    public void refreshUpNext() {
        if (upNextBar == null || upNextTitle == null) return;
        Track n = svc == null ? null : svc.queue().peekNext();
        if (n == null) { upNextBar.setVisibility(GONE); return; }
        upNextBar.setVisibility(VISIBLE);
        upNextTitle.setText(n.displayTitle());
        upNextArtist.setText(n.displayArtist());
    }

    public void setTrack(Track t) {
        if (t == null) return;
        boundTrack = t;
        title.setText(t.displayTitle());
        artist.setText(t.displayArtist());
        String al = t.displayAlbum();
        source.setText("未知专辑".equals(al) ? "正在播放" : al);
        resetClock();
        updatePlayIcon();
        updateToggles();
        refreshUpNext();
        scrubber.setProgress(0f);
        elapsed.setText("0:00");
        remain.setText("-" + Track.formatDuration(t.durationMs));

        loadLyrics(t);
        cover.setBitmap(null);
        bg.setImageDrawable(null);
        int px = Math.min(1024, Math.max(360,
                getResources().getDisplayMetrics().widthPixels));
        if (!t.hasCover()) {
            paintBackground(null);
            return;
        }
        final String want = t.path;
        CoverStore.load(getContext(), t, px, new CoverStore.Cb() {
            @Override
            public void onCover(Bitmap bmp) {
                if (boundTrack == null || !boundTrack.path.equals(want)) return;
                cover.setBitmap(bmp);
                paintBackground(bmp);
            }
        });
    }

    // ------------------------------------------------------------ 歌词
    /** 在后台线程读 LRC（可能是 GBK，还得嗅探编码），读完回主线程 */
    /**
     * 强制重新加载当前曲目的歌词。
     *
     * 批量补全会把 .lrc 写进文件夹并回填 lrcPath，但播放页已经加载过这一首
     * （loadedLrc 有缓存），不主动重载就还是显示"暂无歌词"。
     */
    /** 歌词时间偏移：正数=歌词延后，负数=歌词提前。 */
    public boolean adjustLyricsOffset(int deltaMs) {
        if (loadedLrc == null || loadedLrc.isEmpty()) return false;
        loadedLrc.offsetMs += deltaMs;
        lyricUserOffset += deltaMs;
        if (boundTrack != null) getContext().getSharedPreferences("lyric_prefs", 0).edit().putInt("offset_" + Math.abs(boundTrack.path.hashCode()), lyricUserOffset).apply();
        lyrics.setLrc(loadedLrc);
        if (svc != null) lyrics.setPosition(svc.position());
        int sec = loadedLrc.offsetMs / 1000;
        source.setText(lyricsSourceText(loadedLrc) + " · 偏移 " + (loadedLrc.offsetMs >= 0 ? "+" : "") + String.format(java.util.Locale.CHINA, "%.1f", loadedLrc.offsetMs / 1000f) + "s");
        return true;
    }

    public boolean resetLyricsOffset() {
        if (loadedLrc == null || loadedLrc.isEmpty()) return false;
        loadedLrc.offsetMs -= lyricUserOffset; lyricUserOffset = 0;
        if (boundTrack != null) getContext().getSharedPreferences("lyric_prefs", 0).edit().remove("offset_" + Math.abs(boundTrack.path.hashCode())).apply();
        lyrics.setLrc(loadedLrc); if (svc != null) lyrics.setPosition(svc.position());
        source.setText(lyricsSourceText(loadedLrc)); return true;
    }

    public void reloadLyricsNow() {
        if (boundTrack != null) loadLyrics(boundTrack);
    }

    private void loadLyrics(final Track t) {
        loadedLrc = null;
        lrcForPath = t.path;
        lyrics.setLrc(null);
        setLyricsMode(false, false);

        new Thread(new Runnable() {
            @Override
            public void run() {
                // SAF 模式走 URI 版（t.lrcPath 是 content://，内嵌标签也走流）
                final LrcParser.Lrc l;
                if (t.path.startsWith("content://")) {
                    l = LrcParser.loadSaf(getContext(), t);
                } else {
                    l = LrcParser.load(t.path, t.durationMs);
                }
                main.post(new Runnable() {
                    @Override
                    public void run() {
                        if (boundTrack == null || !boundTrack.path.equals(t.path)) return;
                        loadedLrc = l;
                        lyricUserOffset = getContext().getSharedPreferences("lyric_prefs", 0).getInt("offset_" + Math.abs(t.path.hashCode()), 0);
                        if (l != null) l.offsetMs += lyricUserOffset;
                        lyrics.setLrc(l);
                        lyrics.setColors(activeTextColor(), 0x8CFFFFFF);
                        source.setText(lyricsSourceText(l) + (lyricUserOffset == 0 ? "" : " · 偏移 " + (lyricUserOffset >= 0 ? "+" : "") + String.format(java.util.Locale.CHINA, "%.1f", lyricUserOffset / 1000f) + "s"));
                    }
                });
            }
        }, "lrc-loader").start();
    }

    private com.minis.music.play.HiResPlayer.OutputInfo outInfo;

    /** 显示实际输出格式（不是源文件标称值）—— 到底降没降规，让用户自己看数字 */
    public void setOutputInfo(com.minis.music.play.HiResPlayer.OutputInfo info) {
        outInfo = info;
        updateOutputLine();
    }

    private void updateOutputLine() {
        if (outInfo == null || outInfo.sampleRate <= 0) {
            if (lyricsLine == null) return;
        }
        String text;
        if (outInfo == null || outInfo.sampleRate <= 0) {
            text = "";
        } else if (outInfo.isBitPerfect()) {
            text = "位完美 · " + outInfo.sourceDescribe()
                    + (outInfo.deviceName.length() > 0 ? " · " + outInfo.deviceName : "");
        } else if (outInfo.downgradeByDecoder()) {
            // 降规发生在解码器这一层，跟系统混音器无关 —— 这点要说清楚，
            // 不然用户会以为是播放器没做好
            text = outInfo.sourceDescribe() + " → " + outInfo.describe()
                    + "（解码器限制）";
        } else if (outInfo.isDowngraded()) {
            text = outInfo.sourceDescribe() + " → " + outInfo.describe();
        } else {
            text = outInfo.describe()
                    + (outInfo.deviceName.length() > 0 ? " · " + outInfo.deviceName : "");
        }
        if (outputLine != null) {
            outputLine.setText(text);
            outputLine.setVisibility(text.length() == 0 ? GONE : VISIBLE);
        }
    }

    private TextView outputLine;

    private View topBar;
    private View lyricHeader;
    private CoverView miniCover;
    private TextView headTitle, headArtist, starBtn, moreLyric;
    private View bottomControls;      // 进度条 + 时间 + 按钮 + 随机循环
    private final Handler autoHide = new Handler(Looper.getMainLooper());
    private boolean controlsHidden = false;
    /** 状态栏 padding 只加一次（重复调用会不断累加，把内容越推越低） */
    private boolean insetApplied = false;


    private int activeTextColor() {
        return 0xFFFFFFFF;
    }

    private String lyricsSourceText(LrcParser.Lrc l) {
        if (l == null || l.isEmpty()) {
            String al = boundTrack == null ? "" : boundTrack.displayAlbum();
            return "未知专辑".equals(al) || al.length() == 0 ? "正在播放" : al;
        }
        if (l.estimated) {
            String al = boundTrack == null ? "" : boundTrack.displayAlbum();
            return "未同步歌词（按行均分）" + ("未知专辑".equals(al) ? "" : " · " + al);
        }
        String al = boundTrack == null ? "" : boundTrack.displayAlbum();
        return "未知专辑".equals(al) || al.length() == 0 ? "正在播放" : al;
    }

    private void toggleLyrics() {
        if (loadedLrc == null || loadedLrc.isEmpty()) {
            setLyricsMode(false, false);
            android.widget.Toast.makeText(getContext(),
                    "这首歌没有歌词\n把同名 .lrc 放到歌曲旁边即可",
                    android.widget.Toast.LENGTH_SHORT).show();
            return;
        }
        setLyricsMode(!lyricsMode, true);
    }

    private void setLyricsMode(boolean on, boolean fade) {
        boolean canShow = on && loadedLrc != null;
        lyricsMode = canShow;

        // 歌词模式下换成「封面缩略图 + 歌名 + 圆按钮」的头部
        if (lyricHeader != null) {
            lyricHeader.setVisibility(canShow ? VISIBLE : GONE);
        }
        if (topBar != null) {
            topBar.setVisibility(canShow ? GONE : VISIBLE);
        }
        if (canShow) {
            headTitle.setText(boundTrack == null ? "" : boundTrack.displayTitle());
            headArtist.setText(boundTrack == null ? "" : boundTrack.displayArtist());
            if (miniCover != null) {
                miniCover.setBitmap(cover.getBitmap());
            }
            resetAutoHide();
        } else {
            cancelAutoHide();
            showControls();     // 回到封面模式，控件必须可见
        }

        if (canShow) {
            lyrics.setVisibility(VISIBLE);
            lyrics.setAlpha(fade ? 0f : 1f);
            if (fade) lyrics.animate().alpha(1f).setDuration(180).start();
            cover.animate().alpha(fade ? 0f : 1f).setDuration(180)
                    .withEndAction(new Runnable() {
                        @Override
                        public void run() {
                            if (lyricsMode) cover.setVisibility(INVISIBLE);
                        }
                    }).start();

            // 歌名/艺人/输出规格在歌词模式下由头部承担，这里必须收起来 ——
            // 否则它们会压在歌词下面（截图里左下角那个"晴天 / 周杰伦"就是漏掉的）
            hideForLyrics(title);
            hideForLyrics(artist);
            hideForLyrics(outputLine);
            if (coverBox != null) coverBox.setVisibility(GONE);
            // 封面容器塌陷后，必须靠这个弹性占位把进度条/播放按钮顶到底部
            // 歌词模式：控件贴底 → mid 生效、末尾那个收起
            if (spacerMid != null) spacerMid.setVisibility(VISIBLE);
            if (spacer != null) spacer.setVisibility(GONE);
            if (spacerHead != null) spacerHead.setVisibility(GONE);
            // 歌词页不要波形：它既挡最后一行歌词，又和文字抢视觉重心。
            // 切回细线还能把高度还回去（30dp → 21dp）
            alignLyricsToHeader();

            applyLyricsScrim(true);
        } else {
            cover.setVisibility(VISIBLE);
            cover.animate().alpha(1f).setDuration(180).start();
            lyrics.animate().alpha(0f).setDuration(150).withEndAction(new Runnable() {
                @Override
                public void run() {
                    if (!lyricsMode) lyrics.setVisibility(GONE);
                }
            }).start();

            showForCover(title);
            showForCover(artist);
            showForCover(outputLine);
            if (coverBox != null) coverBox.setVisibility(VISIBLE);
            // 封面模式：内容贴顶、留白到底 → mid 收起、末尾那个生效
            if (spacerMid != null) spacerMid.setVisibility(GONE);
            if (spacer != null) spacer.setVisibility(VISIBLE);
            if (spacerHead != null) spacerHead.setVisibility(VISIBLE);

            applyLyricsScrim(false);
        }

        // 布局诊断：记录两种模式下关键 View 的实际位置，装机反馈时直接看这个
        postDelayed(new Runnable() {
            @Override
            public void run() {
                if (!attachedAlive()) return;
                StringBuilder sb = new StringBuilder("lyricsMode=" + lyricsMode);
                int[] p = new int[2];
                if (lyricHeader != null) {
                    lyricHeader.getLocationInWindow(p);
                    sb.append(" header=").append(lyricHeader.getVisibility() == VISIBLE
                            ? p[1] + "+" + lyricHeader.getHeight() : "GONE");
                }
                if (cover != null) {
                    cover.getLocationInWindow(p);
                    sb.append(" cover=").append(cover.getVisibility() == VISIBLE
                            ? p[1] + "+" + cover.getHeight() : "GONE");
                }
                if (scrubber != null) {
                    scrubber.getLocationInWindow(p);
                    sb.append(" scrubber=").append(p[1]);
                }
                if (spacer != null) {
                    sb.append(" spacer=").append(spacer.getVisibility() == VISIBLE
                            ? spacer.getHeight() : "GONE");
                }
                if (spacerHead != null) {
                    sb.append(" spacerHead=").append(spacerHead.getVisibility() == VISIBLE
                            ? spacerHead.getHeight() : "GONE");
                }
                if (spacerMid != null) {
                    sb.append(" spacerMid=").append(spacerMid.getVisibility() == VISIBLE
                            ? spacerMid.getHeight() : "GONE");
                }
                com.minis.music.util.CrashLog.log("Layout", sb.toString());
            }
        }, 300);
    }

    private int lastDominant = 0xFF2C2C2E;

    /**
     * 背景渐变。
     *
     * 关键坑：最后一档**不能用主题的 bg 色**。
     * 浅色主题下 @color/bg 是纯白 —— 渐变从深红落到白，底部会出现一条
     * 突兀的浅色带（截图里就是这样）。
     * 歌词是白字，必须有深底，所以歌词模式的收尾颜色要按主色自己算，
     * 不能跟主题走。
     */
    /**
     * 生成渐变颜色数组（纯函数，便于单测）。
     *
     * @param dominant   封面主色
     * @param strong     true = 歌词模式（必须有深底，收尾不能用主题背景色）
     * @param themeBg    主题背景色（封面模式才会用到）
     */
    public static int[] scrimColors(int dominant, boolean strong, int themeBg) {
        if (strong) {
            // 收尾固定压在深色上：明度 0.12 倍，保留一点主色色调但不发亮。
            // 不能用 themeBg —— 浅色主题下它是纯白，会露出明显的浅色带。
            return new int[]{
                    ColorPicker.withAlpha(dominant, 0xC8),
                    ColorPicker.withAlpha(ColorPicker.darken(dominant, 0.55f), 0xF0),
                    ColorPicker.darken(dominant, 0.28f),
                    ColorPicker.darken(dominant, 0.12f)
            };
        }
        return new int[]{
                ColorPicker.withAlpha(dominant, 0x64),
                ColorPicker.withAlpha(ColorPicker.darken(dominant, 0.62f), 0xC0),
                ColorPicker.withAlpha(ColorPicker.darken(dominant, 0.35f), 0xF0),
                themeBg
        };
    }

    private void applyLyricsScrim(boolean strong) {
        int dominant = lastDominant;

        int[] colors = scrimColors(dominant, strong,
                getResources().getColor(R.color.bg));
        GradientDrawable g = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM, colors);
        g.setGradientType(GradientDrawable.LINEAR_GRADIENT);
        scrim.setBackground(g);
    }


    /** 背景：模糊封面 + 主色渐变。主色取自封面，所以每首歌的底色都不同 */
    private void paintBackground(Bitmap art) {
        if (art == null) {
            bg.setImageDrawable(null);
            // 兜底也用深色：宁可纯黑，也不能在浅色主题下变成白板
            scrim.setBackgroundColor(0xFF08090D);
            if (scrubber != null) scrubber.setColors(0x33FFFFFF, 0xFFFF6557);
            return;
        }
        // 44px 而不是 72：图更小 → 放大后更糊 → 与清晰封面的边缘过渡更柔和。
        // 72px 时还能看出一点"同款图片"的轮廓，反而显得两边在打架。
        Bitmap blurred = Blur.blur(art, 44);
        if (blurred != null) bg.setImageBitmap(blurred);

        // 只负责取主色和铺模糊图；渐变统一由 applyLyricsScrim 生成，
        // 避免两处实现慢慢走偏（之前就是因为这里也写了一份，
        // 歌词模式下同样把主题背景色当收尾色，浅色主题就露出白底）
        lastDominant = ColorPicker.dominant(art);
        int accent = ColorPicker.darken(lastDominant, 1.55f);
        // Sona：进度、主播放键光环和歌词入口跟随当前专辑主色。
        if (scrubber != null) scrubber.setColors(0x33FFFFFF, accent);
        if (play != null) {
            android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable();
            g.setShape(android.graphics.drawable.GradientDrawable.OVAL);
            g.setColor(0xFFFFFCF6);
            g.setStroke(Math.round(3 * getResources().getDisplayMetrics().density), accent);
            play.setBackground(g);
        }
        // Sona：封面同源光晕 —— Android 9+ 用专辑主色渲染投影。
        if (android.os.Build.VERSION.SDK_INT >= 28 && cover != null) {
            float d = getResources().getDisplayMetrics().density;
            cover.setElevation(14 * d);
            cover.setOutlineSpotShadowColor(accent);
            cover.setOutlineAmbientShadowColor(ColorPicker.withAlpha(accent, 0xCC));
        }
        applyLyricsScrim(lyricsMode);
    }


    // ------------------------------------------------------------ 进度刷新
    public void startTicker() {
        main.removeCallbacks(tick);
        resetClock();
        main.post(tick);
    }

    public void stopTicker() {
        main.removeCallbacks(tick);
        if (lyrics != null) lyrics.stop();
        cancelAutoHide();
    }

    private void resetClock() {
        if (svc != null) {
            lastPos = svc.position();
            wasPlaying = svc.isPlaying();
        }
        lastPosNano = System.nanoTime();
    }

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            if (svc == null || getVisibility() != VISIBLE) return;
            boolean playing = svc.isPlaying();
            if (playing != wasPlaying) {
                wasPlaying = playing;
                lastPos = svc.position();
                lastPosNano = System.nanoTime();
                updatePlayIcon();
            }
            int dur = svc.duration();
            if (dur <= 0) {
                main.postDelayed(this, 200);
                return;
            }

            int pos;
            if (playing) {
                long est = lastPos + (System.nanoTime() - lastPosNano) / 1000000L;
                int real = svc.position();
                // 外推值与真实值差得多时以真实值为准（seek / 切歌 / 卡顿后）
                if (Math.abs(est - real) > 400) {
                    lastPos = real;
                    lastPosNano = System.nanoTime();
                    est = real;
                }
                pos = (int) Math.min(dur, est);
            } else {
                pos = svc.position();
            }

            if (lyricsMode) lyrics.setPosition(pos);


            if (!scrubber.isDragging()) {
                scrubber.setProgress(dur <= 0 ? 0f : (float) pos / dur);
                elapsed.setText(Track.formatDuration(pos));
                remain.setText("-" + Track.formatDuration(Math.max(0, dur - pos)));
            }
            main.postDelayed(this, 120);
        }
    };

    private void updatePlayIcon() {
        boolean p = svc != null && svc.isPlaying();
        play.setText(p ? "\u275A\u275A" : "\u25B6");
    }

    /**
     * 随机/循环按钮状态。照 Apple Music：
     * 关闭时图标是次要色，开启时变成强调色（红）；
     * 单曲循环另外换一个带"1"的图标。
     */
    private void updateToggles() {
        if (svc == null || shuffleBtn == null || repeatBtn == null) return;

        boolean sh = svc.queue().isShuffle();
        shuffleBtn.setColorFilter(getResources().getColor(
                sh ? R.color.accent : R.color.on_dark_secondary));

        int rep = svc.queue().repeat();
        repeatBtn.setImageResource(rep == Queue.REPEAT_ONE
                ? R.drawable.ic_repeat_one : R.drawable.ic_repeat);
        repeatBtn.setColorFilter(getResources().getColor(
                rep == Queue.REPEAT_OFF ? R.color.on_dark_secondary : R.color.accent));
    }

    public void refreshState() {
        updatePlayIcon();
        updateToggles();
        if (svc != null && svc.current() != null
                && (boundTrack == null || !boundTrack.path.equals(svc.current().path))) {
            setTrack(svc.current());
        }
    }

    // ------------------------------------------------------------ 下拉收起
    @Override
    public boolean onInterceptTouchEvent(MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downY = e.getY();
                downX = e.getX();
                lastY = downY;
                velocityY = 0;
                lastMoveTime = System.currentTimeMillis();
                dragging = false;
                return false;
            case MotionEvent.ACTION_MOVE:
                float dy = e.getY() - downY;
                float dx = Math.abs(e.getX() - downX);
                if (dy > touchSlop && dy > dx * 1.2f) {
                    dragging = true;
                    return true;
                }
                return false;
            default:
                return false;
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_MOVE:
                if (!dragging) return false;
                long now = System.currentTimeMillis();
                long dt = now - lastMoveTime;
                if (dt > 0) {
                    // px/ms → px/s，简单平滑一下避免抖动
                    float inst = (e.getY() - lastY) / dt * 1000f;
                    velocityY = velocityY * 0.4f + inst * 0.6f;
                }
                lastY = e.getY();
                lastMoveTime = now;
                float dy = Math.max(0, e.getY() - downY);
                content.setTranslationY(dy);
                float s = 1f - Math.min(0.18f, dy / (getHeight() * 3.2f));
                content.setScaleX(s);
                content.setScaleY(s);
                return true;

            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                if (!dragging) return false;
                dragging = false;
                float dist = Math.max(0, e.getY() - downY);
                // 甩得快也算关闭（阈值降到 12%），慢慢拖才需要拖过 22%
                boolean flung = velocityY > 1200f;
                boolean far = dist > getHeight() * 0.22f;
                boolean near = dist > getHeight() * 0.12f;
                animateBack(flung ? near : far, velocityY);
                return true;
            default:
                return true;
        }
    }

    /**
     * 松手后的回弹。用弹簧物理而不是固定时长缓动 ——
     * 甩得快应该有冲量继续走，慢慢拖到一半应该是"弹回去"而不是"匀速退回"。
     */
    private void animateBack(boolean dismiss, float velocityY) {
        final float fromY = content.getTranslationY();
        final float fromS = content.getScaleX();
        final float toY = dismiss ? getHeight() * 0.6f : 0f;
        final float toS = dismiss ? 0.7f : 1f;

        // 甩出去的方向：velocityY > 0 表示手指向下快速滑动
        final float v = Math.max(-4000f, Math.min(8000f, velocityY));

        final androidx.dynamicanimation.animation.SpringAnimation animY =
                new androidx.dynamicanimation.animation.SpringAnimation(
                        content, androidx.dynamicanimation.animation.DynamicAnimation.TRANSLATION_Y,
                        toY)
                        .setStartValue(fromY)
                        .setStartVelocity(v)
                        .setSpring(new androidx.dynamicanimation.animation.SpringForce(toY)
                                .setDampingRatio(dismiss ? 0.85f : 0.72f)
                                .setStiffness(dismiss ? 380f : 520f));

        final androidx.dynamicanimation.animation.SpringAnimation animSX =
                new androidx.dynamicanimation.animation.SpringAnimation(
                        content, androidx.dynamicanimation.animation.DynamicAnimation.SCALE_X,
                        toS)
                        .setStartValue(fromS)
                        .setSpring(new androidx.dynamicanimation.animation.SpringForce(toS)
                                .setDampingRatio(0.75f)
                                .setStiffness(520f));
        final androidx.dynamicanimation.animation.SpringAnimation animSY =
                new androidx.dynamicanimation.animation.SpringAnimation(
                        content, androidx.dynamicanimation.animation.DynamicAnimation.SCALE_Y,
                        toS)
                        .setStartValue(fromS)
                        .setSpring(new androidx.dynamicanimation.animation.SpringForce(toS)
                                .setDampingRatio(0.75f)
                                .setStiffness(520f));

        animY.addEndListener(new androidx.dynamicanimation.animation.DynamicAnimation.OnAnimationEndListener() {
            @Override
            public void onAnimationEnd(androidx.dynamicanimation.animation.DynamicAnimation a,
                                       boolean canceled, float value, float velocity) {
                if (dismiss && host != null && !canceled) {
                    host.onRequestClose();
                }
            }
        });
        animY.start();
        animSX.start();
        animSY.start();
    }

    // ------------------------------------------------------------ 共享元素转场
    /** 暴露封面 View 给转场用 */
    public View coverView() {
        return cover;
    }

    /** 当前封面位图（转场飞行时用） */
    public Bitmap coverBitmap() {
        return cover.getBitmap();
    }

    /**
     * 显示前先把所有子 View 的 alpha 归位。
     *
     * ★ 这一步不能省。上一轮关闭时 fadeOutContent() 把 content/bg/scrim
     * 的 alpha 设成了 0，如果这次打开走的是"没有封面可飞"的分支
     * （只调 setAlpha(1) 做整体淡入），内部仍然是 0 —— 界面就是一片空白。
     * 浅色主题下尤其明显（整屏白）。
     */
    public void resetAlphaForShow() {
        setAlpha(1f);
        setTranslationY(0f);
        forceShowControls();      // 控件也必须是可见+归位的
        content.setAlpha(1f);
        cover.setAlpha(1f);
        bg.setAlpha(1f);
        scrim.setAlpha(1f);
        if (lyricHeader != null) lyricHeader.setAlpha(1f);
        if (topBar != null) topBar.setAlpha(1f);
    }

    /** 转场开始前：整体透明，只等飞行图落地 */
    public void prepareForFlyIn() {
        setAlpha(1f);
        setTranslationY(0f);
        content.setAlpha(0f);
        cover.setAlpha(0f);
        bg.setAlpha(0f);
        scrim.setAlpha(0f);
    }

    /** 飞行落地：让真实封面显示 */
    public void onFlyInDone() {
        cover.setAlpha(1f);
    }

    /** 其它内容淡入（背景、文字、控件依次出现，制造层次感） */
    public void fadeInContent() {
        bg.setAlpha(0f);
        scrim.setAlpha(0f);
        content.setAlpha(0f);
        bg.animate().alpha(1f).setDuration(260).start();
        scrim.animate().alpha(1f).setDuration(260).start();
        content.animate().alpha(1f).setDuration(260).setStartDelay(80).start();
        // 兜底：万一动画被系统取消（切后台、快速连点），400ms 后强制归位，
        // 否则就是一片空白且用户毫无办法
        postDelayed(new Runnable() {
            @Override
            public void run() {
                if (content.getAlpha() < 0.9f) {
                    resetAlphaForShow();
                }
            }
        }, 420);
    }

    /** 收起时其它内容先淡出，只留封面在飞 */
    public void fadeOutContent() {
        content.animate().alpha(0f).setDuration(140).start();
        bg.animate().alpha(0f).setDuration(200).start();
        scrim.animate().alpha(0f).setDuration(200).start();
    }

    /** 每次展示时把位移/缩放归零，避免上次收起后残留 */
    public void resetTransform() {
        content.setTranslationY(0f);
        content.setScaleX(1f);
        content.setScaleY(1f);
    }


    public void setCoverCorner(float dp) {
        cover.setCornerDp(dp);
    }

    /** 更新收藏星标（实心=已收藏） */
    public void setFavorite(boolean fav) {
        if (starBtn == null) return;
        starBtn.setText(fav ? "\u2605" : "\u2606");   // ★ / ☆
        starBtn.setTextColor(fav
                ? getResources().getColor(R.color.accent)
                : getResources().getColor(R.color.on_dark_primary));
    }

    public void setCoverShadow(float elevationDp) {
        cover.setElevation(elevationDp * getResources().getDisplayMetrics().density);
    }
}
