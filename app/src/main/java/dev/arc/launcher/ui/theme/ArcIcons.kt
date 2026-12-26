package dev.arc.launcher.ui.theme

import androidx.compose.material.icons.materialIcon
import androidx.compose.material.icons.materialPath
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/**
 * The vector glyphs the launcher draws where it used to print emoji (element swatches, the focus
 * line, emergency buttons, the mic). Only `material-icons-core` ships with the app, so the Material
 * Symbols outside that set are authored here on the same 24dp grid; everything is tinted at use.
 */
object ArcIcons {
    /** Water: a drop. */
    val WaterDrop: ImageVector by lazy {
        materialIcon("Arc.WaterDrop") {
            materialPath {
                moveTo(17.66f, 8f); lineTo(12f, 2.35f); lineTo(6.34f, 8f)
                curveTo(4.78f, 9.56f, 4f, 11.64f, 4f, 13.64f)
                reflectiveCurveToRelative(0.78f, 4.11f, 2.34f, 5.67f)
                reflectiveCurveToRelative(3.61f, 2.35f, 5.66f, 2.35f)
                reflectiveCurveToRelative(4.1f, -0.79f, 5.66f, -2.35f)
                reflectiveCurveTo(20f, 15.64f, 20f, 13.64f)
                reflectiveCurveTo(19.22f, 9.56f, 17.66f, 8f)
                close()
                moveTo(6f, 14f)
                curveToRelative(0.01f, -2f, 0.62f, -3.27f, 1.76f, -4.4f)
                lineTo(12f, 5.27f); lineToRelative(4.24f, 4.38f)
                curveTo(17.38f, 10.77f, 17.99f, 12f, 18f, 14f)
                horizontalLineTo(6f)
                close()
            }
        }
    }

    /** Air: three streaming lines. */
    val Air: ImageVector by lazy {
        materialIcon("Arc.Air") {
            materialPath {
                moveTo(14.5f, 17f)
                curveToRelative(0f, 1.65f, -1.35f, 3f, -3f, 3f)
                reflectiveCurveToRelative(-3f, -1.35f, -3f, -3f)
                horizontalLineToRelative(2f)
                curveToRelative(0f, 0.55f, 0.45f, 1f, 1f, 1f)
                reflectiveCurveToRelative(1f, -0.45f, 1f, -1f)
                reflectiveCurveToRelative(-0.45f, -1f, -1f, -1f)
                horizontalLineTo(2f); verticalLineToRelative(-2f); horizontalLineToRelative(9.5f)
                curveToRelative(1.65f, 0f, 3f, 1.35f, 3f, 3f)
                close()
                moveTo(19f, 6.5f)
                curveTo(19f, 4.57f, 17.43f, 3f, 15.5f, 3f)
                reflectiveCurveTo(12f, 4.57f, 12f, 6.5f)
                horizontalLineToRelative(2f)
                curveToRelative(0f, -0.83f, 0.67f, -1.5f, 1.5f, -1.5f)
                reflectiveCurveTo(17f, 5.67f, 17f, 6.5f)
                reflectiveCurveTo(16.33f, 8f, 15.5f, 8f)
                horizontalLineTo(2f); verticalLineToRelative(2f); horizontalLineToRelative(13.5f)
                curveToRelative(1.93f, 0f, 3.5f, -1.57f, 3.5f, -3.5f)
                close()
                moveTo(18.5f, 11f)
                horizontalLineTo(2f); verticalLineToRelative(2f); horizontalLineToRelative(16.5f)
                curveToRelative(0.83f, 0f, 1.5f, 0.67f, 1.5f, 1.5f)
                reflectiveCurveTo(19.33f, 16f, 18.5f, 16f)
                verticalLineToRelative(2f)
                curveToRelative(1.93f, 0f, 3.5f, -1.57f, 3.5f, -3.5f)
                reflectiveCurveTo(20.43f, 11f, 18.5f, 11f)
                close()
            }
        }
    }

    /** Fire: a flame. */
    val Fire: ImageVector by lazy {
        materialIcon("Arc.Fire") {
            materialPath {
                moveTo(13.5f, 0.67f)
                reflectiveCurveToRelative(0.74f, 2.65f, 0.74f, 4.8f)
                curveToRelative(0f, 2.06f, -1.35f, 3.73f, -3.41f, 3.73f)
                curveToRelative(-2.07f, 0f, -3.63f, -1.67f, -3.63f, -3.73f)
                lineToRelative(0.03f, -0.36f)
                curveTo(5.21f, 7.51f, 4f, 10.62f, 4f, 14f)
                curveToRelative(0f, 4.42f, 3.58f, 8f, 8f, 8f)
                reflectiveCurveToRelative(8f, -3.58f, 8f, -8f)
                curveTo(20f, 8.61f, 17.41f, 3.8f, 13.5f, 0.67f)
                close()
                moveTo(11.71f, 19f)
                curveToRelative(-1.78f, 0f, -3.22f, -1.4f, -3.22f, -3.14f)
                curveToRelative(0f, -1.62f, 1.05f, -2.76f, 2.81f, -3.12f)
                curveToRelative(1.77f, -0.36f, 3.6f, -1.21f, 4.62f, -2.58f)
                curveToRelative(0.39f, 1.29f, 0.59f, 2.65f, 0.59f, 4.04f)
                curveToRelative(0f, 2.65f, -2.15f, 4.8f, -4.8f, 4.8f)
                close()
            }
        }
    }

