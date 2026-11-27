package com.md3.ambientsync;

import android.graphics.Color;
import android.media.Image;

import java.nio.ByteBuffer;

/**
 * Extracts dominant PC backlight RGB color from live Camera2 YUV_420_888 frames,
 * favoring luminous/chromatic pixels. Supports both immediate periodic 3-second snapshots
 * and smoothed frame streams.
 */
public final class BacklightAnalyzer {
    public interface Listener {
        void onSample(int r, int g, int b, boolean stable, boolean committed);
    }

    private float emaR = 103f;
    private float emaG = 80f;
    private float emaB = 164f;
    private boolean initialized = false;

    private int lastStableR = -1;
    private int lastStableG = -1;
    private int lastStableB = -1;
    private int calmFrames = 0;
    private float prevR = 0f, prevG = 0f, prevB = 0f;
    private boolean fullFrameMode = false;
    private boolean boostSaturation = true;

    public void setFullFrameMode(boolean fullFrame) {
        this.fullFrameMode = fullFrame;
    }

    public boolean isFullFrameMode() {
        return fullFrameMode;
    }

    public void setBoostSaturation(boolean boost) {
        this.boostSaturation = boost;
    }

    /**
     * Extracts instantaneous backlight RGB for fixed-interval (every 3s) scanning.
     * Fires Listener once with committed=true whenever a valid frame color is sampled.
     */
    public void sampleInstant(Image image, Listener listener) {
        int[] rgb = extractRawRgb(image);
        if (rgb == null) return;
        emaR = rgb[0];
        emaG = rgb[1];
        emaB = rgb[2];
        initialized = true;
        lastStableR = rgb[0];
        lastStableG = rgb[1];
        lastStableB = rgb[2];
        if (listener != null) {
            listener.onSample(rgb[0], rgb[1], rgb[2], true, true);
        }
    }

    public void processImage(Image image, Listener listener) {
        int[] rgb = extractRawRgb(image);
        if (rgb == null) return;
        int rawR = rgb[0], rawG = rgb[1], rawB = rgb[2];

        if (!initialized) {
            emaR = rawR;
            emaG = rawG;
            emaB = rawB;
            prevR = rawR;
            prevG = rawG;
            prevB = rawB;
            initialized = true;
        } else {
            float alpha = 0.26f;
            emaR += (rawR - emaR) * alpha;
            emaG += (rawG - emaG) * alpha;
            emaB += (rawB - emaB) * alpha;
        }

        int outR = clamp(Math.round(emaR));
        int outG = clamp(Math.round(emaG));
        int outB = clamp(Math.round(emaB));

        double frameDelta = Math.sqrt(
                (emaR - prevR) * (emaR - prevR) +
                (emaG - prevG) * (emaG - prevG) +
                (emaB - prevB) * (emaB - prevB)
        );
        prevR = emaR;
        prevG = emaG;
        prevB = emaB;

        if (frameDelta < 5.5) {
            calmFrames = Math.min(10, calmFrames + 1);
        } else {
            calmFrames = Math.max(0, calmFrames - 1);
        }

        boolean stable = calmFrames >= 3;
        boolean committed = false;

        if (stable) {
            if (lastStableR < 0) {
                committed = true;
            } else {
                double commitDelta = Math.sqrt(
                        (outR - lastStableR) * (outR - lastStableR) +
                        (outG - lastStableG) * (outG - lastStableG) +
                        (outB - lastStableB) * (outB - lastStableB)
                );
                if (commitDelta >= 12.0) {
                    committed = true;
                }
            }
            if (committed) {
                lastStableR = outR;
                lastStableG = outG;
                lastStableB = outB;
            }
        }

        if (listener != null) {
            listener.onSample(outR, outG, outB, stable, committed);
        }
    }

