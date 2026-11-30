// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import de.wg.fructus.core.edit.AspectRatio
import de.wg.fructus.core.edit.Crop
import de.wg.fructus.core.edit.CropHandle
import de.wg.fructus.core.edit.ImageSize
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The crop area: sheet, ruler, frame handles and the buttons, driven through the real screen. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en-w448dp-h998dp-xhdpi")
class CropZoneTest {
    @get:Rule
    val compose = createComposeRule()

    private val controller = EditorController()
    private val upright = ImageSize(800, 600)

    @Before
    fun show() {
        val photo = samplePhoto().asImageBitmap()
        compose.setContent {
            FructusTheme(dark = false) {
                EditorScreen(controller, photo, photo, onClose = {}, onDone = {})
            }
        }
        compose.onNodeWithText("Crop").performClick()
        compose.waitForIdle()
    }

    /** The frame as the canvas draws it now, in canvas pixels, for a view fitted on the current crop. */
    private fun frame(): Rect {
        val size = compose.onNodeWithTag("crop-canvas").fetchSemanticsNode().size
        val margin = 28 * 2f
        val rect = controller.live.crop.rect(upright)
        val view = fitView(rect, size.width.toFloat(), size.height.toFloat(), margin)
        return frameOnScreen(rect, view, size.width.toFloat(), size.height.toFloat())
    }

    private fun scale(): Float {
        val size = compose.onNodeWithTag("crop-canvas").fetchSemanticsNode().size
        return fitView(controller.live.crop.rect(upright), size.width.toFloat(), size.height.toFloat(), 56f).scale
    }

    @Test
    fun theCropAreaShowsTheFrameCanvasRotateMirrorShapeAndRuler() {
        compose.onNodeWithTag("crop-canvas").assertIsDisplayed()
        compose.onNodeWithTag("rotate").assertIsDisplayed().assertIsEnabled()
        compose.onNodeWithTag("mirror").assertIsDisplayed()
        compose.onNodeWithText("Free").assertIsDisplayed()
        compose.onNodeWithTag("ruler").assertIsDisplayed()
        compose.onNodeWithText("Straighten").assertIsDisplayed()
        compose.onNodeWithTag("image").assertDoesNotExist()
    }

    @Test
    fun controlsMeetTheTouchTargetSize() {
        for (tag in listOf("rotate", "mirror", "shape", "angle")) {
            // the touch target, which Material inflates to 48 dp around a 40 dp button
            val b = compose.onNodeWithTag(tag).fetchSemanticsNode().touchBoundsInRoot
            val d = compose.density.density
            assertTrue("$tag is ${b.width / d} x ${b.height / d} dp", b.width >= 48 * d - 1 && b.height >= 48 * d - 1)
        }
    }

    @Test
    fun rotateAndMirrorCarryALabelUnderTheIcon() {
        compose.onNodeWithText("Rotate").assertIsDisplayed()
        compose.onNodeWithText("Mirror").assertIsDisplayed()
        compose.onNodeWithTag("rotate").assertContentDescriptionEquals("Rotate 90°")
    }

    @Test
    fun theHintNamesALockedShapeWhileAnEdgeIsDraggedAndFadesAfterRelease() {
        controller.setAspect(AspectRatio.R4_3, null, upright)
        compose.waitForIdle()
        compose.onNodeWithTag("crop-hint").assertDoesNotExist()
        val f = frame()
        compose.onNodeWithTag("crop-canvas").performTouchInput {
            down(f.centerRight)
            moveBy(Offset(-40f, 0f))
            moveBy(Offset(-40f, 0f))
        }
        compose.onNodeWithTag("crop-hint").assertIsDisplayed()
        compose.onNodeWithText("Aspect ratio locked: 4:3").assertIsDisplayed()
        compose.onNodeWithTag("crop-canvas").performTouchInput { up() }
        compose.mainClock.advanceTimeBy(3000)
        compose.onNodeWithTag("crop-hint").assertDoesNotExist()
    }

