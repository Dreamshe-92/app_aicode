package com.gyp.desktop.pet;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;

/** Codex-compatible sprite atlas player with V1 (8x9) and V2 (8x11) layouts. */
final class SpritePet {
    static final int CELL_W = 192;
    static final int CELL_H = 208;

    final Bitmap atlas;
    final int rows;
    final int[] frameCounts;
    // Tight non-transparent bounds per cell in cell-local coordinates: 4 ints per cell, 8 slots per row.
    private final int[] cellBounds = new int[11 * 8 * 4];
    String current = "idle";
    long animStart = 0L;
    long holdUntil = 0L; // 0 means follow the persistent base state; >0 means temporary action.

    SpritePet(Bitmap atlas) {
        this.atlas = atlas;
        rows = Math.max(1, atlas.getHeight() / CELL_H);
        frameCounts = new int[11];
        int[] pixels = new int[atlas.getWidth() * atlas.getHeight()];
        atlas.getPixels(pixels, 0, atlas.getWidth(), 0, 0, atlas.getWidth(), atlas.getHeight());
        int stride = atlas.getWidth();
        for (int row = 0; row < Math.min(11, rows); row++) {
            int count = 0;
            for (int col = 0; col < 8; col++) {
                int minX = CELL_W, minY = CELL_H, maxX = -1, maxY = -1;
                int start = row * CELL_H * stride + col * CELL_W;
                for (int y = 0; y < CELL_H; y++) {
                    int line = start + y * stride;
                    for (int x = 0; x < CELL_W; x++) {
                        if (((pixels[line + x] >>> 24) & 0xff) > 28) {
                            if (x < minX) minX = x;
                            if (x > maxX) maxX = x;
                            if (y < minY) minY = y;
                            if (y > maxY) maxY = y;
                        }
                    }
                }
                boolean nonEmpty = maxX >= 0;
                if (nonEmpty) {
                    if (col == count) count++;
                    cellBounds[row * 32 + col * 4] = minX;
                    cellBounds[row * 32 + col * 4 + 1] = minY;
                    cellBounds[row * 32 + col * 4 + 2] = maxX + 1;
                    cellBounds[row * 32 + col * 4 + 3] = maxY + 1;
                }
            }
            if (count == 0) {
                // Fallback for unexpected layout: give a sensible central box.
                cellBounds[row * 32] = (int) (CELL_W * 0.22f);
                cellBounds[row * 32 + 1] = (int) (CELL_H * 0.12f);
                cellBounds[row * 32 + 2] = (int) (CELL_W * 0.78f);
                cellBounds[row * 32 + 3] = CELL_H - 2;
                frameCounts[row] = 1;
            } else {
                frameCounts[row] = count;
            }
            // Fill unused column slots with column 0's box so out-of-range columns stay safe.
            for (int col = 1; col < 8; col++) {
                int base = row * 32 + col * 4;
                if (cellBounds[base + 2] <= cellBounds[base]) {
                    cellBounds[base] = cellBounds[row * 32];
                    cellBounds[base + 1] = cellBounds[row * 32 + 1];
                    cellBounds[base + 2] = cellBounds[row * 32 + 2];
                    cellBounds[base + 3] = cellBounds[row * 32 + 3];
                }
            }
        }
        pixels = null;
        animStart = android.os.SystemClock.elapsedRealtime();
    }

    void release() {
        // Bitmap owned by caller/service lifecycle; keep reference clearing cheap.
    }

    void play(String anim, long now, long holdMs) {
        current = anim;
        animStart = now;
        holdUntil = now + Math.max(250L, holdMs);
    }

    void tick(long now, String baseAnim) {
        if (holdUntil == 0L || now >= holdUntil) {
            holdUntil = 0L;
            if (!current.equals(baseAnim)) {
                current = baseAnim;
                animStart = now;
            }
        }
    }

    private int standardRow(String name) {
        if ("running-right".equals(name)) return 1;
        if ("running-left".equals(name)) return 2;
        if ("waving".equals(name)) return 3;
        if ("jumping".equals(name)) return 4;
        if ("failed".equals(name)) return 5;
        if ("waiting".equals(name)) return 6;
        if ("running".equals(name)) return 7;
        if ("review".equals(name)) return 8;
        return 0;
    }

