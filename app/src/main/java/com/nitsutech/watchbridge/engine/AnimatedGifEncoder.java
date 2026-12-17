package com.nitsutech.watchbridge.engine;

import android.graphics.Bitmap;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Pure-Java GIF89a encoder with Median-Cut color quantization and LZW compression,
 * producing compact looping animated GIFs suitable for Wearable Data Layer transfer.
 */
public class AnimatedGifEncoder {

    private static final int MAX_LZW_TABLE = 4096;
    private static final int HASH_SIZE = 5003;

    public static boolean isGifHeader(byte[] bytes) {
        if (bytes == null || bytes.length < 6) return false;
        return bytes[0] == 'G' && bytes[1] == 'I' && bytes[2] == 'F' && bytes[3] == '8'
                && (bytes[4] == '7' || bytes[4] == '9') && bytes[5] == 'a';
    }

    public static boolean isAnimatedWebp(byte[] bytes) {
        if (bytes == null || bytes.length < 21) return false;
        if (bytes[0] != 'R' || bytes[1] != 'I' || bytes[2] != 'F' || bytes[3] != 'F') return false;
        if (bytes[8] != 'W' || bytes[9] != 'E' || bytes[10] != 'B' || bytes[11] != 'P') return false;
        for (int i = 12; i <= bytes.length - 4; i++) {
            if (bytes[i] == 'A' && bytes[i + 1] == 'N' && bytes[i + 2] == 'I' && bytes[i + 3] == 'M') {
                return true;
            }
        }
        return false;
    }

    public static byte[] encodeBitmaps(List<Bitmap> frames, int delayMs, int maxColors) {
        if (frames == null || frames.isEmpty()) return null;
        Bitmap first = frames.get(0);
        if (first == null || first.getWidth() <= 0 || first.getHeight() <= 0) return null;
        int w = first.getWidth();
        int h = first.getHeight();

        List<int[]> argbFrames = new ArrayList<>(frames.size());
        for (Bitmap bmp : frames) {
            if (bmp == null) continue;
            Bitmap normalized = (bmp.getWidth() == w && bmp.getHeight() == h)
                    ? bmp
                    : Bitmap.createScaledBitmap(bmp, w, h, true);
            int[] pixels = new int[w * h];
            normalized.getPixels(pixels, 0, w, 0, 0, w, h);
            argbFrames.add(pixels);
        }
        return encodeArgbFrames(w, h, argbFrames, delayMs, maxColors);
    }

    public static byte[] encodeArgbFrames(int width, int height, List<int[]> argbFrames, int delayMs, int maxColors) {
        if (width <= 0 || height <= 0 || argbFrames == null || argbFrames.isEmpty()) {
            return null;
        }
        int bitsPerPixel = 7;
        if (maxColors <= 16) bitsPerPixel = 4;
        else if (maxColors <= 32) bitsPerPixel = 5;
        else if (maxColors <= 64) bitsPerPixel = 6;
        else if (maxColors <= 128) bitsPerPixel = 7;
        else bitsPerPixel = 8;

        int paletteSize = 1 << bitsPerPixel;
        int[] palette = buildMedianCutPalette(argbFrames, paletteSize);
        byte[] rgbLookup = new byte[32768];
        Arrays.fill(rgbLookup, (byte) -1);

        ByteArrayOutputStream out = new ByteArrayOutputStream(16384);
        // Header
        out.write("GIF89a".getBytes(StandardCharsets.US_ASCII), 0, 6);

        // Logical Screen Descriptor
        writeShortLE(out, width);
        writeShortLE(out, height);
        int gctFlag = 0x80;
        int colorRes = (bitsPerPixel - 1) << 4;
        int gctSizeField = bitsPerPixel - 1;
        out.write(gctFlag | colorRes | gctSizeField);
        out.write(0); // Background color index
        out.write(0); // Pixel aspect ratio

        // Global Color Table
        for (int i = 0; i < paletteSize; i++) {
            int c = i < palette.length ? palette[i] : 0;
            out.write((c >> 16) & 0xFF);
            out.write((c >> 8) & 0xFF);
            out.write(c & 0xFF);
        }

        // Netscape 2.0 Application Extension (infinite loop)
        if (argbFrames.size() > 1) {
            out.write(0x21);
            out.write(0xFF);
            out.write(0x0B);
            out.write("NETSCAPE2.0".getBytes(StandardCharsets.US_ASCII), 0, 11);
            out.write(0x03);
            out.write(0x01);
            writeShortLE(out, 0); // 0 = loop forever
            out.write(0x00);
        }

        int delayCs = Math.max(2, Math.round(delayMs / 10f));
        int minCodeSize = Math.max(2, bitsPerPixel);
        byte[] indexed = new byte[width * height];

        for (int[] pixels : argbFrames) {
            if (pixels == null || pixels.length != width * height) continue;

            // Graphic Control Extension
            out.write(0x21);
            out.write(0xF9);
            out.write(0x04);
            out.write(0x04); // Disposal method 1 (do not dispose)
            writeShortLE(out, delayCs);
            out.write(0x00); // Transparent color index
            out.write(0x00);

            // Image Descriptor
            out.write(0x2C);
            writeShortLE(out, 0);
            writeShortLE(out, 0);
            writeShortLE(out, width);
            writeShortLE(out, height);
            out.write(0x00); // No local color table

            // Map ARGB pixels -> palette indices via 15-bit cached lookup
            for (int i = 0; i < pixels.length; i++) {
                int argb = pixels[i];
                int r = (argb >> 16) & 0xFF;
                int g = (argb >> 8) & 0xFF;
                int b = argb & 0xFF;
                int key = ((r >> 3) << 10) | ((g >> 3) << 5) | (b >> 3);
                byte idx = rgbLookup[key];
                if (idx == -1) {
                    idx = (byte) findNearestColor(r, g, b, palette);
                    rgbLookup[key] = idx;
                }
                indexed[i] = idx;
            }

            // Image Data (LZW)
            out.write(minCodeSize);
            writeLzwStream(out, indexed, minCodeSize);
            out.write(0x00); // Block terminator
        }

        out.write(0x3B); // GIF Trailer
        return out.toByteArray();
    }

