package df.root;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;

/**
 * iQOO Neo8 (V2301A / PD2301) 运行前只读预检。
 *
 * 判据全部来自本会话的实机日志，不是猜的：
 *
 *  · /proc/version: Linux version 5.10.246-gki-g8c3d0d7851ff ... clang 12.0.5
 *  · 内核要求 vermagic: 5.10.246-gki-g8c3d0d7851ff SMP preempt mod_unload
 *                       modversions vivo aarch64
 *  · 仓库内置 8 个 ko 的 vermagic: 5.10.252-dirty SMP preempt mod_unload
 *                       modversions aarch64   ← 缺 vivo 尾串
 *  · dmesg: kernelsu: version magic '...' should be '... vivo aarch64'
 *  · insmod 官方 kernelsu.ko  → Exec format error
 *  · insmod 精确 dfroot.ko    → File exists（dfroot 已在内核 Live）
 *  · /dev/neo8_kmod、perf_level 不存在属预期（自编驱动节点）
 *  · ExploitRunner.run(): /dev/df 存在时直接 "already hooked, skipping"
 *
 * 结论：本机内置 ko 被 insmod 拒绝是必然的，运行会表现为 TIMEOUT。
 * 这个类不修内核，只把「会白等 70 秒」提前说清楚，并给出可复制的诊断。
 * 全程只读，不写系统、不 insmod、不改 SELinux。
 */
public final class Neo8Preflight {

    static final String EXPECTED_KERNEL =
            "5.10.246-gki-g8c3d0d7851ff";
    static final String EXPECTED_VERMAGIC =
            "5.10.246-gki-g8c3d0d7851ff SMP preempt mod_unload modversions vivo aarch64";
    static final String BUNDLED_KO_VERMAGIC =
            "5.10.252-dirty SMP preempt mod_unload modversions aarch64";

    private static String sh(String cmd) {
        StringBuilder sb = new StringBuilder();
        Process p = null;
        try {
            p = Runtime.getRuntime().exec(new String[]{"sh", "-c", cmd});
            BufferedReader r = new BufferedReader(
                    new InputStreamReader(p.getInputStream(), "UTF-8"));
            String l;
            int n = 0;
            while ((l = r.readLine()) != null && n < 60) {
                sb.append(l).append('\n');
                n++;
            }
            try { p.waitFor(); } catch (InterruptedException ignored) { }
        } catch (Throwable t) {
            sb.append("读取失败: ").append(t).append('\n');
        } finally {
            try { if (p != null) p.destroy(); } catch (Throwable ignored) { }
        }
        return sb.toString().trim();
    }

    private static boolean exists(String p) {
        try { return new File(p).exists(); } catch (Throwable t) { return false; }
    }

