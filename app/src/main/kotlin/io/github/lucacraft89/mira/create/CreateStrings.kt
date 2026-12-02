// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.create

import androidx.annotation.StringRes
import io.github.lucacraft89.mira.R
import io.github.lucacraft89.mira.core.qrgen.DotShape
import io.github.lucacraft89.mira.core.qrgen.EyeBallShape
import io.github.lucacraft89.mira.core.qrgen.EyeFrameShape
import io.github.lucacraft89.mira.core.qrgen.GradientKind
import io.github.lucacraft89.mira.core.qrgen.ScanIssue
import io.github.lucacraft89.mira.core.qrgen.WifiAuth

@StringRes
internal fun CreateType.stringRes(): Int = when (this) {
    CreateType.URL -> R.string.create_type_url
    CreateType.TEXT -> R.string.create_type_text
    CreateType.WIFI -> R.string.create_type_wifi
    CreateType.CONTACT -> R.string.create_type_contact
    CreateType.EMAIL -> R.string.create_type_email
    CreateType.SMS -> R.string.create_type_sms
    CreateType.PHONE -> R.string.create_type_phone
    CreateType.LOCATION -> R.string.create_type_location
    CreateType.EVENT -> R.string.create_type_event
    CreateType.SEPA -> R.string.create_type_sepa
    CreateType.CRYPTO -> R.string.create_type_crypto
}

@StringRes
internal fun io.github.lucacraft89.mira.core.qrgen.CryptoCoin.stringRes(): Int = when (this) {
    io.github.lucacraft89.mira.core.qrgen.CryptoCoin.BITCOIN -> R.string.create_coin_bitcoin
    io.github.lucacraft89.mira.core.qrgen.CryptoCoin.LITECOIN -> R.string.create_coin_litecoin
    io.github.lucacraft89.mira.core.qrgen.CryptoCoin.BITCOIN_CASH -> R.string.create_coin_bitcoin_cash
    io.github.lucacraft89.mira.core.qrgen.CryptoCoin.DOGECOIN -> R.string.create_coin_dogecoin
    io.github.lucacraft89.mira.core.qrgen.CryptoCoin.ETHEREUM -> R.string.create_coin_ethereum
}

@StringRes
internal fun FormErrorKind.stringRes(): Int = when (this) {
    FormErrorKind.REQUIRED -> R.string.create_err_required
    FormErrorKind.INVALID_URL -> R.string.create_err_url
    FormErrorKind.INVALID_EMAIL -> R.string.create_err_email
    FormErrorKind.INVALID_PHONE -> R.string.create_err_phone
    FormErrorKind.WPA_PASSWORD_LENGTH -> R.string.create_err_wpa_length
    FormErrorKind.INVALID_LATITUDE -> R.string.create_err_latitude
    FormErrorKind.INVALID_LONGITUDE -> R.string.create_err_longitude
    FormErrorKind.END_BEFORE_START -> R.string.create_err_end_before_start
    FormErrorKind.INVALID_IBAN -> R.string.create_err_iban
    FormErrorKind.INVALID_BIC -> R.string.create_err_bic
    FormErrorKind.INVALID_AMOUNT -> R.string.create_err_amount
    FormErrorKind.INVALID_ADDRESS -> R.string.create_err_address
}

@StringRes
internal fun WifiAuth.stringRes(): Int = when (this) {
    WifiAuth.WPA -> R.string.create_wifi_wpa
    WifiAuth.WEP -> R.string.create_wifi_wep
    WifiAuth.NONE -> R.string.create_wifi_none
}

@StringRes
internal fun DotShape.stringRes(): Int = when (this) {
    DotShape.SQUARE -> R.string.create_shape_square
    DotShape.ROUNDED -> R.string.create_shape_rounded
    DotShape.CIRCLE -> R.string.create_shape_circle
    DotShape.DIAMOND -> R.string.create_shape_diamond
}

@StringRes
internal fun EyeFrameShape.stringRes(): Int = when (this) {
    EyeFrameShape.SQUARE -> R.string.create_shape_square
    EyeFrameShape.ROUNDED -> R.string.create_shape_rounded
    EyeFrameShape.CIRCLE -> R.string.create_shape_circle
}

@StringRes
internal fun EyeBallShape.stringRes(): Int = when (this) {
    EyeBallShape.SQUARE -> R.string.create_shape_square
    EyeBallShape.ROUNDED -> R.string.create_shape_rounded
    EyeBallShape.CIRCLE -> R.string.create_shape_circle
    EyeBallShape.DIAMOND -> R.string.create_shape_diamond
}

@StringRes
internal fun GradientKind.stringRes(): Int = when (this) {
    GradientKind.LINEAR -> R.string.create_gradient_linear
    GradientKind.RADIAL -> R.string.create_gradient_radial
}

@StringRes
internal fun ScanIssue.stringRes(): Int = when (this) {
    ScanIssue.LOW_CONTRAST -> R.string.create_issue_low_contrast
    ScanIssue.INVERTED -> R.string.create_issue_inverted
    ScanIssue.LOGO_TOO_LARGE -> R.string.create_issue_logo_large
    ScanIssue.LOGO_OVER_FINDER -> R.string.create_issue_logo_finder
    ScanIssue.LOGO_EC_TOO_LOW -> R.string.create_issue_logo_ec
    ScanIssue.SMALL_QUIET_ZONE -> R.string.create_issue_quiet
    ScanIssue.DECODE_FAILED -> R.string.create_issue_decode_failed
    ScanIssue.DECODE_MISMATCH -> R.string.create_issue_decode_mismatch
}

@StringRes
internal fun CreateMessage.stringRes(): Int = when (this) {
    CreateMessage.SAVED_TO_HISTORY -> R.string.create_msg_saved_history
    CreateMessage.FILE_SAVED -> R.string.create_msg_file_saved
    CreateMessage.EXPORT_FAILED -> R.string.create_msg_export_failed
    CreateMessage.OUT_OF_MEMORY -> R.string.create_msg_oom
    CreateMessage.NO_APP_TO_SHARE -> R.string.create_msg_no_app
    CreateMessage.PRESET_SAVED -> R.string.create_msg_preset_saved
    CreateMessage.PRESET_NAME_REQUIRED -> R.string.create_msg_preset_name
    CreateMessage.LOGO_FAILED -> R.string.create_msg_logo_failed
}

/** Errors to show next to fields: "required" only once the user tried to save. */
object FormErrors {
    fun visible(errors: List<FormError>, showRequired: Boolean): Map<FormField, FormErrorKind> =
        errors.filter { showRequired || it.kind != FormErrorKind.REQUIRED }.associate { it.field to it.kind }
}