    private int[] extractRawRgb(Image image) {
        if (image == null || image.getPlanes().length < 3) return null;

        int width = image.getWidth();
        int height = image.getHeight();
        Image.Plane yPlane = image.getPlanes()[0];
        Image.Plane uPlane = image.getPlanes()[1];
        Image.Plane vPlane = image.getPlanes()[2];

        ByteBuffer yBuf = yPlane.getBuffer();
        ByteBuffer uBuf = uPlane.getBuffer();
        ByteBuffer vBuf = vPlane.getBuffer();

        int yRowStride = yPlane.getRowStride();
        int yPixelStride = yPlane.getPixelStride();
        int uRowStride = uPlane.getRowStride();
        int uPixelStride = uPlane.getPixelStride();
        int vRowStride = vPlane.getRowStride();
        int vPixelStride = vPlane.getPixelStride();

        int xStart = fullFrameMode ? 0 : (int) (width * 0.16f);
        int xEnd = fullFrameMode ? width : (int) (width * 0.84f);
        int yStart = fullFrameMode ? 0 : (int) (height * 0.16f);
        int yEnd = fullFrameMode ? height : (int) (height * 0.84f);
        int step = Math.max(4, Math.min(width, height) / 48);

        double sumR = 0.0;
        double sumG = 0.0;
        double sumB = 0.0;
        double sumWeight = 0.0;

        int yCap = yBuf.capacity();
        int uCap = uBuf.capacity();
        int vCap = vBuf.capacity();

        for (int y = yStart; y < yEnd; y += step) {
            int yRowOffset = y * yRowStride;
            int uvY = y >> 1;
            int uRowOffset = uvY * uRowStride;
            int vRowOffset = uvY * vRowStride;

            for (int x = xStart; x < xEnd; x += step) {
                int yIdx = yRowOffset + x * yPixelStride;
                int uvX = x >> 1;
                int uIdx = uRowOffset + uvX * uPixelStride;
                int vIdx = vRowOffset + uvX * vPixelStride;

                if (yIdx >= yCap || uIdx >= uCap || vIdx >= vCap) continue;

                int yy = (yBuf.get(yIdx) & 0xFF);
                int uu = (uBuf.get(uIdx) & 0xFF) - 128;
                int vv = (vBuf.get(vIdx) & 0xFF) - 128;

                int r = clamp((int) (yy + 1.402f * vv));
                int g = clamp((int) (yy - 0.344136f * uu - 0.714136f * vv));
                int b = clamp((int) (yy + 1.772f * uu));

                int maxC = Math.max(r, Math.max(g, b));
                int minC = Math.min(r, Math.min(g, b));
                float val = maxC / 255f;
                float sat = maxC == 0 ? 0f : (maxC - minC) / (float) maxC;

                if (val < 0.04f) continue;

                double weight = 0.12 + (sat * sat * 3.8) * (0.25 + val);
                if (maxC > 248 && sat < 0.08f) {
                    weight *= 0.25;
                }

                sumR += r * weight;
                sumG += g * weight;
                sumB += b * weight;
                sumWeight += weight;
            }
        }

        if (sumWeight <= 0.001) return null;

        int rawR = clamp((int) Math.round(sumR / sumWeight));
        int rawG = clamp((int) Math.round(sumG / sumWeight));
        int rawB = clamp((int) Math.round(sumB / sumWeight));

        if (boostSaturation) {
            float[] hsv = new float[3];
            Color.RGBToHSV(rawR, rawG, rawB, hsv);
            if (hsv[1] > 0.10f) {
                hsv[1] = Math.min(1.0f, hsv[1] * 1.24f);
                hsv[2] = Math.max(0.28f, Math.min(1.0f, hsv[2] * 1.08f));
                int boosted = Color.HSVToColor(hsv);
                rawR = Color.red(boosted);
                rawG = Color.green(boosted);
                rawB = Color.blue(boosted);
            }
        }
        return new int[]{rawR, rawG, rawB};
    }

    private static int clamp(int v) {
        return v < 0 ? 0 : (v > 255 ? 255 : v);
    }
}
