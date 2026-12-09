/*
 * Copyright (C) 2021 The Android Open Source Project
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
package com.google.android.connecteddevice.connection

import android.os.ParcelUuid
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.android.companionprotos.DeviceMessageProto.Message
import com.google.android.companionprotos.OperationProto.OperationType
import com.google.android.companionprotos.PacketProto.Packet
import com.google.android.connecteddevice.connection.ProtocolStream.MessageReceivedListener
import com.google.android.connecteddevice.connection.ProtocolStream.ProtocolDisconnectListener
import com.google.android.connecteddevice.model.DeviceMessage
import com.google.android.connecteddevice.transport.ConnectChallenge
import com.google.android.connecteddevice.transport.ConnectionProtocol
import com.google.android.connecteddevice.transport.IDataSendCallback
import com.google.android.connecteddevice.transport.IDiscoveryCallback
import com.google.android.connecteddevice.transport.ProtocolDevice
import com.google.android.connecteddevice.util.ByteUtils
import com.google.common.truth.Truth
import com.google.common.truth.Truth.assertThat
import com.google.protobuf.ByteString
import java.util.UUID
import java.util.concurrent.ThreadLocalRandom
import kotlin.test.assertFailsWith
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito.spy
import org.mockito.Mockito.times
import org.mockito.Mockito.verify
import org.mockito.kotlin.any
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.never

private const val PROTOCOL_ID = "testDevice"
private const val MAX_WRITE_SIZE = 185

@RunWith(AndroidJUnit4::class)
class ProtocolStreamTest {

  private val protocol = spy(TestProtocol())

  private val stream = ProtocolStream(ProtocolDevice(protocol, PROTOCOL_ID))

  @Test
  fun sendMessage_smallMessageSendsSinglePacket() {
    val recipient = UUID.randomUUID()
    val message = ByteUtils.randomBytes(MAX_WRITE_SIZE / 2)
    stream.sendMessage(
      DeviceMessage.createOutgoingMessage(
        recipient,
        /* isMessageEncrypted= */ false,
        DeviceMessage.OperationType.CLIENT_MESSAGE,
        message,
      )
    )
    verify(protocol).sendData(eq(PROTOCOL_ID), any(), any())
  }

  @Test
  fun sendMessage_largeMessageSendsMultiplePackets() {
    val recipient = UUID.randomUUID()
    val message = ByteUtils.randomBytes(MAX_WRITE_SIZE + 1)
    stream.sendMessage(
      DeviceMessage.createOutgoingMessage(
        recipient,
        /* isMessageEncrypted= */ false,
        DeviceMessage.OperationType.CLIENT_MESSAGE,
        message,
      )
    )
    verify(protocol, times(2)).sendData(eq(PROTOCOL_ID), any(), any())
  }

  @Test
  fun sendMessage_serializesPayloadIntoPacket() {
    val recipient = UUID.randomUUID()
    val message = ByteUtils.randomBytes(MAX_WRITE_SIZE / 2)
    stream.sendMessage(
      DeviceMessage.createOutgoingMessage(
        recipient,
        /* isMessageEncrypted= */ false,
        DeviceMessage.OperationType.CLIENT_MESSAGE,
        message,
      )
    )
    argumentCaptor<ByteArray>().apply {
      verify(protocol).sendData(eq(PROTOCOL_ID), capture(), any())
      val packet = Packet.parseFrom(firstValue)
      val sentMessage = Message.parseFrom(packet.payload.toByteArray()).payload.toByteArray()
      assertThat(message).isEqualTo(sentMessage)
    }
  }

  @Test
  fun requestDisconnect_sendsDisconnectMessage() {
    val expected = Message.newBuilder().setOperation(OperationType.DISCONNECT).build()
    stream.requestDisconnect()

    argumentCaptor<ByteArray>().apply {
      verify(protocol).sendData(eq(PROTOCOL_ID), capture(), any())
      val packet = Packet.parseFrom(firstValue)
      val sentMessage = Message.parseFrom(packet.payload.toByteArray())
      assertThat(sentMessage).isEqualTo(expected)
    }
  }

  @Test
  fun protocolDisconnect_preventsFutureMessagesFromBeingSent() {
    protocol.disconnectDevice(PROTOCOL_ID)
    val recipient = UUID.randomUUID()
    val message = ByteUtils.randomBytes(MAX_WRITE_SIZE / 2)
    stream.sendMessage(
      DeviceMessage.createOutgoingMessage(
        recipient,
        /* isMessageEncrypted= */ false,
        DeviceMessage.OperationType.CLIENT_MESSAGE,
        message,
      )
    )
    verify(protocol, never()).sendData(eq(PROTOCOL_ID), any(), any())
  }

  @Test
  fun protocolDisconnect_invokesProtocolDisconnectListener() {
    val listener: ProtocolDisconnectListener = mock()
    stream.protocolDisconnectListener = listener
    protocol.disconnectDevice(PROTOCOL_ID)
    verify(listener).onProtocolDisconnected()
  }

  @Test
  fun protocolOnDataFailedToSend_disconnectsProtocol() {
    val failingProtocol = spy(FailingSendProtocol())
    val failingStream = ProtocolStream(ProtocolDevice(failingProtocol, PROTOCOL_ID))
    val recipient = UUID.randomUUID()
    val message = ByteUtils.randomBytes(MAX_WRITE_SIZE / 2)
    failingStream.sendMessage(
      DeviceMessage.createOutgoingMessage(
        recipient,
        /* isMessageEncrypted= */ false,
        DeviceMessage.OperationType.CLIENT_MESSAGE,
        message,
      )
    )
    verify(failingProtocol).disconnectDevice(PROTOCOL_ID)
  }

  @Test
  fun onMessageReceived_invokedWithSinglePacketMessage() {
    val listener: MessageReceivedListener = mock()
    stream.messageReceivedListener = listener
    val message = ByteUtils.randomBytes(MAX_WRITE_SIZE / 2)
    val packets = createPackets(message)

    packets.forEach { protocol.receiveData(it.toByteArray()) }
    val captor = argumentCaptor<DeviceMessage>()
    verify(listener).onMessageReceived(captor.capture())

    val deviceMessage = captor.firstValue
    assertThat(message).isEqualTo(deviceMessage.message)
    assertThat(message.size).isEqualTo(deviceMessage.originalMessageSize)
  }

  @Test
  fun onMessageReceived_invokedWithMultiplePacketMessage() {
    val listener: MessageReceivedListener = mock()
    stream.messageReceivedListener = listener
    val message = ByteUtils.randomBytes(MAX_WRITE_SIZE + 1)
    val packets = createPackets(message)

    packets.forEach { protocol.receiveData(it.toByteArray()) }
    val captor = argumentCaptor<DeviceMessage>()
    verify(listener).onMessageReceived(captor.capture())

    val deviceMessage = captor.firstValue
    assertThat(message).isEqualTo(deviceMessage.message)
    assertThat(message.size).isEqualTo(deviceMessage.originalMessageSize)
  }

  @Test
  fun onMessageReceived_parallelMessagesSuccessful() {
    val listener: MessageReceivedListener = mock()
    stream.messageReceivedListener = listener
    val longMessage = ByteUtils.randomBytes((MAX_WRITE_SIZE * 2.5).toInt())
    val shortMessage = ByteUtils.randomBytes(MAX_WRITE_SIZE / 2)
    val longPackets = createPackets(longMessage)
    val shortPackets = createPackets(shortMessage)
    protocol.receiveData(longPackets.first().toByteArray())
    protocol.receiveData(shortPackets.first().toByteArray())
    val captor = argumentCaptor<DeviceMessage>()
    verify(listener).onMessageReceived(captor.capture())
    assertThat(shortMessage).isEqualTo(captor.firstValue.message)
  }

  @Test
  fun onDataReceived_duplicatePacketIsIgnored() {
    val listener: MessageReceivedListener = mock()
    stream.messageReceivedListener = listener
    val message = ByteUtils.randomBytes(MAX_WRITE_SIZE + 1)
    val packets = createPackets(message)
    protocol.receiveData(packets.first().toByteArray())
    packets.forEach { protocol.receiveData(it.toByteArray()) }
    val captor = argumentCaptor<DeviceMessage>()
    verify(listener).onMessageReceived(captor.capture())
    assertThat(message).isEqualTo(captor.firstValue.message)
  }

  @Test
  fun onDataReceived_packetBeforeExpectedRangeDisconnectsDevice() {
    val message = ByteUtils.randomBytes((MAX_WRITE_SIZE * 2.5).toInt())
    val packets = createPackets(message)
    protocol.receiveData(packets[0].toByteArray())
    protocol.receiveData(packets[1].toByteArray())
    protocol.receiveData(packets[0].toByteArray())
    verify(protocol).disconnectDevice(PROTOCOL_ID)
  }

  @Test
  fun onDataReceived_packetAfterExpectedRangeDisconnectsDevice() {
    val message = ByteUtils.randomBytes((MAX_WRITE_SIZE * 2.5).toInt())
    val packets = createPackets(message)
    protocol.receiveData(packets.first().toByteArray())
    protocol.receiveData(packets.last().toByteArray())
    verify(protocol).disconnectDevice(PROTOCOL_ID)
  }

  @Test
  fun init_invalidMaxPendingMessages_throwsIllegalArgumentException() {
    assertFailsWith<IllegalArgumentException> {
      ProtocolStream(ProtocolDevice(protocol, PROTOCOL_ID), maxPendingMessages = 0)
    }
  }

  @Test
  fun init_invalidMaxPendingMessageBytes_throwsIllegalArgumentException() {
    assertFailsWith<IllegalArgumentException> {
      ProtocolStream(ProtocolDevice(protocol, PROTOCOL_ID), maxPendingMessageBytes = 0)
    }
  }

  @Test
  fun onDataReceived_messageExceedingMaxPendingBytes_dropsAndRemovesPendingEntry() {
    val maxPending = 1
    val maxBytes = 32
    val limitedProtocol = spy(TestProtocol())
    val limitedStream =
      ProtocolStream(
        ProtocolDevice(limitedProtocol, PROTOCOL_ID),
        maxPendingMessages = maxPending,
        maxPendingMessageBytes = maxBytes,
      )
    val listener: MessageReceivedListener = mock()
    limitedStream.messageReceivedListener = listener

    val oversizedPackets =
      listOf(
        Packet.newBuilder()
          .setMessageId(1)
          .setPacketNumber(1)
          .setTotalPackets(3)
          .setPayload(ByteString.copyFrom(ByteArray(20)))
          .build(),
        Packet.newBuilder()
          .setMessageId(1)
          .setPacketNumber(2)
          .setTotalPackets(3)
          .setPayload(ByteString.copyFrom(ByteArray(15)))
          .build(),
        Packet.newBuilder()
          .setMessageId(1)
          .setPacketNumber(3)
          .setTotalPackets(3)
          .setPayload(ByteString.copyFrom(ByteArray(1)))
          .build(),
      )
    for (packet in oversizedPackets) {
      limitedProtocol.receiveData(packet.toByteArray())
    }
    verify(listener, never()).onMessageReceived(any())
    verify(limitedProtocol, never()).disconnectDevice(PROTOCOL_ID)

    // Removing the oversized message must have freed the slot for a valid message within maxBytes.
    val validPayload = ByteUtils.randomBytes(4)
    val validMessage =
      Message.newBuilder()
        .setPayload(ByteString.copyFrom(validPayload))
        .setOperation(OperationType.CLIENT_MESSAGE)
        .setOriginalSize(validPayload.size)
        .build()
        .toByteArray()
    val split = validMessage.size / 2
    val validPackets =
      listOf(
        Packet.newBuilder()
          .setMessageId(2)
          .setPacketNumber(1)
          .setTotalPackets(2)
          .setPayload(ByteString.copyFrom(validMessage, 0, split))
          .build(),
        Packet.newBuilder()
          .setMessageId(2)
          .setPacketNumber(2)
          .setTotalPackets(2)
          .setPayload(ByteString.copyFrom(validMessage, split, validMessage.size - split))
          .build(),
      )
    for (packet in validPackets) {
      limitedProtocol.receiveData(packet.toByteArray())
    }

    val captor = argumentCaptor<DeviceMessage>()
    verify(listener).onMessageReceived(captor.capture())
    assertThat(captor.firstValue.message).isEqualTo(validPayload)
  }

  @Test
  fun onDataReceived_singlePacketExceedingMaxPendingBytes_dropsWithoutDisconnecting() {
    val limitedProtocol = spy(TestProtocol())
    val limitedStream =
      ProtocolStream(ProtocolDevice(limitedProtocol, PROTOCOL_ID), maxPendingMessageBytes = 4)
    val listener: MessageReceivedListener = mock()
    limitedStream.messageReceivedListener = listener

    val oversizedPacket =
      Packet.newBuilder()
        .setMessageId(1)
        .setPacketNumber(1)
        .setTotalPackets(1)
        .setPayload(ByteString.copyFrom(ByteArray(5)))
        .build()
    limitedProtocol.receiveData(oversizedPacket.toByteArray())

    verify(listener, never()).onMessageReceived(any())
    verify(limitedProtocol, never()).disconnectDevice(PROTOCOL_ID)
  }

  @Test
  fun onDataReceived_tooManyPendingMessages_dropsExcessWithoutDisconnecting() {
    val maxPending = 3
    val limitedProtocol = spy(TestProtocol())
    val limitedStream =
      ProtocolStream(ProtocolDevice(limitedProtocol, PROTOCOL_ID), maxPendingMessages = maxPending)
    val listener: MessageReceivedListener = mock()
    limitedStream.messageReceivedListener = listener

    val pendingPayload = ByteUtils.randomBytes(MAX_WRITE_SIZE + 1)
    val pendingPacketsList = (0 until maxPending).map { id -> createPackets(pendingPayload, id) }
    for (packets in pendingPacketsList) {
      limitedProtocol.receiveData(packets.first().toByteArray())
    }

    // 4th concurrent message exceeds the limit of 3 and is dropped without disconnecting.
    val excessPayload = ByteUtils.randomBytes(MAX_WRITE_SIZE + 1)
    val excessPackets = createPackets(excessPayload, messageId = maxPending)
    for (packet in excessPackets) {
      limitedProtocol.receiveData(packet.toByteArray())
    }

    verify(limitedProtocol, never()).disconnectDevice(PROTOCOL_ID)
    verify(listener, never()).onMessageReceived(any())

    // Existing pending messages should still complete normally.
    for (packet in pendingPacketsList.first().drop(1)) {
      limitedProtocol.receiveData(packet.toByteArray())
    }
    val captor = argumentCaptor<DeviceMessage>()
    verify(listener).onMessageReceived(captor.capture())
    assertThat(captor.firstValue.message).isEqualTo(pendingPayload)
    verify(limitedProtocol, never()).disconnectDevice(PROTOCOL_ID)
  }

  @Test
  fun onDataReceived_pendingMessageCompleted_freesSlotForNewMessage() {
    val maxPending = 3
    val limitedProtocol = spy(TestProtocol())
    val limitedStream =
      ProtocolStream(ProtocolDevice(limitedProtocol, PROTOCOL_ID), maxPendingMessages = maxPending)
    val listener: MessageReceivedListener = mock()
    limitedStream.messageReceivedListener = listener

    val pendingPayload = ByteUtils.randomBytes(MAX_WRITE_SIZE + 1)
    val pendingPacketsList = (0 until maxPending).map { id -> createPackets(pendingPayload, id) }
    for (packets in pendingPacketsList) {
      limitedProtocol.receiveData(packets.first().toByteArray())
    }

    // Multi-packet message while at capacity should be dropped.
    val droppedPayload = ByteUtils.randomBytes(MAX_WRITE_SIZE + 1)
    for (packet in createPackets(droppedPayload, messageId = maxPending)) {
      limitedProtocol.receiveData(packet.toByteArray())
    }
    verify(listener, never()).onMessageReceived(any())

    // Completing one pending message frees a slot for a subsequent multi-packet message.
    for (packet in pendingPacketsList.first().drop(1)) {
      limitedProtocol.receiveData(packet.toByteArray())
    }
    val nextPayload = ByteUtils.randomBytes(MAX_WRITE_SIZE + 1)
    for (packet in createPackets(nextPayload, messageId = maxPending + 1)) {
      limitedProtocol.receiveData(packet.toByteArray())
    }

    val captor = argumentCaptor<DeviceMessage>()
    verify(listener, times(2)).onMessageReceived(captor.capture())
    assertThat(captor.firstValue.message).isEqualTo(pendingPayload)
    assertThat(captor.secondValue.message).isEqualTo(nextPayload)
  }

  @Test
  fun onDataReceived_singlePacketMessageAtCapacity_completesNormally() {
    val maxPending = 3
    val limitedProtocol = spy(TestProtocol())
    val limitedStream =
      ProtocolStream(ProtocolDevice(limitedProtocol, PROTOCOL_ID), maxPendingMessages = maxPending)
    val listener: MessageReceivedListener = mock()
    limitedStream.messageReceivedListener = listener

    val pendingPayload = ByteUtils.randomBytes(MAX_WRITE_SIZE + 1)
    for (id in 0 until maxPending) {
      limitedProtocol.receiveData(createPackets(pendingPayload, id).first().toByteArray())
    }

    val singlePacketPayload = ByteUtils.randomBytes(MAX_WRITE_SIZE / 2)
    val singlePacket = createPackets(singlePacketPayload, messageId = maxPending).single()
    limitedProtocol.receiveData(singlePacket.toByteArray())

    val captor = argumentCaptor<DeviceMessage>()
    verify(listener).onMessageReceived(captor.capture())
    assertThat(captor.firstValue.message).isEqualTo(singlePacketPayload)
    verify(limitedProtocol, never()).disconnectDevice(PROTOCOL_ID)
  }

  @Test
  fun onDataReceived_invalidPacketBounds_dropsPacketsWithoutConsumingSlots() {
    val maxPending = 2
    val limitedProtocol = spy(TestProtocol())
    val limitedStream =
      ProtocolStream(ProtocolDevice(limitedProtocol, PROTOCOL_ID), maxPendingMessages = maxPending)
    val listener: MessageReceivedListener = mock()
    limitedStream.messageReceivedListener = listener

    val invalidPackets =
      listOf(
        Packet.newBuilder().setMessageId(0).setPacketNumber(1).setTotalPackets(0).build(),
        Packet.newBuilder().setMessageId(1).setPacketNumber(1).setTotalPackets(-1).build(),
        Packet.newBuilder().setMessageId(2).setPacketNumber(0).setTotalPackets(2).build(),
        Packet.newBuilder().setMessageId(3).setPacketNumber(3).setTotalPackets(2).build(),
        Packet.newBuilder().setMessageId(4).setPacketNumber(2).setTotalPackets(3).build(),
      )
    for (packet in invalidPackets) {
      limitedProtocol.receiveData(packet.toByteArray())
    }
    verify(listener, never()).onMessageReceived(any())
    verify(limitedProtocol, never()).disconnectDevice(PROTOCOL_ID)

    // Invalid packets must not have consumed any pending slots.
    val validPayload = ByteUtils.randomBytes(MAX_WRITE_SIZE + 1)
    for (id in 10 until 10 + maxPending) {
      for (packet in createPackets(validPayload, id)) {
        limitedProtocol.receiveData(packet.toByteArray())
      }
    }
    verify(listener, times(maxPending)).onMessageReceived(any())
  }

  @Test
  fun onDataReceived_mismatchedTotalPacketsMidMessage_dropsPacketAndPreservesPendingMessage() {
    val listener: MessageReceivedListener = mock()
    stream.messageReceivedListener = listener
    val message = ByteUtils.randomBytes(MAX_WRITE_SIZE + 1)
    val packets = createPackets(message, messageId = 42)
    protocol.receiveData(packets.first().toByteArray())

    val mismatchedSecondPacket =
      packets[1].toBuilder().setTotalPackets(packets[1].totalPackets + 1).build()
    protocol.receiveData(mismatchedSecondPacket.toByteArray())
    verify(listener, never()).onMessageReceived(any())
    verify(protocol, never()).disconnectDevice(PROTOCOL_ID)

    for (packet in packets.drop(1)) {
      protocol.receiveData(packet.toByteArray())
    }
    val captor = argumentCaptor<DeviceMessage>()
    verify(listener).onMessageReceived(captor.capture())
    assertThat(captor.firstValue.message).isEqualTo(message)
  }

  private fun createPackets(
    data: ByteArray,
    messageId: Int = ThreadLocalRandom.current().nextInt(),
  ): List<Packet> {
    return try {
      val message =
        Message.newBuilder()
          .setPayload(ByteString.copyFrom(data))
          .setOperation(OperationType.CLIENT_MESSAGE)
          .setOriginalSize(data.size)
          .build()
      PacketFactory.makePackets(
        message.toByteArray(),
        messageId,
        MAX_WRITE_SIZE,
      )
    } catch (e: Exception) {
      Truth.assertWithMessage("Uncaught exception while making packets.").fail()
      ArrayList()
    }
  }

  open class TestProtocol : ConnectionProtocol() {
    override fun isDeviceVerificationRequired() = false

    fun receiveData(data: ByteArray) {
      dataReceivedListeners[PROTOCOL_ID]?.invoke { it.onDataReceived(PROTOCOL_ID, data) }
    }

    override fun startAssociationDiscovery(
      name: String,
      identifier: ParcelUuid,
      callback: IDiscoveryCallback,
    ) {}

    override fun startConnectionDiscovery(
      id: ParcelUuid,
      challenge: ConnectChallenge,
      callback: IDiscoveryCallback,
    ) {}

    override fun stopAssociationDiscovery() {}

    override fun stopConnectionDiscovery(id: ParcelUuid) {}

    override fun sendData(protocolId: String, data: ByteArray, callback: IDataSendCallback?) {
      callback?.onDataSentSuccessfully()
    }

    override fun disconnectDevice(protocolId: String) {
      deviceDisconnectedListeners[protocolId]?.invoke { it.onDeviceDisconnected(protocolId) }
    }

    override fun reset() {}

    override fun getMaxWriteSize(protocolId: String): Int {
      return MAX_WRITE_SIZE
    }
  }

  open class FailingSendProtocol : ConnectionProtocol() {
    override fun isDeviceVerificationRequired() = false

    override fun startAssociationDiscovery(
      name: String,
      identifier: ParcelUuid,
      callback: IDiscoveryCallback,
    ) {}

    override fun startConnectionDiscovery(
      id: ParcelUuid,
      challenge: ConnectChallenge,
      callback: IDiscoveryCallback,
    ) {}

    override fun stopAssociationDiscovery() {}

    override fun stopConnectionDiscovery(id: ParcelUuid) {}

    override fun sendData(protocolId: String, data: ByteArray, callback: IDataSendCallback?) {
      callback?.onDataFailedToSend()
    }

    override fun disconnectDevice(protocolId: String) {}

    override fun reset() {}

    override fun getMaxWriteSize(protocolId: String): Int {
      return MAX_WRITE_SIZE
    }
  }
}
