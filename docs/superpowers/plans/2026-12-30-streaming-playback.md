# Edge TTS App 流式播放 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 没生成音频时点「播放」用微软 Edge WebSocket 边收边播（本地 `127.0.0.1` HTTP 桥 + 现有 MediaPlayer），收完后复用批量生成的响度校准/BGM 后处理，可导出；覆盖暂停/续播/停止/高亮/封面/状态模型。

**Architecture:** 新增纯 Java 协议/状态/缓冲/桥接组件（可 JVM 单测）与 `StreamingSession`/`EdgeStreamClient`；`MainActivity` 只做最小接线，用显式 `AudioState` 判断是否可播/可导出，流式与本地文件共用同一套 MediaPlayer 启动/回调逻辑，仅数据源与时长来源不同。全部决策见 spec：`docs/superpowers/specs/2026-12-30-streaming-playback-design.md`。

**Tech Stack:** Java 17、Android minSdk 28 / targetSdk 34 / compileSdk 36、现有 libs（`Java-WebSocket-1.6.0.jar`、`fastjson-1.2.83.jar`、`tts-edge-java-1.3.3.jar`、`ffmpeg-kit-audio.jar`）、JUnit 4.13.2；不新增第三方依赖。

**Spec:** `docs/superpowers/specs/2026-12-30-streaming-playback-design.md`

## Global Constraints

- 函数 ≤ 50 有效行（R2）；新文件 ≤ 500 行（R3）；不吞异常（R6）；测试与源码同目录、禁止 sleep（R13）。
- `MainActivity.java` 已有 `standards-exempt`（前 5 行），只做最小接线，不新增超过 50 行的方法；可计算逻辑放新文件。
- 不靠「文件是否存在」判断是否已生成/是否有音频：统一用 `AudioState` / `StreamState` 显式状态。
- 流式范围仅微软直连线路；老夏线路/工坊专属音色无音频点播放只提示「请先点『生成音频』」，不建 WS。
- 流式音频帧边写临时缓存边喂 `127.0.0.1` HTTP/1.0 无 Content-Length 响应（EOF 关连接）；`MediaPlayer.getDuration() == -1`，流式进度/封面用 `StreamDurationEstimator` 自算时长。
- 暂停只停播放器，WS 后台继续收完；红色「停止」同时停播放器、断 WS、关桥；未收完停止 → 删除已落盘部分并回到未开始播放状态（`AudioState.NONE`、`playerState.IDLE`、进度隐藏、封面回正、保存禁用、播放按钮恢复「播放」）。
- 全部段收完（`RECEIVING_DONE`）后执行与批量相同的后处理：`LoudnessNormalizer.normalize(raw, norm)` 成功则规范文件 = 校准文件且 WordBoundary 各 `[start,end]` +`REENCODE_DELAY_MS`(22ms)，否则规范文件 = raw 不加补偿；然后登记标准模型（`mergedAudioFile`/占位 `Chunk`/`audioSourceText`/`mergedWordBoundaries`/`mergedTotalDurationMs`/`hasExactWordMap=true`/`mixedAudioData=null`）并调用现有 `mixNowIntoMemory()`；完成后 `AudioState.STREAM_CACHED` 才能导出。后处理中被停止 → 保留完整 raw 缓存回退 `promoteToCached(fallbackRaw=true)`（未校准/纯人声），仍为 `STREAM_CACHED`。
- 长文本复用 `splitTextChecked(text, 500)` 分段，首段起播、后续段后台顺序预取追加到同一文件/桥接流；`StreamWordMapper` 跨段累加时间偏移与顺序字符定位。
- 文本改动后点播放沿用 `showTextChangedBeforePlayDialog`；防抖 400ms + `streamStarting` 标记，重复点播放先取消旧会话再启新会话。
- 本轮不升版本号、不 push、不发布；构建 APK 交用户真机验收后才进入发布流程。

## Review Focus

- 快速连点「播放/停止」及 prepare 期间操作：不得出现双 WS/双声、旧会话回调串进新会话、线程/端口泄漏；`PlayClickGuard` + `StreamingStateMachine` 单测覆盖，真机验收第 6 项验证。
- 停止/后处理/播放完成竞态：未收完停止删已落盘并干净复位；`RECEIVING_DONE`/`POST_PROCESSING` 停止保留完整 raw 回退 `STREAM_CACHED`；播放自然结束早于/晚于后处理完成时按钮/保存状态一致——状态机单测 + 真机第 3/5 项验证。
- 多段长文本与极短文本：跨段 WordBoundary 偏移/字符对位不漂移、时长估计单调不回退、段间字节无缝；短到几百 ms 或 0 字节/失败段正确收尾——`StreamWordMapperTest`/`StreamDurationEstimatorTest` + 真机第 1/2/4 项验证。
- 老夏线路 / 工坊专属音色 / 音频库导入 / 文本改过后点播放：不得误走流式、确认框与缓存不串用旧文本——`StreamingStateMachineTest` 的 `canStream` 路由判定 + 真机第 7/8 项验证。
- 暂停期间后台收完后处理完成、续播仍无缝；或播放器失败时清理完整——真机第 3/5 项 + `LocalAudioBridgeTest`/`StreamingSessionTest` 取消路径验证。

---

### Task 1: `EdgeTtsProtocol` 协议工具抽取并让 `DirectEdgeTTS` 复用

**Files:**
- Create: `D:\EdgeTTS-App\app\src\main\java\io\github\myapp\EdgeTtsProtocol.java`
- Create (test): `D:\EdgeTTS-App\app\src\test\java\io\github\myapp\EdgeTtsProtocolTest.java`
- Modify: `D:\EdgeTTS-App\app\src\main\java\io\github\myapp\DirectEdgeTTS.java`（只替换常量/构造/解析为调用工具，公开 API 不变）

**Interfaces:**
- Produces（后续任务使用）:
  - `public final class EdgeTtsProtocol`
  - `public static final String TRUSTED_CLIENT_TOKEN`（值沿用 `DirectEdgeTTS` 现有公开常量，不在此重复抄写）
  - `public static final String CHROMIUM_FULL_VERSION = "143.0.3650.75";`
  - `public static final String SEC_MS_GEC_VERSION = "2-" + CHROMIUM_FULL_VERSION;`
  - `public static final String EDGE_URL_BASE = "wss://speech.platform.bing.com/consumer/speech/synthesize/readaloud/edge/v1";`
  - `public static final String OUTPUT_FORMAT = "audio-24khz-48kbitrate-mono-mp3";`
  - `public static String buildUrl(String trustedClientToken, String secMsGecToken)`（返回 `EDGE_URL_BASE + "?TrustedClientToken=" + ... + "&Sec-MS-GEC=" + ... + "&Sec-MS-GEC-Version=" + SEC_MS_GEC_VERSION`）
  - `public static String buildSpeechConfig(String timestamp)`（与现 `audioFormat` 字符串逐字符一致：`X-Timestamp:...\r\nContent-Type:application/json; charset=utf-8\r\nPath:speech.config\r\n\r\n{...}\n`，含 `"sentenceBoundaryEnabled":"false","wordBoundaryEnabled":"true"` 与 `"outputFormat":"audio-24khz-48kbitrate-mono-mp3"`）
  - `public static String buildSsml(String locale, String voiceName, String content, int ratePercent)`（`<speak ...><voice ...><prosody pitch='+0Hz' rate='<signedRate>' volume='+0%'>escaped</prosody></voice></speak>`）
  - `public static String buildSsmlMessage(String requestId, String timestamp, String ssml)`（`X-RequestId:...\r\nContent-Type:application/ssml+xml\r\nX-Timestamp:<timestamp>Z\r\nPath:ssml\r\n\r\n<ssml>`）
  - `public static String signedRate(int ratePercent)`（`>=0` 加 `+`，后接 `%`，如 `0→"+0%"`, `-20→"-20%"`）
  - `public static String escapeXml(String text)`（`& < > " '` 五转义，null→`""`）
  - `public static int audioFrameStart(byte[] raw)`（查找字节序列 `Path:audio\r\n`，返回其后索引；找不到返回 `0`）
  - `public static java.util.List<long[]> parseWordBoundaries(String message, java.util.List<String> wordsOut)`（非 `Path:audio.metadata` 或解析失败返回空 list；提取 `Type=="WordBoundary"` 的 `[Offset/10000, Offset/10000+Duration/10000]` 到返回 list，词文本兼容 `Data.text` 为对象 `{Text}`/字符串/`Data.Text`，append 到 `wordsOut`）
  - `public static boolean isTurnEnd(String message)`（`message.contains("Path:turn.end")`）