    /** Ice: a snowflake. */
    val AcUnit: ImageVector by lazy {
        materialIcon("Arc.AcUnit") {
            materialPath {
                moveTo(22f, 11f); horizontalLineToRelative(-4.17f); lineToRelative(3.24f, -3.24f); lineToRelative(-1.41f, -1.42f)
                lineTo(15f, 11f); horizontalLineToRelative(-2f); verticalLineTo(9f); lineToRelative(4.66f, -4.66f); lineToRelative(-1.42f, -1.41f)
                lineTo(13f, 6.17f); verticalLineTo(2f); horizontalLineToRelative(-2f); verticalLineToRelative(4.17f)
                lineTo(7.76f, 2.93f); lineTo(6.34f, 4.34f); lineTo(11f, 9f); verticalLineToRelative(2f); horizontalLineTo(9f)
                lineTo(4.34f, 6.34f); lineTo(2.93f, 7.76f); lineTo(6.17f, 11f); horizontalLineTo(2f); verticalLineToRelative(2f)
                horizontalLineToRelative(4.17f); lineToRelative(-3.24f, 3.24f); lineToRelative(1.41f, 1.42f); lineTo(9f, 13f)
                horizontalLineToRelative(2f); verticalLineToRelative(2f); lineToRelative(-4.66f, 4.66f); lineToRelative(1.42f, 1.41f)
                lineTo(11f, 17.83f); verticalLineTo(22f); horizontalLineToRelative(2f); verticalLineToRelative(-4.17f)
                lineToRelative(3.24f, 3.24f); lineToRelative(1.42f, -1.41f); lineTo(13f, 15f); verticalLineToRelative(-2f)
                horizontalLineToRelative(2f); lineToRelative(4.66f, 4.66f); lineToRelative(1.41f, -1.42f); lineTo(17.83f, 13f)
                horizontalLineTo(22f)
                close()
            }
        }
    }

    /** Matrix: a keyboard. */
    val Keyboard: ImageVector by lazy {
        materialIcon("Arc.Keyboard") {
            materialPath {
                moveTo(20f, 5f); horizontalLineTo(4f)
                curveToRelative(-1.1f, 0f, -1.99f, 0.9f, -1.99f, 2f)
                lineTo(2f, 17f)
                curveToRelative(0f, 1.1f, 0.9f, 2f, 2f, 2f)
                horizontalLineToRelative(16f)
                curveToRelative(1.1f, 0f, 2f, -0.9f, 2f, -2f)
                verticalLineTo(7f)
                curveToRelative(0f, -1.1f, -0.9f, -2f, -2f, -2f)
                close()
                moveTo(11f, 8f); horizontalLineToRelative(2f); verticalLineToRelative(2f); horizontalLineToRelative(-2f); close()
                moveTo(11f, 11f); horizontalLineToRelative(2f); verticalLineToRelative(2f); horizontalLineToRelative(-2f); close()
                moveTo(8f, 8f); horizontalLineToRelative(2f); verticalLineToRelative(2f); horizontalLineTo(8f); close()
                moveTo(8f, 11f); horizontalLineToRelative(2f); verticalLineToRelative(2f); horizontalLineTo(8f); close()
                moveTo(7f, 13f); horizontalLineTo(5f); verticalLineToRelative(-2f); horizontalLineToRelative(2f); close()
                moveTo(7f, 10f); horizontalLineTo(5f); verticalLineTo(8f); horizontalLineToRelative(2f); close()
                moveTo(16f, 17f); horizontalLineTo(8f); verticalLineToRelative(-2f); horizontalLineToRelative(8f); close()
                moveTo(16f, 13f); horizontalLineToRelative(-2f); verticalLineToRelative(-2f); horizontalLineToRelative(2f); close()
                moveTo(16f, 10f); horizontalLineToRelative(-2f); verticalLineTo(8f); horizontalLineToRelative(2f); close()
                moveTo(19f, 13f); horizontalLineToRelative(-2f); verticalLineToRelative(-2f); horizontalLineToRelative(2f); close()
                moveTo(19f, 10f); horizontalLineToRelative(-2f); verticalLineTo(8f); horizontalLineToRelative(2f); close()
            }
        }
    }

    /** New Year: sparkles. */
    val Celebration: ImageVector by lazy {
        materialIcon("Arc.Celebration") {
            materialPath {
                moveTo(19f, 9f); lineToRelative(1.25f, -2.75f); lineTo(23f, 5f); lineToRelative(-2.75f, -1.25f); lineTo(19f, 1f)
                lineToRelative(-1.25f, 2.75f); lineTo(15f, 5f); lineToRelative(2.75f, 1.25f); close()
                moveTo(11.5f, 9.5f); lineTo(9f, 4f); lineTo(6.5f, 9.5f); lineTo(1f, 12f); lineToRelative(5.5f, 2.5f); lineTo(9f, 20f)
                lineToRelative(2.5f, -5.5f); lineTo(17f, 12f); close()
                moveTo(19f, 15f); lineToRelative(-1.25f, 2.75f); lineTo(15f, 19f); lineToRelative(2.75f, 1.25f); lineTo(19f, 23f)
                lineToRelative(1.25f, -2.75f); lineTo(23f, 19f); lineToRelative(-2.75f, -1.25f); close()
            }
        }
    }

