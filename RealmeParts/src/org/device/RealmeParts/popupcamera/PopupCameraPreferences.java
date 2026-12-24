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
import android.content.SharedPreferences;

import androidx.preference.PreferenceManager;

public class PopupCameraPreferences {

    public static final String KEY_LIGHT_EFFECT = "popup_light_effect";
    public static final String KEY_LIGHT_STYLE = "popup_light_style";
    public static final String KEY_SOUND_EFFECT = "popup_sound_effect";

    private static final boolean LIGHT_EFFECT_DEFAULT_VALUE = true;
    private static final String LIGHT_STYLE_DEFAULT_VALUE = "0";
    private static final String SOUND_EFFECT_DEFAULT_VALUE = "0";

    private final SharedPreferences mSharedPrefs;

    public PopupCameraPreferences(Context context) {
        mSharedPrefs = PreferenceManager.getDefaultSharedPreferences(context);
    }

    /** @return index into R.array.popupcamera_effects_names, or -1 for no sound */
    public int getSoundEffect() {
        try {
            return Integer.parseInt(
                    mSharedPrefs.getString(KEY_SOUND_EFFECT, SOUND_EFFECT_DEFAULT_VALUE));
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    /** @return one of PopupLightEffect.STYLE_* */
    public int getLightStyle() {
        try {
            return Integer.parseInt(
                    mSharedPrefs.getString(KEY_LIGHT_STYLE, LIGHT_STYLE_DEFAULT_VALUE));
        } catch (NumberFormatException e) {
            return PopupLightEffect.STYLE_RUNNING;
        }
    }

    public boolean isLightEffectEnabled() {
        return mSharedPrefs.getBoolean(KEY_LIGHT_EFFECT, LIGHT_EFFECT_DEFAULT_VALUE);
    }
}
