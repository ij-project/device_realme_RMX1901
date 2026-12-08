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

import android.util.Log;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.FileReader;
import java.io.IOException;

/*
 * Replacement for vendor.xiaomi.hardware.motor@1.0::IMotor.
 * The Realme X has no motor HAL: the oplus_motor kernel driver is driven
 * directly through /sys/class/motor (same nodes RealmeCameraHelper used).
 */
public final class PopupCameraMotor {

    private static final String TAG = "PopupCameraMotor";

    private PopupCameraMotor() {}

    public static boolean isAvailable() {
        return new File(Constants.MOTOR_ENABLE_PATH).exists()
                && new File(Constants.MOTOR_DIRECTION_PATH).exists()
                && new File(Constants.MOTOR_POSITION_PATH).exists();
    }

    /** @return MOTOR_POSITION_UP, MOTOR_POSITION_DOWN, MOTOR_POSITION_MID or -1 on error */
    public static int getPosition() {
        return readInt(Constants.MOTOR_POSITION_PATH, -1);
    }

    /** @return one of the MOTOR_*_ING / MOTOR_*_STOP values or -1 on error */
    public static int getMoveState() {
        return readInt(Constants.MOTOR_MOVE_STATE_PATH, -1);
    }

    public static boolean isMoving() {
        final int state = getMoveState();
        return state == Constants.MOTOR_UPWARD_ING || state == Constants.MOTOR_DOWNWARD_ING;
    }

    public static void popup() {
        move(Constants.MOTOR_DIRECTION_UP);
    }

    public static void takeback() {
        move(Constants.MOTOR_DIRECTION_DOWN);
    }

    /**
     * Lets the driver find the real camera position after boot. It starts in
     * MID_STATE; the first hall_calibration write of a boot runs
     * oppo_motor_reset_check(), which reads the hall sensor and only drives the
     * motor if the camera is really up. We write back the values it already
     * uses, so nothing else changes.
     *
     * @return true if the values were written back
     */
    public static boolean syncPosition() {
        final String values = readLine(Constants.MOTOR_HALL_CALIBRATION_PATH);
        // Six comma separated numbers, not all zero (the driver rejects all zeros)
        if (values == null || !values.matches("-?\\d+(,-?\\d+){5}")
                || values.matches("0(,0){5}")) {
            Log.w(TAG, "Unexpected hall calibration: " + values);
            return false;
        }
        return writeLine(Constants.MOTOR_HALL_CALIBRATION_PATH, values);
    }

    private static void move(String direction) {
        // The driver ignores a direction change while the motor is running,
        // so callers must wait for !isMoving() first.
        writeLine(Constants.MOTOR_DIRECTION_PATH, direction);
        writeLine(Constants.MOTOR_ENABLE_PATH, Constants.MOTOR_ENABLE);
    }

    private static int readInt(String path, int def) {
        final String line = readLine(path);
        try {
            return line != null ? Integer.parseInt(line) : def;
        } catch (NumberFormatException e) {
            Log.e(TAG, "Failed to parse " + path + ": " + line, e);
            return def;
        }
    }

    private static String readLine(String path) {
        try (BufferedReader reader = new BufferedReader(new FileReader(path))) {
            final String line = reader.readLine();
            return line != null ? line.trim() : null;
        } catch (IOException e) {
            Log.e(TAG, "Failed to read " + path, e);
            return null;
        }
    }

    private static boolean writeLine(String path, String value) {
        try (FileOutputStream fos = new FileOutputStream(path)) {
            fos.write(value.getBytes());
            return true;
        } catch (IOException e) {
            Log.e(TAG, "Failed to write " + value + " to " + path, e);
            return false;
        }
    }
}
