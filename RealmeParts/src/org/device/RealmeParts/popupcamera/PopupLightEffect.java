/*
 * Copyright (C) 2024 The LineageOS Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package org.device.RealmeParts.popupcamera;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ComposeShader;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PathMeasure;
import android.graphics.PixelFormat;
import android.graphics.PorterDuff;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.SweepGradient;
import android.hardware.display.DisplayManager;
import android.os.PowerManager;
import android.util.Log;
import android.view.Display;
import android.view.Gravity;
import android.view.RoundedCorner;
import android.view.Surface;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.LinearInterpolator;

/*
 * On-screen "edge light" for the pop-up camera.
 *
 * Xiaomi devices blink real LEDs on the camera module (/sys/class/leds/*-breath).
 * The Realme X has no LED there (and no notification LED), so, like ColorOS, a
 * thin light in the system accent color runs along the screen edges. The look
 * can be picked in the settings (STYLE_*).
 */
public class PopupLightEffect {

    // Same values as R.array.popupcamera_light_styles_values
    /** A light runs from the middle of both edges up to the camera. */
    public static final int STYLE_RUNNING = 0;
    /** The whole screen outline lights up and fades out. */
    public static final int STYLE_PULSE = 1;
    /** A light runs from the camera down both edges to the bottom. */
    public static final int STYLE_AROUND = 2;
    /** Like STYLE_RUNNING, but in purple, pink and orange. */
    public static final int STYLE_COLORFUL = 3;
    /** A rainbow glow spreads out from the camera along the top edge. */
    public static final int STYLE_GLOW = 4;

    private static final String TAG = "PopupLightEffect";

    private static final long DURATION_UP_MS = 1100;
    private static final long DURATION_DOWN_MS = 900;

    // Trusted system overlay: drawn above everything, never steals touches
    private static final int WINDOW_TYPE = WindowManager.LayoutParams.TYPE_SECURE_SYSTEM_OVERLAY;

    private final Context mContext;
    private final PowerManager mPowerManager;
    private WindowManager mWindowManager;
    private GlowView mView;
    private ValueAnimator mAnimator;
    private boolean mViewAdded;

    public PopupLightEffect(Context context) {
        mContext = context;
        mPowerManager = context.getSystemService(PowerManager.class);
    }

    /**
     * Creates the window context and the view ahead of time, so the first
     * effect doesn't start late. Must be called on the main thread.
     */
    public void prepare() {
        try {
            if (mView == null) {
                final Display display = mContext.getSystemService(DisplayManager.class)
                        .getDisplay(Display.DEFAULT_DISPLAY);
                final Context windowContext =
                        mContext.createWindowContext(display, WINDOW_TYPE, null);
                mWindowManager = windowContext.getSystemService(WindowManager.class);
                mView = new GlowView(windowContext);
            }
        } catch (RuntimeException e) {
            Log.e(TAG, "Unable to prepare the light effect", e);
        }
    }

