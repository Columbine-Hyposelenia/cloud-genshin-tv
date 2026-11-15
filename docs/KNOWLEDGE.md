# 云·原神 TV — 知识库与上下文手册

> 用途：即使对话上下文完全丢失，仅凭本仓库（本文件 + 源码 + git 历史）即可完整恢复任务背景、当前可用状态、历史排查经验、构建/分发方式，并继续推进。
> 阅读顺序：本文档 → `app/src/main` 源码 → git log。
> 标注约定：【当前】= 现行稳定实现；【历史】= 排查经验，问题已解决；【确认】= 有源码或实测支撑。

---

## 1. 项目概述与当前状态

在老旧 Amlogic T968 安卓电视盒子（Android 5.1.1 / API 22 / 32 位）上，用 **GeckoView 144** 自建浏览器壳应用（包名 `com.cloudgenshin.tv`），启动即加载 `https://ys.mihoyo.com/cloud/`，在电视上玩云·原神 PC 端。画面以低时延 H.264 视频流下发。

### 1.1 当前版本线

- 当前版本：**v1.0.6 / versionCode 7**（HEAD `f2f6954`）
- 历史提交线（master，从旧到新）：菜单收敛 → 光标顶层表面 → 实体键鼠直通初版 → 键鼠设备都直通/F2 放行 → 实体键鼠默认关/开后 F1/F2 全放行 → 清理日志诊断套件 + 强制 H.264。
- 版本号仅作"是否装到新版"的判据，菜单标题旁有 `v版本名` 徽标。

### 1.2 状态总览

| 事项 | 状态 | 位置 |
| :-- | :-- | :-- |
| 画面极暗 | **已解决** | 窗口半透明 + HoleSurfaceView 持续打孔，见第 6 节 |
| 左上角白色横条 | 不影响观看 | 是外部纹理切片，真画面在其下层全屏显示 |
| 虚拟鼠标光标 | **已修复** | CursorSurfaceView 顶层表面绘制，不再被透明孔裁掉 |
| 实体键盘/鼠标 | **已支持** | 菜单"实体键鼠"开关，开后所有键直通网页 |
| 遥控器操作 | **保留** | D-pad 驱动虚拟光标、确认=左键、返回=冲刺/后退 |
| 居中弹窗挡屏 | 已移除 | 状态仅通过菜单行文字反馈 |
| F1/F3/F5/F7 等系统快捷键 | **ROM 级，应用层拦不住** | 见第 9 节 |
| WIN 键（=HOME）杀进程 | 已知、未修 | 见第 9 节 |

### 1.3 标准使用流程（当前）

1. 打开应用，自动加载网页并排队。
2. 进游戏后，工具菜单 → "底层画面"切到 **透明**，画面立即正常亮度，无需重启/排队。
3. 接了实体键鼠：菜单 → "实体键鼠"切到 **开（纯PC）**，之后键盘鼠标所有按键（含 F1/F2、中键）全部按网页原样生效；遥控器随时可用来再切回。
4. 只用遥控器：菜单 → "游戏模式"开，方向键转视角、确认=普攻、返回=冲刺。

---

## 2. 设备事实

| 项 | 值 |
| :-- | :-- |
| 板型 | Amlogic T968 / p331 / "AOSP on p331" |
| Android | 5.1.1，API 22，kernel 3.14.29 |
| ABI | armeabi-v7a（32 位） |
| 显示 | 1920×1080@60 |
| 内存 | total 约 1.2 GB，available 约 200 MB，极易被 lowmemorykiller 杀 |
| GPU | Mali-T830，GLES 3.1，`GL_OES_EGL_image_external=true`，essl3=false（不支持 WebGL2） |
| H.264 硬解 | `OMX.amlogic.avc.decoder.awesome` |
| 关键系统属性 | `media.decoder.vfm.defmap=decoder ppmgr deinterlace amvideo`（amvideo 硬件视频平面） |
| logcat | `persist.sys.logd.level=S`，全部 ring buffer 为 0，**不可用** |

屏幕本身有老化色带，截图时忽略。

---

## 3. 仓库结构

