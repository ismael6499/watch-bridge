package com.nitsutech.watchbridge;

import com.nitsutech.watchbridge.engine.AnimatedGifEncoder;
import com.nitsutech.watchbridge.engine.NotificationParser;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

public class GifMediaSupportTest {

    @Test
    public void gifAndStickerNotificationsAreDetected() {
        assertTrue(NotificationParser.isGifText("👾 Sent a GIF"));
        assertTrue(NotificationParser.isGifText("👾 Envió un GIF"));
        assertTrue(NotificationParser.isGifText("🎞️ GIF"));
        assertTrue(NotificationParser.isGifText("👾"));
        assertFalse(NotificationParser.isGifText("Hola todo bien"));

        assertEquals(1, NotificationParser.parseExpectedPhotoCount("👾 Sent a GIF"));
        assertEquals(1, NotificationParser.parseExpectedPhotoCount("👾 Envió un GIF"));
        assertEquals(1, NotificationParser.parseExpectedPhotoCount("💟 Sticker"));
        assertTrue(NotificationParser.isStickerText("💟 Sticker"));
        assertFalse(NotificationParser.isStickerText("👾 Sent a GIF"));
    }

    @Test
    public void animatedGifEncoderProducesValidDecodableMultiFrameGif() {
        int w = 96;
        int h = 96;
        int[] paletteColors = new int[]{
                0xFFFF2222,
                0xFF22CC44,
                0xFF2266FF,
                0xFFFFCC00,
                0xFFCC22CC,
                0xFF22CCCC
        };
        List<int[]> frames = new ArrayList<>();
        for (int f = 0; f < paletteColors.length; f++) {
            int[] px = new int[w * h];
            int bg = 0xFF181818;
            int fg = paletteColors[f];
            for (int y = 0; y < h; y++) {
                for (int x = 0; x < w; x++) {
                    int boxX = 12 + f * 6;
                    boolean inside = x >= boxX && x < boxX + 36 && y >= 24 && y < 60;
                    px[y * w + x] = inside ? fg : bg;
                }
            }
            frames.add(px);
        }

        byte[] gifBytes = AnimatedGifEncoder.encodeArgbFrames(w, h, frames, 120, 128);
        assertNotNull(gifBytes);
        assertTrue(AnimatedGifEncoder.isGifHeader(gifBytes));
        assertEquals((byte) 0x3B, gifBytes[gifBytes.length - 1]);
        assertTrue("Expected compact GIF under 36KB, got " + gifBytes.length, gifBytes.length < 36_000);

        String ascii = new String(gifBytes, StandardCharsets.US_ASCII);
        assertTrue(ascii.contains("NETSCAPE2.0"));

        List<int[]> decodedFrames = decodeGifFramesForTest(gifBytes, w, h);
        assertEquals(frames.size(), decodedFrames.size());
        for (int i = 0; i < decodedFrames.size(); i++) {
            int[] rgb = decodedFrames.get(i);
            assertEquals(w * h, rgb.length);
            int bgColor = rgb[0];
            int centerBoxX = 12 + i * 6 + 18;
            int fgColor = rgb[42 * w + centerBoxX];
            assertTrue("Frame " + i + " foreground should differ from background", fgColor != bgColor);
        }
    }

    @Test
    public void animatedWebpHeaderDetectionWorks() {
        byte[] animWebp = "RIFF\0\0\0\0WEBPVP8X\0\0\0\0\0\0\0\0\0\0ANIM".getBytes(StandardCharsets.US_ASCII);
        byte[] staticWebp = "RIFF\0\0\0\0WEBPVP8 \0\0\0\0".getBytes(StandardCharsets.US_ASCII);
        assertTrue(AnimatedGifEncoder.isAnimatedWebp(animWebp));
        assertFalse(AnimatedGifEncoder.isAnimatedWebp(staticWebp));
    }

