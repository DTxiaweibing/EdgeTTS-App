package io.github.myapp.r2;

/**
 * 存储访问过程中可向用户展示的失败。
 *
 * <p>消息面向最终用户，应说明「哪里失败了」而不是堆栈细节。
 */
public class R2Exception extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public R2Exception(String message) {
        super(message);
    }

    public R2Exception(String message, Throwable cause) {
        super(message, cause);
    }
}