    /** Must be called on the main thread. */
    public void play(boolean up, int style) {
        if (!mPowerManager.isInteractive()) {
            return;
        }
        cancel();
        try {
            prepare();
            if (mView == null) {
                return;
            }
            mView.setState(0f, up, style);
            mWindowManager.addView(mView, createLayoutParams());
            mViewAdded = true;
        } catch (RuntimeException e) {
            Log.e(TAG, "Unable to show the light effect", e);
            return;
        }

        final ValueAnimator animator = ValueAnimator.ofFloat(0f, 1f);
        animator.setDuration(up ? DURATION_UP_MS : DURATION_DOWN_MS);
        // Rising: start fast so the light moves together with the camera
        animator.setInterpolator(up ? new DecelerateInterpolator(1.3f)
                : new LinearInterpolator());
        animator.addUpdateListener(a -> mView.setState((float) a.getAnimatedValue(), up, style));
        animator.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                if (mAnimator == animation) {
                    mAnimator = null;
                    removeView();
                }
            }
        });
        mAnimator = animator;
        animator.start();
    }

    /** Must be called on the main thread. */
    public void cancel() {
        if (mAnimator != null) {
            final ValueAnimator animator = mAnimator;
            mAnimator = null;
            animator.cancel();
        }
        removeView();
    }

    private void removeView() {
        if (!mViewAdded) {
            return;
        }
        mViewAdded = false;
        try {
            mWindowManager.removeViewImmediate(mView);
        } catch (RuntimeException e) {
            Log.e(TAG, "Unable to remove the light effect", e);
        }
    }

    private static WindowManager.LayoutParams createLayoutParams() {
        final WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                WINDOW_TYPE,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                        | WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.START;
        lp.layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        lp.setFitInsetsTypes(0);
        lp.setTitle("PopupCameraLight");
        return lp;
    }

    private static final class GlowView extends View {

        // Soft outer layers to a bright core: {stroke width (dp), alpha}
        private static final float[][] LAYERS = {
            { 24f, 0.12f }, { 15f, 0.22f }, { 8f, 0.42f }, { 3.5f, 0.95f } };
        // STYLE_COLORFUL: colors along the path, from its start to its end
        private static final int[] COLORFUL = { 0xFF7C4DFF, 0xFFFF4081, 0xFFFFAB40 };
        // STYLE_GLOW: rainbow, from the right to the left of the screen
        private static final int[] RAINBOW = { 0xFFFF5252, 0xFFFFAB40, 0xFFFFEB3B,
                0xFF69F0AE, 0xFF40C4FF, 0xFF7C4DFF, 0xFFFF4081 };
        private static final int SLICES = 48;
        private static final float INSET_DP = 2f;
        // How much of the outline is lit behind / in front of the moving head
        private static final float TRAIL = 0.5f;
        private static final float LEAD = 0.1f;
        // STYLE_RUNNING starts at this fraction of the screen height (0.5 = half of the screen)
        private static final float START_FRACTION = 0.5f;
        // It vanishes during the last part of the animation, as it reaches its end
        private static final float FADE_START = 0.8f;

        /** Left half of the screen outline, the right half is its mirror image. */
        private static final class Outline {
            final Path path = new Path();
            final PathMeasure measure = new PathMeasure();
            float length;
        }

        private final Paint mPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint mHaloPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint mEdgePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        // Middle of the left edge -> top corner -> top center
        private final Outline mMiddle = new Outline();
        // Bottom center -> bottom corner -> left edge -> top corner -> top center
        private final Outline mFull = new Outline();
        private final Path mSegment = new Path();
        private final RectF mArc = new RectF();
        // Follow the system (Monet) accent; change here for a fixed color
        private final int mGlowColor;
        private final int mCoreColor;
        private final float mDensity;

        private float mBuiltWidth;
        private float mBuiltHeight;
        private float mProgress;
        private boolean mUp;
        private int mStyle;

        GlowView(Context context) {
            super(context);
            mGlowColor = context.getColor(android.R.color.system_accent1_200);
            mCoreColor = context.getColor(android.R.color.system_accent1_100);
            mDensity = context.getResources().getDisplayMetrics().density;
            mPaint.setStyle(Paint.Style.STROKE);
            mPaint.setStrokeCap(Paint.Cap.BUTT);
        }

        void setState(float progress, boolean up, int style) {
            mProgress = progress;
            mUp = up;
            mStyle = style;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            final int w = getWidth();
            final int h = getHeight();
            if (w == 0 || h == 0) {
                return;
            }

            // Draw in the natural (portrait) orientation so the light always
            // follows the same screen edges, whatever the current rotation is.
            final Display display = getDisplay();
            final int rotation = display != null ? display.getRotation() : Surface.ROTATION_0;
            float naturalWidth = w;
            float naturalHeight = h;
            canvas.save();
            switch (rotation) {
                case Surface.ROTATION_90:
                    // Natural top edge is on the left
                    canvas.translate(0f, h);
                    canvas.rotate(-90f);
                    naturalWidth = h;
                    naturalHeight = w;
                    break;
                case Surface.ROTATION_180:
                    canvas.translate(w, h);
                    canvas.rotate(180f);
                    break;
                case Surface.ROTATION_270:
                    // Natural top edge is on the right
                    canvas.translate(w, 0f);
                    canvas.rotate(90f);
                    naturalWidth = h;
                    naturalHeight = w;
                    break;
                default:
                    break;
            }
            drawGlow(canvas, naturalWidth, naturalHeight);
            canvas.restore();
        }

        private float getCornerRadius() {
            final WindowInsets insets = getRootWindowInsets();
            if (insets != null) {
                final RoundedCorner corner =
                        insets.getRoundedCorner(RoundedCorner.POSITION_TOP_LEFT);
                if (corner != null && corner.getRadius() > 0) {
                    return corner.getRadius();
                }
            }
            // rounded_corner_radius of the device overlay (116px on 1080px)
            return 116f * Math.min(getResources().getDisplayMetrics().widthPixels,
                    getResources().getDisplayMetrics().heightPixels) / 1080f;
        }

        private void buildOutlines(float width, float height) {
            final float inset = INSET_DP * mDensity;
            final float r = Math.max(getCornerRadius() - inset, 1f);

            mMiddle.path.rewind();
            mMiddle.path.moveTo(inset, height * START_FRACTION);
            mMiddle.path.lineTo(inset, inset + r);
            mArc.set(inset, inset, inset + 2f * r, inset + 2f * r);
            mMiddle.path.arcTo(mArc, 180f, 90f);
            mMiddle.path.lineTo(width / 2f, inset);
            mMiddle.measure.setPath(mMiddle.path, false);
            mMiddle.length = mMiddle.measure.getLength();

            mFull.path.rewind();
            mFull.path.moveTo(width / 2f, height - inset);
            mFull.path.lineTo(inset + r, height - inset);
            mArc.set(inset, height - inset - 2f * r, inset + 2f * r, height - inset);
            mFull.path.arcTo(mArc, 90f, 90f);
            mFull.path.lineTo(inset, inset + r);
            mArc.set(inset, inset, inset + 2f * r, inset + 2f * r);
            mFull.path.arcTo(mArc, 180f, 90f);
            mFull.path.lineTo(width / 2f, inset);
            mFull.measure.setPath(mFull.path, false);
            mFull.length = mFull.measure.getLength();

            mBuiltWidth = width;
            mBuiltHeight = height;
        }

        private void drawGlow(Canvas canvas, float width, float height) {
            if (mBuiltWidth != width || mBuiltHeight != height) {
                buildOutlines(width, height);
            }
            switch (mStyle) {
                case PopupLightEffect.STYLE_GLOW:
                    drawCameraGlow(canvas, width);
                    break;
                case PopupLightEffect.STYLE_PULSE:
                    drawPulse(canvas, width);
                    break;
                case PopupLightEffect.STYLE_AROUND:
                    // The camera is at the end of the path: start there when it rises
                    drawRunning(canvas, width, mFull, !mUp, false);
                    break;
                case PopupLightEffect.STYLE_COLORFUL:
                    drawRunning(canvas, width, mMiddle, mUp, true);
                    break;
                case PopupLightEffect.STYLE_RUNNING:
                default:
                    drawRunning(canvas, width, mMiddle, mUp, false);
                    break;
            }
        }

        /**
         * A light runs along both halves of the outline and leaves a fading trail,
         * then vanishes at the end.
         *
         * @param fromStart true if the light travels from the start of the path to its end
         */
        private void drawRunning(Canvas canvas, float width, Outline outline,
                boolean fromStart, boolean colorful) {
            final float length = outline.length;
            final float trail = TRAIL * length;
            final float lead = LEAD * length;
            // Rising: already lit on the first frame, it must not trail the camera
            final float head = mUp ? lead + mProgress * length
                    : mProgress * (length + lead);
            final float fade = mProgress < FADE_START ? 1f
                    : 1f - (mProgress - FADE_START) / (1f - FADE_START);

            for (int side = 0; side < 2; side++) {
                canvas.save();
                if (side == 1) {
                    canvas.scale(-1f, 1f, width / 2f, 0f);
                }
                for (int i = 0; i < SLICES; i++) {
                    final float start = length * i / SLICES;
                    final float end = length * (i + 1) / SLICES;
                    final float mid = (start + end) / 2f;
                    final float d = head - (fromStart ? mid : length - mid);
                    float a;
                    if (d <= 0f) {
                        continue;
                    } else if (d < lead) {
                        a = d / lead;
                    } else {
                        a = 1f - (d - lead) / trail;
                    }
                    a *= fade;
                    if (a <= 0.01f) {
                        continue;
                    }
                    outline.measure.getSegment(start, end, mSegment, true);
                    int glow = mGlowColor;
                    int core = mCoreColor;
                    if (colorful) {
                        glow = gradient(COLORFUL, mid / length);
                        core = blend(glow, Color.WHITE, 0.55f);
                    }
                    drawLayers(canvas, mSegment, glow, core, a);
                    mSegment.rewind();
                }
                canvas.restore();
            }
        }

        /** The whole outline lights up at once and fades out again. */
        private void drawPulse(Canvas canvas, float width) {
            final float a = (float) Math.sin(Math.PI * mProgress);
            if (a <= 0.01f) {
                return;
            }
            for (int side = 0; side < 2; side++) {
                canvas.save();
                if (side == 1) {
                    canvas.scale(-1f, 1f, width / 2f, 0f);
                }
                drawLayers(canvas, mFull.path, mGlowColor, mCoreColor, a);
                canvas.restore();
            }
        }

        /** A rainbow halo under the camera and a rainbow light along the top edge. */
        private void drawCameraGlow(Canvas canvas, float width) {
            final float cx = width * Constants.POPUP_CAMERA_X_FRACTION;
            // Quick fade in, slower fade out
            final float alpha = mProgress < 0.2f ? mProgress / 0.2f : (1f - mProgress) / 0.8f;
            // Rising: the light spreads out from the camera. Retracting: it gathers back in.
            final float spread = mUp ? mProgress : 1f - mProgress;
            final int n = RAINBOW.length;

            // Halo: a rainbow sweep around the camera (only its lower half is on the
            // screen), faded out with a radial gradient
            final int[] sweepColors = new int[n + 1];
            final float[] sweepPositions = new float[n + 1];
            for (int i = 0; i < n; i++) {
                sweepColors[i] = RAINBOW[i];
                sweepPositions[i] = 0.5f * i / (n - 1);
            }
            sweepColors[n] = RAINBOW[n - 1];
            sweepPositions[n] = 1f;
            final float radius = 160f * mDensity * (0.6f + 0.4f * spread);
            final Shader fade = new RadialGradient(cx, 0f, radius,
                    new int[] {
                            withAlpha(Color.WHITE, 0.8f * alpha),
                            withAlpha(Color.WHITE, 0.28f * alpha),
                            withAlpha(Color.WHITE, 0f) },
                    new float[] { 0f, 0.5f, 1f },
                    Shader.TileMode.CLAMP);
            mHaloPaint.setShader(new ComposeShader(
                    new SweepGradient(cx, 0f, sweepColors, sweepPositions),
                    fade, PorterDuff.Mode.DST_IN));
            canvas.drawRect(cx - radius, 0f, cx + radius, radius, mHaloPaint);

            // Edge: the same rainbow, fading out at both ends
            final float half = Math.max(width * 0.12f, width * spread);
            final int[] edge = new int[n + 2];
            edge[0] = withAlpha(RAINBOW[n - 1], 0f);
            for (int i = 0; i < n; i++) {
                edge[i + 1] = withAlpha(RAINBOW[n - 1 - i], alpha);
            }
            edge[n + 1] = withAlpha(RAINBOW[0], 0f);
            mEdgePaint.setShader(new LinearGradient(cx - half, 0f, cx + half, 0f,
                    edge, null, Shader.TileMode.CLAMP));
            canvas.drawRect(0f, 0f, width, 5f * mDensity, mEdgePaint);
        }

        private void drawLayers(Canvas canvas, Path path, int glow, int core, float alpha) {
            for (int l = 0; l < LAYERS.length; l++) {
                mPaint.setStrokeWidth(LAYERS[l][0] * mDensity);
                mPaint.setColor(withAlpha(l == LAYERS.length - 1 ? core : glow,
                        LAYERS[l][1] * alpha));
                canvas.drawPath(path, mPaint);
            }
        }

        private static int gradient(int[] colors, float t) {
            final float x = Math.max(0f, Math.min(1f, t)) * (colors.length - 1);
            final int i = Math.min((int) x, colors.length - 2);
            return blend(colors[i], colors[i + 1], x - i);
        }

        private static int blend(int from, int to, float f) {
            return Color.argb(255,
                    Math.round(Color.red(from) + (Color.red(to) - Color.red(from)) * f),
                    Math.round(Color.green(from) + (Color.green(to) - Color.green(from)) * f),
                    Math.round(Color.blue(from) + (Color.blue(to) - Color.blue(from)) * f));
        }

        private static int withAlpha(int color, float fraction) {
            final int a = Math.round(255f * Math.max(0f, Math.min(1f, fraction)));
            return (color & 0x00ffffff) | (a << 24);
        }
    }
}
