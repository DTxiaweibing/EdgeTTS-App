# Edge TTS

Android 上的 Edge 语音合成朗读器。输入或导入文本，用微软 Edge 的在线语音合成，逐段合成后合并成一个 mp3 播放和下载。

不依赖任何第三方 TTS App，直接用 WebSocket 连微软的语音服务。

---

## 功能

### 语音合成

- **318 个在线音色**，启动时从 Edge 拉取最新列表并缓存 6 小时
- **29 个常用音色置顶**，包括 14 个中文音色（大陆 / 东北 / 陕西 / 台湾 / 粤语）
- 中文音色自动带性格标签（温暖 / 活泼 / 幽默 / 专业 / 可靠……），从 Edge 返回的英文性格词翻译而来
- 支持多语言音色，如 `en-US-AvaMultilingualNeural`
- **语速调节** ±50%
- **试听**：先合成一句短的确认音色，不用等整篇

### 长文本处理

- **自动分段**：按标点和字数切分，每段最多 500 字，长文也能读完
- **合并播放**：所有段合成完立即合并成一个 mp3，朗读时无段间停顿
- **播放 / 暂停 / 续播**：播放键是普通音乐播放器的三态按钮 —— 播放中点「暂停」保留位置，再点「续播」从原处继续；点「停止」或自然播完自动回到「播放」
- 支持 **导入 txt**（系统文件选择器，Android 10+ 分区存储也能用）

### 朗读跟随

- **精确定位滚动**：用 Edge 返回的 WordBoundary 时间戳 + 词文本，反查出每个词在原文中的准确字符位置，按播放进度滚到对应行
- **当前句高亮**：正在朗读的那一句加淡黄色底纹
- 不调用 `setSelection`，纯绘制层操作，不会和自动滚动打架

### 文件输出

- 合成结果合并为**单个 mp3**，保存在 `Download/EdgeTTS/`
- **文件名跟随导入的 txt**：导入 `三体.txt` → 输出 `三体.mp3`
- 没导入文件时用时间戳：`20261202_013544.mp3`

### 其他

- **运行时日志**：弹窗查看完整日志，含 Edge 协议交互细节，出问题好定位
- 键盘弹起不顶布局（`adjustNothing`）
- 音色列表后台刷新，不阻塞界面

---

## 截图

<!-- 待补充 -->

---

## 安装

### 直接安装

下载 [Releases](../../releases) 里的 apk，安装即可。

**系统要求**：Android 9（API 28）及以上

### 从源码编译

用 [AIDE+](https://play.google.com/store/apps/details?id=com.aide.ui) 打开项目目录直接编译，或者用 Android Studio / Gradle。

```bash
git clone https://gitee.com/xia-guard/EdgeTTS-App.git
cd EdgeTTS-App
```

用 Gradle 构建时注意 `app/build.gradle` 里的配置是给 AIDE+ 用的字面量写法，标准 Gradle 也能读。

---

## 使用方法

1. **输入文本**：在输入框里打字，或者点「导入 txt」选本地文件
2. **选音色**：下拉列表里挑，前面 29 个是置顶常用音色，中文在后面带性格描述
3. **调语速**：拖滑块，±50%
4. **试听**（可选）：点「试听」先听一小段，确认音色合适
5. **开始**：点「开始转换」，等待逐段合成完成
6. **播放**：点「播放」，文字会自动跟随滚动并高亮当前句；播放中按钮变「暂停」，暂停后变「续播」
7. **下载**：点「下载」，mp3 存到 `Download/EdgeTTS/`

---

## 技术实现

### 为什么不直接用 tts-edge-java 库

库本身封装了 WebSocket 通信，但只内置了 14 个中文音色，而且不好扩展。所以：

- 保留库的音色数据结构（`Voice` / `TTSVoice` / `VoiceTag`）
- **自己实现 WebSocket 通信**（`DirectEdgeTTS.java`），直接连微软接口

### Edge TTS 协议要点

- **WebSocket 地址**：`wss://speech.platform.bing.com/consumer/speech/synthesize/readaloud/edge/v1`
- **鉴权**：`Sec-MS-GEC` + `Sec-MS-GEC-Version` 参数，token 由时间戳和固定 client token 做 SHA256 生成
- **三次握手**：
  1. 发 `speech.config`（指定输出格式和 metadata 选项）
  2. 发 `ssml`（要合成的文本，带音色和语速）
  3. 收 `audio.metadata`（含 WordBoundary）+ 二进制音频帧
- **音频格式**：`audio-24khz-48kbitrate-mono-mp3`
- **WordBoundary**：`Offset` / `Duration` 单位是 100 纳秒，除以 10000 得毫秒

### 关键设计

**分段与合并**

文本按标点切成 ≤500 字的段，逐段合成，每段存一个临时 mp3。全部完成后依次拼接字节流成一个完整 mp3，播放和下载都用这一个文件。

**滚动定位**

播放起始前，把每段 WordBoundary 的时间戳累加成全局绝对时间，同时用词文本在原文里顺序查找（`indexOf(word, cursor)`），建立「时间 ↔ 字符位置」映射表。

播放时用 `MediaPlayer.getCurrentPosition()` 在映射表里二分查找，拿到精确字符位置，再：

- `layout.getLineForOffset(charPos)` → 滚到该行
- 找前后句末标点 → 高亮整句

解决了单纯用「播放进度 × 总字数」估算导致的文字跑在声音前面的问题（文本里的空行、标点会让比例失真）。

---

## 项目结构

```
app/src/main/java/io/github/myapp/
├── MainActivity.java      # 主界面、合成流程、播放、滚动高亮、保存
├── DirectEdgeTTS.java     # Edge WebSocket 直连、音色列表、WordBoundary
└── VoiceCatalog.java      # 音色数据源（目前 MainActivity 自带一套，这个备用）

app/src/main/java/io/github/whitemagic2014/tts/
├── EdgeGec.java           # Sec-MS-GEC token 生成
├── EdgeTtsClock.java      # 时间校准（服务器时间对齐）
└── bean/VoiceTag.java     # 音色标签数据结构

app/libs/                  # 本地 jar（手动下载，避免依赖传递问题）
├── tts-edge-java-1.3.3.jar
├── Java-WebSocket-1.6.0.jar
├── fastjson-1.2.83.jar
├── commons-lang3-3.17.0.jar
├── commons-text-1.13.1.jar
└── slf4j-api-2.0.16.jar
```

---

## 已知限制

- **`zh-CN-XiaoxiaoMultilingualNeural` 不存在**：微软没做中文多语言音色，Edge 只给英语 / 法语 / 意语 / 韩语 / 葡语做了多语言版
- **需要联网**：Edge TTS 是在线服务，音频实时合成
- **分段边界可能有轻微不自然**：段与段之间是直接拼字节流，不做淡入淡出
- **音色列表刷新后会重新排序**：置顶的 29 个音色始终在最前

---

## 版本历史

### v1.0 (2026-12-02)

首个发布版本。

- Edge WebSocket 语音合成，318 音色
- 长文本自动分段 + 合并成单个 mp3
- WordBoundary 精确定位滚动 + 当前句高亮
- 导入 txt / 试听 / 语速调节 / 运行时日志
- 中文音色性格标签（中文翻译）

---

## 仓库

- Gitee: https://gitee.com/xia-guard/EdgeTTS-App
- GitHub: https://github.com/DTxiaweibing/EdgeTTS-App

## 许可

本项目仅供个人学习使用。Edge 语音合成服务的使用条款以微软官方为准。