    private static void writeLzwStream(ByteArrayOutputStream out, byte[] pixels, int minCodeSize) {
        int clearCode = 1 << minCodeSize;
        int eofCode = clearCode + 1;

        int[] hTab = new int[HASH_SIZE];
        int[] codeTab = new int[HASH_SIZE];
        Arrays.fill(hTab, -1);

        int codeSize = minCodeSize + 1;
        int maxCode = (1 << codeSize) - 1;
        int nextCode = eofCode + 1;

        LzwBitWriter writer = new LzwBitWriter(out);
        writer.writeCode(clearCode, codeSize);

        int ent = pixels[0] & 0xFF;
        for (int i = 1; i < pixels.length; i++) {
            int c = pixels[i] & 0xFF;
            int fCode = (c << 12) | ent;
            int hIdx = ((c << 4) ^ ent) & 0x7FFFFFFF;
            hIdx %= HASH_SIZE;

            boolean found = false;
            if (hTab[hIdx] == fCode) {
                ent = codeTab[hIdx];
                found = true;
            } else if (hTab[hIdx] >= 0) {
                int disp = HASH_SIZE - hIdx;
                if (hIdx == 0) disp = 1;
                int probe = hIdx;
                while (true) {
                    probe -= disp;
                    if (probe < 0) probe += HASH_SIZE;
                    if (hTab[probe] == fCode) {
                        ent = codeTab[probe];
                        found = true;
                        break;
                    }
                    if (hTab[probe] < 0) {
                        hIdx = probe;
                        break;
                    }
                }
            }

            if (found) continue;

            writer.writeCode(ent, codeSize);
            ent = c;

            if (nextCode < MAX_LZW_TABLE) {
                hTab[hIdx] = fCode;
                codeTab[hIdx] = nextCode;
                if (nextCode > maxCode && codeSize < 12) {
                    codeSize++;
                    maxCode = (1 << codeSize) - 1;
                }
                nextCode++;
            } else {
                writer.writeCode(clearCode, codeSize);
                Arrays.fill(hTab, -1);
                codeSize = minCodeSize + 1;
                maxCode = (1 << codeSize) - 1;
                nextCode = eofCode + 1;
            }
        }

        writer.writeCode(ent, codeSize);
        writer.writeCode(eofCode, codeSize);
        writer.flush();
    }

    private static class LzwBitWriter {
        private final ByteArrayOutputStream out;
        private final byte[] block = new byte[255];
        private int blockPos = 0;
        private int curAccum = 0;
        private int curBits = 0;

        LzwBitWriter(ByteArrayOutputStream out) {
            this.out = out;
        }

        void writeCode(int code, int bits) {
            curAccum |= (code << curBits);
            curBits += bits;
            while (curBits >= 8) {
                emitByte(curAccum & 0xFF);
                curAccum >>>= 8;
                curBits -= 8;
            }
        }

        void flush() {
            if (curBits > 0) {
                emitByte(curAccum & 0xFF);
                curAccum = 0;
                curBits = 0;
            }
            if (blockPos > 0) {
                out.write(blockPos);
                out.write(block, 0, blockPos);
                blockPos = 0;
            }
        }

        private void emitByte(int b) {
            block[blockPos++] = (byte) b;
            if (blockPos == 255) {
                out.write(255);
                out.write(block, 0, 255);
                blockPos = 0;
            }
        }
    }

