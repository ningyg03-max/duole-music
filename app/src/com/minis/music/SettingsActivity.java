package com.minis.music;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import com.minis.music.data.Scanner;
import com.minis.music.data.Prefs;
import com.minis.music.data.Track;
import com.minis.music.data.TrackIndex;
import com.minis.music.util.CoverStore;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * 设置页。独立 Activity —— 从主界面右上角进入。
 * 主要解决一件事：曲库不在默认位置时，能手动指定扫描目录。
 */
public class SettingsActivity extends Activity {

    public static final String EXTRA_STATS = "stats";

    private TextView stats, dirsHint, about;
    private LinearLayout dirList;
    private final List<File> selected = new ArrayList<>();

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        com.minis.music.util.CrashLog.install(this);
        setContentView(R.layout.activity_settings);
        com.minis.music.util.EdgeToEdge.apply(this, getColor(R.color.bg));
        com.minis.music.util.EdgeToEdge.padTop(this,
                findViewById(R.id.setRoot));

        stats = (TextView) findViewById(R.id.setStats);
        dirsHint = (TextView) findViewById(R.id.setDirsHint);
        about = (TextView) findViewById(R.id.setAbout);
        dirList = (LinearLayout) findViewById(R.id.setDirList);
        styleSchemeACards();

        findViewById(R.id.setBack).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                finish();
            }
        });

        wireAppearance();
        findViewById(R.id.setRescan).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                // 清掉索引缓存，回主界面就会全量重扫
                File idx = TrackIndex.file(SettingsActivity.this);
                if (idx.exists()) idx.delete();
                setResult(RESULT_OK, new Intent().putExtra("rescan", true));
                Toast.makeText(SettingsActivity.this, "已清空索引，返回后会重新扫描",
                        Toast.LENGTH_SHORT).show();
                finish();
            }
        });

        // 「清理封面缓存」的按钮已在布局里设为 gone（容易误解成会删用户的封面/歌词）。
        // 这里保留逻辑：View 存在（只是不可见），加 null 保护避免将来布局变化导致 NPE。
        View clearCover = findViewById(R.id.setClearCover);
        if (clearCover != null) clearCover.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                File dir = CoverStore.dir(SettingsActivity.this);
                int n = 0;
                File[] files = dir.listFiles();
                if (files != null) {
                    for (File f : files) {
                        if (f.delete()) n++;
                    }
                }
                Toast.makeText(SettingsActivity.this,
                        "已清理 " + n + " 个封面缓存", Toast.LENGTH_SHORT).show();
            }
        });

        // 更换音乐文件夹（SAF 授权）
        View changeDir = findViewById(R.id.setChangeDir);
        if (changeDir != null) {
            changeDir.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    try {
                        Intent it = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
                        it.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                                | Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                                | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
                                | Intent.FLAG_GRANT_PREFIX_URI_PERMISSION);
                        startActivityForResult(it, REQ_TREE2);
                    } catch (Exception e) {
                        Toast.makeText(SettingsActivity.this,
                                "这个设备没有提供文件夹选择器", Toast.LENGTH_SHORT).show();
                    }
                }
            });
        }

        // 「重新扫描曲库」的说明文字
        TextView rescanHint = (TextView) findViewById(R.id.setRescanHint);
        if (rescanHint != null) {
            rescanHint.setText("重新读取文件夹里的音频，并自动配对同名的 .lrc 歌词和 .jpg 封面。"
                    + "新加了歌或歌词、或改了标签之后点这里；已读过的文件走缓存，不会重复解析。");
        }

        final CheckBox compat = (CheckBox) findViewById(R.id.setCompat);
        TextView compatHint = (TextView) findViewById(R.id.setCompatHint);
        compat.setChecked(Prefs.compatMode(this));
        compatHint.setText(Prefs.compatMode(this)
                ? "已开启：走系统播放器，音质会被降规"
                : "关闭状态：使用高解析管线（推荐）");
        compat.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Prefs.setCompatMode(SettingsActivity.this, compat.isChecked());
                // 立即重启播放服务让改动生效
                Intent it = new Intent(SettingsActivity.this,
                        com.minis.music.play.PlayerService.class);
                stopService(it);
                Toast.makeText(SettingsActivity.this,
                        compat.isChecked() ? "已切到兼容模式，下次播放生效"
                                : "已关闭兼容模式", Toast.LENGTH_SHORT).show();
                findViewById(R.id.setCompatHint).postDelayed(new Runnable() {
                    @Override
                    public void run() {
                        finish();
                    }
                }, 300);
            }
        });

        // ---------------------------------------------------------- 存储写入权限
        final TextView storageHint = (TextView) findViewById(R.id.setStorageHint);
        final TextView storageState = (TextView) findViewById(R.id.setStorageState);
        final View storageRow = findViewById(R.id.setStorageRow);
        if (storageRow != null) {
            renderStorage(storageHint, storageState);
            storageRow.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (com.minis.music.data.StorageAccess.granted(SettingsActivity.this)) {
                        // 已授权时点击 → 跳到系统设置，方便收回
                        Toast.makeText(SettingsActivity.this,
                                "已开启。如需关闭，请在系统设置里撤销「所有文件访问」",
                                Toast.LENGTH_LONG).show();
                        try {
                            startActivity(com.minis.music.data.StorageAccess.settingsIntent(
                                    SettingsActivity.this));
                        } catch (Throwable ignored) {}
                        return;
                    }
                    try {
                        startActivity(com.minis.music.data.StorageAccess.settingsIntent(
                                SettingsActivity.this));
                        Toast.makeText(SettingsActivity.this,
                                "找到「Duole Music」并打开「允许访问所有文件」",
                                Toast.LENGTH_LONG).show();
                    } catch (Throwable e) {
                        Toast.makeText(SettingsActivity.this,
                                "打不开系统设置，请手动到 设置 → 应用 → 特殊权限",
                                Toast.LENGTH_LONG).show();
                    }
                }
            });
        }

        // ---------------------------------------------------------- 响度均衡
        final CheckBox loud = (CheckBox) findViewById(R.id.setLoudness);
        final TextView loudHint = (TextView) findViewById(R.id.setLoudnessHint);
        if (loud != null) {
            loud.setChecked(Prefs.loudnessNorm(this));
            loudHint.setText(loudHintText(Prefs.loudnessNorm(this)));
            View row = findViewById(R.id.setLoudnessRow);
            if (row != null) {
                row.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        boolean on = !Prefs.loudnessNorm(SettingsActivity.this);
                        Prefs.setLoudnessNorm(SettingsActivity.this, on);
                        loud.setChecked(on);
                        loudHint.setText(loudHintText(on));
                    }
                });
            }
        }

        // ---------------------------------------------------------- 自动播放相似歌曲
        final CheckBox autoplay = (CheckBox) findViewById(R.id.setAutoplay);
        final TextView autoplayHint = (TextView) findViewById(R.id.setAutoplayHint);
        if (autoplay != null) {
            autoplay.setChecked(Prefs.autoplaySimilar(this));
            if (autoplayHint != null) autoplayHint.setText(autoplayHintText(Prefs.autoplaySimilar(this)));
            View row = findViewById(R.id.setAutoplayRow);
            if (row != null) {
                row.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        boolean on = !Prefs.autoplaySimilar(SettingsActivity.this);
                        Prefs.setAutoplaySimilar(SettingsActivity.this, on);
                        autoplay.setChecked(on);
                        if (autoplayHint != null) autoplayHint.setText(autoplayHintText(on));
                    }
                });
            }
        }

        // ---------------------------------------------------------- 数据备份
        TextView backupHint = (TextView) findViewById(R.id.setBackupHint);
        if (backupHint != null) {
            backupHint.setText("备份播放次数、「我喜欢」、自建播放列表和上次播放位置。"
                    + "这些是攒出来的数据，删了 App 就找不回来，建议定期导出一份。");
        }
        View be = findViewById(R.id.setBackupExport);
        if (be != null) {
            be.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    String json = com.minis.music.data.Backup.export(SettingsActivity.this);
                    if (json == null) {
                        Toast.makeText(SettingsActivity.this,
                                "还没有可备份的数据（先播几首歌）", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    Intent it = new Intent(Intent.ACTION_CREATE_DOCUMENT);
                    it.addCategory(Intent.CATEGORY_OPENABLE);
                    it.setType("application/json");
                    it.putExtra(Intent.EXTRA_TITLE,
                            "duole-backup-" + new java.text.SimpleDateFormat(
                                    "yyyyMMdd-HHmm", java.util.Locale.CHINA)
                                    .format(new java.util.Date()) + ".json");
                    pendingExport = json;
                    try {
                        startActivityForResult(it, REQ_EXPORT);
                    } catch (Throwable e) {
                        Toast.makeText(SettingsActivity.this,
                                "没有可用的文件管理器", Toast.LENGTH_SHORT).show();
                    }
                }
            });
        }
        View bi = findViewById(R.id.setBackupImport);
        if (bi != null) {
            bi.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    Intent it = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                    it.addCategory(Intent.CATEGORY_OPENABLE);
                    it.setType("*/*");
                    try {
                        startActivityForResult(it, REQ_IMPORT);
                    } catch (Throwable e) {
                        Toast.makeText(SettingsActivity.this,
                                "没有可用的文件管理器", Toast.LENGTH_SHORT).show();
                    }
                }
            });
        }

        // ---------------------------------------------------------- 导出诊断日志
        View exportLog = findViewById(R.id.setExportLog);
        if (exportLog != null) {
            exportLog.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    // 先取内容再让用户选位置：取内容这一步可能很慢，
                    // 放在选择文件之后做会让人觉得选完文件没反应
                    String text = com.minis.music.util.CrashLog.exportText();
                    Intent it = new Intent(Intent.ACTION_CREATE_DOCUMENT);
                    it.addCategory(Intent.CATEGORY_OPENABLE);
                    it.setType("text/plain");
                    it.putExtra(Intent.EXTRA_TITLE,
                            "duole-log-" + new java.text.SimpleDateFormat(
                                    "yyyyMMdd-HHmm", java.util.Locale.CHINA)
                                    .format(new java.util.Date()) + ".txt");
                    pendingExport = text;
                    try {
                        startActivityForResult(it, REQ_EXPORT_LOG);
                    } catch (Throwable e) {
                        Toast.makeText(SettingsActivity.this,
                                "没有可用的文件管理器", Toast.LENGTH_SHORT).show();
                    }
                }
            });
        }

        renderStats(getIntent().getStringExtra(EXTRA_STATS));
        renderAbout();
        loadDirs();
    }


    private void markRescan() {
        File idx = TrackIndex.file(this);
        if (idx.exists()) idx.delete();
        setResult(RESULT_OK, new Intent().putExtra("rescan", true));
    }

    private void renderStats(String s) {
        if (s == null || s.length() == 0) s = "还没有扫描过曲库";
        stats.setText(s);
    }

    private void renderAbout() {
        String ver = "";
        try {
            ver = getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (Exception ignored) {}
        about.setText("Duole Music  " + ver + "\n\n"
                + "本地音乐播放器，默认完全离线。\n"
                + "只有你主动点「联网查找」时才会发请求，没有任何后台联网。\n\n"
                + "读取的内容：音频文件、同目录的 .lrc 歌词、同名 .jpg 封面。\n"
                + "写入的内容：只在你确认后写 .lrc / .jpg 和音频标签，"
                + "绝不改动音频数据本身。");
    }

    /** 渲染候选目录 + 已选目录，用勾选框管理 */
    /**
     * 显示当前授权的音乐文件夹。
     *
     * 改成 SAF 后不再是"勾选多个目录"，而是"选一个文件夹" ——
     * 语义更简单，也不再需要「所有文件访问权限」。
     */
    private static final int REQ_TREE2 = 4001;
    private static final int REQ_EXPORT = 4003;
    private static final int REQ_IMPORT = 4004;
    private static final int REQ_EXPORT_LOG = 4005;

    /** 刷新「直接写入音频文件」那一行的状态 */
    private void renderStorage(TextView hint, TextView state) {
        if (hint == null || state == null) return;
        boolean on = com.minis.music.data.StorageAccess.granted(this);
        if (!com.minis.music.data.StorageAccess.supported()) {
            hint.setText("当前系统版本不支持这个设置");
            state.setText("");
            return;
        }
        if (on) {
            hint.setText("已开启：修改标签会直接写进音频文件，立即生效、瞬间完成。");
            state.setText("已开启");
        } else {
            hint.setText("关闭时仍可修改标签，但只保存在应用内，换播放器或重装会丢失。"
                    + "开启后是原地修改，瞬间完成。\n\n"
                    + "⚠ 这一项**不在**「应用 → 权限」页面里（那页只有相机、通知这类）。"
                    + "它在系统设置的另一处，叫法各机型不同：\n\n"
                    + "· 三星：设置 → 应用程序 → 右上角 ⋮ → 特殊访问权限 → 所有文件访问权限\n"
                    + "· 原生：设置 → 应用 → 特殊应用权限 → 所有文件访问权限\n"
                    + "· 小米：设置 → 应用设置 → 特殊权限 → 所有文件访问权限\n\n"
                    + "不开也能用 —— 改标签时会问你是否「整文件重写」，只是慢一些。");
            state.setText("去开启");
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        // 用户可能刚从系统设置里回来，重新读一次状态
        renderStorage((TextView) findViewById(R.id.setStorageHint),
                (TextView) findViewById(R.id.setStorageState));
    }

    /** 等用户选完保存位置后再写 */
    private String pendingExport;

    private String loudHintText(boolean on) {
        return on
                ? "已开启：自动把各首歌的电平拉平，切歌不再忽大忽小。"
                  + "注意这会改动音频样本，高解析的 bit-perfect 直通将不再成立；"
                  + "兼容模式下不生效。新歌需要播放一次后才算出增益。"
                : "关闭状态：不做任何音量处理，保持音频原样（bit-perfect 直通）";
    }

    /** 把备份写进用户选的文件 */
    private void writeExport(android.net.Uri uri) {
        try {
            java.io.OutputStream out = getContentResolver().openOutputStream(uri);
            if (out == null) throw new java.io.IOException("打不开目标文件");
            try {
                out.write(pendingExport.getBytes("UTF-8"));
                out.flush();
            } finally {
                out.close();
            }
            Toast.makeText(this, "已导出", Toast.LENGTH_SHORT).show();
        } catch (Throwable e) {
            Toast.makeText(this, "导出失败：" + e.getClass().getSimpleName(),
                    Toast.LENGTH_LONG).show();
        } finally {
            pendingExport = null;
        }
    }

    /** 读用户选的文件并恢复 */
    private void readImport(android.net.Uri uri) {
        try {
            java.io.InputStream in = getContentResolver().openInputStream(uri);
            if (in == null) throw new java.io.IOException("打不开文件");
            java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
            try {
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
            } finally {
                in.close();
            }
            String json = new String(bo.toByteArray(), "UTF-8");
            com.minis.music.data.Backup.Result r =
                    com.minis.music.data.Backup.importFrom(this, json);
            Toast.makeText(this, r.message, Toast.LENGTH_LONG).show();
            if (r.ok) {
                // 数据已写回私有目录，重启 App 才会重新加载
                new android.app.AlertDialog.Builder(this)
                        .setTitle("导入完成")
                        .setMessage("数据已恢复，需要重新打开 App 才能看到效果。"
                                + "\n\n原来的数据已备份为 .before-import 文件，"
                                + "如果导错了可以找回。")
                        .setPositiveButton("知道了", null)
                        .show();
            }
        } catch (Throwable e) {
            Toast.makeText(this, "导入失败：" + e.getClass().getSimpleName(),
                    Toast.LENGTH_LONG).show();
        }
    }

    @Override
    protected void onActivityResult(int req, int res, android.content.Intent data) {
        super.onActivityResult(req, res, data);
        if (req == REQ_EXPORT && res == RESULT_OK && data != null
                && data.getData() != null && pendingExport != null) {
            writeExport(data.getData());
            return;
        }
        if (req == REQ_EXPORT_LOG && res == RESULT_OK && data != null
                && data.getData() != null && pendingExport != null) {
            writeExport(data.getData());
            return;
        }
        if (req == REQ_IMPORT && res == RESULT_OK && data != null
                && data.getData() != null) {
            readImport(data.getData());
            return;
        }
        if (req == REQ_TREE2 && res == RESULT_OK && data != null && data.getData() != null) {
            android.net.Uri tree = data.getData();
            try {
                getContentResolver().takePersistableUriPermission(tree,
                        android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION
                                | android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
            } catch (Throwable ignored) {}
            com.minis.music.data.SafStore.setTreeUri(this, tree);
            try {
                java.io.File idx = com.minis.music.data.TrackIndex.file(this);
                if (idx.exists()) idx.delete();
            } catch (Throwable ignored) {}
            markRescan();
            loadDirs();
        }
    }

    private void loadDirs() {
        dirList.removeAllViews();
        android.net.Uri tree = com.minis.music.data.SafStore.treeUri(this);
        LayoutInflater inf = LayoutInflater.from(this);

        if (tree == null) {
            TextView t = new TextView(this);
            t.setText("还没有选择音乐文件夹");
            t.setTextColor(getColor(R.color.text_secondary));
            t.setTextSize(13f);
            int pad = Math.round(20 * getResources().getDisplayMetrics().density);
            t.setPadding(pad, pad / 2, pad, pad / 2);
            dirList.addView(t);
            return;
        }

        View row = inf.inflate(R.layout.row_dir, dirList, false);
        CheckBox cb = (CheckBox) row.findViewById(R.id.dirCheck);
        TextView path = (TextView) row.findViewById(R.id.dirPath);
        TextView info = (TextView) row.findViewById(R.id.dirInfo);
        cb.setChecked(true);
        cb.setVisibility(View.GONE);        // SAF 只有一个文件夹，不需要勾选
        // 把 content:// 显示成更易读的形式
        String shown = tree.toString();
        String docId = android.provider.DocumentsContract.getTreeDocumentId(tree);
        if (docId != null && docId.contains(":")) {
            String sub = docId.substring(docId.indexOf(':') + 1);
            shown = sub.length() == 0 ? "根目录" : sub;
        }
        path.setText(shown);
        info.setText(statTree(tree));
        dirList.addView(row);
    }

    /** 统计这个文件夹下有多少音频文件（限 2000 个，避免卡住） */
    private String statTree(android.net.Uri tree) {
        try {
            List<com.minis.music.util.SafFs.Entry> list = new ArrayList<>();
            com.minis.music.util.SafFs.listTree(this, tree, 
                    android.provider.DocumentsContract.getTreeDocumentId(tree),
                    "", list, 8);
            int n = 0;
            for (com.minis.music.util.SafFs.Entry e : list) {
                String lower = e.name == null ? "" : e.name.toLowerCase(
                        java.util.Locale.US);
                int dot = lower.lastIndexOf('.');
                if (dot <= 0) continue;
                String ext = lower.substring(dot + 1);
                if ("mp3".equals(ext) || "flac".equals(ext) || "m4a".equals(ext)
                        || "mp4".equals(ext) || "ogg".equals(ext) || "oga".equals(ext)
                        || "opus".equals(ext) || "wav".equals(ext) || "aiff".equals(ext)
                        || "aac".equals(ext) || "ape".equals(ext) || "wv".equals(ext)) {
                    n++;
                }
                if (n >= 2000) break;
            }
            return n >= 2000 ? "2000+ 个音频文件" : (n + " 个音频文件");
        } catch (Throwable e) {
            return "无法读取（授权可能已失效）";
        }
    }

    private static boolean contains(List<File> list, File f) {
        return find(list, f) != null;
    }

    private static File find(List<File> list, File f) {
        for (File x : list) {
            if (x.getAbsolutePath().equals(f.getAbsolutePath())) return x;
        }
        return null;
    }

    /** 数目录下的音频文件（最多数 5000 个就停，避免卡住设置页） */
    private int countAudio(File dir, int depth) {
        if (dir == null || depth > 6) return 0;
        File[] fs = dir.listFiles();
        if (fs == null) return 0;
        int n = 0;
        for (File f : fs) {
            if (f.getName().startsWith(".")) continue;
            if (f.isDirectory()) {
                n += countAudio(f, depth + 1);
            } else if (isAudio(f.getName())) {
                n++;
            }
            if (n > 5000) return n;
        }
        return n;
    }

    private static boolean isAudio(String name) {
        int dot = name.lastIndexOf('.');
        if (dot <= 0) return false;
        String ext = name.substring(dot + 1).toLowerCase(java.util.Locale.US);
        for (String e : new String[]{"mp3", "flac", "m4a", "mp4", "ogg", "oga",
                "opus", "wav", "ape", "wv", "aiff", "aac", "wma"}) {
            if (e.equals(ext)) return true;
        }
        return false;
    }

    @Override
    public void finish() {
        super.finish();
        overridePendingTransition(R.anim.slide_in_left, R.anim.slide_out_right);
    }


    /** 方案 A：设置项使用渐变圆角卡片，而不是散落的纯文本行。 */
    private boolean isNightMode() {
        return (getResources().getConfiguration().uiMode
                & android.content.res.Configuration.UI_MODE_NIGHT_MASK)
                == android.content.res.Configuration.UI_MODE_NIGHT_YES;
    }

    private void wireAppearance() {
        final View themeBtn = findViewById(R.id.setTheme);
        if (themeBtn != null) themeBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { applyNightMode(!isNightMode()); }
        });
        View dark = findViewById(R.id.setThemeDarkCard);
        if (dark != null) dark.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { applyNightMode(true); }
        });
        View light = findViewById(R.id.setThemeLightCard);
        if (light != null) light.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { applyNightMode(false); }
        });
        renderThemeCards();
    }

    /** 当前选中的主题预览卡加强调描边。 */
    private void renderThemeCards() {
        boolean dark = isNightMode();
        View d = findViewById(R.id.setThemeDarkCard);
        View l = findViewById(R.id.setThemeLightCard);
        if (d != null) d.setBackgroundResource(dark
                ? R.drawable.bg_theme_dark_sel : R.drawable.bg_theme_dark_card);
        if (l != null) l.setBackgroundResource(dark
                ? R.drawable.bg_theme_light_card : R.drawable.bg_theme_light_sel);
    }

    private void applyNightMode(boolean dark) {
        if (android.os.Build.VERSION.SDK_INT < 31) {
            Toast.makeText(this, "系统版本不支持应用内主题切换", Toast.LENGTH_SHORT).show();
            return;
        }
        if (dark == isNightMode()) return;
        android.app.UiModeManager um = (android.app.UiModeManager) getSystemService(UI_MODE_SERVICE);
        um.setApplicationNightMode(dark
                ? android.app.UiModeManager.MODE_NIGHT_YES
                : android.app.UiModeManager.MODE_NIGHT_NO);
        Toast.makeText(this, dark ? "已切换为 Dark Studio" : "已切换为 Soft Daylight",
                Toast.LENGTH_SHORT).show();
    }

    private String autoplayHintText(boolean on) {
        return on ? "队列播完后，自动从本地曲库续播同艺人 / 同风格的歌"
                : "关闭：播完队列最后一首后停止";
    }

    private void styleSchemeACards() {
        int[] cards = {R.id.setStats, R.id.setStorageRow, R.id.setLoudnessRow,
                R.id.setAutoplayRow, R.id.setBackupRow, R.id.setExportLog,
                R.id.setRescan, R.id.setAbout};
        for (int id : cards) {
            View v = findViewById(id);
            if (v != null) v.setBackgroundResource(R.drawable.bg_card);
        }
        View compat = findViewById(R.id.setCompat);
        if (compat != null && compat.getParent() instanceof View) {
            ((View) compat.getParent()).setBackgroundResource(R.drawable.bg_card);
        }
        View change = findViewById(R.id.setChangeDir);
        if (change != null) {
            change.setBackgroundResource(R.drawable.bg_action_pill);
            int px = Math.round(12 * getResources().getDisplayMetrics().density);
            change.setPadding(px, change.getPaddingTop(), px, change.getPaddingBottom());
        }
        View back = findViewById(R.id.setBack);
        if (back != null) back.setBackgroundResource(R.drawable.bg_action_pill);
    }

}
