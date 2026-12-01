// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.ui

/**
 * How a picture is turned: [quarterTurns] clockwise, then mirrored left to right when [mirror] (as in
 * [de.wg.fructus.core.edit.Crop]). [cropped] marks a preview that shows only the cropped part. The preview
 * is rendered after the edit it shows, so for a moment the picture on screen has an older orientation than
 * the edit: it is drawn through a [Reorientation] instead of being stretched to the new shape.
 */
data class Orientation(val quarterTurns: Int, val mirror: Boolean, val cropped: Boolean = false)

/** The source before any turn, as the decoded original is. */
internal val UPRIGHT_ORIGINAL = Orientation(0, false)

/** Turn the picture clockwise by [quarterTurns] quarter turns about its centre, then mirror it left to right if [mirror]. */
data class Reorientation(val quarterTurns: Int, val mirror: Boolean) {
    val isIdentity: Boolean get() = quarterTurns == 0 && !mirror

    /** The turn in degrees clockwise, in -180..180: the short way round. */
    val degrees: Float get() = (if (quarterTurns == 3) -90 else quarterTurns * 90).toFloat()
}

/**
 * What turns a picture made for [from] into the orientation [to]. A mirror reverses the sense of the turns
 * made before it, so the turn is negated when the picture was mirrored.
 */
fun reorientation(from: Orientation, to: Orientation): Reorientation {
    val d = Math.floorMod(to.quarterTurns - from.quarterTurns, 4)
    return Reorientation(if (from.mirror) Math.floorMod(-d, 4) else d, from.mirror != to.mirror)
}
