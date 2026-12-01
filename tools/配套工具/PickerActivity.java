package df.supicker;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/**
 * 「有面具却无法使用」的现场诊断 + 免改包强制选中工具。
 *
 * 官方 DirtyFragX 的 MainActivity.scanSuManagers() 只收
 * ExploitRunner.hasKsud() 通过的应用；SukiSU Ultra / Nova 把 libksud.so
 * 混淆改名（PR #1005 → libBugly_Native.so，#1009 每构建随机命名），
 * 并把 JNI 库改名 libssucore.so，于是列表为空 →「未找到包含 libksud.so 的管理器」。
 *
 * 本工具：
 *  1. 列出所有已装应用 nativeLibraryDir 里的 .so 及大小；
 *  2. 模拟「官方原判」与「补丁后判定」的差异；
 *  3. 让用户填包名 + ksud 库名，生成/执行 su 脚本把 su_manager
 *     写进 df.root 的设备保护存储 pref —— 不改官方 APK 也能让它显示已选中。
 *
 * 不含提权逻辑、不 insmod、不改 SELinux。
 */
public class PickerActivity extends Activity {

    static final String DF_PKG = "df.root";
    static final String PREF_PATH =
            "/data/user_de/0/df.root/shared_prefs/dfroot.xml";

    /** 官方 ExploitRunner.KSUD_SKIP（原版，3 项） */
    static final String[] SKIP_OFFICIAL = {
            "libadbroot.so", "libkernelsu.so", "libkptools.so"};
    /** 补丁版新增：SukiSU 把 JNI 库改名成这个，不排除会被误当成 ksud */
    static final String[] SKIP_PATCHED = {
            "libadbroot.so", "libkernelsu.so", "libkptools.so", "libssucore.so"};

