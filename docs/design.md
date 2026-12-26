# LocalAiNotif For HyperOS 现行架构设计

> 对应代码版本：**2.8.5-privacy-beta1**（`versionCode = 73`，`minSdkVersion = 34`，`targetSdkVersion = 36`，`libxposed` API 102）
> 实测环境：**HyperOS 4 / Android 17**（主力机型小米 15 `SM8750` Hexagon `v79`；另实测小米 14 `SM8650` Hexagon `v75`、小米 15S Pro `dijun` 玄戒 O1 端侧 F1、小米 18 Pro `hongkong` `SM8950` 高通 QNN 系统 MiMo）

本文档记录模块当前的进程拓扑、全作用域 Hook 符号清单、跨进程 IPC 协议、双推理后端（MNN 本地模型与玄戒/小米 18 系列小米系统模型）以及五大通知智能功能的实现契约。

---

## 1. 总体架构与进程边界

模块以纯 **Java 17 + Android Framework 原生 View API + C++17 JNI（MNN-LLM）** 实现（无 Gradle / Kotlin / AndroidX），将控制调度、UI 渲染与模型推理隔离在不同进程中：

```mermaid
flowchart LR
    subgraph SYS ["system_server (LSPosed Hook)"]
        MM["ModuleMain"] --> NS["NotificationSummaries / SummaryScheduler"]
        NS --> PG["PriorityGroups / PriorityNotification"]
        NS --> RC["ReduceInterruptionsController / ReduceNotificationSounds"]
    end

    subgraph SUI ["com.android.systemui (LSPosed Hook)"]
        GT["SystemUiGroupText"]
        NR["SystemUiNotificationRecap"]
        PS["SystemUiPrioritySection + PrioritySectionFrame + PriorityShadeRevealAnimator"]
        PM["SystemUiPromotions"]
        RI["SystemUiReduceInterruptions + KeyguardZenRow + LockIslandPlacement + SystemUiVolumeReduce"]
        IS["SystemUiReduceIsland"]
    end

    subgraph INF ["模块 :inference 独立进程"]
        IP["InferenceProvider + ModelKeepAliveService"]
        MNN["LlmEngine -> JNI -> MNN-LLM (Hexagon NPU / Vulkan / CPU)"]
        MB["MiMoBroker (SQLite WAL)"]
        IP --> MNN
        IP --> MB
    end

    subgraph AI ["com.xiaomi.aiservice (玄戒 / 小米 18 系列可选 Hook)"]
        MW["MiMoWorker (主进程 -> LLMKit)"]
        F1["F1CreationHook (:creation 进程 -> CreationPlugin)"]
        MW --> F1
    end

    subgraph APP ["模块主进程 / 设置 / 通知管理"]
        UI["MainActivity / SummarySettingsActivity / ModelDownloadActivity / AboutActivity"]
        SET["com.android.settings (SettingsEntryHook)"]
        MIUI["com.miui.notification (SystemUtils 虚拟启用)"]
    end

    NS -->|"ContentResolver.call (带重试/重启保护)"| IP
    MB <-->|"claim / renew / complete / CONTROL_URI"| MW
    UI -->|"ContentResolver.call"| IP
    SET -->|"get_config"| IP
    NS -->|"notifyPostedLocked / extras 标记"| SUI
```

### 进程职责划分
- **`system_server`**：仅执行通知事件监听、批量调度、分组/VIP/推广/减少干扰状态管理与写回，**不加载任何模型权重**。
- **模块 `:inference` 进程**（`InferenceProvider` + `ModelKeepAliveService`）：持有配置存储（`localai_notif_prefs`）、MNN 原生推理引擎与 `MiMoBroker` SQLite 持久化队列，跨进程隔离 OOM 与原生崩溃。
- **`com.android.systemui`**：负责摘要/概括流光排版、重要通知连续合卡与解锁分层入场、「推广通知」原生折叠页、减少干扰锁屏标识/超级岛/音量面板第三行/状态栏图标过滤，以及 HyperMusicCover 联用避让。
- **`com.miui.notification`**：内存中虚拟启用系统 AI 通知状态并阻断小米云端下载弹窗，不写系统数据库。
- **`com.android.settings`**：开启原生 AI 通知入口支持，按开关状态动态注入「通知与状态栏 › 端侧AI通知总结」设置项。
- **`com.xiaomi.aiservice`**（仅玄戒芯片或小米 18 系列设备选用「小米系统模型」时生效）：主进程运行 `MiMoWorker`，`dijun` 设备的 `:creation` 进程加载 `F1CreationHook`。
- **模块主进程**：运行全部 HyperOS 4 风格设置页、模型下载前台服务（`ModelDownloadService`）与控制中心磁贴（`ReduceInterruptionsTileService`），配置读写全部经 `ContentResolver.call` 与 `:inference` 通信。