- Consumes: `com.alibaba.fastjson`、现有 `DirectEdgeTTS` 常量语义。

- [x] **Step 1: 写失败测试** `EdgeTtsProtocolTest.java`

```java
package io.github.myapp;

import org.junit.Test;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import static org.junit.Assert.*;

public class EdgeTtsProtocolTest {
    @Test public void stripsAudioHeaderAtMark() {
        byte[] head = "X-RequestId:1\r\nPath:audio\r\n".getBytes(StandardCharsets.US_ASCII);
        byte[] frame = {0xFF, 0xF3, 0x64, 0x00};
        byte[] raw = new byte[head.length + frame.length];
        System.arraycopy(head, 0, raw, 0, head.length);
        System.arraycopy(frame, 0, raw, head.length, frame.length);
        assertEquals(head.length, EdgeTtsProtocol.audioFrameStart(raw));
        assertArrayEquals(frame, java.util.Arrays.copyOfRange(raw, head.length, raw.length));
    }

    @Test public void missingAudioHeaderFallsBackToZero() {
        assertEquals(0, EdgeTtsProtocol.audioFrameStart(new byte[]{1, 2, 3}));
    }

    @Test public void parsesWordBoundaryObjectTextAndOffsetMs() {
        String msg = "X-RequestId:1\r\nPath:audio.metadata\r\n\r\n{\"Metadata\":[{\"Type\":\"WordBoundary\","
                + "\"Data\":{\"Offset\":1000000,\"Duration\":5000000,\"text\":{\"Text\":\"清晨\"}}},"
                + "{\"Type\":\"WordBoundary\",\"Data\":{\"Offset\":6000000,\"Duration\":2000000,\"Text\":\"的\"}}]}";
        List<String> words = new ArrayList<>();
        List<long[]> out = EdgeTtsProtocol.parseWordBoundaries(msg, words);
        assertEquals(2, out.size());
        assertEquals(100, out.get(0)[0]); assertEquals(600, out.get(0)[1]);
        assertEquals(600, out.get(1)[0]); assertEquals(800, out.get(1)[1]);
        assertEquals("清晨", words.get(0)); assertEquals("的", words.get(1));
    }

    @Test public void nonMetadataReturnsEmpty() {
        List<String> words = new ArrayList<>();
        assertTrue(EdgeTtsProtocol.parseWordBoundaries("Path:turn.end", words).isEmpty());
        assertTrue(words.isEmpty());
    }

    @Test public void turnEndAndUrlAndSsmlAndConfig() {
        assertTrue(EdgeTtsProtocol.isTurnEnd("Path:turn.end"));
        assertFalse(EdgeTtsProtocol.isTurnEnd("Path:audio.metadata"));
        String url = EdgeTtsProtocol.buildUrl("T", "G");
        assertEquals("wss://speech.platform.bing.com/consumer/speech/synthesize/readaloud/edge/v1?TrustedClientToken=T&Sec-MS-GEC=G&Sec-MS-GEC-Version=" + EdgeTtsProtocol.SEC_MS_GEC_VERSION, url);
        assertEquals("+0%", EdgeTtsProtocol.signedRate(0));
        assertEquals("-20%", EdgeTtsProtocol.signedRate(-20));
        assertEquals("+50%", EdgeTtsProtocol.signedRate(50));
        assertEquals("&lt;a&gt;&amp;&quot;x&apos;", EdgeTtsProtocol.escapeXml("<a>&\"x'"));
        String cfg = EdgeTtsProtocol.buildSpeechConfig("T0");
        assertTrue(cfg.contains("Path:speech.config"));
        assertTrue(cfg.contains("\"wordBoundaryEnabled\":\"true\""));
        assertTrue(cfg.contains("\"outputFormat\":\"audio-24khz-48kbitrate-mono-mp3\""));
        String ssml = EdgeTtsProtocol.buildSsml("zh-CN", "zh-CN-XiaoxiaoNeural", "a<b", 10);
        assertTrue(ssml.contains("rate='+10%'"));
        assertTrue(ssml.contains("volume='+0%'"));
        assertTrue(ssml.contains("a&lt;b"));
        assertTrue(EdgeTtsProtocol.buildSsmlMessage("rid", "ts", ssml).startsWith("X-RequestId:rid\r\n"));
        assertTrue(EdgeTtsProtocol.buildSsmlMessage("rid", "ts", ssml).contains("Path:ssml\r\n\r\n"));
    }
}
```

- [x] **Step 2: 跑测试确认失败**

Run: `$env:GRADLE_USER_HOME='D:\EdgeTTS-App\.gradle-home'; cd D:\EdgeTTS-App; .\gradlew.bat --no-daemon -q testDebugUnitTest --tests "io.github.myapp.EdgeTtsProtocolTest"`
Expected: 编译失败 `EdgeTtsProtocol` 不存在。

- [x] **Step 3: 实现 `EdgeTtsProtocol` 并改 `DirectEdgeTTS` 调用它**

按 Interfaces 实现纯 Java 类（无 `android.*` import）；`DirectEdgeTTS` 里 `AUDIO_HEADER_MARK/EDGE_URL_BASE/TRUSTED_CLIENT_TOKEN/CHROMIUM_FULL_VERSION/SEC_MS_GEC_VERSION`、URL 拼接、`audioFormat`、`ssml`/`ssmlHeadersPlusData`、`signedRate`/`signedVolume`、`escapeXml`、回调里的帧剥离与 metadata 解析改为调用 `EdgeTtsProtocol`，公开方法签名与 `lastWordBoundaries/lastWordTexts` 行为保持不变。

- [x] **Step 4: 跑测试 + 全量单测确认通过**

Run: `$env:GRADLE_USER_HOME='D:\EdgeTTS-App\.gradle-home'; cd D:\EdgeTTS-App; .\gradlew.bat --no-daemon -q testDebugUnitTest`
Expected: 全量 PASS。

