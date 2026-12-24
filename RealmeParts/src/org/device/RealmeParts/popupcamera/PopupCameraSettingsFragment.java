/*
 * Copyright (C) 2018 The LineageOS Project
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

import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.os.Bundle;
import android.widget.Toast;

import androidx.preference.Preference;
import androidx.preference.Preference.OnPreferenceChangeListener;

import com.android.settingslib.widget.SettingsBasePreferenceFragment;

import org.device.RealmeParts.R;

import java.io.File;
import java.io.IOException;

public class PopupCameraSettingsFragment
        extends SettingsBasePreferenceFragment implements OnPreferenceChangeListener {

    private MediaPlayer mPreviewPlayer;
    private PopupLightEffect mLightPreview;

    @Override
    public void onCreatePreferences(Bundle savedInstanceState, String rootKey) {
        setPreferencesFromResource(R.xml.popup_settings, rootKey);

        final Preference style = findPreference(PopupCameraPreferences.KEY_LIGHT_STYLE);
        if (style != null) {
            style.setOnPreferenceChangeListener(this);
        }

        final Preference sound = findPreference(PopupCameraPreferences.KEY_SOUND_EFFECT);
        if (sound != null) {
            sound.setOnPreferenceChangeListener(this);
        }
    }

    @Override
    public boolean onPreferenceChange(Preference preference, Object newValue) {
        if (PopupCameraPreferences.KEY_LIGHT_STYLE.equals(preference.getKey())) {
            try {
                previewLight(Integer.parseInt((String) newValue));
            } catch (NumberFormatException e) {
                // Ignore
            }
        }
        if (PopupCameraPreferences.KEY_SOUND_EFFECT.equals(preference.getKey())) {
            try {
                previewSound(Integer.parseInt((String) newValue));
            } catch (NumberFormatException e) {
                // Ignore
            }
        }
        return true;
    }

    @Override
    public void onStop() {
        super.onStop();
        releasePlayer();
        if (mLightPreview != null) {
            mLightPreview.cancel();
        }
    }

    // Shows the selected edge light style once
    private void previewLight(int style) {
        if (mLightPreview == null) {
            mLightPreview = new PopupLightEffect(requireContext().getApplicationContext());
        }
        mLightPreview.play(true, style);
    }

    // Plays the "up" sound of the selected style, so missing files show up right away
    private void previewSound(int index) {
        releasePlayer();
        if (index < 0) {
            return;
        }
        final String[] names = getResources().getStringArray(R.array.popupcamera_effects_names);
        if (index >= names.length) {
            return;
        }
        final File file = new File(Constants.POPUP_SOUND_PATH, names[index]);
        if (!file.exists()) {
            Toast.makeText(requireContext(),
                    getString(R.string.popup_sound_missing, file.getPath()),
                    Toast.LENGTH_LONG).show();
            return;
        }
        mPreviewPlayer = new MediaPlayer();
        try {
            mPreviewPlayer.setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build());
            mPreviewPlayer.setDataSource(file.getPath());
            mPreviewPlayer.setOnCompletionListener(mp -> releasePlayer());
            mPreviewPlayer.prepare();
            mPreviewPlayer.start();
        } catch (IOException | RuntimeException e) {
            releasePlayer();
        }
    }

    private void releasePlayer() {
        if (mPreviewPlayer != null) {
            mPreviewPlayer.release();
            mPreviewPlayer = null;
        }
    }
}