---

## 2. 全作用域 Hook 符号清单（6 项静态作用域）

静态作用域定义见 `META-INF/xposed/scope.list`；`META-INF/xposed/module.prop` 声明 `minApiVersion=102`、`staticScope=true`、`exceptionMode=protective`。

### 2.1 `system`（`system_server`）

| 所属类 | 目标类与符号 | 作用 |
|---|---|---|
| `ModuleMain` | `HyperNotificationManagerService.isHighPowerDevices()` | 返回 `true`，解锁 HyperOS 原生 AI 通知通道 |
| `ModuleMain` | `HyperNotificationManagerService.init(Context)` | 仅在内存中置 `mNotificationEnabled = true`（不落盘 `ai_notification_setting`），注册日志转储接收器并启动 `NotificationSummaries` |
| `ModuleMain` | `HyperNotificationManagerService.updateNotificationInternal(NotificationRecord, boolean)`、`NotificationManagerServiceImpl.replaceNotification(NotificationRecord, boolean)` | 返回 `null`，抑制小米原厂 AI 队列并发干预 |
| `ModuleMain` | `NotificationManagerService.onStart()` | 捕获 NMS 实例（反射读取 `mContext`） |
| `ModuleMain` | `NotificationManagerService$NotificationListeners`：`notifyPostedLocked`、`prepareNotifyPostedLocked`、`notifyRemovedLocked`、`notifyRankingUpdateLocked` | 触发 `NotificationSummaries.refresh()`（跳过 `PriorityNotification.isPublishing` 自重入） |
| `ModuleMain` | `HyperNotificationManagerService$1.onReceive`、`WorkerHandler.handleMessage` | 拦截息屏/解锁/原厂闹钟并统一导向 `refreshSummaries()` |
| `PriorityGroups` | `NotificationRecord.setOverrideGroupKey(String)`；`NMS.createAutoGroupSummary` / `convertSummaryToNotificationLocked` / `removeAppSummaryLocked`；`GroupHelper.onNotificationPosted` / `onNotificationPostedWithDelay` / `onGroupedNotificationRemovedWithDelay` / `getSparseGroups` | 保护合成重要通知分组头（`SUMMARY_ID = 0x4c414e03`）与受管 VIP 子项，防止被 Android 17 稀疏分组延迟清理 |
| `ReduceInterruptionsController` | `ZenModeStubImpl.shouldInterceptWhenUnLocked`；`ZenModeHelper.shouldIntercept` / `dispatchOnZenModeChanged` / `applyRestrictions`；`ZenModeExtractor.process`；`ZenModeHelperInjector.applyMiuiRestrictions`；`NMSImpl.isSilenceMode`；`NotificationAttentionHelper.shouldMuteNotificationLocked`；`AudioService.isStreamAffectedByCurrentZen` | 基于 `ZenMode` 实现减少干扰：保留通知列表可见（剔除 `NOTIFICATION_LIST` 抑制位）、VIP 单次 6s 穿透补发、独立锁屏生效控制、保留应用内与系统音效 |
| `ReduceNotificationSounds` | `NotificationAttentionHelper.buzzBeepBlinkLocked` / `playSound` / `playInCallNotification` | 在「保留应用内声音和系统音效」开启时拦截未分类普通通知响铃，确认 VIP 后通过 `buzzBeepBlinkForNotification` 补发原渠道提示音 |

> 反射依赖字段：`NMS.{mNotificationLock, mNotificationList, mNotificationsByKey, mListeners, mGroupHelper, mEnqueuedNotifications, mZenModeHelper}`；原生 MIUI 勿扰联动调用 `MiuiSettings$SoundMode.setZenModeOn`、`ZenModeHelper.setManualZenMode`、`ExtraNotificationManager.getRemainTime`。

### 2.2 `com.miui.notification`

- `ModuleMain.hookMiuiNotification` 拦截 `miui.notification.common.util.SystemUtils`：
  - `getModelStatus(String, Context)` → `true`
  - `isMiAccountLogin(Context)` → `true`
  - `checkAndDownloadModel(String, String, String, int, boolean, Context)` → `null`（屏蔽云端下载）
  - `isAiNotificationSettingOn(Context)` → `true`（内存虚拟开启）
  - `updateAiNotificationSetting(Context, int)` → `null`（不改写系统设置）