- [x] **Step 5: 提交**

```bash
cd /d/EdgeTTS-App && git add app/src/main/java/io/github/myapp/EdgeTtsProtocol.java app/src/main/java/io/github/myapp/DirectEdgeTTS.java app/src/test/java/io/github/myapp/EdgeTtsProtocolTest.java && git commit -m "refactor: 抽取 EdgeTtsProtocol 协议工具供批量与流式共用"
```

---

### Task 2: `StreamDurationEstimator` 时长估算

**Files:**
- Create: `app/src/main/java/io/github/myapp/StreamDurationEstimator.java`
- Create (test): `app/src/test/java/io/github/myapp/StreamDurationEstimatorTest.java`

**Interfaces:**
- Produces:
  - `public final class StreamDurationEstimator`
  - `public static final int BYTES_PER_SECOND = 6000;`
  - `public static long bytesToMs(long bytes)`（`bytes * 1000L / BYTES_PER_SECOND`）
  - `public void onAudioBytes(int bytes)`（累加当前段字节）
  - `public void onWordEnd(long localEndMs)`（当前段 WordBoundary 结束毫秒，取 max）
  - `public void onSegmentDone()`（`completedMs += currentSegmentMs()`，清零当前段字节与词尾）
  - `public long currentSegmentMs()`（`max(bytesToMs(currentSegmentBytes), lastWordEndInSegmentMs)`）
  - `public long completedMs()`
  - `public long estimatedTotalMs()`（`completedMs + currentSegmentMs()`）
  - `public void reset()`

- [x] **Step 1: 写失败测试** `StreamDurationEstimatorTest.java`

```java
package io.github.myapp;
import org.junit.Test;
import static org.junit.Assert.*;

public class StreamDurationEstimatorTest {
    @Test public void bytesToMsUsesCbr6000BytesPerSecond() {
        assertEquals(21600L, StreamDurationEstimator.bytesToMs(129600));
        assertEquals(1000L, StreamDurationEstimator.bytesToMs(6000));
    }
    @Test public void currentSegmentUsesMaxOfBytesAndWordEnd() {
        StreamDurationEstimator e = new StreamDurationEstimator();
        e.onAudioBytes(1200); assertEquals(200L, e.estimatedTotalMs());
        e.onWordEnd(650L); assertEquals(650L, e.estimatedTotalMs());
        e.onAudioBytes(4800); assertEquals(1000L, e.estimatedTotalMs());
    }
    @Test public void segmentsAccumulateAndFinishKeepsCompleted() {
        StreamDurationEstimator e = new StreamDurationEstimator();
        e.onAudioBytes(6000); e.onSegmentDone();
        e.onAudioBytes(900); assertEquals(1150L, e.estimatedTotalMs());
        e.onWordEnd(400L); assertEquals(1400L, e.estimatedTotalMs());
        e.onSegmentDone(); assertEquals(1400L, e.estimatedTotalMs());
        assertEquals(1400L, e.completedMs());
        // 单调不回退
        e.onAudioBytes(10); assertTrue(e.estimatedTotalMs() >= 1400L);
    }
}
```

- [x] **Step 2: 跑测试确认失败**（命令同上，`--tests "io.github.myapp.StreamDurationEstimatorTest"`）Expected: 类不存在。
- [x] **Step 3: 实现 `StreamDurationEstimator`**（字段 long/int，方法按 Interfaces；所有方法 synchronized 或仅由 worker 线程调用但加 synchronized 防御）。
- [x] **Step 4: 跑测试 PASS 并提交**，commit message `feat: 新增流式时长估算器 StreamDurationEstimator`。

---

### Task 3: `StreamWordMapper` 跨段词边界与字符定位

**Files:**
- Create: `app/src/main/java/io/github/myapp/StreamWordMapper.java`
- Create (test): `app/src/test/java/io/github/myapp/StreamWordMapperTest.java`

**Interfaces:**
- Produces:
  - `public final class StreamWordMapper`
  - `public StreamWordMapper(String fullText)`
  - `public void addWord(long localStartMs, long localEndMs, String word, long segmentOffsetMs)`（`charPos = fullText.indexOf(word, textCursor)`，`<0` 用 `textCursor`，命中后 `textCursor = pos + word.length()`；追加 `{localStartMs+segmentOffsetMs, localEndMs+segmentOffsetMs, charPos}`；word 为 null/空不推进 cursor）
  - `public void addTimeDelay(long delayMs)`（对当前全部条目 `[0]`、`[1]` 加 delayMs）
  - `public List<long[]> entries()`（返回内部可变列表，供写入 `mergedWordBoundaries`）
  - `public boolean isAligned()`（非空且最后一条 charPos > fullText.length()*0.5）
  - `public void alignByRatioIfNeeded()`（entries 非空且 `!isAligned()` 时把第 i 条 charPos 设为 `fullText.length() * i / n`）

- [x] **Step 1: 写失败测试** `StreamWordMapperTest.java`

```java
package io.github.myapp;
import java.util.List;
import org.junit.Test;
import static org.junit.Assert.*;

public class StreamWordMapperTest {
    @Test public void mapsWordsAcrossSegmentsWithOffsetAndCursor() {
        StreamWordMapper m = new StreamWordMapper("第一句。第二句。");
        m.addWord(0, 300, "第一句", 0);
        m.addWord(0, 300, "第二句", 1000);
        List<long[]> e = m.entries();
        assertEquals(2, e.size());
        assertArrayEquals(new long[]{0, 300, 0}, e.get(0));
        assertArrayEquals(new long[]{1000, 1300, 4}, e.get(1));
        assertTrue(m.isAligned());
    }
    @Test public void repeatedWordUsesSequentialCursor() {
        StreamWordMapper m = new StreamWordMapper("的的的");
        m.addWord(0, 100, "的", 0);
        m.addWord(0, 100, "的", 200);
        assertEquals(0, m.entries().get(0)[2]);
        assertEquals(1, m.entries().get(1)[2]);
    }
    @Test public void delayAppliesToAllBoundaries() {
        StreamWordMapper m = new StreamWordMapper("你好世界");
        m.addWord(0, 500, "你好", 0);
        m.addTimeDelay(22);
        assertEquals(22, m.entries().get(0)[0]);
        assertEquals(522, m.entries().get(0)[1]);
    }
    @Test public void misalignedFallsBackToRatio() {
        StreamWordMapper m = new StreamWordMapper("abcdefghij");
        m.addWord(0, 100, "zzz", 0); // not found -> cursor 0 stays
        m.addWord(100, 200, "qqq", 0);
        assertFalse(m.isAligned());
        m.alignByRatioIfNeeded();
        assertEquals(0, m.entries().get(0)[2]);
        assertEquals(5, m.entries().get(1)[2]);
    }
}
```

- [x] **Step 2: 跑测试确认失败**；Step 3 实现；Step 4 PASS；Step 5 提交 `feat: 新增流式 WordBoundary 映射器 StreamWordMapper`。

---

### Task 4: `StreamingBuffer` 追加写文件/发布长度/并发读

**Files:**
- Create: `app/src/main/java/io/github/myapp/StreamingBuffer.java`
- Create (test): `app/src/test/java/io/github/myapp/StreamingBufferTest.java`

