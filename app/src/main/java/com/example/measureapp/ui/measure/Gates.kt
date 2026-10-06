package com.example.measureapp.ui.measure

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material.icons.rounded.ViewInAr
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.example.measureapp.ui.theme.MeasureColors
import com.example.measureapp.ui.theme.MeasureType
import com.google.ar.core.ArCoreApk
import com.google.ar.core.exceptions.UnavailableUserDeclinedInstallationException

/** Shows [content] only with camera permission; otherwise an explainer (spec §10). */
@Composable
fun CameraPermissionGate(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val activity = LocalActivity.current
    fun granted() = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
    var hasPermission by remember { mutableStateOf(granted()) }
    var asked by rememberSaveable { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        hasPermission = it
        asked = true
    }
    LaunchedEffect(Unit) {
        if (!hasPermission && !asked) launcher.launch(Manifest.permission.CAMERA)
    }
    LifecycleResumeEffect(Unit) {
        hasPermission = granted()
        onPauseOrDispose { }
    }
    if (hasPermission) {
        content()
    } else {
        val permanentlyDenied = asked && activity?.shouldShowRequestPermissionRationale(Manifest.permission.CAMERA) == false
        Explainer(
            icon = Icons.Rounded.PhotoCamera,
            title = "Camera access needed",
            body = "Measure uses the camera to see surfaces. Nothing leaves your phone.",
            action = if (permanentlyDenied) "Open settings" else "Allow camera",
            onAction = {
                if (permanentlyDenied) {
                    context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)))
                } else {
                    launcher.launch(Manifest.permission.CAMERA)
                }
            },
        )
    }
}

private enum class ArCoreState { CHECKING, READY, DECLINED, UNSUPPORTED }

/** Makes sure Google Play Services for AR is installed and current before AR starts. */
@Composable
fun ArCoreGate(content: @Composable () -> Unit) {
    val activity = LocalActivity.current
    var state by remember { mutableStateOf(ArCoreState.CHECKING) }
    var userRequestedInstall by remember { mutableStateOf(true) }
    LifecycleResumeEffect(Unit) {
        if (state != ArCoreState.READY && activity != null) {
            state = try {
                when (ArCoreApk.getInstance().requestInstall(activity, userRequestedInstall)) {
                    ArCoreApk.InstallStatus.INSTALLED -> ArCoreState.READY
                    ArCoreApk.InstallStatus.INSTALL_REQUESTED -> {
                        userRequestedInstall = false
                        ArCoreState.CHECKING
                    }
                }
            } catch (e: UnavailableUserDeclinedInstallationException) {
                ArCoreState.DECLINED
            } catch (e: Exception) {
                ArCoreState.UNSUPPORTED
            }
        }
        onPauseOrDispose { }
    }
    when (state) {
        ArCoreState.READY -> content()
        ArCoreState.CHECKING -> Box(Modifier.fillMaxSize().background(MeasureColors.Ink950))
        ArCoreState.DECLINED, ArCoreState.UNSUPPORTED -> Explainer(
            icon = Icons.Rounded.ViewInAr,
            title = if (state == ArCoreState.DECLINED) "Google Play Services for AR is needed" else "This phone can't run AR",
            body = "Measure needs Google Play Services for AR to track surfaces.",
            action = "Install Google Play Services for AR",
            onAction = {
                userRequestedInstall = true
                state = ArCoreState.CHECKING
                activity?.let {
                    runCatching { ArCoreApk.getInstance().requestInstall(it, true) }
                }
            },
        )
    }
}

@Composable
private fun Explainer(icon: ImageVector, title: String, body: String, action: String, onAction: () -> Unit) {
    Box(Modifier.fillMaxSize().background(MeasureColors.Ink950).padding(32.dp), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Box(Modifier.size(64.dp).clip(RoundedCornerShape(20.dp)).background(MeasureColors.Ink900), contentAlignment = Alignment.Center) {
                Icon(icon, contentDescription = null, tint = MeasureColors.Paper, modifier = Modifier.size(30.dp))
            }
            Spacer(Modifier.height(18.dp))
            Text(title, style = MeasureType.Headline, color = MeasureColors.Paper, textAlign = TextAlign.Center)
            Spacer(Modifier.height(6.dp))
            Text(body, style = MeasureType.Body, color = MeasureColors.Mist, textAlign = TextAlign.Center)
            Spacer(Modifier.height(24.dp))
            Text(
                action,
                style = MeasureType.Title,
                color = MeasureColors.LaserInk,
                modifier = Modifier
                    .clip(RoundedCornerShape(26.dp))
                    .background(MeasureColors.Laser)
                    .clickable(role = Role.Button, onClick = onAction)
                    .padding(horizontal = 22.dp, vertical = 15.dp),
            )
        }
    }
}
