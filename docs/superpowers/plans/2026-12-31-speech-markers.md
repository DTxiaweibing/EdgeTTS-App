# Edge TTS App 多音字注音与停顿标记 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 编辑时支持多音字 `重(崇)` 与停顿 `[停]` / `[停停]` 标记；合成时按标记读音/停顿；生成成功后输入框、歌词（SYLT/LRC/USLT）、导出文本、云端原文、音频库全部只显示干净文本（标记不可见、字数按干净文本算、高亮不错位）。

**Architecture:** 新增两个纯 Java 组件：`SpeechMarkup`（raw → display/synth 与字符映射）与 `MarkerBoundaryMapper`（synth 词 → display 下标，跳过纯停顿标点）。批量合成与流式合成在入口统一 `parse`，对 `synthText` 分段并送往微软直连/老夏语音工坊；WordBoundary 与老夏估算时间轴都经映射器转成显示坐标。`MainActivity` 只做最小接线：生成成功后把输入框替换为 `displayText`，并把 `rawText` 存入 `annotatedSourceText` + 持久化键，供再次生成/缓存签名/校验继续使用。全部字段/决策以 spec 为准：`docs/superpowers/specs/2026-12-31-speech-markers-design.md`。

**Tech Stack:** Java 17、Android minSdk 28 / targetSdk 34 / compileSdk 36、现有 libs（`Java-WebSocket-1.6.0.jar`、`fastjson-1.2.83.jar`、`tts-edge-java-1.3.3.jar`、`ffmpeg-kit-audio.jar`）、JUnit 4.13.2；不新增第三方依赖。

**Spec:** `docs/superpowers/specs/2026-12-31-speech-markers-design.md`

## Global Constraints

- 函数 ≤ 50 有效行（R2）；新文件 ≤ 500 行（R3）；不吞异常（R6）；新逻辑带 JUnit 测试、禁止 sleep（R13）。
- `MainActivity.java` 已带 `standards-exempt`（前 5 行），只做最小接线，新增 helper 方法保持短小（≤ 30 行）；不在里面写解析算法。
- 纯 Java 类（`SpeechMarkup` / `MarkerBoundaryMapper` / `StreamWordMapper` / `WordMapText` / `StreamingSession`）不得 import `android.*`。
- 无标记文本行为必须与改动前完全一致：`displayText == synthText == rawText`，`synthToDisplay[j] == j`，旧 `.ttsmap` 指纹仍匹配。
- 测试命令（PowerShell，仓库根 `D:\EdgeTTS-App`）：
  `$env:GRADLE_USER_HOME='D:\EdgeTTS-App\.gradle-home'; cd D:\EdgeTTS-App; .\gradlew.bat --no-daemon -q testDebugUnitTest`
  单测加 `--tests "io.github.myapp.XxxTest"`。
- 工作区未跟踪的 `.gradle-home/`、`aapt2-test.exe` 不要 `git add`；提交只显式列出文件。
- 所有 `setText` 到输入框的位置除“会话恢复”和“生成成功提交”外，都要把 `annotatedSourceText = null`，防止旧标注张冠李戴。

## Review Focus