**Interfaces:**
- Produces:
  - `public final class StreamingBuffer implements java.io.Closeable`
  - `public StreamingBuffer(java.io.File file) throws java.io.IOException`
  - `public synchronized void append(byte[] data, int offset, int length) throws java.io.IOException`（写文件、flush 后 `written += length`、`notifyAll`）
  - `public synchronized void finish()`（`finished = true; notifyAll`）
  - `public synchronized long writtenLength()`
  - `public synchronized boolean isFinished()`
  - `public synchronized void awaitData(long position, long timeoutMs) throws InterruptedException`（`while (position >= written && !finished) wait(timeoutMs)`，单次超时返回）
  - `public synchronized int readAt(long position, byte[] dst) throws java.io.IOException`（`position >= written` 返回 0；否则最多读 `min(dst.length, written-position)` 字节从文件 `RandomAccessFile` 读取返回实际数）
  - `public synchronized void close() throws java.io.IOException`（幂等，关流；close 后 `awaitData` 不再阻塞，`finished=true`）
  - `public java.io.File file()`

- [x] **Step 1: 写失败测试** `StreamingBufferTest.java`（JUnit `TemporaryFolder`；断言：append 前 `readAt(0,..)==0`；append 后只读到已发布长度；`awaitData` 唤醒；`finish` 后等待返回；close 幂等；并发：线程 A 先 `awaitData(0, 2000)` 线程 B append 后 A 能读到）。
- [x] **Step 2: 跑测试确认失败**；Step 3 实现（`FileOutputStream` 顺序写 + 独立 `RandomAccessFile` 读，或 `RandomAccessFile` 单文件读写指针每次 seek）；Step 4 PASS；Step 5 提交 `feat: 新增流式缓存缓冲 StreamingBuffer`。

---

### Task 5: `LocalAudioBridge` 本地 127.0.0.1 HTTP 流式桥

**Files:**
- Create: `app/src/main/java/io/github/myapp/LocalAudioBridge.java`
- Create (test): `app/src/test/java/io/github/myapp/LocalAudioBridgeTest.java`

**Interfaces:**
- Produces:
  - `public final class LocalAudioBridge`
  - `public interface Listener { void onRequest(int connNo, String requestLine, String rangeHeader); void onSent(int connNo, long bytesSent); void onClosed(int connNo, String reason); void onAcceptError(String reason); }`
  - `public LocalAudioBridge(StreamingBuffer buffer, Listener listener)`
  - `public void start() throws java.io.IOException`（同步绑定 `new ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))` 后启动 accept 线程，返回时 `url()` 可用）
  - `public String url()`（`http://127.0.0.1:<port>/stream.mp3`）
  - `public int port()`
  - `public void stop()`（幂等：停 accept、关所有连接 socket 与 server socket、唤醒阻塞）
- 行为：每个连接读请求头（记录首行与 `Range`，忽略 Range 一律从 0 返回）→ 写 `HTTP/1.0 200 OK\r\nContent-Type: audio/mpeg\r\nConnection: close\r\nCache-Control: no-store\r\n\r\n`（无 Content-Length）→ 循环：`awaitData(sent, 200)`，`readAt(sent, buf)`，>0 则 `out.write + flush` 并累加 sent；写完后若 `buffer.isFinished() && sent >= buffer.writtenLength()` 则退出循环关闭 socket（EOF）。停止时退出线程。

- [x] **Step 1: 写失败测试** `LocalAudioBridgeTest.java`

```java
package io.github.myapp;
import java.io.*;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.*;
import org.junit.rules.TemporaryFolder;
import static org.junit.Assert.*;

public class LocalAudioBridgeTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();
    @Test public void streamsBytesAsTheyAppendWithHttp10NoLength() throws Exception {
        StreamingBuffer buf = new StreamingBuffer(tmp.newFile("s.mp3"));
        LocalAudioBridge bridge = new LocalAudioBridge(buf, new LocalAudioBridge.Listener() {
            public void onRequest(int n, String l, String r) {}
            public void onSent(int n, long b) {}
            public void onClosed(int n, String r) {}
            public void onAcceptError(String r) {}
        });
        bridge.start();
        try (Socket s = new Socket("127.0.0.1", bridge.port())) {
            s.setSoTimeout(5000);
            s.getOutputStream().write("GET /stream.mp3 HTTP/1.1\r\nHost: 127.0.0.1\r\nConnection: close\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
            s.getOutputStream().flush();
            byte[] part1 = {1, 2, 3, 4};
            buf.append(part1, 0, part1.length);
            BufferedReader in = new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.US_ASCII));
            String status = in.readLine();
            assertEquals("HTTP/1.0 200 OK", status);
            String line; boolean hasType = false, hasLen = false;
            while (!(line = in.readLine()).isEmpty()) {
                if (line.startsWith("Content-Type: audio/mpeg")) hasType = true;
                if (line.toLowerCase().startsWith("content-length")) hasLen = true;
            }
            assertTrue(hasType); assertFalse(hasLen);
            byte[] got = new byte[4]; int off = 0;
            while (off < 4) { int n = s.getInputStream().read(got, off, 4 - off); if (n < 0) break; off += n; }
            assertArrayEquals(part1, got);
            byte[] part2 = {5, 6};
            buf.append(part2, 0, part2.length);
            buf.finish();
            byte[] rest = new byte[2]; off = 0;
            while (off < 2) { int n = s.getInputStream().read(rest, off, 2 - off); if (n < 0) break; off += n; }
            assertArrayEquals(part2, rest);
            assertEquals(-1, s.getInputStream().read()); // EOF closes after finish
        } finally { bridge.stop(); buf.close(); }
    }
}
```

- [x] **Step 2: 跑测试确认失败**；Step 3 实现（线程模型：accept 线程 + 每连接线程，连接 socket 列表同步保护，`stop()` 关闭全部；R6 记录 `onClosed/onAcceptError` 不静默）；Step 4 PASS 并跑全量；Step 5 提交 `feat: 新增本地 HTTP 流式桥接 LocalAudioBridge`。

---

### Task 6: `EdgeStreamClient` 单段 WS 流式客户端

**Files:**
- Create: `app/src/main/java/io/github/myapp/EdgeStreamClient.java`
- Create: `app/src/main/java/io/github/myapp/SegmentStream.java`
- Create (test): `app/src/test/java/io/github/myapp/EdgeStreamClientTest.java`

**Interfaces:**
- Produces:
  - `public interface SegmentStream { void start() throws Exception; void cancel(); }`
  - `public interface SegmentStreamFactory { SegmentStream create(String locale, String voiceName, String content, int ratePercent, int connectTimeoutMs, EdgeStreamClient.Listener listener); }`
  - `public final class EdgeStreamClient implements SegmentStream`
  - `public interface Listener { void onAudio(byte[] audio, int length); void onWordBoundary(long startMs, long endMs, String word); }`
  - `public EdgeStreamClient(String locale, String voiceName, String content, int ratePercent, int connectTimeoutMs, Listener listener)`
  - `public EdgeStreamClient(String fixedUrl, String locale, String voiceName, String content, int ratePercent, int connectTimeoutMs, Listener listener)`（`fixedUrl != null` 时直接连该 URL，不生成 token，供测试）
  - `public static final SegmentStreamFactory DEFAULT_FACTORY`（创建默认 URL 的 `EdgeStreamClient`）
  - `public void start() throws Exception`（阻塞单段：连接→发 config/SSML→收帧调 `listener.onAudio`、metadata 调 `listener.onWordBoundary`→`turn.end`/正常关闭返回；连接阶段失败重试 3 次，每次 `EdgeTtsClock.resetSync()` + 800ms 间隔；已收到音频后失败/取消不重试：取消时直接返回不抛，失败抛 `RuntimeException(原因)`）
  - `public void cancel()`（线程安全：置取消位并 `close()` 当前 WebSocket；终态回调/返回幂等）

