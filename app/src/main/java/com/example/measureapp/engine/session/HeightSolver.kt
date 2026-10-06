package com.example.measureapp.engine.session

import com.example.measureapp.engine.math.Vec3
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Height mode geometry (spec §6.6): intersect the camera ray with the vertical plane through
 * the base whose normal is the camera's horizontal forward direction. Depth-independent, and
 * the measured point stays at the base's distance so errors stay bounded.
 */
object HeightSolver {
    data class Result(val top: Vec3, val heightMeters: Float)

    fun solve(base: Vec3, rayOrigin: Vec3, rayDir: Vec3): Result? {
        val horizontal = sqrt(rayDir.x * rayDir.x + rayDir.z * rayDir.z)
        if (horizontal < 1e-3f) return null
        val normal = Vec3(rayDir.x / horizontal, 0f, rayDir.z / horizontal)
        val denom = rayDir dot normal
        if (abs(denom) < 1e-4f) return null
        val t = ((base - rayOrigin) dot normal) / denom
        if (t < 0.05f || t > 15f) return null
        val hitY = rayOrigin.y + rayDir.y * t
        val height = (hitY - base.y).coerceIn(-1f, 8f)
        return Result(Vec3(base.x, base.y + height, base.z), abs(height))
    }
}