- `app/src/main/java/com/cloudgenshin/tv/`
  - `MainActivity.java` — GeckoRuntime/GeckoView/会话、工具菜单 Host、`restartApp`、窗口透明切换。
  - `DisplayFix.java` — 内置扩展注册与 native 端口；只负责 revealMode（遮蔽/透明）广播。
  - `HoleSurfaceView.java` — 全屏透明打孔 SurfaceView（透明模式 VISIBLE，遮蔽 GONE）。
  - `CursorSurfaceView.java` — 顶层（`setZOrderOnTop`）32dp 光标表面，透明模式下不被打孔。
  - `VirtualMouse.java` — 遥控器驱动的虚拟鼠标；实体键盘首次敲击后自动 hide/stop。
  - `KeyboardRouter.java` — 按键路由，见第 7 节。
  - `ToolsMenu.java` — 工具菜单 Dialog（标题+版本徽标、画面分组、操作分组）。
  - `EnginePrefs.java` — 写 `engine_config.yaml`（prefs，无 env）。
- `app/src/main/assets/displayfix/` — `manifest.json` + `background.js`（无 content.js）。
- `installer/` — 安装器模块。
- `dist/cloud-genshin.apk` — 主程序产物；`dist/cloud-genshin-installer.apk` — 安装器。

**已删除（v1.0.6）**：`AppLog.java`、`LogServer.java`、`Diag.java`、`DeviceInfo.java`、`GpuInfo.java`、`EnvTool.java`、`ReportScreen.java`、`EngineMode.java`、`DecoderMode.java`、`content.js`。git 历史可查。

---

## 4. 构建、签名、分发

### 构建

```
export JAVA_HOME=…/jdk-17
export ANDROID_HOME=…/android-sdk
…/gradle-8.11.1/bin/gradle :app:assembleRelease --no-daemon
cp app/build/outputs/apk/release/app-release.apk dist/cloud-genshin.apk
```

### 签名验证

```
…/android-sdk/build-tools/35.0.0/apksigner verify dist/cloud-genshin.apk
```

META-INF warning 可忽略，exit=0 即通过。

### 通道（安装器板端测速择优）

【当前】5 个通道，顺序仅兜底：
1. `https://edgeone.gh-proxy.com/` + RAW
2. `https://gh-proxy.com/` + RAW
3. `https://ghfast.top/` + RAW
4. `https://gh.nxnow.top/` + RAW
5. RAW 官方 `https://raw.githubusercontent.com/Columbine-Hyposelenia/cloud-genshin-tv/master/dist/cloud-genshin.apk`

已剔除：`cdn.gh-proxy.com`、`ghproxy.net`、`cors.isteed.cc`、`gh.ddlc.top`。
下载策略：板端 512 KB Range 测速择优 + 4 段并发 + 完整性校验。当前用户暂不换新版安装器。

### 推送（单次，勿反复）

```
git -c http.extraheader="Authorization: Basic $(printf 'x-access-token:%s' <TOKEN> | base64 -w0)" push origin master
```

---

## 5. 工具菜单（当前完整条目）

- 标题行：**工具** + `v版本名` 小字徽标。
- **画面（游戏中即时生效）**
  - 底层画面：遮蔽 / 透明（循环，见第 6 节）
  - 游戏模式：关 / 开（遥控器用，见第 7 节）
  - 实体键鼠：关（默认）/ 开（纯PC）（见第 7 节）
- **操作**
  - 重新加载页面
  - 清理缓存并重新加载
  - 重启应用
  - 退出应用

菜单按 BACK/MENU/ESCAPE 关闭。

**已删除的菜单项**：渲染后端（Texture/Surface）、图形模式、亮度补偿 5 档、画面缩放、重挂视频流、替换视频元素、视频层移出/缩角落/隐藏、硬解开关、诊断报告、日志服务、详细日志、清空日志、导出入口。

---

## 6. 画面问题：根因与最终方案

### 6.1 根因【确认】