- [x] **Step 1: 写失败测试** `EdgeStreamClientTest.java`（本地 `org.java_websocket.server.WebSocketServer` 起随机端口，收到 `Path:ssml` 文本后：发 1 条 metadata 文本（WordBoundary 对象格式）+ 2 条带 `Path:audio\r\n` 头的二进制帧 + 一条 `Path:turn.end`；断言 client `start()` 返回后收到拼接一致的音频字节与 1 个词边界 `[100,600,"清晨"]`；另一用例：server 首连接即关闭 → `start()` 抛异常且尝试次数 ≥1；本地端口不可用场景用关闭的 server 端口验证抛异常不含取消）。

```java
// 测试核心断言（Step 1 完整实现用 WebSocketServer + CountDownLatch）
ByteArrayOutputStream audio = new ByteArrayOutputStream();
List<long[]> words = new ArrayList<>(); List<String> texts = new ArrayList<>();
EdgeStreamClient c = new EdgeStreamClient("ws://127.0.0.1:" + port, "zh-CN", "zh-CN-XiaoxiaoNeural", "清晨", 0, 2000,
    new EdgeStreamClient.Listener() {
        public void onAudio(byte[] a, int len) { audio.write(a, 0, len); }
        public void onWordBoundary(long s, long e, String w) { words.add(new long[]{s, e}); texts.add(w); }
    });
c.start();
assertArrayEquals(new byte[]{0xFF, 0xF3, 1, 2, 0xFF, 0xF3, 3}, audio.toByteArray());
assertEquals(1, words.size()); assertEquals("清晨", texts.get(0));
```

- [x] **Step 2: 跑测试确认失败**；Step 3 实现（镜像 `DirectEdgeTTS.synthesizeOnce` 的 URL/headers/config/SSML/失败重试/close 语义；`onMessage(ByteBuffer)` 用 `EdgeTtsProtocol.audioFrameStart` 剥离并调 `listener.onAudio`；`onMessage(String)` 用 `EdgeTtsProtocol.parseWordBoundaries`/`isTurnEnd`；无 `android.*` import；`CountDownLatch` 等完成）；Step 4 PASS + 全量；Step 5 提交 `feat: 新增 Edge WebSocket 流式客户端 EdgeStreamClient`。

---

### Task 7: 状态机 `StreamingStateMachine` + `AudioState`/`StreamState` + `PlayClickGuard`

**Files:**
- Create: `app/src/main/java/io/github/myapp/AudioState.java`、`StreamState.java`、`StreamingStateMachine.java`、`PlayClickGuard.java`
- Create (test): `app/src/test/java/io/github/myapp/StreamingStateMachineTest.java`、`PlayClickGuardTest.java`

**Interfaces:**
- Produces:
  - `public enum AudioState { NONE, GENERATING, GENERATED, STREAMING, STREAM_CACHED }`
  - `public enum StreamState { IDLE, CONNECTING, RECEIVING, RECEIVING_DONE, POST_PROCESSING, COMPLETED, CANCELLED, FAILED }`
  - `public final class StreamingStateMachine`
    - `public synchronized AudioState audioState()`；`public synchronized StreamState streamState()`
    - `public synchronized boolean canExport()`（`GENERATED` 或 `STREAM_CACHED`）
    - `public synchronized boolean canStreamNow(boolean routeIsLaoxia, boolean workshopVoice, boolean textEmpty, boolean showingLostPlaceholder, boolean loadedFromLibrary)`（仅 `!laoxia && !workshopVoice && !textEmpty && !showingLostPlaceholder && !loadedFromLibrary && audioState==NONE`）
    - `public synchronized void onSynthesizeStart()`（任何非 GENERATING 状态→`GENERATING`；否则抛 `IllegalStateException`）
    - `public synchronized void onSynthesizeDone(boolean playable)`（`GENERATING` → `playable ? GENERATED : NONE`）
    - `public synchronized void onImport()`（→`GENERATED`）
    - `public synchronized void onCleared()`（→`NONE`）
    - Stream transitions（仅允许：`IDLE→CONNECTING`；`CONNECTING→RECEIVING`；`RECEIVING→RECEIVING_DONE`；`RECEIVING_DONE→POST_PROCESSING`；`POST_PROCESSING→COMPLETED`；`CONNECTING/RECEIVING/RECEIVING_DONE/POST_PROCESSING→CANCELLED`；`CONNECTING/RECEIVING/POST_PROCESSING→FAILED`；`RECEIVING_DONE/POST_PROCESSING→CANCELLED` 且 `receivedBeforeCancel=true`）：
      - `public synchronized void markConnecting()`（同时 `audioState=STREAMING`）
      - `public synchronized void markReceiving()`；`markReceivingDone()`；`markPostProcessing()`；`markCompleted()`（同时 `audioState=STREAM_CACHED`）
      - `public synchronized void markCancelled(boolean receivedComplete)`（若 `receivedComplete`：`audioState=STREAM_CACHED` 且 `streamState=CANCELLED`；否则 `audioState=NONE`）；`markFailed()`（`audioState=NONE`）
      - 非法迁移抛 `IllegalStateException`
  - `public final class PlayClickGuard`
    - `public static final long DEBOUNCE_MS = 400;`
    - `public boolean tryAcquire(long nowMs)`（首次或距上次 ≥400ms 返回 true 并记录 nowMs，否则 false）
    - `public void reset()`

- [x] **Step 1: 写失败测试**：状态机覆盖（初始 NONE/IDLE、canExport 仅 GENERATED/STREAM_CACHED、canStreamNow 的 5 个 false 条件逐一无音频点播放拒绝、完整流式链 `markConnecting→markReceiving→markReceivingDone→markPostProcessing→markCompleted` 后 `audioState=STREAM_CACHED/canExport=true`、`markCancelled(false)`→NONE、`markCancelled(true)`→STREAM_CACHED、非法迁移如 IDLE 直接 `markReceiving`/`markCompleted` 抛异常、`markFailed` 回 NONE）；`PlayClickGuardTest`：`tryAcquire(1000)=true; tryAcquire(1399)=false; tryAcquire(1400)=true; reset 后可再取`。
- [x] **Step 2: 跑测试确认失败**；Step 3 实现；Step 4 PASS；Step 5 提交 `feat: 新增显式音频/流式状态机与播放防抖`。

---

### Task 8: `StreamingSession` 流式会话编排（纯 Java，可注入假流）

**Files:**
- Create: `app/src/main/java/io/github/myapp/StreamingSession.java`
- Create (test): `app/src/test/java/io/github/myapp/StreamingSessionTest.java`

