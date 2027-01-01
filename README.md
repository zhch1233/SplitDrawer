# 分屏抽屉 · SplitDrawer

一款面向 **Android 12–16（API 31–36）** 的**免 Root** 多任务虚拟屏分屏抽屉、无遮挡后台挂机舱与第三方悬浮窗管理工具，基于 **Shizuku + `VirtualDisplay`（独立虚拟显示器）** 实现。

> 已在 **荣耀 MagicOS 10.0（Android 16 / 未 Root）** 真机上完成 P1–P6 全项底层探针验证。

---

## 为什么做 SplitDrawer？

针对日常使用手机多任务分屏时的 5 大高频痛点逐一提供底层解决方案：

| 常见痛点 | SplitDrawer 解决方案 |
| :--- | :--- |
| **1. 部分应用禁止分屏** | 自动启用强制可调整大小/自由窗口系统开关，并通过 Shizuku 将目标应用直接启动到独立 `VirtualDisplay` 中，绕过常规分屏限制。 |
| **2. 无法同时分屏多个任务** | 为每个托管应用分配独立虚拟屏实例，统一由侧边抽屉任务池管理，突破系统双分屏/小窗数量上限。 |
| **3. 挂久了后台假死（不点就不动）** | ① 收进抽屉时自动热切换至离屏 `ImageReader` 画布持续消费帧，防止 RenderThread 阻塞；<br>② 支持按应用配置**定向 `displayId` 静默触控/微滑心跳**，完全不抢主屏焦点；<br>③ 自动设置 `Standby Bucket = active` 对抗后台冻结，并内置 **OLED 纯黑省电挂机罩**。 |
| **4. 必须挂着 B 应用，但分屏遮挡视野** | 支持**三态无缝切换**：`展开操控` ⇄ `悬浮小窗` ⇄ `收入抽屉纯后台挂机`。收起后主屏 100% 干净无遮挡，随时从边缘侧滑拉出查看实时预览。 |
| **5. 第三方悬浮窗杂乱无章** | 所有托管任务统一收纳于侧边抽屉；同时内置**「清净模式」总闸**，可通过 Shizuku `AppOps` 一键临时屏蔽勾选的第三方悬浮窗，关闭时仅精准恢复原先被屏蔽的应用。 |

---

## 界面预览

### 实机主界面与核心交互总览

<table>
  <tr>
    <td align="center" width="32%">
      <img src="docs/screenshots/preview-dashboard.png" alt="分屏抽屉概览页实机截图" width="260" />
      <br />
      <sub><b>概览页（Android 16 真机实拍）</b><br/>Shizuku 连接状态、侧边抽屉总开关与把手调节</sub>
    </td>
    <td align="center" width="68%">
      <img src="docs/screenshots/preview-showcase.svg" alt="分屏抽屉三态交互与 Android 16 探针总览" width="100%" />
      <br />
      <sub><b>核心交互蓝图 &amp; Android 16 P1–P6 真机实测总览</b><br/>侧边抽屉实时预览 · 独立虚拟屏窗口与防误退重载 · 六项底层探针全通</sub>
    </td>
  </tr>
</table>

---

## 核心功能亮点

- **统一侧边抽屉（Side Drawer）**：贴边隐形触发把手（可自定义左右侧、高度位置与透明度），点击或向内轻滑拉出抽屉，实时预览所有运行中的虚拟屏任务卡片。
- **三态无缝切换**：
  - **展开操控**：大窗悬浮交互，支持直接触摸滑动（独立单线程 FIFO 事件路由，不乱序）、返回键、快捷中英文输入条（中文自动走剪贴板 + `KEYCODE_PASTE` 直达目标虚拟屏）、可视化保活选点与一键「重载」。
  - **轻量悬浮小窗**：自由拖拽与右下角缩放，适合边看直播/视频边刷主屏。
  - **抽屉后台挂机**：主屏零遮挡，虚拟屏无缝切至离屏 `Surface` 持续运行。
