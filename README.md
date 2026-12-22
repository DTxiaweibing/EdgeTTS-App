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
- **播放音量** 0~100%（默认 100%），拖动即刻作用到正在播放的音频
- **响度校准**：整篇生成后由 FFmpeg 做两遍 EBU R128 loudnorm，统一到约 -16 LUFS，并把 true peak 限制在 -1.5 dBTP 以内；不同音色不再忽大忽小，也不会破音
- **试听**：先合成一句短的确认音色，不用等整篇
- **单段失败不中断**：某一段合成失败会自动跳过并继续后面的段，完成后提示跳过了哪几段

### 长文本处理

- **自动分段**：按标点和字数切分，每段最多 500 字，长文也能读完
- **合并播放**：所有段合成完立即合并成一个 mp3，朗读时无段间停顿
- **播放 / 暂停 / 续播**：播放键是普通音乐播放器的三态按钮 —— 播放中点「暂停」保留位置，再点「续播」从原处继续；点「停止」或自然播完自动回到「播放」
- 支持 **导入 txt**（系统文件选择器，Android 10+ 分区存储也能用）

### 朗读跟随

- **精确定位滚动**：用 Edge 返回的 WordBoundary 时间戳 + 词文本，反查出每个词在原文中的准确字符位置，按播放进度滚到对应行
- **当前句高亮**：正在朗读的那一句加淡黄色底纹
- 不调用 `setSelection`，纯绘制层操作，不会和自动滚动打架

### 音频库

- 点状态栏就能打开 **音频库**，列出 `Download/EdgeTTS/` 下所有已生成的 mp3（含大小、时间，最新的在前）
- 点一项 **直接加载**，原文和映射表都在就立刻恢复高亮，不用重新联网
- 每项右侧可 **删除**：先检查本地 mp3、`.ttsmap` 映射表、云端记录三样东西，弹窗明确告知会删什么，确认后一并清理

### 封面与歌曲信息

- **圆形封面转盘**：有封面时播放中匀速旋转，8 秒一圈为基准，多余时长平分到圈数，播完正好回到起始朝向；暂停定格、手动停止也要冻结
- **防抖**：等音频真正出声后才起转，播放过程中不做逐帧角度校正，开头不会回抖；转速按「总时长 − 起转前已播」分配，结尾自然落回 0°
- **退后台对齐**：切后台再回来时按真实播放位置一次性对齐角度
- **编辑歌曲信息**：点封面打开面板，改标题 / 艺术家 / 专辑 / 封面，写进 mp3 标签，外部播放器也能看到
- **原文嵌入歌词**：原文同时以歌词形式写进 mp3，外部播放器可显示

### 映射表云端同步

- 下载 mp3 时把 **原文 + WordBoundary 映射表** 上传到云端（Supabase），用 mp3 的 MD5 指纹配对
- **原文丢失也能救回来**：换设备、清缓存后重新从音频库加载音频，本地没映射表时输入框会显示占位提示，点「从网上下载」用音频指纹去云端找回原文和高亮数据
- 云端查不到会明确告知，不会一直转圈
- 只传映射表和原文，**不传音频**

### 文件输出

- 合成结果合并为**单个 mp3**，保存在 `Download/EdgeTTS/`
- **文件名跟随导入的 txt**：导入 `三体.txt` → 输出 `三体.mp3`
- 没导入文件时用时间戳：`20261202_013544.mp3`
- 每个 mp3 旁边写一个同名 `.ttsmap` 映射表，供下次加载时精确高亮

### 其他

- **记住上次的活**：文本、语速、音量、音色在切后台 / 重启后自动恢复
- **下载复用**：同一份文本 + 音色 + 语速之前下载过，点「生成音频」直接加载已下载的文件，不重复合成（播放音量不影响产物）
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

### 发布构建（签名）

在仓库根目录放一个不入库的 `keystore.properties`：

```properties
storeFile=D:\\path\\to\\debug.keystore
storePassword=你的密码
keyAlias=debugkey
keyPassword=你的密码
```

然后执行 `gradlew assembleRelease`，产物在 `app/build/outputs/apk/release/app-release.apk`。
签名配置会开启 V1 + V2 + V3 三种方案；debug 与 release 共用同一把密钥，保证覆盖安装签名一致。
没有 `keystore.properties` 的机器仍可正常编译 debug（回退默认调试签名），release 保持未签名。

