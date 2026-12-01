// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.create

import io.github.lucacraft89.mira.core.qrgen.DotShape
import io.github.lucacraft89.mira.core.qrgen.EcLevel
import io.github.lucacraft89.mira.core.qrgen.EyeBallShape
import io.github.lucacraft89.mira.core.qrgen.EyeFrameShape
import io.github.lucacraft89.mira.core.qrgen.GradientKind
import io.github.lucacraft89.mira.core.qrgen.QrEncoder
import io.github.lucacraft89.mira.core.qrgen.QrGeometry
import io.github.lucacraft89.mira.core.qrgen.QrGradient
import io.github.lucacraft89.mira.core.qrgen.QrLogo
import io.github.lucacraft89.mira.core.qrgen.QrMatrix
import io.github.lucacraft89.mira.core.qrgen.QrScene
import io.github.lucacraft89.mira.core.qrgen.QrStyle
import io.github.lucacraft89.mira.core.qrgen.QrDecoder
import io.github.lucacraft89.mira.core.qrgen.ScannabilityGuard
import io.github.lucacraft89.mira.core.qrgen.ScannabilityResult

/**
 * Centre-logo parameters. The bitmap itself lives with the UI; [aspect] is width / height of
 * that bitmap. [size] is the length of the longer logo side as a fraction of the data region.
 */
data class LogoDraft(
    val aspect: Float = 1f,
    val size: Float = 0.2f,
    val padding: Float = 0.02f,
) {
    fun toQrLogo(): QrLogo {
        val a = aspect.coerceIn(0.1f, 10f)
        val s = size.coerceIn(SIZE_MIN, SIZE_MAX)
        val w = if (a >= 1f) s else s * a
        val h = if (a >= 1f) s / a else s
        return QrLogo(HANDLE, w.coerceIn(0.01f, 1f), h.coerceIn(0.01f, 1f), padding.coerceIn(PADDING_MIN, PADDING_MAX))
    }

    companion object {
        const val HANDLE = "logo"
        const val SIZE_MIN = 0.08f
        const val SIZE_MAX = 0.30f
        const val PADDING_MIN = 0f
        const val PADDING_MAX = 0.08f
    }
}

/** Everything the user can edit in the Create screen. Immutable; the UI copies it. */
data class CreateDraft(
    val type: CreateType = CreateType.URL,
    val form: CreateForm = CreateForm(),
    val ec: EcLevel = EcLevel.M,
    val foreground: Int = 0xFF000000.toInt(),
    val background: Int = 0xFFFFFFFF.toInt(),
    val gradientEnabled: Boolean = false,
    val gradientKind: GradientKind = GradientKind.LINEAR,
    val gradientStart: Int = 0xFF000000.toInt(),
    val gradientEnd: Int = 0xFF3F51B5.toInt(),
    val gradientAngle: Float = 45f,
    val dotShape: DotShape = DotShape.SQUARE,
    val eyeFrameShape: EyeFrameShape = EyeFrameShape.SQUARE,
    val eyeBallShape: EyeBallShape = EyeBallShape.SQUARE,
    val quietZone: Int = 4,
    val logo: LogoDraft? = null,
) {
    /** The EC level actually used: always H while a logo is set. */
    val effectiveEc: EcLevel get() = if (logo != null) EcLevel.H else ec

    fun toStyle(): QrStyle = QrStyle(
        foreground = foreground,
        background = background,
        gradient = if (gradientEnabled) QrGradient(gradientKind, gradientStart, gradientEnd, gradientAngle) else null,
        dotShape = dotShape,
        eyeFrameShape = eyeFrameShape,
        eyeBallShape = eyeBallShape,
        logo = logo?.toQrLogo(),
        quietZoneModules = quietZone,
    )

    /**
     * Applies a saved look. The current logo is kept (presets never store images) and the EC
     * level is left alone.
     */
    fun withStyle(style: QrStyle): CreateDraft = copy(
        foreground = style.foreground,
        background = style.background,
        gradientEnabled = style.gradient != null,
        gradientKind = style.gradient?.kind ?: gradientKind,
        gradientStart = style.gradient?.startColor ?: gradientStart,
        gradientEnd = style.gradient?.endColor ?: gradientEnd,
        gradientAngle = style.gradient?.angleDegrees ?: gradientAngle,
        dotShape = style.dotShape,
        eyeFrameShape = style.eyeFrameShape,
        eyeBallShape = style.eyeBallShape,
        quietZone = style.quietZoneModules,
    )

    /** Draft for text arriving from the share sheet: a plain URL or plain text. */
    companion object {
        fun forSharedText(text: String, style: QrStyle? = null): CreateDraft {
            val type = CreateType.detect(text)
            val base = CreateDraft(
                type = type,
                form = if (type == CreateType.URL) CreateForm(url = text.trim()) else CreateForm(text = text),
            )
            return if (style != null) base.withStyle(style) else base
        }
    }
}

sealed interface BuildOutcome {
    /** No valid payload yet (missing / invalid fields). */
    data class Invalid(val errors: List<FormError>) : BuildOutcome

    /** The payload does not fit in any QR code. */
    data object TooLong : BuildOutcome

    data class Ready(
        val type: CreateType,
        val text: String,
        val matrix: QrMatrix,
        val style: QrStyle,
        val scene: QrScene,
    ) : BuildOutcome
}

/** Pure glue: draft -> payload -> matrix -> scene. */
object DraftBuilder {
    fun build(draft: CreateDraft): BuildOutcome {
        val text = when (val p = FormValidator.payload(draft.type, draft.form)) {
            is PayloadResult.Invalid -> return BuildOutcome.Invalid(p.errors)
            is PayloadResult.Valid -> p.text
        }
        val style = draft.toStyle()
        val matrix = try {
            QrEncoder.encode(text, draft.ec, style.quietZoneModules, style.logo)
        } catch (e: IllegalArgumentException) {
            return BuildOutcome.TooLong
        }
        return BuildOutcome.Ready(draft.type, text, matrix, style, QrGeometry.scene(matrix, style))
    }
}

/** Scannability guard state as shown in the UI. */
sealed interface GuardUiState {
    /** Nothing to check (no valid payload). */
    data object Idle : GuardUiState

    /** An edit happened and the debounced check has not finished. */
    data object Checking : GuardUiState

    data class Done(val result: ScannabilityResult) : GuardUiState
}

/** When and how the guard runs. */
object GuardPolicy {
    /** Quiet period after the last edit before the (comparatively expensive) check starts. */
    const val DEBOUNCE_MS = 350L

    /** Only a valid payload is worth checking. */
    fun shouldCheck(outcome: BuildOutcome): Boolean = outcome is BuildOutcome.Ready

    /** UI state to show immediately when [outcome] changes, before the debounced result. */
    fun immediateState(outcome: BuildOutcome): GuardUiState =
        if (shouldCheck(outcome)) GuardUiState.Checking else GuardUiState.Idle

    /** Runs the guard; a failing decoder or renderer never throws into the UI. */
    fun run(outcome: BuildOutcome.Ready, decoder: QrDecoder): GuardUiState =
        try {
            GuardUiState.Done(ScannabilityGuard.check(outcome.matrix, outcome.style, decoder))
        } catch (e: Exception) {
            GuardUiState.Idle
        }
}
