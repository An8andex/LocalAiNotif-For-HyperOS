# 模块界面翻译

模块支持简体中文（`zh-CN.json`）、繁体中文（`zh-Hant.json`）、英语（`en.json`）、日语（`ja.json`）和韩语（`ko.json`）。未匹配到支持的语言时使用英文。通知原文、模型指令和外部更新说明独立于界面语言。

跟随系统时，中文优先按语言标签中的 `Hans`（简体）或 `Hant`（繁体）匹配。未指定字形时，台湾、香港、澳门的中文使用繁体，其他中文使用简体。「模块语言」只控制界面。单条概括和分组摘要按通知原文的语言生成。

## 修改文案

- 在对应语言的 JSON 中修改译文。键名采用小写字母、数字和下划线。保留格式参数和换行符。
- 新增文案时，先在 `en.json` 添加键，再补充其他语言。Java 代码用 `Messages.MODULE_LANGUAGE.get()` 读取当前译文，用 `Messages.DOWNLOAD_PROGRESS.format(name, percent)` 填入参数。长时间保存的提示可用 `Messages.IMPORT_SUCCESS.withArgs(name)`，显示时再调用 `get()`。
- 格式支持 `%s`、`%d`、`%02x` 和字面百分号 `%%`。需要换序时可写成 `%2$d%% %1$s`。

## 添加语言

1. 复制 `en.json`，使用 BCP 47 标签命名文件，例如 `fr.json`。把 `_name` 写成该语言的自称，例如 `Français`。
2. 在 `res/xml/locales_config.xml` 增加对应的 `<locale android:name="fr" />`。模块语言菜单按此文件的顺序生成，第一项固定为跟随系统。
3. 为 Android 系统读取的应用名、模块说明和磁贴名称添加对应的 `res/values-fr/strings.xml`，参考 `res/values-en/strings.xml`。系统在选择磁贴时可能还没有启动模块。
4. 在仓库根目录执行 `python tools/i18n.py --strict` 和 `python -B tests/test_i18n.py`。日常构建会对缺少的翻译发出警告并回退到英文。严格检查会列出漏译并失败。重复键、未知键或参数不匹配均会阻止构建。

`build.sh` 与 `tests/run_mimo_contract_test.sh` 都会自动生成并编译文案和版本常量。单独运行 `javac` 编译项目时，先运行 `python tools/i18n.py build/locale-check/Messages.java` 和 `python tools/generate_version.py build/locale-check/ModuleVersion.java`，再将这两个文件加入编译输入。生成文件无需提交。