---

## 使用方法

1. **输入文本**：在输入框里打字，或者点「导入 txt」选本地文件
2. **选音色**：下拉列表里挑，前面 29 个是置顶常用音色，中文在后面带性格描述
3. **调语速 / 播放音量**：拖滑块，语速 ±50%，播放音量 0~100%（只影响试听/播放，不影响导出文件）
4. **试听**（可选）：点「试听音色」先听一小段，确认音色合适
5. **生成音频**：点「生成音频」，等待逐段合成完成
6. **播放**：点「播放」，文字会自动跟随滚动并高亮当前句；播放中按钮变「暂停」，暂停后变「续播」
7. **下载产物**：点「下载产物」，mp3 存到 `Download/EdgeTTS/`
8. **再听旧音频**：点状态栏打开音频库，选已生成的 mp3 直接加载播放

首次使用下载 / 删除 / 音频库会请求 **「所有文件访问」权限**（Android 10+ 分区存储下才能写入和清理 `Download/EdgeTTS/`），按提示到系统设置里打开后返回即可。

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
  2. 发 `ssml`（要合成的文本，带音色、语速、音量）
  3. 收 `audio.metadata`（含 WordBoundary）+ 二进制音频帧
- **音频格式**：`audio-24khz-48kbitrate-mono-mp3`
- **WordBoundary**：`Offset` / `Duration` 单位是 100 纳秒，除以 10000 得毫秒

### 关键设计

**分段与合并**

文本按标点切成 ≤500 字的段，逐段合成，每段存一个临时 mp3。全部完成后依次拼接字节流成一个完整 mp3，播放和下载都用这一个文件。

每段合成失败只跳过该段（记入失败列表），不中断整体，避免前功尽弃。

**响度校准**

Edge 的 SSML `volume` 在 +50% 以上就会饱和（实测 +100% 只比 +0% 高约 3.5dB），且不同音色原始响度差 7 LU 以上；所以合成时固定用 `+0%`，整篇合并后再交给 FFmpeg：

1. 第一遍 `loudnorm` 只测量，拿到 `input_i / input_tp / input_lra / input_thresh / target_offset`；
2. 第二遍带实测值应用，`linear=true`（能纯增益就不动态压缩），输出 24kHz 单声道 64kbps MP3；
3. 目标 `I=-16 LUFS`、`TP=-1.5 dBTP`、`LRA=7`；混入背景音乐时在 `amix` 末端再加 `alimiter` 防止线性相加过载。

校准失败或遇到静音/过短音频时自动回退到未校准音频，不阻断生成。MP3 重编码会带来约 22ms 的编码器延迟，WordBoundary 时间会相应补偿。

**滚动定位**

播放起始前，把每段 WordBoundary 的时间戳累加成全局绝对时间，同时用词文本在原文里顺序查找（`indexOf(word, cursor)`），建立「时间 ↔ 字符位置」映射表。

播放时用 `MediaPlayer.getCurrentPosition()` 在映射表里二分查找，拿到精确字符位置，再：

- `layout.getLineForOffset(charPos)` → 滚到该行
- 找前后句末标点 → 高亮整句

解决了单纯用「播放进度 × 总字数」估算导致的文字跑在声音前面的问题（文本里的空行、标点会让比例失真）。

**映射表存取**

每份 mp3 旁写同名 `.ttsmap`（原文 + 映射表），加载时本地优先命中；本地没有就用 mp3 的 MD5 去云端 Supabase 查。

云端表只存原文和映射表，不存音频，靠音频指纹配对；查到后用 `writeMapToPublicDir()` 落盘回 `Download/EdgeTTS/`，下次就无需联网。

**文件权限**

Android 10+ 分区存储下读写 `Download/EdgeTTS/` 需要「所有文件访问」（`MANAGE_EXTERNAL_STORAGE`）。下载 / 删除 / 打开音频库统一走 `runWithFileAccess()`，没权限时先跳系统设置页申请，返回后继续原操作。

---

## 项目结构

