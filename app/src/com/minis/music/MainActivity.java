package com.minis.music;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.Settings;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.AnimationUtils;
import android.widget.AdapterView;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.GridView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.minis.music.data.Album;
import com.minis.music.data.Artist;
import com.minis.music.data.Library;
import com.minis.music.data.LibraryScanController;
import com.minis.music.data.MusicRepository;
import com.minis.music.data.Playlist;
import com.minis.music.data.PlaylistStore;
import com.minis.music.data.Scanner;
import com.minis.music.data.Prefs;
import com.minis.music.data.SafStore;
import com.minis.music.data.Track;
import com.minis.music.play.PlaybackConnection;
import com.minis.music.play.PlayerService;
import com.minis.music.play.Queue;
import com.minis.music.ui.AlbumAdapter;
import com.minis.music.ui.ArtistAdapter;
import com.minis.music.ui.CollapsingHeader;
import com.minis.music.ui.CoverView;
import com.minis.music.ui.NowPlayingView;
import com.minis.music.ui.PickTrackAdapter;
import com.minis.music.ui.PlaylistAdapter;
import com.minis.music.ui.QueueAdapter;
import com.minis.music.ui.TabBar;
import androidx.recyclerview.widget.ItemTouchHelper;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import com.minis.music.ui.TrackAdapter;
import com.minis.music.ui.TrackRecyclerAdapter;
import com.minis.music.util.AppExecutors;
import com.minis.music.util.CoverStore;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

public class MainActivity extends Activity implements PlayerService.Listener, MusicRepository.Listener {

    private static final int TAB_LIBRARY = 0, TAB_SONGS = 1, TAB_ALBUMS = 2,
            TAB_ARTISTS = 3, TAB_ANALYTICS = 4;

    /** 批量补全时自动采用候选的门槛。低于这个值只报告、不自动写。 */
    private static final double AUTO_APPLY_SCORE = 2.5;

    private View[] pages;
    private View permScreen, mini, pageDetail, tabBarView;
    private TabBar tabBar;
    private RecyclerView listSongs, queueList, detailRv;
    private TrackRecyclerAdapter detailRvAdapter;
    private final List<View> detailTrackRows = new ArrayList<View>();
    private final List<String> detailTrackPaths = new ArrayList<String>();
    private ListView listArtists;
    private TrackRecyclerAdapter songRvAdapter;
    private GridView gridAlbums;
    private TextView permBody, btnGrant, btnRecheck, libEmpty, libHint;
    private TextView miniTitle, miniArtist, miniPlay, miniPrev, miniNext;
    private CoverView miniCover;
    private LinearLayout analyticsBody;
    private TextView listenContinueTitle, listenContinueSub;
    private com.minis.music.ui.CoverView listenContinueCover;
    private LinearLayout listenRecentRow;
    private Track listenContinueTrack;
    private com.minis.music.data.LastPlay listenLastPlay;
    private int analyticsRange = com.minis.music.data.Analytics.RANGE_WEEK;
    private int songFilterMode = 0;
    private final android.os.Handler searchHistoryHandler = new android.os.Handler(android.os.Looper.getMainLooper());
    private String searchHistoryPending = "";
    private final android.os.Handler sleepHandler = new android.os.Handler(android.os.Looper.getMainLooper());
    private Runnable sleepRunnable;
    private EditText searchSongs, searchAlbums, searchArtists;
    private TextView rangeWeek, rangeMonth, rangeAll;
    private List<Track> currentSongs;      // 歌曲页当前显示的列表（用于搜索过滤）
    private List<Album> currentAlbums;
    private List<Artist> currentArtists;

    private MusicRepository repository;
    private Library library;
    private LibraryScanController scanController;
    private TrackAdapter detailAdapter;
    private AlbumAdapter albumAdapter;
    private ArtistAdapter artistAdapter;

    private NowPlayingView nowPlaying;
    private boolean npOpen = false;

    private View pagePlaylists;
    private ListView plList;
    private PlaylistAdapter plAdapter;
    private TextView plEmpty;
    private boolean plOpen = false;

    private PlaylistStore playlists;
    private Playlist currentPlaylist;

    private View pageQueue;
    private View onlineGuide;

    private TrackRecyclerAdapter queueRvAdapter;
    private TextView queueEmpty;
    private boolean queueOpen = false;

    private PlayerService svc;
    private PlaybackConnection connection;
    private boolean scanning = false;
    private boolean scannedOnce = false;
    private boolean pendingRepositoryRefresh = false;

    // 详情页状态
    private boolean detailShowing = false;
    private int detailFromTab = TAB_LIBRARY;
    private int currentPage = TAB_LIBRARY;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        repository = MusicApplication.repository(this);
        library = repository.library();
        playlists = repository.playlists();
        scanController = repository.scanner();
        connection = new PlaybackConnection(this);
        repository.addListener(this);
        com.minis.music.util.CrashLog.install(this);
        setContentView(R.layout.activity_main);

        // 融入系统：状态栏透明 + 内容延伸
        com.minis.music.util.EdgeToEdge.apply(this, getColor(R.color.bg));
        com.minis.music.util.EdgeToEdge.padTop(this, findViewById(R.id.rootColumn));
        com.minis.music.util.EdgeToEdge.padBottom(this, findViewById(R.id.tabBar));
        bindViews();
        installBootGate();
        buildTabs();
        wireLibraryPage();
        wireSongsPage();
        wireAlbumsPage();
        wireArtistsPage();
        wireListenPage();
        wireMiniBar();
        wirePermission();

        // 只 bind，不 start：BIND_AUTO_CREATE 创建的绑定服务不受
        // startForeground 5 秒时限约束；连接和待执行命令统一交给 PlaybackConnection。
        connection.start(new PlaybackConnection.Listener() {
            @Override
            public void onConnected(PlayerService service) {
                svc = service;
                svc.addListener(MainActivity.this);
                nowPlaying.bind(svc);
                bootGate.serviceReady();
                if (svc.current() != null) {
                    onTrackChanged(svc.current());
                    onPlayStateChanged(svc.isPlaying());
                }
            }

            @Override
            public void onDisconnected() {
                svc = null;
                bootGate.resetService();
            }
        });