### 2.3 `com.android.settings`

- `ModuleMain.hookSettings`：`NotificationStatusBarSettings.getAIPreSettings()` → `true`。
- `SettingsEntryHook`：`NotificationStatusBarSettings.onCreate(Bundle)` / `onResume()` — 后台读取 `get_config`，当 `show_in_system_settings = true` 时将 `"dynamic_island"` 与注入项 `"localai_notif_settings_entry"`（`"端侧AI通知总结"`）编入无高度 `PreferenceCategory`（`miuix_preference_category_layout_empty`），点击以 `EXTRA_FROM_SYSTEM_SETTINGS = true` 启动 `MainActivity`。

### 2.4 `io.github.an8andex.hyperdigest`（自检作用域）

- `ModuleMain.hookSelfStatus` 反射调用 `ModuleStatus.markActivated(frameworkName, frameworkVersion, apiVersion)`，配合 `system_server` 上报的 `report_hook_active` 在「关于」页双轨核验激活与版本一致性。

### 2.5 `com.android.systemui`

| 模块 | 核心 Hook 点 | 职责 |
|---|---|---|
| `SystemUiGroupText` | `HybridNotificationView.bind`；`NotificationChildrenContainer.{onMeasure, onLayout, updateState, onNotificationUpdated, updateChildrenAppearance, removeNotification, onConfigurationChanged, getIntrinsicHeight, getCollapsedHeight*}`；`ExpandableNotificationRow.*` | 折叠组 `NebulaSummaryView` 覆盖层（上限 4 行自适应高度）。展开、收起和拖拽时显示原生视图，收起稳定后用 150ms 从原文淡入已有摘要，绘制前同步两层透明度。 |
| `SystemUiNotificationRecap` | `ExpandableNotificationRow.{onNotificationUpdated, setHideSensitive, setHeadsUp, setUserExpanded, onConfigurationChanged}` | 单条长通知内联单星芒微标与 4 阶段动效，严格维持原生高度，横幅/展开/锁屏隐私态显示原文 |
| `SystemUiPrioritySection` + `PrioritySectionFrame` + `PriorityShadeRevealAnimator` | `ShadeListBuilder.setSectioners` / `filterNotifs`；`RankingCoordinator$1`；`NodeSpecBuilder.buildNodeSpec`；`MiuiNotifCoordinator`；`BundleCoordinator$bundler$1`；`NotificationStackScrollLayout.{dispatchDraw, drawChild, dispatchTouchEvent}`；`VisualStabilityCoordinator$2`；`StackScrollAlgorithm` / `NotificationBackgroundView*` / `MiGlassCompat` / `ExpandableOutlineView` / `NotificationStackingInteractor`；`MiuiPanelAnimValueObjectImpl` / `NotificationPanelExpandController` | 独立置顶「重要通知」分区、连续合卡 + 共享 7 叶丝带底栏 + AGSL 外沿流光、`ViewTreeObserver.OnPreDrawListener` 帧同步、解锁下拉普通通知分层入场动画 |
| `SystemUiPromotions` | `FoldNotifControllerImpl`；`NotificationClicker.onClick`；`FoldNotifManagerImpl.setShowingFold`；`FoldNotificationHeaderController.{updateAppearance, $start$1.onClick}`；`FoldCoordinator$foldFilter$1`；`KeyguardCoordinator$notifFilter$1`；`ShadeListBuilder.filterNotifs` | 锁屏隐藏广告、解锁态底部原生「推广通知」入口与折叠页、右上角齿轮直达模块噪音过滤设置 |
| `SystemUiReduceInterruptions` + `KeyguardZenRow` + `LockIslandPlacement` + `LockscreenRevealGesture` + `HyperMusicCoverDate` + `SystemUiNotificationIcons` | `QuietModeTile.{handleUpdateState, handleClick}`；`MiuiStatusIconContainer.addIgnoredSlots`；`MiuiPhoneStatusBarView` / `MiuiKeyguardStatusBarView.onFinishInflate`；`StatusBarIconView.getIcon`；`ZenModeControllerExtKt.isZenModeOn`；`VisualInterruptionDecisionProviderImplInjector.shouldPeek`；`PeekDndSuppressor` / `PulseEffectSuppressor`；`HeadsUpCoordinator$mNotifCollectionListener$1`；`NotificationNumStateViewBinder` / `NotificationNumStateView.onMeasure` / `NumStateViewAnimateExt`；`NotificationShadeWindowView.dispatchTouchEvent`；`RenderNotificationListInteractor` / `NotificationIconsInteractor.filteredNotifSet$default` | 控制中心互斥、状态栏 7 叶丝带图标与左侧放行过滤（锁屏无条件隐藏 `zen` 槽）、锁屏 `减少干扰｜N个通知` 标识与点击/上滑双展开、锁屏超级岛几何避让（含原生计数行上移）、HyperMusicCover 锁屏日期勿扰月牙隐藏 |
| `SystemUiVolumeReduce` | `PluginInstance$PluginFactory.createPluginContext`（`miui.systemui.plugin`）；`LayoutInflater.inflate`；插件内 `MiuiRingerModeLayout` / `TimerItem` / `VolumeExpandCollapsedAnimator` / `VolumeShowHideAnimator*` / `MiuiVolumeDialogMotion` / `MiuiVolumeDialogRes` / `VolumePanelViewController` | 音量面板第三行「减少干扰」开关与原生滑动定时条，屏蔽切换期间系统原生勿扰提示 |
| `SystemUiReduceIsland` | `DynamicIslandPluginController.getContent*`；`miui.systemui.plugin` 内 `DynamicIslandUtils`、`LightBgShader.updateShader`、`IslandRightTextViewHolder`、`IslandTextViewHolder` | 小米超级岛专属流光卡片（`3500ms` 展示），动态注入超级小爱流光 / 星云极光色表与 AGSL 文字扫光 |