    /** Red Neo: a ring with a core. */
    val Target: ImageVector by lazy {
        materialIcon("Arc.Target") {
            materialPath {
                moveTo(12f, 2f)
                curveTo(6.48f, 2f, 2f, 6.48f, 2f, 12f)
                reflectiveCurveToRelative(4.48f, 10f, 10f, 10f)
                reflectiveCurveToRelative(10f, -4.48f, 10f, -10f)
                reflectiveCurveTo(17.52f, 2f, 12f, 2f)
                close()
                moveTo(12f, 20f)
                curveToRelative(-4.42f, 0f, -8f, -3.58f, -8f, -8f)
                reflectiveCurveToRelative(3.58f, -8f, 8f, -8f)
                reflectiveCurveToRelative(8f, 3.58f, 8f, 8f)
                reflectiveCurveToRelative(-3.58f, 8f, -8f, 8f)
                close()
                moveTo(12f, 7f)
                curveToRelative(-2.76f, 0f, -5f, 2.24f, -5f, 5f)
                reflectiveCurveToRelative(2.24f, 5f, 5f, 5f)
                reflectiveCurveToRelative(5f, -2.24f, 5f, -5f)
                reflectiveCurveToRelative(-2.24f, -5f, -5f, -5f)
                close()
            }
        }
    }

    /** All countries: a globe. */
    val Globe: ImageVector by lazy {
        materialIcon("Arc.Globe") {
            materialPath {
                moveTo(11.99f, 2f)
                curveTo(6.47f, 2f, 2f, 6.48f, 2f, 12f)
                reflectiveCurveToRelative(4.47f, 10f, 9.99f, 10f)
                curveTo(17.52f, 22f, 22f, 17.52f, 22f, 12f)
                reflectiveCurveTo(17.52f, 2f, 11.99f, 2f)
                close()
                moveTo(18.92f, 8f); horizontalLineToRelative(-2.95f)
                curveToRelative(-0.32f, -1.25f, -0.78f, -2.45f, -1.38f, -3.56f)
                curveToRelative(1.84f, 0.63f, 3.37f, 1.91f, 4.33f, 3.56f)
                close()
                moveTo(12f, 4.04f)
                curveToRelative(0.83f, 1.2f, 1.48f, 2.53f, 1.91f, 3.96f)
                horizontalLineToRelative(-3.82f)
                curveToRelative(0.43f, -1.43f, 1.08f, -2.76f, 1.91f, -3.96f)
                close()
                moveTo(4.26f, 14f)
                curveTo(4.1f, 13.36f, 4f, 12.69f, 4f, 12f)
                reflectiveCurveToRelative(0.1f, -1.36f, 0.26f, -2f)
                horizontalLineToRelative(3.38f)
                curveToRelative(-0.08f, 0.66f, -0.14f, 1.32f, -0.14f, 2f)
                reflectiveCurveToRelative(0.06f, 1.34f, 0.14f, 2f)
                horizontalLineTo(4.26f)
                close()
                moveTo(5.08f, 16f); horizontalLineToRelative(2.95f)
                curveToRelative(0.32f, 1.25f, 0.78f, 2.45f, 1.38f, 3.56f)
                curveToRelative(-1.84f, -0.63f, -3.37f, -1.9f, -4.33f, -3.56f)
                close()
                moveTo(8.03f, 8f); horizontalLineTo(5.08f)
                curveToRelative(0.96f, -1.66f, 2.49f, -2.93f, 4.33f, -3.56f)
                curveTo(8.81f, 5.55f, 8.35f, 6.75f, 8.03f, 8f)
                close()
                moveTo(12f, 19.96f)
                curveToRelative(-0.83f, -1.2f, -1.48f, -2.53f, -1.91f, -3.96f)
                horizontalLineToRelative(3.82f)
                curveToRelative(-0.43f, 1.43f, -1.08f, 2.76f, -1.91f, 3.96f)
                close()
                moveTo(14.34f, 14f); horizontalLineTo(9.66f)
                curveToRelative(-0.09f, -0.66f, -0.16f, -1.32f, -0.16f, -2f)
                reflectiveCurveToRelative(0.07f, -1.35f, 0.16f, -2f)
                horizontalLineToRelative(4.68f)
                curveToRelative(0.09f, 0.65f, 0.16f, 1.32f, 0.16f, 2f)
                reflectiveCurveToRelative(-0.07f, 1.34f, -0.16f, 2f)
                close()
                moveTo(14.59f, 19.56f)
                curveToRelative(0.6f, -1.11f, 1.06f, -2.31f, 1.38f, -3.56f)
                horizontalLineToRelative(2.95f)
                curveToRelative(-0.96f, 1.65f, -2.49f, 2.93f, -4.33f, 3.56f)
                close()
                moveTo(16.36f, 14f)
                curveToRelative(0.08f, -0.66f, 0.14f, -1.32f, 0.14f, -2f)
                reflectiveCurveToRelative(-0.06f, -1.34f, -0.14f, -2f)
                horizontalLineToRelative(3.38f)
                curveToRelative(0.16f, 0.64f, 0.26f, 1.31f, 0.26f, 2f)
                reflectiveCurveToRelative(-0.1f, 1.36f, -0.26f, 2f)
                horizontalLineToRelative(-3.38f)
                close()
            }
        }
    }

