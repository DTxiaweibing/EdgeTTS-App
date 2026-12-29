# Edge TTS App 流式播放设计（2026-12-30）

## 1. 背景与目标

当前 App 必须先点「生成音频」完成全部段落的批量合成并落盘，才能点「播放」。
本次新增「播放即流式」：

- 没有生成音频时，直接点「播放」：通过微软 Edge WebSocket 边收音频帧边播（边收边写临时缓存）。
- 已生成音频时：保持现有行为，播放本地文件（合并 mp3 或分段文件）。
- 流式播放期间完整覆盖现有体验：暂停 / 续播 / 停止、朗读高亮、封面转盘、进度、音量、文本改动确认框。

### 1.1 前置可行性验证结论（真机探针 `StreamProbe.apk`）

方案选型 **A**：保留 `android.media.MediaPlayer`（不引 Media3/AndroidX 新依赖），App 内起
`127.0.0.1` 本地 HTTP 桥接，WebSocket 音频帧边到边写、边喂 MediaPlayer。

真机实测（Edge 直连 48kbps/24kHz MP3 样本）：

| 场景 | 结果 |
|---|---|
| A 实时 6KB/s 喂流 · HTTP/1.0 无 Content-Length | `onCompletion` 正常播完，起播 0.45s |
| B 数据快速到达 · HTTP/1.0 无 Content-Length | `onPrepared` 0.06s，起播 0.33s，正常播完 |
| C 实时喂流 · HTTP/1.1 chunked | 正常播完，起播 0.34s |
| D 实时喂流 + 播到 2.5s 暂停 1.5s 再续播 | 暂停漂移 0ms，续播正常，正常播完 |

关键结论（设计必须遵守）：

1. HTTP/1.0 无 Content-Length、结束关连接即可，EOF 触发的是正常 `onCompletion`，不是 `onError`。
2. `MediaPlayer.getDuration()` 始终返回 **-1** → 流式时进度/时长必须自算。
3. MediaPlayer 需要缓冲到一定量（或 EOF）才 `onPrepared`：短样本在实时喂流时等到流结束才 prepared；
   真实 Edge 拉流约 100KB/s+（21.6s 音频约 1s 收完），起播延迟约 0.5～1s 量级，必须有「准备中/缓冲中」状态。
4. 暂停/续播由 MediaPlayer 正确处理，暂停期间进度不动。

## 2. 需求决策（已与用户确认）

1. **流式范围**：仅微软直连线路支持流式；老夏线路（含 15 个工坊专属音色）无音频时点「播放」只提示
   「老夏线路暂不支持流式播放，请先点『生成音频』」，不自动触发生成。批量合成流程（含老夏、自动回退直连、
   响度校准、背景音乐预混）保持原样。
2. **流式落盘**：边播边写临时缓存文件；接收完成（不是播放完成）即视为 `STREAM_CACHED`，可直接导出/保存/进音频库；
   再次播放直接用缓存文件；中途点「停止」则丢弃并删除未完成临时文件。**不得引入句间间隙**。
3. **暂停语义**：暂停只暂停 MediaPlayer，WebSocket 继续在后台收完并写入临时缓存；只有点红色「停止」才断开 WebSocket。
4. **长文本**：复用现有 500 字分段（`MAX_CHUNK_SIZE`）；首段起播，后续分段在后台顺序预取追加到同一临时 MP3/桥接流，
   WordBoundary 偏移按段累计。Edge 拉流远快于播放，下一段在上一段播完前就绪，段间无间隙。
5. **文本改动后点播放**：沿用现有「文本已改动」确认框（`showTextChangedBeforePlayDialog`）。
6. **后处理与批量一致**：响度校准与背景音乐混音都是整段 MP3 落盘后的后处理，不参与流式接收本身。
   流式全部段收完（`RECEIVING_DONE`）后，对完整缓存文件在后台执行与批量生成相同的后处理链：
   `LoudnessNormalizer.normalize(raw) → mergedAudioFile=校准文件 + WordBoundary +REENCODE_DELAY_MS 补偿 →
   mixNowIntoMemory() 预混背景乐到 mixedAudioData`。导出结果与「生成音频」完全一致（响度校准、背景乐、
   标签与映射）；校准/混音失败或未选背景乐时按现有逻辑回退（不阻断导出）。后处理不影响已经开始的流式播放
   （播放器仍从桥接读原始流，复播/导出改用处理后的规范文件）。
