package io.github.myapp.r2;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;

/**
 * ID3v2 封面解析测试：用手工构造的标签字节验证 APIC/PIC 帧提取。
 */
public class Id3CoverParserTest {

    private static final byte[] JPEG = {
            (byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0,
            0x00, 0x10, 0x4A, 0x46, 0x49, 0x46, 0x00, 0x01
    };

    @Test
    public void extractsApicFromId3v23() {
        byte[] tag = id3v23WithApic(JPEG);

        assertArrayEquals(JPEG, Id3CoverParser.extractCover(tag));
    }

    @Test
    public void tagTotalLengthMatchesHeaderSize() {
        byte[] tag = id3v23WithApic(JPEG);

        assertEquals(tag.length, Id3CoverParser.tagTotalLength(tag));
    }

    @Test
    public void extractsApicFromId3v24() {
        byte[] tag = id3v24WithApic(JPEG);

        assertArrayEquals(JPEG, Id3CoverParser.extractCover(tag));
    }

    @Test
    public void extractsPicFromId3v22() {
        byte[] tag = id3v22WithPic(JPEG);

        assertArrayEquals(JPEG, Id3CoverParser.extractCover(tag));
    }

    @Test
    public void returnsNullWhenNoApicFrame() {
        byte[] tag = id3v23WithFrame("TIT2", "title".getBytes(StandardCharsets.UTF_8));

        assertNull(Id3CoverParser.extractCover(tag));
    }

    @Test
    public void returnsNullForNonId3Data() {
        assertNull(Id3CoverParser.extractCover("not an id3 file".getBytes(StandardCharsets.UTF_8)));
        assertEquals(-1, Id3CoverParser.tagTotalLength("short".getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    public void rejectsImagePayloadWithoutImageMagic() {
        byte[] garbage = {0x11, 0x22, 0x33, 0x44, 0x55, 0x66, 0x77, (byte) 0x88, (byte) 0x99, 0x00};
        byte[] tag = id3v23WithApic(garbage);

        assertNull(Id3CoverParser.extractCover(tag));
    }

    @Test
    public void extractsTlenDurationFromId3v23() {
        // TLEN 用编码 0（ISO-8859-1）写数字
        byte[] payload = join(new byte[]{0}, "125000".getBytes(StandardCharsets.ISO_8859_1));
        byte[] tag = wrapId3(3, buildFrame("TLEN", payload, 10));

        assertEquals(125000L, Id3CoverParser.extractDurationMs(tag));
    }

    @Test
    public void extractsTlenDurationFromUtf16() {
        // 编码 1：UTF-16LE + BOM
        ByteArrayOutputStream p = new ByteArrayOutputStream();
        p.write(1);
        p.write(0xFF);
        p.write(0xFE);
        p.writeBytes("90000".getBytes(StandardCharsets.UTF_16LE));
        byte[] tag = wrapId3(3, buildFrame("TLEN", p.toByteArray(), 10));

        assertEquals(90000L, Id3CoverParser.extractDurationMs(tag));
    }

    @Test
    public void returnsMinusOneWhenNoTlen() {
        byte[] tag = id3v23WithFrame("TIT2", "title".getBytes(StandardCharsets.UTF_8));

        assertEquals(-1L, Id3CoverParser.extractDurationMs(tag));
    }

    @Test
    public void returnsMinusOneForNonId3DataInDuration() {
        assertEquals(-1L, Id3CoverParser.extractDurationMs(
                "not an id3 file".getBytes(StandardCharsets.UTF_8)));
    }

    private static byte[] id3v23WithApic(byte[] image) {
        return wrapId3(3, buildApic(image));
    }

    private static byte[] id3v24WithApic(byte[] image) {
        return wrapId3(4, buildApic(image));
    }

    private static byte[] buildApic(byte[] image) {
        ByteArrayOutputStream payload = new ByteArrayOutputStream();
        payload.write(0); // encoding: ISO-8859-1
        payload.writeBytes("image/jpeg".getBytes(StandardCharsets.ISO_8859_1));
        payload.write(0); // MIME 结束符
        payload.write(3); // 图片类型：Front Cover
        payload.write(0); // 空描述
        payload.writeBytes(image);
        return buildFrame("APIC", payload.toByteArray(), 10);
    }

    private static byte[] id3v22WithPic(byte[] image) {
        ByteArrayOutputStream payload = new ByteArrayOutputStream();
        payload.write(0); // encoding
        payload.writeBytes("JPG".getBytes(StandardCharsets.ISO_8859_1));
        payload.write(3); // 图片类型
        payload.write(0); // 空描述
        payload.writeBytes(image);
        byte[] frame = join(new byte[]{'P', 'I', 'C'},
                size3(payload.size()),
                payload.toByteArray());
        return wrapId3(2, frame);
    }

    private static byte[] id3v23WithFrame(String id, byte[] payload) {
        return wrapId3(3, buildFrame(id, payload, 10));
    }

    private static byte[] buildFrame(String id, byte[] payload, int headerSize) {
        byte[] header = new byte[headerSize];
        byte[] idBytes = id.getBytes(StandardCharsets.ISO_8859_1);
        System.arraycopy(idBytes, 0, header, 0, idBytes.length);
        if (headerSize == 10) {
            header[4] = (byte) ((payload.length >> 24) & 0xff);
            header[5] = (byte) ((payload.length >> 16) & 0xff);
            header[6] = (byte) ((payload.length >> 8) & 0xff);
            header[7] = (byte) (payload.length & 0xff);
        }
        return join(header, payload);
    }

    private static byte[] wrapId3(int version, byte[] body) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.writeBytes(new byte[]{'I', 'D', '3', (byte) version, 0, 0});
        out.writeBytes(synchsafe(body.length));
        out.writeBytes(body);
        return out.toByteArray();
    }

    private static byte[] synchsafe(int value) {
        return new byte[]{
                (byte) ((value >> 21) & 0x7f),
                (byte) ((value >> 14) & 0x7f),
                (byte) ((value >> 7) & 0x7f),
                (byte) (value & 0x7f)
        };
    }

    private static byte[] size3(int value) {
        return new byte[]{
                (byte) ((value >> 16) & 0xff),
                (byte) ((value >> 8) & 0xff),
                (byte) (value & 0xff)
        };
    }

    private static byte[] join(byte[] first, byte[]... rest) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.writeBytes(first);
        for (byte[] part : rest) {
            out.writeBytes(part);
        }
        return out.toByteArray();
    }
}

