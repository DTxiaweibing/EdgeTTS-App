package io.github.myapp;

/** 流式会话状态。 */
public enum StreamState {
    IDLE,
    CONNECTING,
    RECEIVING,
    RECEIVING_DONE,
    POST_PROCESSING,
    COMPLETED,
    CANCELLED,
    FAILED
}
