package com.md3.ambientsync;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.BlurMaskFilter;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.RenderEffect;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.Build;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Custom MD3 Expressive visual elements:
 * 1) AmbientBackdropView: dynamic radial glow matching room/PC backlight
 * 2) LedIndicatorView: simulated RGB hardware diode dome
 * 3) ReticleOverlayView: sampling crosshair over camera viewfinder
 * 4) ExpressiveClockView + AnimatedDigitView: HH:mm:ss with per-digit transition animations (Blur default)
 */
public final class ExpressiveViews {
    private ExpressiveViews() {}

    public enum ClockAnimStyle {
        BLUR("Размытие"),
        SLIDE("Скролл"),
        FLIP("Переворот"),
        BOUNCE("Пружина"),
        FADE("Затухание"),
        ZOOM("Пульс");

        public final String label;

        ClockAnimStyle(String label) {
            this.label = label;
        }

        public static ClockAnimStyle fromName(String name) {
            if (name != null) {
                for (ClockAnimStyle s : values()) {
                    if (s.name().equals(name)) return s;
                }
            }
            return BLUR;
        }

        public ClockAnimStyle next() {
            ClockAnimStyle[] all = values();
            return all[(ordinal() + 1) % all.length];
        }
    }

    public static final class AnimatedDigitView extends FrameLayout {
        private final TextView layerA;
        private final TextView layerB;
        private boolean activeIsA = true;
        private String currentChar = "";
        private ClockAnimStyle style = ClockAnimStyle.BLUR;
        private ValueAnimator animator;