    @Test
    fun theHintSaysFreeForTheFreeShapeAndStaysAwayWhenTheImageIsMoved() {
        val f = frame()
        compose.onNodeWithTag("crop-canvas").performTouchInput {
            down(f.center)
            moveBy(Offset(30f, 0f))
            moveBy(Offset(30f, 0f))
        }
        compose.onNodeWithTag("crop-hint").assertDoesNotExist()
        compose.onNodeWithTag("crop-canvas").performTouchInput { up() }
        compose.waitForIdle()
        val g = frame()
        compose.onNodeWithTag("crop-canvas").performTouchInput {
            down(g.centerRight)
            moveBy(Offset(-40f, 0f))
            moveBy(Offset(-40f, 0f))
        }
        compose.onNodeWithText("Aspect ratio free").assertIsDisplayed()
        compose.onNodeWithTag("crop-canvas").performTouchInput { up() }
    }

    @Test
    fun rotateAndMirrorAreOneStepEach() {
        compose.onNodeWithTag("rotate").performClick()
        assertEquals(3, controller.live.crop.quarterTurns)
        compose.onNodeWithTag("mirror").performClick()
        assertTrue(controller.live.crop.mirror)
        assertEquals(2, controller.history.past.size)
    }

    @Test
    fun chooseingAShapeAppliesItAndClosesTheSheet() {
        compose.onNodeWithTag("shape").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Aspect ratio").assertIsDisplayed()
        compose.onNodeWithTag("aspect-free").assertIsSelected()
        compose.onNodeWithTag("landscape").assertIsNotEnabled()
        compose.onNodeWithTag("aspect-4:3").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Aspect ratio").assertDoesNotExist()
        assertEquals(AspectRatio.R4_3, controller.live.crop.aspect)
        assertEquals(1, controller.history.past.size)
        compose.onNodeWithText("4:3 landscape").assertIsDisplayed()
    }

    @Test
    fun theOrientationButtonAppliesAtOnceAndKeepsTheSheetOpen() {
        controller.setAspect(AspectRatio.R3_2, null, upright)
        compose.waitForIdle()
        compose.onNodeWithTag("shape").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("landscape").assertIsEnabled().assertIsSelected()
        compose.onNodeWithTag("portrait").performClick()
        compose.waitForIdle()
        assertEquals(false, controller.live.crop.landscape)
        compose.onNodeWithText("Aspect ratio").assertIsDisplayed()
        compose.onNodeWithTag("portrait").assertIsSelected()
    }

    @Test
    fun aTapOnTheValueSetsTheAngleToZeroInOneStep() {
        controller.setAngle(-35, upright)
        compose.waitForIdle()
        compose.onNodeWithText("−3.5°").assertIsDisplayed()
        compose.onNodeWithTag("angle").performClick()
        assertEquals(0, controller.live.crop.angleTenths)
        assertEquals(2, controller.history.past.size)
        compose.onNodeWithText("0°").assertIsDisplayed()
    }

    @Test
    fun draggingTheRulerChangesTheAngleInOneStep() {
        compose.onNodeWithTag("ruler").performTouchInput {
            down(center)
            moveBy(Offset(-60f, 0f))
            moveBy(Offset(-60f, 0f))
            up()
        }
        compose.waitForIdle()
        // the ticks follow the finger: moving left raises the value
        assertTrue("angle ${controller.live.crop.angleTenths}", controller.live.crop.angleTenths > 0)
        assertEquals(1, controller.history.past.size)
        assertFalse(controller.cropDragging)
    }

    @Test
    fun theRulerIsASliderInTenthsForScreenReaders() {
        compose.onNodeWithTag("ruler").performSemanticsAction(SemanticsActions.SetProgress) { it(2.5f) }
        assertEquals(25, controller.live.crop.angleTenths)
        compose.onNodeWithTag("ruler").performSemanticsAction(SemanticsActions.SetProgress) { it(99f) }
        assertEquals(450, controller.live.crop.angleTenths)
        assertEquals(2, controller.history.past.size)
    }