### 2.6 `com.xiaomi.aiservice`（可选）

- **`MiMoWorker`**（主进程 `com.xiaomi.aiservice`）：无方法 Hook，通过 `ActivityThread.currentApplication()` 获取上下文并在独立 `HandlerThread` 上轮询/响应 `MiMoBroker`。
- **`F1CreationHook`**（仅 `Build.DEVICE == "dijun"` 且进程为 `com.xiaomi.aiservice:creation`）：拦截 `com.xiaomi.taiyi.plugin.api.AIPlugin.process(AIRequest, AIResponse)`，校验同 UID 跨 PID 调用与头方法 `io.github.an8andex.hyperdigest.generateF1`。

---

## 3. 跨进程协议与 `:inference` 进程管理

### 3.1 `InferenceProvider` IPC 接口与权限控制

Authority：`content://io.github.an8andex.hyperdigest.provider`（独立 `:inference` 进程，`multiprocess = false`）。

| 方法 | 允许调用方（ACL） | 职责 |
|---|---|---|
| `classify` / `summarize` / `summarize_group` / `summarize_recap` | `SYSTEM_UID`、本应用 UID、`FLAG_DEBUGGABLE` 下 `SHELL_UID` | 执行端侧分类、摘要与单条概括 |
| `get_config` | 同上，及包名为 `com.android.systemui` / `com.android.settings` 且 `FLAG_SYSTEM`、UID 与调用方一致的读取者 | 读取全部配置、模型状态、生效后端与 Hook 状态 |
| `set_config` / `set_model_path` | 仅本应用 UID | 写入配置或切换模型目录（校验路径位于应用模型根目录内），广播 `ACTION_CONFIG_CHANGED` / `ACTION_GLOW_STYLE_CHANGED` |
| `sync_reduce_state` | 本应用 UID、`SYSTEM_UID` | 同步外部勿扰状态变化，避免回环广播 |
| `set_reduce_volume_shortcut` / `report_hook_active` | 仅 `SYSTEM_UID` | 更新音量面板快捷开关、上报 `system_server` Hook 版本与存活状态 |
| `reset_engine` | 本应用 UID、`SHELL_UID`、`ROOT_UID` | 重载引擎、可选清除熔断记录或触发 MiMo Worker 重置 |
| `begin_log_export` / `finish_log_export` | 仅本应用 UID | 启动/汇总跨进程日志导出会话（TTL `15s`，上限 8 进程、单进程 16K UTF-16 单元 ≈32 KB、进程报告总计 80K UTF-16 单元 ≈160 KB） |
| `report_process_logs` | `SYSTEM_UID`、本应用 UID、带系统签名的目标作用域包 | 各进程回传内存环形日志缓冲区 |
| `claim` / `renew` / `complete` / `fail` / `release` / `mimoWorkerStatus` | 带系统签名的 `com.xiaomi.aiservice` | `MiMoBroker` 私有 Worker 队列协议 |

