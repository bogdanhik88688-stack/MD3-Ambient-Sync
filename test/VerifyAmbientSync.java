import android.graphics.Color;
import android.media.Image;
import com.md3.ambientsync.BacklightAnalyzer;
import com.md3.ambientsync.Md3Palette;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;

public class VerifyAmbientSync {
    private static Image makeSyntheticYuvFrame(int w, int h, int targetR, int targetG, int targetB) {
        // Simulates Qualcomm Snapdragon 400 Camera2 NV21 layout (U/V pixelStride = 2, row padding = +16 bytes)
        // Outer border is dark desk (RGB 18,18,22); center backlight region has target color.
        int yRowStride = w + 16;
        int uvRowStride = w + 16;
        byte[] yBytes = new byte[yRowStride * h];
        byte[] uvInterleaved = new byte[uvRowStride * (h / 2)];

        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                boolean inGlow = x >= w * 0.2 && x <= w * 0.8 && y >= h * 0.2 && y <= h * 0.8;
                int r = inGlow ? targetR : 18;
                int g = inGlow ? targetG : 18;
                int b = inGlow ? targetB : 22;

                int yy = clamp(Math.round(0.299f * r + 0.587f * g + 0.114f * b));
                int uu = clamp(Math.round(-0.168736f * r - 0.331264f * g + 0.5f * b + 128f));
                int vv = clamp(Math.round(0.5f * r - 0.418688f * g - 0.081312f * b + 128f));

                yBytes[y * yRowStride + x] = (byte) yy;
                if ((y & 1) == 0 && (x & 1) == 0) {
                    int base = (y >> 1) * uvRowStride + x;
                    uvInterleaved[base] = (byte) uu;
                    uvInterleaved[base + 1] = (byte) vv;
                }
            }
        }

        ByteBuffer yBuf = ByteBuffer.wrap(yBytes);
        ByteBuffer uBuf = ByteBuffer.wrap(uvInterleaved).slice();
        ByteBuffer vFull = ByteBuffer.wrap(uvInterleaved);
        vFull.position(1);
        ByteBuffer vBuf = vFull.slice();

        Image.Plane[] planes = new Image.Plane[]{
                new Image.Plane(yBuf, yRowStride, 1),
                new Image.Plane(uBuf, uvRowStride, 2),
                new Image.Plane(vBuf, uvRowStride, 2)
        };
        return new Image(w, h, planes);
    }

    private static int clamp(int v) {
        return v < 0 ? 0 : (v > 255 ? 255 : v);
    }

    private static void assertTrue(boolean cond, String msg) {
        if (!cond) throw new AssertionError("ASSERTION FAILED: " + msg);
    }

    public static void main(String[] args) throws Exception {
        BacklightAnalyzer analyzer = new BacklightAnalyzer();
        analyzer.setBoostSaturation(false);

        int[][] targets = new int[][]{
                {255, 42, 133},  // Neon Pink
                {0, 229, 255},   // Cyber Cyan
                {124, 77, 255}   // MD3 Violet
        };

        int finalR = 0, finalG = 0, finalB = 0;

        for (int[] t : targets) {
            final int[] commitOut = new int[]{-1, -1, -1};
            final boolean[] didCommit = new boolean[]{false};

            try (Image img = makeSyntheticYuvFrame(320, 240, t[0], t[1], t[2])) {
                for (int f = 0; f < 25; f++) {
                    analyzer.processImage(img, (r, g, b, stable, committed) -> {
                        if (committed) {
                            commitOut[0] = r;
                            commitOut[1] = g;
                            commitOut[2] = b;
                            didCommit[0] = true;
                        }
                    });
                }
            }

            assertTrue(didCommit[0], "Analyzer never committed color for " + t[0] + "," + t[1] + "," + t[2]);
            double err = Math.sqrt(
                    Math.pow(commitOut[0] - t[0], 2) +
                    Math.pow(commitOut[1] - t[1], 2) +
                    Math.pow(commitOut[2] - t[2], 2)
            );
            System.out.printf("SCENE (%d,%d,%d) -> COMMITTED (%d,%d,%d) err=%.1f%n",
                    t[0], t[1], t[2], commitOut[0], commitOut[1], commitOut[2], err);
            assertTrue(err < 35.0, "Color drift too high: " + err);

            Md3Palette pal = Md3Palette.fromSeed(commitOut[0], commitOut[1], commitOut[2]);
            assertTrue(pal.background != pal.primary, "Palette background and primary collided");
            assertTrue(pal.surfaceContainer != pal.onSurface, "Palette surface and text collided");
            assertTrue(Color.red(pal.seed) == commitOut[0], "Seed red mismatch");

            finalR = commitOut[0];
            finalG = commitOut[1];
            finalB = commitOut[2];
        }

        // Verify instant 3s-interval snapshot API as well
        final int[] instOut = new int[]{-1, -1, -1};
        try (Image instImg = makeSyntheticYuvFrame(320, 240, 255, 64, 129)) {
            analyzer.sampleInstant(instImg, (r, g, b, stable, committed) -> {
                assertTrue(stable && committed, "Instant snapshot must immediately commit");
                instOut[0] = r;
                instOut[1] = g;
                instOut[2] = b;
            });
        }
        assertTrue(instOut[0] > 200 && instOut[2] > 100, "Instant color sampling failed");
        System.out.printf("INSTANT_3S_SCAN -> (%d,%d,%d)%n", instOut[0], instOut[1], instOut[2]);

        // Send final committed backlight color to live Windows PC companion over HTTP
        if (args.length > 0 && args[0].equals("--send-pc")) {
            int port = args.length > 1 ? Integer.parseInt(args[1]) : 18493;
            String hex = String.format("#%02X%02X%02X", finalR, finalG, finalB);
            String json = String.format(
                    "{\"r\":%d,\"g\":%d,\"b\":%d,\"hex\":\"%s\",\"manual\":false}",
                    finalR, finalG, finalB, hex
            );
            String resp1 = postColor(port, json);
            assertTrue(resp1.contains("\"skipped\":false"), "First color should NOT be skipped: " + resp1);
            System.out.println("PC_SYNC_SENT=" + finalR + "," + finalG + "," + finalB + " RESP=" + resp1);

            // Second similar color (delta ~12 < 32) MUST be blocked by PC stop-system!
            int simR = Math.min(255, finalR + 8);
            int simG = Math.min(255, finalG + 6);
            int simB = Math.max(0, finalB - 7);
            String simHex = String.format("#%02X%02X%02X", simR, simG, simB);
            String jsonSim = String.format(
                    "{\"r\":%d,\"g\":%d,\"b\":%d,\"hex\":\"%s\",\"manual\":false}",
                    simR, simG, simB, simHex
            );
            String resp2 = postColor(port, jsonSim);
            assertTrue(resp2.contains("\"skipped\":true"), "Similar color MUST be skipped by stop-system: " + resp2);
            System.out.println("PC_STOP_FILTER_VERIFIED=" + simR + "," + simG + "," + simB + " RESP=" + resp2);

            String state1 = httpGet(port, "/sync_state?cv=0");
            assertTrue(state1.contains("\"version\":\"2.2.0\""), "Expected v2.2.0 sync_state: " + state1);
            assertTrue(state1.contains("\"iconStyle\":\"MD3\"") || state1.contains("\"iconStyle\":"),
                    "Missing iconStyle in sync_state: " + state1);
            assertTrue(state1.contains("\"workspaces\":"), "Missing workspaces array in sync_state: " + state1);

            String updResp = postJson(port, "/config_from_phone",
                    "{\"iconStyle\":\"NOTHING\",\"iconWidthDp\":42,\"iconHeightDp\":36,\"fontPreset\":\"MONO\",\"fontSizeScalePct\":115}");
            assertTrue(updResp.contains("\"ok\":true"), "config_from_phone failed: " + updResp);
            String state2 = httpGet(port, "/sync_state?cv=0");
            assertTrue(state2.contains("\"iconStyle\":\"NOTHING\"")
                            && state2.contains("\"iconWidthDp\":42")
                            && state2.contains("\"iconHeightDp\":36")
                            && state2.contains("\"fontPreset\":\"MONO\"")
                            && state2.contains("\"fontSizeScalePct\":115"),
                    "v2.2 sync_state roundtrip mismatch: " + state2);
            postJson(port, "/config_from_phone",
                    "{\"iconStyle\":\"MD3\",\"iconWidthDp\":28,\"iconHeightDp\":28,\"fontPreset\":\"DEFAULT\",\"fontSizeScalePct\":100}");
            System.out.println("PC_V22_SYNC_STATE_VERIFIED=NOTHING,42x36,MONO,115");
        }
        System.out.println("ALL_JAVA_TESTS_PASSED");
    }

    private static String postColor(int port, String json) throws Exception {
        return postJson(port, "/color", json);
    }

    private static String postJson(int port, String path, String json) throws Exception {
        URL url = new URL("http://127.0.0.1:" + port + path);
        HttpURLConnection conn = (HttpURLConnection) url.openConnection();
        conn.setRequestMethod("POST");
        conn.setDoOutput(true);
        conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
        try (OutputStream os = conn.getOutputStream()) {
            os.write(json.getBytes(StandardCharsets.UTF_8));
        }
        int code = conn.getResponseCode();
        assertTrue(code == 200, "PC HTTP server returned " + code);
        return readAllUtf8(conn.getInputStream());
    }

    private static String httpGet(int port, String path) throws Exception {
        URL url = new URL("http://127.0.0.1:" + port + path);
        HttpURLConnection conn = (HttpURLConnection) url.openConnection();
        conn.setRequestMethod("GET");
        int code = conn.getResponseCode();
        assertTrue(code == 200, "PC HTTP GET returned " + code);
        return readAllUtf8(conn.getInputStream());
    }

    private static String readAllUtf8(InputStream is) throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[1024];
        int n;
        while ((n = is.read(buf)) > 0) bos.write(buf, 0, n);
        return new String(bos.toByteArray(), StandardCharsets.UTF_8);
    }
}
