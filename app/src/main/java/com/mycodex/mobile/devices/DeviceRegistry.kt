package com.mycodex.mobile.devices

class DeviceRegistry(private val snapshot: DeviceStoreSnapshot) {
    fun addBinding(binding: DeviceBinding, nowEpochMillis: Long): DeviceStoreSnapshot {
        val existing = snapshot.devices.firstOrNull { it.id == binding.hostId }
        val device = ManagedDevice(
            binding = binding,
            createdAtEpochMillis = existing?.createdAtEpochMillis ?: nowEpochMillis,
            lastUsedAtEpochMillis = nowEpochMillis,
        )
        val devices = snapshot.devices
            .filterNot { it.id == device.id }
            .plus(device)
            .sortedByDescending { it.lastUsedAtEpochMillis ?: it.createdAtEpochMillis }
        return DeviceStoreSnapshot(
            devices = devices,
            currentDeviceId = currentDeviceIdIn(devices)
                ?: device.id.takeIf { snapshot.devices.isEmpty() },
        )
    }

    private fun currentDeviceIdIn(devices: List<ManagedDevice>): String? {
        return snapshot.currentDeviceId?.takeIf { currentId -> devices.any { it.id == currentId } }
    }
}
