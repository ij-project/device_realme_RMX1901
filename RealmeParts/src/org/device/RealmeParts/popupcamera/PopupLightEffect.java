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
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PathMeasure;
import android.graphics.PixelFormat;
import android.graphics.RectF;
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
 * thin light in the system accent color runs along the screen edges.
 */
public class PopupLightEffect {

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
    public void play(boolean up) {
        if (!mPowerManager.isInteractive()) {
            return;
        }
        cancel();
        try {
            prepare();
            if (mView == null) {
                return;
            }
            mView.setState(0f, up);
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
        animator.addUpdateListener(a -> mView.setState((float) a.getAnimatedValue(), up));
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
            { 12f, 0.10f }, { 7f, 0.22f }, { 3.5f, 0.45f }, { 1.5f, 0.95f } };
        private static final int SLICES = 48;
        private static final float INSET_DP = 2f;
        // How much of the outline is lit behind / in front of the moving head
        private static final float TRAIL = 0.5f;
        private static final float LEAD = 0.1f;
        // The light starts at this fraction of the screen height (0.5 = half of the screen)
        private static final float START_FRACTION = 0.5f;
        // It vanishes during the last part of the animation, as it reaches its end
        private static final float FADE_START = 0.8f;

        private final Paint mPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path mPath = new Path();
        private final Path mSegment = new Path();
        private final RectF mArc = new RectF();
        private final PathMeasure mMeasure = new PathMeasure();
        // Follow the system (Monet) accent; change here for a fixed color
        private final int mGlowColor;
        private final int mCoreColor;
        private final float mDensity;

        private float mBuiltWidth;
        private float mBuiltHeight;
        private float mLength;
        private float mProgress;
        private boolean mUp;

        GlowView(Context context) {
            super(context);
            mGlowColor = context.getColor(android.R.color.system_accent1_200);
            mCoreColor = context.getColor(android.R.color.system_accent1_100);
            mDensity = context.getResources().getDisplayMetrics().density;
            mPaint.setStyle(Paint.Style.STROKE);
            mPaint.setStrokeCap(Paint.Cap.BUTT);
        }

        void setState(float progress, boolean up) {
            mProgress = progress;
            mUp = up;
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
            return 116f * getResources().getDisplayMetrics().widthPixels / 1080f;
        }

        /** Left half of the screen outline: middle of the left edge -> top corner -> top center. */
        private void buildPath(float width, float height) {
            final float inset = INSET_DP * mDensity;
            final float r = Math.max(getCornerRadius() - inset, 1f);
            mPath.rewind();
            mPath.moveTo(inset, height * START_FRACTION);
            mPath.lineTo(inset, inset + r);
            mArc.set(inset, inset, inset + 2f * r, inset + 2f * r);
            mPath.arcTo(mArc, 180f, 90f);
            mPath.lineTo(width / 2f, inset);
            mMeasure.setPath(mPath, false);
            mLength = mMeasure.getLength();
            mBuiltWidth = width;
            mBuiltHeight = height;
        }

        private void drawGlow(Canvas canvas, float width, float height) {
            if (mBuiltWidth != width || mBuiltHeight != height) {
                buildPath(width, height);
            }
            // A light runs from the middle of both edges up to the camera when it
            // rises (back down when it retracts), then vanishes.
            final float trail = TRAIL * mLength;
            final float lead = LEAD * mLength;
            // Rising: already lit on the first frame, it must not trail the camera
            final float head = mUp ? lead + mProgress * mLength : mProgress * (mLength + lead);
            final float fade = mProgress < FADE_START ? 1f
                    : 1f - (mProgress - FADE_START) / (1f - FADE_START);

            for (int side = 0; side < 2; side++) {
                canvas.save();
                if (side == 1) {
                    canvas.scale(-1f, 1f, width / 2f, 0f);
                }
                for (int i = 0; i < SLICES; i++) {
                    final float start = mLength * i / SLICES;
                    final float end = mLength * (i + 1) / SLICES;
                    final float mid = (start + end) / 2f;
                    final float d = head - (mUp ? mid : mLength - mid);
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
                    mSegment.rewind();
                    mMeasure.getSegment(start, end, mSegment, true);
                    for (int l = 0; l < LAYERS.length; l++) {
                        mPaint.setStrokeWidth(LAYERS[l][0] * mDensity);
                        mPaint.setColor(withAlpha(l == LAYERS.length - 1 ? mCoreColor : mGlowColor,
                                LAYERS[l][1] * a));
                        canvas.drawPath(mSegment, mPaint);
                    }
                }
                canvas.restore();
            }
        }

        private static int withAlpha(int color, float fraction) {
            final int a = Math.round(255f * Math.max(0f, Math.min(1f, fraction)));
            return (color & 0x00ffffff) | (a << 24);
        }
    }
}