        refreshPlaylists();
        if (!library.tracks.isEmpty()) {
            scannedOnce = true;
            refreshLibraryUi();
            bootGate.libraryReady();
        }
        refreshPermissionState();
        askNotificationPermission();
    }

    /**
     * 恢复流程的时序开关：扫描完成 + 服务连上，两个都到齐才补齐队列。
     *
     * 抽成 BootGate 而不是在两个回调里各写一句 if —— 因为那样
     * 两边都可能跑在对方还没就绪的时候，就会出现歌名显示成路径、封面空白。
     */
    private final com.minis.music.data.BootGate bootGate =
            new com.minis.music.data.BootGate();

    private void installBootGate() {
        bootGate.setAction(new Runnable() {
            @Override
            public void run() {
                if (svc == null) return;
                com.minis.music.util.CrashLog.log("Restore", "曲库+服务都就绪，补齐队列");
                svc.patchQueue(library);
                if (svc.current() != null) onTrackChanged(svc.current());
            }
        });
    }

    /** Android 13+ 不申请 POST_NOTIFICATIONS 的话，通知栏播放控件不会显示 */
    private void askNotificationPermission() {
        if (Build.VERSION.SDK_INT < 33) return;
        if (checkSelfPermission("android.permission.POST_NOTIFICATIONS")
                == PackageManager.PERMISSION_GRANTED) return;
        requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 101);
    }

    // ------------------------------------------------------------ 视图初始化
    private void bindViews() {
        pages = new View[]{
                findViewById(R.id.pageLibrary),
                findViewById(R.id.pageSongs),
                findViewById(R.id.pageAlbums),
                findViewById(R.id.pageArtists),
                findViewById(R.id.pageAnalytics)
        };
        pageDetail = findViewById(R.id.pageDetail);
        permScreen = findViewById(R.id.permScreen);
        tabBarView = findViewById(R.id.tabBar);
        mini = findViewById(R.id.mini);

        listSongs = (RecyclerView) findViewById(R.id.listSongs);
        listArtists = (ListView) findViewById(R.id.listArtists);

        detailRv = (RecyclerView) findViewById(R.id.detailRv);
        gridAlbums = (GridView) findViewById(R.id.gridAlbums);

        permBody = (TextView) findViewById(R.id.permBody);
        btnGrant = (TextView) findViewById(R.id.btnGrant);
        btnRecheck = (TextView) findViewById(R.id.btnRecheck);
        libEmpty = (TextView) findViewById(R.id.libEmpty);
        libHint = (TextView) findViewById(R.id.libHint);

        miniTitle = (TextView) findViewById(R.id.miniTitle);
        miniArtist = (TextView) findViewById(R.id.miniArtist);
        miniPlay = (TextView) findViewById(R.id.miniPlay);
        miniPrev = (TextView) findViewById(R.id.miniPrev);
        miniNext = (TextView) findViewById(R.id.miniNext);
        miniCover = (CoverView) findViewById(R.id.miniCover);

        listenContinueTitle = (TextView) findViewById(R.id.listenContinueTitle);
        listenContinueSub = (TextView) findViewById(R.id.listenContinueSub);
        listenContinueCover = (com.minis.music.ui.CoverView) findViewById(R.id.listenContinueCover);
        listenRecentRow = (LinearLayout) findViewById(R.id.listenRecentRow);
        searchSongs = (EditText) findViewById(R.id.searchSongs);
        searchAlbums = (EditText) findViewById(R.id.searchAlbums);
        searchArtists = (EditText) findViewById(R.id.searchArtists);
        wirePageSearches();
        pagePlaylists = findViewById(R.id.pagePlaylists);
        plList = (ListView) findViewById(R.id.plList);
        plEmpty = (TextView) findViewById(R.id.plEmpty);
        wirePlaylists();

        initTaskBanner();
        pageQueue = findViewById(R.id.pageQueue);
        queueList = (RecyclerView) findViewById(R.id.queueList);
        queueEmpty = (TextView) findViewById(R.id.queueEmpty);
        // 队列页在根布局（播放页之上），不受 contentHost 的 padding 保护，
        // edge-to-edge 下要自己避开状态栏
        com.minis.music.util.EdgeToEdge.padTop(this, pageQueue);
        wireQueuePage();
        onlineGuide = findViewById(R.id.onlineRoot);
        if (onlineGuide != null) {
            com.minis.music.util.EdgeToEdge.padTop(this, onlineGuide);
            com.minis.music.util.EdgeToEdge.padBottom(this, onlineGuide);
            wireOnlineGuide();
        }
        nowPlaying = (NowPlayingView) findViewById(R.id.nowPlaying);
        nowPlaying.setHost(new NowPlayingView.Host() {
            @Override
            public void onRequestClose() {
                closeNowPlaying();
            }

            @Override
            public void onRequestQueue() {
                showNowPlayingMenu();
            }

            @Override
            public void onToggleFavorite() {
                toggleFavoriteOfCurrent();
            }

            @Override
            public void onRequestMenu() {
                showNowPlayingMenu();
            }
        });
        nowPlaying.setCoverCorner(12f);
        nowPlaying.setCoverShadow(24f);
    }

    private void buildTabs() {
        LinearLayout bar = (LinearLayout) tabBarView;
        tabBar = new TabBar(this,
                new int[]{R.drawable.ic_tab_home, R.drawable.ic_tab_search,
                        R.drawable.ic_tab_library, R.drawable.ic_tune},
                new String[]{"首页", "探索", "曲库", "设置"});
        bar.addView(tabBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        tabBar.setOnTabSelected(new TabBar.OnTabSelected() {
            @Override
            public void onSelected(int nav) {
                if (nav == 3) {
                    tabBar.setSelectedSilently(navForPage(currentPage));
                    openSettings();
                } else if (nav == 0) showTab(TAB_ANALYTICS);
                else if (nav == 1) showTab(TAB_SONGS);
                else showTab(TAB_LIBRARY);
            }
        });
        showTab(TAB_LIBRARY);
    }

    /**
     * 切 Tab 时该收起哪些浮层。
     *
     * 抽成静态方法是为了能单测 —— 这个逻辑漏一句就是
     * 「底部五个按钮点了没反应」，但人工测很容易因为"先点了返回"而测不出来。
     */
    static boolean shouldClosePlaylistsOnTabSwitch() {
        return true;
    }

    private static int navForPage(int page) {
        if (page == TAB_ANALYTICS) return 0;
        if (page == TAB_SONGS) return 1;
        return 2;
    }

    private void showTab(int index) {
        hideDetail();
        // ★ 播放列表是盖在 Tab 页之上的浮层，切 Tab 时必须一起收起。
        //   之前漏了这一句：浮层还在可见状态，下面的页面其实已经换了，
        //   但用户看到的仍是播放列表 —— 表现就是「底部五个按钮点了没反应」。
        //   这里不走淡出动画：切 Tab 是即时动作，让它立刻消失更自然。
        if (shouldClosePlaylistsOnTabSwitch()) closePlaylistsNow();
        for (int i = 0; i < pages.length; i++) {
            pages[i].setVisibility(i == index ? View.VISIBLE : View.GONE);
        }
        currentPage = index;
        tabBar.setSelectedSilently(navForPage(index));
        resetHeaderOf(index);
        if (index == TAB_ANALYTICS) refreshListen();
    }

    /**
     * 切到某个 Tab 时把大标题复位成展开态。
     *
     * 不复位的话，上次在这个页面滚到下面的状态会残留 ——
     * 进来就看到小标题顶在中间、大标题不见了。
     */
    /** 标题不再随列表收缩（都是固定的），没有状态需要复位 */
    private void resetHeaderOf(int index) {
    }

    // ------------------------------------------------------------ 资料库页
    private void wireLibraryPage() {
        findViewById(R.id.tileArtists).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                goTab(TAB_ARTISTS);
            }
        });
        findViewById(R.id.tileAlbums).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                goTab(TAB_ALBUMS);
            }
        });
        findViewById(R.id.tileSongs).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                goTab(TAB_SONGS);
            }
        });
        findViewById(R.id.tilePlaylists).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openPlaylists();
            }
        });
        findViewById(R.id.btnBatchMatch).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                batchMatchAll();
            }
        });
        findViewById(R.id.btnFixUnknown).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                fixUnknownDialog();
            }
        });
        findViewById(R.id.btnOnlineMusic).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                com.minis.music.util.CrashLog.log("Online", "card click");
                open24BitOnline();
            }
        });
        findViewById(R.id.btnShuffleAll).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (library.tracks.isEmpty() || svc == null) return;
                svc.setQueueKeepShuffle(library.tracks,
                        shuffleStart(library.tracks.size()));
                svc.playIndex(0);
                toast("已随机播放全部 " + library.tracks.size() + " 首");
            }
        });
    }

    /**
     * 随机播放的起点。
     *
     * 为什么不能固定传 0：Queue.applyShuffle 会把「当前曲目」固定在队列第一位
     * 再打乱其余 —— 所以传 0 就是"永远从列表第一首开始，后面才随机"。
     * 传一个随机下标，那首歌被固定到第一位，效果就是真正的随机起播。
     */
    private int shuffleStart(int size) {
        if (size <= 1) return 0;
        return new java.util.Random().nextInt(size);
    }

    private void goTab(int tab) { showTab(tab); }

    private void renderLibrary() {
        ((TextView) findViewById(R.id.tileArtistsCount)).setText(library.artists.size() + " 位");
        ((TextView) findViewById(R.id.tileAlbumsCount)).setText(library.albums.size() + " 张");
        ((TextView) findViewById(R.id.tileSongsCount)).setText(library.tracks.size() + " 首");
        ((TextView) findViewById(R.id.tilePlaylistsCount)).setText(playlists.all().size() + " 个");
        long totalBytes = 0, totalMs = 0;
        for (Track t : library.tracks) {
            totalBytes += Math.max(0, t.size);
            totalMs += Math.max(0, t.durationMs);
        }
        long mins = totalMs / 60000;
        String durText = mins >= 60 ? (mins / 60) + " 小时 " + (mins % 60) + " 分钟" : mins + " 分钟";
        android.widget.TextView summary = (android.widget.TextView) findViewById(R.id.libSummary);
        if (summary != null) summary.setText("LOCAL LIBRARY  ·  " + library.tracks.size() + " 首歌曲  /  "
                + library.albums.size() + " 张专辑  /  " + library.artists.size() + " 位艺人\n"
                + humanSize(totalBytes) + "  ·  " + durText + "  ·  "
                + playlists.all().size() + " 个播放列表");

        LinearLayout row = (LinearLayout) findViewById(R.id.recentRow);
        row.removeAllViews();
        List<Album> recent = library.recentAlbums(10);
        float d = getResources().getDisplayMetrics().density;
        int cardW = Math.round(146 * d);
        int coverH = Math.round(113 * d);
        for (final Album a : recent) {
            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.VERTICAL);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(cardW,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.rightMargin = Math.round(12 * d);
            card.setLayoutParams(lp);

            CoverView cv = new CoverView(this);
            cv.setLayoutParams(new LinearLayout.LayoutParams(cardW, coverH));
            card.addView(cv);

            TextView name = new TextView(this);
            name.setText(a.name);
            name.setTextSize(12f);
            name.setTextColor(getColor(R.color.text_primary));
            name.setMaxLines(1);
            name.setEllipsize(android.text.TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            nlp.topMargin = Math.round(7 * d);
            name.setLayoutParams(nlp);
            card.addView(name);

            TextView artist = new TextView(this);
            artist.setText(a.artist);
            artist.setTextSize(10f);
            artist.setTextColor(getColor(R.color.text_secondary));
            artist.setMaxLines(1);
            artist.setEllipsize(android.text.TextUtils.TruncateAt.END);
            card.addView(artist);

            loadAlbumArt(a, coverH, cv);
            card.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    openAlbum(a, TAB_LIBRARY);
                }
            });
            row.addView(card);
        }
        if (recent.isEmpty()) {
            libHint.setText("扫描完成后，最近添加的专辑会出现在这里");
        } else {
            libHint.setText("");
        }

        // 有"未知艺人"/"未知专辑"时给一个补全入口
        final int unknown = countUnknown();
        TextView fix = (TextView) findViewById(R.id.btnFixUnknown);
        if (unknown > 0) {
            fix.setVisibility(View.VISIBLE);
            fix.setText("有 " + unknown + " 首歌缺艺人/专辑信息 · 点此查看是哪几首");
        } else {
            fix.setVisibility(View.GONE);
        }
    }

    private void loadAlbumArt(final Album a, final int px, final CoverView target) {
        for (Track t : a.tracks) {
            if (!t.hasCover()) continue;
            final String key = a.key;
            target.setTag(R.id.cover, key);
            CoverStore.load(this, t, px, new CoverStore.Cb() {
                @Override
                public void onCover(Bitmap bmp) {
                    Object tag = target.getTag(R.id.cover);
                    if (tag != null && tag.equals(key)) target.setBitmap(bmp);
                }
            });
            return;
        }
    }

    /**
     * 执行一段需要 svc 的代码，自动处理"服务未绑定/已断开"。
     *
     * 为什么需要：服务被系统杀掉时 **不会回调 onServiceDisconnected**
     * （日志里 32 次重建、0 次 disconnected 就是证据），
     * 很多地方写着 `if (svc == null) return;` 之后就裸用 svc，
     * 一旦服务在这两步之间死掉就会 NPE 闪退。
     *
     * 这里统一包一层：null 检查 + try/catch + 记日志。
     */
    private interface SvcTask {
        void run(PlayerService s) throws Exception;
    }

    private void withSvc(final SvcTask task) {
        if (svc != null) {
            try {
                task.run(svc);
            } catch (Throwable e) {
                com.minis.music.util.CrashLog.soft("withSvc", e);
                toast("播放服务连接异常，正在重连");
                svc = null;
                connection.ensureBound();
            }
            return;
        }
        // 连接尚未完成：命令排队，PlaybackConnection 在 onServiceConnected 后立即执行。
        connection.run(new PlaybackConnection.Task() {
            @Override
            public void run(PlayerService service) throws Exception {
                task.run(service);
            }
        });
        toast("播放服务启动中，操作已排队");
    }

    /** 确保播放服务已绑定；连接过程由 PlaybackConnection 统一处理。 */
    private boolean ensureService() {
        if (svc != null) return true;
        connection.ensureBound();
        return false;
    }

    // ------------------------------------------------------------ 歌曲页
    private void wireSongsPage() {
        songRvAdapter = new TrackRecyclerAdapter(this);
        listSongs.setLayoutManager(new LinearLayoutManager(this));

        // 把 XML 里的头部（大标题 + 搜索框 + 播放/随机播放）挂到列表上跟着一起滚。
        // 参考 Apple Music：标题滚出去后不占地方，而不是固定占着几十 dp。
        // ★ 头部固定（和专辑/艺人/搜索页一致），不再塞进列表里跟着滚。
        //
        //   为什么改回来：之前用 HeaderAdapter 把「大标题 + 搜索框 + 播放按钮」
        //   包进 RecyclerView 当头部，模仿 Apple Music 的滚动大标题。
        //   代价是所有 adapter 位置都成了「外层坐标」（含头部偏移），
        //   点歌会播错、搜索结果 1 行时点击被吞 —— 这一整类 bug 都是它带来的。
        //   固定之后 position == 数据下标，1:1，全部消失。
        //
        //   另外，用户搜完歌正要挑的时候，搜索框滚走本身就不好用。
        View songsHeader = findViewById(R.id.songsHeader);
        listSongs.setAdapter(songRvAdapter);
        View.OnClickListener filterClick = new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (v.getId() == R.id.songFilterLossless) songFilterMode = 1;
                else if (v.getId() == R.id.songFilterRecent) songFilterMode = 2;
                else if (v.getId() == R.id.songFilterFrequent) songFilterMode = 3;
                else songFilterMode = 0;
                updateSongFilterChips();
                filterSongs(searchSongs == null ? "" : searchSongs.getText().toString());
            }
        };
        int[] chipIds = {R.id.songFilterAll, R.id.songFilterLossless, R.id.songFilterRecent, R.id.songFilterFrequent};
        for (int id : chipIds) { View c = findViewById(id); if (c != null) c.setOnClickListener(filterClick); }
        // 滚动时用固定大小，省掉每行的 measure 开销
        listSongs.setHasFixedSize(true);
        // ★ 这两个按钮只对「列表里当前显示的歌」生效。
        //
        //   之前用的是 library.tracks（完整曲库）—— 用户搜了"爱"看到 8 首，
        //   点播放却从曲库第一首（阿刁）开始，完全不在这 8 首里。
        //   搜索框为空时 items() 就是完整列表，所以无脑用 items() 都对。
        View playAll = songsHeader.findViewById(R.id.btnPlayAll);
        if (playAll != null) {
            playAll.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    final List<Track> shown = songRvAdapter.items();
                    if (shown.isEmpty()) return;
                    withSvc(new SvcTask() {
                        @Override
                        public void run(PlayerService s) {
                            s.setShuffle(false);
                            s.setQueue(shown, 0);
                            s.playIndex(0);
                        }
                    });
                }
            });
        }
        View shuffleSongs = songsHeader.findViewById(R.id.btnShuffleSongs);
        if (shuffleSongs != null) {
            shuffleSongs.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    final List<Track> shown = songRvAdapter.items();
                    if (shown.isEmpty()) return;
                    // 起点也要随机：applyShuffle 会把 startIndex 那首固定在第一位，
                    // 传 0 的话"随机播放"永远从列表第一首开始（用户能听出来）
                    final int start = shuffleStart(shown.size());
                    withSvc(new SvcTask() {
                        @Override
                        public void run(PlayerService s) {
                            s.setQueueKeepShuffle(shown, start);
                            s.playIndex(0);
                        }
                    });
                }
            });
        }

        songRvAdapter.setOnTrackClick(new TrackRecyclerAdapter.OnTrackClick() {
            @Override
            public void onClick(Track t, int position) {
                // ★ 队列必须用「列表当前显示的那份」。
                //   搜索过滤后 position 是过滤后的下标，
                //   而 library.tracks 是完整列表 —— 直接套用会播错歌。
                final java.util.List<Track> shown = songRvAdapter.items();
                final int playAt = position;
                if (shown.isEmpty() || playAt < 0 || playAt >= shown.size()) return;
                withSvc(new SvcTask() {
                    @Override
                    public void run(PlayerService s) {
                        s.setShuffle(false);
                        s.setQueue(shown, playAt);
                        s.playIndex(playAt);
                    }
                });
            }

            @Override
            public void onLongClick(Track t, int position) {
                showTrackMenu(t);
            }
        });
    }

    // ------------------------------------------------------------ 专辑页
    private void wireAlbumsPage() {
        float d = getResources().getDisplayMetrics().density;
        // 列宽 = (屏宽 - 左右 padding - 列间距) / 2
        // 必须把结果显式 setColumnWidth 给 GridView，
        // 否则它会用 stretchMode 自己均分，算出和这里不一致的宽度，
        // 封面被拉伸就糊了。
        int padSide = Math.round(16 * d);
        int spacing = Math.round(12 * d);
        int avail = getResources().getDisplayMetrics().widthPixels - padSide * 2;
        int cellW = (avail - spacing) / 2;
        gridAlbums.setColumnWidth(cellW);
        gridAlbums.setNumColumns(GridView.AUTO_FIT);   // 由列宽决定列数，避免硬编码 2 和实际对不上
        gridAlbums.setStretchMode(GridView.STRETCH_COLUMN_WIDTH);
        albumAdapter = new AlbumAdapter(this, cellW);
        gridAlbums.setAdapter(albumAdapter);
        gridAlbums.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            @Override
            public void onItemClick(AdapterView<?> p, View v, int i, long id) {
                openAlbum(albumAdapter.getItem(i), TAB_ALBUMS);
            }
        });
    }

    // ------------------------------------------------------------ 艺人页
    private void wireArtistsPage() {
        artistAdapter = new ArtistAdapter(this);
        listArtists.setAdapter(artistAdapter);
        listArtists.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            @Override
            public void onItemClick(AdapterView<?> p, View v, int i, long id) {
                openArtist(artistAdapter.getItem(i));
            }
        });
    }

    // ------------------------------------------------------------ 聆听 / Mix
    private void wireListenPage() {
        View c = findViewById(R.id.listenContinueCard);
        if (c != null) c.setOnClickListener(new View.OnClickListener(){ public void onClick(View v){ continueListening(); }});
        bindMix(R.id.listenMixFrequent, 0);
        bindMix(R.id.listenMixNew, 1);
        bindMix(R.id.listenMixLossless, 2);
        bindMix(R.id.listenMixRandom, 3);
        arrangeHomeMixShelf();
        if (listenContinueCover != null) listenContinueCover.setRotation(-2.2f);
    }

    /** 将 2×2 Mix 卡片重排成 Sona 150dp 横向货架。 */
    private void arrangeHomeMixShelf() {
        LinearLayout c1 = (LinearLayout) findViewById(R.id.listenMixFrequent);
        LinearLayout c2 = (LinearLayout) findViewById(R.id.listenMixNew);
        LinearLayout c3 = (LinearLayout) findViewById(R.id.listenMixLossless);
        LinearLayout c4 = (LinearLayout) findViewById(R.id.listenMixRandom);
        if (c1 == null || c2 == null || c3 == null || c4 == null) return;
        LinearLayout row1 = (LinearLayout) c1.getParent(); LinearLayout row2 = (LinearLayout) c3.getParent();
        if (row1 == null || row2 == null || row1 == row2 || !(row1.getParent() instanceof LinearLayout)) return;
        LinearLayout content = (LinearLayout) row1.getParent(); int at = content.indexOfChild(row1);
        row1.removeView(c1); row1.removeView(c2); row2.removeView(c3); row2.removeView(c4);
        content.removeView(row1); content.removeView(row2);
        float d = getResources().getDisplayMetrics().density; LinearLayout shelf = new LinearLayout(this); shelf.setOrientation(LinearLayout.HORIZONTAL); shelf.setPadding(Math.round(2*d),0,Math.round(8*d),0);
        LinearLayout[] cards = {c1,c2,c3,c4};
        for (int i=0;i<cards.length;i++) { LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(Math.round(150*d), Math.round(112*d)); lp.rightMargin = Math.round(10*d); cards[i].setLayoutParams(lp); shelf.addView(cards[i]); }
        android.widget.HorizontalScrollView hs = new android.widget.HorizontalScrollView(this); hs.setHorizontalScrollBarEnabled(false); hs.setClipToPadding(false); hs.addView(shelf, new android.widget.FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout.LayoutParams hslp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hslp.topMargin = Math.round(10 * d);
        content.addView(hs, at, hslp);
    }

    private void bindMix(int id, final int kind) {
        View v = findViewById(id);
        if (v != null) v.setOnClickListener(new View.OnClickListener(){ public void onClick(View x){ playMix(kind); }});
    }

    private void continueListening() {
        if (svc == null || listenContinueTrack == null) { toast("还没有上次播放记录"); return; }
        int idx = library.tracks.indexOf(listenContinueTrack);
        if (idx < 0) { toast("上次播放的歌曲已不在曲库中"); return; }
        svc.setShuffle(false);
        svc.setQueue(library.tracks, idx);
        svc.playIndex(idx);
        if (listenLastPlay != null && listenLastPlay.positionMs > 0) svc.seekTo(listenLastPlay.positionMs);
    }

    private void playMix(int kind) {
        if (svc == null || library.tracks.isEmpty()) { toast("曲库里还没有歌曲"); return; }
        List<Track> list = new ArrayList<Track>(library.tracks);
        if (kind == 0) java.util.Collections.sort(list, new java.util.Comparator<Track>(){ public int compare(Track a, Track b){ int c=Integer.compare(b.playCount,a.playCount); return c!=0?c:Long.compare(b.lastPlayedAt,a.lastPlayedAt); }});
        else if (kind == 1) java.util.Collections.sort(list, new java.util.Comparator<Track>(){ public int compare(Track a, Track b){ return Long.compare(b.mtime,a.mtime); }});
        else if (kind == 2) {
            List<Track> ll = new ArrayList<Track>();
            for (Track t : list) { String p=t.path.toLowerCase(java.util.Locale.US); if (p.endsWith(".flac")||p.endsWith(".wav")||p.endsWith(".aiff")||p.endsWith(".aif")||p.endsWith(".ape")||p.endsWith(".wv")) ll.add(t); }
            list = ll;
        } else java.util.Collections.shuffle(list, new java.util.Random());
        if (list.isEmpty()) { toast("这一类暂时没有歌曲"); return; }
        int limit = Math.min(list.size(), kind == 0 ? 30 : (kind == 1 ? 20 : list.size()));
        list = new ArrayList<Track>(list.subList(0, limit));
        if (kind == 3) { svc.setQueueKeepShuffle(list, new java.util.Random().nextInt(list.size())); svc.playIndex(0); }
        else { svc.setShuffle(false); svc.setQueue(list, 0); svc.playIndex(0); }
        toast("已开始播放 Mix");
    }

    private void refreshListen() {
        if (listenContinueTitle == null) return;
        listenLastPlay = com.minis.music.data.LastPlay.load(this);
        listenContinueTrack = null;
        if (listenLastPlay != null) for (Track t : library.tracks) if (t.path.equals(listenLastPlay.path)) { listenContinueTrack = t; break; }
        if (listenContinueTrack == null) {
            listenContinueTitle.setText("还没有播放记录"); listenContinueSub.setText("从下面选一个 Mix 开始聆听"); listenContinueCover.setBitmap(null);
        } else {
            Track t = listenContinueTrack;
            listenContinueTitle.setText(t.displayTitle());
            listenContinueSub.setText(t.displayArtist() + " · " + Track.formatDuration(listenLastPlay.positionMs) + " / " + Track.formatDuration(t.durationMs));
            listenContinueCover.setBitmap(null);
            if (t.hasCover()) com.minis.music.util.CoverStore.load(this, t, Math.round(92*getResources().getDisplayMetrics().density), new com.minis.music.util.CoverStore.Cb(){ public void onCover(Bitmap bmp){ listenContinueCover.setBitmap(bmp); }});
        }
        int frequent=0, ll=0;
        for (Track t : library.tracks) { if (t.playCount>0) frequent++; String p=t.path.toLowerCase(java.util.Locale.US); if (p.endsWith(".flac")||p.endsWith(".wav")||p.endsWith(".aiff")||p.endsWith(".ape")) ll++; }
        ((TextView)findViewById(R.id.listenMixFrequentMeta)).setText(Math.max(frequent,1)+" 首常听歌曲");
        ((TextView)findViewById(R.id.listenMixNewMeta)).setText(Math.min(library.tracks.size(),20)+" 首最近入库");
        ((TextView)findViewById(R.id.listenMixLosslessMeta)).setText(ll+" 首无损音频");
        if (listenRecentRow == null) return;
        listenRecentRow.removeAllViews();
        List<Album> recentAlbums = library.recentAlbums(8);
        if (recentAlbums.isEmpty()) recentAlbums = library.albums;
        float d = getResources().getDisplayMetrics().density;
        int coverPx = Math.round(128 * d);
        for (int i = 0; i < Math.min(8, recentAlbums.size()); i++) {
            final Album a = recentAlbums.get(i);
            LinearLayout col = new LinearLayout(this); col.setOrientation(LinearLayout.VERTICAL);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(Math.round(146*d), ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.rightMargin = Math.round(11*d); col.setLayoutParams(lp);
            com.minis.music.ui.CoverView cv = new com.minis.music.ui.CoverView(this);
            cv.setLayoutParams(new LinearLayout.LayoutParams(Math.round(128*d), Math.round(128*d))); cv.setCornerDp(18f); col.addView(cv);
            TextView name = new TextView(this); name.setText(a.name); name.setTextSize(12f); name.setTextColor(getColor(R.color.text_primary)); name.setMaxLines(1); name.setEllipsize(android.text.TextUtils.TruncateAt.END); name.setPadding(Math.round(3*d),Math.round(7*d),0,0); col.addView(name);
            TextView sub = new TextView(this); sub.setText(a.artist); sub.setTextSize(9f); sub.setTextColor(getColor(R.color.text_secondary)); sub.setMaxLines(1); sub.setEllipsize(android.text.TextUtils.TruncateAt.END); sub.setPadding(Math.round(3*d),Math.round(2*d),0,0); col.addView(sub);
            loadAlbumArt(a, coverPx, cv);
            col.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { openAlbum(a, TAB_ANALYTICS); } });
            listenRecentRow.addView(col);
        }
        if (recentAlbums.isEmpty()) { TextView empty = new TextView(this); empty.setText("扫描曲库后，这里会出现最近添加的专辑"); empty.setTextColor(getColor(R.color.text_secondary)); empty.setTextSize(11f); listenRecentRow.addView(empty); }
    }

    private void wirePageSearches() {
        android.text.TextWatcher songsW = new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(android.text.Editable e) {
                filterSongs(e.toString());
            }
        };
        if (searchSongs != null) searchSongs.addTextChangedListener(songsW);

        if (searchAlbums != null) {
            searchAlbums.addTextChangedListener(new android.text.TextWatcher() {
                @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
                @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
                @Override public void afterTextChanged(android.text.Editable e) {
                    filterAlbums(e.toString());
                }
            });
        }

        if (searchArtists != null) {
            searchArtists.addTextChangedListener(new android.text.TextWatcher() {
                @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
                @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
                @Override public void afterTextChanged(android.text.Editable e) {
                    filterArtists(e.toString());
                }
            });
        }
    }

    private void updateSongFilterChips() {
        int[] ids = {R.id.songFilterAll, R.id.songFilterLossless, R.id.songFilterRecent, R.id.songFilterFrequent};
        for (int i = 0; i < ids.length; i++) {
            TextView v = (TextView) findViewById(ids[i]);
            if (v != null) v.setTextColor(getColor(i == songFilterMode ? R.color.accent : R.color.text_secondary));
        }
    }

    /** Sona Explore：根据本地曲库流派生成 2×3 彩色分类网格。 */
    private void renderExploreGenres() {
        LinearLayout grid = (LinearLayout) findViewById(R.id.exploreGenreGrid);
        View wrap = findViewById(R.id.exploreGenreWrap);
        if (grid == null) return;
        grid.removeAllViews();
        final java.util.Map<String,Integer> counts = new java.util.LinkedHashMap<String,Integer>();
        for (Track t : library.tracks) {
            String g = t.genre == null ? "" : t.genre.trim();
            if (g.length() == 0 || "未知".equals(g)) continue;
            counts.put(g, (counts.containsKey(g) ? counts.get(g) : 0) + 1);
        }
        List<java.util.Map.Entry<String,Integer>> list = new ArrayList<java.util.Map.Entry<String,Integer>>(counts.entrySet());
        java.util.Collections.sort(list, new java.util.Comparator<java.util.Map.Entry<String,Integer>>() {
            public int compare(java.util.Map.Entry<String,Integer> a, java.util.Map.Entry<String,Integer> b) { return Integer.compare(b.getValue(), a.getValue()); }
        });
        int n = Math.min(6, list.size());
        if (wrap != null) wrap.setVisibility(n == 0 ? View.GONE : View.VISIBLE);
        if (n == 0) return;
        int[] bgs = {R.drawable.bg_mix_red, R.drawable.bg_mix_blue, R.drawable.bg_mix_gold,
                R.drawable.bg_mix_violet, R.drawable.bg_genre_teal, R.drawable.bg_genre_orange};
        float d = getResources().getDisplayMetrics().density;
        int rows = (n + 1) / 2;
        for (int r = 0; r < rows; r++) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (r > 0) rlp.topMargin = Math.round(10 * d);
            row.setLayoutParams(rlp);
            for (int c = 0; c < 2; c++) {
                int i = r * 2 + c;
                if (i >= n) {
                    View spacer = new View(this);
                    LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(0, Math.round(74 * d), 1f);
                    if (c == 1) slp.leftMargin = Math.round(10 * d);
                    row.addView(spacer, slp);
                    continue;
                }
                final String genre = list.get(i).getKey();
                LinearLayout tile = new LinearLayout(this);
                tile.setOrientation(LinearLayout.VERTICAL);
                tile.setGravity(android.view.Gravity.CENTER_VERTICAL);
                tile.setBackgroundResource(bgs[i % bgs.length]);
                tile.setPadding(Math.round(13 * d), 0, Math.round(13 * d), 0);
                LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, Math.round(74 * d), 1f);
                if (c == 1) tlp.leftMargin = Math.round(10 * d);
                TextView name = new TextView(this);
                name.setText(genre);
                name.setTextColor(0xFFFFFFFF);
                name.setTextSize(15f);
                name.setTypeface(null, android.graphics.Typeface.BOLD);
                name.setMaxLines(1);
                name.setEllipsize(android.text.TextUtils.TruncateAt.END);
                tile.addView(name, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
                TextView meta = new TextView(this);
                meta.setText(list.get(i).getValue() + " 首 · 本地曲库");
                meta.setTextColor(0xB3FFFFFF);
                meta.setTextSize(9.5f);
                meta.setMaxLines(1);
                LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                mlp.topMargin = Math.round(3 * d);
                tile.addView(meta, mlp);
                tile.setOnClickListener(new View.OnClickListener() {
                    public void onClick(View v) {
                        if (searchSongs != null) searchSongs.setText(genre);
                    }
                });
                row.addView(tile, tlp);
            }
            grid.addView(row);
        }
    }

    private void filterSongs(String q) {
        if (songRvAdapter == null) return;
        List<Track> base = new ArrayList<Track>();
        for (Track t : library.tracks) {
            String p = t.path.toLowerCase(java.util.Locale.US);
            if (songFilterMode == 1 && !(p.endsWith(".flac") || p.endsWith(".wav") || p.endsWith(".aiff") || p.endsWith(".ape") || p.endsWith(".wv"))) continue;
            base.add(t);
        }
        if (songFilterMode == 2) java.util.Collections.sort(base, new java.util.Comparator<Track>() { public int compare(Track a, Track b) { return Long.compare(b.mtime, a.mtime); } });
        else if (songFilterMode == 3) java.util.Collections.sort(base, new java.util.Comparator<Track>() { public int compare(Track a, Track b) { return Integer.compare(b.playCount, a.playCount); } });
        String k = q == null ? "" : q.trim();
        if (k.length() >= 2) { searchHistoryPending = k; searchHistoryHandler.removeCallbacksAndMessages(null); searchHistoryHandler.postDelayed(new Runnable() { public void run() { saveSearchTerm(searchHistoryPending); } }, 900); }
        View genreWrap = findViewById(R.id.exploreGenreWrap);
        if (genreWrap != null) {
            View g = findViewById(R.id.exploreGenreGrid);
            boolean hasGenres = g instanceof android.view.ViewGroup && ((android.view.ViewGroup) g).getChildCount() > 0;
            genreWrap.setVisibility(k.length() == 0 && hasGenres ? View.VISIBLE : View.GONE);
        }
        if (k.length() == 0) { songRvAdapter.submit(base); renderExploreGlobal(base.size(), 0, 0, 0, false); return; }
        List<Track> hits = new ArrayList<Track>(); String lower = k.toLowerCase(java.util.Locale.getDefault());
        for (Track t : base) if (t.displayTitle().toLowerCase(java.util.Locale.getDefault()).contains(lower) || t.displayArtist().toLowerCase(java.util.Locale.getDefault()).contains(lower) || t.displayAlbum().toLowerCase(java.util.Locale.getDefault()).contains(lower) || (t.genre != null && t.genre.toLowerCase(java.util.Locale.getDefault()).contains(lower))) hits.add(t);
        songRvAdapter.submit(hits);
        renderExploreGlobal(hits.size(), library.searchAlbums(k).size(), library.searchArtists(k).size(), countMatchingPlaylists(lower), true);
    }

    private int countMatchingPlaylists(String lower) {
        int n = 0; for (com.minis.music.data.Playlist p : playlists.all()) if (p.name != null && p.name.toLowerCase(java.util.Locale.getDefault()).contains(lower)) n++; return n;
    }

    /** Explore 全局搜索：歌曲列表 + 专辑/艺人/歌单快捷结果。 */
    private void renderExploreGlobal(int songs, int albums, int artists, int lists, boolean searching) {
        android.widget.TextView hint = (android.widget.TextView) findViewById(R.id.exploreResultHint);
        if (hint != null) hint.setText(searching ? "歌曲 " + songs + " · 专辑 " + albums + " · 艺人 " + artists + " · 歌单 " + lists : "共 " + songs + " 首歌曲");
        android.view.View scroll = findViewById(R.id.exploreExtrasScroll);
        android.widget.LinearLayout row = (android.widget.LinearLayout) findViewById(R.id.exploreExtrasRow);
        if (scroll == null || row == null) return;
        row.removeAllViews();
        if (!searching) {
            List<String> history = loadSearchHistory();
            for (int i = 0; i < Math.min(6, history.size()); i++) { final String term = history.get(i); addExploreChip(row, "最近 · " + term, new android.view.View.OnClickListener() { public void onClick(android.view.View v) { if (searchSongs != null) { searchSongs.setText(term); searchSongs.setSelection(term.length()); } } }); }
            if (!history.isEmpty()) addExploreChip(row, "清空历史", new android.view.View.OnClickListener() { public void onClick(android.view.View v) { getSharedPreferences("explore_prefs", MODE_PRIVATE).edit().remove("search_history").apply(); renderExploreGlobal(songs, 0, 0, 0, false); } });
            scroll.setVisibility(row.getChildCount() == 0 ? android.view.View.GONE : android.view.View.VISIBLE); return;
        }
        String k = searchSongs == null ? "" : searchSongs.getText().toString().trim();
        String lower = k.toLowerCase(java.util.Locale.getDefault());
        int added = 0;
        for (final com.minis.music.data.Album a : library.searchAlbums(k)) {
            if (added++ >= 2) break; addExploreChip(row, "专辑 · " + a.name, new android.view.View.OnClickListener() { public void onClick(android.view.View v) { openAlbum(a, TAB_SONGS); } });
        }
        for (final com.minis.music.data.Artist a : library.searchArtists(k)) {
            if (added++ >= 4) break; addExploreChip(row, "艺人 · " + a.name, new android.view.View.OnClickListener() { public void onClick(android.view.View v) { openArtist(a); } });
        }
        for (final com.minis.music.data.Playlist p : playlists.all()) {
            if (added >= 6) break;
            if (p.name != null && p.name.toLowerCase(java.util.Locale.getDefault()).contains(lower)) {
                added++; addExploreChip(row, "歌单 · " + p.name, new android.view.View.OnClickListener() { public void onClick(android.view.View v) { openPlaylistDetail(p); } });
            }
        }
        scroll.setVisibility(added == 0 ? android.view.View.GONE : android.view.View.VISIBLE);
    }

    private List<String> loadSearchHistory() {
        List<String> out = new ArrayList<String>();
        try { org.json.JSONArray a = new org.json.JSONArray(getSharedPreferences("explore_prefs", MODE_PRIVATE).getString("search_history", "[]")); for (int i = 0; i < a.length(); i++) { String v = a.optString(i, ""); if (v.length() > 0) out.add(v); } } catch (Throwable ignored) {}
        return out;
    }
    private void saveSearchTerm(String term) {
        String t = term == null ? "" : term.trim(); if (t.length() < 2) return; List<String> list = loadSearchHistory(); list.remove(t); list.add(0, t); while (list.size() > 8) list.remove(list.size() - 1); org.json.JSONArray a = new org.json.JSONArray(); for (String v : list) a.put(v); getSharedPreferences("explore_prefs", MODE_PRIVATE).edit().putString("search_history", a.toString()).apply();
    }

    private void addExploreChip(android.widget.LinearLayout row, String text, android.view.View.OnClickListener click) {
        android.widget.TextView chip = new android.widget.TextView(this);
        float d = getResources().getDisplayMetrics().density;
        android.widget.LinearLayout.LayoutParams lp = new android.widget.LinearLayout.LayoutParams(android.view.ViewGroup.LayoutParams.WRAP_CONTENT, Math.round(32*d)); lp.rightMargin = Math.round(7*d); chip.setLayoutParams(lp);
        chip.setBackgroundResource(R.drawable.bg_action_pill); chip.setGravity(android.view.Gravity.CENTER); chip.setPadding(Math.round(11*d),0,Math.round(11*d),0);
        chip.setText(text); chip.setTextColor(getColor(R.color.text_primary)); chip.setTextSize(11f); chip.setTypeface(null, android.graphics.Typeface.BOLD); chip.setOnClickListener(click); row.addView(chip);
    }

    private void filterAlbums(String q) {
        if (albumAdapter == null) return;
        String k = q == null ? "" : q.trim();
        if (k.length() == 0) {
            albumAdapter.setData(library.albums);
            return;
        }
        albumAdapter.setData(library.searchAlbums(k));
    }

    private void filterArtists(String q) {
        if (artistAdapter == null) return;
        String k = q == null ? "" : q.trim();
        if (k.length() == 0) {
            artistAdapter.setData(library.artists);
            return;
        }
        artistAdapter.setData(library.searchArtists(k));
    }

    // ------------------------------------------------------------ 迷你条
    private void wireMiniBar() {
        mini.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openNowPlaying();
            }
        });
        miniCover.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openNowPlaying();
            }
        });
        miniTitle.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openNowPlaying();
            }
        });
        miniPlay.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (svc != null) svc.toggle();
            }
        });
        miniPrev.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (svc != null) svc.prev();
            }
        });
        miniNext.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (svc != null) svc.next();
            }
        });
        mini.setOnLongClickListener(new View.OnLongClickListener() {
            @Override
            public boolean onLongClick(View v) {
                if (svc == null) return true;
                int next = (svc.queue().repeat() + 1) % 3;
                svc.setRepeat(next);
                toast(next == Queue.REPEAT_OFF ? "循环：关闭"
                        : next == Queue.REPEAT_ALL ? "循环：全部" : "循环：单曲");
                return true;
            }
        });
    }

    private void openNowPlaying() {
        if (svc == null || svc.current() == null) {
            toast("先播一首歌");
            return;
        }
        npOpen = true;
        nowPlaying.resetTransform();
        // ★ 先把上一轮残留的 alpha 清干净，再决定要不要做转场。
        // 少了这一步，第二次打开时如果走"无封面可飞"的分支，界面就会是空白。
        nowPlaying.resetAlphaForShow();
        nowPlaying.bind(svc);
        if (svc != null && svc.current() != null) {
            nowPlaying.setFavorite(playlists.isFavorite(svc.current().path));
        }
        nowPlaying.setVisibility(View.VISIBLE);
        nowPlaying.startTicker();

        // 共享元素转场：封面从迷你条"长"到全屏
        View root = findViewById(android.R.id.content);
        if (root instanceof android.widget.FrameLayout
                && miniCover.getBitmap() != null) {
            nowPlaying.prepareForFlyIn();
            // 等一帧，让 Now Playing 布局完成，才能量到目标封面位置
            nowPlaying.post(new Runnable() {
                @Override
                public void run() {
                    com.minis.music.ui.FlyCover.run(
                            (android.widget.FrameLayout) findViewById(android.R.id.content),
                            miniCover, nowPlaying.coverView(), nowPlaying.coverBitmap(),
                            true,
                            new com.minis.music.ui.FlyCover.Done() {
                                @Override
                                public void onDone() {
                                    nowPlaying.onFlyInDone();
                                }
                            });
                    // 其它内容（文字/控件）淡入
                    nowPlaying.fadeInContent();
                }
            });
        } else {
            // 没有可飞行的封面：整体淡入。但内部 alpha 已经在上面归位过了，
            // 所以这里只动外层，不会出现"外层 1 内部 0"的空白。
            nowPlaying.setAlpha(0f);
            nowPlaying.setTranslationY(40 * getResources().getDisplayMetrics().density);
            nowPlaying.animate().alpha(1f).translationY(0f).setDuration(200).start();
        }
    }

    private void closeNowPlaying() {
        if (!npOpen) return;
        npOpen = false;
        nowPlaying.stopTicker();
        nowPlaying.cancelAutoHide();

        // 反向共享元素转场：封面缩回迷你条
        View root = findViewById(android.R.id.content);
        android.graphics.Bitmap bmp = nowPlaying.coverBitmap();
        if (root instanceof android.widget.FrameLayout && bmp != null
                && mini.getVisibility() == View.VISIBLE) {
            // 先让其它内容淡出，只留封面在飞
            nowPlaying.fadeOutContent();
            com.minis.music.ui.FlyCover.run(
                    (android.widget.FrameLayout) root,
                    miniCover, nowPlaying.coverView(), bmp, false,
                    new com.minis.music.ui.FlyCover.Done() {
                        @Override
                        public void onDone() {
                            nowPlaying.setVisibility(View.GONE);
                            nowPlaying.resetTransform();
                            nowPlaying.resetAlphaForShow();   // 下次打开是干净的
                        }
                    });
        } else {
            final View np = nowPlaying;
            np.animate().alpha(0f).translationY(40 * getResources().getDisplayMetrics().density)
                    .setDuration(180).withEndAction(new Runnable() {
                        @Override
                        public void run() {
                            np.setVisibility(View.GONE);
                        }
                    }).start();
        }
    }

    private void openAlbum(final Album a, int fromTab) {
        detailFromTab = fromTab;
        detailShowing = true;
        pageDetail.setVisibility(View.VISIBLE);
        ((TextView) findViewById(R.id.detailTitle)).setText(a.name);
        ((TextView) findViewById(R.id.detailArtist)).setText(a.artist);
        StringBuilder meta = new StringBuilder();
        Track first = a.cover();
        if (first != null && first.year > 0) meta.append(first.year).append(" · ");
        if (first != null && first.genre != null) {
            String g = first.genre.trim();
            if (g.length() > 0 && !"未知".equals(g)) meta.append(g).append(" · ");
        }
        meta.append(a.count()).append(" 首 · ").append(a.durationText());
        ((TextView) findViewById(R.id.detailMeta)).setText(meta.toString());
        renderDetailBadges(a.tracks);
        loadDetailHero(first, a.key);
        final Track artTrack = first;
        View more = findViewById(R.id.detailMore);
        if (more != null) {
            more.setVisibility(View.VISIBLE);
            more.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { showDetailMore(a.tracks, artTrack); }
            });
        }

        fillDetailTracks(a.tracks, "‹ " + a.artist);
        final List<Track> albumTracks = a.tracks;
        findViewById(R.id.detailPlayAll).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                withSvc(new SvcTask() {
                    @Override public void run(PlayerService s) {
                        s.setShuffle(false);
                        s.setQueue(albumTracks, 0);
                        s.playIndex(0);
                    }
                });
            }
        });
        findViewById(R.id.detailShuffle).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                withSvc(new SvcTask() {
                    @Override public void run(PlayerService s) {
                        s.setQueueKeepShuffle(albumTracks, shuffleStart(albumTracks.size()));
                        s.playIndex(0);
                    }
                });
                toast("随机播放这张专辑");
            }
        });
    }

    private void openArtist(final Artist a) {
        detailFromTab = TAB_ARTISTS;
        detailShowing = true;
        pageDetail.setVisibility(View.VISIBLE);
        ((TextView) findViewById(R.id.detailTitle)).setText(a.name);
        ((TextView) findViewById(R.id.detailArtist)).setText(a.albums.size() + " 张专辑 · " + a.tracks.size() + " 首歌");
        ((TextView) findViewById(R.id.detailMeta)).setText("艺人 · 本地曲库");
        renderDetailBadges(a.tracks);
        loadDetailHero(a.cover(), a.name);
        View moreA = findViewById(R.id.detailMore);
        if (moreA != null) {
            moreA.setVisibility(View.VISIBLE);
            moreA.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { showDetailMore(a.tracks, a.cover()); }
            });
        }
        fillDetailTracks(a.tracks, "‹ 艺人");
        findViewById(R.id.detailPlayAll).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (svc == null) return;
                svc.setShuffle(false);
                svc.setQueue(a.tracks, 0);
                svc.playIndex(0);
            }
        });
        findViewById(R.id.detailShuffle).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (svc == null) return;
                svc.setQueueKeepShuffle(a.tracks, 0);
                svc.playIndex(0);
                toast("随机播放 " + a.name);
            }
        });
        ScrollView sc = (ScrollView) findViewById(R.id.detailScroll);
        sc.post(new Runnable() {
            @Override
            public void run() {
                sc.scrollTo(0, 0);
            }
        });
    }

    private void fillDetailTracks(final List<Track> tracks, String backLabel) {
        ((TextView) findViewById(R.id.detailBack)).setText(backLabel);
        // 专辑/艺人用普通 LinearLayout + ScrollView；
        // 播放列表用独立 RecyclerView（见 showPlaylistTrackList）
        findViewById(R.id.detailScroll).setVisibility(View.VISIBLE);
        findViewById(R.id.detailTracks).setVisibility(View.VISIBLE);
        findViewById(R.id.detailRv).setVisibility(View.GONE);
        LinearLayout box = (LinearLayout) findViewById(R.id.detailTracks);
        box.removeAllViews();
        detailTrackRows.clear();
        detailTrackPaths.clear();
        LayoutInflater inf = LayoutInflater.from(this);
        for (int i = 0; i < tracks.size(); i++) {
            final Track t = tracks.get(i);
            View row = inf.inflate(R.layout.row_detail_track, box, false);
            ((TextView) row.findViewById(R.id.detailRowTitle)).setText(t.displayTitle());
            String fmt = trackFormat(t);
            String sub = t.displayArtist();
            if (fmt.length() > 0) sub += " · " + fmt;
            ((TextView) row.findViewById(R.id.detailRowSub)).setText(sub);
            ((TextView) row.findViewById(R.id.detailRowDur)).setText(
                    Track.formatDuration(t.durationMs));
            final int idx = i;
            row.setOnLongClickListener(new View.OnLongClickListener() {
                @Override
                public boolean onLongClick(View v) {
                    showTrackMenu(t);
                    return true;
                }
            });
            row.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    withSvc(new SvcTask() {
                        @Override public void run(PlayerService s) {
                            s.setShuffle(false);
                            s.setQueue(tracks, idx);
                            s.playIndex(idx);
                        }
                    });
                }
            });
            box.addView(row);
            detailTrackRows.add(row);
            detailTrackPaths.add(t.path == null ? "" : t.path);
        }
        refreshDetailTrackRows();
        ScrollView sc = (ScrollView) findViewById(R.id.detailScroll);
        if (sc != null) sc.scrollTo(0, 0);
    }

    /** 当前播放曲目在专辑/艺人曲目列表中的高亮（跟播放状态同步）。 */
    private void refreshDetailTrackRows() {
        if (detailTrackRows.isEmpty()) return;
        String cur = (svc != null && svc.current() != null) ? svc.current().path : "";
        boolean playing = svc != null && svc.isPlaying();
        int accent = getColor(R.color.accent);
        int primary = getColor(R.color.text_primary);
        int tertiary = getColor(R.color.text_tertiary);
        for (int i = 0; i < detailTrackRows.size(); i++) {
            View row = detailTrackRows.get(i);
            boolean active = cur != null && cur.length() > 0 && cur.equals(detailTrackPaths.get(i));
            row.setBackgroundResource(active
                    ? R.drawable.bg_detail_track_playing : R.drawable.bg_detail_track);
            TextView num = (TextView) row.findViewById(R.id.detailIndex);
            num.setText(active ? (playing ? "♫" : "❚❚") : String.format(java.util.Locale.US, "%02d", i + 1));
            num.setTextColor(active ? accent : tertiary);
            ((TextView) row.findViewById(R.id.detailRowTitle)).setTextColor(active ? accent : primary);
        }
    }

    /** Sona 专辑/艺人徽标：无损 / 格式 / 本地曲库。 */
    private void renderDetailBadges(List<Track> tracks) {
        LinearLayout box = (LinearLayout) findViewById(R.id.detailBadges);
        if (box == null || tracks == null) return;
        box.removeAllViews();
        int lossless = 0;
        String fmt = "";
        for (Track t : tracks) {
            if (isLosslessPath(t.path) || isLosslessPath(t.relPath)) lossless++;
            if (fmt.length() == 0) fmt = trackFormat(t);
        }
        if (lossless > 0) addDetailBadge(box, "● LOSSLESS", true);
        if (fmt.length() > 0) addDetailBadge(box, fmt + (lossless > 0 ? "" : " · 本地"), false);
        addDetailBadge(box, tracks.size() + " 首", false);
    }

    private void addDetailBadge(LinearLayout box, String text, boolean accent) {
        float d = getResources().getDisplayMetrics().density;
        TextView v = new TextView(this);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, Math.round(26 * d));
        lp.rightMargin = Math.round(7 * d);
        v.setLayoutParams(lp);
        v.setBackgroundResource(R.drawable.bg_detail_chip);
        v.setGravity(android.view.Gravity.CENTER);
        v.setPadding(Math.round(10 * d), 0, Math.round(10 * d), 0);
        v.setText(text);
        v.setTextSize(9.5f);
        v.setTypeface(null, android.graphics.Typeface.BOLD);
        v.setLetterSpacing(0.08f);
        v.setTextColor(getColor(accent ? R.color.accent : R.color.text_secondary));
        box.addView(v);
    }

    private static boolean isLosslessPath(String p) {
        if (p == null) return false;
        String s = p.toLowerCase(java.util.Locale.US);
        return s.endsWith(".flac") || s.endsWith(".wav") || s.endsWith(".aiff")
                || s.endsWith(".ape") || s.endsWith(".wv") || s.endsWith(".dsf")
                || s.endsWith(".dff");
    }

    private static String trackFormat(Track t) {
        if (t == null) return "";
        String p = (t.relPath != null && t.relPath.length() > 0) ? t.relPath : t.path;
        if (p == null) return "";
        String s = p.toLowerCase(java.util.Locale.US);
        int q = s.indexOf('?');
        if (q >= 0) s = s.substring(0, q);
        int i = s.lastIndexOf('.');
        if (i < 0 || i >= s.length() - 1) return "";
        String e = s.substring(i + 1);
        if (e.length() > 5) return "";
        return e.toUpperCase(java.util.Locale.US);
    }

    /** 详情页 Hero：封面模糊放大 + 倾斜实体封面。 */
    private void loadDetailHero(final Track art, final String key) {
        final CoverView cover = (CoverView) findViewById(R.id.detailCover);
        final CoverView bg = (CoverView) findViewById(R.id.detailHeroBg);
        if (cover == null || bg == null) return;
        cover.setCornerDp(18f);
        cover.setRotation(-3f);
        bg.setCornerDp(0f);
        cover.setBitmap(null);
        bg.setBitmap(null);
        cover.setTag(R.id.cover, null);
        bg.setTag(R.id.cover, null);
        if (art == null || !art.hasCover()) {
            // 没有封面时直接藏掉 Hero 背景，否则 CoverView 会画一个大音符占位
            bg.setVisibility(View.GONE);
            return;
        }
        bg.setVisibility(View.INVISIBLE);
        if (android.os.Build.VERSION.SDK_INT >= 31) {
            bg.setRenderEffect(android.graphics.RenderEffect.createBlurEffect(
                    46f, 46f, android.graphics.Shader.TileMode.CLAMP));
        } else {
            bg.setAlpha(0.55f);
        }
        cover.setTag(R.id.cover, key);
        bg.setTag(R.id.cover, key);
        float d = getResources().getDisplayMetrics().density;
        CoverStore.load(this, art, Math.round(196 * d * 1.3f), new CoverStore.Cb() {
            @Override public void onCover(Bitmap bmp) {
                if (key != null && key.equals(cover.getTag(R.id.cover))) cover.setBitmap(bmp);
            }
        });
        CoverStore.load(this, art, Math.round(320 * d), new CoverStore.Cb() {
            @Override public void onCover(Bitmap bmp) {
                if (key != null && key.equals(bg.getTag(R.id.cover))) {
                    bg.setBitmap(bmp);
                    if (bmp != null) bg.setVisibility(View.VISIBLE);
                }
            }
        });
    }

    /** 详情页 ⋯ 菜单：批量入队。 */
    private void showDetailMore(final List<Track> tracks, final Track art) {
        if (tracks == null || tracks.isEmpty()) return;
        final String[] items = {"下一首播放全部", "全部添加到队列末尾", "随机播放"};
        new android.app.AlertDialog.Builder(this)
                .setItems(items, new android.content.DialogInterface.OnClickListener() {
                    @Override public void onClick(android.content.DialogInterface d, int which) {
                        withSvc(new SvcTask() {
                            @Override public void run(PlayerService s) {
                                if (which == 0) {
                                    for (int i = tracks.size() - 1; i >= 0; i--) s.addNext(tracks.get(i));
                                } else if (which == 1) {
                                    for (Track t : tracks) s.addToQueueEnd(t);
                                } else {
                                    s.setQueueKeepShuffle(tracks, shuffleStart(tracks.size()));
                                    s.playIndex(0);
                                }
                            }
                        });
                        if (which == 0) toast("已设为下一首播放：" + tracks.size() + " 首");
                        else if (which == 1) toast("已添加到队列末尾：" + tracks.size() + " 首");
                        else toast("随机播放");
                    }
                }).show();
    }

    private void hideDetail() {
        detailShowing = false;
        pageDetail.setVisibility(View.GONE);
    }

    // ------------------------------------------------------------ 播放列表
    private void wirePlaylists() {
        plAdapter = new PlaylistAdapter(this);
        plList.setAdapter(plAdapter);
        plList.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            @Override
            public void onItemClick(AdapterView<?> p, View v, int i, long id) {
                openPlaylistDetail(plAdapter.getItem(i));
            }
        });
        plList.setOnItemLongClickListener(new AdapterView.OnItemLongClickListener() {
            @Override
            public boolean onItemLongClick(AdapterView<?> p, View v, int i, long id) {
                showPlaylistMenu(plAdapter.getItem(i));
                return true;
            }
        });
        findViewById(R.id.plNew).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showCreateDialog();
            }
        });
        findViewById(R.id.plBack).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                closePlaylists();
            }
        });
    }

    private void openPlaylists() {
        plOpen = true;
        refreshPlaylists();
        pagePlaylists.setVisibility(View.VISIBLE);
        pagePlaylists.setAlpha(0f);
        pagePlaylists.animate().alpha(1f).setDuration(150).start();
    }

    /** 立刻收起（无动画）。切 Tab 用这个 */
    private void closePlaylistsNow() {
        plOpen = false;
        if (pagePlaylists == null) return;
        pagePlaylists.animate().cancel();
        pagePlaylists.setVisibility(View.GONE);
    }

    private void closePlaylists() {
        if (!plOpen) return;
        plOpen = false;
        final View v = pagePlaylists;
        v.animate().alpha(0f).setDuration(120).withEndAction(new Runnable() {
            @Override
            public void run() {
                if (!plOpen) v.setVisibility(View.GONE);
            }
        }).start();
    }

    private void refreshPlaylists() {
        plAdapter.setLibrary(library);
        plAdapter.setData(playlists.all());
        plAdapter.notifyDataSetChanged();
        plEmpty.setVisibility(playlists.all().isEmpty() ? View.VISIBLE : View.GONE);
        ((TextView) findViewById(R.id.tilePlaylistsCount))
                .setText(playlists.all().size() + " 个");
    }

    /** 新建播放列表的输入框 */
    private void showCreateDialog() {
        final EditText input = new EditText(this);
        input.setHint("播放列表名称");
        input.setSingleLine(true);
        input.setTextColor(getColor(R.color.text_primary));
        input.setHintTextColor(getColor(R.color.text_tertiary));
        int pad = Math.round(20 * getResources().getDisplayMetrics().density);
        input.setPadding(pad, pad / 2, pad, pad / 2);

        new android.app.AlertDialog.Builder(this)
                .setTitle("新建播放列表")
                .setView(input)
                .setPositiveButton("创建", new android.content.DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(android.content.DialogInterface d, int w) {
                        String name = input.getText().toString().trim();
                        if (name.length() == 0) {
                            toast("名字不能为空");
                            return;
                        }
                        if (playlists.findByName(name) != null) {
                            toast("已经有同名的播放列表了");
                            return;
                        }
                        Playlist p = playlists.create(name);
                        repository.savePlaylists();
                        refreshPlaylists();
                        toast("已创建「" + p.name + "」");
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    /** 长按播放列表：重命名 / 删除 / 播放 */
    private void showPlaylistMenu(final Playlist p) {
        final String[] items = {"播放", "添加歌曲", "重命名", "删除"};
        new android.app.AlertDialog.Builder(this)
                .setTitle(p.name)
                .setItems(items, new android.content.DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(android.content.DialogInterface d, int which) {
                        if (which == 0) {
                            playPlaylist(p);
                        } else if (which == 1) {
                            showAddTracks(p);
                        } else if (which == 2) {
                            showRenameDialog(p);
                        } else {
                            showDeleteDialog(p);
                        }
                    }
                })
                .show();
    }

    private void showRenameDialog(final Playlist p) {
        final EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setText(p.name);
        input.setTextColor(getColor(R.color.text_primary));
        int pad = Math.round(20 * getResources().getDisplayMetrics().density);
        input.setPadding(pad, pad / 2, pad, pad / 2);

        new android.app.AlertDialog.Builder(this)
                .setTitle("重命名")
                .setView(input)
                .setPositiveButton("确定", new android.content.DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(android.content.DialogInterface d, int w) {
                        String name = input.getText().toString().trim();
                        if (!playlists.rename(p.id, name)) {
                            toast("名字为空或与现有列表重名");
                            return;
                        }
                        repository.savePlaylists();
                        refreshPlaylists();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void showDeleteDialog(final Playlist p) {
        new android.app.AlertDialog.Builder(this)
                .setTitle("删除播放列表")
                .setMessage("「" + p.name + "」将被删除，里面的歌曲不会从曲库移除。")
                .setPositiveButton("删除", new android.content.DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(android.content.DialogInterface d, int w) {
                        playlists.delete(p.id);
                        repository.savePlaylists();
                        refreshPlaylists();
                        toast("已删除");
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    /** 添加歌曲：多选列表，勾上就加 */
    private void showAddTracks(final Playlist p) {
        if (library.tracks.isEmpty()) {
            toast("曲库还是空的");
            return;
        }
        final List<Track> all = library.tracks;
        // 勾选状态按「库内下标」存，不按可见行 —— 搜索会改变可见行，
        // 状态必须跨筛选保持，否则一搜就全丢。
        final boolean[] checked = new boolean[all.size()];
        for (int i = 0; i < all.size(); i++) {
            checked[i] = p.contains(all.get(i).path);
        }

        // 自定义布局：搜索框 + 列表
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = Math.round(16 * getResources().getDisplayMetrics().density);

        final EditText search = new EditText(this);
        search.setHint("搜索歌名或歌手");
        search.setSingleLine(true);
        search.setTextSize(14f);
        search.setTextColor(getColor(R.color.text_primary));
        search.setHintTextColor(getColor(R.color.text_tertiary));
        box.addView(search, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        final PickTrackAdapter adapter = new PickTrackAdapter(this, checked);
        final ListView list = new ListView(this);
        list.setAdapter(adapter);
        list.setDivider(null);
        list.setDividerHeight(0);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0);
        lp.weight = 1;
        box.addView(list, lp);

        // 初次填充（全部）
        applyPickFilter(adapter, all, "", checked, p);

        search.addTextChangedListener(new android.text.TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s2, int st, int c, int a2) {}

            @Override
            public void onTextChanged(CharSequence s2, int st, int b, int c) {}

            @Override
            public void afterTextChanged(android.text.Editable e2) {
                applyPickFilter(adapter, all, e2.toString(), checked, p);
            }
        });

        android.app.Dialog dlg = new android.app.AlertDialog.Builder(this)
                .setTitle("添加到「" + p.name + "」")
                .setView(box)
                .setPositiveButton("保存", new android.content.DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(android.content.DialogInterface d, int w) {
                        int added = 0, removed = 0;
                        for (int i = 0; i < all.size(); i++) {
                            Track t = all.get(i);
                            boolean has = p.contains(t.path);
                            if (checked[i] && !has) {
                                p.addAll(java.util.Collections.singletonList(t.path));
                                added++;
                            } else if (!checked[i] && has) {
                                p.remove(t.path);
                                removed++;
                            }
                        }
                        repository.savePlaylists();
                        refreshPlaylists();
                        String msg = "";
                        if (added > 0) msg += "加入 " + added + " 首";
                        if (removed > 0) msg += (msg.length() > 0 ? "，" : "")
                                + "移除 " + removed + " 首";
                        toast(msg.length() == 0 ? "没有变化" : msg);
                    }
                })
                .setNegativeButton("取消", null)
                .create();
        dlg.show();

        // 对话框要够高，否则一屏只能看到几首
        if (dlg.getWindow() != null) {
            int h = (int) (getResources().getDisplayMetrics().heightPixels * 0.72f);
            dlg.getWindow().setLayout(
                    (int) (getResources().getDisplayMetrics().widthPixels * 0.92f), h);
        }
        box.setPadding(0, 0, 0, 0);
    }

    /**
     * 按关键词筛选，并保持勾选状态。
     *
     * @param checked 按库内下标存的勾选状态（跨筛选保持）
     */
    private void applyPickFilter(PickTrackAdapter adapter, List<Track> all,
                                 String keyword, boolean[] checked, Playlist p) {
        String k = keyword == null ? "" : keyword.trim().toLowerCase(
                java.util.Locale.getDefault());
        List<Track> shown = new ArrayList<>();
        List<Integer> idx = new ArrayList<>();
        for (int i = 0; i < all.size(); i++) {
            Track t = all.get(i);
            if (k.length() == 0) {
                shown.add(t);
                idx.add(i);
            } else {
                String title = t.displayTitle() == null ? "" : t.displayTitle();
                String artist = t.displayArtist() == null ? "" : t.displayArtist();
                String album = t.displayAlbum() == null ? "" : t.displayAlbum();
                if (title.toLowerCase(java.util.Locale.getDefault()).contains(k)
                        || artist.toLowerCase(java.util.Locale.getDefault()).contains(k)
                        || album.toLowerCase(java.util.Locale.getDefault()).contains(k)) {
                    shown.add(t);
                    idx.add(i);
                }
            }
        }
        adapter.setData(shown, idx);
    }

    private void playPlaylist(Playlist p) {
        if (svc == null) return;
        List<Track> list = p.resolve(library);
        if (list.isEmpty()) {
            toast("这个播放列表里没有可播放的歌曲");
            return;
        }
        svc.setShuffle(false);
        svc.setQueue(list, 0);
        svc.playIndex(0);
        toast("播放「" + p.name + "」共 " + list.size() + " 首");
    }

    /**
     * 播放列表的曲目列表：用 RecyclerView，支持长按拖动重排。
     *
     * 专辑/艺人详情仍然用 fillDetailTracks（手工 LinearLayout），
     * 因为那些顺序是固定的（轨号/标题），重排没有意义。
     */
    private void showPlaylistTrackList(final Playlist p, final List<Track> list,
                                       String backLabel) {
        ((TextView) findViewById(R.id.detailBack)).setText(backLabel);

        LinearLayout old = (LinearLayout) findViewById(R.id.detailTracks);
        old.setVisibility(View.GONE);
        findViewById(R.id.detailScroll).setVisibility(View.VISIBLE);
        detailRv.setVisibility(View.VISIBLE);
        // 在 ScrollView 里，RecyclerView 必须有**具体高度**才能自己滚。
        // 按屏幕算：留出头部（封面+标题+按钮约 620dp）和底部 Tab，
        // 其余给列表；不少于 360dp，保证一屏至少看到 5~6 首。
        int h = getResources().getDisplayMetrics().heightPixels;
        int listH = Math.max((int) (360 * getResources().getDisplayMetrics().density),
                (int) (h * 0.55f));
        ViewGroup.LayoutParams lp = detailRv.getLayoutParams();
        if (lp.height != listH) {
            lp.height = listH;
            detailRv.setLayoutParams(lp);
        }
        detailRv.setLayoutManager(new LinearLayoutManager(this));
        if (detailRvAdapter == null) {
            detailRvAdapter = new TrackRecyclerAdapter(this);
            detailRvAdapter.setOnTrackClick(new TrackRecyclerAdapter.OnTrackClick() {
                @Override
                public void onClick(Track t, int position) {
                    if (svc == null) return;
                    svc.setShuffle(false);
                    svc.setQueue(detailRvAdapter.items(), position);
                    svc.playIndex(position);
                }

                @Override
                public void onLongClick(Track t, int position) {
                    showTrackMenu(t);
                }
            });
        }
        detailRv.setAdapter(detailRvAdapter);
        detailRvAdapter.submit(list);

        // 拖动重排
        ItemTouchHelper helper = new ItemTouchHelper(
                new ItemTouchHelper.SimpleCallback(
                        ItemTouchHelper.UP | ItemTouchHelper.DOWN, 0) {
                    @Override
                    public boolean onMove(RecyclerView rv, RecyclerView.ViewHolder src,
                                          RecyclerView.ViewHolder dst) {
                        int from = src.getBindingAdapterPosition();
                        int to = dst.getBindingAdapterPosition();
                        if (from == RecyclerView.NO_POSITION
                                || to == RecyclerView.NO_POSITION) return false;
                        detailRvAdapter.move(from, to);
                        p.moveItem(from, to);
                        repository.savePlaylists();
                        return true;
                    }

                    @Override
                    public void onSwiped(RecyclerView.ViewHolder vh, int dir) {
                        // 不做滑动删除：拖动排序已经够用，误触代价大
                    }

                    @Override
                    public boolean isLongPressDragEnabled() {
                        return true;
                    }
                });
        helper.attachToRecyclerView(detailRv);
    }

    /** 播放列表详情：复用详情页，曲目列表 + 添加/播放/随机 */
    private void openPlaylistDetail(final Playlist p) {
        currentPlaylist = p;
        detailFromTab = TAB_LIBRARY;
        detailShowing = true;
        pageDetail.setVisibility(View.VISIBLE);

        List<Track> list = p.resolve(library);
        ((TextView) findViewById(R.id.detailTitle)).setText(p.name);
        ((TextView) findViewById(R.id.detailArtist))
                .setText("播放列表 · " + list.size() + " 首");
        int missing = p.missingCount(library);
        String meta = missing > 0
                ? (missing + " 首文件已不存在，已自动跳过") : "长按列表可添加歌曲";
        ((TextView) findViewById(R.id.detailMeta)).setText(meta);

        // 封面取第一首（Hero 模糊背景 + 倾斜封面）
        Track first = list.isEmpty() ? null : list.get(0);
        renderDetailBadges(list);
        loadDetailHero(first, p.name);
        View moreP = findViewById(R.id.detailMore);
        if (moreP != null) {
            moreP.setVisibility(View.VISIBLE);
            moreP.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { showDetailMore(list, first); }
            });
        }

        showPlaylistTrackList(p, list, "‹ 播放列表");
        ((TextView) findViewById(R.id.detailPlayAll)).setText("播放");
        findViewById(R.id.detailPlayAll).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                playPlaylist(currentPlaylist);
            }
        });
        ((TextView) findViewById(R.id.detailShuffle)).setText("添加歌曲");
        findViewById(R.id.detailShuffle).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showAddTracks(currentPlaylist);
            }
        });
    }

    /** 收藏 / 取消收藏当前播放的歌 */
    private void toggleFavoriteOfCurrent() {
        Track t = svc == null ? null : svc.current();
        if (t == null) {
            toast("先播一首歌");
            return;
        }
        boolean nowFav = playlists.toggleFavorite(t.path);
        repository.savePlaylists();
        nowPlaying.setFavorite(nowFav);
        toast(nowFav ? "已加入「我喜欢」" : "已从「我喜欢」移除");
        if (plOpen) refreshPlaylists();
    }

    /** 播放页 ⋯ 菜单 */
    private void showNowPlayingMenu() {
        final Track cur = svc == null ? null : svc.current();
        final String[] items = {"添加到播放列表", "下一首播放", "添加到队列末尾", "播放队列",
                "睡眠定时", "联网查找歌词/封面", "查看这首歌的专辑", "歌词提前 0.2 秒", "歌词延后 0.2 秒"};
        new android.app.AlertDialog.Builder(this)
                .setItems(items, new android.content.DialogInterface.OnClickListener() {
                    @Override public void onClick(android.content.DialogInterface d, int which) {
                        if (which == 0) addToPlaylistDialog(cur);
                        else if (which == 1 && svc != null && cur != null) { svc.addNext(cur); toast("已设为下一首播放"); }
                        else if (which == 2 && svc != null && cur != null) { svc.addToQueueEnd(cur); toast("已添加到队列末尾"); }
                        else if (which == 3) openQueue();
                        else if (which == 4) showSleepTimerDialog();
                        else if (which == 5) fetchOnline(cur);
                        else if (which == 6 && cur != null) { Album a = findAlbumOf(cur); if (a != null) { closeNowPlaying(); openAlbum(a, TAB_ALBUMS); } }
                        else if (which == 7) { if (nowPlaying.adjustLyricsOffset(-200)) toast("歌词已提前 0.2 秒"); else toast("这首歌没有可调整的歌词"); }
                        else if (which == 8) { if (nowPlaying.adjustLyricsOffset(200)) toast("歌词已延后 0.2 秒"); else toast("这首歌没有可调整的歌词"); }
                    }
                }).show();
    }

    private void showSleepTimerDialog() {
        String[] opts = {"关闭定时", "15 分钟后暂停", "30 分钟后暂停", "45 分钟后暂停", "60 分钟后暂停", "播完当前歌曲后暂停"};
        new android.app.AlertDialog.Builder(this).setTitle("睡眠定时").setItems(opts,
                new android.content.DialogInterface.OnClickListener() {
                    @Override public void onClick(android.content.DialogInterface d, int which) {
                        if (which == 0) { cancelSleepTimer(); toast("已关闭睡眠定时"); return; }
                        if (which == 5) { if (svc == null) toast("播放服务还没准备好"); else { svc.setSleepAfterCurrentTrack(); toast("将在当前歌曲结束后暂停"); } return; }
                        int min = which * 15;
                        scheduleSleep(min);
                    }
                }).show();
    }

    private void scheduleSleep(int minutes) {
        if (svc == null) { toast("播放服务还没准备好"); return; }
        svc.setSleepTimer(minutes);
        toast("将在 " + minutes + " 分钟后暂停播放");
    }

    private void cancelSleepTimer() {
        if (svc != null) svc.cancelSleepTimer();
        if (sleepRunnable != null) { sleepHandler.removeCallbacks(sleepRunnable); sleepRunnable = null; }
    }

    /** 单曲长按菜单：列表、搜索结果、详情页共用 */
    private void showTrackMenu(final Track t) {
        final String[] items = {"添加到播放列表", "下一首播放", "添加到队列末尾", "按歌名查找歌手",
                "编辑歌曲信息", "立即播放", "查看这首歌的专辑"};
        new android.app.AlertDialog.Builder(this).setTitle(t.displayTitle())
                .setItems(items, new android.content.DialogInterface.OnClickListener() {
                    @Override public void onClick(android.content.DialogInterface d, int which) {
                        if (which == 0) addToPlaylistDialog(t);
                        else if (which == 1) { if (svc != null) { svc.addNext(t); toast("已设为下一首播放"); } }
                        else if (which == 2) { if (svc != null) { svc.addToQueueEnd(t); toast("已添加到队列末尾"); } }
                        else if (which == 3) lookupArtist(t);
                        else if (which == 4) showEditDialog(t);
                        else if (which == 5) { if (svc != null) { svc.setQueue(java.util.Collections.singletonList(t), 0); svc.playIndex(0); closeNowPlaying(); } }
                        else { Album a = findAlbumOf(t); if (a != null) { hideDetail(); tabBar.setSelectedSilently(TAB_ALBUMS); showTab(TAB_ALBUMS); openAlbum(a, TAB_ALBUMS); } else toast("找不到这首歌的专辑"); }
                    }
                }).show();
    }

    private int countUnknown() {
        int n = 0;
        for (Track t : library.tracks) {
            if (isEmptyOrUnknown(t.artist) || isEmptyOrUnknown(t.album)) n++;
        }
        return n;
    }

    /** 批量补全缺失的艺人/专辑信息 */
    /**
     * 全库批量匹配歌词 / 封面。
     *
     * 和 fixUnknownDialog 的区别：那个只处理"缺艺人/专辑"的歌，
     * 这个处理**所有歌** —— 你一次导入几十首，多数有艺人信息但没歌词没封面，
     * 那才是最常见的需求。
     */
    /** 这首歌缺歌词吗 */
    private boolean lacksLyrics(Track t) {
        // SAF 下 sidecarOf(new File) 恒为 null，必须看扫描时填的 lrcPath
        if (t.lrcPath != null && t.lrcPath.length() > 0) return false;
        return t.path.startsWith("content://")
                || com.minis.music.data.LrcParser.sidecarOf(t.path) == null;
    }

    /** 明细行：歌名 + 缺什么（点一下可以先播放确认） */
    private View detailRow(final Track t, String missing) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        float d = getResources().getDisplayMetrics().density;
        row.setPadding(0, Math.round(6 * d), 0, Math.round(6 * d));

        TextView name = new TextView(this);
        name.setText(t.displayTitle());
        name.setTextSize(13);
        name.setTextColor(getColor(R.color.text_primary));
        name.setSingleLine(true);
        name.setEllipsize(android.text.TextUtils.TruncateAt.END);
        row.addView(name);

        TextView sub = new TextView(this);
        sub.setText(missing + " · " + t.displayArtist());
        sub.setTextSize(11);
        sub.setTextColor(getColor(R.color.text_tertiary));
        sub.setSingleLine(true);
        sub.setEllipsize(android.text.TextUtils.TruncateAt.END);
        row.addView(sub);

        row.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (svc == null) return;
                svc.setShuffle(false);
                svc.setQueue(java.util.Collections.singletonList(t), 0);
                svc.playIndex(0);
                toast("正在播放：" + t.displayTitle());
            }
        });
        return row;
    }

    private void batchMatchAll() {
        final List<Track> all = new ArrayList<>(library.tracks);
        if (all.isEmpty()) {
            toast("曲库还是空的");
            return;
        }
        int noLrc = 0, noCover = 0;
        for (Track t : all) {
            if (lacksLyrics(t)) noLrc++;
            if (!t.hasCover()) noCover++;
        }

        final boolean[] opts = {true, true};   // {补歌词, 补封面}

        // 收集具体是哪几首，用户需要知道"缺歌词 2 首"到底是哪 2 首
        final List<Track> needLrc = new ArrayList<>();
        final List<Track> needCover = new ArrayList<>();
        for (Track t : all) {
            if (lacksLyrics(t)) needLrc.add(t);
            if (!t.hasCover()) needCover.add(t);
        }

        // 用自定义 View 而不是纯 message：TextView 里没法做"点击展开"，
        // 而 141 首全列出来会把对话框撑爆
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        float d = getResources().getDisplayMetrics().density;
        int pad = Math.round(16 * d);
        box.setPadding(pad, Math.round(4 * d), pad, 0);

        TextView summary = new TextView(this);
        summary.setText("共 " + all.size() + " 首：\n"
                + "· 缺歌词 " + noLrc + " 首\n"
                + "· 缺封面 " + noCover + " 首");
        summary.setTextSize(14);
        summary.setTextColor(getColor(R.color.text_primary));
        box.addView(summary);

        // 缺歌词的明细：默认收起，点一下展开
        if (!needLrc.isEmpty()) {
            final LinearLayout lrcList = new LinearLayout(this);
            lrcList.setOrientation(LinearLayout.VERTICAL);
            lrcList.setVisibility(View.GONE);
            for (final Track t : needLrc) {
                lrcList.addView(detailRow(t, "缺歌词"));
            }

            TextView toggle = new TextView(this);
            toggle.setText("▸ 查看缺歌词的 " + needLrc.size() + " 首");
            toggle.setTextSize(13);
            toggle.setTextColor(getColor(R.color.accent));
            toggle.setPadding(0, Math.round(10 * d), 0, Math.round(4 * d));
            toggle.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    boolean show = lrcList.getVisibility() != View.VISIBLE;
                    lrcList.setVisibility(show ? View.VISIBLE : View.GONE);
                    ((TextView) v).setText((show ? "▾ 收起" : "▸ 查看缺歌词的 "
                            + lrcList.getChildCount() + " 首"));
                }
            });
            box.addView(toggle);
            box.addView(lrcList);
        }

        if (!needCover.isEmpty()) {
            final LinearLayout covList = new LinearLayout(this);
            covList.setOrientation(LinearLayout.VERTICAL);
            covList.setVisibility(View.GONE);
            for (final Track t : needCover) {
                covList.addView(detailRow(t, "缺封面"));
            }
            TextView toggle2 = new TextView(this);
            toggle2.setText("▸ 查看缺封面的 " + needCover.size() + " 首");
            toggle2.setTextSize(13);
            toggle2.setTextColor(getColor(R.color.accent));
            toggle2.setPadding(0, Math.round(8 * d), 0, Math.round(4 * d));
            toggle2.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    boolean show = covList.getVisibility() != View.VISIBLE;
                    covList.setVisibility(show ? View.VISIBLE : View.GONE);
                    ((TextView) v).setText((show ? "▾ 收起" : "▸ 查看缺封面的 "
                            + covList.getChildCount() + " 首"));
                }
            });
            box.addView(toggle2);
            box.addView(covList);
        }

        TextView note = new TextView(this);
        note.setText("只处理缺的那几首，已有的会跳过、不联网。\n"
                + "联网只写同名 .lrc / .jpg，不会动音频数据。");
        note.setTextSize(12);
        note.setTextColor(getColor(R.color.text_tertiary));
        note.setPadding(0, Math.round(12 * d), 0, 0);
        note.setLineSpacing(Math.round(2 * d), 1f);
        box.addView(note);

        android.widget.ScrollView sv = new android.widget.ScrollView(this);
        sv.addView(box);

        new android.app.AlertDialog.Builder(this)
                .setTitle("批量匹配歌词 / 封面")
                .setView(sv)
                .setMultiChoiceItems(
                        new String[]{"补歌词（缺的才补）", "补封面（缺的才补）"},
                        opts,
                        new android.content.DialogInterface.OnMultiChoiceClickListener() {
                            @Override
                            public void onClick(android.content.DialogInterface d,
                                                int which, boolean checked) {
                                opts[which] = checked;
                            }
                        })
                .setPositiveButton("开始匹配",
                        new android.content.DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(android.content.DialogInterface d, int w) {
                                if (!opts[0] && !opts[1]) {
                                    toast("至少选一项");
                                    return;
                                }
                                // ★ 只挑真正缺的：之前传的是全部 75 首，
                                //   每首都发一次网络请求 —— 用户看到的"全部扫描"就是这个。
                                List<Track> targets = new ArrayList<>();
                                for (Track t : all) {
                                    boolean need = (opts[0] && lacksLyrics(t))
                                            || (opts[1] && !t.hasCover());
                                    if (need) targets.add(t);
                                }
                                if (targets.isEmpty()) {
                                    toast("没有需要补的歌曲");
                                    return;
                                }
                                batchFix(targets, opts[0], opts[1], true);
                            }
                        })
                .setNegativeButton("取消", null)
                .show();
    }

    /**
     * 缺艺人/专辑的歌曲列表。
     *
     * 说明为什么先列明细再动手：用户看到"有 4 首缺信息"时，
     * 完全不知道是哪 4 首 —— 全库 139 首里翻起来很痛苦，而且
     * 盲目"一键联网补全"可能把这 4 首猜错，反而更难找回来。
     * 先看清是哪几首，再决定是补还是手改。
     */
    private void fixUnknownDialog() {
        final List<Track> targets = new ArrayList<>();
        for (Track t : library.tracks) {
            if (isEmptyOrUnknown(t.artist) || isEmptyOrUnknown(t.album)) targets.add(t);
        }
        if (targets.isEmpty()) {
            toast("没有需要补全的歌曲");
            return;
        }

        // 逐首列出，点任意一首可以直接播（先听听确认是哪首）
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        float d = getResources().getDisplayMetrics().density;
        int pad = Math.round(14 * d);
        box.setPadding(pad, Math.round(6 * d), pad, 0);

        TextView head = new TextView(this);
        head.setText("这 " + targets.size() + " 首歌缺艺人或专辑信息。"
                + "点歌名可以先播放确认是哪一首。");
        head.setTextSize(12);
        head.setTextColor(getColor(R.color.text_secondary));
        head.setPadding(0, 0, 0, Math.round(8 * d));
        box.addView(head);

        for (final Track t : targets) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.VERTICAL);
            row.setPadding(0, Math.round(7 * d), 0, Math.round(7 * d));

            TextView title = new TextView(this);
            title.setText(t.displayTitle());
            title.setTextSize(14);
            title.setTextColor(getColor(R.color.text_primary));
            title.setSingleLine(true);
            title.setEllipsize(android.text.TextUtils.TruncateAt.END);
            row.addView(title);

            // 明确写清缺什么，比笼统的"信息不全"有用
            StringBuilder missing = new StringBuilder();
            if (isEmptyOrUnknown(t.artist)) missing.append("缺艺人");
            if (isEmptyOrUnknown(t.album)) {
                if (missing.length() > 0) missing.append(" · ");
                missing.append("缺专辑");
            }
            TextView sub = new TextView(this);
            sub.setText(missing.toString());
            sub.setTextSize(11);
            sub.setTextColor(getColor(R.color.accent));
            sub.setPadding(0, Math.round(2 * d), 0, 0);
            row.addView(sub);

            row.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (svc == null) return;
                    svc.setShuffle(false);
                    svc.setQueue(java.util.Collections.singletonList(t), 0);
                    svc.playIndex(0);
                    toast("正在播放：" + t.displayTitle());
                }
            });
            row.setOnLongClickListener(new View.OnLongClickListener() {
                @Override
                public boolean onLongClick(View v) {
                    showEditDialog(t);      // 长按直接改，比联网猜准
                    return true;
                }
            });
            box.addView(row);
        }

        TextView tip = new TextView(this);
        tip.setText("长按歌名可以直接手动编辑（最准确）；"
                + "下面的「联网补全」会用 iTunes/LRCLIB 猜，可能猜错。");
        tip.setTextSize(11);
        tip.setTextColor(getColor(R.color.text_tertiary));
        tip.setPadding(0, Math.round(10 * d), 0, 0);
        tip.setLineSpacing(Math.round(2 * d), 1f);
        box.addView(tip);

        android.widget.ScrollView sv = new android.widget.ScrollView(this);
        sv.addView(box);

        new android.app.AlertDialog.Builder(this)
                .setTitle("缺信息的歌曲")
                .setView(sv)
                .setPositiveButton("联网补全 " + targets.size() + " 首",
                        new android.content.DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(android.content.DialogInterface dlg, int w) {
                                batchFix(targets);
                            }
                        })
                .setNegativeButton("关闭", null)
                .show();
    }

    /** 批量联网补全：串行处理，带进度条，可中途取消 */
    private void batchFix(final List<Track> targets) {
        // 兼容旧调用：补全部内容，只补缺的
        batchFix(targets, true, true, true);
    }

    /**
     * @param wantLyrics 是否补歌词
     * @param wantCover  是否补封面
     * @param onlyMissing 只补缺失的（不覆盖已有）
     */
    private void batchFix(final List<Track> targets, final boolean wantLyrics,
                          final boolean wantCover, final boolean onlyMissing) {
        // 改用非模态横幅，不用 ProgressDialog。
        // ProgressDialog 是模态的：点对话框外面它就取消，而原来的循环里
        // `if (!pd.isShowing()) break;` 会直接把任务掐断 ——
        // 用户想一边补全一边干别的，结果一点就停。
        startTaskBanner("正在补全 0 / " + targets.size());

        AppExecutors.execute(new Runnable() {
            @Override
            public void run() {
                int done = 0, fixed = 0, failed = 0, byTitle = 0, writeFailed = 0;
                java.util.Set<String> known = knownArtists();
                for (final Track t : targets) {
                    if (taskCancelled) break;               // 用户点了「取消」
                    try {
                        // 艺人未知时，先按歌名猜一个 —— 否则 fetch() 只能拿歌名搜，
                        // 很容易匹配到翻唱，补出来的信息是错的
                        if (isEmptyOrUnknown(t.artist)) {
                            java.util.List<com.minis.music.net.NetFetch.ArtistCandidate> cs =
                                    com.minis.music.net.NetFetch.findArtistsByTitle(
                                            t.displayTitle(),
                                            isEmptyOrUnknown(t.album) ? "" : t.album,
                                            t.durationMs, known);
                            if (!cs.isEmpty() && cs.get(0).score >= AUTO_APPLY_SCORE) {
                                // 分数够高才敢自动填。
                                // 2.5 这个门槛的含义：必须「时长精确对上 + 曲库已有该艺人」
                                // 或类似量级的证据才自动写。全球发行的翻唱能到 2.1，
                                // 2.0 的门槛会把它放进来 —— 填错比不填更糟。
                                t.artist = cs.get(0).artist;
                                t.albumArtist = cs.get(0).artist;
                                if (isEmptyOrUnknown(t.album)
                                        && cs.get(0).album != null
                                        && cs.get(0).album.length() > 0) {
                                    t.album = cs.get(0).album;
                                }
                                if (t.trackNo == 0 && cs.get(0).trackNo > 0) {
                                    t.trackNo = cs.get(0).trackNo;
                                }
                                if (t.year == 0 && cs.get(0).year > 0) {
                                    t.year = cs.get(0).year;
                                }
                                known.add(cs.get(0).artist);
                                byTitle++;
                            }
                        }

                        com.minis.music.net.NetFetch.Result r =
                                com.minis.music.net.NetFetch.fetch(t);
                        boolean changed = false;

                        if (wantLyrics && r.lyrics != null) {
                            // SAF 下 sidecarOf(new File) 恒为 null，会误判成"没歌词"
                            // 而反复重下载。改用扫描时填好的 lrcPath。
                            boolean hasLrc = (t.lrcPath != null && t.lrcPath.length() > 0)
                                    || (!t.path.startsWith("content://")
                                        && com.minis.music.data.LrcParser
                                            .sidecarOf(t.path) != null);
                            if (!onlyMissing || !hasLrc) {
                                com.minis.music.data.SafWriter.Result lw =
                                        writeLyricsOf(t, r.lyrics);
                                if (lw.ok && lw.uri.length() > 0) {
                                    // 回填 lrcPath，否则下次仍然认为"没歌词"
                                    t.lrcPath = lw.uri;
                                    changed = true;
                                } else {
                                    // ★ 绝不能无条件 changed=true ——
                                    //   那样写入失败也会被算成"成功补全"，
                                    //   用户看到"找到并补全 N 首"但实际什么都没发生。
                                    writeFailed++;
                                    com.minis.music.util.CrashLog.log("Batch",
                                            "歌词写入失败 " + t.displayTitle()
                                                    + " : " + lw.message);
                                }
                            }
                        }
                        if (wantCover && r.cover != null) {
                            boolean hasCover = t.hasCover();
                            if (!onlyMissing || !hasCover) {
                                com.minis.music.data.SafWriter.Result cw =
                                        writeCoverOf(t, r.cover);
                                if (cw.ok && cw.uri.length() > 0) {
                                    t.artPath = cw.uri;
                                    changed = true;
                                } else {
                                    writeFailed++;
                                    com.minis.music.util.CrashLog.log("Batch",
                                            "封面写入失败 " + t.displayTitle()
                                                    + " : " + cw.message);
                                }
                            }
                        }
                        if (r.artist != null && r.artist.length() > 0) {
                            if (isEmptyOrUnknown(t.artist)) {
                                t.artist = r.artist;
                                changed = true;
                            }
                            if (isEmptyOrUnknown(t.album) && r.album != null
                                    && r.album.length() > 0) {
                                t.album = r.album;
                                changed = true;
                            }
                            if (t.albumArtist == null || t.albumArtist.length() == 0) {
                                t.albumArtist = t.artist;
                            }
                            if (t.trackNo == 0 && r.trackNo > 0) t.trackNo = r.trackNo;
                            if (t.year == 0 && r.year > 0) t.year = r.year;
                        }
                        if (changed) {
                            writeTagsOf(t);
                            com.minis.music.util.CoverStore.invalidate(MainActivity.this, t);
                            fixed++;
                        } else {
                            failed++;
                        }
                    } catch (Throwable e) {
                        failed++;
                    }
                    done++;
                    final int d0 = done, f0 = fixed, x0 = failed;
                    uiIfAlive(new Runnable() {
                        @Override
                        public void run() {
                            updateTaskBanner("已完成 " + d0 + " / " + targets.size()
                                    + "（成功 " + f0 + "，未找到 " + x0 + "）",
                                    targets.size() == 0 ? 0 : d0 * 100 / targets.size());
                        }
                    });
                }
                final int f1 = fixed, x1 = failed, t1 = byTitle, w1 = writeFailed;
                uiIfAlive(new Runnable() {
                    @Override
                    public void run() {
                        stopTaskBanner();
                        refreshAfterMetadataChange(null);
                        new android.app.AlertDialog.Builder(MainActivity.this)
                                .setTitle("补全完成")
                                .setMessage("成功补全 " + f1 + " 首"
                                        + (t1 > 0 ? "（其中 " + t1 + " 首是按歌名推断的艺人）" : "")
                                        + "\n没找到匹配 " + x1 + " 首"
                                        + (w1 > 0 ? "\n**写入失败 " + w1 + " 首**"
                                            + "（找到了歌词但存不进文件，详见日志）" : "")
                                        + "\n\n"
                                        + "按歌名推断的可能有误，建议抽查几首；\n"
                                        + "不准的话在歌曲列表长按 → 按歌名查找歌手 / 编辑歌曲信息。")
                                .setPositiveButton("知道了", null)
                                .show();
                    }
                });
            }
        });
    }

    /**
     * 按歌名查找歌手。
     *
     * 场景：文件名/标签里只有歌名，不知道是谁唱的（资料库里显示"未知艺人"）。
     * 做法：拿歌名去 iTunes 搜，返回多个候选（同一艺人多次命中会加权），
     * 用户从列表里挑一个 —— 不自动选，因为这本质上是猜。
     */
    private void lookupArtist(final Track t) {
        if (t == null) return;
        final String title = t.displayTitle();
        if (title == null || title.trim().length() == 0) {
            toast("这首歌没有歌名，没法查");
            return;
        }

        final android.app.ProgressDialog pd = new android.app.ProgressDialog(this);
        pd.setMessage("正在按歌名「" + title + "」查找歌手…");
        pd.setCancelable(true);
        pd.show();

        AppExecutors.execute(new Runnable() {
            @Override
            public void run() {
                final java.util.List<com.minis.music.net.NetFetch.ArtistCandidate> list =
                        com.minis.music.net.NetFetch.findArtistsByTitle(
                                title,
                                isEmptyOrUnknown(t.album) ? "" : t.album,
                                t.durationMs,
                                knownArtists());
                uiIfAlive(new Runnable() {
                    @Override
                    public void run() {
                        try {
                            pd.dismiss();
                        } catch (Exception ignored) {}
                        showArtistCandidates(t, title, list);
                    }
                });
            }
        });
    }

    /** 曲库里已经出现过的艺人名（人工确认过的那种，可以用来交叉验证） */
    private java.util.Set<String> knownArtists() {
        java.util.Set<String> set = new java.util.HashSet<>();
        for (Track x : library.tracks) {
            if (x.artist != null && x.artist.trim().length() > 0
                    && !"未知艺人".equals(x.artist.trim())) {
                set.add(x.artist.trim());
            }
        }
        return set;
    }

    private void showArtistCandidates(final Track t, String title,
                                      final java.util.List<com.minis.music.net.NetFetch.ArtistCandidate> list) {
        if (list == null || list.isEmpty()) {
            new android.app.AlertDialog.Builder(this)
                    .setTitle("没找到")
                    .setMessage("按歌名「" + title + "」没找到可靠的歌手信息。\n\n"
                            + "可能原因：\n"
                            + "· 歌名和正式发行版不一致（比如多打了空格、改了标点）\n"
                            + "· 这首歌没有在 iTunes 上架\n"
                            + "· 是翻唱或自制作品\n\n"
                            + "可以试试用「编辑歌曲信息」手动填。")
                    .setPositiveButton("知道了", null)
                    .show();
            return;
        }

        final String[] labels = new String[list.size() + 1];
        for (int i = 0; i < list.size(); i++) {
            labels[i] = list.get(i).describe();
        }
        labels[list.size()] = "都不对，手动编辑…";

        new android.app.AlertDialog.Builder(this)
                .setTitle("「" + title + "」可能的歌手")
                .setItems(labels, new android.content.DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(android.content.DialogInterface d, int which) {
                        if (which == list.size()) {
                            showEditDialog(t);
                            return;
                        }
                        com.minis.music.net.NetFetch.ArtistCandidate c = list.get(which);
                        applyArtist(t, c);
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    /** 把选中的候选写进文件 */
    private void applyArtist(final Track t,
                             com.minis.music.net.NetFetch.ArtistCandidate c) {
        StringBuilder what = new StringBuilder();
        boolean changed = false;

        if (!c.artist.equals(t.artist)) {
            what.append("艺人「").append(c.artist).append("」 ");
            t.artist = c.artist;
            t.albumArtist = c.artist;
            changed = true;
        }
        // 顺手补专辑（如果本地没有）
        if (isEmptyOrUnknown(t.album) && c.album != null && c.album.length() > 0) {
            what.append("专辑「").append(c.album).append("」 ");
            t.album = c.album;
            changed = true;
        }
        // 轨号也可以补
        if (t.trackNo == 0 && c.trackNo > 0) {
            t.trackNo = c.trackNo;
            changed = true;
        }

        if (!changed) {
            toast("信息已经是这个了，没有变化");
            return;
        }

        com.minis.music.data.SafWriter.Result r = writeTagsOf(t);
        refreshAfterMetadataChange(t);

        toast(r.ok
                ? "已更新 " + what.toString().trim()
                : "已更新（写文件失败：" + r.message + "，仅本次生效）");
    }

    /**
     * 没有「所有文件访问权限」时的兜底：把整个文件复制出来改标签再写回。
     *
     * 必须事先说明代价：一首 92MB 的无损歌要 5~15 秒，而且写回途中
     * 如果 App 被系统杀掉，原文件可能损坏。用户同意了才做。
     */
    private void askSafFallback(final Track t, String why) {
        new android.app.AlertDialog.Builder(this)
                .setTitle("改动只存在应用内")
                .setMessage("原因：" + why + "\n\n"
                        + "要真正写进音频文件，需要把整个文件读写一遍。\n\n"
                        + "· 耗时：这首歌约 " + (fileSizeMb(t) / 12 + 2) + " 秒\n"
                        + "· 风险：写入途中关闭 App 或没电，文件可能损坏\n"
                        + "· 建议：确认这首歌有备份再继续\n\n"
                        + "也可以先到「设置 → 直接写入音频文件」开启权限，那样是原地修改，瞬间完成。")
                .setPositiveButton("仍然写入文件", new android.content.DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(android.content.DialogInterface d, int w) {
                        doSafFallback(t);
                    }
                })
                .setNegativeButton("只保留在应用内", null)
                .show();
    }

    private long fileSizeMb(Track t) {
        try {
            android.content.res.AssetFileDescriptor afd =
                    getContentResolver().openAssetFileDescriptor(
                            android.net.Uri.parse(t.path), "r");
            if (afd != null) {
                long len = afd.getLength();
                afd.close();
                if (len > 0) return len / 1048576L;
            }
        } catch (Throwable ignored) {}
        return t.size / 1048576L;
    }

    /** 带进度条的整文件重写 */
    private void doSafFallback(final Track t) {
        final android.app.ProgressDialog pd = new android.app.ProgressDialog(this);
        pd.setTitle("正在写入文件");
        pd.setMessage("请勿关闭 App");
        pd.setProgressStyle(android.app.ProgressDialog.STYLE_HORIZONTAL);
        pd.setMax(100);
        pd.setCancelable(false);
        pd.show();

        AppExecutors.execute(new Runnable() {
            @Override
            public void run() {
                final com.minis.music.data.TagWriter.Result r =
                        com.minis.music.data.SafWriter.writeTagsToUri(
                                MainActivity.this, t.path, t,
                                new com.minis.music.data.SafWriter.Progress() {
                                    @Override
                                    public void onProgress(final int percent) {
                                        uiIfAlive(new Runnable() {
                                            @Override
                                            public void run() {
                                                try { pd.setProgress(percent); } catch (Throwable ignored) {}
                                            }
                                        });
                                    }
                                });
                uiIfAlive(new Runnable() {
                    @Override
                    public void run() {
                        try { pd.dismiss(); } catch (Throwable ignored) {}
                        toast(r.ok ? ("已写入文件：" + r.message)
                                : ("写入失败：" + r.message));
                    }
                });
            }
        });
    }

    /**
     * 手动编辑歌曲信息。这是解决「未知歌手」最可靠的办法 ——
     * 联网匹配不一定准，但你自己知道这首歌是谁唱的。
     */
    private void showEditDialog(final Track t) {
        if (t == null) {
            toast("先选一首歌");
            return;
        }
        float d = getResources().getDisplayMetrics().density;
        int pad = Math.round(16 * d);

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(pad, pad / 2, pad, 0);

        final EditText etTitle = addField(box, "歌名", t.displayTitle());
        final EditText etArtist = addField(box, "艺人",
                isEmptyOrUnknown(t.artist) ? "" : t.artist);
        final EditText etAlbum = addField(box, "专辑",
                isEmptyOrUnknown(t.album) ? "" : t.album);
        final EditText etTrack = addField(box, "轨号",
                t.trackNo > 0 ? String.valueOf(t.trackNo) : "");
        etTrack.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        final EditText etYear = addField(box, "年份",
                t.year > 0 ? String.valueOf(t.year) : "");
        etYear.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);

        android.widget.ScrollView sv = new android.widget.ScrollView(this);
        sv.addView(box);

        new android.app.AlertDialog.Builder(this)
                .setTitle("编辑歌曲信息")
                .setView(sv)
                .setPositiveButton("保存", new android.content.DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(android.content.DialogInterface dlg, int w) {
                        saveEdited(t, etTitle, etArtist, etAlbum, etTrack, etYear);
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private EditText addField(LinearLayout parent, String label, String value) {
        float d = getResources().getDisplayMetrics().density;
        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setTextSize(12f);
        tv.setTextColor(getColor(R.color.text_secondary));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = Math.round(10 * d);
        tv.setLayoutParams(lp);
        parent.addView(tv);

        EditText et = new EditText(this);
        et.setText(value);
        et.setSingleLine(true);
        et.setTextSize(15f);
        et.setTextColor(getColor(R.color.text_primary));
        et.setHintTextColor(getColor(R.color.text_tertiary));
        et.setBackgroundColor(getColor(R.color.bg_elev));
        et.setPadding(Math.round(10 * d), Math.round(8 * d),
                Math.round(10 * d), Math.round(8 * d));
        LinearLayout.LayoutParams elp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        elp.topMargin = Math.round(3 * d);
        et.setLayoutParams(elp);
        parent.addView(et);
        return et;
    }

    private void saveEdited(final Track t, EditText etTitle, EditText etArtist,
                            EditText etAlbum, EditText etTrack, EditText etYear) {
        String title = etTitle.getText().toString().trim();
        String artist = etArtist.getText().toString().trim();
        String album = etAlbum.getText().toString().trim();

        t.title = title;
        t.artist = artist;
        t.album = album;
        t.albumArtist = artist;
        t.trackNo = parseIntSafe(etTrack.getText().toString());
        t.year = parseIntSafe(etYear.getText().toString());

        com.minis.music.data.SafWriter.Result r = writeTagsOf(t);

        refreshAfterMetadataChange(t);

        if (r.ok) {
            toast("已保存到文件");
            return;
        }

        // 拿不到真实路径：问一下是否用「整文件重写」兜底。
        // 这种做法慢（一首 92MB 的歌 5~15 秒）且中断有风险，必须让用户知情。
        if (r.needSafFallback && t.path.startsWith("content://")) {
            askSafFallback(t, r.message);
            return;
        }
        toast("已更新（" + r.message + "，仅应用内生效）");
    }

    private static int parseIntSafe(String s) {
        try {
            return Integer.parseInt(s.trim());
        } catch (Exception e) {
            return 0;
        }
    }

    /**
     * 把当前歌曲加进某个播放列表。
     * 列表为空时直接引导新建，不弹一个空对话框让人干瞪眼。
     */
    private void addToPlaylistDialog(final Track t) {
        if (t == null) {
            toast("先播一首歌");
            return;
        }
        if (playlists.all().isEmpty()) {
            new android.app.AlertDialog.Builder(this)
                    .setTitle("还没有播放列表")
                    .setMessage("先建一个，再把「" + t.displayTitle() + "」放进去？")
                    .setPositiveButton("新建", new android.content.DialogInterface.OnClickListener() {
                        @Override
                        public void onClick(android.content.DialogInterface d, int w) {
                            createPlaylistThenAdd(t);
                        }
                    })
                    .setNegativeButton("取消", null)
                    .show();
            return;
        }

        final java.util.List<Playlist> all = playlists.all();
        String[] labels = new String[all.size()];
        for (int i = 0; i < all.size(); i++) {
            Playlist p = all.get(i);
            boolean already = p.contains(t.path);
            labels[i] = p.name + "（" + p.size() + " 首）" + (already ? "  ✓ 已在" : "");
        }

        new android.app.AlertDialog.Builder(this)
                .setTitle("添加到播放列表")
                .setItems(labels, new android.content.DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(android.content.DialogInterface d, int which) {
                        Playlist p = all.get(which);
                        int added = p.addAll(java.util.Collections.singletonList(t.path));
                        if (added == 0) {
                            toast("「" + t.displayTitle() + "」已经在「" + p.name + "」里了");
                        } else {
                            repository.savePlaylists();
                            playlists.bump(p.id);
                            refreshPlaylists();
                            toast("已加入「" + p.name + "」");
                        }
                    }
                })
                .setNeutralButton("新建列表", new android.content.DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(android.content.DialogInterface d, int w) {
                        createPlaylistThenAdd(t);
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    /** 新建一个播放列表并把这首歌加进去 */
    private void createPlaylistThenAdd(final Track t) {
        final EditText input = new EditText(this);
        input.setHint("播放列表名称");
        input.setSingleLine(true);
        // 用歌名当默认名，省一次输入
        input.setText(t.displayArtist().equals("未知艺人") ? "我的歌单" : "我的歌单");
        input.setSelectAllOnFocus(true);
        input.setTextColor(getColor(R.color.text_primary));
        input.setHintTextColor(getColor(R.color.text_tertiary));
        int pad = Math.round(20 * getResources().getDisplayMetrics().density);
        input.setPadding(pad, pad / 2, pad, pad / 2);

        new android.app.AlertDialog.Builder(this)
                .setTitle("新建播放列表")
                .setView(input)
                .setPositiveButton("创建并加入", new android.content.DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(android.content.DialogInterface d, int w) {
                        String name = input.getText().toString().trim();
                        if (name.length() == 0) {
                            toast("名字不能为空");
                            return;
                        }
                        if (playlists.findByName(name) != null) {
                            toast("已经有同名的了，换个名字");
                            return;
                        }
                        Playlist p = playlists.create(name);
                        p.addAll(java.util.Collections.singletonList(t.path));
                        repository.savePlaylists();
                        refreshPlaylists();
                        toast("已创建「" + p.name + "」并加入 1 首");
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private Album findAlbumOf(Track t) {
        if (t == null) return null;
        String key = t.albumKey();
        for (Album a : library.albums) {
            if (a.key.equals(key)) return a;
        }
        return null;
    }

    /**
     * 联网补全：只在用户点了这一下才发请求。
     * 抓到的东西写到应用缓存，不改音频文件；找到歌词会顺手保存成同名 .lrc 方便查看。
     */
    private void fetchOnline(final Track t) {
        if (t == null) {
            toast("先播一首歌");
            return;
        }
        final android.app.ProgressDialog pd = new android.app.ProgressDialog(this);
        pd.setMessage("正在查找「" + t.displayTitle() + "」…");
        pd.setCancelable(false);
        pd.show();

        AppExecutors.execute(new Runnable() {
            @Override
            public void run() {
                final com.minis.music.net.NetFetch.Result r =
                        com.minis.music.net.NetFetch.fetch(t);
                uiIfAlive(new Runnable() {
                    @Override
                    public void run() {
                        try {
                            pd.dismiss();
                        } catch (Exception ignored) {}
                        applyOnlineResult(t, r);
                    }
                });
            }
        });
    }

    /**
     * 联网结果落地：**真正写回文件**，不再只丢进缓存。
     *
     * 写什么：
     *   歌词 → 同名 .lrc（UTF-8）
     *   封面 → 同名 .jpg
     *   歌名/艺人/专辑/轨号/年份 → 音频标签（FLAC Vorbis comment / MP3 ID3v2.3）
     *
     * 安全边界：只写标签和旁挂文件，不动音频数据流；封面不进标签（旁挂更安全）。
     */
    private void applyOnlineResult(final Track t, final com.minis.music.net.NetFetch.Result r) {
        final StringBuilder sb = new StringBuilder();
        if (r.matched.length() > 0) sb.append("匹配到：").append(r.matched).append("\n\n");

        final boolean[] wroteTag = {false};
        final boolean[] wroteCover = {false};
        final boolean[] wroteLrc = {false};

        // ---- 1) 歌词 ----
        if (r.lyrics != null) {
            com.minis.music.data.LrcParser.Lrc lrc =
                    com.minis.music.data.LrcParser.parse(r.lyrics);
            sb.append("歌词：").append(r.lyricSource).append("，")
                    .append(lrc.isEmpty() ? "纯文本" : lrc.lines.size() + " 行").append("\n");
            com.minis.music.data.SafWriter.Result wr =
                    writeLyricsOf(t, r.lyrics);
            wroteLrc[0] = wr.ok;
            if (wr.ok && wr.uri.length() > 0) {
                // ★ 必须回填 lrcPath，否则"写入成功但歌词不显示" ——
                //   播放页读的是 t.lrcPath，不回填它就还是空值，
                //   界面上当然什么都看不到。
                t.lrcPath = wr.uri;
            }
            sb.append(wr.ok ? "  → 已保存 " + wr.message + "\n"
                    : "  → " + wr.message + "\n");
        } else {
            sb.append("歌词：没找到\n");
        }

        // ---- 2) 封面 ----
        if (r.cover != null) {
            sb.append(r.coverIsArtistPhoto ? "封面：没找到专辑图，" : "封面：")
                    .append(r.coverSource).append("，")
                    .append(r.cover.getWidth()).append("×").append(r.cover.getHeight())
                    .append("\n");
            com.minis.music.data.SafWriter.Result wr =
                    writeCoverOf(t, r.cover);
            wroteCover[0] = wr.ok;
            if (wr.ok && wr.uri.length() > 0) {
                t.artPath = wr.uri;            // ← 关键：不然 hasCover() 一直是 false
            }
            sb.append(wr.ok ? "  → 已保存 " + wr.message + "\n"
                    : "  → " + wr.message + "\n");
        } else {
            sb.append("封面：没找到\n");
        }

        // ---- 3) 元信息回填（解决"未知歌手"） ----
        boolean metaFilled = false;
        if (r.artist != null && r.artist.length() > 0) {
            StringBuilder changed = new StringBuilder();
            if (isEmptyOrUnknown(t.artist) && !isEmptyOrUnknown(r.artist)) {
                changed.append("艺人「").append(r.artist).append("」 ");
                t.artist = r.artist;
                metaFilled = true;
            }
            if (t.albumArtist == null || t.albumArtist.length() == 0) {
                t.albumArtist = t.artist;
            }
            if (isEmptyOrUnknown(t.album) && r.album != null && r.album.length() > 0) {
                changed.append("专辑「").append(r.album).append("」 ");
                t.album = r.album;
                metaFilled = true;
            }
            if (r.title != null && r.title.length() > 0 && t.title.length() == 0) {
                changed.append("歌名「").append(r.title).append("」 ");
                t.title = r.title;
                metaFilled = true;
            }
            if (t.trackNo == 0 && r.trackNo > 0) {
                t.trackNo = r.trackNo;
                metaFilled = true;
            }
            if (t.year == 0 && r.year > 0) {
                t.year = r.year;
                metaFilled = true;
            }

            if (metaFilled) {
                sb.append("\n元信息补全：").append(changed.toString().trim()).append("\n");
                com.minis.music.data.SafWriter.Result wr = writeTagsOf(t);
                wroteTag[0] = wr.ok;
                sb.append(wr.ok ? "  → " + wr.message + "\n"
                        : "  → " + wr.message + "（只在本次会话生效）\n");
            } else {
                sb.append("\n元信息：已完整，无需补全\n");
            }
        }

        if (r.error != null) sb.append("\n").append(r.error);

        boolean any = wroteLrc[0] || wroteCover[0] || wroteTag[0];
        if (any) {
            sb.append("\n已写入文件。曲库统计已更新。");
        } else {
            sb.append("\n没有写入任何文件。");
        }

        final boolean changed = metaFilled || wroteCover[0] || wroteLrc[0];
        new android.app.AlertDialog.Builder(this)
                .setTitle("联网查找结果")
                .setMessage(sb.toString())
                .setPositiveButton("知道了", new android.content.DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(android.content.DialogInterface d, int w) {
                        if (changed) refreshAfterMetadataChange(t);
                    }
                })
                .show();
    }

    private static boolean isEmptyOrUnknown(String s) {
        return s == null || s.trim().length() == 0 || "未知艺人".equals(s.trim());
    }

    /** 元信息或封面变了之后，把索引与界面刷一遍（不用整库重扫） */
    private void refreshAfterMetadataChange(Track t) {
        // 必须在主线程调用（本方法内部直接操作 View）
        if (android.os.Looper.myLooper() != android.os.Looper.getMainLooper()) {
            final Track ft = t;
            uiIfAlive(new Runnable() {
                @Override
                public void run() {
                    refreshAfterMetadataChange(ft);
                }
            });
            return;
        }
        // t 可以是 null：批量补全时传 null 表示"整体刷新"
        try {
            // 统一由仓库落盘并重建专辑/艺人聚合；监听器会刷新 UI。
            repository.refreshDerived();
            // 封面缓存失效：内存缓存和磁盘缓存都要清，
            // 否则新写入的 jpg 会被旧的缩略图顶掉
            com.minis.music.util.CoverStore.invalidate(this, t);
            if (npOpen) {
                if (t != null) {
                    nowPlaying.setTrack(t);
                } else {
                    // 批量补全传 null：正在播的那首 lrcPath 可能刚被填上，
                    // 必须强制重载，否则播放页仍显示"暂无歌词"
                    nowPlaying.reloadLyricsNow();
                }
            }
            toast("已更新曲库信息");
        } catch (Throwable e) {
            toast("刷新失败：" + e.getMessage());
        }
    }

    private void saveLrcToCache(Track t, String lrc) {
        try {
            java.io.File dir = new java.io.File(getCacheDir(), "lrc");
            if (!dir.exists()) dir.mkdirs();
            java.io.File f = new java.io.File(dir, t.displayTitle() + ".lrc");
            java.io.FileOutputStream out = new java.io.FileOutputStream(f);
            try {
                out.write(lrc.getBytes("UTF-8"));
            } finally {
                out.close();
            }
        } catch (Exception ignored) {}
    }

    private void saveCoverToCache(Track t, Bitmap bmp) {
        try {
            java.io.File dir = new java.io.File(getCacheDir(), "covers");
            if (!dir.exists()) dir.mkdirs();
            java.io.File f = new java.io.File(dir, "net_" + Math.abs(t.path.hashCode()) + ".jpg");
            java.io.FileOutputStream out = new java.io.FileOutputStream(f);
            try {
                bmp.compress(Bitmap.CompressFormat.JPEG, 90, out);
            } finally {
                out.close();
            }
        } catch (Exception ignored) {}
    }

    // ------------------------------------------------------------ 播放队列
    private void wireQueuePage() {
        queueRvAdapter = new TrackRecyclerAdapter(this);
        queueList.setLayoutManager(new LinearLayoutManager(this));
        queueList.setAdapter(queueRvAdapter);
        queueList.setHasFixedSize(true);
        queueRvAdapter.setOnTrackClick(new TrackRecyclerAdapter.OnTrackClick() {
            @Override
            public void onClick(Track t, int position) {
                if (svc == null) return;
                svc.playIndex(position);
                refreshQueue();
            }

            @Override
            public void onLongClick(Track t, int position) {
                // 长按队列项拖动重排（下面的 ItemTouchHelper 负责真正的拖动）
            }
        });

        // 拖动重排：长按后上下拖
        ItemTouchHelper helper = new ItemTouchHelper(
                new ItemTouchHelper.SimpleCallback(ItemTouchHelper.UP | ItemTouchHelper.DOWN, ItemTouchHelper.LEFT | ItemTouchHelper.RIGHT) {
                    @Override
                    public boolean onMove(RecyclerView rv, RecyclerView.ViewHolder src,
                                          RecyclerView.ViewHolder dst) {
                        int from = src.getBindingAdapterPosition();
                        int to = dst.getBindingAdapterPosition();
                        if (from == RecyclerView.NO_POSITION || to == RecyclerView.NO_POSITION) {
                            return false;
                        }
                        queueRvAdapter.move(from, to);
                        if (svc != null) svc.moveQueueItem(from, to);
                        return true;
                    }

                    @Override
                    public void onSwiped(RecyclerView.ViewHolder vh, int direction) {
                        int p = vh.getBindingAdapterPosition();
                        if (svc == null || p == RecyclerView.NO_POSITION) return;
                        if (p == svc.queue().index()) {
                            toast("当前播放歌曲不能移除");
                            queueRvAdapter.notifyItemChanged(p);
                            return;
                        }
                        svc.removeQueueItem(p);
                        refreshQueue();
                        toast("已从播放队列移除");
                    }

                    @Override
                    public boolean isLongPressDragEnabled() {
                        return true;
                    }
                });
        helper.attachToRecyclerView(queueList);

        findViewById(R.id.queueTitle).setOnLongClickListener(new View.OnLongClickListener() {
            @Override public boolean onLongClick(View v) {
                if (svc == null) return true;
                new android.app.AlertDialog.Builder(MainActivity.this).setTitle("队列操作")
                        .setItems(new String[]{"清空接下来要播的歌曲"}, new android.content.DialogInterface.OnClickListener() {
                            @Override public void onClick(android.content.DialogInterface d, int which) {
                                svc.clearUpcoming(); refreshQueue(); toast("已清空接下来的歌曲");
                            }
                        }).show();
                return true;
            }
        });
        View qClear = findViewById(R.id.queueClear);
        if (qClear != null) qClear.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (svc != null) { svc.clearUpcoming(); refreshQueue(); toast("已清空接下来的歌曲"); }
            }
        });
        View qRemoveNext = findViewById(R.id.queueRemoveNext);
        if (qRemoveNext != null) qRemoveNext.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { if (svc != null) { svc.removeNextInQueue(); refreshQueue(); toast("已移除下一首"); } }
        });
        View qSave = findViewById(R.id.queueSave);
        if (qSave != null) qSave.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { saveQueueAsPlaylist(); }
        });
        findViewById(R.id.queueClose).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                closeQueue();
            }
        });
        findViewById(R.id.queueShuffle).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (svc == null) return;
                svc.setShuffle(!svc.queue().isShuffle());
                refreshQueue();
            }
        });
    }

    private void openQueue() {
        if (svc == null) {
            toast("播放服务还没准备好");
            return;
        }
        // ★ 队列页在 contentHost 里，而播放页是根布局上层的全屏覆盖层 ——
        // 不先收起播放页，队列页就会被盖住，看起来"点了没反应"。
        queueOpen = true;
        refreshQueue();
        // 队列页现在位于播放页之上（布局里挪出来了），
        // 所以不需要先收起播放页 —— 直接盖上去即可。
        pageQueue.setVisibility(View.VISIBLE);
        pageQueue.setAlpha(0f);
        pageQueue.animate().alpha(1f).setDuration(160).start();
    }

    private void closeQueue() {
        if (!queueOpen) return;
        queueOpen = false;
        final View q = pageQueue;
        q.animate().alpha(0f).setDuration(140).withEndAction(new Runnable() {
            @Override
            public void run() {
                if (!queueOpen) q.setVisibility(View.GONE);
            }
        }).start();
    }

    private void saveQueueAsPlaylist() {
        if (svc == null) return;
        List<Track> list = svc.queue().list();
        if (list.isEmpty()) { toast("当前队列是空的"); return; }
        String name = "播放队列 " + new java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.CHINA).format(new java.util.Date());
        com.minis.music.data.Playlist pl = playlists.create(name);
        List<String> paths = new ArrayList<String>();
        for (Track t : list) paths.add(t.path);
        pl.addAll(paths);
        playlists.save(this);
        refreshPlaylists();
        toast("已保存为播放列表：" + pl.name);
    }

    private void refreshQueue() {
        if (svc == null) return;
        List<Track> list = svc.queue().list();
        queueRvAdapter.submit(list);
        Track cur = svc.current();
        queueRvAdapter.setPlaying(cur == null ? "" : cur.path);
        queueEmpty.setVisibility(list.isEmpty() ? View.VISIBLE : View.GONE);
        TextView t = (TextView) findViewById(R.id.queueTitle);
        boolean sh = svc.queue().isShuffle();
        TextView shBtn = (TextView) findViewById(R.id.queueShuffle);
        shBtn.setTextColor(getColor(sh ? R.color.accent : R.color.text_secondary));
        t.setText("播放队列 · " + list.size() + " 首");
    }

    // ------------------------------------------------------------ 设置页
    private void openSettings() {
        Intent it = new Intent(this, SettingsActivity.class);
        it.putExtra(SettingsActivity.EXTRA_STATS, statsText());
        startActivityForResult(it, REQ_SETTINGS);
        overridePendingTransition(R.anim.slide_in_right, R.anim.slide_out_left);
    }

    // ------------------------------------------------------------ 24bit 在线音乐
    private void wireOnlineGuide() {
        onlineGuide.findViewById(R.id.onlineBack).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                hideOnlineGuide(true);
            }
        });
        View.OnClickListener open = new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                launchChromeFromOnline();
            }
        };
        onlineGuide.findViewById(R.id.onlinePrimary).setOnClickListener(open);
        onlineGuide.findViewById(R.id.onlineSecondary).setOnClickListener(open);
    }

    /** 同 Activity 全屏覆盖：比启动新 Activity 更快，也避开三星的后台启动拦截。 */
    private void showOnlineGuide() {
        if (onlineGuide == null) return;
        onlineGuide.animate().cancel();
        onlineGuide.setVisibility(View.VISIBLE);
        onlineGuide.setAlpha(0f);
        onlineGuide.setTranslationX(24f * getResources().getDisplayMetrics().density);
        com.minis.music.util.EdgeToEdge.setLightBars(this, false);
        onlineGuide.animate()
                .alpha(1f)
                .translationX(0f)
                .setDuration(240)
                .setInterpolator(new android.view.animation.DecelerateInterpolator())
                .start();
    }

    private void hideOnlineGuide(boolean animate) {
        if (onlineGuide == null || onlineGuide.getVisibility() != View.VISIBLE) return;
        onlineGuide.animate().cancel();
        if (!animate) {
            onlineGuide.setVisibility(View.GONE);
            com.minis.music.util.EdgeToEdge.setLightBars(this,
                    com.minis.music.util.EdgeToEdge.isLightBackground(getColor(R.color.bg)));
            return;
        }
        final View v = onlineGuide;
        v.animate()
                .alpha(0f)
                .translationX(24f * getResources().getDisplayMetrics().density)
                .setDuration(180)
                .setInterpolator(new android.view.animation.AccelerateInterpolator())
                .withEndAction(new Runnable() {
                    @Override
                    public void run() {
                        if (v.getVisibility() == View.VISIBLE) {
                            v.setVisibility(View.GONE);
                            com.minis.music.util.EdgeToEdge.setLightBars(MainActivity.this,
                                    com.minis.music.util.EdgeToEdge.isLightBackground(
                                            getColor(R.color.bg)));
                        }
                    }
                }).start();
    }

    private void open24BitOnline() {
        if (!Prefs.onlineChromeStarted(this)) {
            showOnlineGuide();
            return;
        }
        launchChromeFromOnline();
    }

    private void launchChromeFromOnline() {
        if (!com.minis.music.util.OnlineMusicLauncher.open(this)) {
            toast("没有可用的浏览器");
            return;
        }
        toast("正在打开 Chrome…");
        hideOnlineGuide(false);
    }

    // ------------------------------------------------------------ 任务横幅
    //
    // 为什么不用 ProgressDialog：它是模态的 —— 点对话框外面会被取消，
    // 而批量任务里 `if (!isShowing()) break;` 会直接中断任务。
    // 用户想要的恰恰相反：点开始就让它后台跑，自己还能切页面、播歌。

    private boolean taskCancelled = false;
    private View taskBanner;
    private TextView taskBannerText;

    private void initTaskBanner() {
        taskBanner = findViewById(R.id.taskBanner);
        taskBannerText = (TextView) findViewById(R.id.taskBannerText);
        View cancel = findViewById(R.id.taskBannerCancel);
        if (cancel != null) {
            cancel.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    taskCancelled = true;
                    updateTaskBanner("正在停止…", -1);
                }
            });
        }
        // 横幅在最上层，要避开状态栏
        com.minis.music.util.EdgeToEdge.padTop(this, taskBanner);
    }

    private void startTaskBanner(String text) {
        taskCancelled = false;
        if (taskBanner == null) return;
        taskBannerText.setText(text);
        ProgressBar bar = (ProgressBar) findViewById(R.id.taskBannerBar);
        if (bar != null) {
            bar.setIndeterminate(false);
            bar.setProgress(0);
        }
        taskBanner.setVisibility(View.VISIBLE);
        taskBanner.setAlpha(0f);
        taskBanner.animate().alpha(1f).setDuration(160).start();
    }

    private void updateTaskBanner(String text, int percent) {
        if (taskBannerText == null) return;
        taskBannerText.setText(text);
        ProgressBar bar = (ProgressBar) findViewById(R.id.taskBannerBar);
        if (bar != null && percent >= 0) bar.setProgress(percent);
    }

    private void stopTaskBanner() {
        if (taskBanner == null || taskBanner.getVisibility() != View.VISIBLE) return;
        final View b = taskBanner;
        b.animate().alpha(0f).setDuration(140).withEndAction(new Runnable() {
            @Override
            public void run() {
                b.setVisibility(View.GONE);
            }
        }).start();
    }

    // ------------------------------------------------------------ 写入分发
    //
    // SAF 下 t.path 是 content://，不能 new File()，必须走 SafWriter；
    // 旧的 File 路径仍然用 TagWriter（随机访问、性能好）。
    // 统一在这里分派，调用点不用关心是哪种。

    private com.minis.music.data.SafWriter.Result writeLyricsOf(Track t, String lrc) {
        com.minis.music.data.SafWriter.Result r =
                new com.minis.music.data.SafWriter.Result();
        if (t.path.startsWith("content://")) {
            return com.minis.music.data.SafWriter.writeLyrics(this, t.path, lrc);
        }
        com.minis.music.data.TagWriter.Result w =
                com.minis.music.data.TagWriter.writeLyrics(new File(t.path), lrc);
        r.ok = w.ok;
        r.message = w.message;
        if (w.written.size() > 0) {
            r.uri = new File(t.path).getParent() + "/" + w.written.get(0);
        }
        return r;
    }

    private com.minis.music.data.SafWriter.Result writeCoverOf(Track t, Bitmap bmp) {
        com.minis.music.data.SafWriter.Result r =
                new com.minis.music.data.SafWriter.Result();
        if (t.path.startsWith("content://")) {
            return com.minis.music.data.SafWriter.writeCover(this, t.path, bmp);
        }
        com.minis.music.data.TagWriter.Result w =
                com.minis.music.data.TagWriter.writeCover(new File(t.path), bmp);
        r.ok = w.ok;
        r.message = w.message;
        if (w.written.size() > 0) {
            r.uri = new File(t.path).getParent() + "/" + w.written.get(0);
        }
        return r;
    }

    /**
     * 写标签。
     *
     * 三条路径，按优先级：
     *   1. 路径本身就是普通文件 → TagWriter 原地随机访问，瞬间完成
     *   2. 是 content:// 但拿到了「所有文件访问权限」→ 解析出真实路径，走 1
     *   3. 都没有 → 只更新内存，如实告知（不复制 92MB 两遍去硬写，
     *      中断会损坏无损文件，而音乐通常没有备份）
     */
    private com.minis.music.data.SafWriter.Result writeTagsOf(Track t) {
        com.minis.music.data.SafWriter.Result r =
                new com.minis.music.data.SafWriter.Result();

        if (t.path.startsWith("content://")) {
            // 尝试用「所有文件访问权限」拿到真实路径
            String real = null;
            if (com.minis.music.data.StorageAccess.granted(this)) {
                real = com.minis.music.data.StorageAccess.realPath(this, t.path);
            }
            if (real == null) {
                // 拿不到真实路径 —— 留给调用方决定是否走 SAF 兜底
                r.ok = false;
                r.needSafFallback = true;
                r.message = com.minis.music.data.StorageAccess.granted(this)
                        ? "解析不出真实文件路径"
                        : "没有「所有文件访问权限」";
                return r;
            }
            com.minis.music.data.TagWriter.Result w =
                    com.minis.music.data.TagWriter.writeTrack(new File(real), t);
            r.ok = w.ok;
            r.message = w.message;
            return r;
        }
        // 普通文件路径：直接原地改
        com.minis.music.data.TagWriter.Result w =
                com.minis.music.data.TagWriter.writeTrack(new File(t.path), t);
        r.ok = w.ok;
        r.message = w.message;
        return r;
    }

    private String statsText() {
        if (library.tracks.isEmpty()) return "还没有扫描过曲库";
        long bytes = 0;
        int withCover = 0, withLrc = 0;
        for (Track t : library.tracks) {
            bytes += t.size;
            if (t.hasCover()) withCover++;
            // SAF 下 t.path 是 content://，sidecarOf(new File) 判断不了，
            // 必须看扫描时填好的 lrcPath —— 之前这里恒为 0，是统计假象。
            if (t.lrcPath != null && t.lrcPath.length() > 0) withLrc++;
        }
        return library.tracks.size() + " 首歌 · " + library.albums.size() + " 张专辑 · "
                + library.artists.size() + " 位艺人\n"
                + "占用 " + humanSize(bytes) + "\n"
                + "有封面 " + withCover + " 首 · 有歌词 " + withLrc + " 首";
    }

    private static String humanSize(long b) {
        if (b >= 1024L * 1024 * 1024) {
            return String.format(java.util.Locale.CHINA, "%.1f GB", b / 1073741824.0);
        }
        if (b >= 1024L * 1024) {
            return String.format(java.util.Locale.CHINA, "%.0f MB", b / 1048576.0);
        }
        return (b / 1024) + " KB";
    }

    private static final int REQ_SETTINGS = 2001;

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == REQ_SETTINGS && data != null && data.getBooleanExtra("rescan", false)) {
            scannedOnce = false;
            startScan();
            return;
        }
        if (req == REQ_TREE) {
            if (res != RESULT_OK || data == null || data.getData() == null) {
                refreshPermissionState();
                return;
            }
            Uri tree = data.getData();
            try {
                // 持久化授权，否则重启后失效
                getContentResolver().takePersistableUriPermission(tree,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION
                                | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
            } catch (Throwable e) {
                com.minis.music.util.CrashLog.soft("takePersistable", e);
            }
            SafStore.setTreeUri(this, tree);
            try {
                java.io.File idx = com.minis.music.data.TrackIndex.file(this);
                if (idx.exists()) idx.delete();
            } catch (Throwable ignored) {}
            scannedOnce = false;
            refreshPermissionState();
        }
    }

    @Override
    public void onBackPressed() {
        if (onlineGuide != null && onlineGuide.getVisibility() == View.VISIBLE) {
            hideOnlineGuide(true);
            return;
        }
        if (plOpen && !detailShowing) {
            closePlaylists();
            return;
        }
        if (queueOpen) {
            closeQueue();
            return;
        }
        if (npOpen) {
            closeNowPlaying();
            return;
        }
        if (detailShowing) {
            hideDetail();
            showTab(detailFromTab);
            return;
        }
        if (currentPage != TAB_LIBRARY) {
            showTab(TAB_LIBRARY);
            return;
        }
        super.onBackPressed();
    }

    // ------------------------------------------------------------ 服务回调
    @Override
    public void onTrackChanged(Track t) {
        if (t == null) return;
        // ★ 兜底只「查」，不「改」。
        //
        //   恢复出来的占位曲目（只有路径、元信息靠文件名兜底）在这里查一次曲库，
        //   拿真实元信息用于显示。**绝不能在这里调 patchCurrent / patchQueue**：
        //   那两个方法内部会 notifyTrackChanged()，而它是 post 到主线程的异步回调，
        //   于是本方法又被调一次 → 又触发 patch → 无限递归，
        //   最终 StackOverflowError 堵死主线程（用户看到的就是卡死）。
        //
        //   修正队列的时机交给 BootGate（扫描完成 + 服务连接，各只触发一次）。
        if (!library.tracks.isEmpty()) {
            Track real = library.findByPath(t.path);
            if (real != null) t = real;
        }
        mini.setVisibility(View.VISIBLE);
        miniTitle.setText(t.displayTitle());
        String sub = t.displayArtist();
        if (!"未知专辑".equals(t.displayAlbum())) sub += " · " + t.displayAlbum();
        miniArtist.setText(sub);
        songRvAdapter.setPlaying(t.path);
        if (detailShowing) refreshDetailTrackRows();

        if (npOpen) {
            nowPlaying.setTrack(t);
            nowPlaying.setFavorite(playlists.isFavorite(t.path));
        }
        else if (nowPlaying.getVisibility() == View.VISIBLE) nowPlaying.setTrack(t);

        miniCover.setTag(R.id.cover, t.path);
        miniCover.setBitmap(null);
        if (t.hasCover()) {
            int px = Math.round(40 * getResources().getDisplayMetrics().density);
            CoverStore.load(this, t, px, new CoverStore.Cb() {
                @Override
                public void onCover(Bitmap bmp) {
                    miniCover.setBitmap(bmp);
                }
            });
        }
    }

    @Override
    public void onPlayStateChanged(boolean playing) {
        miniPlay.setText(playing ? "❚❚" : "▶");
        Track cur = svc == null ? null : svc.current();
        String path = cur == null ? "" : cur.path;
        songRvAdapter.setPlaying(path);
        if (detailShowing) refreshDetailTrackRows();
        if (npOpen) nowPlaying.refreshState();
        if (queueOpen) refreshQueue();
    }

    @Override
    public void onQueueChanged() {
        if (queueOpen) refreshQueue();
        if (nowPlaying != null) nowPlaying.refreshUpNext();
    }

    @Override
    public void onOutputInfo(com.minis.music.play.HiResPlayer.OutputInfo info) {
        if (npOpen) nowPlaying.setOutputInfo(info);
    }

    // ------------------------------------------------------------ 权限（SAF）
    private static final int REQ_TREE = 3001;

    /** 是否已授权音乐文件夹（SAF） */
    private boolean hasAccess() {
        return SafStore.hasAccess(this);
    }

    private void wirePermission() {
        permBody.setText("本应用不需要「所有文件访问权限」，也不会读取你文件夹以外的东西。\n\n"
                + "下一步会让你**选择一个音乐文件夹**（比如 Music）。"
                + "授权后，本应用只对这**一个文件夹**有读写权 —— "
                + "歌词 .lrc 和封面 .jpg 都在里面，正好够用。\n\n"
                + "这个选择是一次性的，以后启动不会反复询问。");

        btnGrant.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                requestAccess();
            }
        });
        btnRecheck.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                refreshPermissionState();
            }
        });
    }

    /**
     * 拉起系统「选择文件夹」对话框。
     *
     * FLAG_GRANT_READ/WRITE_PERSISTABLE 很关键 ——
     * 没有它，授权只在本次进程有效，重启 App 就失效了。
     */
    private void requestAccess() {
        try {
            Intent it = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
            it.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                    | Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                    | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
                    | Intent.FLAG_GRANT_PREFIX_URI_PERMISSION);
            startActivityForResult(it, REQ_TREE);
        } catch (Exception e) {
            toast("这个设备没有提供文件夹选择器");
        }
    }


    private void refreshPermissionState() {
        if (hasAccess()) {
            permScreen.setVisibility(View.GONE);
            tabBarView.setVisibility(View.VISIBLE);
            showTab(currentPage);
            if (!scannedOnce) startScan();
        } else {
            permScreen.setVisibility(View.VISIBLE);
            for (View p : pages) p.setVisibility(View.GONE);
            pageDetail.setVisibility(View.GONE);
            tabBarView.setVisibility(View.INVISIBLE);
            mini.setVisibility(View.GONE);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (permScreen.getVisibility() == View.VISIBLE) refreshPermissionState();
        if (npOpen) nowPlaying.startTicker();

    }

    @Override
    protected void onPause() {
        super.onPause();
        // 页面不可见时停掉每 120ms 的重绘，省电
        if (nowPlaying != null) nowPlaying.stopTicker();
    }

    // ------------------------------------------------------------ 扫描
    private final LibraryScanController.Callback scanCallback =
            new LibraryScanController.Callback() {
                @Override
                public void onProgress(final int done, final int total, String cur) {
                    if (total <= 0 || done % 20 != 0) return;
                    uiIfAlive(new Runnable() {
                        @Override
                        public void run() {
                            libHint.setText("正在扫描 " + done + " / " + total);
                        }
                    });
                }

                @Override
                public void onDone(int reused, int parsed) {
                    scanning = false;
                    scannedOnce = true;
                    com.minis.music.data.Loudness.setScanning(false);
                    // 曲库已由仓库统一替换；通知恢复流程可以补齐队列。
                    bootGate.libraryReady();
                    if (alive) applyScan(reused, parsed);
                    else pendingRepositoryRefresh = true;
                }

                @Override
                public void onError(Throwable error) {
                    scanning = false;
                    scannedOnce = false;
                    com.minis.music.data.Loudness.setScanning(false);
                    com.minis.music.util.CrashLog.soft("scan", error);
                    uiIfAlive(new Runnable() {
                        @Override
                        public void run() {
                            libHint.setText("扫描失败，请重试");
                            toast("扫描失败，请检查音乐文件夹权限");
                        }
                    });
                }
            };

    private void startScan() {
        if (scanning || scanController.isRunning()) return;
        if (!scanController.start(scanCallback)) return;
        scanning = true;
        // 重扫会让曲库对象全部换新，队列里的引用随之失效 —— 重置闸门，
        // 等这次扫描完成后重新补齐一次
        bootGate.resetLibrary();
        com.minis.music.data.Loudness.setScanning(true);
        libHint.setText("正在扫描…");
    }

    /** 只刷新界面，不修改/重复持久化仓库状态。 */
    private void refreshLibraryUi() {
        if (songRvAdapter == null) return;
        songRvAdapter.submit(library.tracks);
        albumAdapter.setData(library.albums);
        artistAdapter.setData(library.artists);
        renderLibrary();
        renderExploreGenres();
    }

    private void applyScan(int reused, int parsed) {
        // onRepositoryChanged 已负责刷新列表；这里只更新扫描说明与空态。
        if (library.tracks.isEmpty()) {
            StringBuilder sb = new StringBuilder("没有找到音频文件。\n\n");
            android.net.Uri tree = SafStore.treeUri(this);
            if (tree != null) {
                sb.append("已授权的文件夹：\n· ").append(tree).append("\n\n");
            }
            sb.append("请到「设置 → 更换音乐文件夹」重新选择一个包含音频的目录。");
            libEmpty.setText(sb.toString());
            libEmpty.setVisibility(View.VISIBLE);
            libHint.setText("缓存 " + reused + " · 新读 " + parsed);
        } else {
            libEmpty.setVisibility(View.GONE);
            libHint.setText(library.tracks.size() + " 首 · " + library.albums.size()
                    + " 张专辑 · " + library.artists.size() + " 位艺人"
                    + "（缓存 " + reused + " / 新读 " + parsed + "）");
        }
    }

    @Override
    public void onRepositoryChanged(int flags) {
        if ((flags & MusicRepository.CHANGE_LIBRARY) == 0) return;
        if (!alive) {
            pendingRepositoryRefresh = true;
            return;
        }
        refreshLibraryUi();
    }

    // ------------------------------------------------------------ 生命周期
    @Override
    protected void onDestroy() {
        alive = false;
        cancelSleepTimer();
        // 停掉波形动画和歌词滚动，避免它们继续 invalidate 一个已销毁的 View
        try {
            if (nowPlaying != null) nowPlaying.stopTicker();
        } catch (Throwable ignored) {}
        scanController.detach(scanCallback);
        repository.removeListener(this);
        if (svc != null) {
            try {
                svc.removeListener(this);
            } catch (Throwable ignored) {}
        }
        if (connection != null) connection.stop();
        super.onDestroy();
    }

    /** Activity 是否还活着。后台线程/异步回调碰 UI 前要检查。 */
    private volatile boolean alive = true;

    @Override
    protected void onStart() {
        super.onStart();
        alive = true;
        if (pendingRepositoryRefresh) {
            pendingRepositoryRefresh = false;
            refreshLibraryUi();
            if (!library.tracks.isEmpty()) scannedOnce = true;
        }
    }

    @Override
    protected void onStop() {
        super.onStop();
        alive = false;
    }

    /**
     * toast 用 ApplicationContext，不再用 this。
     *
     * 用 Activity 作为 Context 的 Toast 在 Activity 已经 finish 后
     * 会抛 BadTokenException（或泄漏窗口）——这是"偶尔闪退"的典型来源之一，
     * 因为它只在"toast 还没消失时 Activity 被销毁"这个时间窗内触发。
     */
    private void toast(String s) {
        try {
            Toast.makeText(getApplicationContext(), s, Toast.LENGTH_SHORT).show();
        } catch (Throwable ignored) {}
    }

    /** 安全地跑一段改 UI 的代码：Activity 已销毁就丢弃 */
    private void uiIfAlive(Runnable r) {
        if (!alive || isFinishing() || isDestroyed()) return;
        try {
            runOnUiThread(r);
        } catch (Throwable e) {
            com.minis.music.util.CrashLog.soft("uiIfAlive", e);
        }
    }
}
