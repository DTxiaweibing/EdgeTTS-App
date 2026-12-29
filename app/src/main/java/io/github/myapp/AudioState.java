package io.github.myapp;

/** 当前「是否有可用音频 / 处于哪条生成或播放路径」的显式状态（不靠文件是否存在判断）。 */
public enum AudioState {
    NONE,
    GENERATING,
    GENERATED,
    STREAMING,
    STREAM_CACHED
}
