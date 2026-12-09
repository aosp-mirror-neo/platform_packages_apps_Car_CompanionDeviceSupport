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
package com.google.android.connecteddevice.api

import androidx.annotation.VisibleForTesting
import java.util.concurrent.atomic.AtomicInteger

/** A generator of unique IDs for queries. */
internal class QueryIdGenerator private constructor(private val messageId: AtomicInteger) {
  constructor() : this(AtomicInteger(0))

  @VisibleForTesting constructor(initialId: Int) : this(AtomicInteger(initialId))

  /** Returns the next unique query ID, wrapping back to 0 upon reaching [Int.MAX_VALUE]. */
  fun next(): Int {
    val current = messageId.getAndIncrement()
    messageId.compareAndSet(Int.MAX_VALUE, 0)
    return current
  }
}