7. **显式状态标记**：是否生成完成/是否有音频用显式状态枚举判断，**不靠「文件是否存在」判断**（文件可能只写了一半）。
8. **停止**：红色「停止」必须同时停止播放器并断开 WebSocket 连接、关闭本地桥。
9. **防抖**：重复点「播放」要防抖，发起新流式前先取消/断开上一条连接与流。

## 3. 状态模型

### 3.1 音频状态 `AudioState`（纯 Java，可单测）

```
NONE
  ├─(生成音频)──► GENERATING ──(完成)──► GENERATED
  │                   └─(失败/停止且无可播段)──► NONE
  ├─(无音频点播放 · 微软直连)──► STREAMING ──(收完+后处理完成/或停止时已收完回退)──► STREAM_CACHED
  │                                  ├─(失败/未收完停止)──► NONE
  ├─(导入音频库 MP3 / 加载映射)──► GENERATED
  ├─(文本清空 / 换文档 / 新合成清理)──► NONE
  └─(流式缓存完成后复播)──► STREAM_CACHED（播放中不改状态）
```

| 状态 | 含义 |
|---|---|
| `NONE` | 当前无可用音频 |
| `GENERATING` | 批量合成进行中（原「生成音频」流程） |
| `GENERATED` | 批量生成/导入的音频可用（merged 文件或 chunks） |
| `STREAMING` | 流式会话活跃：WS 接收中 / 准备中 / 播放中 / 暂停（后台继续收） |
| `STREAM_CACHED` | 流式全部段接收完成并完成与批量一致的后处理（响度校准/背景乐预混，失败则回退）后，规范 mp3 可用，可导出、可复播 |

所有入口以状态判断，不以 `File.exists()` / `chunks.isEmpty()` 作为“是否有音频/是否完成”的门禁：

- `refreshPlayButton()`：播放按钮是否可点、文字（播放/暂停/续播）由 `playerState` + `AudioState` + 路由决定。
- `replay()` / `startPlaybackNow()`：按状态分流（生成音频 / 流式缓存 / 无音频走流式）。
- `updateUiState()`：`btnSave` 仅当 `AudioState == GENERATED || AudioState == STREAM_CACHED` 且空闲时可点（播放中沿用现有 busy 规则）。
- `doSave()`：流式缓存完成后的导出走标准 merged 文件路径。
- 文件存在性仅作底层读写兜底（读失败时报错，不当作状态判据）。

### 3.2 流式会话状态 `StreamState`

`IDLE → CONNECTING → RECEIVING → RECEIVING_DONE → POST_PROCESSING → COMPLETED`，另有 `CANCELLED`、`FAILED`。

- `RECEIVING_DONE`：全部分段已收完，原始 MP3 缓存完整（桥接收到 EOF，可开始后处理）。
- `POST_PROCESSING`：后台对完整缓存执行响度校准 → 背景音乐预混（与批量生成同一套流程）。
- `COMPLETED`：后处理结束（含校准/混音失败回退原始文件），调用 `promoteToCached()` 后进入 `STREAM_CACHED` 才允许导出。
- `CANCELLED` / `FAILED`：未收完则删除未完成临时文件；已收完（`RECEIVING_DONE`/`POST_PROCESSING` 被停止）时保留完整的
  原始缓存并回退为 `STREAM_CACHED`（纯人声/未校准），清理半成品校准/混音文件。
- 仅 `COMPLETED`（或停止后回退完成的完整缓存）允许 `promoteToCached()` 与导出。
- `CANCELLED` / `FAILED` 必须删除未完成临时文件、关闭桥与 WS。
- 会话状态由纯 Java 状态机类管理并单测。

## 4. 组件设计（新文件）

所有新逻辑放新文件；`MainActivity.java` 只做最小接线（不新增超过 50 行的方法），保持大文件不增长。
新文件每个 ≤500 行、函数 ≤50 行、不吞异常（R2/R3/R6）。

### 4.1 `EdgeTtsProtocol.java`（纯 Java，单测）

从 `DirectEdgeTTS` 抽取协议公共逻辑，`DirectEdgeTTS` 改用这些工具（带回归测试保持行为不变）：