    /** Focus: an hourglass. */
    val Hourglass: ImageVector by lazy {
        materialIcon("Arc.Hourglass") {
            materialPath {
                moveTo(6f, 2f); verticalLineToRelative(6f); horizontalLineToRelative(0.01f); lineTo(6f, 8.01f); lineTo(10f, 12f)
                lineToRelative(-4f, 4f); lineToRelative(0.01f, 0.01f); horizontalLineTo(6f); verticalLineTo(22f); horizontalLineToRelative(12f)
                verticalLineToRelative(-5.99f); horizontalLineToRelative(-0.01f); lineTo(18f, 16f); lineToRelative(-4f, -4f); lineToRelative(4f, -3.99f)
                lineToRelative(-0.01f, -0.01f); horizontalLineTo(18f); verticalLineTo(2f); horizontalLineTo(6f)
                close()
                moveTo(16f, 16.5f); verticalLineTo(20f); horizontalLineTo(8f); verticalLineToRelative(-3.5f); lineToRelative(4f, -4f); close()
                moveTo(12f, 11.5f); lineToRelative(-4f, -4f); verticalLineTo(4f); horizontalLineToRelative(8f); verticalLineToRelative(3.5f); close()
            }
        }
    }

    /** A microphone. */
    val Mic: ImageVector by lazy {
        materialIcon("Arc.Mic") {
            materialPath {
                moveTo(12f, 14f)
                curveToRelative(1.66f, 0f, 2.99f, -1.34f, 2.99f, -3f)
                lineTo(15f, 5f)
                curveToRelative(0f, -1.66f, -1.34f, -3f, -3f, -3f)
                reflectiveCurveTo(9f, 3.34f, 9f, 5f)
                verticalLineToRelative(6f)
                curveToRelative(0f, 1.66f, 1.34f, 3f, 3f, 3f)
                close()
                moveTo(17.3f, 11f)
                curveToRelative(0f, 3f, -2.54f, 5.1f, -5.3f, 5.1f)
                reflectiveCurveTo(6.7f, 14f, 6.7f, 11f)
                horizontalLineTo(5f)
                curveToRelative(0f, 3.41f, 2.72f, 6.23f, 6f, 6.72f)
                verticalLineTo(21f); horizontalLineToRelative(2f); verticalLineToRelative(-3.28f)
                curveToRelative(3.28f, -0.48f, 6f, -3.3f, 6f, -6.72f)
                horizontalLineToRelative(-1.7f)
                close()
            }
        }
    }

    /** A hand torch. */
    val Flashlight: ImageVector by lazy {
        materialIcon("Arc.Flashlight") {
            materialPath {
                moveTo(6f, 2f); horizontalLineToRelative(12f); verticalLineToRelative(3f); horizontalLineTo(6f); close()
                moveTo(6f, 7f); horizontalLineToRelative(12f); verticalLineToRelative(2f); lineToRelative(-3f, 4f); verticalLineToRelative(9f)
                horizontalLineTo(9f); verticalLineToRelative(-9f); lineTo(6f, 9f); close()
                moveTo(12f, 13f)
                curveToRelative(-0.83f, 0f, -1.5f, 0.67f, -1.5f, 1.5f)
                reflectiveCurveTo(11.17f, 16f, 12f, 16f)
                reflectiveCurveToRelative(1.5f, -0.67f, 1.5f, -1.5f)
                reflectiveCurveTo(12.83f, 13f, 12f, 13f)
                close()
            }
        }
    }

