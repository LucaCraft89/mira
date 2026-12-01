// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.scan

import androidx.annotation.StringRes
import io.github.lucacraft89.mira.R
import io.github.lucacraft89.mira.core.parser.LinkWarning

@StringRes
internal fun ScanMessage.stringRes(): Int = when (this) {
    ScanMessage.NO_APP_FOR_ACTION -> R.string.msg_no_app
    ScanMessage.COPIED -> R.string.msg_copied
    ScanMessage.PASSWORD_COPIED -> R.string.msg_password_copied
    ScanMessage.WEP_PASSWORD_COPIED -> R.string.msg_wep_copied
    ScanMessage.WIFI_FAILED -> R.string.msg_wifi_failed
    ScanMessage.NO_AUTHENTICATOR -> R.string.msg_no_authenticator
    ScanMessage.NO_PASSKEY_HANDLER -> R.string.msg_no_passkey
    ScanMessage.LINK_BLOCKED -> R.string.msg_blocked
    ScanMessage.NO_CODE_IN_IMAGE -> R.string.msg_no_code_in_image
    ScanMessage.IMAGE_FAILED -> R.string.msg_image_failed
}

@StringRes
internal fun DockAction.stringRes(): Int = when (this) {
    DockAction.OPEN_LINK -> R.string.action_open
    DockAction.CONNECT_WIFI -> R.string.action_connect
    DockAction.COPY_PASSWORD -> R.string.action_copy_password
    DockAction.ADD_CONTACT -> R.string.action_add_contact
    DockAction.ADD_TO_CALENDAR -> R.string.action_add_event
    DockAction.CALL -> R.string.action_call
    DockAction.MESSAGE -> R.string.action_message
    DockAction.EMAIL -> R.string.action_email
    DockAction.OPEN_MAP -> R.string.action_open_map
    DockAction.PAY -> R.string.action_pay
    DockAction.ADD_AUTHENTICATOR -> R.string.action_add_authenticator
    DockAction.COPY -> R.string.action_copy
}

@StringRes
internal fun TypeLabel.stringRes(): Int = when (this) {
    TypeLabel.LINK -> R.string.type_link
    TypeLabel.WIFI -> R.string.type_wifi
    TypeLabel.CONTACT -> R.string.type_contact
    TypeLabel.CALENDAR -> R.string.type_calendar
    TypeLabel.PHONE -> R.string.type_phone
    TypeLabel.SMS -> R.string.type_sms
    TypeLabel.EMAIL -> R.string.type_email
    TypeLabel.GEO -> R.string.type_geo
    TypeLabel.PAYMENT -> R.string.type_payment
    TypeLabel.OTP -> R.string.type_otp
    TypeLabel.PASSKEY -> R.string.type_passkey
    TypeLabel.TEXT -> R.string.type_text
    TypeLabel.BARCODE -> R.string.type_barcode
}

@StringRes
internal fun LinkWarning.stringRes(): Int = when (this) {
    LinkWarning.PUNYCODE_OR_LOOKALIKE -> R.string.warn_lookalike
    LinkWarning.RAW_IP_HOST -> R.string.warn_raw_ip
    LinkWarning.INSECURE_HTTP -> R.string.warn_http
    LinkWarning.URL_SHORTENER -> R.string.warn_shortener
    LinkWarning.USERINFO_TRICK -> R.string.warn_userinfo
    LinkWarning.NON_WEB_SCHEME -> R.string.warn_non_web
    LinkWarning.BLOCKED_SCHEME -> R.string.msg_blocked
}

@StringRes
internal fun FieldKind.stringRes(): Int = when (this) {
    FieldKind.PASSWORD -> R.string.field_password
    FieldKind.SECURITY -> R.string.field_security
    FieldKind.HIDDEN_NETWORK -> R.string.field_hidden_network
    FieldKind.IBAN -> R.string.field_iban
    FieldKind.BENEFICIARY -> R.string.field_beneficiary
    FieldKind.AMOUNT -> R.string.field_amount
    FieldKind.BIC -> R.string.field_bic
    FieldKind.REFERENCE -> R.string.field_reference
    FieldKind.NETWORK -> R.string.field_network
    FieldKind.PHONE -> R.string.field_phone
    FieldKind.EMAIL -> R.string.field_email
    FieldKind.WHEN -> R.string.field_when
    FieldKind.LOCATION -> R.string.field_location
    FieldKind.FORMAT -> R.string.field_format
    FieldKind.MESSAGE -> R.string.field_message
}

@StringRes
internal fun DockNotice.stringRes(): Int = when (this) {
    DockNotice.IBAN_INVALID -> R.string.notice_iban_invalid
    DockNotice.WIFI_WEP -> R.string.notice_wep
    DockNotice.LINK_BLOCKED -> R.string.notice_blocked
    DockNotice.OTP_NEVER_SAVED -> R.string.notice_otp
}
