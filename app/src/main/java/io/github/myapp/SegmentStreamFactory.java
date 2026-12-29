package io.github.myapp;

/** 创建单段流式客户端（StreamingSession 注入点，便于 JVM 测试）。 */
public interface SegmentStreamFactory {
    SegmentStream create(String locale, String voiceName, String content, int ratePercent,
                         int connectTimeoutMs, EdgeStreamClient.Listener listener);
}
