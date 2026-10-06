package com.example.measureapp.ar

import com.google.ar.core.CameraConfig
import com.google.ar.core.CameraConfigFilter
import com.google.ar.core.Config
import com.google.ar.core.Session

/** Session configuration for measuring (spec §7.1). */
object ArSessionSetup {

    /** Prefer the 1280×720 CPU image: enough detail for edge detection and ML, cheap to process. */
    fun chooseCameraConfig(session: Session): CameraConfig {
        val filter = CameraConfigFilter(session).setFacingDirection(CameraConfig.FacingDirection.BACK)
        val configs = session.getSupportedCameraConfigs(filter)
        return configs.firstOrNull { it.imageSize.width == 1280 && it.imageSize.height == 720 } ?: session.cameraConfig
    }

    fun configure(session: Session, config: Config) {
        config.planeFindingMode = Config.PlaneFindingMode.HORIZONTAL_AND_VERTICAL
        config.instantPlacementMode = Config.InstantPlacementMode.DISABLED
        config.updateMode = Config.UpdateMode.LATEST_CAMERA_IMAGE
        config.lightEstimationMode = Config.LightEstimationMode.DISABLED
        config.cloudAnchorMode = Config.CloudAnchorMode.DISABLED
        config.focusMode = Config.FocusMode.AUTO
        config.depthMode = if (session.isDepthModeSupported(Config.DepthMode.AUTOMATIC)) {
            Config.DepthMode.AUTOMATIC
        } else {
            Config.DepthMode.DISABLED
        }
    }
}