    private long frameMs(String name) {
        if (name.startsWith("look")) return 65L;
        if ("running".equals(name) || name.startsWith("running-")) return 85L;
        if ("waving".equals(name)) return 105L;
        if ("jumping".equals(name)) return 115L;
        if ("failed".equals(name)) return 135L;
        if ("review".equals(name)) return 145L;
        return 165L;
    }

    private long durationFor(int row, int index, int count) {
        long[] table;
        long last;
        switch (row) {
            case 1: case 2: table = new long[]{120, 120, 120, 120, 120, 120, 120, 220}; last = 220; break;
            case 3: table = new long[]{140, 140, 140, 280}; last = 280; break;
            case 4: table = new long[]{140, 140, 140, 140, 280}; last = 280; break;
            case 5: table = new long[]{140, 140, 140, 140, 140, 140, 140, 240}; last = 240; break;
            case 6: table = new long[]{150, 150, 150, 150, 150, 260}; last = 260; break;
            case 7: table = new long[]{120, 120, 120, 120, 120, 220}; last = 220; break;
            case 8: table = new long[]{150, 150, 150, 150, 150, 280}; last = 280; break;
            default: table = new long[]{280, 110, 110, 140, 140, 320}; last = 320; break;
        }
        if (index == count - 1) return last;
        return index < table.length ? table[index] : 110L;
    }

    private long periodMs(int row, int count) {
        long sum = 0L;
        for (int i = 0; i < count; i++) sum += durationFor(row, i, count);
        return Math.max(1L, sum);
    }

    boolean hasLookRows() {
        return rows >= 11;
    }

    private int packedCell(long now) {
        int row, col;
        if (current.startsWith("look") && rows >= 11) {
            int dir = (int) Math.floor((now - animStart) / frameMs(current)) % 16;
            if ("look-hold".equals(current)) dir = 0;
            row = dir < 8 ? 9 : 10;
            col = dir % 8;
        } else {
            row = Math.min(rows - 1, standardRow(current));
            int count = Math.max(1, frameCounts[row]);
            long pos = (now - animStart) % periodMs(row, count);
            col = 0;
            for (int i = 0; i < count; i++) {
                long d = durationFor(row, i, count);
                if (pos < d) { col = i; break; }
                pos -= d;
            }
        }
        return (row << 8) | col;
    }

    void currentFrameBox(Rect out, long now) {
        int packed = packedCell(now);
        int base = (packed >> 8) * 32 + (packed & 0xff) * 4;
        out.set(cellBounds[base], cellBounds[base + 1], cellBounds[base + 2], cellBounds[base + 3]);
    }

    void draw(Canvas canvas, RectF dst, float alphaPct, long now) {
        int packed = packedCell(now);
        int row = packed >> 8, col = packed & 0xff;
        Rect src = new Rect(col * CELL_W, row * CELL_H, (col + 1) * CELL_W, (row + 1) * CELL_H);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setAlpha(Math.max(0, Math.min(255, Math.round(255f * alphaPct / 100f))));
        canvas.drawBitmap(atlas, src, dst, p);
    }

    static String effectToAnim(String type) {
        if ("wave".equals(type) || "pat".equals(type)) return "waving";
        if ("jump".equals(type) || "feed".equals(type) || "celebrate".equals(type)) return "jumping";
        if ("dance".equals(type) || "attack".equals(type)) return "running";
        if ("spin".equals(type)) return "look-spin";
        if ("shake".equals(type)) return "failed";
        if ("nod".equals(type) || "bow".equals(type) || "stretch".equals(type)) return "review";
        if ("sleep".equals(type)) return "waiting";
        return "waving";
    }

    static long effectHoldMs(String anim) {
        if ("look-spin".equals(anim)) return 1500L;
        if ("running".equals(anim)) return 2000L;
        if ("waving".equals(anim)) return 1100L;
        if ("jumping".equals(anim)) return 1100L;
        if ("failed".equals(anim)) return 1600L;
        if ("review".equals(anim)) return 1200L;
        return 1200L;
    }
}