    final Handler ui = new Handler(Looper.getMainLooper());
    SharedPreferences p;
    String scanText = "";
    String chosenPkg = "", chosenLib = "";
    boolean busy = false;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        TextView boot = new TextView(this);
        boot.setText("正在载入…");
        boot.setTextColor(Color.WHITE);
        boot.setGravity(Gravity.CENTER);
        boot.setBackgroundColor(0xFF0E0E1A);
        setContentView(boot);
        p = getSharedPreferences("supicker", MODE_PRIVATE);
        scanText = p.getString("scan", "");
        chosenPkg = p.getString("pkg", "");
        chosenLib = p.getString("lib", "");
        ui.post(new Runnable() {
            public void run() {
                try { buildUi(); } catch (Throwable t) { toast("载入失败: " + t); }
            }
        });
    }

    // ---------------- 控件 ----------------
    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
    private TextView text(String s, float sz, int c, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextColor(c);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sz);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }
    private TextView small(String s, int c) { return text(s, 10, c, false); }
    private TextView h2(String s) { return text(s, 14, 0xFFEDEBFF, true); }
    private TextView para(String s) {
        TextView t = text(s, 11.5f, 0xFFEDEBFF, false);
        t.setLineSpacing(dp(2), 1.0f);
        return t;
    }
    private View gap(int v) {
        View g = new View(this);
        g.setLayoutParams(new LinearLayout.LayoutParams(1, dp(v)));
        return g;
    }
    private View divider() {
        View v = new View(this);
        v.setBackgroundColor(0xFF2E2A4A);
        v.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(1))));
        return v;
    }
    private LinearLayout card() {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable g = new GradientDrawable();
        g.setColor(0xFF1A1830);
        g.setCornerRadius(dp(15));
        g.setStroke(Math.max(1, dp(1)), 0xFF2E2A4A);
        c.setBackground(g);
        c.setPadding(dp(14), dp(12), dp(14), dp(12));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(11);
        c.setLayoutParams(lp);
        return c;
    }
    private View button(String label, final Runnable act, boolean primary) {
        TextView t = text(label, 12, primary ? Color.WHITE : 0xFFEDEBFF, true);
        GradientDrawable g = new GradientDrawable();
        if (primary) g.setColor(0xFF6C4CFF);
        else { g.setColor(0xFF1A1830); g.setStroke(Math.max(1, dp(1)), 0xFF2E2A4A); }
        g.setCornerRadius(dp(11));
        t.setBackground(g);
        t.setPadding(dp(10), dp(10), dp(10), dp(10));
        t.setGravity(Gravity.CENTER);
        t.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        t.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                try { act.run(); } catch (Throwable t2) { toast("失败: " + t2); }
            }
        });
        return t;
    }
    private View twoCol(View a, View b) {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        a.setLayoutParams(new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        b.setLayoutParams(new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        ((ViewGroup.MarginLayoutParams) b.getLayoutParams()).leftMargin = dp(7);
        r.addView(a); r.addView(b);
        return r;
    }
    private void toast(String s) {
        try { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); }
        catch (Throwable ignored) { }
    }
    private void copy(String label, String s) {
        try {
            android.content.ClipboardManager cm = (android.content.ClipboardManager)
                    getSystemService(Context.CLIPBOARD_SERVICE);
            cm.setPrimaryClip(android.content.ClipData.newPlainText(label, s));
            toast("已复制 " + label);
        } catch (Throwable t) { toast("复制失败: " + t); }
    }

    // ---------------- UI ----------------
    private void buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xFF0E0E1A);

        LinearLayout head = card();
        head.addView(text("SU 管理器 · 诊断 / 强制选中", 18, 0xFFEDEBFF, true));
        head.addView(gap(4));
        head.addView(small("配套工具 · 不改官方 APK · 不提权 · 不 insmod", 0xFF9C99BF));
        root.addView(head);

        ScrollView sv = new ScrollView(this);
        sv.setFillViewport(true);
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(dp(15), dp(2), dp(15), dp(34));

        // 根因卡
        LinearLayout why = card();
        why.addView(h2("为什么装了 SukiSU Nova 却扫不到"));
        why.addView(gap(6));
        why.addView(para("官方 DirtyFragX 只认带 libksud.so 的管理器。"
                + "SukiSU Ultra / Nova 为反检测把它改名成 libBugly_Native.so，"
                + "后续版本还会每次构建随机命名；JNI 库则改名 libssucore.so。"));
        why.addView(gap(6));
        why.addView(small("结果：scanSuManagers() 列表为空 →「未找到包含 libksud.so 的管理器」；"
                + "即使强行选中，原版「取最大 .so」兜底还可能误选 libssucore.so（JNI 库）当 ksud，"
                + "late-load 必然失败。", 0xFFFFD79A));
        why.addView(gap(6));
        why.addView(small("本工具把两个版本的判定结果并排给你看，"
                + "并允许指定真实 ksud 文件名。", 0xFF7BF0BE));
        c.addView(why);

        // 扫描卡
        LinearLayout scan = card();
        scan.addView(h2("⚡ 扫描本机 native 库"));
        scan.addView(gap(5));
        scan.addView(para("列出所有已装应用的 lib 目录，模拟官方与补丁版各自会把哪个 .so 当成 ksud。"));
        scan.addView(gap(8));
        scan.addView(button(busy ? "扫描中…" : "⚡ 一键扫描", new Runnable() {
            public void run() { doScan(); }
        }, true));
        scan.addView(gap(8));
        scan.addView(twoCol(
                button("打开 DirtyFragX", new Runnable() {
                    public void run() { openDf(); }
                }, false),
                button("复制扫描报告", new Runnable() {
                    public void run() {
                        copy("扫描报告", TextUtils.isEmpty(scanText)
                                ? "请先点一键扫描" : scanText);
                    }
                }, false)));
        c.addView(scan);

        // 输入卡
        LinearLayout input = card();
        input.addView(h2("自定义选择 KSU / 面具"));
        input.addView(gap(6));
        final EditText etPkg = new EditText(this);
        etPkg.setHint("包名，如 com.sukisu.ultra");
        etPkg.setText(chosenPkg);
        etPkg.setSingleLine(true);
        etPkg.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        etPkg.setTextColor(0xFFFFFFFF);
        etPkg.setHintTextColor(0xFF8A90A8);
        GradientDrawable eg = new GradientDrawable();
        eg.setColor(0x22FFFFFF); eg.setCornerRadius(dp(8));
        etPkg.setBackground(eg);
        etPkg.setPadding(dp(9), dp(8), dp(9), dp(8));
        input.addView(etPkg);
        input.addView(gap(6));
        final EditText etLib = new EditText(this);
        etLib.setHint("ksud 库文件名（选填），如 libBugly_Native.so");
        etLib.setText(chosenLib);
        etLib.setSingleLine(true);
        etLib.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        etLib.setTextColor(0xFFFFFFFF);
        etLib.setHintTextColor(0xFF8A90A8);
        etLib.setBackground(eg);
        etLib.setPadding(dp(9), dp(8), dp(9), dp(8));
        input.addView(etLib);
        input.addView(gap(6));
        input.addView(small("留空库名 = 用官方自动判定；填了 = 补丁版优先用指定文件。", 0xFF9C99BF));
        input.addView(gap(8));
        input.addView(button("写入官方 DirtyFragX（需 root）", new Runnable() {
            public void run() {
                chosenPkg = etPkg.getText().toString().trim();
                chosenLib = etLib.getText().toString().trim();
                save();
                applyToDf();
            }
        }, true));
        input.addView(gap(7));
        input.addView(twoCol(
                button("复制 su 命令", new Runnable() {
                    public void run() {
                        chosenPkg = etPkg.getText().toString().trim();
                        chosenLib = etLib.getText().toString().trim();
                        save();
                        if (!chosenPkg.contains(".")) { toast("先填完整包名"); return; }
                        copy("su 脚本", buildShell());
                    }
                }, false),
                button("清空选择", new Runnable() {
                    public void run() {
                        chosenPkg = ""; chosenLib = "";
                        save(); buildUi();
                        toast("已清空（不会写回设备）");
                    }
                }, false)));
        c.addView(input);

        // 扫描结果
        LinearLayout out = card();
        out.addView(h2("扫描结果"));
        out.addView(gap(5));
        if (TextUtils.isEmpty(scanText)) {
            out.addView(para("还没扫描。点上面「一键扫描」。"));
        } else {
            TextView tv = text(scanText, 9.5f, 0xFFEDEBFF, false);
            tv.setTypeface(Typeface.MONOSPACE);
            tv.setLineSpacing(dp(2), 1.0f);
            out.addView(tv);
        }
        c.addView(out);

        // 边界
        LinearLayout lim = card();
        lim.addView(h2("边界（不粉饰）"));
        lim.addView(gap(5));
        lim.addView(para("· 写 pref 只解决「选不中」；要让改名版 ksud 真正被暂存，"
                + "必须装打了补丁的 DirtyFragX（本工具配套工程里有）。\n"
                + "· 即使 ksud 对了，SukiSU Nova 的 late-load 参数是否兼容仍以实机日志为准。\n"
                + "· 写 pref 需要 root；当前没有 root 时请用「复制 su 命令」，"
                + "拿到临时 root 或连电脑 adb 后再执行。\n"
                + "· 提权本体 APK 仍须从官方 Release 或你自己的仓库 CI 出；"
                + "本工具不含提权逻辑。"));
        c.addView(lim);

        sv.addView(c, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(sv, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        setContentView(root);
    }

    private void save() {
        p.edit().putString("pkg", chosenPkg)
                .putString("lib", chosenLib)
                .putString("scan", scanText).apply();
    }

    // ---------------- 扫描 ----------------
    /** 模拟官方 resolveKsudLib：先找 libksud.so，否则取 >512KB 且非 skip 的最大 .so。 */
    private static File pick(File dir, String[] skip) {
        if (dir == null) return null;
        File direct = new File(dir, "libksud.so");
        if (direct.isFile()) return direct;
        File[] fs = dir.listFiles();
        if (fs == null) return null;
        File best = null;
        long sz = 0;
        for (File f : fs) {
            if (!f.getName().endsWith(".so")) continue;
            boolean sk = false;
            for (String s : skip) if (s.equals(f.getName())) { sk = true; break; }
            if (sk || f.length() < 512 * 1024) continue;
            if (f.length() > sz) { best = f; sz = f.length(); }
        }
        return best;
    }

    private static int family(String pkg) {
        String[] ksu = {"kernelsu", "ksunext", "sukisu", "milksu", "bakasu",
                        "resukisu", "kowx", "apatch", "aisupass", "supass",
                        "finasu", "nova"};
        for (String k : ksu) if (pkg.contains(k)) return 0;
        String[] mask = {"magisk", "huskydg", "vvb2060", "kitsune", "mmrl"};
        for (String k : mask) if (pkg.contains(k)) return 1;
        return 2;
    }

    private void doScan() {
        if (busy) { toast("正在扫描…"); return; }
        busy = true; buildUi();
        new Thread(new Runnable() {
            public void run() {
                final String r = scanAll();
                ui.post(new Runnable() {
                    public void run() {
                        scanText = r;
                        busy = false;
                        save();
                        buildUi();
                        toast("扫描完成");
                    }
                });
            }
        }).start();
    }

    private String scanAll() {
        StringBuilder sb = new StringBuilder();
        sb.append("=== SU 管理器 native 库扫描 ===\n");
        sb.append("官方判据: libksud.so 或 >512KB 最大 .so\n");
        sb.append("官方 skip: libadbroot / libkernelsu / libkptools\n");
        sb.append("补丁额外 skip: libssucore.so\n\n");

        PackageManager pm = getPackageManager();
        List<ApplicationInfo> apps = pm.getInstalledApplications(0);
        List<Object[]> rows = new ArrayList<Object[]>();
        int withLibs = 0;
        for (ApplicationInfo ai : apps) {
            if (ai.packageName.equals(getPackageName())) continue;
            File dir = ai.nativeLibraryDir == null ? null
                    : new File(ai.nativeLibraryDir);
            File[] fs = dir == null ? null : dir.listFiles();
            if (fs == null || fs.length == 0) continue;
            List<File> sos = new ArrayList<File>();
            for (File f : fs) if (f.getName().endsWith(".so")) sos.add(f);
            if (sos.isEmpty()) continue;
            withLibs++;
            File off = pick(dir, SKIP_OFFICIAL);
            File pat = pick(dir, SKIP_PATCHED);
            rows.add(new Object[]{ai, sos, off, pat});
        }
        Collections.sort(rows, new Comparator<Object[]>() {
            public int compare(Object[] a, Object[] b) {
                ApplicationInfo x = (ApplicationInfo) a[0], y = (ApplicationInfo) b[0];
                int fa = family(x.packageName), fb = family(y.packageName);
                boolean ha = a[2] != null, hb = b[2] != null;
                if (ha != hb) return ha ? -1 : 1;
                if (fa != fb) return fa - fb;
                return x.packageName.compareToIgnoreCase(y.packageName);
            }
        });

        sb.append("已装应用 ").append(apps.size())
          .append(" 个 · 带 .so 的 ").append(withLibs).append(" 个\n\n");

        int lastFam = -1;
        for (Object[] row : rows) {
            ApplicationInfo ai = (ApplicationInfo) row[0];
            @SuppressWarnings("unchecked") List<File> sos = (List<File>) row[1];
            File off = (File) row[2], pat = (File) row[3];
            int fam = family(ai.packageName);
            if (fam != lastFam) {
                lastFam = fam;
                sb.append(fam == 0 ? "── KSU 系 ──\n"
                        : fam == 1 ? "── 面具 / 其他 root ──\n"
                                   : "── 其他应用（仅列有 ksud 的）──\n");
            }
            if (fam == 2 && off == null && pat == null) continue;
            String label;
            try { label = pm.getApplicationLabel(ai).toString(); }
            catch (Throwable t) { label = ai.packageName; }
            sb.append("● ").append(label).append("  [").append(ai.packageName)
              .append("]\n");
            sb.append("  dir: ").append(ai.nativeLibraryDir).append('\n');
            for (File f : sos) {
                sb.append("    ").append(f.getName()).append("  ")
                  .append(f.length() / 1024).append(" KB");
                if (f.getName().equals("libksud.so")) sb.append("  ← 标准 ksud");
                if (f.getName().equals("libssucore.so"))
                    sb.append("  ← SukiSU JNI 库(原 libkernelsu.so)");
                if (f.getName().toLowerCase().contains("bugly"))
                    sb.append("  ← SukiSU 改名后的 ksud 候选");
                sb.append('\n');
            }
            sb.append("  官方原判 → ").append(off == null ? "无（会被过滤掉）"
                    : off.getName()).append('\n');
            sb.append("  补丁后判 → ").append(pat == null ? "无"
                    : pat.getName()).append('\n');
            if (off != null && pat != null && !off.getName().equals(pat.getName())) {
                sb.append("  ⚠ 原版会选错！补丁后才选中 ").append(pat.getName())
                  .append('\n');
            }
            sb.append('\n');
        }
        sb.append("--- 结论 ---\n");
        boolean foundNova = false;
        for (Object[] row : rows) {
            ApplicationInfo ai = (ApplicationInfo) row[0];
            if (family(ai.packageName) == 0 && row[3] != null) foundNova = true;
        }
        if (foundNova) {
            sb.append("检测到 KSU 系管理器带可用 ksud。把包名 + 上面「补丁后判」\n")
              .append("的库名填进上方输入框，即可写回官方 app。\n");
        } else {
            sb.append("未检测到带可用 ksud 的 KSU 系管理器。请先确认管理器已安装，\n")
              .append("或在上方手动填包名与 ksud 库文件名。\n");
        }
        sb.append("\n提示：SukiSU Nova 首页显示「未安装」= 内核侧 KSU 未装好，\n")
          .append("不影响管理器 APK 自身携带 ksud payload。\n");
        return sb.toString();
    }

    // ---------------- 写回官方 DirtyFragX ----------------
    private String buildShell() {
        String pkg = chosenPkg.replace("'", "");
        String lib = chosenLib.replace("'", "");
        StringBuilder s = new StringBuilder();
        s.append("P='").append(pkg).append("'\n");
        s.append("L='").append(lib).append("'\n");
        s.append("D=").append(PREF_PATH).append('\n');
        s.append("am force-stop ").append(DF_PKG).append(" 2>/dev/null\n");
        s.append("mkdir -p /data/user_de/0/").append(DF_PKG)
         .append("/shared_prefs\n");
        s.append("O=$(stat -c %u:%g /data/user_de/0/").append(DF_PKG)
         .append(" 2>/dev/null || echo 0:0)\n");
        s.append("{\n");
        s.append("  echo \"<?xml version='1.0' encoding='utf-8' standalone='yes' ?>\"\n");
        s.append("  echo '<map>'\n");
        s.append("  if [ -f \"$D\" ]; then\n");
        s.append("    grep -v 'name=\"su_manager\"' \"$D\" | "
                + "grep -v 'name=\"su_manager_lib\"' | "
                + "grep -v '^<?xml' | grep -v '^<map>' | grep -v '^</map>'\n");
        s.append("  fi\n");
        s.append("  echo \"<string name=\\\"su_manager\\\">$P</string>\"\n");
        s.append("  [ -n \"$L\" ] && "
                + "echo \"<string name=\\\"su_manager_lib\\\">$L</string>\"\n");
        s.append("  echo '</map>'\n");
        s.append("} > \"$D.new\"\n");
        s.append("mv \"$D.new\" \"$D\"\n");
        s.append("chown \"$O\" \"$D\" 2>/dev/null\n");
        s.append("chmod 600 \"$D\"\n");
        s.append("echo \"written: su_manager=$P su_manager_lib=$L\"\n");
        return s.toString();
    }

    private void applyToDf() {
        if (!chosenPkg.contains(".")) { toast("先填完整包名"); return; }
        final String sh = buildShell();
        toast("尝试写入…");
        new Thread(new Runnable() {
            public void run() {
                final String out = execRoot(sh);
                ui.post(new Runnable() {
                    public void run() {
                        boolean ok = out.contains("written:");
                        if (ok) {
                            toast("✓ 已写入。重新打开 DirtyFragX 看「SU 管理器」卡");
                        } else {
                            copy("su 脚本", sh);
                            toast("当前无 root，已复制 su 脚本；拿到临时 root 或 adb 后执行");
                        }
                        log = "[" + (ok ? "写入成功" : "写入失败/无 root") + "]\n"
                                + out + "\n\n--- 脚本 ---\n" + sh;
                        showResult(ok, out);
                    }
                });
            }
        }).start();
    }
    String log = "";

    private void showResult(boolean ok, String out) {
        try {
            new android.app.AlertDialog.Builder(this)
                    .setTitle(ok ? "已写入 df.root" : "未能写入")
                    .setMessage((ok
                            ? "重新打开 DirtyFragX，「SU 管理器」卡片应显示你选的管理器。\n\n"
                            : "没有 root 或 su 被拒。脚本已复制到剪贴板，"
                              + "拿到临时 root / 连电脑 adb 后执行。\n\n")
                            + clip(out, 1200))
                    .setPositiveButton("知道了", null)
                    .setNeutralButton("打开 DirtyFragX",
                            new android.content.DialogInterface.OnClickListener() {
                                public void onClick(android.content.DialogInterface d, int w) {
                                    openDf();
                                }
                            }).show();
        } catch (Throwable t) { toast("展示失败: " + t); }
    }

    private String execRoot(String cmd) {
        for (String bin : new String[]{"su", "/system/bin/su",
                "/system/xbin/su", "/data/adb/ksu/bin/su", "/sbin/su"}) {
            Process pr = null;
            try {
                pr = Runtime.getRuntime().exec(new String[]{bin, "-c", cmd});
                final StringBuilder o = new StringBuilder();
                final StringBuilder e = new StringBuilder();
                Thread t1 = new Thread(drain(pr.getInputStream(), o));
                Thread t2 = new Thread(drain(pr.getErrorStream(), e));
                t1.start(); t2.start();
                t1.join(10000); t2.join(10000);
                String out = o.toString(), err = e.toString();
                if (!err.contains("Permission denied") && !err.contains("error=13"))
                    return out + err;
            } catch (Throwable ignored) { }
            finally {
                try { if (pr != null) pr.destroy(); } catch (Throwable ignored) { }
            }
        }
        return "[SU 通道不可用] 无 root 或本包未被授权 su";
    }
    private Runnable drain(final java.io.InputStream in, final StringBuilder out) {
        return new Runnable() {
            public void run() {
                try {
                    BufferedReader r = new BufferedReader(
                            new InputStreamReader(in, "UTF-8"));
                    String l;
                    while ((l = r.readLine()) != null) out.append(l).append('\n');
                } catch (Throwable ignored) { }
            }
        };
    }
    private String clip(String s, int n) {
        if (TextUtils.isEmpty(s)) return "";
        return s.length() <= n ? s : s.substring(0, n) + "…";
    }
    private void openDf() {
        try {
            Intent it = getPackageManager().getLaunchIntentForPackage(DF_PKG);
            if (it != null) {
                it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(it);
            } else toast("未安装 DirtyFragX (df.root)");
        } catch (Throwable t) { toast("打开失败: " + t); }
    }
}
