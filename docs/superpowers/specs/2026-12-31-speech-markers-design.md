# 多音字与停顿标记（语音标注）设计

日期：2026-12-31

## 1. 背景与目标

用户希望在输入文本里**手动打标记**解决两个朗读问题：

1. **多音字读音**：在原字后面的括号里写一个读音准确的同音字，合成时用括号里的字替换原字。
2. **停顿控制**：在需要停顿的位置打 `[停]`（短停）或 `[停停]`（长停），合成时替换成标点产生停顿。

硬性要求：

- 标记只在**编辑阶段**可见；**生成成功后**，输入框、歌词（SYLT / LRC / USLT）、导出文本、云端原文、音频库里**一律看不到标记**，文本长度按干净文本计算，不会变长、不会多出字符。
- 标记不被念出来，不影响断句与逐词高亮定位。
- 标记解析与替换全部在 App 端完成，送给 TTS 的是一份**纯文本合成文本**：微软直连与**老夏语音工坊都支持**（老夏没有逐词时间戳，时间轴仍走估算，但映射规则一致）。

## 2. 实测依据（2026-12-31 对 Edge 直连端点探测）

使用 App 相同的鉴权与协议对 `speech.platform.bing.com/.../edge/v1` 实测：

| 方案 | 结果 |
|---|---|
| SSML `<break>` / `<phoneme>` / `<say-as>` / `<emphasis>` / `<sub>` | 全部被拒：`close 1007 SSML is invalid`，零音频。直连端点只接受 `<voice>` / `<prosody>` 等极少数标签 |
| 纯文本 `#`、`*` | 会被念出来（多出词、时长变长），不可用 |
| 纯文本 `，` `、` 空格（中间无标点处） | 词间间隔约 0.24 秒 |
| 纯文本 `。`、换行 `\n`、`；`、`\|` | 词间间隔约 0.56 秒 |
| 重复标点（`。。`、`，，`） | 不叠加，和单个一样 |

结论：多音字只能走**同音字替换**；停顿只能走**标点替换**（两档）。

## 3. 标记语法（权威定义）

标记括弧形态故意分开：多音字用圆括号 `()` / `（）`，停顿时用方括号 `[]` / `［］`。

### 3.1 多音字：`原字(同音字)`

- 形式：一个汉字 + 左括号 + **恰好一个汉字** + 右括号。
- 半角 `(` `)` 与全角 `（` `）` 均识别，左右可混用（按 `(`/`（` 与 `)`/`）` 配对）。
- 括号内为真实读音对应的同音字，建议用户选**声调一致、本身单音、常用**的字。
- 效果：
  - 合成文本：原字被括号里的字替换。
  - 显示文本：保留原字，删掉括号及里面的字。
  - 字符映射：合成的那一个字映射回原字在显示文本中的位置。

示例：

| 编辑文本（raw） | 显示文本（display） | 合成文本（synth） |
|---|---|---|
| `重(崇)庆` | `重庆` | `崇庆` |
| `长(常)大(代)` | `长大` | `常代` |
| `重（崇）庆` | `重庆` | `崇庆` |

### 3.2 停顿：`[停]` / `[停停]`

- `[停]`（半角或全角方括号）→ 合成时替换为 `，`（短停）。
- `[停停]` → 合成时替换为 `。`（长停）。
- 显示文本：删除标记，不额外补标点。
- 合成文本：标记位置放一个标点，该位置无对应显示字符（映射值为 -1），不参与高亮，但真实时间轴里的停顿由 Edge 返回的 WordBoundary 天然体现。

示例：

| 编辑文本（raw） | 显示文本（display） | 合成文本（synth） |
|---|---|---|
| `今天天气很好[停]我们出去玩` | `今天天气很好我们出去玩` | `今天天气很好，我们出去玩` |
| `第一句[停停]第二句` | `第一句第二句` | `第一句。第二句` |

### 3.3 转义与未匹配内容

