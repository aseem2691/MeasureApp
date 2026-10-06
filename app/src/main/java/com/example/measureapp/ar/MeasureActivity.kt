package com.example.measureapp.ar

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.hilt.navigation.compose.hiltViewModel
import com.example.measureapp.ui.measure.ArCoreGate
import com.example.measureapp.ui.measure.CameraPermissionGate
import com.example.measureapp.ui.measure.MeasureScreen
import com.example.measureapp.ui.theme.MeasureTheme
import dagger.hilt.android.AndroidEntryPoint

/** The only activity: camera-first measuring, with History/Settings/Level as overlays (spec §3). */
@AndroidEntryPoint
class MeasureActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        setContent {
            MeasureTheme {
                CameraPermissionGate {
                    ArCoreGate {
                        MeasureScreen(hiltViewModel())
                    }
                }
            }
        }
    }
}