- 硬解码器把完整帧送到 Amlogic 专用硬件视频平面 `amvideo`，该平面全屏显示真画面。
- Gecko 走 GPU 外部纹理（SurfaceTexture）路径，在 Mali-T830 老驱动上只采样到顶部一条切片（左上角横条），其余为黑。
- Gecko 所在 OSD 平面（含横条+黑页面）盖在 amvideo 平面上，把真画面压暗。
- 重启/闪退瞬间 GUI 平面先移除、amvideo 平面未关，所以画面短暂正常——这解释了历史现象。

### 6.2 最终方案（两部分，缺一不可）

1. **窗口半透明**：透明模式下 root/GeckoView 背景切 TRANSPARENT、窗口格式 `PixelFormat.TRANSLUCENT`；扩展 `background.js` 给主 `<video>` 设 `opacity:0` 并注入 `html,body,body *{background:transparent !important;}`。
2. **HoleSurfaceView 持续打孔**：全屏 `PixelFormat.TRANSLUCENT` SurfaceView，`gatherTransparentRegion` 持续打全屏透明孔，自身 `lockCanvas`+CLEAR 成全透明。SurfaceFlinger 每帧维护孔，amvideo 平面持续透出。

### 6.3 扩展注入机制

- `DisplayFix` 通过 native 端口向 `background.js` 广播 `revealMode`（0=遮蔽 / 1=透明）。
- `background.js` 收到后用 `browser.tabs.executeScript` 把 `pageApply(revealMode)` 注入所有 frame。
- 兜底：每 1.5 秒重注入一次（防止游戏中 video 元素被网页重建后丢失 opacity=0）；页面 `tabs.onUpdated complete` 时也重注入。开销可忽略。
- 透明模式新建 video 会被 1.5 秒轮询补 opacity=0；这是刻意保留的兜底，不要为"优雅"改写成 MutationObserver（用户已明确不动）。

### 6.4 光标修复

透明模式下 HoleSurfaceView 的打孔会把窗口内任何 View（包括原 ImageView 光标）一并擦除。已改为 `CursorSurfaceView`（`setZOrderOnTop(true)`）独立表面绘制 32dp 光标，虚拟鼠标移动时可见，空闲 3 秒自动隐藏。

### 6.5 历史排查经验（结论已收敛）

- 横条不是"整帧被压到角落"，放大横条只会得到破坏的几何，**不要**走这条路。
- 纯 CSS（移出/缩角/display:none）无法稳定显画面，必须靠窗口 relayout 打孔。
- SurfaceView 后端在本机（API 22）`getSurfaceControl()` 返回 null、首帧不到、`coverUntilFirstPaint` 永遮；且独立 SurfaceView 无法配合打孔。**固定 TextureView，不要再切**。
- `gfx.webrender.compositor` 在 Android 上默认 false（空操作）；`gfx.webrender.software=true` 是纯劣化；软件解码只覆盖 VP8/VP9/AV1，H.264 靠平台解码器，关硬解=无画面。

---

## 7. 输入架构

### 7.1 KeyboardRouter 规则（当前）

- 入口：`MainActivity.dispatchKeyEvent` → `route(event)`。
- **F1**：仅非"实体键鼠"设备消费（打开工具菜单）。
- **F2**：仅非"实体键鼠"设备消费（切游戏模式）。
- **实体键鼠设备判定**：`InputDevice.getSources() & (SOURCE_KEYBOARD | SOURCE_MOUSE) != 0`。
- **"实体键鼠：开"时**：上述设备的**所有按键**（含 F1/F2、鼠标中键、侧键）一律 `return false` 直通行给 GeckoView/网页，我们一个不拦。遥控器不受影响。
- **"实体键鼠：关"（默认）时**：
  - 已识别键盘设备：游戏模式开时方向键→虚拟鼠标、L→普攻；否则直通。
  - 遥控器设备：方向键→虚拟鼠标移动、DPAD_CENTER/ENTER→左键、BACK（游戏模式=右键冲刺，否则=后退）、MENU/SETTINGS/INFO→工具菜单；未知键吃掉。
  - 系统键（HOME/POWER/VOLUME/TV_INPUT/STB_*）放行。

### 7.2 遥控器/虚拟鼠标

