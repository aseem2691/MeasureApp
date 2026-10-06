package com.example.measureapp.ui

import com.example.measureapp.data.models.UnitType
import com.example.measureapp.engine.format.Units

fun UnitType.toEngineUnits(): Units = if (this == UnitType.IMPERIAL) Units.IMPERIAL else Units.METRIC

fun Units.toUnitType(): UnitType = if (this == Units.IMPERIAL) UnitType.IMPERIAL else UnitType.METRIC