- **防误退空屏自动恢复**：在虚拟屏根页面按返回导致应用退出时，自动检测空屏并弹出「重新打开应用 / 关闭虚拟屏」恢复层，避免黑屏困惑。
- **多任务组合预设**：自由编排多个应用（例如「视频小窗 + 刷任务后台挂机」），一键批量就位。
- **防假死心跳引擎 & OLED 纯黑挂机罩**：自定义心跳间隔、静默轻触/微幅轻滑、安全像素抖动；支持全屏纯黑低亮防误触挂机（双击解锁）。
- **第三方悬浮窗「清净模式」**：自动扫描申请了 `SYSTEM_ALERT_WINDOW` 权限的应用，一键屏蔽干扰悬浮窗并安全差量恢复。
- **内置 P1–P6 兼容性探针**：一键测试本机 ROM 对虚拟屏创建、应用拉起与渲染、定向触控注入、Surface 热切换、强制分屏开关、双屏并发与 AppOps 的兼容度。
- **GitHub 版本检查与应用内更新**：启动时静默检查（或随时在「概览」页/顶栏手动点「检查更新」），发现新版后展示更新日志，由你自主选择「立即下载安装（带实时进度条）」、「浏览器打开」或「暂不更新 / 忽略此版本」。

---

## 技术架构

```mermaid
flowchart TB
    subgraph App["主应用进程 (Kotlin + Jetpack Compose + WindowManager Overlay)"]
        UI["主界面 (概览 / 组合 / 保活 / 清净 / 探针)"]
        Overlay["DrawerOverlayService\n(边缘把手 / 侧边抽屉 / 悬浮窗 / OLED黑屏罩)"]
        Sink["OffscreenSurfaceSink\n(ImageReader 离屏帧消费保活)"]
        Mgr["VirtualTaskManager\n(任务池 / FIFO 触控队列 / 心跳调度)"]
    end

    subgraph Shizuku["Shizuku UserService 特权进程 (shell UID 2000)"]
        VD["VirtualDisplayBridge\n(Android 12–16 反射 + 4级 Flag 回退)"]
        IN["InputInjectionBridge\n(InputManagerGlobal + setDisplayId)"]
        SYS["系统策略控制\n(am start --display / appops / standby-bucket)"]
    end

    UI --> Mgr
    Overlay --> Mgr
    Sink <--> Mgr
    Mgr <-->|"纯 Kotlin Binder IPC"| Shizuku
```

---

## 快速上手

### 环境要求
- **Android 12 及以上**（项目基于 `compileSdk = 36` / `targetSdk = 36` 构建，完整适配 Android 16）。
- 安装并启动 **[Shizuku](https://shizuku.rikka.app/)**（支持 Android 11+ 无线调试或 USB ADB 激活，**无需 Root**）。
- 授予本应用 **悬浮窗权限**（显示在其他应用上层）与建议开启 **电池优化白名单**。

### 使用步骤
1. 安装并启动 **Shizuku**。
2. 安装 **SplitDrawer**，在「概览」页点击 **「授权 / 连接 Shizuku」** 并允许授权。
3. 打开 **「侧边分屏抽屉服务」** 开关，边缘出现隐形触发把手。
4. 先到「探针」页点击 **「运行全部探针 (P1-P6)」** 检查本机系统兼容情况，随后即可在「概览」或侧边抽屉中启动任意应用。

---

## 从源码编译

- 环境要求：JDK 17、Android SDK Platform 36、Build-Tools 36.0.0。

```bash
# 运行单元测试并构建 Debug APK
./gradlew testDebugUnitTest assembleDebug
```

Windows PowerShell 下构建：

```powershell
.\gradlew.bat testDebugUnitTest assembleDebug
```

编译产物位于 `app/build/outputs/apk/debug/app-debug.apk`。

---

## 兼容性与注意事项

- **强安全/风控类应用**：极少数带 `FLAG_SECURE` 标志或检测虚拟显示的银行类、强反作弊大型网游可能会黑屏或拒绝在虚拟屏中运行，建议优先用于视频/直播、社交/文档及常规任务类应用。
- **国产定制 ROM 后台策略**：建议在系统设置（如荣耀「应用启动管理」）中将 **SplitDrawer** 与常挂目标应用设为「手动管理」并允许后台活动，以获得最稳的长时挂机体验。
- **隐私与开源安全**：本项目全部逻辑均在本地设备运行，无任何云端上报或数据收集。
