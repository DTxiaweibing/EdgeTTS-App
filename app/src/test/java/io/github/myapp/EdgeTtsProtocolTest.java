package io.github.myapp;

import org.junit.Test;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import static org.junit.Assert.*;

public class EdgeTtsProtocolTest {
    @Test public void stripsAudioHeaderAtMark() {
        byte[] head = "X-RequestId:1\r\nPath:audio\r\n".getBytes(StandardCharsets.US_ASCII);
        byte[] frame = {(byte) 0xFF, (byte) 0xF3, 0x64, 0x00};
        byte[] raw = new byte[head.length + frame.length];
        System.arraycopy(head, 0, raw, 0, head.length);
        System.arraycopy(frame, 0, raw, head.length, frame.length);
        assertEquals(head.length, EdgeTtsProtocol.audioFrameStart(raw));
        assertArrayEquals(frame, java.util.Arrays.copyOfRange(raw, head.length, raw.length));
    }

    @Test public void missingAudioHeaderFallsBackToZero() {
        assertEquals(0, EdgeTtsProtocol.audioFrameStart(new byte[]{1, 2, 3}));
    }

    @Test public void parsesWordBoundaryObjectTextAndOffsetMs() {
        String msg = "X-RequestId:1\r\nPath:audio.metadata\r\n\r\n{\"Metadata\":[{\"Type\":\"WordBoundary\","
                + "\"Data\":{\"Offset\":1000000,\"Duration\":5000000,\"text\":{\"Text\":\"清晨\"}}},"
                + "{\"Type\":\"WordBoundary\",\"Data\":{\"Offset\":6000000,\"Duration\":2000000,\"Text\":\"的\"}}]}";
        List<String> words = new ArrayList<>();
        List<long[]> out = EdgeTtsProtocol.parseWordBoundaries(msg, words);
        assertEquals(2, out.size());
        assertEquals(100, out.get(0)[0]); assertEquals(600, out.get(0)[1]);
        assertEquals(600, out.get(1)[0]); assertEquals(800, out.get(1)[1]);
        assertEquals("清晨", words.get(0)); assertEquals("的", words.get(1));
    }

    @Test public void nonMetadataReturnsEmpty() {
        List<String> words = new ArrayList<>();
        assertTrue(EdgeTtsProtocol.parseWordBoundaries("Path:turn.end", words).isEmpty());
        assertTrue(words.isEmpty());
    }

    @Test public void turnEndAndUrlAndSsmlAndConfig() {
        assertTrue(EdgeTtsProtocol.isTurnEnd("Path:turn.end"));
        assertFalse(EdgeTtsProtocol.isTurnEnd("Path:audio.metadata"));
        String url = EdgeTtsProtocol.buildUrl("T", "G");
        assertEquals("wss://speech.platform.bing.com/consumer/speech/synthesize/readaloud/edge/v1?TrustedClientToken=T&Sec-MS-GEC=G&Sec-MS-GEC-Version=" + EdgeTtsProtocol.SEC_MS_GEC_VERSION, url);
        assertEquals("+0%", EdgeTtsProtocol.signedRate(0));
        assertEquals("-20%", EdgeTtsProtocol.signedRate(-20));
        assertEquals("+50%", EdgeTtsProtocol.signedRate(50));
        assertEquals("&lt;a&gt;&amp;&quot;x&apos;", EdgeTtsProtocol.escapeXml("<a>&\"x'"));
        String cfg = EdgeTtsProtocol.buildSpeechConfig("T0");
        assertTrue(cfg.contains("Path:speech.config"));
        assertTrue(cfg.contains("\"wordBoundaryEnabled\":\"true\""));
        assertTrue(cfg.contains("\"outputFormat\":\"audio-24khz-48kbitrate-mono-mp3\""));
        String ssml = EdgeTtsProtocol.buildSsml("zh-CN", "zh-CN-XiaoxiaoNeural", "a<b", 10);
        assertTrue(ssml.contains("rate='+10%'"));
        assertTrue(ssml.contains("volume='+0%'"));
        assertTrue(ssml.contains("a&lt;b"));
        assertTrue(EdgeTtsProtocol.buildSsmlMessage("rid", "ts", ssml).startsWith("X-RequestId:rid\r\n"));
        assertTrue(EdgeTtsProtocol.buildSsmlMessage("rid", "ts", ssml).contains("Path:ssml\r\n\r\n"));
    }
}
