package com.md3.ambientsync;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Movie;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.graphics.SurfaceTexture;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;

/**
 * Replaces legacy "СКАН..." placeholder text with user-selected Photo, GIF, Looping Video,
 * or smooth procedural animation (with 3 selectable motion styles + Eco pause).
 */
public final class ScanMediaBackdropView extends FrameLayout {
    public enum ScanMediaType {
        BUILT_IN_ANIM("Анимация (по ум.)"),
        PHOTO("Фото / Картинка"),
        GIF("GIF-анимация"),
        VIDEO("Видео с устройства");

        public final String label;

        ScanMediaType(String label) {
            this.label = label;
        }

        public static ScanMediaType fromName(String name) {
            if (name != null) {
                for (ScanMediaType t : values()) {
                    if (t.name().equalsIgnoreCase(name)) return t;
                }
            }
            return BUILT_IN_ANIM;
        }
    }

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ImageView imageView;
    private final GifCanvasView gifCanvas;
    private final ProceduralScanView proceduralView;
    private final TextureView videoTexture;

    private MediaPlayer mediaPlayer;
    private ScanMediaType mediaType = ScanMediaType.BUILT_IN_ANIM;
    private WorkspaceConfig.ScanAnimStyle scanAnimStyle = WorkspaceConfig.ScanAnimStyle.KEN_BURNS;
    private boolean animationsDisabled = false;
    private int accentColor = 0xFF00D4FF;
    private float phase = 0f;

