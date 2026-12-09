/*
 * Copyright (C) 2022 The Android Open Source Project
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

package com.google.android.connecteddevice.api.external;

/**
 * Listener for retrieving devices' ids associated with the current user.
 *
 * To maintain backward and forward compatibility, this class should not pass
 * customized parcelables. Instead please use supported primitive types
 * mentioned in the Android official doc.
 * See <a href="https://developer.android.com/guide/components/aidl">Android AIDL</a>
 *
 * Only make additive changes to maintain backward compatibility.
 * The added function needs to be assigned the transaction value noted below,
 * and the value needs to be appropriately incremented.
 *
 * Next transaction value: 1
 *
 * <p>See {@code third_party/java_src/android_libs/connecteddevice/java/com/google/android/connecteddevice/api/external/README.md}
 * for modification rules.
 */
oneway interface ISafeOnAssociatedDevicesRetrievedListener {
    /**
     * Triggered when the devices' ids associated with the current user are
     * retrieved.
     */
    void onAssociatedDevicesRetrieved(in List<String> deviceIds) = 0;
}