    public static String run() {
        String rel = sh("uname -r");
        String ver = sh("cat /proc/version 2>&1");
        String mods = sh("cat /proc/modules 2>&1 | head -25");
        String dmesg = sh("dmesg 2>&1 | grep -iE 'version magic|insmod|dfroot|kernelsu|exec format|denied' | tail -12");
        String id = sh("id 2>&1");
        boolean devDf = exists("/dev/df");
        boolean devDfm6 = exists("/dev/dfm6");

        StringBuilder r = new StringBuilder();
        r.append("=== iQOO Neo8 运行前预检（只读）===\n\n");
        r.append("机型/固件  : V2301A / PD2301 · PD2301D_A_16.3.17.0.W10.V00L1\n");
        r.append("KMI        : android12-5.10（vendor API 12 优先于 system 16）\n");
        r.append("期望内核   : ").append(EXPECTED_KERNEL).append('\n');
        r.append("期望 vermagic: ").append(EXPECTED_VERMAGIC).append('\n');
        r.append("内置 ko    : ").append(BUNDLED_KO_VERMAGIC).append("\n\n");

        r.append("--- 实机读数 ---\n");
        r.append("uname -r   : ").append(rel).append('\n');
        r.append("/proc/version: ").append(ver.replace('\n', ' ')).append('\n');
        r.append("id         : ").append(id.replace('\n', ' ')).append('\n');
        r.append("/dev/df    : ").append(devDf ? "存在" : "不存在")
         .append("   /dev/dfm6: ").append(devDfm6 ? "存在" : "不存在").append('\n');
        r.append("/proc/modules:\n").append(mods).append("\n\n");

        r.append("--- 判定 ---\n");
        boolean vivo = ver.contains("vivo") || ver.contains("PD2301")
                || rel.contains("g8c3d0d7851ff");
        int risk = 0;
        if (vivo) {
            risk = 2;
            r.append("[高危] 本机是 vivo / iQOO Neo8 内核，vermagic 带私有 vivo 尾串。\n")
             .append("       仓库内置 8 个 ko 全是标准 GKI（5.10.252-dirty … aarch64），缺 vivo。\n")
             .append("       CONFIG_MODVERSIONS=y 时 same_magic() 只比第一个空格之后，缺 vivo 必拒；\n")
             .append("       shellcode 里 insmod 失败 → 日志表现就是 TIMEOUT。\n")
             .append("       解法：用 vivo 开源站同源内核源码 + /proc/config.gz + clang 12.0.5\n")
             .append("       r416183b 完整 make modules 重编 dfroot-android12-5.10.ko，\n")
             .append("       替换 app/src/main/jni/ko/ 下对应文件。APK 层改不了这个。\n");
        } else {
            r.append("[提示] 未识别为 vivo Neo8 精确内核；仍建议核对 ko vermagic。\n");
        }
        if (mods.contains("dfroot") && mods.contains("Live")) {
            risk = Math.max(risk, 1);
            r.append("[注意] /proc/modules 里 dfroot 已经 Live。\n")
             .append("       同名模块重复 insmod 会返回 File exists（EEXIST）。\n")
             .append("       要么先完整重启清掉临时 Root，要么别再重复加载。\n");
        }
        if (mods.contains("kernelsu") && mods.contains("Live")) {
            r.append("[注意] kernelsu 已在内核运行，临时 Root 是活的；无需再跑提权。\n");
        }
        if (devDf && !devDfm6) {
            risk = Math.max(risk, 2);
            r.append("[高危] /dev/df 残留但 /dev/dfm6 不存在 = 上次失败没重启。\n")
             .append("       ExploitRunner.run() 开头会直接 \"already hooked, skipping\"，\n")
             .append("       点运行不会真的执行 → 必须完整重启（不是软重启）后再试。\n");
        }
        if (devDf && devDfm6) {
            r.append("[正常] /dev/df + /dev/dfm6 都在 = 临时 Root 已生效。\n");
        }
        if (!id.contains("uid=0")) {
            r.append("[提示] 当前拿不到 uid=0。若已装 KernelSU 系管理器，\n")
             .append("       去「超级用户」给 df.root 授权；KSU 不自动弹授权框。\n")
             .append("       （提权前本来就没有 root，这条只是说明，不是故障。）\n");
        }

        r.append("\n--- 历史实机三条「不是故障」---\n")
         .append("· 官方 kernelsu.ko → Exec format error（vermagic 缺 vivo）\n")
         .append("· 精确 dfroot.ko   → File exists（dfroot 已 Live）\n")
         .append("· /dev/neo8_kmod、perf_level 不存在（自编驱动节点，预期）\n");
        if (!dmesg.isEmpty()) {
            r.append("\n--- dmesg 相关尾 ---\n").append(dmesg).append('\n');
        }
        r.append("\n风险等级: ").append(risk == 2 ? "高危（大概率 TIMEOUT）"
                : risk == 1 ? "需注意" : "未见明确阻断").append('\n');
        r.append("本预检不拦截运行、不写系统。点「开始运行」仍按原逻辑执行。\n");
        return r.toString();
    }
}