- 反斜杠 `\` 紧跟 `(`、`（`、`[`、`［`、`\` 时：`\` 被消耗，后面的字符按普通文字保留在显示文本与合成文本中（用于正文里确实要写 `重(崇)` 这类字面量）。其他位置的 `\` 原样保留（例如路径 `C:\dir` 不变）。
- 不满足上述结构的写法一律**原样保留**为普通文本，例如：`好(abc)`、`好(你好)`、`[停停停]`、`[其他]`、`(崇)`、`重()` 都不当作标记，显示与合成一致。
- 解析从左到右扫描；不识别嵌套。

### 3.4 解析优先级

扫描到当前位置时：

1. 若为 `\` 且下一字符属于可转义集合 → 输出字面量，跳过两字符。
2. 若为 `[` / `［` → 尝试匹配 `停` / `停停` + 对应右方括号；匹配成功按停顿标记输出，否则原样输出当前字符。
3. 若当前为汉字且下一字符为 `(` / `（` → 尝试匹配“括号内恰好一个汉字 + 对应右括号”；匹配成功按多音字标记输出，否则原样输出当前字符。
4. 其余字符原样输出。

## 4. 文本模型：`SpeechMarkup`

新增纯 Java 类 `app/src/main/java/io/github/myapp/SpeechMarkup.java`（无 `android.*` 依赖，可直接 JVM 单测）：

```java
public final class SpeechMarkup {
    public static final class Result {
        public final String rawText;       // 带标记原文
        public final String displayText;   // 干净文本（界面/歌词/导出/云端）
        public final String synthText;     // 送合成文本
        public final int[] synthToDisplay; // 长度 == synthText.length()；-1 表示停顿标点
        public final int polyphoneCount;
        public final int pauseCount;
        public boolean hasMarkers();
    }
    public static Result parse(String rawText);
}
```

约定：

- `synthToDisplay[j]` = 合成文本下标 `j` 的字符对应的**显示文本**字符下标；停顿标点为 `-1`。汉字为 BMP 单 char，全部用 UTF-16 下标即可。
- 无标记时：`displayText == synthText == rawText`，`synthToDisplay[j] == j`。
- 解析结果为空显示文本（全是标记）时按空文本处理。

## 5. 合成与映射集成

### 5.1 统一入口

所有涉及“文本 → 合成 / 显示 / 歌词 / 映射”的路径先调用一次 `SpeechMarkup.parse(raw)`：

- 分段（`splitText` / `splitTextChecked`）对 **synthText** 进行，500 / 1500 字上限按 `synthText.length()` 计算；已不存在会被切断的复合标记。分段时记录每段在 synthText 中的起始下标。
- 每段在显示文本中的起始位置：从该段 synth 起始下标向后找第一个 `synthToDisplay >= 0` 的映射；找不到时取显示文本末尾。
- 批量合成与流式合成使用同一套构造与映射规则。

### 5.2 词边界 → 显示字符位置

现状：`StreamWordMapper` 与 `MainActivity` 批量合并都用 `fullText.indexOf(word, textCursor)` 在**原文**里顺序查词。改为：

1. 在 **synthText** 中从游标顺序查找 WordBoundary 返回的词（`synthText.indexOf(word, synthCursor)`）。
2. 命中的 synth 起始下标 `s` 通过 `synthToDisplay` 映射到显示下标 `d`（若 `-1`，向后找第一个非 -1）。
3. 游标推进到 `s + word.length()`；输出边界 `{startMs, endMs, d}`。

实现：

- 抽出纯 Java 辅助类（如 `MarkerBoundaryMapper`）供批量和流式共用并单测；`StreamWordMapper` 改为持有 `SpeechMarkup.Result`（或 synthText + synthToDisplay），接口尽量兼容现有调用方与测试。
- 批量合并中所有字符位置（`mergedWordBoundaries[*][2]`、`lastChar > fullLen * 0.5` 兜底、时间比例兜底）都以**显示文本长度**为准。
- `TtsTiming.estimate`（老夏估算时间轴）只用于老夏线路，输入为显示文本，位置即显示下标。
- `mergedWordBoundaries` 的字符位置、`findCharPosByTime`、`highlightSentenceAt`、当前句高亮与滚动全部继续按显示文本下标工作，无需感知标记。
- 平均/兜底对齐（`alignByRatioIfNeeded`、时间比例均分）同样用显示文本长度。

### 5.3 流式路径

- `MainActivity` 启动流式会话前：`SpeechMarkup.parse(raw)`，传 `displayText` 作为会话的全文（用于映射/高亮/结束后写歌词与映射表），传按 synthText 切好的 `pieces` 给 `StreamingSession`。
- 流式 mapper 使用上述 synth → display 映射；`onAllSegmentsReceived` 后写 `.ttsmap`、歌词、云端同步用 `displayText` 与显示坐标边界。
- `StreamingSession` 构造参数扩展或在内部持有 `SpeechMarkup.Result`；原有单测同步更新并补带标记用例。

### 5.4 老夏线路

- 老夏线路（含工坊专属音色、自动回退判断）**与微软直连用同一份 synthText** 合成——同音字替换和标点停顿都是纯文本，老夏接口读起来和普通文本完全一样，不需要它认识标记语法。
- 老夏没有 WordBoundary，合并阶段走 `TtsTiming.estimate`：在 **synthText** 上估算（停顿标点带权重，时长更贴近真实），再把每个 token 的起始字符位置经 `synthToDisplay` 映射回显示文本下标；映射为 -1 的纯停顿标点 token 不作为独立高亮词条输出（时间权重保留，位置并入下一个可映射词或跳过）。
- 老夏失败自动回退微软直连时文本不变（都是 synthText），每段时间/字符偏移都映射到同一显示文本，无需区分两套文本。
- 说明：老夏接口域名 `api.laxiaapp.dpdns.org` 在开发机 2026-12-31 无法解析，未能现场联调；逻辑上 App 端已把文本转成普通纯文本，需在能访问该域名的真机上按 7.2 验证。

### 5.5 试听

试听若使用输入文本，同样走 `SpeechMarkup.parse`：直连与老夏都用 synthText。

## 6. 界面、保存与缓存

### 6.1 编辑与生成后消失

- 编辑期间输入框保持带标记原文（raw），用户可增删改；字数统计 `tvCount` 显示 `displayText.length()`（干净文本字数）。
- 文本硬上限 `TextLimits` 对显示文本长度判断。
- **生成成功**后（批量/流式完成后统一处理）：把输入框内容替换为 `displayText`（不弹“文本已改动”确认）；同时把 raw 存入成员字段 `annotatedSourceText` 与独立持久化键（如 `session_source_raw`），供本会话/重启后重新生成时继续生效。
- 用户手动编辑输入框后：`annotatedSourceText` 失效，下一次生成按输入框当前内容重新 `parse`。
- 流式起播成功但后处理失败、批量生成失败/用户停止：不改输入框，保留 raw 标记。
- 试听、文本改动确认对话框、`audioSourceText` 校验：比较和展示使用 raw / display 的一致规则（见 6.3）。

### 6.2 显示用干净文本

以下位置一律使用 `displayText`（从 raw 解析，或生成成功后直接等于输入框文本）：

- 歌词：`LyricLines.split`、`LrcLyrics.buildText`、SYLT / USLT / PRIV 写入
- `.ttsmap` 文本内容与 `textLen`（`WordMapText.build(..., displayText, displayBoundaries)`）
- 云端同步的原文与映射表
- 音频库条目、标题、文件名（沿用导入 txt 名的逻辑）
- 导出/下载写标签时的歌词、原文

### 6.3 指纹、缓存签名与持久化

- `buildSignature`（下载复用缓存、`saveDownloadRecord`）、`textHash`（云端原文指纹）、`K_IMPORT_HASH`、`sessionTextHash`、`audioSourceText` 比较：一律基于**带标记源文本 raw**（无标记时 raw == display）。这样 `重(重)` 与 `重(崇)` 显示文本相同但签名不同，不会复用错音频。
- 生成成功后输入框变为 display，但 raw 保存在 `annotatedSourceText`：此时上述签名/校验仍取 `annotatedSourceText`（若其 `displayText` 与当前输入框内容一致），保证“生成后再下载/播放”仍命中同一个签名。
- 会话保存：新增独立键保存 `annotatedSourceText`（受 `TextLimits.MAX_SESSION_CHARS` 约束），输入框仍保存 display；重启恢复后两者配对恢复。
- 音频库加载（旧音频）：只恢复 display 原文与映射表，`annotatedSourceText` 置空；不影响旧行为。

## 7. 测试

### 7.1 单元测试（JVM，无 Android 依赖）

- `SpeechMarkupTest`：
  - 无标记时 display/synth/映射恒等。
  - 半角/全角/混用括号多音字；连续多音字；括号内多字、空括号、非汉字、无前置汉字等不匹配情况原样保留。
  - `[停]`、`[停停]`、全角方括号；`[停停停]`、`[其他]` 原样保留。
  - 转义 `\(` `\[` `\\`；普通反斜杠保留（如 `C:\dir`）。
  - display/synth 长度、`synthToDisplay` 全量断言；混合一段同时含多音字与停顿。
- `StreamWordMapperTest`：带替换字与停顿标点的全文，返回显示坐标；跨替换字的词；停顿标点不产生高亮。
- 边界映射辅助类测试：顺序查词推进、`-1` 映射跳过、找不到时的兜底。
- 签名/哈希相关测试（若为纯静态方法可直接测）：同一显示文本、不同同音字 → 签名不同。
- 现有 `LrcLyrics`/`LyricLines`/`WordMapText` 测试保持通过，确保干净文本行为不变。

### 7.2 手工验证（真机）

1. 输入 `重(崇)庆[停]很重要[停停]你听明白了吗`，生成 → 输入框/歌词/SYLT/LRC/导出 txt/云端原文均无 `(崇)`、`[停]`、`[停停]`，字数按“重庆很重要你听明白了吗”计算。
2. 播放高亮：`重` 字高亮位置正确，停顿处无错位。
3. 下载后重新加载音频库：歌词干净、高亮准确。
4. 改语速重新生成：标注仍生效（输入框已变干净但 raw 保留）。
5. 老夏线路（能访问接口时）：`重(崇)庆[停]很重要` 按“崇庆，很重要”朗读，标记不被念出，歌词干净，高亮位置正确（估算时间轴）。
6. 流式播放：同上 1–3 成立。
7. 同一显示文本两个不同同音字（如 `重(重)` vs `重(崇)`）：不会错误复用下载缓存。

## 8. 涉及文件

- 新增：`app/src/main/java/io/github/myapp/SpeechMarkup.java`
- 新增：边界映射辅助类（如 `MarkerBoundaryMapper.java`，具体命名以实现为准）
- 修改：`app/src/main/java/io/github/myapp/StreamWordMapper.java`
- 修改：`app/src/main/java/io/github/myapp/StreamingSession.java`
- 修改：`app/src/main/java/io/github/myapp/MainActivity.java`（解析入口、分段、批量/流式、显示清理、签名、会话保存、歌词/导出/云端）
- 修改：`README.md`（标记语法与限制说明）
- 新增测试：`SpeechMarkupTest.java`、`StreamWordMapperTest.java` 增补、边界映射测试

## 9. 明确不做（YAGNI）

- 精确秒数停顿（如 `[停2]` 停 2 秒）：需要拆段插静音，后续有需要再做。
- 拼音自动转同音字（用户直接写同音字）。
- SSML 标签方案（直连端点已实测拒绝）。
- 嵌套标记、多字括号注音。
