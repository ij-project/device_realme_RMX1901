/*
 * Copyright (C) 2019 The LineageOS Project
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

import android.annotation.NonNull;
import android.app.AlertDialog;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.media.AudioAttributes;
import android.media.SoundPool;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Message;
import android.os.PowerManager;
import android.os.SystemClock;
import android.os.UserHandle;
import android.util.Log;
import android.view.ContextThemeWrapper;
import android.view.WindowManager;

import org.device.RealmeParts.R;

import java.io.File;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/*
 * Ported from LineageOS device/xiaomi/sm8250-common (parts/popupcamera/PopupCameraService).
 *
 * Differences from the Xiaomi version:
 *  - the motor is driven through /sys/class/motor (PopupCameraMotor) instead of
 *    the vendor.xiaomi.hardware.motor@1.0 HAL, so no Xiaomi java library is needed;
 *  - motor feedback (pressed / jammed) arrives as key events from the "motor"
 *    input device, forwarded here by RealmeParts' KeyHandler;
 *  - the LED effect is an on-screen glow (PopupLightEffect);
 *  - no motor calibration: the OPPO driver manages its own stop positions.
 */
public class PopupCameraService extends Service implements Handler.Callback {

    private static final String TAG = "PopupCameraService";
    private static final boolean DEBUG = false;

    // A full move takes ~0.74 s on the Realme X
    private static final long MOTOR_MOVE_TIME_MS = 1200;
    private static final long MOTOR_POLL_INTERVAL_MS = 100;
    private static final int MOTOR_POLL_MAX_TRIES = 50;
    private static final long INITIAL_SYNC_DELAY_MS = 1000;
    private static final long POSITION_SYNC_CHECK_MS = 1500;

    // Only one dialog at a time
    private static final int DIALOG_NONE = 0;
    private static final int DIALOG_ERROR = 1;
    private static final int DIALOG_RETRACTED = 2;

    private final Handler mHandler = new Handler(Looper.getMainLooper(), this);

    private CameraManager mCameraManager;
    private SensorManager mSensorManager;
    private Sensor mFreeFallSensor;
    private ProximitySensor mProximitySensor;
    private PopupCameraPreferences mPopupCameraPreferences;
    private PopupLightEffect mLightEffect;

    private SoundPool mSoundPool;
    private int[] mSounds;

    private final Set<String> mOpenFrontCameras = new HashSet<>();
    private final Map<String, Boolean> mFrontCameraCache = new HashMap<>();
    private long mClosedEvent;
    private long mOpenEvent;

    private boolean mMotorBusy;
    private Boolean mPendingOpen;
    private int mPollTries;
    private boolean mFreeFallRegistered;
    private AlertDialog mDialog;
    private int mDialogType = DIALOG_NONE;

    private final Runnable mClearMotorBusy = () -> mMotorBusy = false;

    // Applies only the latest requested state once the motor is idle
    private final Runnable mApplyPendingState = new Runnable() {
        @Override
        public void run() {
            if (mPendingOpen == null) {
                return;
            }
            if ((mMotorBusy || PopupCameraMotor.isMoving())
                    && mPollTries++ < MOTOR_POLL_MAX_TRIES) {
                mHandler.postDelayed(this, MOTOR_POLL_INTERVAL_MS);
                return;
            }
            final boolean open = mPendingOpen;
            mPendingOpen = null;
            mPollTries = 0;
            applyMotorState(open);
        }
    };

    private final CameraManager.AvailabilityCallback mAvailabilityCallback =
            new CameraManager.AvailabilityCallback() {
        @Override
        public void onCameraClosed(@NonNull String cameraId) {
            super.onCameraClosed(cameraId);
            if (!isFrontCamera(cameraId)) {
                return;
            }
            mOpenFrontCameras.remove(cameraId);
            mClosedEvent = SystemClock.elapsedRealtime();
            if (SystemClock.elapsedRealtime() - mOpenEvent < Constants.CAMERA_EVENT_DELAY_TIME
                    && mHandler.hasMessages(Constants.MSG_CAMERA_OPEN)) {
                mHandler.removeMessages(Constants.MSG_CAMERA_OPEN);
            }
            mHandler.sendEmptyMessageDelayed(Constants.MSG_CAMERA_CLOSED,
                    Constants.CAMERA_EVENT_DELAY_TIME);
        }

        @Override
        public void onCameraOpened(@NonNull String cameraId, @NonNull String packageId) {
            super.onCameraOpened(cameraId, packageId);
            if (!isFrontCamera(cameraId)) {
                return;
            }
            mOpenFrontCameras.add(cameraId);
            mOpenEvent = SystemClock.elapsedRealtime();
            if (SystemClock.elapsedRealtime() - mClosedEvent < Constants.CAMERA_EVENT_DELAY_TIME
                    && mHandler.hasMessages(Constants.MSG_CAMERA_CLOSED)) {
                mHandler.removeMessages(Constants.MSG_CAMERA_CLOSED);
            }
            mHandler.sendEmptyMessageDelayed(Constants.MSG_CAMERA_OPEN,
                    Constants.CAMERA_EVENT_DELAY_TIME);
        }
    };

