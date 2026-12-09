/*
 * Copyright (C) 2020 The Android Open Source Project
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

package com.google.android.connecteddevice.notificationmsg.common;

import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.Icon;
import androidx.annotation.Nullable;
import androidx.core.graphics.drawable.RoundedBitmapDrawable;

/** Telecom utility methods. */
public class TelecomUtils {
  private TelecomUtils() {}

  /**
   * Create a {@link LetterTileDrawable} for the given initials.
   *
   * @param initials is the letters that will be drawn on the canvas. If it is null, then an avatar
   *     anonymous icon will be drawn
   * @param identifier will decide the color for the drawable. If null, a default color will be
   *     used.
   * @param avatarNumberOfLetters is how many letters are shown in the avatar.
   */
  public static LetterTileDrawable createLetterTile(
      @Nullable String initials,
      @Nullable String identifier,
      int defaultColor,
      int[] colors,
      int fontColor,
      Typeface typeface,
      Drawable defaultAvatar,
      float letterToTileRatio,
      int avatarNumberOfLetters) {
    return Utils.createLetterTileDrawable(
        initials,
        identifier,
        defaultColor,
        colors,
        fontColor,
        typeface,
        defaultAvatar,
        letterToTileRatio,
        avatarNumberOfLetters);
  }

  /**
   * Creates a Letter Tile Icon that will display the given initials. If the initials are null, then
   * an avatar anonymous icon will be drawn.
   */
  public static Icon createLetterTile(
      Context context,
      @Nullable String initials,
      String identifier,
      int avatarSize,
      float cornerRadiusPercent,
      int defaultColor,
      int[] colors,
      int fontColor,
      Typeface typeface,
      Drawable defaultAvatar,
      float letterToTileRatio,
      int avatarNumberOfLetters) {
    return Icon.createWithBitmap(
        Utils.createLetterTile(
            context,
            initials,
            identifier,
            avatarSize,
            cornerRadiusPercent,
            defaultColor,
            colors,
            fontColor,
            typeface,
            defaultAvatar,
            letterToTileRatio,
            avatarNumberOfLetters));
  }

  /** Creates an Icon based on the given roundedBitmapDrawable. */
  public static Icon createFromRoundedBitmapDrawable(
      RoundedBitmapDrawable roundedBitmapDrawable, int avatarSize, float cornerRadiusPercent) {
    return Icon.createWithBitmap(
        Utils.createFromRoundedBitmapDrawable(
            roundedBitmapDrawable, avatarSize, cornerRadiusPercent));
  }
}