    /** A megaphone. */
    val Campaign: ImageVector by lazy {
        materialIcon("Arc.Campaign") {
            materialPath {
                moveTo(18f, 11f); verticalLineToRelative(2f); horizontalLineToRelative(4f); verticalLineToRelative(-2f); close()
                moveTo(16f, 17.61f)
                curveToRelative(0.96f, 0.71f, 2.21f, 1.65f, 3.2f, 2.39f)
                curveToRelative(0.4f, -0.53f, 0.8f, -1.07f, 1.2f, -1.6f)
                curveToRelative(-0.99f, -0.74f, -2.24f, -1.68f, -3.2f, -2.4f)
                curveToRelative(-0.4f, 0.54f, -0.8f, 1.08f, -1.2f, 1.61f)
                close()
                moveTo(20.4f, 5.6f)
                curveToRelative(-0.4f, -0.53f, -0.8f, -1.07f, -1.2f, -1.6f)
                curveToRelative(-0.99f, 0.74f, -2.24f, 1.68f, -3.2f, 2.4f)
                curveToRelative(0.4f, 0.53f, 0.8f, 1.07f, 1.2f, 1.6f)
                curveToRelative(0.96f, -0.72f, 2.21f, -1.65f, 3.2f, -2.4f)
                close()
                moveTo(4f, 9f)
                curveToRelative(-1.1f, 0f, -2f, 0.9f, -2f, 2f)
                verticalLineToRelative(2f)
                curveToRelative(0f, 1.1f, 0.9f, 2f, 2f, 2f)
                horizontalLineToRelative(1f); verticalLineToRelative(4f); horizontalLineToRelative(2f); verticalLineToRelative(-4f)
                horizontalLineToRelative(1f); lineToRelative(5f, 3f); verticalLineTo(6f); lineTo(8f, 9f); horizontalLineTo(4f)
                close()
                moveTo(15.5f, 12f)
                curveToRelative(0f, -1.33f, -0.58f, -2.53f, -1.5f, -3.35f)
                verticalLineToRelative(6.69f)
                curveToRelative(0.92f, -0.81f, 1.5f, -2.01f, 1.5f, -3.34f)
                close()
            }
        }
    }

    /** An open book. */
    val MenuBook: ImageVector by lazy {
        materialIcon("Arc.MenuBook") {
            materialPath {
                moveTo(21f, 5f)
                curveToRelative(-1.11f, -0.35f, -2.33f, -0.5f, -3.5f, -0.5f)
                curveToRelative(-1.95f, 0f, -4.05f, 0.4f, -5.5f, 1.5f)
                curveToRelative(-1.45f, -1.1f, -3.55f, -1.5f, -5.5f, -1.5f)
                reflectiveCurveTo(2.45f, 4.9f, 1f, 6f)
                verticalLineToRelative(14.65f)
                curveToRelative(0f, 0.25f, 0.25f, 0.5f, 0.5f, 0.5f)
                curveToRelative(0.1f, 0f, 0.15f, -0.05f, 0.25f, -0.05f)
                curveTo(3.1f, 20.45f, 5.05f, 20f, 6.5f, 20f)
                curveToRelative(1.95f, 0f, 4.05f, 0.4f, 5.5f, 1.5f)
                curveToRelative(1.35f, -0.85f, 3.8f, -1.5f, 5.5f, -1.5f)
                curveToRelative(1.65f, 0f, 3.35f, 0.3f, 4.75f, 1.05f)
                curveToRelative(0.1f, 0.05f, 0.15f, 0.05f, 0.25f, 0.05f)
                curveToRelative(0.25f, 0f, 0.5f, -0.25f, 0.5f, -0.5f)
                verticalLineTo(6f)
                curveToRelative(-0.6f, -0.45f, -1.25f, -0.75f, -2f, -1f)
                close()
                moveTo(21f, 18.5f)
                curveToRelative(-1.1f, -0.35f, -2.3f, -0.5f, -3.5f, -0.5f)
                curveToRelative(-1.7f, 0f, -4.15f, 0.65f, -5.5f, 1.5f)
                verticalLineTo(8f)
                curveToRelative(1.35f, -0.85f, 3.8f, -1.5f, 5.5f, -1.5f)
                curveToRelative(1.2f, 0f, 2.4f, 0.15f, 3.5f, 0.5f)
                verticalLineToRelative(11.5f)
                close()
            }
        }
    }

    /** A full battery. */
    val BatteryFull: ImageVector by lazy {
        materialIcon("Arc.BatteryFull") {
            materialPath {
                moveTo(15.67f, 4f); horizontalLineTo(14f); verticalLineTo(2f); horizontalLineToRelative(-4f); verticalLineToRelative(2f)
                horizontalLineTo(8.33f)
                curveTo(7.6f, 4f, 7f, 4.6f, 7f, 5.33f)
                verticalLineToRelative(15.33f)
                curveTo(7f, 21.4f, 7.6f, 22f, 8.33f, 22f)
                horizontalLineToRelative(7.33f)
                curveToRelative(0.74f, 0f, 1.34f, -0.6f, 1.34f, -1.33f)
                verticalLineTo(5.33f)
                curveTo(17f, 4.6f, 16.4f, 4f, 15.67f, 4f)
                close()
            }
        }
    }

    /** A key (your own AI key). */
    val Key: ImageVector by lazy {
        materialIcon("Arc.Key") {
            materialPath {
                moveTo(12.65f, 10f)
                curveTo(11.83f, 7.67f, 9.61f, 6f, 7f, 6f)
                curveToRelative(-3.31f, 0f, -6f, 2.69f, -6f, 6f)
                reflectiveCurveToRelative(2.69f, 6f, 6f, 6f)
                curveToRelative(2.61f, 0f, 4.83f, -1.67f, 5.65f, -4f)
                horizontalLineTo(17f); verticalLineToRelative(4f); horizontalLineToRelative(4f); verticalLineToRelative(-4f)
                horizontalLineToRelative(2f); verticalLineToRelative(-4f); horizontalLineTo(12.65f)
                close()
                moveTo(7f, 14f)
                curveToRelative(-1.1f, 0f, -2f, -0.9f, -2f, -2f)
                reflectiveCurveToRelative(0.9f, -2f, 2f, -2f)
                reflectiveCurveToRelative(2f, 0.9f, 2f, 2f)
                reflectiveCurveToRelative(-0.9f, 2f, -2f, 2f)
                close()
            }
        }
    }

