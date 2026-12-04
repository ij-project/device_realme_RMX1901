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
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.hardware.display.DisplayManager;
import android.os.PowerManager;
import android.util.Log;
import android.view.Display;
import android.view.Gravity;
import android.view.Surface;
import android.view.View;
import android.view.WindowManager;
import android.view.animation.LinearInterpolator;

/*
 * On-screen "edge light" for the pop-up camera.
 *
 * Xiaomi devices blink real LEDs on the camera module (/sys/class/leds/*-breath).
 * The Realme X has no LED there (and no notification LED), so the light is drawn
 * as a short glow along the top edge of the screen, right below the camera.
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

    /** Must be called on the main thread. */
    public void play(boolean up) {
        if (!mPowerManager.isInteractive()) {
            return;
        }
        cancel();
        try {
            if (mView == null) {
                final Display display = mContext.getSystemService(DisplayManager.class)
                        .getDisplay(Display.DEFAULT_DISPLAY);
                final Context windowContext =
                        mContext.createWindowContext(display, WINDOW_TYPE, null);
                mWindowManager = windowContext.getSystemService(WindowManager.class);
                mView = new GlowView(windowContext);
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
        animator.setInterpolator(new LinearInterpolator());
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

        private final Paint mHaloPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint mEdgePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final int mColor;
        private final float mEdgeHeight;
        private final float mHaloRadius;

        private float mProgress;
        private boolean mUp;

        GlowView(Context context) {
            super(context);
            // Follows the system (Monet) accent; change here for a fixed color
            mColor = context.getColor(android.R.color.system_accent1_200);
            final float density = context.getResources().getDisplayMetrics().density;
            mEdgeHeight = 4f * density;
            mHaloRadius = 120f * density;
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

            // Draw in the natural (portrait) orientation so the glow always
            // sits under the camera, whatever the current rotation is.
            final Display display = getDisplay();
            final int rotation = display != null ? display.getRotation() : Surface.ROTATION_0;
            float naturalWidth = w;
            canvas.save();
            switch (rotation) {
                case Surface.ROTATION_90:
                    // Natural top edge is on the left
                    canvas.translate(0f, h);
                    canvas.rotate(-90f);
                    naturalWidth = h;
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
                    break;
                default:
                    break;
            }
            drawGlow(canvas, naturalWidth);
            canvas.restore();
        }

        private void drawGlow(Canvas canvas, float width) {
            final float cx = width * Constants.POPUP_CAMERA_X_FRACTION;
            // Quick fade in, slower fade out
            final float alpha = mProgress < 0.2f ? mProgress / 0.2f : (1f - mProgress) / 0.8f;
            // Rising: the light spreads out from the camera. Retracting: it gathers back in.
            final float spread = mUp ? mProgress : 1f - mProgress;

            // Halo right under the camera opening
            final float radius = mHaloRadius * (0.6f + 0.4f * spread);
            mHaloPaint.setShader(new RadialGradient(cx, 0f, radius,
                    new int[] {
                            withAlpha(mColor, 0.75f * alpha),
                            withAlpha(mColor, 0.25f * alpha),
                            Color.TRANSPARENT },
                    new float[] { 0f, 0.5f, 1f },
                    Shader.TileMode.CLAMP));
            canvas.drawRect(cx - radius, 0f, cx + radius, radius, mHaloPaint);

            // Light running along the top edge
            final float half = Math.max(width * 0.12f, width * spread);
            mEdgePaint.setShader(new LinearGradient(cx - half, 0f, cx + half, 0f,
                    new int[] { Color.TRANSPARENT, withAlpha(mColor, alpha), Color.TRANSPARENT },
                    null, Shader.TileMode.CLAMP));
            canvas.drawRect(0f, 0f, width, mEdgeHeight, mEdgePaint);
        }

        private static int withAlpha(int color, float fraction) {
            final int a = Math.round(255f * Math.max(0f, Math.min(1f, fraction)));
            return (color & 0x00ffffff) | (a << 24);
        }
    }
}
