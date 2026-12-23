# HyperDigest

HyperOS 通知的端侧 AI 摘要模块。基于上游 [LocalAiNotif For HyperOS](https://github.com/InternetBugs/LocalAiNotif-For-HyperOS) 主线维护，当前同步至 `v2.3.5`。

## 分支介绍

**Fork 新增和修改的代码大部分由 AI 编写并审计。**

- 作者：[An8andex](https://github.com/An8andex)（Fork 维护）
- 上游作者：酥鱼（[InternetBugs](https://github.com/InternetBugs)）
- 仓库：[An8andex/LocalAiNotif-For-HyperOS](https://github.com/An8andex/LocalAiNotif-For-HyperOS)
- 协议：GPL-3.0（沿用上游）

这个分支保留 HyperOS 通知中心的分组摘要和单条长通知概括。默认使用端侧 MNN，兼容的玄戒设备与小米 18 系列可选小米系统模型（MiMo 或 F1）。Fork 增加了 OpenAI 兼容的第三方 API、自定义提示词、真实通知自检，以及融合小爱流光与星云极光的卡片描边。详细的上游功能、硬件支持和测试数据见文末原版说明。

![分组摘要、长通知概括与重要通知专区示意](docs/images/demo-summary-priority.png)

## 下载与安装

当前测试版 **`2.8.5beta1`**（`versionCode 62`，包名 `io.github.an8andex.hyperdigest`），基于 2.8.4，已同步上游 `v2.3.5`。 [下载 APK](https://github.com/An8andex/LocalAiNotif-For-HyperOS/releases)

1. 目标环境为 **HyperOS 4 / Android 17 / ARM64**，使用支持 `libxposed` API 102 的 LSPosed。其他版本兼容性待验证。
2. 在 LSPosed 中启用模块，勾选系统框架、系统界面、通知管理、设置与模块自身作用域；使用 MiMo 时再勾选小米 AI 服务（`com.xiaomi.aiservice`）。 [作用域列表](META-INF/xposed/scope.list)
3. 重启设备，在「关于」页核对激活状态。

> Fork 使用独立签名与独立包名（`io.github.an8andex.hyperdigest`）。从上游官方版或其他包名版本切换时，新旧版不能互相覆盖：请先备份模型和配置，卸载旧包后再安装。卸载会清除应用数据，API 密钥需重新填写，LSPosed 作用域需重新勾选。

## 选择推理引擎

| 引擎 | 配置方法 | 功能 |
| --- | --- | --- |
| **本地 MNN（默认）** | 在「端侧模型」中下载或导入 MNN-LLM 模型，支持 Hexagon NPU / Vulkan GPU / CPU。 | 分组摘要、长通知概括、端侧分类 |
| **小米系统模型（MiMo / F1）** | 兼容的玄戒设备与小米 18 系列启用小米 AI 服务作用域后选择。优先验证系统 MiMo；小米 15S Pro（`dijun`）未下发 MiMo 且具备 `creation_f1` 插件与 `llm_f1` 模型时改走端侧 F1。 | 分组摘要、长通知概括、端侧分类 |
| **第三方 API** | 填写 HTTPS 地址、模型名称和密钥后切换引擎。 | 分组摘要、长通知概括、重要通知分类 |

- **AI 摘要**汇总同一应用的折叠通知组；**AI 概括**提炼一条长通知，可在首页单独开启。
- **重要通知识别、推广收纳和「减少干扰」的 AI 放行**依赖通知分类。这类分类在本地模型与第三方 API 两种模式下都会执行，API 模式下通知内容会一并发送给服务商。
- **概括字数门槛**可选 20 / 30 / 50 / 80 / 120 / 200 字。

## 第三方 API 与通知隐私

选择第三方 API 后，用于生成摘要或概括的通知内容会发送给配置的服务商。若要通知留在设备上，请选择本地 MNN 或系统 MiMo。

「第三方 API」配置页只在引擎为第三方 API 时出现（在「更多设置 → 推理设置 → 推理引擎」中切换）；本地模型与系统模型共用一份自定义提示词，在「更多设置 → 推理设置 → 模型提示词」中编辑。

支持填写 HTTPS 域名、`/v1` 基础地址或完整 Chat Completions 地址，前两者会自动补全为 `/v1/chat/completions`。密钥经 Android Keystore 加密保存在本机，在密钥输入框填写 `clear` 可删除。切换到不同主机或端口后需重新填写密钥。

## 近期更新

- **2.8.5beta1 空闲时段批处理（Beta）**：在「更多设置 → 通用 → 空闲时段批处理（Beta）」新增测试功能。开启后按小时统计通知数量自动学习安静时段（满 48 小时且样本 ≥ 100 条后自动启用），学习进度与 24 小时活跃度柱状图可直接查看；启用后窗口外的摘要/概括（及可选的分类）延后到窗口内集中处理，减少模型冷启动。
  - 分类批处理独立开关，默认关闭；开启「减少干扰」时自动退回实时分类。
  - 关键词立即触发（默认含验证码、取件码、快递、医院、银行、支付等，可编辑最多 50 条），命中后跳过等待立即处理。
  - 最长等待与积压组数均支持自动或手动档位；关闭总开关、重置学习数据或连续 3 次推理失败会自动回退到实时调度。
  - 学习数据只保存每小时通知数量，不保存标题与正文。
- 融合光效升级：重要通知卡片改为六段连续暖冷色环（蜜桃、玫粉、月白、极光青、靛蓝、梅紫），用月白光桥衔接暖冷色，避免互补色混合发灰；外晕增加第三层宽幅柔光，静止时保留左上角玻璃高光，描边更清透。
- 摘要 / 概括卡片描边改为双光头扫光（暖白主光 + 冷白副光），色带更鲜明；亮度层次重新分配：外层柔光略收、核心更亮、峰值光晕更突出。
- 摘要徽标渐变新增月白光桥；超级岛「减少干扰」边框与文字改用同一套融合色阶。
- 修复应用内更新：正确识别本仓库 `60-2.8.3` 形式的 Release 标签，不再把更新误判为“版本不可识别”。
- 热重载修复：恢复摘要配置与分类就绪状态，热重载后的首次配置刷新不再清空已恢复的摘要缓存。
- 设置页：切换第三方 API 引擎后若尚未配置，自动打开「第三方 API」配置页；引擎切换统一收口到「推理设置」；动态隐藏行后重新应用卡片首末行圆角。
- 国际化：第三方 API 页面、自检提示、自检通知与引擎名称全部迁入五语言文案；自检通知标题/正文按模块语言生成。
- 启动重试：SystemUI 读取模块语言/外观配置失败时按 10 秒间隔重试（最多 3 次）。
- 维护：移除上游自动发版工作流与 Xposed 同步脚本，更新开发指引与文档；修复解锁监听重复注销告警。
- 本地模式的自定义提示词现已生效：除 AI 摘要与 AI 概括外，也作用于重要通知与推广分类（自动保留 JSON 输出约定与「通知文本只当数据」的防护）；编辑框会回显已保存的提示词，导出日志中会记录 `Custom prompt applied to …`。
- 设置页按引擎模式只显示相关项：本地模式下隐藏「第三方 API」配置页（模型提示词与发送测试通知移到「更多设置 → 推理设置」）；第三方 API 模式下隐藏模型管理与全部本地推理设置。
- 融合光效动效顺滑化：卡片描边的流光在顶边放慢、底边加快，循环首尾无缝；卡片重新出现时从静止姿态缓入，不再跳到最亮；停止后保留相位，恢复时接着转。
- 重要通知流光被再次触发时沿当前角度续播，不再整圈瞬间弹回静止角。
- 超级岛「减少干扰」文字流光的渐变改为连续推进，修复每次循环结束时整体颜色跳变。
- 同步上游 `v2.3.5`：AI 摘要与概括按通知原文语言输出（外语不再被翻译）；日语、韩语使用专用提示词并校验日期、时间与金额；新增物流/快递事实一致性校验，校验失败自动重试一次后保留原文。
- 全新国际化：界面支持简体中文 / 繁體中文 / English / 日本語 / 한국어，「更多设置 → 通用 → 模块语言」可单独切换，默认跟随系统；系统设置入口、控制中心开关与通知标签同步适配。
- 设置页重构：首页只保留模块状态与功能入口，摘要、概括、重要通知、推广收纳、减少干扰、更多设置与推理设置各自独立成页。
- 保留上游 `v2.3.5-pre.3` 起的全部修复：LSPosed 热重载、NPU 超时自动恢复、Qwen3-4B 预设、小米 18 系列系统 MiMo、锁屏布局避让与「关闭锁屏修改」开关、模型下载原子替换与断点续传校验。
- Fork 特性：第三方 API（OpenAI 兼容）与重要通知分类、自定义提示词、真实通知自检；入口在「更多设置 → 第三方 API」，引擎在「更多设置 → 推理设置 → 推理引擎」中选择；融合小爱流光与星云极光的卡片光圈、旋转扫光、亮度呼吸与待播光浪；摘要行数上限 9 行；更名 HyperDigest、应用内更新指向本仓库且稳定版忽略预发布；API 密钥清除、HTTPS 地址补全、配置加载重试与开机拉起推理进程。
- 构建基线改为上游 `v2.3.5` 官方 APK 的资源、原生库与 Xposed 元数据（包含 `localeConfig` 与新增组件），APK 原生库按 16 KiB ZIP 对齐。

## 已知问题

- 通知卡片在部分 HyperOS 界面折叠堆叠时可能出现光圈位置偏差，需实机确认。
- 折叠组较多时可见性上报覆盖率不足，摘要可能延迟触发。
- 自检发出的是单条普通通知，不经过分组摘要覆盖层，因此没有双星芒光浪。

## 构建与反馈

项目使用 Java 17、Android Framework 原生 View 与 C++ JNI。个人测试构建复用经校验的上游 `v2.3.5` APK 资源、原生库与 Xposed 元数据，并在编译前由 `tools/i18n.py` 与 `tools/generate_version.py` 生成文案与版本常量，需要 JDK 17+、Android API 36、R8/D8（已验证 `8.9.35`）、apksigner、zipalign、Python 3 与外部签名材料。 [构建说明](FORK_README.md) · [构建脚本](tools/personal-test/build-lite.sh) · [架构与开发指引](docs/design.md)

源码修改通过 Java 全量编译、D8、七套离线回归测试与 `tests/test_i18n.py` 文案校验。反馈请附机型、HyperOS 与 Android 版本、所选引擎和复现步骤；提交前请遮住通知正文、密钥与账号。 [提交 Issue](https://github.com/An8andex/LocalAiNotif-For-HyperOS/issues)

## 致谢

感谢上游作者酥鱼（InternetBugs）及 MNN、Qwen、LSPosed 社区。此 Fork 沿用 GPL-3.0。 [许可证](LICENSE)

---

## 上游主线原版说明

以下为上游主线 `v2.3.5` 对应的项目说明。其中的纯本地推理、硬件实测和官方发版说明适用于上游版本。本 Fork 的第三方 API 行为与下载入口见上文。 [上游原文](https://github.com/InternetBugs/LocalAiNotif-For-HyperOS/blob/v2.3.5/README.md)

<p align="center">
  <img src="docs/images/banner-overview.png" alt="LocalAiNotif For HyperOS — 本地端侧大模型驱动的 HyperOS 智能通知模块" width="100%">
</p>

### LocalAiNotif For HyperOS

> 本地端侧大模型驱动的 HyperOS 智能通知模块（LSPosed · 全程离线端侧推理）

简体中文 · [English](README.en.md)

**LocalAiNotif For HyperOS** 是一款面向小米澎湃 OS（HyperOS）的开源 LSPosed 模块。模块默认内置 [MNN-LLM](https://github.com/alibaba/MNN) 端侧推理引擎，在设备本地运行 **Qwen3.5** 量化模型，根据设备自动选择 **Hexagon NPU、Vulkan GPU 或 CPU**。搭载玄戒芯片或小米 18 系列的小米设备也可在设置中切换为设备自带的**小米系统模型**。模块为系统通知中心、锁屏、状态栏、音量面板与小米超级岛带来 **AI 摘要**、**AI 概括**、**重要通知专区**、**噪音过滤** 与 **减少干扰模式**。所有通知文本均在手机本地离线处理，**无需云端 API、不上传任何隐私数据**，使用内置 MNN 模型时不依赖小米云控或小米账号。

> [!IMPORTANT]
> - **系统兼容性**：当前端到端实测环境为 **HyperOS 4 / Android 17**（主力机型：小米 15；另在小米 14 验证高通 Hexagon `v75`，在小米 15S Pro 验证玄戒端侧 F1，在小米 18 Pro 验证高通 QNN 系统 MiMo），**不保证更低版本系统或非 HyperOS 4 设备的兼容性**。
> - 若在未测试系统版本中遇到不匹配的 Hook 符号，对应特性会自动安全降级，不会导致系统崩溃，但部分视觉或交互能力可能不可用。

---

## 核心功能

> [!NOTE]
> 以下配图基于默认**「超级小爱流光」**主题绘制，实际渲染效果随所选光效风格（支持热切「星云极光」）、系统深浅色与壁纸材质实时自适应。

### 1. AI 摘要（折叠组多条汇总）
- **自然连贯第三人称摘要**：默认开启且对全部应用生效。通知先按系统流程即时投递原文；同一应用的多条通知折叠成组后，由端侧模型在后台生成 **1–2 句自然连贯的第三人称汇总**（保留发件人、关键动作及验证码/取件码/时间/金额/地点）。
- **保留原文语言**：AI 摘要和 AI 概括按通知原文的语言生成。设置中的「模块语言」只控制界面。
- **富样式上下文与确定性尾注**：支持提取多轮聊天记录（最新 4 轮）与多行列表通知，单次整理最新 8 条并按时间正序汇总；当组内通知超出整理窗口或涉及多发件人时，自动补齐余量尾注（如「等共 N 条通知」）。
- **宁缺毋滥护栏**：前置校验模型就绪状态（无模型不发请求、不播扫光），不做规则截断假摘要兜底；自动拦截空输出、提示词泄漏、复读循环、照抄原文以及丢失/篡改显式验证码或取件码的情况，异常时静默保留原生折叠预览。
- **内联流光微标与 3 阶段动效**：不改动卡片原生底色与外框，折叠预览行首绘制双四角星芒 **`✦✦ AI 摘要 |`** 与轻混流光正文，折叠卡片按实际排版高度自适应伸缩（上限 4 行）。推理时原文保持可读，首次显示或更新摘要时播放扫光，亮屏或重新下拉时徽标微亮。展开、收起和拖拽沿用系统动画，收起稳定后由原文平滑切回已有摘要。遵循锁屏隐私和系统减弱动效设置。
- **设备互联通知**：只有同一台设备上同一应用的通知才会一起生成摘要，摘要前标明设备名。比如平板 QQ、平板微信和本机 QQ 各自汇总。如果系统把不同来源的通知放进同一组，或无法确认来源和设备名，该组保留原文。
- **灵活触发设置**：点按首页「摘要触发设置」进入「摘要设置」二级页，可即时调节**亮屏时生成摘要**（默认开启）、**合并等待时间**（`0 / 5 / 15 / 30 / 60 秒`，默认 `0 秒`）、**最小触发数量**（`1 / 2 / 3 / 5 条`，默认 `1 条`）与**最小字数门槛**（`0 / 10 / 15 / 30 / 50 字`，默认 `15 字`，重要通知不受限制），修改立即生效无需重启。
- **无残留虚拟启用**：运行时仅在内存中维持 HyperOS 原生 AI 通知状态，不向系统写入 `ai_notification_setting`，停用或卸载模块后不污染系统设置。

### 2. AI 概括（单条长通知要点提炼）
- **面向单条长消息**：首页独立栏目（默认关闭），开启后自动将单条较长通知提炼为 **1–2 句凝练要点**（优先呈现最新安排或结果及下一步行动，保留时间、地点与验证码，省去寒暄和旧信息），覆盖独立单条通知及展开通知组后的长消息子卡；折叠组继续显示整组「AI 摘要」。
- **单星芒流光与 4 阶段动效**：行首采用单颗四角星芒 **`✦ AI 概括 |`** 与渐变微标，与「AI 摘要」一眼区分，同时严格维持单条通知原生高度与底色/外框。覆盖推理中扫光 → 当前视野实时落地光浪洗字 → 重入视野或展开通知组露出后台已算好结果时的徽标微光 → 单卡收起回概括态轻闪。
- **原文无损与原生交互**：顶部弹出横幅保持原生原文不概括；锁屏是否展示概括遵循系统通知隐私设置；点开或展开该条通知即可阅读完整原文，通知中心与锁屏长按操作完全沿用系统原生行为。
- **首页直接调节与即时重判**：提供**亮屏时概括**（默认开启；关闭后仅在息屏时生成，亮屏到达的新长通知保持原文并在息屏后自动补齐，已生成的概括不撤销）与**触发字数门槛**下拉菜单（`50 字` / `80 字（默认）` / `120 字` / `200 字`，按汉字数计，英文字母与数字按约 2 字符折 1 字）；修改门槛后立即对通知栏现有通知重判。

### 3. 重要通知专区
- **纯端侧语义判定**：默认开启，由端侧模型实时识别**验证码、真实资金变动、账号安全告警、物流异常、日程变更、健康告警、家人未接来电**等高优先级消息。
- **连续合卡与外沿柔光**：在锁屏与通知中心自动置顶重要通知。通知中心内多条重要通知无缝合并为一张连续整卡，最底端共用 7 叶交织丝带「重要通知」底栏；整卡外沿环绕柔和多色流光，卡片内部文字与分割线保持清透，亮屏、下拉或新重要通知置顶时外沿流光流转后静息。锁屏顺应 HyperOS 原生堆叠，顶部横幅保持原生清爽。
- **解锁下拉分层入场**：解锁态下拉通知中心且存在重要通知时，重要通知先行入场，下方普通通知在拖拽初段保持留白并在跨过阈值或松手时原地柔和淡入，消除原生下拉跳动与穿透感。
- **独立 VIP 分组与 MiLink 按源分组**：同一应用有 2 条及以上重要通知时，自动聚合为独立折叠组并仅基于组内重要通知生成专属 AI 摘要，不与同应用普通通知混杂；来自 MiLink 的跨设备重要通知按实际转发来源设备与应用独立分组。缩减回单条时自动恢复单卡。

<p align="center">
  <img src="docs/images/demo-summary-priority.png" alt="AI 摘要、AI 概括与重要通知专区示例" width="100%">
</p>

### 4. 噪音过滤（广告推广收纳）
- **原样即时提醒，后台精准收纳**：首页独立开关（默认关闭，适合长期开启）。通知到达时先按系统原设置即时提醒，随后由端侧模型在后台独立判定（不受摘要等待时间与字数门槛限制）；模型未就绪或异常时保持原通知不变。
- **纯端侧语义自主判定**：以单条通知的主要用途为判据，由端侧模型结合提示词直接理解语义并分类，不叠加硬编码关键词/正则兜底或类别白名单覆盖；附带优惠或领券尾巴的取件码、订单物流、账单、日程、个人/群聊与新闻订阅均按主要用途保留，优惠券/红包/积分/会员权益即将过期的催促提醒归为推广。
- **原生「推广通知」折叠页与无损恢复**：解锁后在通知中心底部沿用 HyperOS 原生「更多通知」样式展示独立「推广通知」入口与应用图标条，锁屏隐藏入口与已收纳广告。点开后可逐条查看、跳转原应用或单独划掉，右上角设置图标直达模块「噪音过滤」栏目；手动关闭开关时，仍有效的已收纳通知会静默恢复至普通列表。

<p align="center">
  <img src="docs/images/demo-noise-filter.png" alt="噪音过滤与推广通知收纳示例" width="100%">
</p>

### 5. 减少干扰模式（Reduce Interruptions）
- **智能分级勿扰**：默认关闭，基于系统勿扰（`ZenMode`）构建并完整继承系统勿扰原生例外（来电、重复来电、闹钟、进行中事件）：
  - **普通与推广通知**：在通知中心静默保留、锁屏默认收起；在锁屏**点按「减少干扰」标识**或在**锁屏空白处上滑**（自动避让媒体控制卡片）均可临时展开查看并停留，重新锁屏或息屏后再次收起。
  - **重要通知穿透补发**：新通知到达后立即跳过摘要等待与字数门槛执行端侧分类，确认为重要通知后单次完整补发提醒（声震 / 横幅 / 亮屏）；模型未就绪或超时时按 fail-closed 策略保持安静。锁屏同样照常保留系统允许展示的重要通知、来电、闹钟、提醒、日程、导航与媒体控制通知。
- **全系统多入口深度融合（7 叶交织丝带图标）**：
  - **锁屏标识**：单色 7 叶丝带与「减少干扰」和系统通知计数并排显示（如「减少干扰｜3个通知」），开启期间自动隐藏锁屏原生勿扰月牙与锁屏状态栏勿扰图标。通知展开后标识保持可见，并自动避开媒体卡、锁屏超级岛与重要通知。
  - **控制中心互斥磁贴**：首页一键添加「减少干扰」快捷磁贴，与系统原生「勿扰模式」磁贴严格互斥。
  - **音量面板第三行与原生定时**：在展开的 HyperOS 音量面板「勿扰模式」下方新增「减少干扰」开关与原生滑动定时条，倒计时与系统勿扰同步，点按原生「勿扰模式」可一键切回传统严格勿扰。
  - **小米超级岛与状态栏图标**：开启时调用 HyperOS 4 超级岛原生流光边框与渐彩扫光文字（随光效风格联动），关闭态保持素雅银灰，并屏蔽原生勿扰岛防止覆盖；解锁态状态栏自动显示自适应深浅色的 7 叶丝带图标。
- **五项可调子开关**：
  - **仅锁屏时生效**（默认关闭）：亮屏解锁使用手机时恢复正常提醒，息屏或锁屏时自动拦截打扰。
  - **仅显示已放行通知的图标**（默认关闭）：隐藏状态栏左侧未放行通知的应用图标，仅展示例外与 AI 放行通知；开启后解锁态模式图标移至左侧首位。
  - **保留应用内声音和系统音效**（默认关闭）：音乐、游戏和触摸音效按手机原设置正常播放；普通通知静音，仅重要通知放行后可按原渠道响铃。
  - **侧边音量面板显示快捷开关**（默认开启）：控制是否在侧边音量面板显示减少干扰开关与定时；若当前正在定时，确认隐藏后将取消定时并持续开启，直到手动关闭。
  - **关闭锁屏修改**（默认关闭）：停止挂钩「减少干扰」的锁屏通知、标识与手势逻辑，方便与其他锁屏模块共存；切换后可一键重启系统界面生效。
- **第三方模块联用（[HyperMusicCover](https://github.com/zyl6932/HyperMusicCover)，按 `v0.9.60` 适配）**：
  - 两个模块同时在 LSPosed 的系统界面（`com.android.systemui`）作用域生效后，开启「减少干扰」会联动收起锁屏超级岛内的普通通知并遵循系统锁屏隐私设置；基于 `MediaSession` 的自定义播放器通知与封面/播放手势正常放行。
  - 当锁屏展示超级岛时，「减少干扰」标识与原生锁屏通知计数行均会自动上移避让锁屏超级岛、大时钟指纹区与媒体卡片并跟随锁屏缩放；触控或拖拽锁屏超级岛时自动退让，不拦截超级岛展开手势。

<p align="center">
  <img src="docs/images/demo-reduce-interruptions.png" alt="减少干扰模式多入口融合示例" width="100%">
</p>

### 6. 本地模型、光效风格与 HyperOS 原生设置
- **双「光效风格」无重启热切换**：在首页「其他 › 光效风格」可在**超级小爱流光（默认）**与**星云极光**间一键切换，实时同步至通知栏全部 AI 视觉及设置页全部 5 组动态示意图。
- **本地模型与内存策略**：首页「本地模型」集中提供**推理后端**（默认 `MNN 本地模型`；玄戒芯片与小米 18 系列设备可切 `小米系统模型`）、**端侧模型**管理（内置魔搭社区 ModelScope [默认]、HF-Mirror 与 Hugging Face 三源断点续传下载，默认仅 Wi-Fi 保护；支持导入手机已有 MNN-LLM 模型目录，删除导入模型仅移除模块内部副本）、**MNN 硬件后端**（`自动 / Hexagon NPU / Vulkan GPU / CPU`）以及**始终加载 AI 模型**开关（默认开启，模型常驻内存免冷启动；关闭后改为按需加载，空闲 3 分钟无推理自动卸载释放内存）。
- **HyperOS 原生设置与「关于」页**：全页采用纯原生 Java View 遵循 HyperOS 4 视觉规范，自适应浅色与 OLED 纯黑深色模式。「关于」页支持：
  - **在系统设置中显示入口**（默认关闭）：无需重启，在「系统设置 › 通知与状态栏」的「小米超级岛」下方融合注入入口。
  - **隐藏桌面图标**：附带防迷路确认引导，保留系统设置与 LSPosed 管理器入口。
  - **应用内检查更新**：一键查询 GitHub 最新正式版与更新日志，直接调用系统下载管理器获取正式版 APK。
  - **运行环境诊断与日志导出**：实时核验 LSPosed 激活状态与 `system_server` 版本（自动区分「已激活」与「需软重启」），查看当前设备、模型与生效硬件后端；支持一键复制诊断信息或汇总导出脱敏运行日志（自动隐藏通知标题，涵盖模块各进程与小米 AI 服务日志，支持**分享**、**保存到下载**（`下载/LocalAiNotif`）与**另存为…**）。

<p align="center">
  <img src="docs/images/demo-settings-hyperos.png" alt="HyperOS 原生设置页与本地模型管理示例" width="100%">
</p>

---

## 平台与推理引擎支持

### 运行环境要求

| 项目 | 要求 / 说明 |
|---|---|
| 测试环境 | **HyperOS 4 / Android 17**（主力机型：小米 15；另验证小米 14、小米 15S Pro、小米 18 Pro），`minSdkVersion = 34` / `targetSdkVersion = 36` |
| 权限框架 | Root + **LSPosed**（`libxposed` API 102，静态作用域） |
| 芯片架构 | ARM64 (`arm64-v8a`)，原生支持 Android 15+ 16KB 页对齐 |
| 推理引擎 | 默认 **MNN 本地模型**，支持 **Hexagon NPU、Vulkan GPU 和 CPU**。玄戒芯片与小米 18 系列小米设备可选 **小米系统模型**（MiMo / 小米 15S Pro 端侧 F1） |

### MNN 本地模型与硬件后端（默认）

所有平台默认使用内置 MNN-LLM 引擎。你可以在首页 **「本地模型 › MNN 硬件后端」** 选择 `自动（推荐）`、`Hexagon NPU`、`Vulkan GPU` 或 `CPU`，所有硬件后端共用同一份 MNN INT4 权重。

- **自动模式**在内置算子库且已验证的高通 Hexagon 架构（`v75` 及 `v79+`）上优先使用 NPU。NPU 异常时直接回退 CPU，避免通知推理与界面绘制争用 GPU。其他设备通常依次尝试 Vulkan GPU 和 CPU。也可手动选择 Vulkan GPU。
- **超时恢复**适用于已验证设备上的自动和手动 Hexagon 模式。首次超时后重试，连续两次超时则暂用 CPU，最快约一分钟后自动重试 NPU。首次加载时执行短文本探活，`v75` 与实验性架构还会核对实际答案。输出校验失败后停止使用该后端，更新模块或重载推理引擎后重新校验。
- **非高通平台**：天玑、玄戒等平台使用 MNN 时，根据驱动兼容情况尝试 Vulkan GPU，不兼容时回退至 CPU。
- **高通 Hexagon DSP 架构支持**（设备需具备 FP16 HMX 且允许应用访问 CDSP，架构号以设备实际返回为准，可在「关于」页诊断信息查看）：

| Hexagon 架构 | 对应常见高通骁龙 SoC（供参考） | 支持说明 |
|---|---|---|
| **`v73`** | 骁龙 8 Gen 2（`SM8550`）、骁龙 8s Gen 3（`SM8635`）、骁龙 7+ Gen 3（`SM7675`）、骁龙 8s Gen 4（`SM8735`） | 默认 `自动` 跳过改走 Vulkan / CPU（上游 `< v79` 解码路径未经实机验证）；尝鲜可在「本地模型 › MNN 硬件后端」手动选择 `Hexagon NPU`（含输出校验与超时熔断） |
| **`v75`** | 骁龙 8 Gen 3（`SM8650`） | `自动` 优先尝试 Hexagon 并校验实际输出；已在小米 14 验证 `Qwen3.5-2B` 的通知分类、分组摘要与单条概括 |
| **`v79`** | 骁龙 8 至尊版（`SM8750`） | `自动` 优先尝试 Hexagon；已在小米 15 验证 `2B`（NPU 运行模型主体与贪心采样）与 `0.8B` 混合推理 |
| **`v81`** | 第五代骁龙 8 至尊版（`SM8850`）、第五代骁龙 8（`SM8845`） | 已内置算子库，`自动` 默认启用（带探活与超时熔断保护） |
| **`v83` / `v85`** | 后续高通骁龙旗舰平台（如 `SM8950` 等） | 已内置算子库，实际覆盖取决于芯片与 ROM（带探活与超时熔断保护） |

### 小米系统模型（玄戒芯片与小米 18 系列可选）

搭载玄戒芯片或小米 18 系列的小米设备可在首页 **「本地模型 › 推理后端」** 切换为 **「小米系统模型」**（其他设备该项不可切换，固定使用 MNN 本地模型）。切换后模型加载由 HyperOS 自行管理，模块不再要求本地常驻内存，也不会静默回退至 MNN。

- **启用条件**：在 LSPosed 中额外勾选 **小米 AI 服务**（`com.xiaomi.aiservice`）作用域并重启设备；切换后可在首页「本地模型 › 模型状态」查看实时验证结果。
- **MiMo 与小米 15S Pro 端侧 F1 路由**：模块优先通过 `LLMKit` 验证系统端侧 **MiMo**（`mimo_lora_offline_xiaoai`）；在小米 18 系列上由高通 QNN 运行时（SM8950 / 8E6 使用 `mimo_dev_qcom8950` / `mimo_lora_offline_xiaoai_qcom8950`，SM8975 / 8EE6 的 `madrid` 由系统对应平台运行时提供）执行系统已下载的 MiMo 模型。对于 **小米 15S Pro（`dijun`）**，如果系统未下发 MiMo，且已安装小米 AI 服务 `4.2.17_7dc5946_261029_cn`（`versionCode 402017`）、`creation_f1` 插件和 `llm_f1` 模型，模块会自动验证端侧 **F1** 的摘要与分类能力，通过后即用于离线处理通知。
- **按机型自适应分类适配**：玄戒机型保持原有 MiMo 提示词与分类解析行为不变；小米 18 系列的高通 QNN 系统 MiMo 自动切换到带示例的专用分类提示词，并兼容其 `noise` 条目省略 `vip` 字段的紧凑输出。

---

## 快速上手

### 第一步：安装与激活模块
1. 前往 [Releases](https://github.com/InternetBugs/LocalAiNotif-For-HyperOS/releases) 下载最新正式版安装包（不含模型权重，体积轻巧）：
   - `LocalAiNotif-v<version>.apk`（**Release**）：关闭应用调试，推荐日常使用。
   - `LocalAiNotif-v<version>-debug.apk`（**Debug**）：开启调试模式，适合排查问题或通过已授权的 ADB 使用 `run-as`。
   - 两个包功能、包名和正式签名完全一致，任选其一安装即可。
2. 打开 **LSPosed 管理器**，启用 **端侧AI通知总结 For HyperOS（LocalAiNotif For HyperOS）**，确认以下 **6 个静态作用域**（见 [scope.list](META-INF/xposed/scope.list)）已按需勾选：
   - **系统框架** (`system`)
   - **系统界面** (`com.android.systemui`)
   - **通知管理 / 通知中心** (`com.miui.notification`)
   - **设置** (`com.android.settings`)
   - **端侧AI通知总结 For HyperOS** (`io.github.an8andex.hyperdigest`，用于「关于」页读取框架信息与激活状态)
   - **小米 AI 服务** (`com.xiaomi.aiservice`，可选；仅玄戒芯片或小米 18 系列设备启用「小米系统模型」时勾选)
3. **软重启或重启手机**使 Hook 生效（更新版本若涉及系统 Hook 变更，软重启一次即可）。

### 第二步：准备端侧模型
- **使用内置 MNN 本地模型（默认）**：
  1. 打开 **端侧AI通知总结 For HyperOS**，进入「本地模型 › 端侧模型」。
  2. 选择下载源（国内网络推荐默认的**魔搭社区 ModelScope** 或 **HF-Mirror**）。
  3. 下载推荐的 **Qwen3.5-2B** 并设为当前模型；需要更小体积时可选 **Qwen3.5-0.8B**，也可直接点击「导入本地模型」导入手机上已有的 MNN-LLM 模型目录。
- **使用小米系统模型（仅玄戒芯片与小米 18 系列设备可选）**：勾选 `com.xiaomi.aiservice` 作用域并重启后，在首页「本地模型 › 推理后端」选择「小米系统模型」，待「模型状态」显示「可用」或「F1 可用」即可，无需下载 MNN 模型。

#### 预设端侧模型实测参考（小米 15 · 骁龙 8 至尊版）

| 模型（MNN INT4） | 下载大小 | 推理后端 | 进程峰值 RSS | 短通知摘要耗时 |
|---|---:|---|---:|---:|
| **Qwen3.5-2B（推荐）** | 约 1.27 GB | Hexagon NPU（模型主体与贪心采样） | 593.5 MiB | 408 毫秒 |
| **Qwen3.5-2B** | 同一份模型 | Vulkan GPU | 2,208 MiB | 2.72 秒 |
| **Qwen3.5-2B** | 同一份模型 | CPU | 1,725 MiB | 0.73 秒 |
| **Qwen3-4B-Instruct-2507（可选）** | 约 2.47 GB | Hexagon NPU（模型主体） | 约 117 MiB | 约 2.4 秒 |
| **Qwen3.5-0.8B（可选）** | 约 550 MB | Hexagon NPU + CPU | 299 MiB | 0.99 秒 |
| **Qwen3.5-0.8B** | 同一份模型 | Vulkan GPU | 1,020 MiB | 0.68 秒 |
| **Qwen3.5-0.8B** | 同一份模型 | CPU | 924 MiB | 0.36 秒 |

> 以上为小米 15（`SM8750`）实测中位数（同一条会议通知，耗时自模型就绪后算起，进程峰值 RSS 统计覆盖加载、摘要与分类阶段）。推荐的 `Qwen3.5-2B` 固定下载官方 C4 融合图，选择 Hexagon 时由 NPU 运行 Transformer 主体与贪心采样、CPU 负责分词与调度（导入相同官方图同样生效）；`0.8B` 使用 NPU 与 CPU 混合推理。

> Qwen3-4B-Instruct-2507 一行为小米 14（`SM8650` / Hexagon v75）实测：摘要耗时为模型就绪后的生成本体，取三次中位数；该预设自动模式按 Hexagon → CPU 运行，Vulkan 生成超时未启用。

### 第三步：按需调整功能与入口
- **AI 摘要 / 重要通知**：默认开启，可在首页一键开关或进入「摘要触发设置」调整触发参数。
- **AI 概括**：默认关闭，在首页「AI 概括」栏目开启后，可随时调节「亮屏时概括」与「触发字数门槛」。
- **噪音过滤**：默认关闭，开启后自动在后台将纯广告收纳至通知中心底部的「推广通知」。
- **减少干扰**：可在首页开启、点击「添加到控制中心」添加快捷磁贴，或在展开的 HyperOS 音量面板第三行直接开关并拖动定时。
- **光效风格与「关于」页**：在首页底部「其他」切换光效风格，或进入「关于」页配置系统设置入口、隐藏桌面图标、检查更新与导出诊断日志。

---

## 隐私与安全

- **100% 本地离线推理**：无论是默认内置的 MNN-LLM（Qwen3.5），还是玄戒芯片与小米 18 系列设备可选的小米系统离线模型（MiMo / 端侧 F1），通知分类、折叠组摘要与单条概括均在设备本地完成，通知原文绝不离开本机。
- **极简按需联网**：仅在手动下载预设 MNN 模型时访问所选模型仓库（ModelScope / HF-Mirror / Hugging Face），以及手动点击「检查更新 / 下载更新」时访问 GitHub；通知处理链路全程零联网。
- **进程与权限隔离**：MNN 模型权重与推理引擎隔离在独立 `:inference` 进程，不占用 `system_server` 内存；跨进程配置与推理接口按调用方 UID 严格校验权限，导出运行日志时自动隐藏通知标题。

---

## 常见问题（FAQ）

**Q：支持 HyperOS 2 / HyperOS 3 或 Android 15 / 16 吗？**
A：当前仅在 **HyperOS 4 / Android 17** 完成端到端实测，**不保证更低版本系统或非 HyperOS 4 设备的兼容性**。部分深度 Hook（如音量面板第三行、超级岛流光、状态栏图标过滤、推广通知折叠页与重要通知合卡）强依赖 HyperOS 4 对应组件签名；不匹配项会自动降级，但无法保证全部特性可用。

**Q：支持哪些芯片的 NPU 或 GPU 加速？可以强制只用 CPU 吗？**
A：可以在首页 **「本地模型 › MNN 硬件后端」** 直接选择 `自动`、`Hexagon NPU`、`Vulkan GPU` 或 `CPU`。高通骁龙 8 Gen 3（`v75`）与 `v79` 及以上平台默认自动优先使用 Hexagon，骁龙 8 Gen 2（`v73`）可手动尝鲜。天玑、玄戒等平台使用 MNN 时可尝试兼容的 Vulkan GPU 或回退至 CPU。

**Q：玄戒芯片或小米 18 系列如何启用小米系统模型？其他机型可以用吗？**
A：「小米系统模型」仅对玄戒芯片与小米 18 系列小米设备开放，其他机型默认使用 MNN 本地模型。符合条件的设备只需在 LSPosed 中勾选 `com.xiaomi.aiservice` 作用域并重启，然后在首页 **「本地模型 › 推理后端」** 切换为「小米系统模型」即可。若「模型状态」提示未下发，请切回 MNN 本地模型；小米 15S Pro（`dijun`）满足前述版本与插件条件时会自动使用端侧 F1。

**Q：刚重启或关闭常驻后首次收到通知时，为什么摘要、概括或重要通知识别需要等待一会儿？**
A：首页「本地模型」中的**始终加载 AI 模型**默认开启，模型就绪后常驻内存以减少等待；刚重启设备时仍需完成一次模型预加载。如果手动关闭该开关以节省内存，MNN 引擎会按需加载并在空闲 **3 分钟** 无推理后自动卸载，下次推理前需先冷加载。Hexagon 后端在算子空闲约 100 毫秒后会自动撤销高性能投票。

**Q：「AI 摘要」和「AI 概括」有什么区别？会互相冲突吗？**
A：不会冲突，两者互补：
- **AI 摘要（双星芒 `✦✦`）**：面向同一应用折叠起来的**多条通知组**，把整组消息汇总为 1–2 句。
- **AI 概括（单星芒 `✦`）**：面向**单条长通知**（包括独立通知和展开通知组后的长消息子卡），展开该条通知即可阅读完整原文。

**Q：开启「噪音过滤」后，附带优惠文案的取件码、订单或聊天会被误收走吗？**
A：提示词要求模型以通知主要用途为判据，不将附带优惠尾巴的取件码、订单物流、账单、日程与个人/群聊归为推广，分类结果完全由模型自主判断（不做硬编码关键词兜底）。若个别通知被误判，关闭「噪音过滤」时仍有效的已收纳通知会自动静默恢复到普通列表。

**Q：模型未就绪时开启「减少干扰」会怎样？它和系统「勿扰模式」有什么区别？**
A：模型未就绪时按 fail-closed 策略保持安静，行为等同于传统系统勿扰（完整保留系统勿扰允许的来电、闹钟与进行中事件）；模型就绪后自动恢复 AI 重要通知穿透补提醒。与只能按静态白名单放行的系统「勿扰模式」不同，「减少干扰」叠加了本地大模型语义判定，两者在控制中心与音量面板严格互斥，点按原生「勿扰模式」即可切回传统严格勿扰。

**Q：为什么需要 `com.miui.notification`、`com.android.settings` 与可选的 `com.xiaomi.aiservice` 作用域？**
A：`com.miui.notification` 用于运行时虚拟维持系统 AI 通知状态并屏蔽小米云端下载弹窗；`com.android.settings` 用于开启原生设置支持并在「设置 › 通知与状态栏」的「小米超级岛」下方注入可选入口；`com.xiaomi.aiservice` 仅在玄戒芯片或小米 18 系列设备选用「小米系统模型」时用于调用系统离线端侧推理。

---

## 从源码构建

本项目采用纯 **Java 17（`javac --release 17`）+ Android Framework 原生 View API + C++17 JNI（MNN-LLM）** 实现，**无 Gradle、无 Kotlin、无 AndroidX 依赖**，通过 [build.sh](build.sh) 直接调用 Android SDK `build-tools` 与 NDK 构建，兼容 **Windows Git Bash** 与 **Linux**。

### 前置依赖
- JDK 17+
- Android SDK：`platforms/android-36`、`build-tools/35.0.0`
- Android NDK：`28.2.13676358`（`clang++`，支持 `aarch64-linux-android24` 与 16KB 页对齐）
- CMake + Ninja（Windows Git Bash 从源码编 `libMNN.so` 时默认使用 Android SDK `cmake/3.22.1`）、GNU `patch` 与 Python 3
- MNN 源码（固定提交 `b0239771b07b317a258fbc384683bbd540741406`，默认路径 `$HOME/tmp/MNN`）

### 准备本地签名配置

`build.sh` **不会**自动生成密钥或回退到 `~/.android/debug.keystore`。请准备一个 JSON 签名配置文件（如 `signing-backup.json`，严禁提交入库），并通过 `SIGNING_CONFIG`（或 `SIGNING_DIR`）传入：

```json
{
  "keystore": "your-release.p12",
  "store_password": "your-store-password",
  "key_alias": "your-key-alias",
  "key_password": "your-key-password"
}
```

> 如需兼容旧密钥无缝覆盖升级，可在同一 JSON 中追加 `lineage`、`legacy_keystore`、`legacy_alias`、`legacy_password` 启用 APK Signature Scheme v3 签名轮换。

### 构建命令

```bash
# 默认构建 Debug 包 -> dist/LocalAiNotif-v<version>-debug.apk
SIGNING_CONFIG=/path/to/signing-backup.json bash build.sh

# 构建 Release 包（关闭调试）-> dist/LocalAiNotif-v<version>.apk
BUILD_TYPE=release SIGNING_CONFIG=/path/to/signing-backup.json bash build.sh
```

常用环境变量覆盖项：`BUILD_TYPE`、`ANDROID_SDK_ROOT` / `ANDROID_HOME`、`BUILD_TOOLS_VERSION`、`PLATFORM_API`、`ANDROID_JAR`、`NDK_VERSION`、`NDK_DIR`、`NDK_POSIX`、`MNN_DIR`、`MNN_LIB`（复用已编译的 `libMNN.so` 跳过 CMake）、`HEXAGON_OPS_DIR`、`SIGNING_DIR`、`DIST_DIR`、`BUILD_JOBS`、`PYTHON`。

### 重编 Hexagon DSP 算子库（可选）

仓库已在 `libs/hexagon/` 预置 Android FastRPC 接口库（`libMNN_htpops.so`）与 `v73 / v75 / v79 / v81 / v83 / v85` 六代 DSP 算子库，日常构建 APK 无需安装 Hexagon SDK。如需在 Linux 上自行重编：

- 设置 `MNN_DIR` 为发版流程锁定的 MNN 源码、`HEXAGON_SDK_ROOT` 为 SDK 根目录；设置 `ANDROID_NDK_HOME`（NDK r28c）可同时重编 Android 接口库：
  - `v73 / v75 / v79 / v81`（Hexagon SDK 6.4.0.2）：`bash tools/hexagon/build-ops.sh v73 v75 v79 v81`
  - `v83 / v85`（Hexagon SDK 6.7.0.0，配合 `HEXAGON_TOOLS_ROOT=…/tools/HEXAGON_Tools/21.0.04`）：`bash tools/hexagon/build-ops.sh v83 v85`
- 校验包内或目录中的全部 DSP 架构：`python3 tools/hexagon/verify.py <APK 或 jniLibs 目录>`
- **`v75` 专属补丁**：`v75` 构建会自动应用 `tools/hexagon/worker-pool-v75.patch`（为 FastRPC 调用线程与 HMX 队列预留 DSP 硬件线程，实机联调可在 DSP 日志中搜索 `LocalAiNotif v75 DSP workers` 核对 `detected` 与 `active`）以及 `tools/hexagon/HvxV75Compat.h`（通过 HVX qfloat 指令替代小米 14 上返回零的部分 HVX IEEE 指令）。

### 本地合约测试

```bash
# 运行 MiMoBroker / MiMoWorker / 玄戒与小米 18 系列机型判定 / F1 协议的宿主机合约测试
bash tests/run_mimo_contract_test.sh
```

### 仓库结构速览

| 路径 | 说明 |
|---|---|
| `src/io/github/internetbugs/localainotif/` | 纯 Java 17 模块源码（核心调度 `ModuleMain` / `NotificationSummaries` / `SummaryScheduler`；推理与引擎 `InferenceProvider` / `LlmEngine` / `Classifier` / `MiMoBroker` / `MiMoWorker` / `F1CreationHook` / `F1CreationClient`；SystemUI 与设置 Hook `SystemUi*` / `PrioritySectionFrame` / `PriorityShadeRevealAnimator` / `KeyguardZenRow` / `LockIslandPlacement` / `SettingsEntryHook`；HyperOS 原生设置与管理 `MainActivity` / `HyperSettingsUi` / `SummarySettingsActivity` / `ModelDownloadActivity` / `ModelCatalog` / `AboutActivity` / `LogExporter` / `ReleaseUpdate` 等） |
| `jni/` | MNN-LLM JNI 封装（`localai_llm_jni.cpp`）与 Hexagon 调度/贪心采样/投影桥接（`MnnHexagon.cmake`、`HexagonProjectionFactory.cpp`、`HexagonDispatch.hpp`、`HexagonGreedy.hpp`、`HexagonGreedy.patch`、`HexagonModelRoute.hpp`） |
| `libs/` | `libxposed-api-102.jar` 及 `libs/hexagon/` 下随 APK 打包的 FastRPC 接口库与 `v73 / v75 / v79 / v81 / v83 / v85` 六代 Hexagon DSP 算子库 |
| `res/` | 应用图标（含深色自适应图标）、中英文应用名与备份规则资源 |
| `tools/hexagon/` | Hexagon DSP 算子库构建脚本（`build-ops.sh`、`build-v79.sh`）、FastRPC 探测（`device.c`）、`v75` 补丁（`worker-pool-v75.patch`、`WorkerPoolV75.cmake`、`HvxV75Compat.h`）与包体校验（`verify.py`） |
| `tools/personal-test/` | Fork 本地构建脚本（`build-lite.sh`、`patch-axml.py`） |
| `tools/` | 调试与脚本辅助工具（`adbw.sh`、`retry.sh`） |
| `tests/` | 宿主机合约测试（`MiMoWorkerContractTest.java`、`run_mimo_contract_test.sh`） |
| `META-INF/xposed/` | `libxposed` API 102 模块元信息、入口类列表与 6 项静态作用域 |
| `docs/design.md` · `AGENTS.md` | 现行架构设计、Hook 符号清单与 HyperOS UI 开发指引 |

---

## 致谢

- [MNN](https://github.com/alibaba/MNN) — 阿里开源高性能端侧推理引擎
- [Qwen3.5（0.8B / 2B）](https://huggingface.co/Qwen) — 通义千问端侧开源大模型（MNN 量化由 [taobao-mnn](https://huggingface.co/taobao-mnn) / [ModelScope MNN](https://www.modelscope.cn/organization/MNN) 提供）
- [LSPosed / libxposed](https://github.com/LSPosed/LSPosed) — 现代 Android ART Hook 框架
- 早期部分通知分组写回与视图注入思路参考了开源社区实践（`HyperAiNotificationCloud`）

---

## 开源协议

本项目采用 [GNU General Public License v3.0 (GPL-3.0)](LICENSE) 协议开源。