- 构造 WS URL / token（`EdgeTtsClock`、`EdgeGec`、`TRUSTED_CLIENT_TOKEN`、`SEC_MS_GEC_VERSION`）。
- 生成 `speech.config` 文本（保持 `wordBoundaryEnabled=true`、`audio-24khz-48kbitrate-mono-mp3`）。
- 生成 SSML（voice、prosody rate/volume/pitch 规则与现有直连一致）。
- `stripAudioHeader(byte[])`：按 `Path:audio\r\n` 标记剥离头部取音频帧（找不到标记时的兜底与现有一致）。
- `parseWordBoundaries(String message)`：解析 `Path:audio.metadata` 的 WordBoundary
  （`Offset/10000`、`Duration/10000` ms、词文本对象/字符串兼容）。
- 判断 `turn.end`。

### 4.2 `EdgeStreamClient.java`

单段 WebSocket 流式客户端：

- 回调接口：
  ```java
  interface Listener {
      void onAudio(byte[] audioFrame);                 // 已剥离头部
      void onWordBoundary(long startMs, long endMs, String word);
      void onSegmentDone();                            // 收到 turn.end / 正常关闭
      void onError(String message);                    // 连接/协议/写入错误
  }
  ```
- 构造：`EdgeStreamClient(voice, text, locale, ratePercent, connectTimeoutMs, Listener)`。
- `start()` 阻塞执行单段连接/发送/等待（供会话 worker 线程调用）；`cancel()` 立即关闭当前 `WebSocketClient`
  （线程安全，任意线程可调）。
- 取消位为**实例级** `AtomicBoolean`，不使用 `DirectEdgeTTS` 的静态 `cancel`/`lastWordBoundaries`，
  避免与批量合成互相干扰。
- 连接阶段失败重试 3 次（每次重新对时 + 稍等），已收到音频帧后失败不重试、直接 `onError`。
- 与 `DirectEdgeTTS.synthesizeOnce` 的协议/超时语义保持一致。

### 4.3 `StreamingBuffer.java` + `LocalAudioBridge.java`

`StreamingBuffer`（纯 Java，单测）：

- 表示一个只追加的音频字节缓冲：`append(byte[], len)`、`finish()`、`awaitAvailable(offset, timeoutMs)`、
  `bytesWritten()`、`isFinished()`、`readInto(offset, byte[] dst)`。
- 数据落盘由会话写线程完成；`StreamingBuffer` 负责已写长度与**可读长度**的发布/等待（顺序写、flush 后再发布）。
- 保证：桥接读到的字节 ⊆ 已落盘字节；写入顺序与 WS 帧顺序一致，不跳帧、不重复。

`LocalAudioBridge`：

- 在 `127.0.0.1` 上绑定随机端口（`ServerSocket(0, ..., InetAddress.getByName("127.0.0.1"))`）。
- 每个连接：读取请求头（只记录日志；若出现 `Range` 仍返回 200 从头开始）→
  写响应头 `HTTP/1.0 200 OK\r\nContent-Type: audio/mpeg\r\nConnection: close\r\nCache-Control: no-store\r\n\r\n`
  （无 `Content-Length`）→ 循环从缓存文件/缓冲读取已发布字节写 socket 并 flush → 全部段完成且写完则关闭连接（EOF）。
- 独立 accept 线程 + 连接线程；`stop()` 关闭全部 socket 与 server，线程安全，可重复调用。
- 连接资源关闭不抛未处理异常（R6：记录日志，不静默吞）。

### 4.4 `StreamDurationEstimator.java`（纯 Java，单测）

Edge 音频为 24kHz / 48kbps CBR → **6000 字节/秒**（`129,600 字节 = 21.6s` 实测）。

- `bytesToMs(long bytes) = bytes * 1000 / 6000`。
- 状态：`completedSegmentsMs`（已完成段时长之和）、`currentSegmentBytes`、`lastWordEndInSegmentMs`。
- 当前段时长估算 = `max(bytesToMs(currentSegmentBytes), lastWordEndInSegmentMs)`。
- 总时长估算 = `completedSegmentsMs + 当前段估算`。
- 段结束时：`completedSegmentsMs += max(bytesToMs(该段字节), 该段最后词 endMs)`，清空当前段计数。
- 全部段结束：总时长 = `completedSegmentsMs`（按字节精确）。
- 供进度条、封面转速、`effectiveDuration` 使用。

### 4.5 `StreamWordMapper.java`（纯 Java，单测）