1. **解析优先级**：`\` 转义 → `[停]`/`[停停]` → `汉字(汉字)` → 普通字符；不匹配原样保留；不嵌套；仅 BMP 单 `char` 汉字。
2. **映射**：`synthToDisplay` 长度等于 `synthText.length()`；停顿标点为 `-1`；`mapWord` 命中纯 `-1` 区间返回 `-1`（不产生高亮条目）；比例兜底用 **display 长度**。
3. **缓存/指纹**：签名与 `.ttsmap` 首行指纹基于 raw（`WordMapText` 新 overload 的 hashSourceText）；原文 Base64 与长度仍是 display；`重(重)` 与 `重(崇)` 不得复用同一产物。
4. **输入框清理时机**：仅批量成功、流式后处理成功（`postCompleteOnUi`）调用 `commitDisplayAfterSuccess`；失败/用户停止/流式回退（`promoteRawFallback`）不改输入框。
5. **干净输出**：歌词 SYLT/LRC/USLT、`.ttsmap` 原文、云端 `text`/`textLen`、导出、`audioSourceText` 比较全部走 display/raw 规则，无 `(崇)`、`[停]` 泄漏。
6. **老夏线路**：与直连共用同一份 `synthText`；估算在 `chunk.synthText` 上做，token 经映射器转 display，纯停顿 token 跳过。

---

### Task 1: `SpeechMarkup` 标记解析与文本模型

**Files:**
- Create: `app/src/main/java/io/github/myapp/SpeechMarkup.java`
- Create (test): `app/src/test/java/io/github/myapp/SpeechMarkupTest.java`

**Interfaces:**
- Produces:
  - `public final class SpeechMarkup`
  - `public static final class Result`：
    - `public final String rawText;`
    - `public final String displayText;`
    - `public final String synthText;`
    - `public final int[] synthToDisplay;`（长度 == `synthText.length()`，停顿标点为 `-1`）
    - `public final int polyphoneCount;`
    - `public final int pauseCount;`
    - `public boolean hasMarkers()`（`polyphoneCount > 0 || pauseCount > 0`）
    - `public int displayIndexFor(int synthIndex)`（向后找第一个非 -1 映射，找不到返回 `displayText.length()`）
    - `public int displayEndFor(int synthStart, int synthEndExclusive)`（向前找最后一个非 -1 映射并 +1；整段无映射返回 `displayIndexFor(synthStart)`）
    - `public String synthPrefixForDisplay(int maxDisplayChars)`（预览截断用：保留映射到的显示下标 `< maxDisplayChars` 的 synth 前缀）
    - `public int rawIndexForDisplay(int displayIndex)`（显示下标 → raw 起始下标；`<=0` 返回 0；`>=displayText.length()` 返回 `rawText.length()`；流式收完前输入框仍是 raw 时高亮定位用）
  - `public static SpeechMarkup.Result parse(String rawText)`（null 当 `""`）
- 解析规则（从左到右，见 spec 3.1–3.4）：
  1. `\` 后紧跟 `(`、`（`、`[`、`［`、`\`：吃掉 `\`，后一字符按字面量同时写入 display/synth；其他位置的 `\` 原样保留。
  2. `[`/`［`：匹配 `停`+对应右方括号（`[`→`]`、`［`→`］`）→ synth `，`、map `-1`、`pauseCount++`；匹配 `停停`+对应右方括号 → synth `。`、map `-1`、`pauseCount++`。不匹配则当前 `[` 当普通字符。
  3. 当前字符是 BMP 汉字（`Character.UnicodeScript.of(c) == Character.UnicodeScript.HAN`）且下一字符是 `(`/`（`，且再下一字符是汉字，且再下一字符是 `)`/`）`：display 写原字、synth 写括号内字、map 指向该原字的 display 下标、`polyphoneCount++`、前进 4 字符。不匹配则当前汉字当普通字符（后续括号继续按字面量扫描）。
  4. 其余字符同时写入 display/synth，map 指向同一个 display 下标。
  5. 最终 `displayText` 为空（全是停顿标记）时：`synthText = ""`、`synthToDisplay = new int[0]`。
- 显示字符 → raw 起止下标在解析时记录（转义字符 start=i/end=i+2、多音字原字 start=i/end=i+1、普通字符 start=i/end=i+1），供 `rawIndexForDisplay` 使用。

- [ ] **Step 1: 写失败测试** `SpeechMarkupTest.java`

```java
package io.github.myapp;

import org.junit.Test;
import static org.junit.Assert.*;

public class SpeechMarkupTest {

    @Test public void plainTextIsIdentity() {
        SpeechMarkup.Result r = SpeechMarkup.parse("你好，世界！");
        assertEquals("你好，世界！", r.rawText);
        assertEquals("你好，世界！", r.displayText);
        assertEquals("你好，世界！", r.synthText);
        assertArrayEquals(new int[]{0, 1, 2, 3, 4, 5}, r.synthToDisplay);
        assertEquals(0, r.polyphoneCount);
        assertEquals(0, r.pauseCount);
        assertFalse(r.hasMarkers());
        assertEquals(0, r.rawIndexForDisplay(0));
        assertEquals(6, r.rawIndexForDisplay(6));
    }

    @Test public void nullAndEmptyBecomeEmpty() {
        SpeechMarkup.Result r = SpeechMarkup.parse(null);
        assertEquals("", r.rawText);
        assertEquals("", r.displayText);
        assertEquals("", r.synthText);
        assertEquals(0, r.synthToDisplay.length);
        assertFalse(r.hasMarkers());
    }

    @Test public void polyphoneReplacesInSynthAndHidesParenInDisplay() {
        SpeechMarkup.Result r = SpeechMarkup.parse("重(崇)庆");
        assertEquals("重庆", r.displayText);
        assertEquals("崇庆", r.synthText);
        assertArrayEquals(new int[]{0, 1}, r.synthToDisplay);
        assertEquals(1, r.polyphoneCount);
        assertTrue(r.hasMarkers());
        assertEquals(0, r.rawIndexForDisplay(0));
        assertEquals(4, r.rawIndexForDisplay(1));
        assertEquals(5, r.rawIndexForDisplay(2));
    }

    @Test public void fullWidthAndMixedParensAccepted() {
        SpeechMarkup.Result r = SpeechMarkup.parse("重（崇）庆长(常）大（代)");
        assertEquals("重庆长大", r.displayText);
        assertEquals("崇庆常代", r.synthText);
        assertArrayEquals(new int[]{0, 1, 2, 3}, r.synthToDisplay);
        assertEquals(3, r.polyphoneCount);
    }

    @Test public void consecutivePolyphonesMapSequentially() {
        SpeechMarkup.Result r = SpeechMarkup.parse("长(常)大(代)");
        assertEquals("长大", r.displayText);
        assertEquals("常代", r.synthText);
        assertArrayEquals(new int[]{0, 1}, r.synthToDisplay);
        assertEquals(2, r.polyphoneCount);
    }

    @Test public void invalidPolyphoneKeptLiteral() {
        String[] cases = {"好(abc)", "好(你好)", "(崇)", "重()", "A(崇)", "好（崇", "好(崇"};
        for (String s : cases) {
            SpeechMarkup.Result r = SpeechMarkup.parse(s);
            assertEquals(s, r.displayText);
            assertEquals(s, r.synthText);
            assertEquals(0, r.polyphoneCount);
            assertFalse(r.hasMarkers());
        }
    }

    @Test public void pausesBecomePunctuationInSynthAndVanishInDisplay() {
        SpeechMarkup.Result r = SpeechMarkup.parse("今天天气很好[停]我们出去玩[停停]好");
        assertEquals("今天天气很好我们出去玩好", r.displayText);
        assertEquals("今天天气很好，我们出去玩。好", r.synthText);
        assertArrayEquals(new int[]{0, 1, 2, 3, 4, 5, -1, 6, 7, 8, 9, 10, -1, 11},
            r.synthToDisplay);
        assertEquals(2, r.pauseCount);
        assertEquals(0, r.polyphoneCount);
        assertTrue(r.hasMarkers());
    }

    @Test public void fullWidthBracketsWork() {
        SpeechMarkup.Result r = SpeechMarkup.parse("第一句［停］第二句［停停］第三句");
        assertEquals("第一句第二句第三句", r.displayText);
        assertEquals("第一句，第二句。第三句", r.synthText);
        assertEquals(2, r.pauseCount);
    }

    @Test public void invalidPauseKeptLiteral() {
        String[] cases = {"[停停停]", "[其他]", "[停", "[停］x", "停]"};
        for (String s : cases) {
            SpeechMarkup.Result r = SpeechMarkup.parse(s);
            assertEquals(s, r.displayText);
            assertEquals(s, r.synthText);
            assertEquals(0, r.pauseCount);
            assertFalse(r.hasMarkers());
        }
    }

    @Test public void escapesKeepLiteralCharacters() {
        SpeechMarkup.Result a = SpeechMarkup.parse("重\\(崇)");
        assertEquals("重(崇)", a.displayText);
        assertEquals("重(崇)", a.synthText);
        assertEquals(0, a.polyphoneCount);
        assertFalse(a.hasMarkers());

        SpeechMarkup.Result b = SpeechMarkup.parse("\\[停]");
        assertEquals("[停]", b.displayText);
        assertEquals("[停]", b.synthText);
        assertEquals(0, b.pauseCount);

        SpeechMarkup.Result c = SpeechMarkup.parse("a\\\\b");
        assertEquals("a\\b", c.displayText);
        assertEquals("a\\b", c.synthText);
        assertArrayEquals(new int[]{0, 1, 2}, c.synthToDisplay);

        SpeechMarkup.Result d = SpeechMarkup.parse("C:\\dir");
        assertEquals("C:\\dir", d.displayText);
        assertEquals("C:\\dir", d.synthText);
        assertArrayEquals(new int[]{0, 1, 2, 3, 4, 5}, d.synthToDisplay);

        SpeechMarkup.Result e = SpeechMarkup.parse("重\\［停]");
        assertEquals("重［停]", e.displayText);
        assertEquals("重［停]", e.synthText);
    }

    @Test public void mixedMarkersMapSynthToDisplayAndPauseIsUnmapped() {
        SpeechMarkup.Result r = SpeechMarkup.parse("重(崇)庆[停]很重要[停停]你听明白了吗");
        assertEquals("重庆很重要你听明白了吗", r.displayText);
        assertEquals("崇庆，很重要。你听明白了吗", r.synthText);
        assertEquals(1, r.polyphoneCount);
        assertEquals(2, r.pauseCount);
        assertArrayEquals(new int[]{0, 1, -1, 2, 3, 4, -1, 5, 6, 7, 8, 9, 10},
            r.synthToDisplay);
        assertEquals(0, r.displayIndexFor(0));
        assertEquals(2, r.displayIndexFor(2));
        assertEquals(5, r.displayIndexFor(6));
        assertEquals(11, r.displayIndexFor(13));
        assertEquals(2, r.displayEndFor(0, 2));
        assertEquals(2, r.displayEndFor(2, 3));
        assertEquals("崇庆，", r.synthPrefixForDisplay(2));
        assertEquals(4, r.rawIndexForDisplay(1));
        assertEquals(8, r.rawIndexForDisplay(2));
        assertEquals(15, r.rawIndexForDisplay(5));
        assertEquals(r.rawText.length(), r.rawIndexForDisplay(r.displayText.length()));
    }

    @Test public void allMarkersProducesEmptyTexts() {
        SpeechMarkup.Result r = SpeechMarkup.parse("[停][停停]");
        assertEquals("", r.displayText);
        assertEquals("", r.synthText);
        assertEquals(0, r.synthToDisplay.length);
        assertEquals(2, r.pauseCount);
        assertTrue(r.hasMarkers());
        assertEquals("", r.synthPrefixForDisplay(5));
        assertEquals(0, r.rawIndexForDisplay(0));
    }
}
```

- [ ] **Step 2: 跑测试确认失败**

Run: `$env:GRADLE_USER_HOME='D:\EdgeTTS-App\.gradle-home'; cd D:\EdgeTTS-App; .\gradlew.bat --no-daemon -q testDebugUnitTest --tests "io.github.myapp.SpeechMarkupTest"`
Expected: 编译失败，`SpeechMarkup` 不存在。

- [ ] **Step 3: 实现 `SpeechMarkup.java`**

按 Interfaces 实现，注意：
- 用 `StringBuilder` + `ArrayList<Integer>` 临时存 map 与 rawStart/rawEnd，最后转 `int[]`。
- 停顿匹配先判 `[停]`（`i + 2 < n` 且 `s.charAt(i+1)=='停'` 且 `s.charAt(i+2)` 是左括号对应右括号）再判 `[停停]`（`i + 3 < n`）；`[` 只配 `]`，`［` 只配 `］`。
- `synthPrefixForDisplay(max)`：遍历 `synthToDisplay`，遇到第一个 `d >= max` 的 synth 下标 `j` 截到 `j`（注意 `d == -1` 属于前面内容，保留）；`max <= 0` 返回 `""`。
- 不要用正则；不要任何 `android.*`。

- [ ] **Step 4: 跑测试确认通过**

Run: 同上（去掉 `--tests` 可跑全量）。Expected: `SpeechMarkupTest` 全绿，既有测试仍全绿。

- [ ] **Step 5: 提交**

```bash
cd /d/EdgeTTS-App && git add app/src/main/java/io/github/myapp/SpeechMarkup.java app/src/test/java/io/github/myapp/SpeechMarkupTest.java && git commit -m "feat: 新增多音字与停顿标记解析 SpeechMarkup"
```

---

### Task 2: `MarkerBoundaryMapper` 与 `StreamWordMapper` 改造

**Files:**
- Create: `app/src/main/java/io/github/myapp/MarkerBoundaryMapper.java`
- Modify: `app/src/main/java/io/github/myapp/StreamWordMapper.java`
- Create (test): `app/src/test/java/io/github/myapp/MarkerBoundaryMapperTest.java`
- Modify (test): `app/src/test/java/io/github/myapp/StreamWordMapperTest.java`

**Interfaces:**
- Produces `public final class MarkerBoundaryMapper`:
  - `public MarkerBoundaryMapper(SpeechMarkup.Result markup)`（null 按空结果）
  - `public synchronized int mapWord(String word)`：
    - 在 `markup.synthText` 中从内部 `synthCursor` 顺序 `indexOf(word, synthCursor)`；
    - 命中则 `synthCursor = found + word.length()`；若命中区间 `[found, found+len)` 的 `synthToDisplay` **全部为 -1**（纯停顿标点）→ 返回 `-1` 且不推进 `lastDisplayEnd`；
    - 否则返回 `markup.displayIndexFor(found)`；未命中或 word 为 null/空时返回 `markup.displayIndexFor(synthCursor)`；
    - 更新 `lastDisplayEnd = max(lastDisplayEnd, markup.displayEndFor(found, found+len))`（命中时）。
  - `public synchronized boolean isAligned()`：`lastDisplayEnd > markup.displayText.length() * 0.5`。
  - `public int displayLength()`：`markup.displayText.length()`。
- Modify `StreamWordMapper`：
  - 新增构造 `public StreamWordMapper(SpeechMarkup.Result markup)`；保留 `public StreamWordMapper(String fullText)` 委托 `this(SpeechMarkup.parse(fullText))` 兼容旧测试/调用。
  - 内部持有 `SpeechMarkup.Result markup` 与 `MarkerBoundaryMapper boundaryMapper`。
  - `addWord(localStartMs, localEndMs, word, segmentOffsetMs)`：`int charPos = boundaryMapper.mapWord(word); if (charPos < 0) return;` 否则追加 `{localStartMs+segmentOffsetMs, localEndMs+segmentOffsetMs, charPos}`（**不再为纯停顿标点生成条目**）。
  - `isAligned()`：`entries` 非空且 `boundaryMapper.isAligned()`。
  - `alignByRatioIfNeeded()`：兜底使用 `markup.displayText.length()` 比例均分。
  - `addTimeDelay`、`entries()` 保持原样。

- [ ] **Step 1: 写失败测试**

`MarkerBoundaryMapperTest.java`：

```java
package io.github.myapp;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.Test;
import static org.junit.Assert.*;

public class MarkerBoundaryMapperTest {

    @Test public void mapsSequentialWordsThroughSubstitutionAndSkipsPause() {
        SpeechMarkup.Result r = SpeechMarkup.parse("重(崇)庆[停]很重要");
        MarkerBoundaryMapper m = new MarkerBoundaryMapper(r);
        assertEquals(0, m.mapWord("崇庆"));
        assertEquals(-1, m.mapWord("，"));
        assertEquals(2, m.mapWord("很重要"));
        assertEquals(5, m.mapWord("不存在的词"));
        assertTrue(m.isAligned());
    }

    @Test public void displayEndForPauseOnlyRangeIsEmpty() {
        SpeechMarkup.Result r = SpeechMarkup.parse("重(崇)庆[停]很重要");
        assertEquals(2, r.displayEndFor(2, 3));
        assertEquals(2, r.displayIndexFor(2));
    }

    @Test public void laoxiaTimingTokensMapToDisplayAndSkipPauses() {
        SpeechMarkup.Result r = SpeechMarkup.parse("第一句[停]第二句[停停]第三句");
        List<String> tokens = new ArrayList<String>();
        List<long[]> bounds = new ArrayList<long[]>();
        TtsTiming.estimate(r.synthText, 5000, tokens, bounds);
        MarkerBoundaryMapper m = new MarkerBoundaryMapper(r);
        List<Integer> positions = new ArrayList<Integer>();
        for (String tok : tokens) {
            int p = m.mapWord(tok);
            if (p >= 0) positions.add(p);
        }
        assertEquals(Arrays.asList(0, 1, 2, 3, 4, 5, 6, 7, 8), positions);
        assertEquals(9, m.displayLength());
        assertTrue(m.isAligned());
    }

    @Test public void notAlignedWhenFewWordsMapped() {
        SpeechMarkup.Result r = SpeechMarkup.parse("重(崇)庆[停]很重要");
        MarkerBoundaryMapper m = new MarkerBoundaryMapper(r);
        m.mapWord("崇");
        assertFalse(m.isAligned());
    }
}
```

在 `StreamWordMapperTest.java` 末尾追加（保留原有 4 个测试不改）：

```java
    @Test public void markedMarkupMapsToDisplayCoordsAndDropsPurePause() {
        SpeechMarkup.Result r = SpeechMarkup.parse("重(崇)庆[停]很重要");
        StreamWordMapper m = new StreamWordMapper(r);
        m.addWord(0, 100, "崇庆", 0);
        m.addWord(100, 200, "，", 0);
        m.addWord(200, 400, "很", 0);
        List<long[]> e = m.entries();
        assertEquals(2, e.size());
        assertArrayEquals(new long[]{0, 100, 0}, e.get(0));
        assertArrayEquals(new long[]{200, 400, 2}, e.get(1));
        assertTrue(m.isAligned());
    }

    @Test public void ratioFallbackUsesDisplayLengthNotRawLength() {
        SpeechMarkup.Result r = SpeechMarkup.parse("重(崇)庆[停]很重要");
        StreamWordMapper m = new StreamWordMapper(r);
        m.addWord(0, 100, "zzz", 0);
        m.addWord(100, 200, "qqq", 0);
        assertFalse(m.isAligned());
        m.alignByRatioIfNeeded();
        assertEquals(0, m.entries().get(0)[2]);
        assertEquals(2, m.entries().get(1)[2]); // display 长度 5：5*1/2 = 2
    }
```

- [ ] **Step 2: 跑测试确认失败**

Run: `$env:GRADLE_USER_HOME='D:\EdgeTTS-App\.gradle-home'; cd D:\EdgeTTS-App; .\gradlew.bat --no-daemon -q testDebugUnitTest --tests "io.github.myapp.MarkerBoundaryMapperTest" --tests "io.github.myapp.StreamWordMapperTest"`
Expected: `MarkerBoundaryMapper` 不存在 / `StreamWordMapper(SpeechMarkup.Result)` 不存在。

- [ ] **Step 3: 实现 `MarkerBoundaryMapper` 并改 `StreamWordMapper`**

按 Interfaces 实现；注意 `mapWord` 的“命中但区间全 -1”判断要在返回前做，且不更新 `lastDisplayEnd`；未命中仍按旧行为返回当前显示位置（映射到 display 末尾也可），不能返回 -1（否则普通对齐失败词会丢条目）。
`StreamWordMapper.addWord` 遇到 `charPos < 0` 直接 `return`。

- [ ] **Step 4: 跑测试确认通过**

Run: 同上命令，再跑全量单测。Expected: 全绿（原有 `StreamWordMapperTest` 4 个用例不改仍通过）。

- [ ] **Step 5: 提交**

```bash
cd /d/EdgeTTS-App && git add app/src/main/java/io/github/myapp/MarkerBoundaryMapper.java app/src/main/java/io/github/myapp/StreamWordMapper.java app/src/test/java/io/github/myapp/MarkerBoundaryMapperTest.java app/src/test/java/io/github/myapp/StreamWordMapperTest.java && git commit -m "feat: 词边界映射到显示坐标并跳过停顿标点"
```

---

### Task 3: `WordMapText` 支持 raw 指纹 + display 原文

**Files:**
- Modify: `app/src/main/java/io/github/myapp/WordMapText.java`
- Create (test): `app/src/test/java/io/github/myapp/WordMapTextTest.java`

**Interfaces:**
- 保留 `public static String build(int totalDurationMs, int textLen, String fullText, List<long[]> boundaries)`：行为不变（hash 与原文都用 `fullText`，旧调用/旧测试通过）。
- 新增 overload：
  `public static String build(int totalDurationMs, int textLen, String displayText, List<long[]> boundaries, String hashSourceText)`
  - 第 2 字段长度：`textLen < 0 ? displayText.length() : textLen`
  - 第 3 字段指纹：`textHash(hashSourceText == null ? displayText : hashSourceText)`
  - 第 4 字段 Base64：`displayText` 的 UTF-8
  - 首行格式保持 `时长|文本长度|原文指纹|原文Base64`
- 原 4 参方法委托 5 参：`return build(totalDurationMs, textLen, fullText, boundaries, fullText);`

- [ ] **Step 1: 写失败测试** `WordMapTextTest.java`

```java
package io.github.myapp;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import org.junit.Test;
import static org.junit.Assert.*;

public class WordMapTextTest {

    private static List<long[]> bounds() {
        List<long[]> list = new ArrayList<long[]>();
        list.add(new long[]{0, 100, 0});
        return list;
    }

    private static String[] head(String map) {
        return map.split("\n")[0].split("\\|", -1);
    }

    private static String md5(String s) {
        try {
            MessageDigest md = MessageDigest.getInstance("MD5");
            byte[] d = md.digest(s.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (byte b : d) sb.append(String.format(java.util.Locale.US, "%02x", b));
            return sb.toString();
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    @Test public void originalStaysDisplayWhileHashUsesRawSource() {
        SpeechMarkup.Result r = SpeechMarkup.parse("重(崇)庆");
        String map = WordMapText.build(1000, r.displayText.length(), r.displayText,
            bounds(), r.rawText);
        String[] hp = head(map);
        assertEquals("1000", hp[0]);
        assertEquals("2", hp[1]);
        assertEquals(md5("重(崇)庆"), hp[2]);
        assertEquals(Base64.getEncoder().encodeToString("重庆".getBytes(StandardCharsets.UTF_8)),
            hp[3]);
        assertTrue(map.contains("\n0,100,0\n"));
    }

    @Test public void sameDisplayDifferentHomophoneProduceDifferentHash() {
        SpeechMarkup.Result a = SpeechMarkup.parse("重(重)庆");
        SpeechMarkup.Result b = SpeechMarkup.parse("重(崇)庆");
        String[] ha = head(WordMapText.build(1000, 2, a.displayText, bounds(), a.rawText));
        String[] hb = head(WordMapText.build(1000, 2, b.displayText, bounds(), b.rawText));
        assertEquals(ha[3], hb[3]);
        assertNotEquals(ha[2], hb[2]);
    }

    @Test public void legacyFourArgBuildUnchanged() {
        String map = WordMapText.build(1000, -1, "你好", bounds());
        String[] hp = head(map);
        assertEquals("2", hp[1]);
        assertEquals(md5("你好"), hp[2]);
        assertEquals(Base64.getEncoder().encodeToString("你好".getBytes(StandardCharsets.UTF_8)),
            hp[3]);
    }
}
```

- [ ] **Step 2: 跑测试确认失败**（5 参 `build` 不存在）
- [ ] **Step 3: 实现 overload**，4 参委托。
- [ ] **Step 4: 跑测试通过**（`--tests "io.github.myapp.WordMapTextTest"` 加全量）
- [ ] **Step 5: 提交**

```bash
cd /d/EdgeTTS-App && git add app/src/main/java/io/github/myapp/WordMapText.java app/src/test/java/io/github/myapp/WordMapTextTest.java && git commit -m "feat: 映射表支持带标记指纹与干净原文分离"
```

---

### Task 4: `MainActivity` 源文本模型：raw 保留 / display 展示 / 会话持久化

**Files:**
- Modify: `app/src/main/java/io/github/myapp/MainActivity.java`

**新增字段/常量/helper（放在现有字段与工具区，方法保持 ≤ 30 行）：**
- 字段：`private volatile String annotatedSourceText = null;` —— 生成成功时的 raw；输入框此时是 display。
- 常量（紧邻 `K_TEXT` 等）：`private static final String K_SOURCE_RAW = "session_source_raw";`
- 语义规则（见 spec 6.3）：
  - `currentSourceText()`：读取输入框 `box`；若 `annotatedSourceText != null` 且 `SpeechMarkup.parse(annotatedSourceText).displayText.equals(box)` → 返回 `annotatedSourceText`；否则若 ann 非空则清空 `annotatedSourceText = null`，返回 `box`。
  - `currentDisplayText()`：`SpeechMarkup.parse(currentSourceText()).displayText`（只在需要干净显示处用）。
  - `commitDisplayAfterSuccess(String rawText, SpeechMarkup.Result markup)`：仅当 `markup != null && markup.hasMarkers() && rawText != null`；置 `annotatedSourceText = rawText`，`restoringSession = true` 下 `etInput.setText(markup.displayText)` + `setSelection(display.length())`，若 `!inputEditable` 同步 `lockedTextSnapshot = markup.displayText`，恢复 `restoringSession`，更新 `tvCount` 为 display 长度并 `saveSession()`。**必须在 UI 线程调用。**

```java
private String currentSourceText() {
    String box = (etInput == null || etInput.getText() == null)
        ? "" : etInput.getText().toString();
    String ann = annotatedSourceText;
    if (ann != null && SpeechMarkup.parse(ann).displayText.equals(box)) return ann;
    if (ann != null) annotatedSourceText = null;
    return box;
}

private void commitDisplayAfterSuccess(String rawText, SpeechMarkup.Result markup) {
    if (rawText == null || markup == null || !markup.hasMarkers()) return;
    annotatedSourceText = rawText;
    String clean = markup.displayText;
    restoringSession = true;
    try {
        etInput.setText(clean);
        etInput.setSelection(clean.length());
        if (!inputEditable) lockedTextSnapshot = clean;
    } finally {
        restoringSession = false;
    }
    tvCount.setText(clean.length() + " 字");
    saveSession();
}
```

- [ ] **Step 1: 输入监听（`setupTextWatcher`，约 3881 行）**
  - 保留锁定回滚逻辑不动；回滚直接 `return` 的分支保持。
  - 末尾将 `tvCount.setText((s == null ? 0 : s.length()) + " 字")` 改为：
    ```java
    String text = s == null ? "" : s.toString();
    String ann = annotatedSourceText;
    if (!restoringSession && ann != null
            && !SpeechMarkup.parse(ann).displayText.equals(text)) {
        annotatedSourceText = null; // 用户手动编辑后旧标注失效
    }
    tvCount.setText(SpeechMarkup.parse(text).displayText.length() + " 字");
    ```

- [ ] **Step 2: 字数统计与文本上限按 display**
  - 把所有 `tvCount.setText(...length() + " 字")` 改为用 `SpeechMarkup.parse(s).displayText.length()`：至少覆盖 watcher（上步）、启动后初始计数（约 3699 `etInput.getText().length()`）、文本改动确认框（约 6081）、云端恢复（约 2917，`t` 已是干净原文也统一走 parse）、音频库歌词（约 3532）。
  - `startSynthesizeAndPlay` 里长文本提示 `TextLimits.estimateAudioMinutes / needsWarning / fmt` 用显示长度（在 Task 5 一起改）。
  - 导入 txt 超限判断（约 7824/7841 `sb.length()` 与 `MAX_IMPORT_CHARS`）改为按显示长度：`SpeechMarkup.parse(sb.toString()).displayText.length()`（只改判断与提示数值，读文件缓冲逻辑不动）。

- [ ] **Step 3: 会话保存/恢复（`saveSession` 约 821、`restoreSession` 约 871）**
  - `saveSession` 快照阶段（主线程）：
    ```java
    final String rawSource = currentSourceText();
    final String text = showingLostPlaceholder ? "" : etInput.getText().toString();
    final String textHashVal = textHash(rawSource);
    final String rawAnn = annotatedSourceText;
    final String rawToStore = rawAnn == null ? null
        : (rawAnn.length() > TextLimits.MAX_SESSION_CHARS
            ? rawAnn.substring(0, TextLimits.MAX_SESSION_CHARS) : rawAnn);
    ```
    子线程写盘时：`e.putString(K_TEXT_HASH, textHashVal);`，并新增：
    ```java
    if (rawToStore != null) e.putString(K_SOURCE_RAW, rawToStore);
    else e.remove(K_SOURCE_RAW);
    ```
    `K_TEXT` 仍存输入框文本（成功后即 display），`K_IMPORT_HASH` 仍用 `importedTextSnapshot`（导入时的 raw）。
  - `restoreSession`：
    - 读 `String savedRaw = sp.getString(K_SOURCE_RAW, null);`
    - 计算配对：
      ```java
      String rawForSession = (savedRaw != null && text != null
          && SpeechMarkup.parse(savedRaw).displayText.equals(text)) ? savedRaw : text;
      ```
    - `importedTextSnapshot` 的匹配条件 `importHash.equals(textHash(text))` 改为 `importHash.equals(textHash(rawForSession))`（rawForSession 可能为 null，textHash 内部处理 null）。
    - 恢复文本块里：先置 `annotatedSourceText = rawForSession != null && !rawForSession.equals(text) ? savedRaw : null;` 再 `etInput.setText(text)`；`sessionTextHash = savedHash != null ? savedHash : textHash(rawForSession);`。
    - 恢复后 `tvCount` 用 display 长度（parse text）。

- [ ] **Step 4: 清理/加载路径的标注失效**
  - 除 `restoreSession` 与 `commitDisplayAfterSuccess` 外，**所有** `etInput.setText(...)` 调用处都在同处加 `annotatedSourceText = null;`（包括：音频库加载/云端恢复原文、导入 txt 完成、`clearImportedMp3Now`、`showTextChangedBeforePlayDialog` 的“用原文”、占位清理、新会话示例文本等）。在 `clearImportedMp3Now` 同时从 `PREFS_SESSION` 移除 `K_SOURCE_RAW`（与现有 `remove(K_IMPORT_HASH)` 一起）。
  - 注意：`clearImportedAudioState()` **不要**清 `annotatedSourceText`——用户生成成功后改语速重生成会走 `doSynthesize` 并调用它。
  - `currentImportedTitle()`（约 1126）里 `String t = etInput...` 改为 `String t = currentSourceText();`。
  - `buildSignature`、`findGenerationConflict`、`buildOutputBaseName`、`rememberOutput` 保持不变，由 Task 5 改调用方传 raw。
- [ ] **Step 5: 编译/全量单测**：`.\gradlew.bat --no-daemon -q testDebugUnitTest` 应仍全绿（本任务只加字段/helper，不改变无标记路径行为）。
- [ ] **Step 6: 提交**

```bash
cd /d/EdgeTTS-App && git add app/src/main/java/io/github/myapp/MainActivity.java && git commit -m "feat: 输入框区分带标记源文本与干净显示文本"
```

---

### Task 5: 批量合成、试听、导出/歌词/云端接入标记

**Files:**
- Modify: `app/src/main/java/io/github/myapp/MainActivity.java`

**接口变化（MainActivity 内）：**
- `Chunk` 增加字段 `String synthText; int synthStart;`，保留原 3 参构造 `Chunk(File a, String t, int offset)`，新增 5 参构造 `Chunk(File a, String t, int offset, String synthText, int synthStart)`。
- `buildWordMapText(int totalDurationMs, int textLen, String fullText)` 改为
  `buildWordMapText(int totalDurationMs, int textLen, String displayText, String rawSourceText)`，调用 `WordMapText.build(totalDurationMs, textLen, displayText, mergedWordBoundaries, rawSourceText)`。
- `uploadWordMapToCloud(String mp3Path, String mapText)` 改为 `uploadWordMapToCloud(String mp3Path, String mapText, String displayText)`，内部 `fTextLen = displayText.length(); fText = displayText;`，不再读 `etInput`。

- [ ] **Step 1: 入口 `startSynthesizeAndPlay`（约 5331–5380）**
  - 用 `final String rawText = currentSourceText(); final SpeechMarkup.Result pre = SpeechMarkup.parse(rawText);` 替换 `text`。
  - 空判断改为 `if (showingLostPlaceholder || pre.displayText.trim().isEmpty()) { showToast("请先输入或导入文本"); return; }`。
  - 长文本提示三处 `text.length()` 改为 `int chars = pre.displayText.length();`。
  - `baseName = buildOutputBaseName(rawText);`
  - `findGenerationConflict(baseName, rawText);`（内部 `textHash(raw)` 与 `.ttsmap` 的 raw 指纹一致）
  - 弹窗回调改为 `doSynthesize(rawText)`。
- [ ] **Step 2: `doSynthesize` 解析与分段（约 5387–5455、5556）**
  - 方法开头：`final SpeechMarkup.Result markup = SpeechMarkup.parse(text);`（此参数此时语义为 raw）。
  - worker 内 `splitTextChecked(markup.synthText, chunkSize)`。
  - 用 synth 偏移计算 `synthStarts` 与 display `offsets`：
    ```java
    List<Integer> synthStarts = new ArrayList<Integer>(total);
    int sc = 0;
    for (String piece : pieces) { synthStarts.add(sc); sc += piece.length(); }
    List<Integer> offsets = new ArrayList<Integer>(total);
    for (int i = 0; i < total; i++) offsets.add(markup.displayIndexFor(synthStarts.get(i)));
    ```
  - 两路合成调用保持传 `pieces.get(i)`（已是 synthText 片段）；老夏与直连共用同一片段。
  - 构造 Chunk：
    ```java
    int sStart = synthStarts.get(i);
    String sPiece = pieces.get(i);
    int dStart = offsets.get(i);
    int dEnd = markup.displayEndFor(sStart, sStart + sPiece.length());
    Chunk c = new Chunk(out, markup.displayText.substring(dStart, dEnd), dStart, sPiece, sStart);
    ```
  - 失败/停止分支不调用 commit，输入框保持 raw。
- [ ] **Step 3: 合并阶段映射（约 5608–5695）**
  - 删除 `String fullTextForMap = etInput.getText().toString();`，改为
    `final String displayText = markup.displayText;`
    `MarkerBoundaryMapper boundaryMapper = new MarkerBoundaryMapper(markup);`
  - 老夏估算：`TtsTiming.estimate(c.synthText != null ? c.synthText : c.text, chunkMs, c.wordTexts, c.wordBoundaries);`（在 synth 上估算，标点权重保留）。
  - 词循环改为：
    ```java
    String w = (c.wordTexts != null && wi < c.wordTexts.size()) ? c.wordTexts.get(wi) : "";
    int charPos = boundaryMapper.mapWord(w);
    if (charPos < 0) continue; // 纯停顿标点不产生高亮词条
    mergedWordBoundaries.add(new long[]{
        wb[0] + cumulativeMs + extraDelayMs,
        wb[1] + cumulativeMs + extraDelayMs,
        charPos
    });
    ```
  - 兜底对齐：`int fullLen = displayText.length();`；`lastChar > fullLen * 0.5`；比例均分仍用 `fullLen`。
  - 成功后 UI 线程块（约 5707–5720）：在 `finishSynthesizeState(true); updateUiState(false);` 之后调用 `commitDisplayAfterSuccess(markup.rawText, markup);`。
  - 合并块外 `audioSourceText = text;`（raw，用于播放前校验/签名一致性）。
- [ ] **Step 4: 试听 `previewVoice`（约 5197–5215）**
  - 开头：
    ```java
    String rawInput = etInput.getText().toString().trim();
    SpeechMarkup.Result pm = SpeechMarkup.parse(rawInput);
    String synthText;
    if (pm.displayText.length() < 6) {
        // 原采样名逻辑不变，得到 sampleName
        synthText = "你好，我是" + sampleName + "。这是一段试听。";
    } else {
        synthText = pm.synthPrefixForDisplay(Math.min(80, pm.displayText.length()));
        if (synthText.isEmpty()) synthText = pm.displayText.substring(0, Math.min(80, pm.displayText.length()));
    }
    final String finalText = synthText;
    ```
  - 后续老夏/直连仍传 `finalText`；`explainNoSound(finalText, ...)` 不变。
- [ ] **Step 5: 导出/歌词/云端/播放校验**
  - `doSave`（约 7488 起）：进入 worker 前取
    `final String rawNow = currentSourceText(); final SpeechMarkup.Result saveMarkup = SpeechMarkup.parse(rawNow); final String displayText = saveMarkup.displayText;`
    `buildOutputBaseName(rawNow)`；`rememberOutput(fileAbs, rawNow)`；
    `buildWordMapText(mergedTotalDurationMs, displayText.length(), displayText, rawNow)`；
    `SyltLyrics.buildFrame(displayText, mergedWordBoundaries, total)`；
    `LrcLyrics.buildText(displayText, mergedWordBoundaries, total)`；
    `uploadWordMapToCloud(fileAbs, mapText, displayText)`。
  - `replay`（约 6052）：`final String cur = currentSourceText();` 与 `audioSourceText`（raw）比较；`showTextChangedBeforePlayDialog(cur, src)` 里文案字数用 `SpeechMarkup.parse(...).displayText.length()`；“用原文”回调恢复到输入框时 `annotatedSourceText = null;`（已在 Task 4 规则内）。
  - 检查 `doSave` 里其余 `etInput.getText()` 的歌词/映射/云端用途全部替换为 `displayText`（`currentImportedTitle()` 已走 raw）。
- [ ] **Step 6: 编译/全量单测**：`.\gradlew.bat --no-daemon -q testDebugUnitTest` 全绿。
- [ ] **Step 7: 提交**

```bash
cd /d/EdgeTTS-App && git add app/src/main/java/io/github/myapp/MainActivity.java && git commit -m "feat: 批量合成与导出支持多音字停顿标记"
```

---

### Task 6: 流式合成接入与测试更新

**Files:**
- Modify: `app/src/main/java/io/github/myapp/StreamingSession.java`
- Modify: `app/src/main/java/io/github/myapp/MainActivity.java`
- Modify (test): `app/src/test/java/io/github/myapp/StreamingSessionTest.java`

**Interfaces:**
- `StreamingSession` 构造参数 `String fullText` → `SpeechMarkup.Result markup`：
  `public StreamingSession(File cacheDir, String locale, String voiceName, int ratePercent, SpeechMarkup.Result markup, List<String> pieces, int connectTimeoutMs, SegmentStreamFactory streamFactory, Listener listener)`
  内部 `this.markup = markup == null ? SpeechMarkup.parse("") : markup;`、`this.mapper = new StreamWordMapper(this.markup);`（删除旧 `fullText` 字段）。
- `StreamingSessionTest`：新增 `private static final SpeechMarkup.Result MARKUP = SpeechMarkup.parse(FULL);`，5 处 `new StreamingSession(... FULL, PIECES ...)` 改为 `... MARKUP, PIECES ...`；新增带标记用例。

- [ ] **Step 1: 更新/新增 `StreamingSessionTest`（先失败）**
  - 5 处构造调用改传 `MARKUP`（`FULL` 常量保留供其定义）。
  - 末尾新增：

```java
    @Test public void markedTextMapsBoundariesToDisplayAndSkipsPurePause() throws Exception {
        File cache = tmp.newFolder("cache6");
        Recorder rec = new Recorder();
        SpeechMarkup.Result markup = SpeechMarkup.parse("重(崇)庆[停]很重要");
        final List<String> pieces = Arrays.asList("崇庆，", "很重要");
        SegmentStreamFactory f = new SegmentStreamFactory() {
            @Override public SegmentStream create(String locale, String voiceName, String content,
                                                  int ratePercent, int connectTimeoutMs,
                                                  EdgeStreamClient.Listener listener) {
                final boolean first = content.equals(pieces.get(0));
                return new SegmentStream() {
                    @Override public void start() {
                        byte[] audio = first
                            ? new byte[]{(byte) 0xFF, (byte) 0xF3, 1}
                            : new byte[]{(byte) 0xFF, (byte) 0xF3, 2};
                        listener.onAudio(audio, audio.length);
                        if (first) {
                            listener.onWordBoundary(0, 100, "崇庆");
                            listener.onWordBoundary(100, 200, "，");
                        } else {
                            listener.onWordBoundary(0, 150, "很");
                            listener.onWordBoundary(150, 300, "重要");
                        }
                    }
                    @Override public void cancel() {}
                };
            }
        };
        StreamingSession s = new StreamingSession(cache, "zh-CN", "zh-CN-XiaoxiaoNeural",
            0, markup, pieces, 1000, f, rec);
        s.start();
        try {
            assertTrue(rec.allReceived.await(3, TimeUnit.SECONDS));
            assertNull("unexpected fail: " + rec.failReason.get(), rec.failReason.get());
            List<long[]> b = s.wordBoundariesSnapshot();
            assertEquals(3, b.size());
            assertArrayEquals(new long[]{0, 100, 0}, b.get(0));
            assertArrayEquals(new long[]{200, 350, 2}, b.get(1));
            assertArrayEquals(new long[]{350, 500, 3}, b.get(2));
        } finally {
            s.cancel();
        }
    }
```

- [ ] **Step 2: 跑测试确认失败**（构造签名不匹配）
- [ ] **Step 3: 改 `StreamingSession`** 按 Interfaces 替换字段/构造/mapper。
- [ ] **Step 4: 改 `MainActivity` 流式路径**
  - 新增字段：`private volatile SpeechMarkup.Result streamingMarkup = null;`（`streamingSourceText` 继续存 raw）。
  - `startStreamingPlayback`（约 6335）：
    ```java
    final String raw = currentSourceText();
    final SpeechMarkup.Result markup = SpeechMarkup.parse(raw);
    if (markup.displayText.trim().isEmpty() || showingLostPlaceholder) {
        showToast("请先输入或导入文本");
        return;
    }
    ...
    List<String> pieces = splitTextChecked(markup.synthText, MAX_CHUNK_SIZE);
    if (pieces == null || pieces.isEmpty()) return;
    ...
    streamingSourceText = raw;
    streamingMarkup = markup;
    audioSourceText = raw;
    ...
    StreamingSession session = new StreamingSession(getCacheDir(), voice.getLocale(),
        voice.getName(), ratePercent, markup, pieces, 20000,
        EdgeStreamClient.DEFAULT_FACTORY, lis);
    ```
  - `postCompleteOnUi`（约 6756）：
    ```java
    final SpeechMarkup.Result markup = streamingMarkup;
    final String raw = streamingSourceText;
    final String display = markup != null ? markup.displayText : raw;
    ...
    chunks.add(new Chunk(canonical, display, 0));
    audioSourceText = raw;
    ...
    if (markup != null) commitDisplayAfterSuccess(raw, markup); // 成功才清输入框
    ```
    放在同步块更新模型之后、`if (idle)` 分支之前（内部已处理锁定快照）。
  - `promoteRawFallback`（约 6575）：`chunks.add(new Chunk(raw, display, 0));`（display 取 `streamingMarkup` 的 displayText，null 用 raw）；`audioSourceText = raw;`；**不要**调用 `commitDisplayAfterSuccess`（后处理被停止/失败时保留输入框 raw）。
  - 流式会话结束清理（`resetAfterStreamCancel`/`showStreamFailed`/完成释放）不需要清 `streamingMarkup`（下次启动覆盖）；`clearAudioModelForStreaming` 可不清；注意 `clearImportedMp3Now` 之外任何 `setText` 已按 Task 4 清 `annotatedSourceText`。
  - 高亮定位：流式接收期间输入框仍是 raw，而 `mergedWordBoundaries` 是 display 坐标。在 tick（约 319–333）与比例兜底：
    - 新增短 helper `toBoxIndex(int displayIndex)`：读 `etInput.getText().toString()`，`SpeechMarkup.parse(box)`；若无标记返回 `Math.min(displayIndex, box.length())`；否则返回 `rawIndexForDisplay(displayIndex)`。
    - 在 `int charPos = findCharPosByTime(pos);` 之后（以及末尾用 `highlightSentenceAt(charPos)` 前）对 `charPos >= 0` 做 `charPos = toBoxIndex(charPos)`；比例兜底 `etInput.getText().length()` 改为 `SpeechMarkup.parse(box).displayText.length()`（或先用 helper 解析）。
    - `highlightSentenceAt` 内 `isSentenceEnd` 遇到 `[停]`/`(崇)` 不会误判；标记在 raw 文本里只是普通字符，高亮 span 覆盖整句即可。
- [ ] **Step 5: 全量单测**：`.\gradlew.bat --no-daemon -q testDebugUnitTest` 全绿（含新流式用例）。
- [ ] **Step 6: 提交**

```bash
cd /d/EdgeTTS-App && git add app/src/main/java/io/github/myapp/StreamingSession.java app/src/main/java/io/github/myapp/MainActivity.java app/src/test/java/io/github/myapp/StreamingSessionTest.java && git commit -m "feat: 流式播放支持多音字停顿标记"
```

---

### Task 7: README 文档、全量验证与手工验收清单

**Files:**
- Modify: `README.md`

- [ ] **Step 1: README 增加“多音字与停顿标记”章节**
  内容包含：
  - 多音字：`原字(同音字)`，如 `重(崇)庆`、`长(常)大(代)`；半角/全角括号及混用均可；括号内必须恰好一个汉字。
  - 停顿：`[停]` 约 0.24 秒短停（合成为 `，`）、`[停停]` 约 0.56 秒长停（合成为 `。`）；半角/全角方括号均可；只支持两档，不支持精确秒数。
  - 转义：`\(`、`（`、`\[`、`［`、`\\` 按字面量显示（去掉反斜杠）；其他 `\` 原样保留（如 `C:\dir`）。
  - 不满足结构的写法（`好(abc)`、`[停停停]` 等）原样朗读/显示。
  - 显示规则：生成成功后输入框自动变为干净文本，歌词（SYLT/LRC/USLT）、导出、云端、音频库均不含标记；内部保留标注，改语速/换音色重新生成仍生效，手动编辑输入框后需重新打标。
  - 支持微软直连与老夏语音工坊（标记解析/替换全在 App 端，老夏时间轴仍为估算，纯停顿标点不单独高亮）；流式播放同支持。
  - 限制：不嵌套、不自动转拼音/同音字、不做精确秒数停顿。
- [ ] **Step 2: 全量单测**

Run: `$env:GRADLE_USER_HOME='D:\EdgeTTS-App\.gradle-home'; cd D:\EdgeTTS-App; .\gradlew.bat --no-daemon -q testDebugUnitTest`
Expected: 全部 PASS（`SpeechMarkupTest`、`MarkerBoundaryMapperTest`、`StreamWordMapperTest`、`WordMapTextTest`、`StreamingSessionTest` 及既有全部测试）。

- [ ] **Step 3: 规范检查与编译**

Run: `pwsh -File "$env:USERPROFILE\.agents\skills\code-standards\scripts\check-limits.ps1"`
Expected: 无新增超限（新文件 ≤ 500 行、新方法 ≤ 50 行）。
Run: `$env:GRADLE_USER_HOME='D:\EdgeTTS-App\.gradle-home'; cd D:\EdgeTTS-App; .\gradlew.bat --no-daemon -q assembleDebug`
Expected: BUILD SUCCESSFUL。

- [ ] **Step 4: 真机手工验收（按 spec 7.2 逐条）**
  1. 输入 `重(崇)庆[停]很重要[停停]你听明白了吗`，生成 → 输入框/歌词/SYLT/LRC/导出 txt/云端原文均无 `(崇)`、`[停]`、`[停停]`，字数按“重庆很重要你听明白了吗”（11 字）计算。
  2. 播放高亮：`重` 字高亮位置正确，停顿处无错位。
  3. 下载后重新加载音频库：歌词干净、高亮准确。
  4. 改语速重新生成：标注仍生效（输入框已变干净但 raw 保留，按原读音/停顿生成）。
  5. 老夏线路（真机可访问 `api.laxiaapp.dpdns.org` 时）：`重(崇)庆[停]很重要` 按“崇庆，很重要”朗读，标记不被念出，歌词干净，高亮位置正确（估算时间轴）。
  6. 流式播放：同 1–3 成立（接收完成后输入框自动变干净，重播/导出干净）。
  7. `重(重)` 与 `重(崇)` 分别生成/下载：不会互相复用缓存/产物（下载签名不同、`.ttsmap` 指纹不同）。
  8. 额外：生成失败/中途停止时输入框仍保留原始标记，不丢失未生成成功的标注；`重\(崇)` 按字面量 `重(崇)` 朗读。
- [ ] **Step 5: 提交**

```bash
cd /d/EdgeTTS-App && git add README.md && git commit -m "docs: 补充多音字与停顿标记用法"
```

---

## Self-Review Checklist (plan author)

- [x] Spec coverage：3.1–3.4（Task 1）、4（Task 1）、5.1（Task 5/6）、5.2（Task 2/5）、5.3（Task 6）、5.4（Task 2/5）、5.5（Task 5）、6.1（Task 4/5/6）、6.2（Task 4/5/6）、6.3（Task 3/4/5）、7（Task 1–7）。
- [x] 签名一致：`SpeechMarkup.Result` 字段/方法在 Task 1 定义，Task 2/5/6 引用一致；`StreamingSession` 新构造在 Task 6 与测试同步。
- [x] 无 sleep 单测；纯 JVM 测试；无新增依赖。
- [x] 未把 `.gradle-home/`、`aapt2-test.exe` 纳入提交。