    private static int findNearestColor(int r, int g, int b, int[] palette) {
        int bestIdx = 0;
        int bestDist = Integer.MAX_VALUE;
        for (int i = 0; i < palette.length; i++) {
            int c = palette[i];
            int dr = r - ((c >> 16) & 0xFF);
            int dg = g - ((c >> 8) & 0xFF);
            int db = b - (c & 0xFF);
            int dist = dr * dr + dg * dg + db * db;
            if (dist < bestDist) {
                bestDist = dist;
                bestIdx = i;
                if (dist == 0) break;
            }
        }
        return bestIdx;
    }

    private static int[] buildMedianCutPalette(List<int[]> frames, int targetColors) {
        int totalPixels = 0;
        for (int[] f : frames) totalPixels += f.length;
        int step = Math.max(1, totalPixels / 4500);
        List<Integer> sampledList = new ArrayList<>(Math.min(4600, totalPixels));
        int counter = 0;
        for (int[] f : frames) {
            for (int px : f) {
                if ((counter++ % step) == 0) {
                    sampledList.add(px & 0x00FFFFFF);
                }
            }
        }
        if (sampledList.isEmpty()) {
            return new int[]{0x000000, 0xFFFFFF};
        }
        int[] samples = new int[sampledList.size()];
        for (int i = 0; i < sampledList.size(); i++) {
            samples[i] = sampledList.get(i);
        }

        List<ColorBox> boxes = new ArrayList<>();
        boxes.add(new ColorBox(samples, 0, samples.length));

        while (boxes.size() < targetColors) {
            int bestIdx = -1;
            int bestScore = -1;
            for (int i = 0; i < boxes.size(); i++) {
                ColorBox b = boxes.get(i);
                if (b.count() >= 2 && b.maxRange() > bestScore) {
                    bestScore = b.maxRange();
                    bestIdx = i;
                }
            }
            if (bestIdx < 0 || bestScore <= 0) break;
            ColorBox box = boxes.remove(bestIdx);
            ColorBox[] split = box.split();
            boxes.add(split[0]);
            boxes.add(split[1]);
        }

        int[] palette = new int[targetColors];
        for (int i = 0; i < boxes.size() && i < targetColors; i++) {
            palette[i] = boxes.get(i).averageColor();
        }
        return palette;
    }

    private static class ColorBox {
        final int[] data;
        final int start;
        final int end;
        int minR = 255, maxR = 0;
        int minG = 255, maxG = 0;
        int minB = 255, maxB = 0;

        ColorBox(int[] data, int start, int end) {
            this.data = data;
            this.start = start;
            this.end = end;
            for (int i = start; i < end; i++) {
                int c = data[i];
                int r = (c >> 16) & 0xFF;
                int g = (c >> 8) & 0xFF;
                int b = c & 0xFF;
                if (r < minR) minR = r;
                if (r > maxR) maxR = r;
                if (g < minG) minG = g;
                if (g > maxG) maxG = g;
                if (b < minB) minB = b;
                if (b > maxB) maxB = b;
            }
        }

        int count() {
            return end - start;
        }

        int maxRange() {
            return Math.max(maxR - minR, Math.max(maxG - minG, maxB - minB));
        }

        ColorBox[] split() {
            int rangeR = maxR - minR;
            int rangeG = maxG - minG;
            int rangeB = maxB - minB;
            final int shift;
            if (rangeR >= rangeG && rangeR >= rangeB) shift = 16;
            else if (rangeG >= rangeR && rangeG >= rangeB) shift = 8;
            else shift = 0;

            Integer[] boxed = new Integer[end - start];
            for (int i = 0; i < boxed.length; i++) {
                boxed[i] = data[start + i];
            }
            Arrays.sort(boxed, (a, b) -> Integer.compare((a >> shift) & 0xFF, (b >> shift) & 0xFF));
            for (int i = 0; i < boxed.length; i++) {
                data[start + i] = boxed[i];
            }

            int mid = start + (end - start) / 2;
            return new ColorBox[]{
                    new ColorBox(data, start, mid),
                    new ColorBox(data, mid, end)
            };
        }

        int averageColor() {
            long sumR = 0, sumG = 0, sumB = 0;
            int n = count();
            if (n <= 0) return 0;
            for (int i = start; i < end; i++) {
                int c = data[i];
                sumR += (c >> 16) & 0xFF;
                sumG += (c >> 8) & 0xFF;
                sumB += c & 0xFF;
            }
            int r = (int) (sumR / n);
            int g = (int) (sumG / n);
            int b = (int) (sumB / n);
            return (r << 16) | (g << 8) | b;
        }
    }

    private static void writeShortLE(ByteArrayOutputStream out, int v) {
        out.write(v & 0xFF);
        out.write((v >> 8) & 0xFF);
    }
}