**Interfaces:**
- Produces:
  - `public final class StreamingSession`
  - `public interface Listener { void onBridgeReady(String url); void onSegmentStarted(int index, int total); void onAllSegmentsReceived(); void onCancelledBeforeReceived(); void onFailed(String reason); void onLog(String msg); }`
  - `public StreamingSession(java.io.File cacheDir, String locale, String voiceName, int ratePercent, String fullText, java.util.List<String> pieces, int connectTimeoutMs, SegmentStreamFactory streamFactory, Listener listener)`
  - `public void start() throws java.io.IOException`（同步：清理旧 `stream_*.mp3` → 创建 `cacheDir/tts_stream/stream_<ts>.mp3` 与 `StreamingBuffer` → 建 `LocalAudioBridge` 并 `start()` → 状态 `listener.onBridgeReady(bridge.url())` → 后台 worker 线程顺序跑分段；返回时桥已就绪）
  - `public void cancel()`（线程安全：置取消位、取消当前 `SegmentStream`、中断 worker；若尚未全部段收完：关闭 buffer/bridge、删除已落盘 raw 文件、`markCancelled(false)`、回调 `onCancelledBeforeReceived`；若已收完：置取消位、关闭 bridge 与 buffer（**不删除** raw 文件，不回调 `onCancelledBeforeReceived`，`markCancelled(true)`）；幂等）
  - `public boolean isCancelled()`；`public boolean isAllReceived()`；`public StreamState state()`；`public String url()`；`public java.io.File rawFile()`；`public StreamingBuffer buffer()`；`public StreamDurationEstimator estimator()`；`public synchronized java.util.List<long[]> wordBoundariesSnapshot()`（返回条目深拷贝，线程安全）；`public java.util.List<String> pieces()`；`public int totalSegments()`；`public long completedSegmentsMs()`
  - worker 逻辑：对每段 `i`：检查 cancelled → `listener.onSegmentStarted(i, total)` → `streamFactory.create(locale, voiceName, pieces.get(i), ratePercent, connectTimeoutMs, frameListener)` → `stream.start()`；
    - `frameListener.onAudio(audio,len)`：`buffer.append(audio,0,len)` + `estimator.onAudioBytes(len)` + `listener.onLog?`
    - `onWordBoundary(s,e,w)`：`mapper.addWord(s,e,w, estimator.completedMs())` + `estimator.onWordEnd(e)`
    - 段正常返回：`estimator.onSegmentDone()`
    - 抛异常且 `!cancelled`：清理（关闭 buffer/bridge、删除 raw）→ `markFailed` → `listener.onFailed(reason)` → 结束
    - 全部段成功：`mapper.alignByRatioIfNeeded()`；`buffer.finish()`；`markReceivingDone()`；`listener.onAllSegmentsReceived()`（注意：不删 raw）。
    - worker 线程名 `EdgeStream-worker`。
  - `wordBoundariesSnapshot()` 在 session 锁内对 `mapper.entries()` 做深拷贝返回（供 UI 线程/后处理 worker 安全读取；MainActivity 负责复制到 `mergedWordBoundaries`）。

- [x] **Step 1: 写失败测试** `StreamingSessionTest.java`（用 `TemporaryFolder` + 假 `SegmentStreamFactory`：两段分别 emit 3 字节 audio（`{FF,F3,1}` / `{FF,F3,2}`）、词边界 `(0,100,"第一句")` / `(0,200,"第二句")`，文本 `"第一句。第二句。"`；`start()` 后等 `onAllSegmentsReceived` 的 `CountDownLatch(2s)` 断言：raw 文件字节按顺序 == 6 字节；`estimator` 总时长=completedMs；`wordBoundariesSnapshot()` 两条：第 1 条 `[0,100,0]`，第 2 条 start = 第一段时长（>=100）且 charPos=4；`buffer.isFinished()`；另一用例：假流在第一段 emit 2 字节后抛异常 → `onFailed` 回调、raw 文件已删除、state FAILED、audioState NONE；另一用例：假流阻塞在 `start()` 内，`cancel()` 后 `onCancelledBeforeReceived`、raw 删除、state CANCELLED；另：先让所有段完成再 `cancel()` → `isCancelled()` 且 raw 文件仍存在、state CANCELLED、未触发 `onCancelledBeforeReceived`）。
- [x] **Step 2: 跑测试确认失败**；Step 3 实现（注意 `cancel` 与 worker 终态同步锁、回调只发一次用 AtomicBoolean；`listener.onLog` 不强制）；Step 4 PASS + 全量；Step 5 提交 `feat: 新增流式会话编排 StreamingSession`。

---

### Task 9: `MainActivity` 状态接入 + 网络配置 + 流式入口/播放器准备

**Files:**
- Create: `app/src/main/res/xml/network_security_config.xml`
- Modify: `app/src/main/AndroidManifest.xml`（`<application>` 加 `android:networkSecurityConfig="@xml/network_security_config"`）
- Modify: `app/src/main/java/io/github/myapp/MainActivity.java`（最小接线）

**Interfaces:**
- Consumes: `AudioState`、`StreamingStateMachine`、`PlayClickGuard`、`StreamingSession`、`EdgeStreamClient.DEFAULT_FACTORY`、`EdgeTtsProtocol`、`StreamingBuffer`/`LocalAudioBridge` 等上列接口。
- Produces（新增/改动的成员，后续任务复用）：
  - `private final StreamingStateMachine streamState = new StreamingStateMachine();`
  - `private final PlayClickGuard playClickGuard = new PlayClickGuard();`
  - `private volatile StreamingSession streamingSession;`
  - `private volatile boolean streamStarting;`
  - `private volatile boolean playingStreamingSource;`（`startStreamingPlayer` 置 true；`playMerged`/`sequentialPlay`/`playOne`/`stopAll`/释放播放器时置 false）
  - `private String streamingSourceText;`（流式起播时记录当前文本，供后处理/回退登记 `audioSourceText` 使用）
  - `private boolean isStreamingPlayback()`（`playingStreamingSource && streamingSession != null`）
  - `private boolean isMergedLikePlayback()`（`(mergedAudioFile != null && mergedAudioFile.exists() && mergedAudioFile.length() > 0)` 或 `isStreamingPlayback()`）
  - `private boolean canStreamCurrentRoute()`（用 `streamState.canStreamNow(...)` 与当前文本/线路/音色）
  - `private void setAudioState(AudioState s)`（更新状态 + `refreshPlayButton()` + `updateUiState(uiBusy)`）
  - `private void wireStateTransitions()`：`doSynthesize` 开始 `onSynthesizeStart`；生成成功/部分可播 `onSynthesizeDone(playable)`；导入音频库/加载映射完成 `onImport()`；清空/换文档/新合成清旧 chunk 处 `onCleared()`；`clearImportedAudioState` 不单独改状态除非清空当前音频处调用。
  - `private void startStreamingPlayback()`：防抖 `streamStarting` + `playClickGuard.tryAcquire(now)`；先 `cancelStreamingSessionIfAny()`（取消旧会话、释放旧 MediaPlayer）；清空旧音频模型；`audioSourceText = text`；`playerState=PLAYING`、`currentAction=PLAYING`、`updateUiState(true)`、状态「流式加载中…」；用 `splitTextChecked(text, MAX_CHUNK_SIZE)` 分段与 offsets；创建 `StreamingSession(getCacheDir(), locale, voiceName, ratePercent, text, pieces, 20000, EdgeStreamClient.DEFAULT_FACTORY, listener)`；`start()` 成功后由 listener `onBridgeReady(url)`（`uiHandler.post`）调 `startStreamingPlayer(url)`；`streamStarting=false`。
  - `private void startStreamingPlayer(String url)`：创建 MediaPlayer `setDataSource(url)`、`prepareAsync()`，监听器走 Task 10 的共用准备逻辑；`setPlayerState(PLAYING)`/`updateUiState(true)`。
  - `refreshPlayButton()` 改为按 `streamState.audioState()` 决策：`playerOccupied || (!uiBusy && !previewMode && (audioState == GENERATED || audioState == STREAM_CACHED || (audioState == NONE && canStreamCurrentRoute())))`（老夏无音频时按钮可点，点击后提示）。
  - `replay()`：开头防抖/分支：`audioState == NONE` 时 `canStreamCurrentRoute() ? startStreamingPlayback() : (老夏线路 ? toast/状态栏「老夏线路暂不支持流式播放，请先点『生成音频』」: 「没有可播放的音频」)`；`GENERATED/STREAM_CACHED` 走原确认框与 `startPlaybackNow()`。
  - `doSave()`/`updateUiState` 保存按钮条件改用 `streamState.canExport()`（且空闲）。
