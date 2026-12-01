# DirtyFragX · 自选管理器优化版

基于 `dugongzi/DirtyFragX` @ `342e227`（v2.1.0）的增量优化分支。
**提权链、8 个预编译 `dfroot-*.ko`、全部 jni 源码、布局、主题、设置页、
更新检查、启动器图标全部保持官方原样。**

## 这版改了什么

| 来源 | 内容 |
|---|---|
| SukiSU Nova 扫不到 | `ExploitRunner.KSUD_SKIP` 补 `libssucore.so`（避免误把 JNI 库当 ksud）；新增可选 `su_manager_lib` 指定改名后的 ksud 文件名 |
| 自选 KSU / 面具 | `MainActivity.showSuManagerPopup()` 列出全部已装应用，按 KSU 系 / 面具 / 其他分组，显示实际选中的 .so 与大小；支持自定义包名 + 自定义 ksud 库名 |
| iQOO Neo8 实机判据 | 新增 `Neo8Preflight.java`，长按「开始运行」做只读预检（vivo vermagic 缺尾串 / dfroot 已 Live / /dev/df 残留 / su 状态） |
| 日志 | `RunActivity.copyLog()` 复制日志时附带 dmesg 相关尾 |
| 公告 | 去掉第三方推广，弹窗可关闭、长按「知道了」不再显示 |
| 其它 | `KNOWN_MANAGERS` 补 MilkSU / Aisupass / SukiSU Nova 候选 |

`ExploitRunner.run()` 的 `su_manager_lib` **留空时走官方逐字节等价的原逻辑**。

## 出包

push 到 `main` 自动触发 `.github/workflows/build.yml`：

- JDK 21 + Android SDK 37 + NDK/CMake
- 直接用仓库里已提交的 8 个 `dfroot-*.ko`（不需要 DDK 容器）
- `./gradlew :app:assembleRelease`
- 产物 `DirtyFragX_优化版.apk` 上传到 Actions Artifact，**并 commit 回仓库根目录**
  （commit 带 `[skip ci]` 防止循环触发）

签名：`app/keystore.jks`，别名与密码均为 `dirtyfrag`（与官方 `build.gradle.kts` 一致）。

## 用法

1. 安装 APK（与官方同包名 `df.root`）。**本版用自己仓库的 keystore 签名，与官方 Release 签名不同，必须先卸载官方版再安装**，否则会报签名冲突。卸载会换 UID，管理器里给 `df.root` 的授权需要重新给一次（DirtyFragX 自身提权不依赖该授权）。
2. 点「SU 管理器」卡 → 在分组列表里选你的管理器，或填包名 + ksud 库名
   - SukiSU Ultra / Nova 常见：`com.sukisu.ultra` + `libBugly_Native.so`
   - 若库名每次构建随机化，用 `tools/配套工具/SU管理器自选与诊断.apk` 扫描真实文件名
3. 长按「开始运行」看运行前预检（只读，不拦截）
4. 运行后点复制日志，会带上 dmesg 相关尾

## 已知边界

- vivo / iQOO Neo8 内核要求 `5.10.246-gki-g8c3d0d7851ff … vivo aarch64`，
  仓库内置 8 个 ko 是标准 GKI `5.10.252-dirty … aarch64`，缺 `vivo` 尾串，
  `insmod` 会被拒 → 表现为 TIMEOUT。APK 层改不了，需同源内核源码重编
  `dfroot-android12-5.10.ko` 并替换。
- 仅用于自有设备；临时 Root 完整重启即失效。
