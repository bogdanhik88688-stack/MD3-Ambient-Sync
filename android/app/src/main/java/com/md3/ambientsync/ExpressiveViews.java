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
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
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
 * Custom visual engine for MD3 Ambient Sync v2.1.8:
 * 1) AmbientBackdropView: MD3 radial glow OR Liquid Glass frosted caustic orbs + gentle winter snow
 * 2) LiquidGlassHelper: multi-layer translucent specular glass drawables for cards & chips
 * 3) VoiceOrbView: animated pulsing orb + reactive audio bars for Gemini AI wake-up & speech
 * 4) LedIndicatorView, ReticleOverlayView, ExpressiveClockView + AnimatedDigitView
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

    public static final class LiquidGlassHelper {
        private LiquidGlassHelper() {}

        public static Drawable buildSurfaceDrawable(
                int fillColor, int strokeColor, int primaryAccent,
                float radiusPx, float strokePx, boolean liquidGlass, boolean amoled, int glassPct, boolean noBorders) {
            if (!liquidGlass || amoled) {
                GradientDrawable gd = new GradientDrawable();
                gd.setColor(fillColor);
                gd.setCornerRadius(radiusPx);
                if (noBorders || strokePx <= 0f) {
                    gd.setStroke(0, Color.TRANSPARENT);
                } else {
                    gd.setStroke(Math.max(1, Math.round(strokePx)), strokeColor);
                }
                return gd;
            }
            float intensity = Math.max(0.3f, Math.min(1f, glassPct / 100f));
            int topAlpha = Math.round(78 * intensity);
            int midAlpha = Math.round(44 * intensity);
            int botAlpha = Math.round(58 * intensity);
            int r = Color.red(primaryAccent);
            int g = Color.green(primaryAccent);
            int b = Color.blue(primaryAccent);

            int topColor = Color.argb(topAlpha, Math.min(255, r / 3 + 170), Math.min(255, g / 3 + 185), Math.min(255, b / 3 + 195));
            int midColor = Color.argb(midAlpha, Color.red(fillColor) / 2 + 30, Color.green(fillColor) / 2 + 42, Color.blue(fillColor) / 2 + 56);
            int botColor = Color.argb(botAlpha, Math.max(8, r / 4), Math.max(14, g / 4), Math.max(24, b / 4));

            GradientDrawable glassBody = new GradientDrawable(
                    GradientDrawable.Orientation.TL_BR,
                    new int[]{topColor, midColor, botColor});
            glassBody.setCornerRadius(radiusPx);
            if (noBorders || strokePx <= 0f) {
                glassBody.setStroke(0, Color.TRANSPARENT);
            } else {
                int rimStroke = Color.argb(Math.round(145 * intensity), 210, 245, 255);
                glassBody.setStroke(Math.max(1, Math.round(strokePx * 1.25f)), rimStroke);
            }

            GradientDrawable innerSpec = new GradientDrawable(
                    GradientDrawable.Orientation.TOP_BOTTOM,
                    new int[]{Color.argb(Math.round(36 * intensity), 255, 255, 255), Color.TRANSPARENT});
            innerSpec.setCornerRadius(Math.max(2f, radiusPx - strokePx));

            LayerDrawable layers = new LayerDrawable(new Drawable[]{glassBody, innerSpec});
            int inset = noBorders ? 0 : Math.max(1, Math.round(strokePx));
            layers.setLayerInset(1, inset, inset, inset, inset);
            return layers;
        }
    }

    public static final class VoiceOrbView extends View {
        private final Paint auraPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint orbPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint rimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint barPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rect = new RectF();

        private float phase = 0f;
        private float energy = 0.1f;
        private boolean active = false;
        private boolean animationsDisabled = false;
        private WorkspaceConfig.OrbAnimStyle orbStyle = WorkspaceConfig.OrbAnimStyle.WAVE_SPECTRUM;
        private int accentColor = 0xFF7CEEFF;
        private ValueAnimator pulseAnim;

        public VoiceOrbView(Context ctx) {
            super(ctx);
            rimPaint.setStyle(Paint.Style.STROKE);
            rimPaint.setStrokeWidth(ctx.getResources().getDisplayMetrics().density * 1.8f);
            rimPaint.setColor(0xBBFFFFFF);
        }

        public void setAppearance(int accentColor) {
            this.accentColor = accentColor;
            invalidate();
        }

        public void configureMotion(WorkspaceConfig.OrbAnimStyle style, boolean disableAnimations) {
            this.orbStyle = style == null ? WorkspaceConfig.OrbAnimStyle.WAVE_SPECTRUM : style;
            this.animationsDisabled = disableAnimations;
            if (disableAnimations && pulseAnim != null) {
                pulseAnim.cancel();
                pulseAnim = null;
            }
            invalidate();
        }

        public void setActiveState(boolean isActive, float level01) {
            this.active = isActive;
            this.energy = Math.max(0.08f, Math.min(1f, level01));
            if (animationsDisabled) {
                if (pulseAnim != null) { pulseAnim.cancel(); pulseAnim = null; }
                invalidate();
                return;
            }
            if (isActive && pulseAnim == null) {
                pulseAnim = ValueAnimator.ofFloat(0f, (float) (Math.PI * 2.0));
                pulseAnim.setDuration(1400L);
                pulseAnim.setRepeatCount(ValueAnimator.INFINITE);
                pulseAnim.addUpdateListener(a -> {
                    phase = (float) a.getAnimatedValue();
                    invalidate();
                });
                pulseAnim.start();
            } else if (!isActive && pulseAnim != null) {
                pulseAnim.cancel();
                pulseAnim = null;
                this.energy = 0.08f;
                invalidate();
            } else {
                invalidate();
            }
        }

        @Override
        protected void onDetachedFromWindow() {
            super.onDetachedFromWindow();
            if (pulseAnim != null) {
                pulseAnim.cancel();
                pulseAnim = null;
            }
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float w = getWidth();
            float h = getHeight();
            if (w <= 0 || h <= 0) return;

            float cx = w * 0.5f;
            float cy = h * 0.5f;
            float maxR = Math.min(cx, cy) * 0.92f;
            int r = Color.red(accentColor);
            int g = Color.green(accentColor);
            int b = Color.blue(accentColor);

            float waveBoost = active ? (0.82f + 0.18f * (float) Math.sin(phase * 2.0f) + energy * 0.18f) : 0.62f;
            float auraR = Math.min(maxR, maxR * 0.72f * waveBoost + maxR * 0.2f);
            auraPaint.setShader(new RadialGradient(
                    cx, cy, Math.max(4f, auraR),
                    new int[]{Color.argb(active ? 190 : 90, r, g, b), Color.argb(0, r, g, b)},
                    new float[]{0.15f, 1f},
                    Shader.TileMode.CLAMP));
            canvas.drawCircle(cx, cy, auraR, auraPaint);

            float orbR = maxR * (active ? (0.48f + energy * 0.09f) : 0.44f);
            orbPaint.setShader(new RadialGradient(
                    cx - orbR * 0.25f, cy - orbR * 0.25f, Math.max(4f, orbR * 1.25f),
                    new int[]{0xFFE6FAFF, accentColor, Color.rgb(Math.max(12, r / 3), Math.max(20, g / 3), Math.max(36, b / 2))},
                    new float[]{0f, 0.55f, 1f},
                    Shader.TileMode.CLAMP));
            canvas.drawCircle(cx, cy, orbR, orbPaint);
            canvas.drawCircle(cx, cy, orbR, rimPaint);

            // Animated mini voice spectrum / orbit / crystal inside VoiceOrbView
            if (orbStyle == WorkspaceConfig.OrbAnimStyle.ORBIT_RINGS) {
                rimPaint.setAlpha(active ? 210 : 120);
                float r1 = orbR * (0.62f + 0.12f * (float) Math.sin(phase * 2.0f));
                float r2 = orbR * (0.36f + 0.10f * (float) Math.cos(phase * 2.4f));
                canvas.drawCircle(cx, cy, r1, rimPaint);
                canvas.drawCircle(cx, cy, r2, rimPaint);
            } else if (orbStyle == WorkspaceConfig.OrbAnimStyle.CRYSTAL_CORE) {
                barPaint.setColor(0xEEFFFFFF);
                float diamond = orbR * (0.38f + energy * 0.28f);
                canvas.save();
                canvas.rotate(active ? (phase * 57.3f) : 45f, cx, cy);
                rect.set(cx - diamond, cy - diamond, cx + diamond, cy + diamond);
                canvas.drawRoundRect(rect, diamond * 0.28f, diamond * 0.28f, barPaint);
                canvas.restore();
            } else {
                int bars = 7;
                float totalW = orbR * 1.15f;
                float barW = totalW / (bars * 1.7f);
                float stepX = totalW / bars;
                float startX = cx - totalW * 0.5f + barW * 0.35f;
                barPaint.setColor(active ? 0xFFFFFFFF : 0xCCFFFFFF);
                for (int i = 0; i < bars; i++) {
                    float norm = 0.35f + 0.65f * Math.abs((float) Math.sin(phase * 2.2f + i * 0.85f));
                    float bh = active
                            ? Math.max(barW * 1.6f, orbR * (0.28f + energy * 0.62f) * norm)
                            : Math.max(barW * 1.5f, orbR * (i % 2 == 0 ? 0.22f : 0.36f));
                    float bx = startX + i * stepX;
                    rect.set(bx, cy - bh * 0.5f, bx + barW, cy + bh * 0.5f);
                    canvas.drawRoundRect(rect, barW * 0.5f, barW * 0.5f, barPaint);
                }
            }
        }
    }

    public static final class AnimatedDigitView extends FrameLayout {
        private static volatile boolean disableAllClockAnimations = false;

        public static void setDisableAllClockAnimations(boolean disable) {
            disableAllClockAnimations = disable;
        }

        public static void setLowOverheadEffects(boolean lowOverhead) {
            // Kept for backward compat; clock blur is ALWAYS enabled except in Ultra-Economy
        }

        public void setDigitTypeface(Typeface tf) {
            if (tf != null) {
                layerA.setTypeface(tf);
                layerB.setTypeface(tf);
            }
        }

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
            if (currentChar.isEmpty() || disableAllClockAnimations) {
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
            if (disableAllClockAnimations) return;
            if (Build.VERSION.SDK_INT >= 31) {
                if (radiusPx > 0.6f) {
                    tv.setRenderEffect(RenderEffect.createBlurEffect(radiusPx, radiusPx, Shader.TileMode.CLAMP));
                } else {
                    tv.setRenderEffect(null);
                }
            } else {
                if (radiusPx > 0.8f) {
                    if (tv.getLayerType() != View.LAYER_TYPE_SOFTWARE) tv.setLayerType(View.LAYER_TYPE_SOFTWARE, null);
                    tv.getPaint().setMaskFilter(new BlurMaskFilter(Math.min(radiusPx * 0.85f, 24f), BlurMaskFilter.Blur.NORMAL));
                } else {
                    tv.getPaint().setMaskFilter(null);
                    if (tv.getLayerType() != View.LAYER_TYPE_NONE) tv.setLayerType(View.LAYER_TYPE_NONE, null);
                }
                tv.invalidate();
            }
        }

        private void clearEffects(TextView tv) {
            if (Build.VERSION.SDK_INT >= 31) {
                tv.setRenderEffect(null);
            } else {
                tv.getPaint().setMaskFilter(null);
                if (tv.getLayerType() != View.LAYER_TYPE_NONE) tv.setLayerType(View.LAYER_TYPE_NONE, null);
            }
        }

        private float dp(float v) {
            return v * getResources().getDisplayMetrics().density;
        }
    }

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

        public void setClockTypeface(Typeface tf) {
            if (tf == null) return;
            for (AnimatedDigitView d : digits) d.setDigitTypeface(tf);
            colonHm.setTypeface(tf);
            colonMs.setTypeface(tf);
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
            float alpha = (second % 2 == 0) ? 1.0f : 0.45f;
            colonHm.animate().alpha(alpha).setDuration(240L).start();
            colonMs.animate().alpha(alpha).setDuration(240L).start();
        }
    }

    public static final class AmbientBackdropView extends View {
        private final Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint glowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint orb2Paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint snowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint bmpPaint = new Paint(Paint.FILTER_BITMAP_FLAG);
        private final android.graphics.Rect dstRect = new android.graphics.Rect();
        private android.graphics.Bitmap cachedBgBitmap;
        private boolean cachedLg = true;

        private int bgColor = 0xFF0E1520;
        private int seedColor = 0xFF00D4FF;
        private boolean amoledBlack = false;
        private boolean liquidGlass = true;
        private boolean snowEnabled = true;
        private int lastW = -1, lastH = -1, lastSeed = 0;

        private final float[] snowX = new float[14];
        private final float[] snowY = new float[14];
        private final float[] snowR = new float[14];
        private final float[] snowV = new float[14];

        public AmbientBackdropView(Context ctx) {
            super(ctx);
            snowPaint.setColor(0x9CEBF9FF);
            for (int i = 0; i < snowX.length; i++) {
                snowX[i] = ((i * 73 + 11) % 100) / 100f;
                snowY[i] = ((i * 37 + 19) % 100) / 100f;
                snowR[i] = (1.6f + (i % 4) * 0.75f) * ctx.getResources().getDisplayMetrics().density;
                snowV[i] = 0.0052f + (i % 5) * 0.0016f;
            }
        }

        public void setAmoledBlack(boolean black) {
            if (this.amoledBlack != black) {
                this.amoledBlack = black;
                invalidate();
            }
        }

        public void setLiquidGlass(boolean lg) {
            if (this.liquidGlass != lg) {
                this.liquidGlass = lg;
                this.lastSeed = 0;
                invalidate();
            }
        }

        public void setSnowEnabled(boolean snow) {
            if (this.snowEnabled != snow) {
                this.snowEnabled = snow;
                invalidate();
            }
        }

        public void setColors(int backgroundColor, int detectedSeedColor) {
            this.bgColor = backgroundColor;
            this.seedColor = detectedSeedColor;
            this.lastSeed = 0;
            invalidate();
        }

        public void advanceSnowFrame() {
            if (!snowEnabled || amoledBlack) return;
            for (int i = 0; i < snowY.length; i++) {
                snowY[i] += snowV[i];
                snowX[i] += (float) Math.sin(snowY[i] * 10f + i) * 0.0012f;
                if (snowY[i] > 1.03f) snowY[i] = -0.02f;
            }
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

            if (cachedBgBitmap == null || w != lastW || h != lastH || seedColor != lastSeed || liquidGlass != cachedLg) {
                lastW = w;
                lastH = h;
                lastSeed = seedColor;
                cachedLg = liquidGlass;
                int bw = 256;
                int bh = Math.max(96, Math.round(256f * h / (float) w));
                if (cachedBgBitmap == null || cachedBgBitmap.getWidth() != bw || cachedBgBitmap.getHeight() != bh) {
                    if (cachedBgBitmap != null) cachedBgBitmap.recycle();
                    cachedBgBitmap = android.graphics.Bitmap.createBitmap(bw, bh, android.graphics.Bitmap.Config.ARGB_8888);
                }
                Canvas bc = new Canvas(cachedBgBitmap);
                int r = Color.red(seedColor), g = Color.green(seedColor), b = Color.blue(seedColor);
                bgPaint.setColor(liquidGlass ? Color.rgb(
                        Math.max(8, r / 10 + 10),
                        Math.max(14, g / 10 + 16),
                        Math.max(24, b / 9 + 26)) : bgColor);
                bc.drawRect(0f, 0f, bw, bh, bgPaint);
                glowPaint.setShader(new RadialGradient(
                        bw * (liquidGlass ? 0.25f : 0.5f),
                        bh * (liquidGlass ? 0.18f : 0.28f),
                        Math.max(bw, bh) * 0.72f,
                        new int[]{Color.argb(liquidGlass ? 135 : 105, r, g, b), Color.argb(42, r, g, b), 0},
                        new float[]{0f, 0.45f, 1f},
                        Shader.TileMode.CLAMP));
                bc.drawRect(0f, 0f, bw, bh, glowPaint);
                if (liquidGlass) {
                    orb2Paint.setShader(new RadialGradient(
                            bw * 0.82f, bh * 0.85f, Math.max(bw, bh) * 0.58f,
                            new int[]{Color.argb(115, 110, 225, 255), Color.argb(35, 165, 140, 255), 0},
                            new float[]{0f, 0.48f, 1f},
                            Shader.TileMode.CLAMP));
                    bc.drawRect(0f, 0f, bw, bh, orb2Paint);
                }
            }
            dstRect.set(0, 0, w, h);
            canvas.drawBitmap(cachedBgBitmap, null, dstRect, bmpPaint);

            if (snowEnabled) {
                for (int i = 0; i < snowX.length; i++) {
                    snowPaint.setAlpha(110 + (i % 4) * 32);
                    canvas.drawCircle(snowX[i] * w, snowY[i] * h, snowR[i], snowPaint);
                }
            }
        }
    }

    public static final class LedIndicatorView extends View {
        private final Paint haloPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint shellPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint corePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint shinePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private int ledColor = 0xFF00D4FF;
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
                    Shader.TileMode.CLAMP));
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
