package com.example.measureapp.ui.measure

import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.measureapp.engine.overlay.LabelStyle
import com.example.measureapp.engine.overlay.LineStyle
import com.example.measureapp.engine.overlay.OverlayFrames
import com.example.measureapp.engine.overlay.ReticleStyle
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Renders the real overlay canvas with lines, a label and a reticle across two frames. */
@RunWith(AndroidJUnit4::class)
class OverlayCanvasTest {

    @get:Rule val rule = createComposeRule()

    @Test fun drawsFramesWithoutCrashing() {
        val frames = OverlayFrames()
        frames.front.apply {
            reset(1080f, 2000f)
            addLine(100f, 500f, 900f, 520f, LineStyle.MEASURED)
            addLine(500f, 500f, 500f, 480f, LineStyle.TICK)
            addLabel("14.8", "cm", 500f, 510f, LabelStyle.VALUE)
            reticleStyle = ReticleStyle.SEARCHING
            reticleCenter[0] = 540f
            reticleCenter[1] = 1000f
            reticleRadiusPx = 60f
        }
        val tick = mutableLongStateOf(0L)
        rule.setContent { OverlayCanvas(frames, tick, rememberGraphicsLayer()) }
        rule.waitForIdle()
        tick.longValue = 1L
        rule.waitForIdle()
    }
}
