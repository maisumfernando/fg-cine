package com.fgcine.app.diagnostics

import com.fgcine.core.capabilities.DeviceOverrides
import com.fgcine.feature.video.ProvenRates

internal object ProvenRatesMerge {
    fun measuredFor(overrides: DeviceOverrides, proven: ProvenRates, cameraId: String): Map<String, List<Int>> =
        ProvenRates.merge(overrides.measuredRates[cameraId].orEmpty(), proven.forCamera(cameraId))
}