    private static List<int[]> decodeGifFramesForTest(byte[] data, int expectedW, int expectedH) {
        int pos = 6; // Skip GIF89a
        int lsdW = (data[pos] & 0xFF) | ((data[pos + 1] & 0xFF) << 8);
        int lsdH = (data[pos + 2] & 0xFF) | ((data[pos + 3] & 0xFF) << 8);
        assertEquals(expectedW, lsdW);
        assertEquals(expectedH, lsdH);
        int packed = data[pos + 4] & 0xFF;
        pos += 7;

        int gctSize = ((packed & 0x80) != 0) ? (1 << ((packed & 0x07) + 1)) : 0;
        int[] gct = new int[gctSize];
        for (int i = 0; i < gctSize; i++) {
            int r = data[pos++] & 0xFF;
            int g = data[pos++] & 0xFF;
            int b = data[pos++] & 0xFF;
            gct[i] = (r << 16) | (g << 8) | b;
        }

        List<int[]> frames = new ArrayList<>();
        while (pos < data.length) {
            int block = data[pos++] & 0xFF;
            if (block == 0x3B) {
                break;
            } else if (block == 0x21) {
                pos++; // Skip extension label
                while (pos < data.length) {
                    int subLen = data[pos++] & 0xFF;
                    if (subLen == 0) break;
                    pos += subLen;
                }
            } else if (block == 0x2C) {
                int fw = (data[pos + 4] & 0xFF) | ((data[pos + 5] & 0xFF) << 8);
                int fh = (data[pos + 6] & 0xFF) | ((data[pos + 7] & 0xFF) << 8);
                assertEquals(expectedW, fw);
                assertEquals(expectedH, fh);
                pos += 9;

                int minCodeSize = data[pos++] & 0xFF;
                List<Byte> lzwBytes = new ArrayList<>();
                while (pos < data.length) {
                    int subLen = data[pos++] & 0xFF;
                    if (subLen == 0) break;
                    for (int i = 0; i < subLen; i++) {
                        lzwBytes.add(data[pos++]);
                    }
                }
                byte[] indices = lzwDecode(lzwBytes, minCodeSize, fw * fh);
                int[] rgb = new int[fw * fh];
                for (int i = 0; i < indices.length; i++) {
                    rgb[i] = gct[indices[i] & 0xFF];
                }
                frames.add(rgb);
            }
        }
        return frames;
    }

    private static byte[] lzwDecode(List<Byte> stream, int minCodeSize, int pixelCount) {
        int clearCode = 1 << minCodeSize;
        int eofCode = clearCode + 1;
        int codeSize = minCodeSize + 1;
        int nextCode = eofCode + 1;

        int[] prefix = new int[4096];
        byte[] suffix = new byte[4096];
        byte[] stack = new byte[4096];
        for (int i = 0; i < clearCode; i++) {
            suffix[i] = (byte) i;
        }

        byte[] out = new byte[pixelCount];
        int outPos = 0;
        int bitPos = 0;
        int totalBits = stream.size() * 8;
        int oldCode = -1;
        int firstChar = 0;

        while (bitPos + codeSize <= totalBits) {
            int code = readBits(stream, bitPos, codeSize);
            bitPos += codeSize;

            if (code == clearCode) {
                codeSize = minCodeSize + 1;
                nextCode = eofCode + 1;
                oldCode = -1;
                continue;
            }
            if (code == eofCode) {
                break;
            }

            int inCode = code;
            int stackPos = 0;
            if (code >= nextCode) {
                assertEquals(nextCode, code);
                stack[stackPos++] = (byte) firstChar;
                code = oldCode;
            }
            while (code >= clearCode) {
                stack[stackPos++] = suffix[code];
                code = prefix[code];
            }
            firstChar = suffix[code] & 0xFF;
            stack[stackPos++] = (byte) firstChar;

            for (int i = stackPos - 1; i >= 0; i--) {
                out[outPos++] = stack[i];
            }

            if (oldCode != -1 && nextCode < 4096) {
                prefix[nextCode] = oldCode;
                suffix[nextCode] = (byte) firstChar;
                nextCode++;
                if (nextCode == (1 << codeSize) && codeSize < 12) {
                    codeSize++;
                }
            }
            oldCode = inCode;
        }

        assertEquals(pixelCount, outPos);
        return out;
    }

    private static int readBits(List<Byte> stream, int bitPos, int count) {
        int val = 0;
        for (int i = 0; i < count; i++) {
            int byteIdx = (bitPos + i) >> 3;
            int bitIdx = (bitPos + i) & 7;
            int bit = (stream.get(byteIdx) >> bitIdx) & 1;
            val |= (bit << i);
        }
        return val;
    }
}