```
app/src/main/java/io/github/myapp/
├── MainActivity.java      # 主界面、合成流程、播放器三态、滚动高亮、音频库、保存
├── DirectEdgeTTS.java     # Edge WebSocket 直连、音色列表、WordBoundary
├── MapCloud.java          # 映射表云端同步（Supabase）
└── VoiceCatalog.java      # 音色数据源（目前 MainActivity 自带一套，这个备用）

app/src/main/java/io/github/whitemagic2014/tts/
├── EdgeGec.java           # Sec-MS-GEC token 生成
├── EdgeTtsClock.java      # 时间校准（服务器时间对齐）
└── bean/VoiceTag.java     # 音色标签数据结构

app/src/main/res/layout/
├── main.xml               # 主界面
└── dialog_audio_library.xml  # 音频库弹窗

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
- **云端映射表依赖 Supabase**：服务不可用时只是查不到原文，不影响播放和下载

---

## 版本历史

### v1.3 (2026-12-18)

- **响度校准**：整篇合成后由 FFmpeg 做两遍 EBU R128 `loudnorm`，统一到约 -16 LUFS，true peak 限制在 -1.5 dBTP 以内；不同音色不再忽大忽小，也不会破音
- **播放音量**：改为 0~100%（默认 100%），只影响试听/播放、不影响导出文件；播放中可实时拖动
- **背景音乐**：新增闪避（人声响起时自动压低 BGM）；生成后立即预混音；混音末端加 `alimiter` 防止过载
- **歌曲信息与歌词**：导入外部 MP3 时按文件内容回填全部信息；修复关掉 SYLT 后歌词滚动；封面 APIC 帧前置；写入 TLEN 时长；停用 `.ttsmap` 伴生文件；R2 列表显示时长
- **导入音频**：导入 MP3 加工时按行估算歌词映射，保留并写回歌曲信息与歌词
- 版本号 1.3（versionCode 4）

### v1.2 (2026-12-06)

- **封面转盘**：圆形封面播放时旋转，8 秒一圈为基准、多余时长平分到圈数，播完回到起始朝向
- **防抖修复**：等音频真正出声才起转，播放中不做逐帧角度校正；转速按「总时长 − 起转前已播」分配，结尾自然归位
- **退后台对齐**：回前台按真实播放位置一次性对齐封面角度
- **暂停续播**：从定格角度继续转，结尾仍精确回位
- **歌曲信息面板**：编辑标题 / 艺术家 / 专辑 / 封面，写入 mp3 标签
- **歌词嵌入**：原文以歌词形式写进 mp3，兼容外部播放器
- 运行日志时间戳精确到毫秒，日志弹窗可一键清空

### v1.1 (2026-12-04)

- **播放器三态按钮**：播放 / 暂停 / 续播，播放中不再禁用按钮
- **音频库**：列出、加载、删除 `Download/EdgeTTS/` 下的 mp3
- **映射表云端同步**：原文和 WordBoundary 按音频指纹上传云端，换设备也能找回
- **原文丢失占位提示**：输入框内嵌「从网上下载」按钮，就地查询云端
- **音量调节** ±100%，播放中实时生效
- **下载复用**：同样配置重复生成时直接加载已下载文件
- **会话记忆**：文本、语速、音量、音色自动保存恢复
- **删除更稳**：统一「所有文件访问」权限，删除前检查本地文件与云端记录并明确告知
- **单段失败跳过**：不再中断整篇合成
- 修复日志多线程并发写入、删除动画不显示、云端记录查不到等问题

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

本项目仅供个人学习使用。Edge 语音合成服务的版权归微软所有。

---

## 生成直播配置（list.json）

侧边菜单 `生成直播配置` 可扫描 R2 中的 MP3/MP4，读取远端现有 `list.json`，按固定 schema 生成并上传新版本（只增版本号，不改历史 `start_timestamp` / 已有播放项）。

- **MP4 预处理（必须）**：上传视频前先执行  
  `ffmpeg -i input.mp4 -map 0 -c copy -movflags +faststart output.mp4`  
  这是无损 remux，只把 moov 前置；生成器可用一次 Range 读取时长。
- **Token 安全**：GitHub Token 只在本机 `SharedPreferences` 私有存储，运行时输入/使用；不会写入 `list.json`、不会写入源码/日志，也不会打进 APK。
- **格式约束**：输出严格使用现有实际 `list.json` 字段（`version/updated_at/marquee/carousel/sessions`），不输出 `public_domain/config/categories/host/title/cooldown_end` 等额外字段；`file`/视频字段保持相对 R2 key。