    /** A finger on a surface (long-press). */
    val TouchApp: ImageVector by lazy {
        materialIcon("Arc.TouchApp") {
            materialPath {
                moveTo(9f, 11.24f); verticalLineTo(7.5f)
                curveTo(9f, 6.12f, 10.12f, 5f, 11.5f, 5f)
                reflectiveCurveTo(14f, 6.12f, 14f, 7.5f)
                verticalLineToRelative(3.74f)
                curveToRelative(1.21f, -0.81f, 2f, -2.18f, 2f, -3.74f)
                curveTo(16f, 5.01f, 13.99f, 3f, 11.5f, 3f)
                reflectiveCurveTo(7f, 5.01f, 7f, 7.5f)
                curveToRelative(0f, 1.56f, 0.79f, 2.93f, 2f, 3.74f)
                close()
                moveTo(18.84f, 15.87f)
                lineToRelative(-4.54f, -2.26f)
                curveToRelative(-0.17f, -0.07f, -0.35f, -0.11f, -0.54f, -0.11f)
                horizontalLineTo(13f); verticalLineToRelative(-6f)
                curveToRelative(0f, -0.83f, -0.67f, -1.5f, -1.5f, -1.5f)
                reflectiveCurveTo(10f, 6.67f, 10f, 7.5f)
                verticalLineToRelative(10.74f)
                curveToRelative(-3.6f, -0.76f, -3.54f, -0.75f, -3.67f, -0.75f)
                curveToRelative(-0.31f, 0f, -0.59f, 0.13f, -0.79f, 0.33f)
                lineToRelative(-0.79f, 0.8f); lineToRelative(4.94f, 4.94f)
                curveToRelative(0.27f, 0.27f, 0.65f, 0.44f, 1.06f, 0.44f)
                horizontalLineToRelative(6.79f)
                curveToRelative(0.75f, 0f, 1.33f, -0.55f, 1.44f, -1.28f)
                lineToRelative(0.75f, -5.27f)
                curveToRelative(0.01f, -0.07f, 0.02f, -0.14f, 0.02f, -0.2f)
                curveToRelative(0f, -0.62f, -0.38f, -1.16f, -0.91f, -1.38f)
                close()
            }
        }
    }

    /** Swipe up. */
    val ArrowUp: ImageVector by lazy {
        materialIcon("Arc.ArrowUp") {
            materialPath {
                moveTo(4f, 12f); lineToRelative(1.41f, 1.41f); lineTo(11f, 7.83f); verticalLineTo(20f); horizontalLineToRelative(2f)
                verticalLineTo(7.83f); lineToRelative(5.58f, 5.59f); lineTo(20f, 12f); lineToRelative(-8f, -8f); lineToRelative(-8f, 8f)
                close()
            }
        }
    }

    /** Eject: back to the stock launcher. */
    val Eject: ImageVector by lazy {
        materialIcon("Arc.Eject") {
            materialPath {
                moveTo(5f, 17f); horizontalLineToRelative(14f); verticalLineToRelative(2f); horizontalLineTo(5f); close()
                moveTo(12f, 5f); lineTo(5.33f, 15f); horizontalLineToRelative(13.34f); close()
            }
        }
    }

    /** Widgets: three tiles and a diamond. */
    val Widgets: ImageVector by lazy {
        materialIcon("Arc.Widgets") {
            materialPath {
                moveTo(16.66f, 4.52f); lineToRelative(2.83f, 2.83f); lineToRelative(-2.83f, 2.83f); lineToRelative(-2.83f, -2.83f); close()
                moveTo(9f, 5f); verticalLineToRelative(4f); horizontalLineTo(5f); verticalLineTo(5f); close()
                moveTo(19f, 15f); verticalLineToRelative(4f); horizontalLineToRelative(-4f); verticalLineToRelative(-4f); close()
                moveTo(9f, 15f); verticalLineToRelative(4f); horizontalLineTo(5f); verticalLineToRelative(-4f); close()
                moveTo(16.66f, 1.69f); lineTo(11f, 7.34f); lineTo(16.66f, 13f); lineToRelative(5.66f, -5.66f); close()
                moveTo(11f, 3f); horizontalLineTo(3f); verticalLineToRelative(8f); horizontalLineToRelative(8f); close()
                moveTo(21f, 13f); horizontalLineToRelative(-8f); verticalLineToRelative(8f); horizontalLineToRelative(8f); close()
                moveTo(11f, 13f); horizontalLineTo(3f); verticalLineToRelative(8f); horizontalLineToRelative(8f); close()
            }
        }
    }

