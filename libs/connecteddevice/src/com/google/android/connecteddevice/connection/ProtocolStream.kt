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

import androidx.annotation.VisibleForTesting
import com.google.android.companionprotos.DeviceMessageProto
import com.google.android.companionprotos.OperationProto.OperationType
import com.google.android.companionprotos.PacketProto.Packet
import com.google.android.connecteddevice.model.DeviceMessage
import com.google.android.connecteddevice.transport.IDataReceivedListener
import com.google.android.connecteddevice.transport.IDataSendCallback
import com.google.android.connecteddevice.transport.IDeviceDisconnectedListener
import com.google.android.connecteddevice.transport.IDeviceMaxDataSizeChangedListener
import com.google.android.connecteddevice.transport.ProtocolDevice
import com.google.android.connecteddevice.util.ByteUtils
import com.google.android.connecteddevice.util.EventLog.onMessageFullyReceived
import com.google.android.connecteddevice.util.EventLog.onMessageStarted
import com.google.android.connecteddevice.util.SafeLog.logd
import com.google.android.connecteddevice.util.SafeLog.loge
import com.google.android.connecteddevice.util.SafeLog.logw
import com.google.protobuf.ByteString
import com.google.protobuf.ExtensionRegistryLite
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.ArrayDeque
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/** Data stream for a specified [device]. */
open class ProtocolStream
@VisibleForTesting
internal constructor(
  private val device: ProtocolDevice,
  private val maxPendingMessages: Int = DEFAULT_MAX_PENDING_MESSAGES,
  private val maxPendingMessageBytes: Int = DEFAULT_MAX_PENDING_MESSAGE_BYTES,
) {
  constructor(device: ProtocolDevice) :
    this(device, DEFAULT_MAX_PENDING_MESSAGES, DEFAULT_MAX_PENDING_MESSAGE_BYTES)

  /** Listener which will be notified when there is new [DeviceMessage] received. */
  var messageReceivedListener: MessageReceivedListener? = null

  /**
   * Listener which will be notified when the underlying protocol is disconnected and this stream
   * can be discarded.
   */
  var protocolDisconnectListener: ProtocolDisconnectListener? = null

  private val packetQueue = ArrayDeque<Packet>()
  // messageId -> in-flight message reassembly state
  private val pendingMessages: MutableMap<Int, PendingMessage> = HashMap()
  private val messageIdGenerator = MessageIdGenerator()
  private val isSendingInProgress = AtomicBoolean(false)
  private val isConnected = AtomicBoolean(true)

  private var maxWriteSize: Int

  init {
    require(maxPendingMessages >= 1) {
      "maxPendingMessages must be at least 1, was $maxPendingMessages"
    }
    require(maxPendingMessageBytes >= 1) {
      "maxPendingMessageBytes must be at least 1, was $maxPendingMessageBytes"
    }
    logd(TAG, "Creating new ProtocolStream for protocol device ${device.protocolId}.")
    device.protocol.registerDataReceivedListener(
      device.protocolId,
      object : IDataReceivedListener.Stub() {
        override fun onDataReceived(protocolId: String, data: ByteArray) {
          onDataReceived(data)
        }
      },
    )
    device.protocol.registerDeviceDisconnectedListener(
      device.protocolId,
      object : IDeviceDisconnectedListener.Stub() {
        override fun onDeviceDisconnected(protocolId: String) {
          isConnected.set(false)
          protocolDisconnectListener?.onProtocolDisconnected()
        }
      },
    )
    device.protocol.registerDeviceMaxDataSizeChangedListener(
      device.protocolId,
      object : IDeviceMaxDataSizeChangedListener.Stub() {
        override fun onDeviceMaxDataSizeChanged(protocolId: String, maxBytes: Int) {
          maxWriteSize = maxBytes
        }
      },
    )
    maxWriteSize = device.protocol.getMaxWriteSize(device.protocolId)
  }

  /** Sends a message to request the mobile side to initiate a disconnection. */
  open fun requestDisconnect() {
    val message =
      DeviceMessageProto.Message.newBuilder().setOperation(OperationType.DISCONNECT).build()
    logd(TAG, "Requesting disconnection. ${message.toString()}")
    sendDeviceMessageProto(message)
  }

  /**
   * Sends the given [deviceMessage] to the stream.
   *
   * Note: This method will handle the chunking of messages based on the max write size.
   */
  open fun sendMessage(deviceMessage: DeviceMessage) {
    sendDeviceMessageProto(deviceMessage.toDeviceMessageProto())
  }

  private fun sendDeviceMessageProto(message: DeviceMessageProto.Message) {
    if (!isConnected.get()) {
      logw(TAG, "Unable to send message to disconnected device.")
      return
    }
    val rawBytes = message.toByteArray()
    val packets =
      try {
        PacketFactory.makePackets(rawBytes, messageIdGenerator.next(), maxWriteSize)
      } catch (e: PacketFactoryException) {
        loge(TAG, "Error while creating message packets.", e)
        return
      }
    packetQueue.addAll(packets)
    writeNextMessageInQueue()
  }

  private fun writeNextMessageInQueue() {
    if (packetQueue.isEmpty()) {
      logd(TAG, "There are no more packets to send.")
      return
    }
    val isLockAcquired = isSendingInProgress.compareAndSet(false, true)
    if (!isLockAcquired) {
      logd(TAG, "Unable to send a packet at this time.")
      return
    }
    val packet = packetQueue.remove()
    logd(
      TAG,
      "Writing packet ${packet.packetNumber} of ${packet.totalPackets} for ${packet.messageId}.",
    )
    send(packet.toByteArray())
  }

  private fun send(data: ByteArray) {
    if (!isConnected.get()) {
      logw(TAG, "Unable to send data to disconnected device.")
      return
    }
    logd(TAG, "Send data with callback.")
    device.protocol.sendData(
      device.protocolId,
      data,
      object : IDataSendCallback.Stub() {
        override fun onDataSentSuccessfully() {
          logd(TAG, "Data sent successfully. Sending next message in queue.")
          isSendingInProgress.set(false)
          writeNextMessageInQueue()
        }

        override fun onDataFailedToSend() {
          loge(TAG, "Data failed to send. Disconnecting.")
          device.protocol.disconnectDevice(device.protocolId)
        }
      },
    )
  }

  /** Process incoming data from stream. */
  @Synchronized // Guarantee order for byte streams
  private fun onDataReceived(data: ByteArray) {
    logd(TAG, "Received ${data.size} bytes.")
    val packet =
      try {
        Packet.parseFrom(data, ExtensionRegistryLite.getEmptyRegistry())
      } catch (e: IOException) {
        loge(TAG, "Can not parse packet from client. Disconnecting.", e)
        device.protocol.disconnectDevice(device.protocolId)
        return
      }
    processPacket(packet)
  }

  private fun processPacket(packet: Packet) {
    if (!hasValidBounds(packet)) {
      return
    }

    val existingMessage = pendingMessages[packet.messageId]
    if (existingMessage != null) {
      processPendingPacket(packet, existingMessage)
      return
    }

    processNewPacket(packet)
  }

  private fun hasValidBounds(packet: Packet): Boolean {
    if (packet.totalPackets >= 1 && packet.packetNumber in 1..packet.totalPackets) {
      return true
    }
    loge(
      TAG,
      "Received packet with invalid bounds (${packet.packetNumber}/${packet.totalPackets}) " +
        "for message ${packet.messageId}. Dropping packet.",
    )
    return false
  }

  private fun processPendingPacket(packet: Packet, pendingMessage: PendingMessage) {
    if (!shouldProcessPacket(packet, pendingMessage)) {
      return
    }
    if (
      exceedsMaxMessageBytes(
        packet.messageId,
        pendingMessage.messageStream.size(),
        packet.payload.size(),
      )
    ) {
      pendingMessages.remove(packet.messageId)
      return
    }
    if (!appendPayload(pendingMessage.messageStream, packet.payload)) {
      return
    }
    pendingMessage.lastPacketNumber = packet.packetNumber
    logParsedPacket(packet)
    if (packet.packetNumber != packet.totalPackets) {
      return
    }
    pendingMessages.remove(packet.messageId)
    receiveMessage(packet.messageId, pendingMessage.messageStream.toByteArray())
  }

  private fun processNewPacket(packet: Packet) {
    val messageId = packet.messageId
    if (packet.packetNumber != 1) {
      logw(
        TAG,
        "Received packet ${packet.packetNumber}/${packet.totalPackets} for unknown message " +
          "$messageId. Ignoring.",
      )
      return
    }

    if (packet.totalPackets == 1) {
      if (exceedsMaxMessageBytes(messageId, currentBytes = 0, packet.payload.size())) {
        return
      }
      logParsedPacket(packet)
      onMessageStarted(messageId)
      receiveMessage(messageId, packet.payload.toByteArray())
      return
    }

    if (pendingMessages.size >= maxPendingMessages) {
      loge(
        TAG,
        "Received packet for new message $messageId but $maxPendingMessages messages are " +
          "already pending reassembly. Dropping message.",
      )
      return
    }

    if (exceedsMaxMessageBytes(messageId, currentBytes = 0, packet.payload.size())) {
      return
    }

    val messageStream = ByteArrayOutputStream(packet.payload.size())
    if (!appendPayload(messageStream, packet.payload)) {
      return
    }
    pendingMessages[messageId] =
      PendingMessage(messageStream, lastPacketNumber = 1, totalPackets = packet.totalPackets)
    logParsedPacket(packet)
    onMessageStarted(messageId)
  }

  private fun exceedsMaxMessageBytes(
    messageId: Int,
    currentBytes: Int,
    incomingBytes: Int,
  ): Boolean {
    if (currentBytes.toLong() + incomingBytes <= maxPendingMessageBytes) {
      return false
    }
    loge(
      TAG,
      "Message $messageId exceeded max pending size ($maxPendingMessageBytes bytes). " +
        "Dropping message.",
    )
    return true
  }

  private fun logParsedPacket(packet: Packet) {
    logd(
      TAG,
      "Parsed packet ${packet.packetNumber} of ${packet.totalPackets} for message " +
        "${packet.messageId}. Writing ${packet.payload.size()}.",
    )
  }

  private fun appendPayload(messageStream: ByteArrayOutputStream, payload: ByteString): Boolean {
    try {
      payload.writeTo(messageStream)
      return true
    } catch (e: IOException) {
      loge(TAG, "Error writing packet to stream. Disconnecting.", e)
      device.protocol.disconnectDevice(device.protocolId)
      return false
    }
  }

  private fun shouldProcessPacket(packet: Packet, pendingMessage: PendingMessage): Boolean {
    val messageId = packet.messageId
    val packetNumber = packet.packetNumber
    if (packetNumber == pendingMessage.lastPacketNumber) {
      logw(
        TAG,
        "Received duplicate packet $packetNumber for message $messageId. Ignoring.",
      )
      return false
    }

    if (packetNumber != pendingMessage.lastPacketNumber + 1) {
      loge(TAG, "Received unexpected packet $packetNumber for message $messageId. Disconnecting.")
      device.protocol.disconnectDevice(device.protocolId)
      return false
    }

    if (packet.totalPackets != pendingMessage.totalPackets) {
      loge(
        TAG,
        "Received packet $packetNumber with totalPackets ${packet.totalPackets} for " +
          "message $messageId, expected ${pendingMessage.totalPackets}. Dropping.",
      )
      return false
    }

    return true
  }

  private fun receiveMessage(messageId: Int, messageBytes: ByteArray) {
    onMessageFullyReceived(messageId, messageBytes.size)
    logd(TAG, "Received complete device message $messageId of ${messageBytes.size} bytes.")
    val message =
      try {
        DeviceMessageProto.Message.parseFrom(messageBytes, ExtensionRegistryLite.getEmptyRegistry())
      } catch (e: IOException) {
        loge(TAG, "Cannot parse device message from client. Disconnecting.", e)
        device.protocol.disconnectDevice(device.protocolId)
        return
      }
    val deviceMessage =
      DeviceMessage.createIncomingMessage(
        ByteUtils.bytesToUUID(message.recipient.toByteArray()),
        message.isPayloadEncrypted,
        DeviceMessage.OperationType.fromValue(message.operation.number),
        message.payload.toByteArray(),
        message.originalSize,
      )
    messageReceivedListener?.onMessageReceived(deviceMessage)
  }

  /** A generator of unique IDs for messages. */
  private class MessageIdGenerator {
    private val messageId = AtomicInteger(0)

    fun next(): Int {
      val current = messageId.getAndIncrement()
      messageId.compareAndSet(Int.MAX_VALUE, 0)
      return current
    }
  }

  /** Listener to be invoked when a complete message is received from the client. */
  interface MessageReceivedListener {
    /**
     * Called when a complete message is received from the client.
     *
     * @param deviceMessage The message received from the client.
     */
    fun onMessageReceived(deviceMessage: DeviceMessage)
  }

  /** Listener to be invoked when the protocol disconnects and the stream should be discarded. */
  interface ProtocolDisconnectListener {
    /** Called when the underlying protocol has disconnected from the remote device. */
    fun onProtocolDisconnected()
  }

  private data class PendingMessage(
    val messageStream: ByteArrayOutputStream,
    var lastPacketNumber: Int,
    val totalPackets: Int,
  )

  companion object {
    private const val TAG = "ProtocolStream"
    private const val DEFAULT_MAX_PENDING_MESSAGES = 8

    /**
     * Default per-message reassembly byte cap (10 MiB), matching the upper bound for large
     * companion payloads in [MultiProtocolSecureChannel].
     */
    private const val DEFAULT_MAX_PENDING_MESSAGE_BYTES = 10 * 1024 * 1024

    /**
     * Converts this [DeviceMessage] to a [DeviceMessageProto.Message].
     *
     * Note: Once encryption is established, incoming non-encrypted messages will be dropped, so
     * [DeviceMessage.isMessageEncrypted] should be `true` for outgoing messages after encryption is
     * established.
     */
    fun DeviceMessage.toDeviceMessageProto(): DeviceMessageProto.Message {
      val builder =
        DeviceMessageProto.Message.newBuilder()
          .setOperation(
            OperationType.forNumber(this.operationType.value)
              ?: OperationType.OPERATION_TYPE_UNKNOWN
          )
          .setIsPayloadEncrypted(this.isMessageEncrypted)
          .setPayload(ByteString.copyFrom(this.message))
          .setOriginalSize(this.originalMessageSize)
      val recipient = this.recipient
      if (recipient != null) {
        builder.recipient = ByteString.copyFrom(ByteUtils.uuidToBytes(recipient))
      }

      return builder.build()
    }
  }
}
