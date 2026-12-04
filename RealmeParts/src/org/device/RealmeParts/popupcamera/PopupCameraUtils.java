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

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.os.UserHandle;
import android.util.Log;
import android.view.InputDevice;

public final class PopupCameraUtils {

    private static final String TAG = "PopupCameraUtils";
    private static final boolean DEBUG = false;

    private PopupCameraUtils() {}

    public static boolean isPopupCameraAvailable() {
        return PopupCameraMotor.isAvailable();
    }

    /** Called from Startup (BOOT_COMPLETED). */
    public static void startService(Context context) {
        if (!isPopupCameraAvailable()) {
            Log.w(TAG, "Camera motor sysfs nodes not found, not starting the service");
            return;
        }
        if (DEBUG) Log.d(TAG, "Starting service");
        context.startServiceAsUser(new Intent(context, PopupCameraService.class),
                UserHandle.CURRENT);
    }

    /* KeyHandler side. This code runs inside system_server, not in RealmeParts. */

    public static boolean isMotorScanCode(int scanCode) {
        return scanCode >= Constants.MOTOR_EVENT_MANUAL_TO_UP
                && scanCode <= Constants.MOTOR_EVENT_DOWN_NORMAL;
    }

    /* Keeps F13..F20 keys of an external keyboard working. */
    public static boolean isMotorDevice(InputDevice device) {
        return device == null || Constants.MOTOR_INPUT_DEVICE.equals(device.getName());
    }

    public static void notifyMotorEvent(Context context, int scanCode) {
        // The KeyHandler context is the system context, so use an explicit component
        final Intent intent = new Intent(Constants.ACTION_MOTOR_EVENT)
                .setComponent(new ComponentName(Constants.PACKAGE_NAME, Constants.SERVICE_CLASS))
                .putExtra(Constants.EXTRA_SCANCODE, scanCode);
        try {
            context.startServiceAsUser(intent, UserHandle.CURRENT);
        } catch (RuntimeException e) {
            Log.e(TAG, "Failed to forward motor event " + scanCode, e);
        }
    }
}