    /** Upload: what is sent to the provider. */
    val Upload: ImageVector by lazy {
        materialIcon("Arc.Upload") {
            materialPath {
                moveTo(9f, 16f); horizontalLineToRelative(6f); verticalLineToRelative(-6f); horizontalLineToRelative(4f); lineToRelative(-7f, -7f)
                lineToRelative(-7f, 7f); horizontalLineToRelative(4f); close()
                moveTo(5f, 18f); horizontalLineToRelative(14f); verticalLineToRelative(2f); horizontalLineTo(5f); close()
            }
        }
    }

    /** Cost: a coin. */
    val Coin: ImageVector by lazy {
        materialIcon("Arc.Coin") {
            materialPath {
                moveTo(12f, 2f)
                curveTo(6.48f, 2f, 2f, 6.48f, 2f, 12f)
                reflectiveCurveToRelative(4.48f, 10f, 10f, 10f)
                reflectiveCurveToRelative(10f, -4.48f, 10f, -10f)
                reflectiveCurveTo(17.52f, 2f, 12f, 2f)
                close()
                moveTo(12f, 20f)
                curveToRelative(-4.41f, 0f, -8f, -3.59f, -8f, -8f)
                reflectiveCurveToRelative(3.59f, -8f, 8f, -8f)
                reflectiveCurveToRelative(8f, 3.59f, 8f, 8f)
                reflectiveCurveToRelative(-3.59f, 8f, -8f, 8f)
                close()
                moveTo(12.31f, 11.14f)
                curveToRelative(-1.77f, -0.45f, -2.34f, -0.94f, -2.34f, -1.67f)
                curveToRelative(0f, -0.84f, 0.79f, -1.43f, 2.1f, -1.43f)
                curveToRelative(1.38f, 0f, 1.9f, 0.66f, 1.94f, 1.64f)
                horizontalLineToRelative(1.71f)
                curveToRelative(-0.05f, -1.34f, -0.87f, -2.57f, -2.49f, -2.97f)
                verticalLineTo(5f); horizontalLineToRelative(-2.34f); verticalLineToRelative(1.69f)
                curveToRelative(-1.51f, 0.32f, -2.72f, 1.3f, -2.72f, 2.81f)
                curveToRelative(0f, 1.79f, 1.49f, 2.69f, 3.66f, 3.21f)
                curveToRelative(1.95f, 0.46f, 2.34f, 1.15f, 2.34f, 1.87f)
                curveToRelative(0f, 0.53f, -0.39f, 1.39f, -2.1f, 1.39f)
                curveToRelative(-1.6f, 0f, -2.23f, -0.72f, -2.32f, -1.64f)
                horizontalLineTo(8.04f)
                curveToRelative(0.1f, 1.7f, 1.36f, 2.66f, 2.86f, 2.97f)
                verticalLineTo(19f); horizontalLineToRelative(2.34f); verticalLineToRelative(-1.67f)
                curveToRelative(1.52f, -0.29f, 2.72f, -1.16f, 2.73f, -2.77f)
                curveToRelative(-0.01f, -2.2f, -1.9f, -2.96f, -3.66f, -3.42f)
                close()
            }
        }
    }

    // --- Header telemetry (battery bolt, storage, network) -------------------------------------

    /** Charging: a bolt beside the battery level. */
    val Bolt: ImageVector by lazy { pathIcon("Arc.Bolt", "M11 21h-1l1-7H7.5c-.88 0-.33-.75-.31-.78C8.48 10.94 10.42 7.54 13 3h1l-1 7h3.5c.49 0 .56.33.47.51C12.96 17.55 11 21 11 21z") }

    /** Storage: three stacked drives. */
    val Storage: ImageVector by lazy { pathIcon("Arc.Storage", "M2 20h20v-4H2v4zm2-3h2v2H4v-2zM2 4v4h20V4H2zm4 3H4V5h2v2zm-4 7h20v-4H2v4zm2-3h2v2H4v-2z") }

    /** Wi-Fi: three arcs over a dot. */
    val Wifi: ImageVector by lazy { pathIcon("Arc.Wifi", "M1 9l2 2c4.97-4.97 13.03-4.97 18 0l2-2C16.93 2.93 7.08 2.93 1 9zm8 8l3 3 3-3c-1.65-1.66-4.34-1.66-6 0zm-4-4l2 2c2.76-2.76 7.24-2.76 10 0l2-2C15.14 9.14 8.87 9.14 5 13z") }

    /** Mobile data: three signal bars. */
    val Cell: ImageVector by lazy { pathIcon("Arc.Cell", "M17 4h3v16h-3zM5 14h3v6H5zm6-5h3v11h-3z") }

    // --- Trust: reporting, privacy, disclosures -------------------------------------------------

    /** "Report this answer": an outlined flag. */
    val ReportFlag: ImageVector by lazy { pathIcon("Arc.ReportFlag", "M14 6l-1-2H5v17h2v-7h5l1 2h7V6h-6zm4 8h-4l-1-2H7V6h5l1 2h5v6z") }

    /** Privacy: a half-filled shield. */
    val PrivacyShield: ImageVector by lazy {
        pathIcon("Arc.PrivacyShield", "M12 1L3 5v6c0 5.55 3.84 10.74 9 12 5.16-1.26 9-6.45 9-12V5l-9-4zm0 10.99h7c-.53 4.12-3.28 7.79-7 8.94V12H5V6.3l7-3.11v8.8z")
    }