    private final SensorEventListener mFreeFallListener = new SensorEventListener() {
        @Override
        public void onSensorChanged(SensorEvent event) {
            if (event.values.length == 0 || event.values[0] <= 0) {
                return;
            }
            // The kernel already pulls the camera in on its own free-fall
            // interrupt; make sure it is down and ask what to do next.
            mHandler.post(() -> {
                Log.i(TAG, "Free fall detected");
                unregisterFreeFallListener();
                requestMotorState(false);
                showRetractedDialog(true);
            });
        }

        @Override
        public void onAccuracyChanged(Sensor sensor, int accuracy) {
        }
    };

    private final BroadcastReceiver mScreenStateReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (Intent.ACTION_SCREEN_ON.equals(intent.getAction())) {
                mProximitySensor.enable();
            } else if (Intent.ACTION_SCREEN_OFF.equals(intent.getAction())) {
                mProximitySensor.disable();
                mLightEffect.cancel();
            }
        }
    };

    // Service
    @Override
    public void onCreate() {
        super.onCreate();
        if (DEBUG) Log.d(TAG, "Creating service");

        mPopupCameraPreferences = new PopupCameraPreferences(this);
        mLightEffect = new PopupLightEffect(this);
        mLightEffect.prepare();

        mSensorManager = getSystemService(SensorManager.class);
        mFreeFallSensor = SensorsUtils.getSensor(mSensorManager,
                Constants.FREE_FALL_SENSOR_TYPE);
        if (mFreeFallSensor == null) {
            Log.w(TAG, "No " + Constants.FREE_FALL_SENSOR_TYPE + " sensor found");
        }

        // Pocket guard only while the screen is on, to save power
        mProximitySensor = new ProximitySensor(this);
        final IntentFilter filter = new IntentFilter(Intent.ACTION_SCREEN_ON);
        filter.addAction(Intent.ACTION_SCREEN_OFF);
        registerReceiver(mScreenStateReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
        if (getSystemService(PowerManager.class).isInteractive()) {
            mProximitySensor.enable();
        }

        loadSounds();

        mCameraManager = getSystemService(CameraManager.class);
        mCameraManager.registerAvailabilityCallback(mAvailabilityCallback, mHandler);

        // The driver boots in MID_STATE. Let it read the real position from the
        // hall sensor instead of running a full retract with sound and light
        // every boot; it only moves the camera if it is actually up.
        mHandler.postDelayed(() -> {
            if (!mOpenFrontCameras.isEmpty()) {
                return;
            }
            if (!PopupCameraMotor.syncPosition()) {
                // Fallback: old behaviour
                if (PopupCameraMotor.getPosition() != Constants.MOTOR_POSITION_DOWN) {
                    requestMotorState(false);
                }
                return;
            }
            // Service restarted (not a fresh boot) with the camera left up
            mHandler.postDelayed(() -> {
                if (mOpenFrontCameras.isEmpty() && !PopupCameraMotor.isMoving()
                        && PopupCameraMotor.getPosition() == Constants.MOTOR_POSITION_UP) {
                    requestMotorState(false);
                }
            }, POSITION_SYNC_CHECK_MS);
        }, INITIAL_SYNC_DELAY_MS);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && Constants.ACTION_MOTOR_EVENT.equals(intent.getAction())) {
            handleMotorEvent(intent.getIntExtra(Constants.EXTRA_SCANCODE, -1));
        } else if (DEBUG) {
            Log.d(TAG, "Starting service");
        }
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        if (DEBUG) Log.d(TAG, "Destroying service");
        mCameraManager.unregisterAvailabilityCallback(mAvailabilityCallback);
        unregisterReceiver(mScreenStateReceiver);
        mProximitySensor.disable();
        unregisterFreeFallListener();
        mLightEffect.cancel();
        dismissDialog();
        mHandler.removeCallbacksAndMessages(null);
        mSoundPool.release();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    // Handler.Callback
    @Override
    public boolean handleMessage(Message msg) {
        switch (msg.what) {
            case Constants.MSG_CAMERA_CLOSED:
                // Another front camera id may still be in use
                if (mOpenFrontCameras.isEmpty()) {
                    requestMotorState(false);
                    // The camera app is gone: "Raise camera" no longer applies
                    if (mDialogType == DIALOG_RETRACTED) {
                        dismissDialog();
                    }
                }
                break;
            case Constants.MSG_CAMERA_OPEN:
                requestMotorState(true);
                break;
        }
        return true;
    }

    private boolean isFrontCamera(String cameraId) {
        if (Constants.FRONT_CAMERA_ID.equals(cameraId)) {
            return true;
        }
        Boolean front = mFrontCameraCache.get(cameraId);
        if (front == null) {
            front = false;
            try {
                final Integer facing = mCameraManager.getCameraCharacteristics(cameraId)
                        .get(CameraCharacteristics.LENS_FACING);
                front = facing != null && facing == CameraCharacteristics.LENS_FACING_FRONT;
            } catch (Exception e) {
                // Hidden/physical ids may not be queryable
            }
            mFrontCameraCache.put(cameraId, front);
        }
        return front;
    }

    private void requestMotorState(boolean open) {
        mPendingOpen = open;
        mPollTries = 0;
        mHandler.removeCallbacks(mApplyPendingState);
        mHandler.post(mApplyPendingState);
    }

    private void applyMotorState(boolean open) {
        final int position = PopupCameraMotor.getPosition();
        if (DEBUG) Log.d(TAG, "applyMotorState: open=" + open + ", position=" + position);
        if (open) {
            if (position == Constants.MOTOR_POSITION_UP) {
                registerFreeFallListener();
                return;
            }
            if (mProximitySensor.isNear()) {
                Log.i(TAG, "Proximity is near, not raising the camera");
                return;
            }
            moveMotor(true);
        } else {
            if (position == Constants.MOTOR_POSITION_DOWN) {
                unregisterFreeFallListener();
                return;
            }
            moveMotor(false);
        }
    }

    private void moveMotor(boolean up) {
        markMotorBusy();
        // Start the motor first, then play the effects right away so they run
        // together with the movement
        if (up) {
            PopupCameraMotor.popup();
        } else {
            PopupCameraMotor.takeback();
        }
        playLightEffect(up);
        playSoundEffect(up);
        if (up) {
            registerFreeFallListener();
        } else {
            unregisterFreeFallListener();
        }
    }

    private void markMotorBusy() {
        mMotorBusy = true;
        mHandler.removeCallbacks(mClearMotorBusy);
        mHandler.postDelayed(mClearMotorBusy, MOTOR_MOVE_TIME_MS);
    }

    // Motor feedback, forwarded by KeyHandler
    private void handleMotorEvent(int scanCode) {
        if (DEBUG) Log.d(TAG, "Motor event: " + scanCode);
        switch (scanCode) {
            case Constants.MOTOR_EVENT_MANUAL_TO_DOWN:
                // Pushed in by hand: the kernel retracts it on its own
                unregisterFreeFallListener();
                markMotorBusy();
                playLightEffect(false);
                playSoundEffect(false);
                showRetractedDialog(false);
                break;
            case Constants.MOTOR_EVENT_UP_ABNORMAL:
                showErrorDialog(true);
                break;
            case Constants.MOTOR_EVENT_DOWN_ABNORMAL:
                showErrorDialog(false);
                break;
            default:
                break;
        }
    }

    private void registerFreeFallListener() {
        if (mFreeFallSensor == null || mFreeFallRegistered) {
            return;
        }
        mFreeFallRegistered = mSensorManager.registerListener(mFreeFallListener,
                mFreeFallSensor, SensorManager.SENSOR_DELAY_NORMAL);
    }

    private void unregisterFreeFallListener() {
        if (!mFreeFallRegistered) {
            return;
        }
        mSensorManager.unregisterListener(mFreeFallListener, mFreeFallSensor);
        mFreeFallRegistered = false;
    }

    private void loadSounds() {
        mSoundPool = new SoundPool.Builder()
                .setMaxStreams(1)
                .setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build())
                .build();
        final String[] soundNames = getResources().getStringArray(
                R.array.popupcamera_effects_names);
        mSounds = new int[soundNames.length];
        for (int i = 0; i < soundNames.length; i++) {
            final File file = new File(Constants.POPUP_SOUND_PATH, soundNames[i]);
            if (file.exists()) {
                mSounds[i] = mSoundPool.load(file.getAbsolutePath(), 1);
            } else {
                Log.w(TAG, "Missing pop-up sound " + file);
            }
        }
    }

    private void playSoundEffect(boolean up) {
        int index = mPopupCameraPreferences.getSoundEffect();
        if (index < 0) {
            return;
        }
        if (!up) {
            index++;
        }
        if (index < mSounds.length && mSounds[index] != 0) {
            mSoundPool.play(mSounds[index], 1.0f, 1.0f, 0, 0, 1.0f);
        }
    }

    private void playLightEffect(boolean up) {
        if (mPopupCameraPreferences.isLightEffectEnabled()) {
            mLightEffect.play(up, mPopupCameraPreferences.getLightStyle());
        }
    }

    private void showErrorDialog(boolean opening) {
        if (mDialogType == DIALOG_ERROR) {
            return;
        }
        final AlertDialog alertDialog = new AlertDialog.Builder(getDialogContext())
                .setTitle(R.string.popup_camera_tip)
                .setMessage(opening ? R.string.popup_camera_popup_failed
                        : R.string.popup_camera_takeback_failed)
                .setPositiveButton(R.string.popup_camera_retry, (dialog, which) ->
                        // Only raise it again if a camera app still wants it
                        requestMotorState(opening && !mOpenFrontCameras.isEmpty()))
                .setNegativeButton(opening ? R.string.popup_camera_close
                        : android.R.string.cancel, (dialog, which) -> {
                    if (opening) {
                        goBackHome();
                    }
                })
                .create();
        showDialog(alertDialog, DIALOG_ERROR);
    }

    /*
     * Shown when the camera was forced down while a camera app is using it:
     * pushed in by hand (fall == false) or the phone was falling (fall == true).
     */
    private void showRetractedDialog(boolean fall) {
        if (mOpenFrontCameras.isEmpty()) {
            return;
        }
        final int message = fall ? R.string.popup_camera_free_fall
                : R.string.popup_camera_pressed;
        if (mDialogType == DIALOG_RETRACTED) {
            mDialog.setMessage(getText(message));
            return;
        }
        final AlertDialog alertDialog = new AlertDialog.Builder(getDialogContext())
                .setTitle(R.string.popup_camera_retracted_title)
                .setMessage(message)
                .setPositiveButton(R.string.popup_camera_raise, (dialog, which) -> {
                    // Only if a camera app still uses the front camera
                    if (!mOpenFrontCameras.isEmpty()) {
                        requestMotorState(true);
                    }
                })
                .setNegativeButton(R.string.popup_camera_close, (dialog, which) -> goBackHome())
                .create();
        showDialog(alertDialog, DIALOG_RETRACTED);
    }

    private Context getDialogContext() {
        return new ContextThemeWrapper(this, R.style.Theme_SubSettingsBase_Expressive);
    }

    private void showDialog(AlertDialog dialog, int type) {
        dismissDialog();
        dialog.getWindow().setType(WindowManager.LayoutParams.TYPE_SYSTEM_ALERT);
        dialog.setCanceledOnTouchOutside(false);
        dialog.setOnDismissListener(d -> {
            if (mDialog == d) {
                mDialog = null;
                mDialogType = DIALOG_NONE;
            }
        });
        mDialog = dialog;
        mDialogType = type;
        dialog.show();
    }

    private void dismissDialog() {
        if (mDialog == null) {
            return;
        }
        final AlertDialog dialog = mDialog;
        mDialog = null;
        mDialogType = DIALOG_NONE;
        dialog.dismiss();
    }

    private void goBackHome() {
        final Intent homeIntent = new Intent(Intent.ACTION_MAIN);
        homeIntent.addCategory(Intent.CATEGORY_HOME);
        homeIntent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        startActivityAsUser(homeIntent, null, UserHandle.CURRENT);
    }
}
