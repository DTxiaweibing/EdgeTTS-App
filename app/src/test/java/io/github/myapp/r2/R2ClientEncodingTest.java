package io.github.myapp.r2;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

import java.lang.reflect.Method;

/**
 * 编码规则测试：路径段与查询参数的编码规则不同，混用会导致签名不匹配。
 */
public class R2ClientEncodingTest {

    @Test
    public void pathSegmentKeepsSlashAsSeparator() {
        assertEquals("videos/2024%20%E7%89%87", encodePath("videos/2024 片"));
    }

    @Test
    public void pathSegmentEncodesSpecialCharacters() {
        assertEquals("a%20b", encodePath("a b"));
        assertEquals("a%2Bb", encodePath("a+b"));
        assertEquals("a%26b%3Dc", encodePath("a&b=c"));
    }

    @Test
    public void pathKeepsSegmentSeparatorUnencoded() {
        // 路径里的斜杠是层级分隔符，必须保持原样，否则签名与实际 URL 不一致
        assertEquals("a/b/c", encodePath("a/b/c"));
    }

    @Test
    public void pathSegmentEncodesAsteriskAndTilde() {
        assertEquals("a%2Ab", encodePath("a*b"));
        assertEquals("a%7Eb", encodePath("a~b"));
    }

    @Test
    public void queryValueEncodesSlash() {
        assertEquals("%2F", encodeQueryValue("/"));
    }

    @Test
    public void queryValueEncodesSpaceAsPercent20() {
        assertEquals("a%20b", encodeQueryValue("a b"));
    }

    private static String encodePath(String path) {
        return invoke("encodePath", String.class, path);
    }

    private static String encodeQueryValue(String value) {
        return invoke("urlEncodeQueryValue", String.class, value);
    }

    /** 通过反射调用包内私有编码方法。 */
    private static String invoke(String methodName, Class<?> parameterType, Object argument) {
        try {
            Method method = R2Client.class.getDeclaredMethod(methodName, parameterType);
            method.setAccessible(true);
            return (String) method.invoke(null, argument);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError("调用 " + methodName + " 失败", e);
        }
    }
}

