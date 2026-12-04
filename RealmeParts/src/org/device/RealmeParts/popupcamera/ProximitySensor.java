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

import android.content.Context;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.util.Log;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/* Pocket guard: don't raise the camera while something covers the screen. */
public class ProximitySensor implements SensorEventListener {

    private static final boolean DEBUG = false;
    private static final String TAG = "PopupProximitySensor";

    private final SensorManager mSensorManager;
    private final Sensor mSensor;
    private final ExecutorService mExecutorService;
    private volatile boolean mNear = false;

    public ProximitySensor(Context context) {
        mSensorManager = context.getSystemService(SensorManager.class);
        mSensor = mSensorManager.getDefaultSensor(Sensor.TYPE_PROXIMITY, false);
        mExecutorService = Executors.newSingleThreadExecutor();
    }

    @Override
    public void onSensorChanged(SensorEvent event) {
        mNear = event.values[0] < mSensor.getMaximumRange();
        if (DEBUG) Log.d(TAG, "near=" + mNear);
    }

    @Override
    public void onAccuracyChanged(Sensor sensor, int accuracy) {
        /* Empty */
    }

    public void enable() {
        if (mSensor == null) return;
        if (DEBUG) Log.d(TAG, "Enabling");
        mExecutorService.submit(() -> mSensorManager.registerListener(this, mSensor,
                SensorManager.SENSOR_DELAY_NORMAL));
    }

    public void disable() {
        if (mSensor == null) return;
        if (DEBUG) Log.d(TAG, "Disabling");
        mExecutorService.submit(() -> mSensorManager.unregisterListener(this, mSensor));
        // Don't keep a stale "near" from the pocket once the screen turns on again
        mNear = false;
    }

    public boolean isNear() {
        return mNear;
    }
}
