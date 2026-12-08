/*
 * Copyright (C) 2020 The LineageOS Project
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

/*
 * Ported from LineageOS device/xiaomi/sm8250-common (parts/popupcamera).
 * The Xiaomi motor HAL constants were replaced with the sysfs interface of the
 * OPPO "oplus_motor" kernel driver (drivers/misc/oplus_motor/oppo_motor.c).
 */
public final class Constants {

    private Constants() {}

    public static final String PACKAGE_NAME = "org.device.RealmeParts";
    public static final String SERVICE_CLASS =
            "org.device.RealmeParts.popupcamera.PopupCameraService";

    // Camera id of the pop-up front camera
    public static final String FRONT_CAMERA_ID = "1";

    // Debounce for fast open/close pairs sent by camera apps (ms)
    public static final int CAMERA_EVENT_DELAY_TIME = 100;
    public static final int MSG_CAMERA_CLOSED = 1001;
    public static final int MSG_CAMERA_OPEN = 1002;

    // oplus_motor sysfs nodes (CONFIG_MOTOR_CLASS_INTERFACE=y -> /sys/class/motor/*)
    public static final String MOTOR_DIRECTION_PATH = "/sys/class/motor/direction";
    public static final String MOTOR_ENABLE_PATH = "/sys/class/motor/enable";
    public static final String MOTOR_POSITION_PATH = "/sys/class/motor/position";
    public static final String MOTOR_MOVE_STATE_PATH = "/sys/class/motor/move_state";
    public static final String MOTOR_HALL_CALIBRATION_PATH = "/sys/class/motor/hall_calibration";

    // enum motor_direction
    public static final String MOTOR_DIRECTION_DOWN = "0";
    public static final String MOTOR_DIRECTION_UP = "1";
    public static final String MOTOR_ENABLE = "1";

    // enum motor_position
    public static final int MOTOR_POSITION_UP = 0;
    public static final int MOTOR_POSITION_DOWN = 1;
    public static final int MOTOR_POSITION_MID = 2;

    // enum motor_move_state
    public static final int MOTOR_STOP = 0;
    public static final int MOTOR_UPWARD_ING = 1;
    public static final int MOTOR_DOWNWARD_ING = 2;
    public static final int MOTOR_UPWARD_STOP = 3;
    public static final int MOTOR_DOWNWARD_STOP = 4;

    // Scan codes sent by the "motor" input device (KEY_F13 .. KEY_F20)
    public static final String MOTOR_INPUT_DEVICE = "motor";
    public static final int MOTOR_EVENT_MANUAL_TO_UP = 183;
    public static final int MOTOR_EVENT_MANUAL_TO_DOWN = 184;
    public static final int MOTOR_EVENT_UP = 185;
    public static final int MOTOR_EVENT_UP_ABNORMAL = 186;
    public static final int MOTOR_EVENT_UP_NORMAL = 187;
    public static final int MOTOR_EVENT_DOWN = 188;
    public static final int MOTOR_EVENT_DOWN_ABNORMAL = 189;
    public static final int MOTOR_EVENT_DOWN_NORMAL = 190;

    // KeyHandler (system_server) -> PopupCameraService
    public static final String ACTION_MOTOR_EVENT =
            "org.device.RealmeParts.popupcamera.MOTOR_EVENT";
    public static final String EXTRA_SCANCODE = "scancode";

    // Free fall sensor string type exposed by the sensors HAL
    public static final String FREE_FALL_SENSOR_TYPE = "free_fall_detect";

    // Sounds: <POPUP_SOUND_PATH><name from R.array.popupcamera_effects_names>
    public static final String POPUP_SOUND_PATH = "/system_ext/media/audio/ui/";

    // Horizontal position of the camera on the top edge (0 = left, 1 = right).
    // The Realme X pop-up camera is centered.
    public static final float POPUP_CAMERA_X_FRACTION = 0.5f;
}