    /** Android's accessibility figure, for the accessibility-service disclosure. */
    val AccessibilityPerson: ImageVector by lazy {
        pathIcon("Arc.AccessibilityPerson", "M12 2c1.1 0 2 .9 2 2s-.9 2-2 2-2-.9-2-2 .9-2 2-2zm9 7h-6v13h-2v-6h-2v6H9V9H3V7h18v2z")
    }

    /** Opens outside the app (the browser, the mail app). */
    val OpenExternal: ImageVector by lazy {
        pathIcon("Arc.OpenExternal", "M19 19H5V5h7V3H5c-1.11 0-2 .9-2 2v14c0 1.1.89 2 2 2h14c1.1 0 2-.9 2-2v-7h-2v7zM14 3v2h3.59l-9.83 9.83 1.41 1.41L19 6.41V10h2V3h-7z")
    }

    // --- Contacts on the arc ---------------------------------------------------------------------

    /** Contacts: a person on an address card between two rules. */
    val Contacts: ImageVector by lazy {
        pathIcon("Arc.Contacts", "M20 0H4v2h16V0zM4 24h16v-2H4v2zM20 4H4c-1.1 0-2 .9-2 2v12c0 1.1.9 2 2 2h16c1.1 0 2-.9 2-2V6c0-1.1-.9-2-2-2zm-8 2.75c1.24 0 2.25 1.01 2.25 2.25s-1.01 2.25-2.25 2.25S9.75 10.24 9.75 9 10.76 6.75 12 6.75zM17 17H7v-1.5c0-1.67 3.33-2.5 5-2.5s5 .83 5 2.5V17z")
    }

    /** Open contact: a person in a frame. */
    val ContactCard: ImageVector by lazy {
        pathIcon("Arc.ContactCard", "M3 5v14c0 1.1.89 2 2 2h14c1.1 0 2-.9 2-2V5c0-1.1-.9-2-2-2H5c-1.11 0-2 .9-2 2zm12 4c0 1.66-1.34 3-3 3s-3-1.34-3-3 1.34-3 3-3 3 1.34 3 3zm-9 8c0-2 4-3.1 6-3.1s6 1.1 6 3.1v1H6v-1z")
    }

    /** Message: a speech bubble with three dots. */
    val Sms: ImageVector by lazy {
        pathIcon("Arc.Sms", "M20 2H4c-1.1 0-1.99.9-1.99 2L2 22l4-4h14c1.1 0 2-.9 2-2V4c0-1.1-.9-2-2-2zM9 11H7V9h2v2zm4 0h-2V9h2v2zm4 0h-2V9h2v2z")
    }

    /** A chat app (WhatsApp): two overlapping bubbles, no brand mark. */
    val Chat: ImageVector by lazy {
        pathIcon("Arc.Chat", "M21 6h-2v9H6v2c0 .55.45 1 1 1h11l4 4V7c0-.55-.45-1-1-1zm-4 6V3c0-.55-.45-1-1-1H3c-.55 0-1 .45-1 1v14l4-4h10c.55 0 1-.45 1-1z")
    }

    /** Video call: a camera. */
    val Videocam: ImageVector by lazy {
        pathIcon("Arc.Videocam", "M17 10.5V7c0-.55-.45-1-1-1H4c-.55 0-1 .45-1 1v10c0 .55.45 1 1 1h12c.55 0 1-.45 1-1v-3.5l4 4v-11l-4 4z")
    }

    /** The dialer: a 3x4 keypad. */
    val Dialpad: ImageVector by lazy {
        pathIcon("Arc.Dialpad", "M12 19c-1.1 0-2 .9-2 2s.9 2 2 2 2-.9 2-2-.9-2-2-2zM6 1c-1.1 0-2 .9-2 2s.9 2 2 2 2-.9 2-2-.9-2-2-2zm0 6c-1.1 0-2 .9-2 2s.9 2 2 2 2-.9 2-2-.9-2-2-2zm0 6c-1.1 0-2 .9-2 2s.9 2 2 2 2-.9 2-2-.9-2-2-2zm12-8c1.1 0 2-.9 2-2s-.9-2-2-2-2 .9-2 2 .9 2 2 2zm-6 8c-1.1 0-2 .9-2 2s.9 2 2 2 2-.9 2-2-.9-2-2-2zm6 0c-1.1 0-2 .9-2 2s.9 2 2 2 2-.9 2-2-.9-2-2-2zm0-6c-1.1 0-2 .9-2 2s.9 2 2 2 2-.9 2-2-.9-2-2-2zm-6 0c-1.1 0-2 .9-2 2s.9 2 2 2 2-.9 2-2-.9-2-2-2zm0-6c-1.1 0-2 .9-2 2s.9 2 2 2 2-.9 2-2-.9-2-2-2z")
    }

    /** A filled glyph from SVG path data on the 24dp grid (tinted at use). */
    private fun pathIcon(name: String, d: String): ImageVector = ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f)
        .addPath(addPathNodes(d), fill = SolidColor(Color.Black))
        .build()
}
