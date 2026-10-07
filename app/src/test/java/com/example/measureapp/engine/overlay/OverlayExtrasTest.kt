package com.example.measureapp.engine.overlay

import com.example.measureapp.engine.format.FormattedValue
import com.example.measureapp.engine.math.Vec3
import com.example.measureapp.engine.session.MeasurementSession
import com.example.measureapp.engine.session.PointId
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

class OverlayExtrasTest {
    private val projector = ScreenProjector()
    private val session = MeasurementSession()
    private val builder = OverlayBuilder(session, projector)
    private val frame = OverlayFrame()
    private val input = OverlayInput()

    @Before fun setUp() {
        val view = FloatArray(16).also { Mat4.identity(it) }
        val proj = FloatArray(16).also { Mat4.perspective(it, 60f, 0.5f, 0.01f, 100f) }
        projector.update(view, proj, 1000f, 2000f)
    }

    private val rect = floatArrayOf(-0.074f, -0.105f, -1f, 0.074f, -0.105f, -1f, 0.074f, 0.105f, -1f, -0.074f, 0.105f, -1f)

    @Test fun rectangleOfferDrawsFillOutlineBracketsAndDims() {
        input.rectangle = rect
        input.rectangleWidth = 0.148f
        input.rectangleHeight = 0.21f
        builder.build(frame, input)
        assertEquals(1, frame.polygonCount)
        assertEquals(PolygonStyle.RECTANGLE, frame.polygonStyle[0])
        assertEquals(4, frame.countLines(LineStyle.RECT_EDGE))
        assertEquals(8, frame.countLines(LineStyle.RECT_BRACKET))
        val i = (0 until frame.labelCount).first { frame.labelStyle[it] == LabelStyle.RECT_DIMS }
        assertEquals("14.8 × 21.0", frame.labelValue[i])
        assertEquals("cm", frame.labelUnit[i])
    }

    @Test fun rectangleHiddenWhileDrawing() {
        session.placeNew(PointId(1), Vec3(0f, 0f, -1f), Vec3.UP)
        input.rectangle = rect
        input.rectangleWidth = 0.148f
        input.rectangleHeight = 0.21f
        builder.build(frame, input)
        assertEquals(0, frame.countLines(LineStyle.RECT_EDGE))
    }

    @Test fun mixedUnitDimsSpellBothOut() {
        input.rectangle = rect
        input.rectangleWidth = 1.2f
        input.rectangleHeight = 0.85f
        builder.build(frame, input)
        val i = (0 until frame.labelCount).first { frame.labelStyle[it] == LabelStyle.RECT_DIMS }
        assertEquals("1.20 m × 85.0 cm", frame.labelValue[i])
        assertEquals("", frame.labelUnit[i])
    }

    @Test fun objectBoxDrawsFourLBrackets() {
        input.objectBox = floatArrayOf(300f, 800f, 700f, 1200f)
        builder.build(frame, input)
        assertEquals(8, frame.countLines(LineStyle.OBJECT_BRACKET))
    }

    @Test fun rectangleDimsCarryAreaAndName() {
        input.rectangle = rect
        input.rectangleWidth = 0.148f
        input.rectangleHeight = 0.21f
        input.rectangleName = "Notebook"
        builder.build(frame, input)
        val i = (0 until frame.labelCount).first { frame.labelStyle[it] == LabelStyle.RECT_DIMS }
        assertEquals("311 cm² · Notebook", frame.labelSub[i])
        input.rectangleName = null
        builder.build(frame, input)
        assertEquals("311 cm²", frame.labelSub[(0 until frame.labelCount).first { frame.labelStyle[it] == LabelStyle.RECT_DIMS }])
    }

    @Test fun objectFootprintDrawsDashedLineDotsAndWidth() {
        input.objectBox = floatArrayOf(300f, 800f, 700f, 1200f)
        input.objectFootprint = floatArrayOf(-0.05f, -0.1f, -1f, 0.05f, -0.1f, -1f)
        input.objectWidthLabel = FormattedValue("10.0", "cm")
        builder.build(frame, input)
        assertEquals(1, frame.countLines(LineStyle.SUGGEST))
        assertEquals(2, frame.countDots(DotStyle.SUGGEST))
        assertEquals(1, frame.countLabels(LabelStyle.SUGGEST_VALUE))
    }

    @Test fun personIndicatorDrawsLineCapsAndLabel() {
        input.person = floatArrayOf(500f, 400f, 500f, 1600f)
        input.personLabel = FormattedValue("1.78", "m")
        input.personStable = true
        builder.build(frame, input)
        assertEquals(3, frame.countLines(LineStyle.PERSON_STABLE))
        assertEquals(1, frame.countLabels(LabelStyle.VALUE))
    }
}