单条概括、普通分组摘要和重要通知分组摘要均按通知原文的语言生成。旧版保存的翻译设置和旧请求中的目标语言不再参与推理。热更新时丢弃已翻译的概括，旧译文摘要因指纹变化而失效。通知分类和 SystemUI 的内容版本指纹保持原样。

日语和韩语通知使用对应语言的提示词，并核对常见日期、时刻和数字。多语混合分组沿用通用规则。明确改期的通知只向模型提供新时刻，真实时间段保留。分组结果未通过校验时，可在剩余推理时间内用简短提示词重试一次，仍不合格就保留原生预览。此逻辑与模块界面语言、通知分类无关。

模块界面语言由 Android 的 `LocaleManager` 保存。`get_config` 返回 `module_language`，空字符串代表跟随系统，显式语言使用 `res/xml/locales_config.xml` 声明的标签。`set_config` 单独提交这一项。系统设置和 SystemUI 通过配置读取选择，只改变模块文案，不改变宿主进程的语言。`ACTION_LOCALE_CHANGED` 会通知 SystemUI 刷新文案并请求刷新控制中心磁贴。

### 3.2 内存驻留、墓碑冻结重试与卡死自愈

- **模型常驻（`ModelKeepAliveService`）**：`always_load_model = true`（默认）且 MNN 模型就绪时，`system_server` 以 `BIND_AUTO_CREATE | BIND_NOT_FOREGROUND` 静默绑定 `:inference` 进程并触发预加载；`onBindingDied` 后 `2s` 自动重连。关闭常驻时，引擎按需加载并在无活跃推理后空闲 **`180s`（3 分钟）** 自动卸载。
- **GreezeManager 冻结重试（`ModuleMain.callProvider`）**：使用独立线程池（`0..6` 线程），推理超时 `100s`、控制超时 `15s`；单次调用为 MiMo 生成稳定 UUID `mimoClientRequestId`，调用失败时按 `150ms / 450ms / 1000ms` 重试。
- **原生卡死自愈**：若原生推理触发看门狗超时，`LlmEngine` 置 `sNativeWedged = true`，`InferenceProvider` 返回 `status = "2"`（`STATUS_RESTARTING`）并在 `50–80ms` 后主动退出进程；`callProvider` 等待 `700ms` 后重置重试计数（最多触发 `2` 次进程重启），由 Android 拉起全新 `:inference` 进程并回退至下一可用后端。

---

## 4. 双推理引擎架构

### 4.1 MNN-LLM 本地引擎（默认，`LlmEngine` + `jni/`）

- **原生构建规格**：锁定 MNN 提交 `b0239771b07b317a258fbc384683bbd540741406`（Fork 构建复用上游 `v2.3.6` 官方 APK 中的原生库），`arm64-v8a`、`android-24`、`c++_shared`、16KB 页对齐；开启 `MNN_HEXAGON=ON`、`MNN_HEXAGON_APP_POWER_HOLD=ON`（算子空闲约 `100ms` 后自动释放 DSP 高性能投票）、`MNN_VULKAN=ON`、`MNN_VULKAN_IMAGE=OFF`、`MNN_OPENCL=OFF`、`MNN_BUILD_LLM=ON`、`MNN_SUPPORT_TRANSFORMER_FUSE=ON`、`MNN_LOW_MEMORY=ON`。
- **随包 DSP 算子库（`libs/hexagon/`）**：`libMNN_htpops.so`（内嵌 `tools/hexagon/device.c` FastRPC 探测接口）+ `v73 / v75 / v79 / v81 / v83 / v85` 六代 DSP 算子库。`v75` 构建自动应用 `worker-pool-v75.patch`（限制 DSP worker 池为 4 线程，预留 FastRPC/HMX 余量）与 `HvxV75Compat.h`（用 qfloat 指令替代小米 14 上返回零的 HVX IEEE 指令）。
- **后端选择与模型图路由**：
  - `自动` 模式在有对应算子库的 `v75` 和 `v79+` 设备上使用 **Hexagon NPU → CPU**。手动选择 Hexagon 也直接回退 CPU，避免通知推理与系统界面争抢 GPU。当前版本已成功使用过 NPU、暂时读不到架构号时也优先回退 CPU。
  - 其他设备的 `自动` 模式通常使用 **Vulkan GPU → CPU**。其中 `v73` 可手动尝试 Hexagon。手动选择 Vulkan 仍使用 **Vulkan GPU → CPU**。预设图校验不通过时跳过 NPU 和后续 NPU 重试。
  - **Qwen3.5-2B（推荐）**：固定下载官方 C4 融合图（校验 `llm.mnn` 长度 `2,603,920` 字节与 SHA-256）。启用 Hexagon 时通过 `HexagonDispatch.hpp` + `HexagonGreedy.patch` 将完整 Transformer 算子与追加的 `TopKV2` 贪心采样（`localai_greedy_top1`）全部下沉至 NPU，CPU 仅负责分词与调度；缺算子时显式报错不静默回落 CPU。
  - **Qwen3.5-0.8B（可选）**：仅将 `Convolution` 与 `GatedRMSNorm` 下沉至 Hexagon，保持 NPU + CPU 混合推理。
  - **Qwen3-4B-Instruct-2507（可选，质量优先）**：ModelScope / HuggingFace 双源，MNN INT4，约 2.47 GB；校验 `llm.mnn` 长度 `1,558,936` 字节与 SHA-256 `cadec4b3…39b6fd`。小米 14（Hexagon v75）已验证整图 Hexagon 主体路径（`body=NPU`），`自动` 链为 **Hexagon → CPU**（Vulkan 冷启动单次生成 25 秒超时，不启用）。实测摘要净耗时约 `2.4s`、PSS 约 `117MiB`；CPU 约 `3.9s` / `2,536MiB`。
  - JNI 层每次调用均 `llm->reset()` 无状态执行，分类任务挂载 `BoundedJsonStreamBuf` 在 JSON 闭合或出现第 `n + 1` 条时立刻早停。
