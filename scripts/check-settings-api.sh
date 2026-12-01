#!/usr/bin/env bash
# Optional compatibility check against the actual target Settings APK. No phone or root needed.
set -euo pipefail
cd "$(dirname "$0")/.."
apk=${1:-files/SettingsGoogle.apk}
bt=${BUILD_TOOLS_DIR:-"${ANDROID_HOME:?Set ANDROID_HOME}/build-tools/37.0.0"}
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT

# Extract only declared methods (not invocation sites). Disassemble no instructions.
"$bt/dexdump" "$apk" | awk -F "'" '
    /Class descriptor *:/ { cls=$2; methods=0 }
    /Direct methods|Virtual methods/ { methods=1 }
    methods && /name *:/ { name=$2 }
    methods && /type *:/ { sig=$2 }
    methods && /access *:/ && (/PUBLIC/ || name=="loadIcon") {
        if (cls ~ /^Landroidx\/(preference\/Preference|fragment\/app\/Fragment;)/ ||
            cls == "Lcom/android/settingslib/widget/LayoutPreference;" ||
            cls ~ /^Lcom\/google\/android\/material\/(button\/MaterialButton(ToggleGroup)?|slider\/(Slider|BaseOnChangeListener|BaseOnSliderTouchListener));/ ||
            cls ~ /^Lcom\/android\/settings\/bluetooth\/(AdvancedBluetoothDetailsHeaderController|BluetoothDeviceDetailsFragment);/) {
            print cls, name, sig
        }
    }' > "$work/methods"

while read -r cls method sig; do
    if ! grep -Fxq "L$cls; $method $sig" "$work/methods"; then
        echo "Settings is missing: $cls.$method $sig" >&2
        exit 1
    fi
done <<'CONTRACT'
com/android/settings/bluetooth/BluetoothDeviceDetailsFragment onViewCreated (Landroid/view/View;Landroid/os/Bundle;)V
androidx/fragment/app/Fragment getArguments ()Landroid/os/Bundle;
androidx/preference/PreferenceFragmentCompat getPreferenceScreen ()Landroidx/preference/PreferenceScreen;
androidx/preference/PreferenceCategory <init> (Landroid/content/Context;)V
com/android/settingslib/widget/LayoutPreference <init> (Landroid/content/Context;Landroid/view/View;)V
androidx/preference/Preference setKey (Ljava/lang/String;)V
androidx/preference/Preference setTitle (Ljava/lang/CharSequence;)V
androidx/preference/Preference setSelectable (Z)V
androidx/preference/Preference getIntent ()Landroid/content/Intent;
androidx/preference/Preference setOrder (I)V
androidx/preference/Preference getOrder ()I
androidx/preference/Preference getContext ()Landroid/content/Context;
androidx/preference/Preference getParent ()Landroidx/preference/PreferenceGroup;
androidx/preference/Preference isVisible ()Z
androidx/preference/Preference setVisible (Z)V
androidx/preference/PreferenceGroup findPreference (Ljava/lang/CharSequence;)Landroidx/preference/Preference;
androidx/preference/PreferenceGroup addPreference (Landroidx/preference/Preference;)Z
androidx/preference/PreferenceGroup removePreference (Landroidx/preference/Preference;)Z
androidx/preference/PreferenceGroup getPreferenceCount ()I
androidx/preference/PreferenceGroup getPreference (I)Landroidx/preference/Preference;
com/google/android/material/button/MaterialButtonToggleGroup check (I)V
com/google/android/material/button/MaterialButtonToggleGroup clearChecked ()V
com/google/android/material/button/MaterialButton setIcon (Landroid/graphics/drawable/Drawable;)V
com/google/android/material/slider/Slider setValue (F)V
com/google/android/material/slider/Slider getValue ()F
com/google/android/material/slider/Slider setValueFrom (F)V
com/google/android/material/slider/Slider setValueTo (F)V
com/google/android/material/slider/Slider setStepSize (F)V
com/google/android/material/slider/Slider setTickVisible (Z)V
com/google/android/material/slider/Slider addOnChangeListener (Lcom/google/android/material/slider/BaseOnChangeListener;)V
com/google/android/material/slider/Slider addOnSliderTouchListener (Lcom/google/android/material/slider/BaseOnSliderTouchListener;)V
com/google/android/material/slider/BaseOnChangeListener onValueChange (Ljava/lang/Object;FZ)V
com/google/android/material/slider/BaseOnSliderTouchListener onStartTrackingTouch (Ljava/lang/Object;)V
com/google/android/material/slider/BaseOnSliderTouchListener onStopTrackingTouch (Ljava/lang/Object;)V
com/android/settings/bluetooth/AdvancedBluetoothDetailsHeaderController loadIcon (ILjava/lang/String;Ljava/util/function/Consumer;)V
CONTRACT

# Validate resource names looked up in Settings, not module resources. These names
# are intentionally checked on the Pixel reference even where an OEM fallback exists.
"$bt/aapt2" dump resources "$apk" | awk '$1 == "resource" { print $3 }' > "$work/resources"
for name in layout/settingslib_expressive_preference_segmentedbutton id/button_group \
    id/button_{1,2,3,4}_text layout/settingslib_expressive_layout_slider id/slider \
    layout/preference_widget_switch_compat; do
    grep -Fxq "$name" "$work/resources" || { echo "Settings is missing: $name" >&2; exit 1; }
done
echo "Settings details, inline Material controls and artwork contracts verified: $apk"
