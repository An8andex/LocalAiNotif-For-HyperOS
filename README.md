# LocalAiNotif For HyperOS · Fork Edition

在 HyperOS 通知中心汇总折叠通知组，或提炼单条长通知。默认使用端侧 MNN，兼容的玄戒设备可选系统 MiMo，也可以为摘要和概括配置第三方 API。这个 Fork 基于上游 `v2.3.0`。 [上游源码与原版说明](https://github.com/InternetBugs/LocalAiNotif-For-HyperOS/tree/v2.3.0)

![分组摘要、长通知概括与重要通知专区示意](docs/images/demo-summary-priority.png)

## 下载与安装

现有安装包是 `2.3.0-fix.1`（`versionCode 32`）。该 APK 来自提交 `348e87e`，本分支后续的源码修复尚未打入该安装包。 [下载测试 APK](https://raw.githubusercontent.com/An8andex/LocalAiNotif-For-HyperOS/348e87e479a89a46ce40354ecfdd9407627e15b9/releases/LocalAiNotif-v2.3.0-fix.1.apk)

1. 在目标环境 **HyperOS 4 / Android 17 / ARM64** 上，使用支持 `libxposed` API 102 的 LSPosed。其他系统版本的兼容性待验证。
2. 安装 APK，在 LSPosed 中启用模块。勾选系统框架、系统界面、通知管理、设置和模块自身的推荐作用域。使用 MiMo 时，再勾选小米 AI 服务（`com.xiaomi.aiservice`）。 [完整作用域列表](META-INF/xposed/scope.list)
3. 重启设备，在模块「关于」页核对激活状态。从上游官方版切换时，请先备份本地模型和配置。Android 覆盖安装要求签名兼容，Fork 测试包使用独立签名。

## 选择推理引擎

| 引擎 | 配置方法 | 功能 |
| --- | --- | --- |
| **本地 MNN（默认）** | 在「端侧模型」中下载或导入 MNN-LLM 模型。支持自动选择 Hexagon NPU、Vulkan GPU 或 CPU，也可手动指定。 | 分组摘要、长通知概括、端侧分类 |
| **系统 MiMo** | 在兼容的玄戒设备上启用小米 AI 服务作用域，重启后选择「系统 MiMo」。 | 分组摘要、长通知概括、端侧分类 |
| **第三方 API** | 在「第三方 API」页填写 HTTPS 地址、模型名称和密钥，再切换摘要引擎。 | 分组摘要、长通知概括。暂停新通知的 AI 分类 |

- **AI 摘要**汇总同一应用的折叠通知组。**AI 概括**提炼一条长通知，可在首页单独开启。
- **重要通知识别、推广收纳和「减少干扰」的 AI 放行**依赖端侧分类。选用第三方 API 时，「减少干扰」继续使用系统勿扰规则，已下载的本地模型文件会保留。
- **自定义提示词**用于摘要和概括，留空可恢复内置提示词。API 设置还支持最大输出 Token、温度和向兼容服务请求关闭思考。

## 第三方 API 与通知隐私

选择第三方 API 后，模块会把用于生成摘要或概括的通知标题、正文等内容发给配置的服务商。服务商可能按量收费。通知需要留在设备上时，请选择本地 MNN 或系统 MiMo。

当前分支支持填写 HTTPS 域名、`/v1` 基础地址或完整的 Chat Completions 地址。域名和 `/v1` 地址会自动补全为 `/v1/chat/completions`。密钥经 Android Keystore 加密后保存在本机。在密钥输入框填写 `clear` 可删除已保存的密钥。切换到不同的主机或端口后，需要为新服务重新填写密钥。

## 近期源码修复与待验证项

- 修复 API 密钥清除、HTTPS 地址补全、首页引擎与配置状态显示，以及「关闭思考」保存失败后的开关回滚。
- API 设置保存后会通知系统进程刷新配置。分组摘要和长通知概括会重新判断缓存，配置刷新后到达的旧结果会被丢弃。
- 修复切换引擎时分类选择与实际分派可能使用不同配置的竞态。旧版构建脚本遇到版本不匹配时会保留已有输出。
- 通知卡片在部分 HyperOS 版本的折叠堆叠下可能出现光圈重叠、底边缺失或错位。测试通知可检查推理和正文回写，分组摘要、长通知概括以及 SystemUI 展示仍需分别实机验证。

## 构建与反馈

项目使用 Java 17、Android Framework 原生 View 和 C++ JNI。个人测试构建复用经过校验的上游 `v2.3.0` APK 资源、原生库和 Xposed 元数据。需要 JDK 17+、Android API 36、R8/D8（已验证 `8.9.35`）、apksigner、zipalign、Python 3 和外部签名材料。 [构建说明](FORK_README.md) · [个人测试构建脚本](tools/personal-test/build-lite.sh) · [架构与开发指引](docs/design.md)

源码修复已通过 Java 全量编译、D8 和四套离线回归测试。报告问题时请附机型、HyperOS 与 Android 版本、所选引擎和复现步骤。光圈问题可附折叠与展开截图，提交前请遮住通知正文、密钥与账号。 [提交 Issue](https://github.com/An8andex/LocalAiNotif-For-HyperOS/issues)

## 许可与致谢

感谢上游作者及 MNN、Qwen、LSPosed 社区。此 Fork 沿用 GPL-3.0。 [许可证](LICENSE)
