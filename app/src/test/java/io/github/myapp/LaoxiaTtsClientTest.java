package io.github.myapp;

import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONObject;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class LaoxiaTtsClientTest {

    @Test
    public void speedMapsPercentToMultiplier() {
        assertEquals(0.5, LaoxiaTtsClient.speedFromRate(-50), 0.0001);
        assertEquals(1.0, LaoxiaTtsClient.speedFromRate(0), 0.0001);
        assertEquals(1.5, LaoxiaTtsClient.speedFromRate(50), 0.0001);
        assertEquals(1.2, LaoxiaTtsClient.speedFromRate(20), 0.0001);
        assertEquals(0.5, LaoxiaTtsClient.speedFromRate(-99), 0.0001);
        assertEquals(1.5, LaoxiaTtsClient.speedFromRate(99), 0.0001);
    }

    @Test
    public void pitchParamUsesSignedIntegerString() {
        assertEquals("-50", LaoxiaTtsClient.pitchParam(-50));
        assertEquals("-10", LaoxiaTtsClient.pitchParam(-10));
        assertEquals("0", LaoxiaTtsClient.pitchParam(0));
        assertEquals("+10", LaoxiaTtsClient.pitchParam(10));
        assertEquals("+50", LaoxiaTtsClient.pitchParam(50));
        assertEquals("+50", LaoxiaTtsClient.pitchParam(120));
    }

    @Test
    public void buildBodyContainsOpenAiTtsFields() {
        String json = LaoxiaTtsClient.buildBody("zh-CN-XiaoxiaoNeural", "你好", 20, 10, "cheerful");
        JSONObject o = JSON.parseObject(json);
        assertEquals("你好", o.getString("input"));
        assertEquals("zh-CN-XiaoxiaoNeural", o.getString("voice"));
        assertEquals(1.2, o.getDoubleValue("speed"), 0.0001);
        assertEquals("+10", o.getString("pitch"));
        assertEquals("cheerful", o.getString("style"));
    }

    @Test
    public void buildBodyFallsBackToDefaults() {
        String json = LaoxiaTtsClient.buildBody(null, null, 0, 0, "bogus");
        JSONObject o = JSON.parseObject(json);
        assertEquals("", o.getString("input"));
        assertEquals("zh-CN-XiaoxiaoNeural", o.getString("voice"));
        assertEquals(1.0, o.getDoubleValue("speed"), 0.0001);
        assertEquals("0", o.getString("pitch"));
        assertEquals("general", o.getString("style"));
    }

    @Test
    public void parseRetryAfterHandlesMissingAndInvalidValues() {
        assertEquals(30, LaoxiaTtsClient.parseRetryAfterSeconds(null));
        assertEquals(30, LaoxiaTtsClient.parseRetryAfterSeconds("abc"));
        assertEquals(1, LaoxiaTtsClient.parseRetryAfterSeconds("0"));
        assertEquals(1, LaoxiaTtsClient.parseRetryAfterSeconds("-8"));
        assertEquals(15, LaoxiaTtsClient.parseRetryAfterSeconds(" 15 "));
        assertEquals(120, LaoxiaTtsClient.parseRetryAfterSeconds("999"));
    }

    @Test
    public void parseErrorReadsJsonMessage() {
        String body = "{\"error\":{\"message\":\"rate limited\",\"type\":\"rate_limit_error\"}}";
        assertTrue(LaoxiaTtsClient.parseErrorMessage(body, 429).contains("老夏线路 429"));
        assertTrue(LaoxiaTtsClient.parseErrorMessage(body, 429).contains("rate limited"));
    }

    @Test
    public void parseErrorHandlesPlainAndEmptyBody() {
        assertEquals("老夏线路 502：bad gateway", LaoxiaTtsClient.parseErrorMessage("bad gateway", 502));
        assertEquals("老夏线路请求失败（HTTP 503）", LaoxiaTtsClient.parseErrorMessage("", 503));
    }
}