- 与现有多段合并相同的字符定位算法：按全文顺序 `indexOf(word, textCursor)` 查找，找不到则用 `textCursor`。
- 输入：该段 `WordBoundary` 列表（段内 ms）+ 段起始时间偏移（`completedSegmentsMs`）+ 全文 + 当前 `textCursor`。
- 输出：追加到共享 `List<long[]>`，元素为 `[startMs, endMs, charPos]`（合并后全局绝对时间），与现有
  `mergedWordBoundaries` 格式一致，`findCharPosByTime(posMs)` 直接复用。
- 对位失败兜底（最后一个词字符位置 < 全文 50%）与现有批量合并一致：改时间比例均分。

### 4.6 `StreamingSession.java`（编排，薄封装）

职责：

- 输入：`voice`（短名/locale）、`ratePercent`、全文 `text`、分段列表 `pieces`、`offsets`、缓存目录、回调到 UI 线程。
- 持有：`StreamState`、`EdgeStreamClient`（当前段）、`StreamingBuffer`、`LocalAudioBridge`、原始流临时文件
  `getCacheDir()/tts_stream/stream_<timestamp>.mp3`（桥接数据源）、后处理产物
  `edge_stream_<ts>_norm.mp3` / 混音字节 `mixedAudioData`、写线程、worker 线程、`AtomicBoolean cancelled`、
  `StreamDurationEstimator`、`List<long[]> wordBoundaries`、各段完成情况。
- 启动：
  1. 清理无主 `stream_*.mp3`，创建临时文件与 `FileOutputStream`（缓冲写）。
  2. 启动 `LocalAudioBridge`（绑定端口后立刻回调 `onBridgeReady(url)` 给 UI 起 MediaPlayer）。
  3. worker 线程循环各段：创建 `EdgeStreamClient` → `start()`；
     `onAudio`：入队写线程（顺序写文件 + flush + 更新缓冲已发布长度 + 更新 `StreamDurationEstimator` 字节数）；
     `onWordBoundary`：`StreamWordMapper` 增量追加到共享列表；
     `onSegmentDone`：结束该段计数、`completedSegmentsMs` 累加、立刻进入下一段；
     全部段完成 → 关闭写线程/刷新文件 → `StreamState.RECEIVING_DONE` → 通知桥 EOF（MediaPlayer 正常收到 EOF，
     不影响播放）→ 回调 UI `onAllSegmentsDone()` → 进入后处理。
- 后处理（`POST_PROCESSING`，在会话 worker 线程继续执行，与批量生成 worker 同顺序）：
  1. `LoudnessNormalizer.normalize(rawTemp, normOut)`；成功则规范文件 = `normOut`，内容与 batch 一致，
     且对已累计的 `mergedWordBoundaries` 每个 `[start,end]` 加 `+LoudnessNormalizer.REENCODE_DELAY_MS`（22ms）；
     失败/异常则规范文件 = `rawTemp`，不加延迟补偿（记录日志，不阻断）。
  2. 更新标准模型字段：`mergedAudioFile = 规范文件`、`mergedTotalDurationMs = probeAudioDurationMs(规范文件)`
     （失败兜底用 `completedSegmentsMs`）、占位 `Chunk(audioFile=规范文件, text=全文, startOffset=0)` 加入 `chunks`、
     `audioSourceText = 全文`、`hasExactWordMap = true`、`mergedWordBoundaries` 替换为流式累计结果。
  3. 调用与批量相同的 `mixNowIntoMemory()`（读取 `mergedAudioFile` → `doMixInMemory`；未选 BGM/失败则保持
     `mixedAudioData = null`，导出回退纯人声）。后处理期间 `uiBusy` 保持 true，保存按钮不可点；
     状态栏若仍在播放显示「流式播放中…（正在优化音频）」，暂停中则不改暂停提示。
  4. 完成后 `StreamState.COMPLETED` → 回调 UI `promoteToCached()`：`AudioState = STREAM_CACHED`、刷新按钮/状态栏
     （若播放已自然结束则显示「流式接收完成 ✓ 已缓存，可保存」；仍在播放则保持播放状态，播完后保存按钮可用）。