- **探活、看门狗与熔断**：
  - 首次加载 Hexagon/Vulkan 执行短文本探活（`v75` 及非自动验证架构校验 `"2 + 3 = 5"` 精确回答，其余校验非空输出），防连续原生崩溃（2 次即熔断）。
  - 原生线程看门狗限制加载和首次探活各 `45s`、生成 `25s`、销毁 `5s`。HyperOS 可能在后台预加载时冻结整个推理进程。加载和首次探活按 `1s` 分段等待同一个原生任务，每段最多扣除 `1s`。解冻后继续使用剩余预算，额外的调度延迟达到 `1s` 时记录到诊断日志。
  - 已验证的 Hexagon 设备在自动和手动模式下共用超时恢复策略。首次超时后重启推理进程重试，连续两次超时则回退 CPU。成功生成后清除超时计数。旧版仅记录超时、缺少冷却时间的已验证设备可重新尝试 NPU。
  - 冷却按 `BOOT_COUNT` 记录，依次等待 `60s / 180s / 600s`，当前版本曾成功运行的设备还可再等 `900s` 重试一次。常驻模式空闲时后台恢复，也可由下一次推理触发。耗尽后等设备重启或手动重载。输出校验失败按 APK 路径隔离，手动模式探活连续崩溃、实验性架构和 Vulkan 的熔断按版本号记录。CPU 永不熔断。

### 4.2 小米系统模型（玄戒芯片与小米 18 系列可选）

