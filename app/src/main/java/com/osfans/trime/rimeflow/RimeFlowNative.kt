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
}