- 取消 `cancel()`（可任意线程调用）：
  - 置 `cancelled` → 当前 `EdgeStreamClient.cancel()` → 中断/等待 worker（后处理步骤间检查 `cancelled` 并提前退出）→
    关写线程 → `bridge.stop()`；
  - 若尚未 `RECEIVING_DONE`：删除已落盘的原始缓存及半成品 → 状态 `CANCELLED` → UI 回到未开始播放状态
    （`AudioState=NONE`、`playerState=IDLE`、进度隐藏、封面停转回正、保存按钮禁用、播放按钮恢复为「播放」）；
  - 若已 `RECEIVING_DONE`/`POST_PROCESSING`：保留完整原始缓存文件，清理半成品 norm/mix 文件，
    以原始缓存调用 `promoteToCached(fallbackRaw=true)`（不加 22ms 延迟补偿、`mixedAudioData=null`）→ `STREAM_CACHED`。
- 失败 `fail(reason)`：同上清理并删除未完成临时文件 → 状态 `FAILED` → 回调 UI 回 `NONE`。
- `promoteToCached(...)`：返回/回调结果对象（规范文件、`wordBoundaries`、总时长、全文、`mixedAudioData` 状态），
  登记标准模型（见上）并置 `AudioState = STREAM_CACHED`，刷新保存按钮/状态栏。
- 状态线程安全：`StreamState` 迁移在同步块内；UI 回调全部 `uiHandler.post`。

### 4.7 `MainActivity.java` 最小接线

新增字段：

- `AudioState audioState = AudioState.NONE`（或 `StreamingStateMachine` 实例）
- `StreamingSession streamingSession`
- `boolean streamStarting`（防抖）
- `long lastPlayClickAt`（400ms 时间闸）

改动点：

1. **播放按钮可用性** `refreshPlayButton()`：
   - `playerOccupied = playerState != IDLE`；
   - 空闲可点条件：`!uiBusy && !previewMode && (audioState == GENERATED || audioState == STREAM_CACHED || (audioState == NONE && canStreamNow()))`；
   - `canStreamNow()`：文本非空、非 `showingLostPlaceholder`、非 `loadedFromLibrary`、非 `GENERATING`、
     `!WorkshopVoices.shouldUseLaoxia(TtsRouteSettings.isLaoxia(this), shortName)`。
     老夏线路且无音频时按钮仍可点（或保持禁用但点击提示，二选一在实现时统一为「可点并提示」）。
2. **`onPlayPauseClicked()` / `replay()`**：
   - `IDLE` 点播放进入 `replay()`：
     - 防抖：`now - lastPlayClickAt < 400` 或 `streamStarting` 直接忽略；记录时间。
     - `audioState == GENERATED || STREAM_CACHED`：现有确认框逻辑 → `startPlaybackNow()`。
     - `audioState == NONE`：
       - `canStreamNow()` → `startStreamingPlayback()`；
       - 老夏线路 → Toast/状态栏「老夏线路暂不支持流式播放，请先点『生成音频』」。
     - `STREAMING` 活跃时不会走到这里（播放器占用中）。
3. **`startStreamingPlayback()`**（新方法，拆小步）：
   - `streamStarting = true`；先取消任何残留会话/播放器（`cancelStreamingSession()` + release player）；
   - `audioSourceText = 当前文本`（用于文本改动确认）；
   - 清空 `chunks`/`mergedAudioFile`/`mergedWordBoundaries`/`mergedTotalDurationMs`（旧音频状态已不是当前文本或即将被替换）；
   - 创建 `StreamingSession`，启动；
   - `onBridgeReady(url)`：创建 MediaPlayer（`setDataSource(url)`、`prepareAsync`），走共用播放准备流程；
   - `setPlayerState(PLAYING)`、`currentAction = PLAYING`、`updateUiState(true)`、状态栏「流式加载中…」；
   - `streamStarting = false`。
4. **共用播放准备逻辑**（从 `playMerged` 抽出，供 `playMerged` 与流式共用，参数化数据源与时长来源）：
   - `onPrepared`：`playerPrepared = true`；`applyVolumeToPlayer()`；若 `PAUSED` 则等待续播；
     重置 `coverClockReady`/`coverClockStartMs`/封面 0°；`mp.start()`；`startProgress(effectiveTotalMs, 0)`；
     `startCursorFollow()`；状态文字（流式：「流式播放中」/普通：「朗读中」）。
   - `onCompletion`：统一自然播完收尾（IDLE、封面 0°、隐藏进度、`updateUiState(false)`）；
     流式：后处理完成时已 `promoteToCached()`（`COMPLETED` 后）；若播完时后处理仍在进行，
     状态栏先显示「全部朗读完成 ✓」，后处理结束后自动置 `STREAM_CACHED`、刷新按钮并显示可保存提示。
   - `onError`：流式会话 `fail()` → 清理 + 状态回 `NONE` + 提示；普通保持原逻辑。
