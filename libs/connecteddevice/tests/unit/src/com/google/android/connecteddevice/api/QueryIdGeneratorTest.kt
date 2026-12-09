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

import com.google.common.truth.Truth.assertThat
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

@RunWith(JUnit4::class)
class QueryIdGeneratorTest {

  @Test
  fun next_startsAtZeroAndIncrementsSequentially() {
    val generator = QueryIdGenerator()

    assertThat(generator.next()).isEqualTo(0)
    assertThat(generator.next()).isEqualTo(1)
    assertThat(generator.next()).isEqualTo(2)
  }

  @Test
  fun next_wrapsAroundAtMaxValue() {
    val generator = QueryIdGenerator(initialId = Int.MAX_VALUE - 1)

    assertThat(generator.next()).isEqualTo(Int.MAX_VALUE - 1)
    assertThat(generator.next()).isEqualTo(0)
    assertThat(generator.next()).isEqualTo(1)
  }

  @Test
  fun next_concurrentCallsReturnUniqueIds() {
    val threadCount = 8
    val iterationsPerThread = 100
    val generator = QueryIdGenerator()
    val executor = Executors.newFixedThreadPool(threadCount)
    val startLatch = CountDownLatch(1)
    val doneLatch = CountDownLatch(threadCount)
    val generatedIds = ConcurrentHashMap.newKeySet<Int>()

    try {
      repeat(threadCount) {
        executor.execute {
          startLatch.await()
          try {
            repeat(iterationsPerThread) { generatedIds.add(generator.next()) }
          } finally {
            doneLatch.countDown()
          }
        }
      }
      startLatch.countDown()
      assertThat(doneLatch.await(5, TimeUnit.SECONDS)).isTrue()
      assertThat(generatedIds).hasSize(threadCount * iterationsPerThread)
    } finally {
      executor.shutdownNow()
    }
  }
}