        public AnimatedDigitView(Context ctx) {
            super(ctx);
            setClipChildren(false);
            setClipToPadding(false);

            layerA = createTextView(ctx);
            layerB = createTextView(ctx);
            layerB.setAlpha(0f);
            layerB.setVisibility(INVISIBLE);

            addView(layerA, new LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
            addView(layerB, new LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
        }

        private TextView createTextView(Context ctx) {
            TextView tv = new TextView(ctx);
            tv.setTypeface(Typeface.create("sans-serif-black", Typeface.BOLD));
            tv.setIncludeFontPadding(false);
            tv.setGravity(Gravity.CENTER);
            tv.setFontFeatureSettings("tnum");
            return tv;
        }

        public void setDigitStyle(float textSizeSp, int color) {
            layerA.setTextSize(TypedValue.COMPLEX_UNIT_SP, textSizeSp);
            layerB.setTextSize(TypedValue.COMPLEX_UNIT_SP, textSizeSp);
            layerA.setTextColor(color);
            layerB.setTextColor(color);
        }

        public void setAnimationStyle(ClockAnimStyle style) {
            this.style = style == null ? ClockAnimStyle.BLUR : style;
        }

        public void setTextImmediate(String ch) {
            if (animator != null) animator.cancel();
            currentChar = ch;
            TextView front = activeIsA ? layerA : layerB;
            TextView back = activeIsA ? layerB : layerA;
            front.setText(ch);
            clearEffects(front);
            front.setAlpha(1f);
            front.setScaleX(1f);
            front.setScaleY(1f);
            front.setTranslationY(0f);
            front.setRotationX(0f);
            front.setVisibility(VISIBLE);

            clearEffects(back);
            back.setAlpha(0f);
            back.setVisibility(INVISIBLE);
        }

        public void setDigit(String ch) {
            if (ch == null) return;
            if (currentChar.isEmpty()) {
                setTextImmediate(ch);
                return;
            }
            if (ch.equals(currentChar)) return;
            currentChar = ch;

            if (animator != null) animator.cancel();

            final TextView outView = activeIsA ? layerA : layerB;
            final TextView inView = activeIsA ? layerB : layerA;
            activeIsA = !activeIsA;

            inView.setText(ch);
            inView.setVisibility(VISIBLE);
            outView.setVisibility(VISIBLE);

            final ClockAnimStyle activeStyle = style;
            final float h = Math.max(getHeight(), dp(46));
            final float density = getResources().getDisplayMetrics().density;

            if (activeStyle == ClockAnimStyle.FLIP) {
                float camDist = 4500f * density;
                outView.setCameraDistance(camDist);
                inView.setCameraDistance(camDist);
            }

            animator = ValueAnimator.ofFloat(0f, 1f);
            animator.setDuration(activeStyle == ClockAnimStyle.BLUR ? 380L : 340L);
            animator.setInterpolator(activeStyle == ClockAnimStyle.BOUNCE || activeStyle == ClockAnimStyle.SLIDE
                    ? new OvershootInterpolator(1.15f)
                    : new DecelerateInterpolator(1.35f));

            animator.addUpdateListener(anim -> {
                float rawT = (float) anim.getAnimatedValue();
                float t = Math.max(0f, Math.min(1f, rawT));

                switch (activeStyle) {
                    case BLUR: {
                        // Outgoing blurs out & fades away; incoming clarifies smoothly out of blur
                        // Keep GPU blur radius lightweight (<= 7dp) so Adreno 305 renders smoothly
                        float outBlur = 6.5f * density * t;
                        float inBlur = 7.5f * density * (1f - t);
                        applyBlur(outView, outBlur);
                        applyBlur(inView, inBlur);
                        outView.setAlpha(1f - t);
                        inView.setAlpha(t);
                        float outScale = 1f - 0.10f * t;
                        float inScale = 1.10f - 0.10f * t;
                        outView.setScaleX(outScale);
                        outView.setScaleY(outScale);
                        inView.setScaleX(inScale);
                        inView.setScaleY(inScale);
                        outView.setTranslationY(-dp(3f) * t);
                        inView.setTranslationY(dp(3f) * (1f - t));
                        break;
                    }
                    case SLIDE: {
                        outView.setTranslationY(-h * 0.52f * rawT);
                        outView.setAlpha(Math.max(0f, 1f - t * 1.25f));
                        inView.setTranslationY(h * 0.52f * (1f - rawT));
                        inView.setAlpha(t);
                        break;
                    }
                    case FLIP: {
                        if (t < 0.5f) {
                            float p = t * 2f;
                            outView.setRotationX(90f * p);
                            outView.setAlpha(1f - p * 0.35f);
                            inView.setAlpha(0f);
                        } else {
                            float p = (t - 0.5f) * 2f;
                            outView.setAlpha(0f);
                            inView.setRotationX(-90f * (1f - p));
                            inView.setAlpha(0.65f + 0.35f * p);
                        }
                        break;
                    }
                    case BOUNCE: {
                        outView.setScaleX(1f - 0.45f * t);
                        outView.setScaleY(1f - 0.45f * t);
                        outView.setAlpha(Math.max(0f, 1f - t * 1.35f));
                        float s = 0.55f + 0.45f * rawT;
                        inView.setScaleX(s);
                        inView.setScaleY(s);
                        inView.setAlpha(t);
                        break;
                    }
                    case FADE: {
                        outView.setAlpha(1f - t);
                        inView.setAlpha(t);
                        break;
                    }
                    case ZOOM: {
                        float outScale = 1f + 0.25f * t;
                        float inScale = 0.72f + 0.28f * rawT;
                        outView.setScaleX(outScale);
                        outView.setScaleY(outScale);
                        outView.setAlpha(Math.max(0f, 1f - t * 1.2f));
                        inView.setScaleX(inScale);
                        inView.setScaleY(inScale);
                        inView.setAlpha(t);
                        break;
                    }
                }
            });

            animator.addListener(new AnimatorListenerAdapter() {
                @Override
                public void onAnimationEnd(Animator animation) {
                    clearEffects(outView);
                    clearEffects(inView);
                    outView.setVisibility(INVISIBLE);
                    outView.setAlpha(0f);
                    outView.setScaleX(1f);
                    outView.setScaleY(1f);
                    outView.setTranslationY(0f);
                    outView.setRotationX(0f);

                    inView.setVisibility(VISIBLE);
                    inView.setAlpha(1f);
                    inView.setScaleX(1f);
                    inView.setScaleY(1f);
                    inView.setTranslationY(0f);
                    inView.setRotationX(0f);
                }
            });

            animator.start();
        }

        private void applyBlur(TextView tv, float radiusPx) {
            if (Build.VERSION.SDK_INT >= 31) {
                if (radiusPx > 0.6f) {
                    tv.setRenderEffect(RenderEffect.createBlurEffect(radiusPx, radiusPx, Shader.TileMode.CLAMP));
                } else {
                    tv.setRenderEffect(null);
                }
            } else {
                if (radiusPx > 1.0f) {
                    tv.getPaint().setMaskFilter(new BlurMaskFilter(Math.min(radiusPx * 0.7f, 24f), BlurMaskFilter.Blur.NORMAL));
                } else {
                    tv.getPaint().setMaskFilter(null);
                }
                tv.invalidate();
            }
        }

        private void clearEffects(TextView tv) {
            if (Build.VERSION.SDK_INT >= 31) {
                tv.setRenderEffect(null);
            } else {
                tv.getPaint().setMaskFilter(null);
            }
        }

        private float dp(float v) {
            return v * getResources().getDisplayMetrics().density;
        }
    }

    /**
     * Full HH:mm:ss clock strip with individually animated digits for hours, minutes, and seconds.
     */
    public static final class ExpressiveClockView extends LinearLayout {
        private final AnimatedDigitView[] digits = new AnimatedDigitView[6];
        private final TextView colonHm;
        private final TextView colonMs;
        private boolean initialized = false;

        public ExpressiveClockView(Context ctx) {
            super(ctx);
            setOrientation(HORIZONTAL);
            setGravity(Gravity.CENTER);
            setClipChildren(false);
            setClipToPadding(false);

            for (int i = 0; i < 6; i++) {
                digits[i] = new AnimatedDigitView(ctx);
            }
            colonHm = makeColon(ctx);
            colonMs = makeColon(ctx);

            addView(digits[0]);
            addView(digits[1]);
            addView(colonHm);
            addView(digits[2]);
            addView(digits[3]);
            addView(colonMs);
            addView(digits[4]);
            addView(digits[5]);
        }

        private TextView makeColon(Context ctx) {
            TextView tv = new TextView(ctx);
            tv.setText(":");
            tv.setTypeface(Typeface.create("sans-serif-black", Typeface.BOLD));
            tv.setIncludeFontPadding(false);
            tv.setGravity(Gravity.CENTER);
            int pad = Math.round(ctx.getResources().getDisplayMetrics().density * 2f);
            tv.setPadding(pad, 0, pad, Math.round(pad * 2f));
            return tv;
        }

        public void setAppearance(float mainSp, float secSp, int mainColor, int secColor, int colonColor) {
            for (int i = 0; i < 4; i++) {
                digits[i].setDigitStyle(mainSp, mainColor);
            }
            digits[4].setDigitStyle(secSp, secColor);
            digits[5].setDigitStyle(secSp, secColor);
            colonHm.setTextSize(TypedValue.COMPLEX_UNIT_SP, mainSp * 0.88f);
            colonHm.setTextColor(colonColor);
            colonMs.setTextSize(TypedValue.COMPLEX_UNIT_SP, secSp * 0.88f);
            colonMs.setTextColor(colonColor);
        }

        public void setAnimationStyle(ClockAnimStyle style) {
            for (AnimatedDigitView d : digits) {
                d.setAnimationStyle(style);
            }
        }

        public void updateTime(int hour, int minute, int second) {
            String[] chars = new String[]{
                    String.valueOf(hour / 10),
                    String.valueOf(hour % 10),
                    String.valueOf(minute / 10),
                    String.valueOf(minute % 10),
                    String.valueOf(second / 10),
                    String.valueOf(second % 10)
            };
            if (!initialized) {
                initialized = true;
                for (int i = 0; i < 6; i++) {
                    digits[i].setTextImmediate(chars[i]);
                }
            } else {
                for (int i = 0; i < 6; i++) {
                    digits[i].setDigit(chars[i]);
                }
            }
            // Subtle breathing pulse on separators aligned with seconds
            float alpha = (second % 2 == 0) ? 1.0f : 0.45f;
            colonHm.animate().alpha(alpha).setDuration(240L).start();
            colonMs.animate().alpha(alpha).setDuration(240L).start();
        }
    }

    public static final class AmbientBackdropView extends View {
        private final Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint glowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private int bgColor = 0xFF141218;
        private int seedColor = 0xFF6750A4;
        private boolean amoledBlack = false;
        private int lastW = -1, lastH = -1, lastSeed = 0;

        public AmbientBackdropView(Context ctx) {
            super(ctx);
        }

        public void setAmoledBlack(boolean black) {
            if (this.amoledBlack != black) {
                this.amoledBlack = black;
                invalidate();
            }
        }

        public void setColors(int backgroundColor, int detectedSeedColor) {
            this.bgColor = backgroundColor;
            this.seedColor = detectedSeedColor;
            this.lastSeed = 0;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            int w = getWidth();
            int h = getHeight();
            if (w <= 0 || h <= 0) return;

            if (amoledBlack) {
                bgPaint.setColor(0xFF000000);
                canvas.drawRect(0f, 0f, w, h, bgPaint);
                return;
            }

            bgPaint.setColor(bgColor);
            canvas.drawRect(0f, 0f, w, h, bgPaint);

            if (w != lastW || h != lastH || seedColor != lastSeed) {
                lastW = w;
                lastH = h;
                lastSeed = seedColor;
                int c0 = Color.argb(105, Color.red(seedColor), Color.green(seedColor), Color.blue(seedColor));
                int c1 = Color.argb(36, Color.red(seedColor), Color.green(seedColor), Color.blue(seedColor));
                int c2 = Color.argb(0, Color.red(seedColor), Color.green(seedColor), Color.blue(seedColor));
                glowPaint.setShader(new RadialGradient(
                        w * 0.5f,
                        h * 0.28f,
                        Math.max(w, h) * 0.72f,
                        new int[]{c0, c1, c2},
                        new float[]{0f, 0.45f, 1f},
                        Shader.TileMode.CLAMP
                ));
            }
            canvas.drawRect(0f, 0f, w, h, glowPaint);
        }
    }

    public static final class LedIndicatorView extends View {
        private final Paint haloPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint shellPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint corePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint shinePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private int ledColor = 0xFF6750A4;
        private boolean locked = false;

        public LedIndicatorView(Context ctx) {
            super(ctx);
            shellPaint.setColor(0xFF0E0D12);
            shinePaint.setColor(0x99FFFFFF);
        }

        public void setLedState(int color, boolean locked) {
            this.ledColor = color;
            this.locked = locked;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float cx = getWidth() * 0.5f;
            float cy = getHeight() * 0.5f;
            float maxR = Math.min(cx, cy);
            if (maxR <= 2f) return;

            int haloAlpha = locked ? 165 : 85;
            int innerAlpha = locked ? 255 : 190;
            int r = Color.red(ledColor);
            int g = Color.green(ledColor);
            int b = Color.blue(ledColor);

            haloPaint.setShader(new RadialGradient(
                    cx, cy, maxR,
                    new int[]{Color.argb(haloAlpha, r, g, b), Color.argb(0, r, g, b)},
                    new float[]{0.2f, 1f},
                    Shader.TileMode.CLAMP
            ));
            canvas.drawCircle(cx, cy, maxR, haloPaint);

            float diodeR = maxR * 0.48f;
            canvas.drawCircle(cx, cy, diodeR + dp(2f), shellPaint);

            corePaint.setColor(Color.argb(innerAlpha, r, g, b));
            canvas.drawCircle(cx, cy, diodeR, corePaint);

            canvas.drawCircle(cx - diodeR * 0.28f, cy - diodeR * 0.28f, diodeR * 0.26f, shinePaint);
        }

        private float dp(float v) {
            return v * getResources().getDisplayMetrics().density;
        }
    }

    public static final class ReticleOverlayView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rect = new RectF();
        private boolean fullFrame = false;

        public ReticleOverlayView(Context ctx) {
            super(ctx);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(ctx.getResources().getDisplayMetrics().density * 1.5f);
            paint.setColor(0xAAFFFFFF);
        }

        public void setFullFrame(boolean full) {
            this.fullFrame = full;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float w = getWidth();
            float h = getHeight();
            if (w <= 0 || h <= 0) return;

            float padX = fullFrame ? w * 0.06f : w * 0.16f;
            float padY = fullFrame ? h * 0.06f : h * 0.16f;
            rect.set(padX, padY, w - padX, h - padY);
            float radius = getResources().getDisplayMetrics().density * 10f;
            canvas.drawRoundRect(rect, radius, radius, paint);
        }
    }
}