5. **`cursorUpdateRunnable`**：
   - 不再 `dur <= 0` 直接 return；计算 `effectiveDur = isStreamingPlayback() ? streamingSession.estimatedTotalMs()
     : (dur > 0 ? dur : streamingSession.estimatedTotalMs())`。
   - 高亮/滚动分支条件从 `mergedAudioFile != null && exists()` 扩展为 `isMergedLikePlayback()`
     （普通 merged 文件 或 流式会话活跃/流式缓存）。
   - 其余 cover ticker / 封面 `setSpinForRemaining(total, ...)` / `updateProgressForCurrent()` 用 `effectiveDur`。
6. **暂停/续播**：
   - `pausePlayback()`：不取消流式会话；状态文字流式时「已暂停（后台继续缓存）」。
   - `resumePlayback()`：`mergedMode` 改为 `isMergedLikePlayback()`；其余沿用。
7. **`stopAll()`**：
   - 先 `userStopped = true`、`setPlayerState(IDLE)`、`stopCursorFollow()`、`hideProgress()`；
   - `DirectEdgeTTS.cancelSynthesize()`、`LaoxiaTtsClient.cancel()` 保持；
   - 若 `streamingSession != null`：`streamingSession.cancel()`（断 WS + 关桥 + 清理半成品；未收完则删残片回 `NONE`；
     已收完/后处理中则取消后处理、保留完整原始缓存并回退 `promoteToCached(fallbackRaw=true)` → `STREAM_CACHED`）；
     若会话已完成并已 `promoteToCached()`：仅停止播放，保留处理后的规范文件（含响度校准/混音）与 `STREAM_CACHED` 状态；
   - 释放 MediaPlayer（先清 listener 再 stop/release，保持现有顺序）；
   - 状态文字按 `currentAction`；`updateUiState(false)`。
8. **状态迁移点**：
   - `doSynthesize` 开始：`setAudioState(GENERATING)`；成功：`setAudioState(GENERATED)`；
     失败/停止：若 `chunks` 非空沿用现有“部分段可播”→ `GENERATED`，否则 `NONE`。
   - `clearImportedAudioState` / 换文档 / 清空文本 / 新合成清旧 chunk：`setAudioState(NONE)`（若当前正是这些入口）。
   - 导入音频库 MP3 / 加载映射完成：`setAudioState(GENERATED)`。
   - 流式 `onBridgeReady` 前：`setAudioState(STREAMING)`；全部段收完进入后处理（仍 `STREAMING`）；
     后处理完成 `COMPLETED` → `promoteToCached()` → `STREAM_CACHED`；后处理中被停止 → 保留完整原始缓存
     `promoteToCached(fallbackRaw=true)` → `STREAM_CACHED`；未收完失败/中途停止：`NONE`。
9. **`doSave()`**：
   - 入口判断改为 `audioState == NONE` 时提示「没有可保存的结果」；`GENERATING`/`STREAMING`（含后处理中）保存按钮禁用；
   - `STREAM_CACHED`/`GENERATED` 走完全相同的现有导出路径：优先 `mixedAudioData`（已预混背景乐，若有）→
     否则读取 `mergedAudioFile`（响度校准后的规范文件）→ `buildWordMapText` + Mp3Tag 嵌入 + 云端 md5；
     流式缓存与批量生成的导出产物一致（响度校准、背景乐、标签、映射）；
   - 仅当后处理被停止或回退原始缓存（`fallbackRaw`）时 `mixedAudioData == null` 且未校准，沿用现有
     “未混入背景音乐”提示路径即可，不再有流式专属纯人声文案。
10. **`isStreamingPlayback()` / `isMergedLikePlayback()`**：统一判断辅助，避免各处散落条件。
11. **生命周期**：`onDestroy` / 启动时清理 `tts_stream/` 无主残片；重启后状态为 `NONE`。

## 5. 关键流程

### 5.1 无音频 · 微软直连 · 点播放

