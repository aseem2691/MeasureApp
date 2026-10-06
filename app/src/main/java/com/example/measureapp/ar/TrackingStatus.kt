package com.example.measureapp.ar

/** Where ARCore tracking stands this frame, from the measuring point of view. */
enum class TrackingPhase { STARTING, LIMITED, SEARCHING, READY }

enum class LimitReason { MOTION, LIGHT, FEATURES, OTHER }