- `network_security_config.xml`：

```xml
<?xml version="1.0" encoding="utf-8"?>
<network-security-config>
    <domain-config cleartextTrafficPermitted="true">
        <domain includeSubdomains="false">127.0.0.1</domain>
        <domain includeSubdomains="false">localhost</domain>
    </domain-config>
</network-security-config>
```

- [x] **Step 1: 加网络配置与状态成员**（Manifest 配置、字段、wireStateTransitions、setAudioState、refreshPlayButton/replay/updateUiState/doSave 状态化改造）。
- [x] **Step 2: 编译 + 全量单测**

Run: `$env:GRADLE_USER_HOME='D:\EdgeTTS-App\.gradle-home'; cd D:\EdgeTTS-App; .\gradlew.bat --no-daemon -q testDebugUnitTest`
Expected: 全量 PASS（无单测回归；新增 Android 接线靠编译通过）。

- [x] **Step 3: 接入 `startStreamingPlayback`/`startStreamingPlayer` 与 `StreamingSession.Listener` 回调**（`onBridgeReady→uiHandler.post(startStreamingPlayer)`、`onSegmentStarted→状态「流式加载中… i/total」`、`onAllSegmentsReceived→uiHandler.post(startStreamPostProcessing)`、`onCancelledBeforeReceived→uiHandler.post(resetAfterStreamCancel)`、`onFailed→uiHandler.post(showStreamFailed)`、`onLog→log("STREAM", ...)`）。`resetAfterStreamCancel`：`streamingSession=null`、`streamState` 已为 NONE、`setPlayerState(IDLE)`、`hideProgress()`、封面 `resetRotation()`、`setAudioState(NONE)`、`updateUiState(false)`、状态「已停止」。
- [x] **Step 4: 提交** `feat: 接入流式状态模型与播放入口（未收完停止复位）`（编译通过 + 全量测试 PASS 后）。

---

### Task 10: 流式播放内核共用 + 停止/后处理/缓存登记

**Files:**
- Modify: `app/src/main/java/io/github/myapp/MainActivity.java`

**Interfaces:**
- Consumes: Task 8/9 的 `streamingSession`、状态机、`StreamDurationEstimator`、`StreamWordMapper`、现有 `playMerged`/`pausePlayback`/`resumePlayback`/`stopAll`/`cursorUpdateRunnable`/`updateProgressForCurrent`/`LoudnessNormalizer`/`mixNowIntoMemory`/`collectMergedBytes`/`probeAudioDurationMs`。
- Produces（具体成员）：
  - `private void attachStreamingPlayerListeners(MediaPlayer mp, boolean streaming)` 或抽出 `startPlayerWithSource(String source, boolean streaming)`：`onPrepared` 共用逻辑（`playerPrepared=true`、音量、PAUSED 时不 start、重置 `coverClockReady`/0°、`mp.start()`、`startProgress(effectiveTotalDurationMs(), 0)`、`startCursorFollow()`、流式状态「流式播放中」）；`onCompletion` 统一收尾（流式不调 `promoteToCached`，只 `setAudioState` 保持当前状态、IDLE、封面 0°、隐藏进度、`updateUiState(false)`、状态「全部朗读完成 ✓」；若后处理未完成由 Task 10 后处理回调再启用保存）；`onError` 流式时取消会话、清理、`markFailed`、`setAudioState(NONE)`、状态「播放错误，已停止」、`updateUiState(false)`；本地文件保持原逻辑。
  - `private int effectiveTotalDurationMs()`：`int dur = mediaPlayer != null ? mediaPlayer.getDuration() : -1; if (dur > 0) return dur; if (streamingSession != null) return (int) streamingSession.estimator().estimatedTotalMs(); return 0;`（保证不因 -1 早退）。
  - `cursorUpdateRunnable`：去掉 `dur <= 0` 早退（仅 `mediaPlayer == null || !isPlaying()` return）；`effectiveDur = effectiveTotalDurationMs()`；若 `isStreamingPlayback() && streamingSession != null`：每次 tick 取 `streamingSession.wordBoundariesSnapshot()`，若条目数大于 `mergedWordBoundaries.size()` 则追加新增条目（在 UI 线程完成，避免与 worker 并发改同一 list）并更新 `mergedTotalDurationMs = (int) estimator.estimatedTotalMs()`；若 `effectiveDur <= 0` 仍跑高亮/封面但不更新进度分母；封面 `setSpinForRemaining` 用 `effectiveDur`；高亮/滚动分支条件 `isMergedLikePlayback()`。
  - `pausePlayback()`：流式时状态文字「已暂停（后台继续缓存）」；不调用 session.cancel()；`resumePlayback()`：`mergedMode = isMergedLikePlayback()`。
  - `promoteRawFallback(StreamingSession s)`（UI 线程调用，幂等：仅当 `s == streamingSession` 且 `streamState.streamState()` 为 `RECEIVING_DONE` 或 `POST_PROCESSING` 时执行）：`mergedAudioFile = s.rawFile()`；`mergedWordBoundaries` 清空后 `addAll(s.wordBoundariesSnapshot())`（不加 22ms）；`mergedTotalDurationMs = (int) s.estimator().completedMs()`；`chunks` 清空后加占位 `Chunk(s.rawFile(), streamingSourceText, 0)`；`audioSourceText = streamingSourceText`；`hasExactWordMap = true`；`mixedAudioData = null`；`streamState.markCancelled(true)`；`setAudioState(STREAM_CACHED)`；`updateUiState(false)`；状态文字若 IDLE 则「流式接收完成 ✓ 已缓存（未校准/纯人声），可保存」。
  - `startStreamPostProcessing(StreamingSession session)`（UI 线程启动：先 `if (session != streamingSession || session.isCancelled() || streamState.streamState() == StreamState.CANCELLED) return; streamState.markPostProcessing();` 然后启动名为 `StreamPost-worker` 的线程执行，步骤间检查 `userStopped || session.isCancelled()`）：
    1. `File norm = new File(getCacheDir(), "edge_stream_" + ts + "_norm.mp3")`；`LoudnessNormalizer.Result ln = LoudnessNormalizer.normalize(raw, norm)`。
    2. `boolean normalized = ln.ok && ln.output != null && ln.output.exists() && ln.output.length() > 0;` canonical = normalized ? `ln.output` : `raw`；若被取消 → `uiHandler.post(() -> promoteRawFallback(session))` 并 return。
    3. 准备 `List<long[]> boundaries = session.wordBoundariesSnapshot()`；若 `normalized` 对每条 `[0]`,`[1]` 加 `LoudnessNormalizer.REENCODE_DELAY_MS`。
    4. 设 `mergedAudioFile = canonical`；若 `session.isCancelled()` → fallback；调用现有 `mixNowIntoMemory()`（读取 `mergedAudioFile` + BGM → `mixedAudioData`）；若被取消 → 清理本次产生的 norm/mix 临时文件并 fallback；否则 `streamState.markCompleted()`（同步把 `audioState` 置 `STREAM_CACHED`），随后 `uiHandler.post` 在 UI 线程完成标准模型登记：`mergedWordBoundaries` 替换为 `boundaries`、`mergedTotalDurationMs = (int) probeAudioDurationMs(canonical.getAbsolutePath())`（`<=0` 时用 `(int) session.estimator().completedMs()`）、`chunks` 清空加占位 `Chunk(canonical, streamingSourceText, 0)`、`audioSourceText = streamingSourceText`、`hasExactWordMap = true`、`failedSegments.clear()`、`setAudioState(STREAM_CACHED)`、`updateUiState(false)`；若 `playerState == IDLE` 状态栏「流式接收完成 ✓ 已缓存，可保存」，否则保持当前播放文字。
  - `stopStreamingSessionForStop()`（UI 线程调用，`stopAll()` 里在释放 MediaPlayer 之前调用）：`StreamingSession s = streamingSession; if (s == null) return; boolean received = s.isAllReceived(); s.cancel(); if (received) { promoteRawFallback(s); } else { streamingSession = null; }`。未收完：会话 `cancel()` 已删除已落盘文件并把 `AudioState` 置 NONE；`stopAll()` 后续释放 MediaPlayer、`playingStreamingSource=false`、`updateUiState(false)`、`hideProgress()`、封面回正、状态「已停止」→ 完全回到未开始播放状态。
  - `onDestroy()` / `onCreate` 初始化：`onCreate` 末尾清理 `getCacheDir()/tts_stream/` 残留 `stream_*.mp3` 与 `edge_stream_*_norm.mp3`；`onDestroy` 中 `if (streamingSession != null) streamingSession.cancel();`。
  - `STREAM_CACHED` 后 `replay()` 走原确认框 → `startPlaybackNow()` → `mergedAudioFile` 存在 → `playMerged(mergedAudioFile)`（`playingStreamingSource=false`）；`doSave()` 走现有 merged/mixed 路径，无需流式分支（`audioSourceText`/`mergedWordBoundaries`/`mergedTotalDurationMs` 已按上登记）。