1. `onPlayPauseClicked`（IDLE）→ `replay()` → 防抖 → `audioState == NONE && canStreamNow()` → `startStreamingPlayback()`。
2. 清旧模型 → `AudioState = STREAMING` → 建 `StreamingSession`（绑定 127.0.0.1 随机端口）→ `MediaPlayer.setDataSource(url)` + `prepareAsync()`。
3. worker 连第一段 Edge WS → 音频帧剥离头部 → 写线程顺序写 `stream_*.mp3`（flush 后发布长度）→ 桥接线程读到即写 socket。
4. MediaPlayer 缓冲足够/EOF 后 `onPrepared` → `start()` → 首帧出声（0.3～0.5s 后）→ `cursorUpdateRunnable` 用估算时长 + `mergedWordBoundaries` 高亮/滚动/封面。
5. 第一段结束立刻连第二段 WS，音频帧继续追加到同一文件/同一桥接流；`StreamWordMapper` 累加时间偏移；段间字节连续无间隙。
6. 全部段收完 → `RECEIVING_DONE` → 桥 EOF → 后台后处理（`LoudnessNormalizer` 响度校准 → `mergedAudioFile=校准文件` + WordBoundary `+22ms` 延迟补偿 → `mixNowIntoMemory()` 预混背景乐到 `mixedAudioData`）→ `COMPLETED` → `promoteToCached()`（标准模型 + `STREAM_CACHED`）→ 保存按钮可用；MediaPlayer 播到流末尾触发 `onCompletion` → IDLE。后处理在后台进行，不打断已经开始的播放，也不影响段间连续性。

### 5.2 暂停 / 续播

- 暂停：`player.pause()`；会话继续接收并落盘直到全部段完成（收完后的后处理与 `promoteToCached()` 可在暂停中后台完成，状态 `STREAM_CACHED`，
  但 `playerState` 保持 `PAUSED`，播放器仍指向同一桥接 URL）；续播：`player.start()`（若桥已 EOF 仍可续播——探针 D 场景验证了同连接续播；
  若 MediaPlayer 意外无法继续，则回退为用缓存文件重建播放器并定位到暂停位置）。
- 播放中文本不可被误改？保持现有输入框编辑行为与确认框。

### 5.3 停止

- `stopAll()`：`streamingSession.cancel()`（置取消位 → 关 WS → 中断 worker → 关写线程 → `bridge.stop()` → 清理半成品）→
  释放 MediaPlayer → UI 复位。
  - 尚未收完全部段：删除已落盘的全部原始缓存与半成品，**回到未开始播放状态**——`AudioState=NONE`、`playerState=IDLE`、
    `currentAction=NONE`、`uiBusy=false`、进度条隐藏、封面停转回正、文本框恢复可编辑、保存按钮禁用（无可保存内容）、
    播放按钮恢复为「播放」（微软直连且文本非空时仍可再点播放重新流式）；状态栏显示「已停止」。
  - 已收完（`RECEIVING_DONE`/`POST_PROCESSING` 中）：保留完整原始缓存，取消后处理并清理半成品，
    回退登记为 `STREAM_CACHED`（纯人声/未校准），可复播/导出。
- 若已 `STREAM_CACHED` 后点停止：只停播放器，保留处理后的规范文件与 `mixedAudioData`（含响度校准/背景乐，若有），
  可再点播放直接播本地缓存文件（`playMerged(mergedAudioFile)`）。

### 5.4 流式缓存复播 / 导出

- `STREAM_CACHED` 时 `replay()`：走现有确认框校验文本 → `startPlaybackNow()` → `mergedAudioFile`（后处理后的规范文件，正常为响度校准文件）存在 → `playMerged(mergedAudioFile)`（本地文件，有真实时长；此时不是桥接原始流）。
- `doSave()`：与批量生成完全同路——优先 `mixedAudioData`（已预混背景乐，若有）否则读取 `mergedAudioFile` 字节 → 写 Download/EdgeTTS/ → 嵌入映射表/歌词/封面标签 → 云端同步（现有逻辑）。

### 5.5 失败

- 连接失败（尚未收到该段音频）：重试 3 次（重新对时）；仍失败 → `fail()`：清理并删缓存 → `AudioState.NONE` →
  状态栏/Toast「流式播放失败：<原因>」；用户可再点播放重试或点「生成音频」。