- **设备准入（`Config.isSystemModelDevice`）**：限定 `Xiaomi` 厂商，并命中以下任一条件：`SOC_MODEL / HARDWARE / BOARD` 命中玄戒平台标识（`o1_asic` / `o3` / `xring*` / `玄戒*`）或设备代号属于 `{dijun, jinghu, violin, lhasa, yingtian}`；或 `SOC_MODEL / HARDWARE / BOARD` 命中 `SM8950` / `SM8975`（含变体）/ `qcom8950` / `qcom8975` / `qcom_qnn_8950` / `qcom_qnn_8975` / `8EE6`，或设备代号为 `hongkong`（小米 18 Pro）或 `madrid`（小米 18 Pro Max；其部分构建将 `SOC_MODEL` 上报为 `SM8850`，`BOARD` 为 `art`）。选中后不会静默回退 MNN，模型常驻由 HyperOS 自行管理。
- **小米 18 系列高通 QNN 路由**：`com.xiaomi.aiservice` 在同一 `LLMKit` SDK 下通过 `mimo_lora_offline_xiaoai` API 路由到系统下发的高通 QNN 运行时与模型（如 SM8950 上的 `mimo_dev_qcom8950` / `mimo_lora_offline_xiaoai_qcom8950`，8EE6 / SM8975 设备由系统对应平台运行时提供）；`MiMoWorker` 仍复用同一 `LLMKit init -> postChat` 协议与探活流程，不依赖玄戒专用 F1 通道。
- **按机型自适应提示词与解析**：`MiMoWorker.buildMessagePlan` 由 `Config.isXringDevice` / `Config.isXiaomi18SeriesDevice` 自动选择路径：玄戒机型继续使用原有 `COMMON_MIMO_RULES` + `CLASSIFICATION_MIMO_RULES` 等约束；小米 18 系列分类改用带类别与 `vip` 示例的 `QUALCOMM_CLASSIFICATION_RULES`，中文通知沿用中文摘要与概括规则。外语通知自带原文语言指令，MiMo 和 F1 均保留这些指令。`Classifier.parseJson` 兼容高通 QNN MiMo 对 `noise` 条目省略 `vip` 的紧凑 JSON（显式 `vip=true` 仍判为矛盾并丢弃）。
- **持久化 Broker（`MiMoBroker`）**：`:inference` 进程维护 SQLite WAL 数据库 `mimo_broker.db`，通过 `claim / renew / complete / fail / release` 与随机租约保证请求不因 Binder 重试或进程重建丢失；终态写回后立即清空表内提示词正文。控制变更通过授权给 `com.xiaomi.aiservice` 的 `CONTROL_URI`（`/_mimo_visibility`）`ContentObserver` 通知，并短时绑定 `LLMManagerService` 唤醒服务。
- **MiMo 与 `dijun` 端侧 F1 路由（`MiMoWorker` + `F1CreationClient` + `F1CreationHook`）**：
  1. 优先读取 `<deviceProtectedDataDir>/taiyi/config/device_info.json` 判定设备是否下发/可下载系统 MiMo；若可用，反射调用 `LLMKit`（`mimo_lora_offline_xiaoai`）执行探活与推理。
  2. 若 MiMo 未下发且为 **小米 15S Pro（`dijun`）**，检查 `com.xiaomi.aiservice` `longVersionCode == 402017`（`4.2.17_7dc5946_261029_cn`）及 `taiyi/model/llm_f1/4/*`、`taiyi/plugin/creation_f1/1/plugin-creation-creation_f1-1.apk`。
  3. 条件满足时绑定 `CreationService` 加载 `creation_f1` 插件，通过 `F1CreationHook` 在 `com.xiaomi.aiservice:creation` 进程内调用 `CreationPlugin` 离线模型（先完成合成摘要与 2 条分类探针验证），空闲 3 分钟自动释放。

---

## 5. 核心通知处理链路