    @Test
    fun draggingACornerResizesTheFrameInOneStep() {
        val f = frame()
        compose.onNodeWithTag("crop-canvas").performTouchInput {
            down(f.topLeft)
            moveBy(Offset(80f, 60f))
            moveBy(Offset(40f, 30f))
            up()
        }
        compose.waitForIdle()
        val crop = controller.live.crop
        assertTrue("width ${crop.width}", crop.width < Crop.UNIT)
        assertTrue("height ${crop.height}", crop.height < Crop.UNIT)
        assertEquals(1, controller.history.past.size)
    }

    @Test
    fun draggingInsideMovesTheImageUnderTheFrame() {
        controller.setAspect(AspectRatio.SQUARE, null, upright)
        compose.waitForIdle()
        val before = controller.live.crop
        val f = frame()
        compose.onNodeWithTag("crop-canvas").performTouchInput {
            down(f.center)
            repeat(4) { moveBy(Offset(30f, 0f)) }
            up()
        }
        compose.waitForIdle()
        val after = controller.live.crop
        assertTrue("centre ${before.centerX} -> ${after.centerX}", after.centerX < before.centerX)
        assertEquals(before.width, after.width)
        assertEquals(2, controller.history.past.size)
    }

    @Test
    fun theFrameNeverGetsSmallerThan96dpOnTheScreen() {
        val f = frame()
        val s = scale()
        compose.onNodeWithTag("crop-canvas").performTouchInput {
            down(f.bottomRight)
            moveBy(Offset(-3000f, -3000f))
            up()
        }
        compose.waitForIdle()
        val rect = controller.live.crop.rect(upright)
        val density = compose.density.density
        assertTrue("frame ${rect.width * s} px wide on screen", rect.width * s >= 96 * density - 1)
        assertTrue("frame ${rect.height * s} px high on screen", rect.height * s >= 96 * density - 1)
    }

    @Test
    fun aTapOutsideTheFrameDoesNothing() {
        controller.setAspect(AspectRatio.SQUARE, null, upright)
        compose.waitForIdle()
        val before = controller.history
        compose.onNodeWithTag("crop-canvas").performTouchInput {
            down(Offset(4f, 4f))
            moveBy(Offset(40f, 40f))
            up()
        }
        assertEquals(before, controller.history)
    }

    @Test
    fun resetInTheCropAreaOnlyResetsTheGeometry() {
        controller.slide(de.wg.fructus.core.edit.Adjustment.EXPOSURE, 20)
        controller.commitPending()
        compose.onNodeWithTag("rotate").performClick()
        compose.onNodeWithText("Reset crop").performClick()
        assertTrue(controller.live.crop.isDefault)
        assertEquals(20, controller.live[de.wg.fructus.core.edit.Adjustment.EXPOSURE])
    }

    @Test
    fun theTwoFingerZoomAndTheDoubleTapAreOffInTheCropArea() {
        compose.onNodeWithTag("crop-canvas").performTouchInput { doubleClick() }
        compose.waitForIdle()
        assertTrue(controller.history.past.isEmpty())
        compose.onNodeWithTag("crop-canvas").assertIsDisplayed()
    }

    @Test
    fun handleHitsPreferCornersThenEdgesThenTheInside() {
        val frame = Rect(100f, 100f, 400f, 300f)
        assertEquals(CropHandle.TOP_LEFT, hitHandle(frame, Offset(90f, 110f), 96f))
        assertEquals(CropHandle.BOTTOM_RIGHT, hitHandle(frame, Offset(410f, 310f), 96f))
        assertEquals(CropHandle.LEFT, hitHandle(frame, Offset(110f, 200f), 96f))
        assertEquals(CropHandle.TOP, hitHandle(frame, Offset(250f, 80f), 96f))
        assertNull(hitHandle(frame, Offset(250f, 200f), 96f))
        assertNull(hitHandle(frame, Offset(600f, 200f), 96f))
        assertNotNull(hitHandle(frame, Offset(60f, 200f), 96f))
    }
}