- `VirtualMouse` 注入 `SOURCE_MOUSE` 的 MotionEvent：hover=HOVER_MOVE、左/右键=ACTION_DOWN/UP + BUTTON_PRIMARY/SECONDARY。
- 游戏模式=相对模式：方向键固定速度转视角、指针回绕；关=绝对指针。
- 实体键鼠设备首次敲击任意字母/数字键时，`registerKeyboard` 自动 `stopAll()+hide()` 虚拟光标。

### 7.3 已知 ROM 行为（应用层无法拦截）【确认】

- F1/F2/F3/F5/F7 等 F 键同时触发 ROM 全局动作（F1 系统界面、F2 设置、F3 信源、F5 系统浏览器、F7 我的应用）。**我们已经 `return true` 吃掉 F1，但系统动作照样弹**——证明这是 ROM 框架级快捷键，应用拦不住。
- **WIN 键 = KEYCODE_HOME**：回桌面后，lowmemorykiller 会把我们进程杀掉（内存只有约 200 MB 可用），再回来就是冷启动、云会话断开要重新排队。用户已知晓，自行避开 WIN 键。
- 曾考虑加前台服务防被杀，用户暂缓。

---

## 8. GeckoView 关键偏好（EnginePrefs）

- 开启：H.264 硬解三件套（`media.webrtc.hw.h264.enabled`、`media.hardware-video-decoding.enabled`、`media.navigator.mediadatadecoder_h264_enabled`）、autoplay、peerconnection h264、WebGL。
- 关闭：`media.peerconnection.video.vp9_enabled=false`（v1.0.6 起，强制只走 H.264 硬解，防止回退软解 VP9 卡顿）。
- 保持现状不要动：`webgl.enable-webgl2`（设备不支持但开着无害）、`webFontsEnabled`、`aboutConfigEnabled`、`gfx.color_management.mode=2`。
- `consoleOutput/debugLogging` 写死 false（verbose 开关已随诊断套件删除）。

---

## 9. 已验证的死路（勿重复）

- logcat 不可用（`persist.sys.logd.level=S`）。
- `engine_config.yaml` 的 env 不被 GeckoView 解析，只有 prefs 生效。
- EnvTool 反射改 MOZ_LOG 在 Android 5.1 失败。
- 移除 GeckoView 会卡顿闪退。
- CSS brightness/transform 只作用于横条。
- IjkPlayer 接不了 WebRTC。
- SurfaceView 后端本机不渲染，固定 TextureView。
- ROM 全局 F 键（F1/F2/F3/F5/F7/WIN）应用层拦不住；不要试图通过消费按键阻止它们。
- 诊断/日志套件已删除，需要时重新加回，不要从 git 历史之外的地方找代码。

---

## 10. 工作方式与用户约束

- 中文回复，不用 emoji。
- 结论必须有代码或实测支撑；改动前先说明方案、经用户同意再动手。
- 不更新文档直到最终收尾（本文件为最近一次批量同步）。
- 新代码不写中文注释；不做未产生收益的投机优化；能用就别动。
- 版本号顺延（versionCode +1、versionName +0.0.1）作为"是否装到新版"的判据。
- 每次发包：构建→apksigner 验证→提交 dist/cloud-genshin.apk→单次推送 master→交付链接。
- GitHub token 由用户在会话中提供，不写入仓库。

---

## 11. 参考资料

- AOSP Android TV 图形架构：https://source.android.google.cn/docs/core/graphics/arch-tv
- AOSP Multimedia tunneling：https://source.android.google.cn/docs/devices/tv/multimedia-tunneling
- Kodi 论坛 AMLogic 硬解黑屏：https://forum.kodi.tv/showthread.php?pid=1654729
- dev.to Cinebox（SurfaceView 透明区/gatherTransparentRegion）：https://dev.to/serbyte/integrating-mpv-video-player-into-rust-based-cinebox-gui-for-cross-platform-4k-hdr-support-ic6
- 博客园 电视硬解独立通道/HWC：https://www.cnblogs.com/ckds/articles/19978976
- Linux Kernel Amlogic Meson VPU：https://www.kernel.org/doc/html/v6.14-rc1/_sources/gpu/meson.rst.txt