- [x] **Step 1: 编译现状检查**（Task 9 已通过；本任务按上述接口实现，全部方法 ≤50 行，超过则拆私有小方法如 `applyPreparedState(mp, streaming)`、`promoteRawFallback(session)`、`cleanupStreamTempFiles()`）。
- [x] **Step 2: 编译 + 全量单测**

Run: `$env:GRADLE_USER_HOME='D:\EdgeTTS-App\.gradle-home'; cd D:\EdgeTTS-App; .\gradlew.bat --no-daemon -q testDebugUnitTest`
Expected: 全量 PASS。

- [x] **Step 3: 代码规范检查**

Run: `pwsh -NoProfile -File 'C:\Users\Administrator\.agents\skills\code-standards\scripts\check-limits.ps1'`
Expected: 新增文件全部通过（≤500 行、函数 ≤50 行）；`MainActivity.java` 保持既有豁免。

- [x] **Step 4: 提交** `feat: 完成流式播放内核共用、停止清理与后处理导出`

---

### Task 11: 全量验证 + 真机验收 APK

**Files:**
- No new source; build artifact: `app/build/outputs/apk/release/app-release.apk`（复制到 `%TEMP%\opencode\EdgeTTS-test-streaming.apk`）

- [x] **Step 1: 全量单测**

Run: `$env:GRADLE_USER_HOME='D:\EdgeTTS-App\.gradle-home'; cd D:\EdgeTTS-App; .\gradlew.bat --no-daemon -q testDebugUnitTest`
Expected: 全部 PASS（含新增 `EdgeTtsProtocolTest`、`StreamDurationEstimatorTest`、`StreamWordMapperTest`、`StreamingBufferTest`、`LocalAudioBridgeTest`、`EdgeStreamClientTest`、`StreamingStateMachineTest`、`PlayClickGuardTest`、`StreamingSessionTest` 及存量测试）。

- [x] **Step 2: 构建测试 APK（不升版本号）**

Run: `$env:GRADLE_USER_HOME='D:\EdgeTTS-App\.gradle-home'; cd D:\EdgeTTS-App; .\gradlew.bat --no-daemon -q assembleRelease`
Expected: BUILD SUCCESSFUL；复制 `app\build\outputs\apk\release\app-release.apk` 为 `C:\Users\Administrator\AppData\Local\Temp\opencode\EdgeTTS-test-streaming.apk`（若 release 需签名沿用现有 `keystore.properties`）。

- [x] **Step 3: 真机验收（spec 7.2 十项）**（2026-12-30 用户确认真机验收通过）

逐项验证并记录：短文本流式起播、长文本多段无间隙、暂停后台收完/续播/停止删除未收完、断网失败可重试、收完后响度校准+BGM 导出与批量一致且复播走本地规范文件、连点播放无双流、文本改动确认框、老夏线路提示、批量生成回归、封面/音量/后台对齐/高亮。未通过则修复并重跑对应单测与设备验证。

- [x] **Step 4: 提交计划勾选与最终改动（本地，不推送）**

```bash
cd /d/EdgeTTS-App && git add -A app/src docs/superpowers/plans && git commit -m "feat: 实现流式播放（本地 HTTP 桥 + MediaPlayer 共用内核）"
```
（若用户真机未确认，不 push/tag/Release/R2；版本号保持 1.5/6，待用户确认后再按发布流程升版本与更新站点。）

---

## 实现状态（2026-12-30）

- Task 1–10、Task 11 Step 1/2/4 已完成：226 个 JVM 单测全过（37 个测试类，0 失败）。
- `check-limits.ps1`：本次新增文件全部通过（≤500 行 / 函数 ≤50 行）；`MainActivity.java` 沿用既有豁免。存量 Mp3Tag/AudioMetaPanel 等超限项未改动。
- 测试 APK：`C:\Users\Administrator\AppData\Local\Temp\opencode\EdgeTTS-test-streaming.apk`（当时版本 1.5/6；用户真机验收通过后已升版本 1.6 / versionCode 7、打 tag `v1.6` 并发布到 Gitee + GitHub Releases）。