| 能力 | 关键协议、门槛与约束 |
|---|---|
| **批量分类（`Classifier`）** | 单次输出紧凑 JSON `{"items":[{"id":"1","class":"important\|normal\|noise","vip":true}]}`；单条正文截断 `256` 字，输出上限 `min(20 + 24*n, 320)` token；**纯端侧语义按主要用途判定**，无硬编码关键词兜底或聊天白名单；`vip = true` 仅在 `class == important` 时有效；截断时 `salvageItems` 仅抢救已闭合对象。 |
| **AI 摘要（`NotificationSummaries` + `SystemUiGroupText`）** | 默认开启（`screen_on=true`, `threshold=1`, `wait=0s`, `min_length=15`）。每批提取 `MessagingStyle` 最新 4 轮与 `InboxStyle` 最新 4 行，送入模型最新 8 条（每条截断 `120` 字），`maxTokens=128`，展示上限 `112` 单位与 `4` 行自适应高度。超出窗口或多发件人时确定性补余量尾注。宁缺毋滥护栏拦截空值、提示词泄漏、复读、照抄与篡改/遗漏显式验证码/取件码，**不做规则截断兜底**。Extras：`localai.group_summary` / `localai.group_fingerprint` / `localai.group_summarizing_fp`。 |
| **AI 概括（`NotificationRecap` + `SystemUiNotificationRecap`）** | 默认关闭（`recap_screen_on=true`, `recap_min_length=80`，支持 `50/80/120/200` 汉字阈值）。与分组摘要一样，按消息原文的语言生成。正文上限 `2400` 字，串行单槽防拥塞，输出上限 `62` 单位与 2 句，严格维持原生卡片高度与 4 阶段动效，横幅/展开态显示原文。Extras：`localai.notification_recap` / `localai.notification_recap_in_flight`。 |
| **重要通知专区（`PriorityNotification` + `PriorityGroups` + `SystemUiPrioritySection`）** | 默认开启；确认 `important && vip` 后写 `localai.priority`。同应用/同源 >=2 条 VIP 聚合成合成折叠组（`SUMMARY_ID = 0x4c414e03`）并生成 VIP 专属摘要。通知中心连续合卡 + 共享 7 叶丝带底栏 + AGSL 外沿流光，解锁下拉普通通知分层入场。 |
| **噪音过滤（`PromotionNotification` + `SystemUiPromotions`）** | 默认关闭；绕过摘要等待与字数门槛，后台分批（每批 10 条）判定后写 `localai.promotion_version = postTime`。解锁态收纳至底部原生「推广通知」折叠页，锁屏隐藏；关闭开关时清除标记并静默恢复有效通知。 |
| **减少干扰（`ReduceInterruptions*` + `SystemUiReduce*`）** | 默认关闭；基于 `ZenMode` 开启并快照既有通知（不追补）。新通知即时跳过门槛分类，fail-closed 静默；确认 VIP 后写 `localai.reduce_breakthrough_fp` 与 `localai.reduce_alert_seq`，在 `6000ms` 窗口内单次补提醒。锁屏保留 VIP/放行/来电/闹钟/提醒/日程/导航/媒体，点按标识或空白处上滑临时展开；自动避让 HyperMusicCover 锁屏超级岛与媒体卡。支持 `4` 项子开关（音量面板快捷开关默认开启，其余 3 项默认关闭）。 |
| **MiLink 中转兼容（`GroupSummaryData.SummarySource`）** | `com.milink.service` 统一发布互联通知。对 `ancs_channel`，用 `tag`（设备 ID）和 `hyperOs.packageName`（原应用）核对原生分组。普通组和重要组在调度与显示时都逐条核对来源，摘要缓存和显示版本指纹也包含来源。标题末尾的 ` \| 设备名` 仅用于显示，组摘要请求使用原应用和去掉该后缀的标题。混合来源、标识缺失或设备名不一致时保留原文。 |

---

## 6. UI 视觉、诊断导出与发版工程链

- **界面国际化** 由 `tools/i18n.py` 在构建时将 [翻译文件](../i18n/README.md) 生成为 `Messages.java`，设置页、服务和注入的系统进程共用一份文案。
- **设置页与光效系统**：纯 Java View 实现 HyperOS 4 规范（`HyperSettingsUi`、`MainActivity`、`SummarySettingsActivity`、`ModelDownloadActivity`、`AboutActivity`），支持「超级小爱流光（`xiaoai`，默认）」与「星云极光（`nebula`）」跨进程热切换（`GlowStyle`）。
- **脱敏诊断与日志导出（`DiagnosticLog` + `LogExporter`）**：各进程维护内存环形缓冲区，导出时经 `ACTION_DUMP_LOGS` 广播汇聚 `app` / `:inference` / `system_server` / `com.android.systemui` / `com.miui.notification` / `com.android.settings` / `com.xiaomi.aiservice` 日志，自动隐藏通知标题，支持分享、保存到 `下载/LocalAiNotif` 与 SAF 另存为。
- **构建、测试与发版**：
  - 本地构建见 `build.sh`（兼容 Windows Git Bash 与 Linux，强制外部 JSON 签名配置 + APK v3 轮换）。
  - 宿主机合约测试：`bash tests/run_mimo_contract_test.sh`（覆盖 `MiMoBroker`、`MiMoWorker`、玄戒与小米 18 系列机型判定、`F1CreationClient`）。
  - Fork 本地发版：`tools/personal-test/build-lite.sh` 复用上游 `v2.3.6` 官方 APK 资源并签名，本地校验后推送 GitHub 标签；LSPosed 镜像仓库由维护者手动上传（上游自动发版工作流与 Xposed 同步脚本已移除）。


## 7. 消息汇总（Digest）

「消息汇总（Beta）」在 `NotificationSummaries` 中缓存最近 200 条通知（每条 300 字），按 `digest_times` 配置的每日固定时间（最多 4 个 `HH:mm`，`DigestSchedule` 校验与归一化）通过 `:inference` 生成一条摘要并发出 `localai_digest` 通知；支持手动「立即生成一次」（`ACTION_DIGEST_NOW`）、历史记录（近 3 天，最多 50 条）与清空。`digest_times` 超过上限时 `set_config` 返回 `too many digest times`，不再静默截断。汇总通知保留融合光效与一次性特效，不参与再次概括。