    public ScanMediaBackdropView(Context ctx) {
        super(ctx);

        proceduralView = new ProceduralScanView(ctx);
        addView(proceduralView, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        imageView = new ImageView(ctx);
        imageView.setScaleType(ImageView.ScaleType.CENTER_CROP);
        imageView.setVisibility(GONE);
        addView(imageView, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        gifCanvas = new GifCanvasView(ctx);
        gifCanvas.setVisibility(GONE);
        addView(gifCanvas, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        videoTexture = new TextureView(ctx);
        videoTexture.setVisibility(GONE);
        videoTexture.setSurfaceTextureListener(new TextureView.SurfaceTextureListener() {
            @Override
            public void onSurfaceTextureAvailable(SurfaceTexture surface, int width, int height) {
                startVideoIfReady(surface);
            }
            @Override public void onSurfaceTextureSizeChanged(SurfaceTexture s, int w, int h) {}
            @Override
            public boolean onSurfaceTextureDestroyed(SurfaceTexture surface) {
                releaseVideo();
                return true;
            }
            @Override public void onSurfaceTextureUpdated(SurfaceTexture s) {}
        });
        addView(videoTexture, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.CENTER));
    }

    public static File getStoredMediaFile(Context ctx, String ext) {
        return new File(ctx.getFilesDir(), "scan_media_custom." + ext);
    }

    public static boolean importMediaUri(Context ctx, SharedPreferences prefs, Uri uri, String mimeType) {
        if (ctx == null || uri == null) return false;
        String mime = mimeType == null ? "" : mimeType.toLowerCase();
        ScanMediaType targetType = ScanMediaType.PHOTO;
        String ext = "img";
        if (mime.contains("gif") || uri.toString().toLowerCase().contains(".gif")) {
            targetType = ScanMediaType.GIF;
            ext = "gif";
        } else if (mime.startsWith("video/") || uri.toString().toLowerCase().endsWith(".mp4")) {
            targetType = ScanMediaType.VIDEO;
            ext = "mp4";
        }
        File dst = getStoredMediaFile(ctx, ext);
        try (InputStream is = ctx.getContentResolver().openInputStream(uri);
             FileOutputStream fos = new FileOutputStream(dst)) {
            if (is == null) return false;
            byte[] buf = new byte[16384];
            int n;
            int total = 0;
            while ((n = is.read(buf)) > 0) {
                fos.write(buf, 0, n);
                total += n;
                if (total > 32 * 1024 * 1024) return false;
            }
            fos.flush();
            if (prefs != null) {
                prefs.edit()
                        .putString("scan_media_type", targetType.name())
                        .putString("scan_media_path", dst.getAbsolutePath())
                        .apply();
            }
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    public void reloadFromConfig(SharedPreferences prefs) {
        releaseVideo();
        String typeStr = prefs.getString("scan_media_type", ScanMediaType.BUILT_IN_ANIM.name());
        String path = prefs.getString("scan_media_path", "");
        this.mediaType = ScanMediaType.fromName(typeStr);

        proceduralView.setVisibility(GONE);
        imageView.setVisibility(GONE);
        gifCanvas.setVisibility(GONE);
        videoTexture.setVisibility(GONE);

        File f = path.isEmpty() ? null : new File(path);
        if (f == null || !f.exists()) {
            this.mediaType = ScanMediaType.BUILT_IN_ANIM;
        }

        if (this.mediaType == ScanMediaType.PHOTO && f != null) {
            Bitmap bmp = decodeSampledBitmap(f.getAbsolutePath(), 320, 320);
            if (bmp != null) {
                imageView.setImageBitmap(bmp);
                imageView.setVisibility(VISIBLE);
                return;
            }
            this.mediaType = ScanMediaType.BUILT_IN_ANIM;
        } else if (this.mediaType == ScanMediaType.GIF && f != null) {
            if (gifCanvas.loadGifFile(f)) {
                gifCanvas.setVisibility(VISIBLE);
                return;
            }
            this.mediaType = ScanMediaType.BUILT_IN_ANIM;
        } else if (this.mediaType == ScanMediaType.VIDEO && f != null) {
            videoTexture.setVisibility(VISIBLE);
            if (videoTexture.isAvailable()) {
                startVideoIfReady(videoTexture.getSurfaceTexture());
            }
            return;
        }

        proceduralView.setVisibility(VISIBLE);
    }

    public void setAppearance(int accentRgb, WorkspaceConfig.ScanAnimStyle style, boolean disableAnimations) {
        this.accentColor = accentRgb;
        this.scanAnimStyle = style == null ? WorkspaceConfig.ScanAnimStyle.KEN_BURNS : style;
        this.animationsDisabled = disableAnimations;
        proceduralView.setAccent(accentRgb, disableAnimations);
        gifCanvas.setPaused(disableAnimations);
        if (mediaPlayer != null) {
            try {
                if (disableAnimations && mediaPlayer.isPlaying()) mediaPlayer.pause();
                else if (!disableAnimations && !mediaPlayer.isPlaying() && getVisibility() == VISIBLE) mediaPlayer.start();
            } catch (Exception ignored) {}
        }
    }

    public void stepAnimationFrame() {
        if (animationsDisabled || getVisibility() != VISIBLE) return;
        phase += 0.08f;
        if (mediaType == ScanMediaType.PHOTO && imageView.getVisibility() == VISIBLE) {
            if (scanAnimStyle == WorkspaceConfig.ScanAnimStyle.KEN_BURNS) {
                float s = 1.06f + 0.06f * (float) Math.sin(phase);
                imageView.setScaleX(s);
                imageView.setScaleY(s);
                imageView.setTranslationX((float) Math.cos(phase * 0.7f) * 4f);
            } else if (scanAnimStyle == WorkspaceConfig.ScanAnimStyle.FLOAT_ORBIT) {
                imageView.setTranslationY((float) Math.sin(phase * 1.4f) * 5f);
                imageView.setScaleX(1.04f);
                imageView.setScaleY(1.04f);
            } else {
                imageView.setAlpha(0.84f + 0.16f * (float) Math.sin(phase * 1.8f));
            }
        } else if (mediaType == ScanMediaType.GIF) {
            gifCanvas.invalidate();
        } else if (mediaType == ScanMediaType.BUILT_IN_ANIM) {
            proceduralView.stepFrame(phase, scanAnimStyle);
        }
    }

    private void startVideoIfReady(SurfaceTexture st) {
        if (st == null || mediaType != ScanMediaType.VIDEO) return;
        String path = getContext().getSharedPreferences("md3_ambient_sync_prefs", Context.MODE_PRIVATE)
                .getString("scan_media_path", "");
        if (path.isEmpty() || !new File(path).exists()) return;
        releaseVideo();
        try {
            mediaPlayer = new MediaPlayer();
            mediaPlayer.setDataSource(path);
            mediaPlayer.setSurface(new Surface(st));
            mediaPlayer.setLooping(true);
            mediaPlayer.setVolume(0f, 0f);
            mediaPlayer.setOnPreparedListener(mp -> {
                if (!animationsDisabled) mp.start();
            });
            mediaPlayer.prepareAsync();
        } catch (Exception ignored) {}
    }

    public void releaseVideo() {
        if (mediaPlayer != null) {
            try { mediaPlayer.stop(); } catch (Exception ignored) {}
            try { mediaPlayer.release(); } catch (Exception ignored) {}
            mediaPlayer = null;
        }
    }

    private static Bitmap decodeSampledBitmap(String path, int reqW, int reqH) {
        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(path, opts);
        int sample = 1;
        while ((opts.outWidth / sample) > reqW * 2 || (opts.outHeight / sample) > reqH * 2) sample *= 2;
        opts.inJustDecodeBounds = false;
        opts.inSampleSize = sample;
        return BitmapFactory.decodeFile(path, opts);
    }

    @SuppressWarnings("deprecation")
    private static final class GifCanvasView extends View {
        private Movie movie;
        private long startMs = 0L;
        private boolean paused = false;

        GifCanvasView(Context ctx) {
            super(ctx);
            if (Build.VERSION.SDK_INT >= 11) {
                setLayerType(View.LAYER_TYPE_SOFTWARE, null);
            }
        }

        boolean loadGifFile(File f) {
            try (FileInputStream fis = new FileInputStream(f)) {
                movie = Movie.decodeStream(fis);
                startMs = android.os.SystemClock.uptimeMillis();
                return movie != null && movie.duration() > 0;
            } catch (Exception e) {
                movie = null;
                return false;
            }
        }

        void setPaused(boolean p) {
            this.paused = p;
        }

        @Override
        protected void onDraw(Canvas canvas) {
            if (movie == null) return;
            int dur = Math.max(1, movie.duration());
            int rel = paused ? 0 : (int) ((android.os.SystemClock.uptimeMillis() - startMs) % dur);
            movie.setTime(rel);
            float sx = (float) getWidth() / Math.max(1, movie.width());
            float sy = (float) getHeight() / Math.max(1, movie.height());
            float s = Math.max(sx, sy);
            canvas.save();
            canvas.scale(s, s);
            movie.draw(canvas, (getWidth() / s - movie.width()) * 0.5f, (getHeight() / s - movie.height()) * 0.5f);
            canvas.restore();
            if (!paused) postInvalidateDelayed(45L);
        }
    }

    private static final class ProceduralScanView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint dotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private int accent = 0xFF00D4FF;
        private boolean noAnim = false;
        private float phase = 0f;
        private WorkspaceConfig.ScanAnimStyle style = WorkspaceConfig.ScanAnimStyle.KEN_BURNS;

        ProceduralScanView(Context ctx) {
            super(ctx);
        }

        void setAccent(int c, boolean noAnim) {
            this.accent = c;
            this.noAnim = noAnim;
            invalidate();
        }

        void stepFrame(float ph, WorkspaceConfig.ScanAnimStyle st) {
            this.phase = ph;
            this.style = st;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float w = getWidth();
            float h = getHeight();
            if (w <= 2 || h <= 2) return;
            int r = Color.red(accent), g = Color.green(accent), b = Color.blue(accent);
            canvas.drawColor(0xFF090F18);
            if (noAnim) {
                dotPaint.setColor(Color.argb(120, r, g, b));
                canvas.drawCircle(w * 0.5f, h * 0.5f, Math.min(w, h) * 0.14f, dotPaint);
                return;
            }
            float ox = w * (0.5f + 0.18f * (float) Math.cos(phase));
            float oy = h * (0.5f + 0.18f * (float) Math.sin(phase * 1.3f));
            paint.setShader(new RadialGradient(
                    ox, oy, Math.max(w, h) * 0.65f,
                    new int[]{Color.argb(180, r, g, b), Color.argb(40, b, g, r), Color.TRANSPARENT},
                    new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP));
            canvas.drawRect(0f, 0f, w, h, paint);

            dotPaint.setStyle(Paint.Style.STROKE);
            dotPaint.setStrokeWidth(Math.max(1.5f, w * 0.025f));
            dotPaint.setColor(0xAAFFFFFF);
            float ring = Math.min(w, h) * (style == WorkspaceConfig.ScanAnimStyle.PRISM_SHIFT
                    ? (0.20f + 0.10f * (float) Math.sin(phase * 2.1f))
                    : (0.26f + 0.05f * (float) Math.cos(phase)));
            canvas.drawCircle(w * 0.5f, h * 0.5f, ring, dotPaint);
        }
    }
}
