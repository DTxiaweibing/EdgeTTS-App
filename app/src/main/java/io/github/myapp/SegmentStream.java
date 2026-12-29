package io.github.myapp;

/** 单段流式合成的抽象（默认实现 EdgeStreamClient；测试可注入假流）。 */
public interface SegmentStream {
    void start() throws Exception;
    void cancel();
}
