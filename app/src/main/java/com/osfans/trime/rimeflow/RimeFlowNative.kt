/*
 * SPDX-FileCopyrightText: 2026 RimeFlow contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.rimeflow

object RimeFlowNative {
    init {
        System.loadLibrary("rimeflow_sync_core")
    }

    @JvmStatic
    external fun generateIdentity(
        displayName: String,
        platform: String,
    ): String

    @JvmStatic
    external fun createInvite(
        identityJson: String,
        nowUnixMs: Long,
        ttlMs: Long,
    ): String

    @JvmStatic
    external fun acceptInvite(
        identityJson: String,
        inviteId: String,
        invitePayload: String,
        nowUnixMs: Long,
    ): String

    @JvmStatic
    external fun confirmInvite(
        identityJson: String,
        inviteId: String,
        groupId: String,
        joinPayload: String,
        nowUnixMs: Long,
    ): String

    @JvmStatic
    external fun verifyConfirm(
        invitePayload: String,
        joinerDeviceId: String,
        confirmPayload: String,
    ): String

    @JvmStatic
    external fun sealEnvelope(
        identityJson: String,
        peerJson: String,
        groupId: String,
        kind: String,
        plaintext: ByteArray,
        nowUnixMs: Long,
        ttlMs: Long,
    ): String

    @JvmStatic
    external fun openEnvelope(
        identityJson: String,
        senderJson: String,
        envelopeJson: String,
    ): String

    // Stateful SyncClient handle. See packages/sync-core/include/rimeflow_core.h
    // for the matching C ABI and JSON response shapes.
    @JvmStatic
    external fun clientNew(stateJson: String): Long

    @JvmStatic
    external fun clientFree(handle: Long)

    @JvmStatic
    external fun clientExportState(handle: Long): String

    @JvmStatic
    external fun clientStatus(handle: Long): String

    @JvmStatic
    external fun clientSetOptions(
        handle: Long,
        syncClipboard: Int,
        autoWrite: Int,
    ): String

    @JvmStatic
    external fun clientStart(handle: Long): String

    @JvmStatic
    external fun clientStop(handle: Long): String

    @JvmStatic
    external fun clientWsDisconnected(handle: Long): String

    @JvmStatic
    external fun clientHandleWsFrame(
        handle: Long,
        frameJson: String,
        nowUnixMs: Long,
    ): String

    @JvmStatic
    external fun clientWsAckFrame(
        handle: Long,
        serverSequence: Long,
    ): String

    @JvmStatic
    external fun clientWsPendingFrame(
        handle: Long,
        after: Long,
        limit: Int,
    ): String

    @JvmStatic
    external fun clientWsPingFrame(handle: Long): String

    @JvmStatic
    external fun clientHandleHttpError(
        handle: Long,
        status: Int,
        errorCode: String,
    ): String

    @JvmStatic
    external fun clientRecordRemoteWrite(
        handle: Long,
        text: String,
        nowUnixMs: Long,
    ): String

    @JvmStatic
    external fun clientPrepareClipboardSend(
        handle: Long,
        text: String,
        nowUnixMs: Long,
        sourceApp: String,
    ): String

    @JvmStatic
    external fun clientQueueClipboardSend(
        handle: Long,
        text: String,
        nowUnixMs: Long,
        sourceApp: String,
    ): String

    @JvmStatic
    external fun clientPrepareOutboxFlush(handle: Long): String

    @JvmStatic
    external fun clientApplyOutboxResponse(
        handle: Long,
        messageId: String,
        status: Int,
        body: String,
    ): String

    @JvmStatic
    external fun clientPrepareRegister(
        handle: Long,
        serverUrl: String,
        displayName: String,
        platform: String,
    ): String

    @JvmStatic
    external fun clientApplyRegister(
        handle: Long,
        identityJson: String,
        status: Int,
        body: String,
    ): String

    @JvmStatic
    external fun clientPrepareCreateInvite(
        handle: Long,
        nowUnixMs: Long,
        ttlMs: Long,
    ): String

    @JvmStatic
    external fun clientPrepareGetInvite(
        handle: Long,
        inviteId: String,
    ): String

    @JvmStatic
    external fun clientPrepareJoinInvite(
        handle: Long,
        serverUrl: String,
        identityJson: String,
        inviteId: String,
        inviteSecret: String,
        invitePayload: String,
        nowUnixMs: Long,
    ): String

    @JvmStatic
    external fun clientApplyJoin(
        handle: Long,
        inviteId: String,
        invitePayload: String,
        status: Int,
        body: String,
    ): String

    @JvmStatic
    external fun clientPreparePollJoinStatus(
        handle: Long,
        attemptJson: String,
    ): String

    @JvmStatic
    external fun clientApplyJoinStatus(
        handle: Long,
        attemptJson: String,
        status: Int,
        body: String,
    ): String

    @JvmStatic
    external fun clientPrepareListPairingRequests(
        handle: Long,
        inviteId: String,
    ): String

    @JvmStatic
    external fun clientParsePairingRequests(
        handle: Long,
        status: Int,
        body: String,
    ): String

    @JvmStatic
    external fun clientPrepareConfirmRequest(
        handle: Long,
        inviteId: String,
        requestId: String,
        joinPayload: String,
        nowUnixMs: Long,
    ): String

    @JvmStatic
    external fun clientPrepareListDevices(handle: Long): String

    @JvmStatic
    external fun clientApplyDevices(
        handle: Long,
        status: Int,
        body: String,
    ): String

    @JvmStatic
    external fun clientPrepareRevokeDevice(
        handle: Long,
        targetDeviceId: String,
    ): String

    @JvmStatic
    external fun clientApplyRevoke(
        handle: Long,
        targetDeviceId: String,
        status: Int,
        body: String,
    ): String

    @JvmStatic
    external fun clientPreparePending(
        handle: Long,
        limit: Int,
    ): String

    @JvmStatic
    external fun clientProcessPending(
        handle: Long,
        status: Int,
        body: String,
        nowUnixMs: Long,
    ): String

    @JvmStatic
    external fun clientPrepareAck(
        handle: Long,
        serverSequence: Long,
    ): String

    @JvmStatic
    external fun clientApplyAck(
        handle: Long,
        status: Int,
        body: String,
    ): String

    @JvmStatic
    external fun clientPrepareSyncStatus(handle: Long): String

    @JvmStatic
    external fun clientApplySyncStatus(
        handle: Long,
        status: Int,
        body: String,
    ): String
}
