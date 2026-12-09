/*
 * Copyright (C) 2026 The Android Open Source Project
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

package com.google.android.companiondevicesupport;

import static android.os.Looper.getMainLooper;
import static com.google.common.truth.Truth.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.robolectric.Shadows.shadowOf;

import android.Manifest.permission;
import android.app.Application;
import android.bluetooth.BluetoothAdapter;
import android.content.Intent;
import android.os.Bundle;
import androidx.fragment.app.Fragment;
import android.view.View;
import android.widget.Button;
import android.widget.ProgressBar;
import androidx.arch.core.executor.testing.InstantTaskExecutorRule;
import androidx.lifecycle.MutableLiveData;
import androidx.lifecycle.ViewModel;
import androidx.lifecycle.ViewModelProvider;
import androidx.test.core.app.ApplicationProvider;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import com.google.android.connecteddevice.model.AssociatedDevice;
import com.google.android.connecteddevice.model.StartAssociationResponse;
import com.google.android.connecteddevice.ui.AssociatedDeviceDetails;
import com.google.android.connecteddevice.ui.AssociatedDeviceDetails.ConnectionState;
import com.google.android.connecteddevice.ui.AssociatedDeviceViewModel;
import com.google.android.connecteddevice.ui.AssociatedDeviceViewModel.AssociationState;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.android.controller.ActivityController;

@RunWith(AndroidJUnit4.class)
public final class AssociationBaseActivityTest {
  private static final String COMPANION_LANDING_FRAGMENT_TAG = "CompanionLandingFragment";
  private static final String PAIRING_CODE_FRAGMENT_TAG = "ConfirmPairingCodeFragment";

  @Rule
  public final InstantTaskExecutorRule instantTaskExecutorRule = new InstantTaskExecutorRule();

  private AssociatedDeviceViewModel mockViewModel;
  private MutableLiveData<AssociationState> associationState;
  private MutableLiveData<Integer> bluetoothState;
  private MutableLiveData<String> pairingCode;
  private MutableLiveData<List<AssociatedDeviceDetails>> associatedDevicesDetails;
  private MutableLiveData<AssociatedDevice> removedDevice;
  private MutableLiveData<Boolean> isServiceConnected;
  private MutableLiveData<String> advertisedCarName;
  private MutableLiveData<StartAssociationResponse> associationResponse;
  private ActivityController<TestSetupWizardAssociationActivity> activityController;

  @Before
  public void setUp() {
    Application application = ApplicationProvider.getApplicationContext();
    shadowOf(application)
        .grantPermissions(
            permission.BLUETOOTH_SCAN,
            permission.BLUETOOTH_ADVERTISE,
            permission.BLUETOOTH_CONNECT,
            permission.ACCESS_FINE_LOCATION);
    BluetoothAdapter adapter = BluetoothAdapter.getDefaultAdapter();
    if (adapter != null) {
      shadowOf(adapter).setEnabled(true);
    }

    mockViewModel = mock(AssociatedDeviceViewModel.class);
    associationState = new MutableLiveData<>(AssociationState.NONE);
    bluetoothState = new MutableLiveData<>(BluetoothAdapter.STATE_ON);
    pairingCode = new MutableLiveData<>(null);
    associatedDevicesDetails = new MutableLiveData<>(new ArrayList<>());
    removedDevice = new MutableLiveData<>(null);
    isServiceConnected = new MutableLiveData<>(false);
    advertisedCarName = new MutableLiveData<>("TestCar");
    associationResponse = new MutableLiveData<>(null);

    when(mockViewModel.getAssociationState()).thenReturn(associationState);
    when(mockViewModel.getBluetoothState()).thenReturn(bluetoothState);
    when(mockViewModel.getPairingCode()).thenReturn(pairingCode);
    when(mockViewModel.getAssociatedDevicesDetails()).thenReturn(associatedDevicesDetails);
    when(mockViewModel.getRemovedDevice()).thenReturn(removedDevice);
    when(mockViewModel.isServiceConnected()).thenReturn(isServiceConnected);
    when(mockViewModel.getAdvertisedCarName()).thenReturn(advertisedCarName);
    when(mockViewModel.getAssociationResponse()).thenReturn(associationResponse);

    TestSetupWizardAssociationActivity.testViewModelFactory =
        new ViewModelProvider.Factory() {
          @SuppressWarnings("unchecked")
          @Override
          public <T extends ViewModel> T create(Class<T> modelClass) {
            return (T) mockViewModel;
          }
        };
  }

  @After
  public void tearDown() {
    if (activityController != null) {
      activityController.destroy();
    }
    TestSetupWizardAssociationActivity.testViewModelFactory = null;
  }

  @Test
  public void suwSetupProfile_emptyDeviceList_showsLoadingScreenAndStartsAssociation() {
    TestSetupWizardAssociationActivity activity =
        launchActivity(/* isSetupProfileAssociation= */ true);

    isServiceConnected.setValue(true);
    shadowOf(getMainLooper()).idle();

    ProgressBar progressBar = activity.findViewById(R.id.progress_bar);
    Button primaryButton = activity.findViewById(R.id.primary_toolbar_button);

    assertThat(progressBar.getVisibility()).isEqualTo(View.VISIBLE);
    assertThat(primaryButton.getVisibility()).isEqualTo(View.VISIBLE);
    assertThat(primaryButton.getText().toString()).isEqualTo(activity.getString(R.string.skip));
    assertThat(activity.getSupportFragmentManager().findFragmentById(R.id.fragment_container))
        .isNull();
    assertThat(
            activity.getSupportFragmentManager().findFragmentByTag(COMPANION_LANDING_FRAGMENT_TAG))
        .isNull();
    verify(mockViewModel).startAssociation();
  }

  @Test
  public void suwNonSetupProfile_emptyDeviceList_hidesProgressBarAndShowsLandingFragment() {
    TestSetupWizardAssociationActivity activity =
        launchActivity(/* isSetupProfileAssociation= */ false);

    isServiceConnected.setValue(true);
    shadowOf(getMainLooper()).idle();

    ProgressBar progressBar = activity.findViewById(R.id.progress_bar);
    assertThat(progressBar.getVisibility()).isNotEqualTo(View.VISIBLE);
    assertThat(
            activity.getSupportFragmentManager().findFragmentByTag(COMPANION_LANDING_FRAGMENT_TAG))
        .isInstanceOf(CompanionQrCodeLandingFragment.class);
    verify(mockViewModel, never()).startAssociation();
  }

  @Test
  public void associationStateStarting_keepsProgressBarVisibleAndHidesLandingFragment() {
    TestSetupWizardAssociationActivity activity =
        launchActivity(/* isSetupProfileAssociation= */ true);

    isServiceConnected.setValue(true);
    associationState.setValue(AssociationState.STARTING);
    shadowOf(getMainLooper()).idle();

    ProgressBar progressBar = activity.findViewById(R.id.progress_bar);
    assertThat(progressBar.getVisibility()).isEqualTo(View.VISIBLE);
    assertThat(
            activity.getSupportFragmentManager().findFragmentByTag(COMPANION_LANDING_FRAGMENT_TAG))
        .isNull();
  }

  @Test
  public void associationStateStarted_showsLandingFragmentAndHidesProgressBar() {
    TestSetupWizardAssociationActivity activity =
        launchActivity(/* isSetupProfileAssociation= */ true);

    isServiceConnected.setValue(true);
    associationState.setValue(AssociationState.STARTING);
    shadowOf(getMainLooper()).idle();

    associationState.setValue(AssociationState.STARTED);
    shadowOf(getMainLooper()).idle();

    ProgressBar progressBar = activity.findViewById(R.id.progress_bar);
    assertThat(progressBar.getVisibility()).isNotEqualTo(View.VISIBLE);
    assertThat(
            activity.getSupportFragmentManager().findFragmentByTag(COMPANION_LANDING_FRAGMENT_TAG))
        .isInstanceOf(CompanionQrCodeLandingFragment.class);
    verify(mockViewModel, times(1)).startAssociation();
  }

  @Test
  public void associationStateStarted_whenLandingFragmentAlreadyShown_doesNotReplaceFragment() {
    TestSetupWizardAssociationActivity activity =
        launchActivity(/* isSetupProfileAssociation= */ true);

    isServiceConnected.setValue(true);
    associationState.setValue(AssociationState.STARTED);
    shadowOf(getMainLooper()).idle();

    Fragment initialFragment =
        activity.getSupportFragmentManager().findFragmentByTag(COMPANION_LANDING_FRAGMENT_TAG);
    assertThat(initialFragment).isInstanceOf(CompanionQrCodeLandingFragment.class);

    associationState.setValue(AssociationState.STARTED);
    shadowOf(getMainLooper()).idle();

    Fragment currentFragment =
        activity.getSupportFragmentManager().findFragmentByTag(COMPANION_LANDING_FRAGMENT_TAG);
    assertThat(currentFragment).isSameInstanceAs(initialFragment);
  }

  @Test
  public void associationStateStarted_withPairingCodeSet_keepsConfirmPairingCodeFragment() {
    TestSetupWizardAssociationActivity activity =
        launchActivity(/* isSetupProfileAssociation= */ true);

    isServiceConnected.setValue(true);
    associationState.setValue(AssociationState.STARTED);
    shadowOf(getMainLooper()).idle();

    pairingCode.setValue("123456");
    shadowOf(getMainLooper()).idle();

    Fragment pairingFragment =
        activity.getSupportFragmentManager().findFragmentByTag(PAIRING_CODE_FRAGMENT_TAG);
    assertThat(pairingFragment).isInstanceOf(ConfirmPairingCodeFragment.class);

    associationState.setValue(AssociationState.STARTED);
    shadowOf(getMainLooper()).idle();

    Button primaryButton = activity.findViewById(R.id.primary_toolbar_button);
    Button secondaryButton = activity.findViewById(R.id.secondary_toolbar_button);
    assertThat(activity.getSupportFragmentManager().findFragmentById(R.id.fragment_container))
        .isSameInstanceAs(pairingFragment);
    assertThat(
            activity.getSupportFragmentManager().findFragmentByTag(COMPANION_LANDING_FRAGMENT_TAG))
        .isNull();
    assertThat(primaryButton.getVisibility()).isEqualTo(View.VISIBLE);
    assertThat(primaryButton.getText().toString()).isEqualTo(activity.getString(R.string.confirm));
    assertThat(secondaryButton.getVisibility()).isEqualTo(View.VISIBLE);
    assertThat(secondaryButton.getText().toString()).isEqualTo(activity.getString(R.string.retry));
  }

  @Test
  public void associationStateStarted_whenConfirmPairingCodeShown_doesNotOverwriteFragment() {
    TestSetupWizardAssociationActivity activity =
        launchActivity(/* isSetupProfileAssociation= */ true);

    ConfirmPairingCodeFragment pairingFragment =
        ConfirmPairingCodeFragment.newInstance(/* isStartedForSuw= */ true, "654321");
    activity
        .getSupportFragmentManager()
        .beginTransaction()
        .replace(R.id.fragment_container, pairingFragment, PAIRING_CODE_FRAGMENT_TAG)
        .commitNow();

    associationState.setValue(AssociationState.STARTED);
    shadowOf(getMainLooper()).idle();

    assertThat(activity.getSupportFragmentManager().findFragmentById(R.id.fragment_container))
        .isSameInstanceAs(pairingFragment);
    assertThat(
            activity.getSupportFragmentManager().findFragmentByTag(COMPANION_LANDING_FRAGMENT_TAG))
        .isNull();
  }

  @Test
  public void suwSetupProfile_completedBeforeDeviceAdded_doesNotRestartAssociation() {
    TestSetupWizardAssociationActivity activity =
        launchActivity(/* isSetupProfileAssociation= */ true);

    isServiceConnected.setValue(true);
    associationState.setValue(AssociationState.STARTING);
    associationState.setValue(AssociationState.STARTED);
    shadowOf(getMainLooper()).idle();
    Fragment landingFragment =
        activity.getSupportFragmentManager().findFragmentByTag(COMPANION_LANDING_FRAGMENT_TAG);
    assertThat(landingFragment).isInstanceOf(CompanionQrCodeLandingFragment.class);
    verify(mockViewModel, times(1)).startAssociation();

    // Association completes before onAssociatedDeviceAdded populates associatedDevicesDetails.
    associationState.setValue(AssociationState.COMPLETED);
    shadowOf(getMainLooper()).idle();

    verify(mockViewModel, never()).resetAssociationState();

    // Subsequent empty device-list updates (even if state resets to NONE) or direct start requests
    // must not wipe the UI or restart association in this SUW setup profile session.
    associationState.setValue(AssociationState.NONE);
    associatedDevicesDetails.setValue(new ArrayList<>());
    activity.startAssociation();
    shadowOf(getMainLooper()).idle();

    assertThat(activity.getSupportFragmentManager().findFragmentById(R.id.fragment_container))
        .isSameInstanceAs(landingFragment);
    verify(mockViewModel, times(1)).startAssociation();
  }

  @Test
  public void suwSetupProfile_completedAfterDeviceAdded_resetsAssociationState() {
    TestSetupWizardAssociationActivity activity =
        launchActivity(/* isSetupProfileAssociation= */ true);

    isServiceConnected.setValue(true);
    AssociatedDevice device =
        new AssociatedDevice(
            "test_device_id",
            "test_address",
            "TestPhone",
            /* isConnectionEnabled= */ true);
    associatedDevicesDetails.setValue(
        Collections.singletonList(new AssociatedDeviceDetails(device, ConnectionState.CONNECTED)));
    shadowOf(getMainLooper()).idle();

    associationState.setValue(AssociationState.COMPLETED);
    shadowOf(getMainLooper()).idle();

    assertThat(
            activity.getSupportFragmentManager().findFragmentByTag(COMPANION_LANDING_FRAGMENT_TAG))
        .isNull();
    verify(mockViewModel, times(1)).resetAssociationState();
  }

  @Test
  public void suwNonSetupProfile_completedBeforeDeviceAdded_doesNotResetState() {
    TestSetupWizardAssociationActivity activity =
        launchActivity(/* isSetupProfileAssociation= */ false);

    isServiceConnected.setValue(true);
    associationState.setValue(AssociationState.COMPLETED);
    associatedDevicesDetails.setValue(new ArrayList<>());
    shadowOf(getMainLooper()).idle();

    assertThat(activity.isFinishing()).isFalse();
    verify(mockViewModel, never()).resetAssociationState();
    verify(mockViewModel, never()).startAssociation();
  }

  private TestSetupWizardAssociationActivity launchActivity(boolean isSetupProfileAssociation) {
    Intent intent =
        new Intent(
            ApplicationProvider.getApplicationContext(), TestSetupWizardAssociationActivity.class);
    intent.putExtra("is_setup_profile_association", isSetupProfileAssociation);
    activityController =
        Robolectric.buildActivity(TestSetupWizardAssociationActivity.class, intent);
    return activityController.setup().get();
  }

  /** Subclass of {@link SetupWizardAssociationActivity} that injects a test ViewModel factory. */
  public static final class TestSetupWizardAssociationActivity
      extends SetupWizardAssociationActivity {
    static ViewModelProvider.Factory testViewModelFactory;

    @Override
    public void onCreate(Bundle savedInstanceState) {
      setTheme(R.style.Theme_CompanionDevice_Car_SetupWizard_NoActionBar);
      super.onCreate(savedInstanceState);
    }

    @Override
    ViewModelProvider.Factory createViewModelFactory() {
      return testViewModelFactory;
    }
  }
}
