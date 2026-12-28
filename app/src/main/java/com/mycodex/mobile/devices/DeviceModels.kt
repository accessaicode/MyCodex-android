package com.mycodex.mobile.devices

data class DeviceBinding(
    val relayUrl: String,
    val relaySigningPublicKey: String,
    val relaySigningKeyFingerprint: String,
    val certificateSha256: String?,
    val tenantId: String,
    val hostId: String,
    val hostName: String?,
    val deviceId: String,
    val hostSigningPublicKey: String,
    val hostAgreementPublicKey: String,
    val deviceSigningPublicKey: String,
    val deviceAgreementPublicKey: String,
    val hostKeyVersion: Int,
    val deviceKeyVersion: Int,
    val bindingVersion: Int,
)

data class ManagedDevice(
    val binding: DeviceBinding,
    val createdAtEpochMillis: Long,
    val lastUsedAtEpochMillis: Long?,
) {
    val id: String
        get() = binding.hostId
    val displayName: String
        get() = binding.hostName?.takeIf { it.isNotBlank() } ?: binding.hostId
    val tenantId: String
        get() = binding.tenantId
    val hostId: String
        get() = binding.hostId
    val deviceId: String
        get() = binding.deviceId
}

data class DeviceStoreSnapshot(
    val devices: List<ManagedDevice> = emptyList(),
    val currentDeviceId: String? = null,
)
