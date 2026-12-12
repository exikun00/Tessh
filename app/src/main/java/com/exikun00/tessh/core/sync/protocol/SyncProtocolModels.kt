package com.exikun00.tessh.core.sync.protocol

import com.exikun00.tessh.domain.sync.SyncCategory
import com.exikun00.tessh.domain.sync.SyncConflict
import com.exikun00.tessh.domain.sync.SyncMergePlan
import com.exikun00.tessh.domain.sync.SyncResolution
import com.exikun00.tessh.domain.sync.SyncSnapshot
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

object SyncProtocol {
    const val PROTOCOL_VERSION = 1

    val json: Json = Json {
        encodeDefaults = true
        ignoreUnknownKeys = true
        explicitNulls = true
        classDiscriminator = "type"
    }
}

@Serializable
sealed class SyncWireMessage {

    @Serializable
    data class Hello(
        val protocolVersion: Int,
        val deviceId: String,
        val deviceName: String,
        val ephemeralPublicKeyB64: String,
        val nonceB64: String,
        val categories: Set<SyncCategory>
    ) : SyncWireMessage()

    @Serializable
    data class HelloAck(
        val protocolVersion: Int,
        val deviceId: String,
        val deviceName: String,
        val ephemeralPublicKeyB64: String,
        val nonceB64: String,
        val acceptedCategories: Set<SyncCategory>
    ) : SyncWireMessage()

    @Serializable
    data class SasConfirm(
        val verifyTokenB64: String
    ) : SyncWireMessage()

    @Serializable
    data class SnapshotTransfer(
        val snapshot: SyncSnapshot,
        val lastKnownPeerSyncAt: Long? = null
    ) : SyncWireMessage()

    @Serializable
    data class ResolutionPreview(
        val initiatorDeviceName: String,
        val responderDeviceName: String,
        val conflicts: List<SyncConflict>,
        val resolutions: Map<String, SyncResolution>,
        val autoChangesCount: Int
    ) : SyncWireMessage()

    @Serializable
    data class PlanProposal(
        val plan: SyncMergePlan
    ) : SyncWireMessage()

    @Serializable
    data class CommitApprove(
        val planHash: String
    ) : SyncWireMessage()

    @Serializable
    data class CommitDone(
        val success: Boolean,
        val errorMessage: String? = null
    ) : SyncWireMessage()

    @Serializable
    data class Heartbeat(
        val timestamp: Long
    ) : SyncWireMessage()

    @Serializable
    data class Abort(
        val reason: String
    ) : SyncWireMessage()
}