- 收到部分音频后失败：不重试，`fail()` 清理全部，避免残片/跳段；提示同上。
- 首段 0 字节：按失败处理。
- 老夏线路无音频点播放：仅提示，不建会话、不改状态。

## 6. 非功能约束与代码规范

- 新逻辑全部放新文件：`EdgeTtsProtocol.java`、`EdgeStreamClient.java`、`StreamingBuffer.java`、
  `LocalAudioBridge.java`、`StreamDurationEstimator.java`、`StreamWordMapper.java`、`StreamingSession.java`，
  以及纯 Java 状态机/辅助类；每个 ≤500 行、函数 ≤50 行。
- `MainActivity.java` 保持 `standards-exempt` 现状，只做最小接线；新增方法 ≤50 行，优先把可计算逻辑放新文件。
- 不吞异常（R6）：桥接/WS/线程异常必须记录日志并走状态机的失败路径。
- 依赖：不新增第三方依赖（复用现有 `Java-WebSocket`、`fastjson`、JDK/Android SDK）。
- 测试：改逻辑必须带 JUnit 测试，放同目录，禁止 sleep。
- 发布节奏：实现完成 → 全量单测 + `check-limits.ps1` → 本地构建 APK 交用户真机测试 → 用户确认后才允许升级版本号/push/tag/Release/R2/网站更新。

## 7. 测试计划

### 7.1 单元测试（JVM，同目录）

- `EdgeTtsProtocolTest`：音频帧头部剥离（含无标记/多帧/边界）；WordBoundary JSON 解析（对象/字符串文本、多词）；
  SSML/config 输出与既有字段一致；turn.end 判定。
- `StreamDurationEstimatorTest`：6000B/s 字节换算；段内 WordBoundary 校准；跨段累计；完成时总时长。
- `StreamWordMapperTest`：单段/多段偏移累加；顺序 `indexOf` 字符定位；重复词顺序对位；对位失败比例兜底。
- `StreamingBufferTest`：写入发布顺序、`awaitAvailable`、`finish`、越界/空写入、部分读取。
- `StreamingStateTest`：`AudioState` 与 `StreamState` 迁移合法/非法路径；仅完成态可导出；取消/失败清理判定；
  防抖/单会话约束（重复启动拒绝）。
- 后处理纯逻辑辅助测试：响度校准成功后对 `mergedWordBoundaries` 统一加 `+REENCODE_DELAY_MS`；校准失败或停止回退
  （`fallbackRaw`）不加补偿；`RECEIVING_DONE → POST_PROCESSING → COMPLETED` 与停止回退路径。
- `DirectEdgeTTS` 回归：抽取协议工具后原有行为单测/真机回归不变。

### 7.2 真机验收清单

1. 短文本（<500 字）未生成直接点「播放」：WS 流式起播，边收边播，有高亮/进度/封面旋转，播完状态正常。
2. 长文本（>500 字，多段）：首段起播后后台追加，段与段之间听感无间隙；高亮跨段不跑偏。
3. 播放中点「暂停」：后台继续收完缓存，续播位置准确；再点「停止」：WS 断开、无残留连接/临时文件（未完成时）。
4. 粘贴 / 断网：显示失败提示，可重试；不残留半截缓存，按钮恢复。
5. 流式收完后：后台响度校准与背景音乐预混按现有配置生效；保存按钮可用，导出 mp3 与批量生成产物一致（响度、背景乐、标签、映射），再次点播放走本地规范文件不重连；若后处理中途点停止，回退保留纯人声缓存仍可导出。
6. 连点「播放」多次：不出现双流/双声；先断旧流再起新流。
7. 文本改动后点播放：弹「文本已改动」确认框，两个分支行为正确。
8. 老夏线路/工坊专属音色无音频点播放：提示先生成音频，不建 WS。
9. 原有批量生成（微软直连 + 老夏 + 自动回退）回归通过。
10. 封面转盘、音量调节、后台回前台位置对齐、文本高亮平滑与现有行为一致。

## 8. 范围外（本次不做）

- 老夏线路流式代理 / Worker WebSocket 改造（老夏仍为整段返回，只走生成音频）。
- 流式播放中拖动进度条/跳转（现有也不支持拖动合并播放的 seek；不新增）。
- 流式缓存跨进程/重启持久化（仅本次会话有效，重启清理）。
