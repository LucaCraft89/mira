// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.create

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import io.github.lucacraft89.mira.R
import io.github.lucacraft89.mira.core.qrgen.CryptoCoin
import io.github.lucacraft89.mira.core.qrgen.WifiAuth
import androidx.compose.material3.OutlinedButton
import androidx.compose.ui.platform.LocalContext
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/** Type chips. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TypeSelector(selected: CreateType, onSelect: (CreateType) -> Unit, modifier: Modifier = Modifier) {
    FlowRow(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        CreateType.entries.forEach { t ->
            FilterChip(
                selected = t == selected,
                onClick = { onSelect(t) },
                label = { Text(stringResource(t.stringRes())) },
            )
        }
    }
}

/** The form for the selected type. [errors] already filtered for display. */
@Composable
fun FormEditor(
    type: CreateType,
    form: CreateForm,
    errors: Map<FormField, FormErrorKind>,
    onForm: (CreateForm) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        when (type) {
            CreateType.URL -> Field(
                form.url, { onForm(form.copy(url = it)) }, R.string.create_f_url, errors[FormField.URL],
                keyboard = KeyboardType.Uri, caps = KeyboardCapitalization.None,
            )
            CreateType.TEXT -> Field(
                form.text, { onForm(form.copy(text = it)) }, R.string.create_f_text, errors[FormField.TEXT],
                singleLine = false, minLines = 3,
            )
            CreateType.WIFI -> {
                Field(
                    form.wifiSsid, { onForm(form.copy(wifiSsid = it)) }, R.string.create_f_ssid, errors[FormField.WIFI_SSID],
                    caps = KeyboardCapitalization.None,
                )
                Text(stringResource(R.string.create_f_security), style = MaterialTheme.typography.labelLarge)
                FlowRowChips {
                    WifiAuth.entries.forEach { a ->
                        FilterChip(
                            selected = a == form.wifiAuth,
                            onClick = { onForm(form.copy(wifiAuth = a)) },
                            label = { Text(stringResource(a.stringRes())) },
                        )
                    }
                }
                if (form.wifiAuth != WifiAuth.NONE) {
                    Field(
                        form.wifiPassword, { onForm(form.copy(wifiPassword = it)) }, R.string.create_f_password,
                        errors[FormField.WIFI_PASSWORD], keyboard = KeyboardType.Password,
                        caps = KeyboardCapitalization.None, visual = PasswordVisualTransformation(),
                    )
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.create_f_hidden), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                    Switch(form.wifiHidden, { onForm(form.copy(wifiHidden = it)) })
                }
            }
            CreateType.CONTACT -> {
                Field(
                    form.contactFirstName, { onForm(form.copy(contactFirstName = it)) }, R.string.create_f_first_name,
                    errors[FormField.CONTACT_NAME], caps = KeyboardCapitalization.Words,
                )
                Field(
                    form.contactLastName, { onForm(form.copy(contactLastName = it)) }, R.string.create_f_last_name,
                    null, caps = KeyboardCapitalization.Words,
                )
                Field(
                    form.contactPhone, { onForm(form.copy(contactPhone = it)) }, R.string.create_f_phone,
                    errors[FormField.CONTACT_PHONE], keyboard = KeyboardType.Phone,
                )
                Field(
                    form.contactEmail, { onForm(form.copy(contactEmail = it)) }, R.string.create_f_email,
                    errors[FormField.CONTACT_EMAIL], keyboard = KeyboardType.Email, caps = KeyboardCapitalization.None,
                )
                Field(
                    form.contactOrganization, { onForm(form.copy(contactOrganization = it)) }, R.string.create_f_org,
                    null, caps = KeyboardCapitalization.Words,
                )
            }
            CreateType.EMAIL -> {
                Field(
                    form.emailTo, { onForm(form.copy(emailTo = it)) }, R.string.create_f_email_to,
                    errors[FormField.EMAIL_TO], keyboard = KeyboardType.Email, caps = KeyboardCapitalization.None,
                )
                Field(form.emailSubject, { onForm(form.copy(emailSubject = it)) }, R.string.create_f_subject, null)
                Field(
                    form.emailBody, { onForm(form.copy(emailBody = it)) }, R.string.create_f_body, null,
                    singleLine = false, minLines = 3,
                )
            }
            CreateType.SMS -> {
                Field(
                    form.smsNumber, { onForm(form.copy(smsNumber = it)) }, R.string.create_f_number,
                    errors[FormField.SMS_NUMBER], keyboard = KeyboardType.Phone,
                )
                Field(
                    form.smsMessage, { onForm(form.copy(smsMessage = it)) }, R.string.create_f_message, null,
                    singleLine = false, minLines = 2,
                )
            }
            CreateType.PHONE -> Field(
                form.phone, { onForm(form.copy(phone = it)) }, R.string.create_f_number,
                errors[FormField.PHONE], keyboard = KeyboardType.Phone,
            )
            CreateType.LOCATION -> {
                Field(
                    form.geoLatitude, { onForm(form.copy(geoLatitude = it)) }, R.string.create_f_latitude,
                    errors[FormField.GEO_LATITUDE], keyboard = KeyboardType.Decimal, caps = KeyboardCapitalization.None,
                )
                Field(
                    form.geoLongitude, { onForm(form.copy(geoLongitude = it)) }, R.string.create_f_longitude,
                    errors[FormField.GEO_LONGITUDE], keyboard = KeyboardType.Decimal, caps = KeyboardCapitalization.None,
                )
                Field(form.geoLabel, { onForm(form.copy(geoLabel = it)) }, R.string.create_f_place_name, null)
                Text(
                    stringResource(R.string.create_f_location_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            CreateType.EVENT -> {
                Field(
                    form.eventTitle, { onForm(form.copy(eventTitle = it)) }, R.string.create_f_event_title,
                    errors[FormField.EVENT_TITLE], caps = KeyboardCapitalization.Sentences,
                )
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.create_f_all_day), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                    Switch(form.eventAllDay, { onForm(form.copy(eventAllDay = it)) })
                }
                DateTimeRow(
                    label = R.string.create_f_starts,
                    date = form.eventStartDate, time = form.eventStartTime, showTime = !form.eventAllDay,
                    error = errors[FormField.EVENT_START],
                    onDate = { onForm(form.copy(eventStartDate = it)) },
                    onTime = { onForm(form.copy(eventStartTime = it)) },
                )
                DateTimeRow(
                    label = R.string.create_f_ends,
                    date = form.eventEndDate, time = form.eventEndTime, showTime = !form.eventAllDay,
                    error = errors[FormField.EVENT_END],
                    onDate = { onForm(form.copy(eventEndDate = it)) },
                    onTime = { onForm(form.copy(eventEndTime = it)) },
                    initialDate = form.eventStartDate,
                )
                Field(form.eventLocation, { onForm(form.copy(eventLocation = it)) }, R.string.create_f_event_location, null)
                Field(
                    form.eventDescription, { onForm(form.copy(eventDescription = it)) }, R.string.create_f_description, null,
                    singleLine = false, minLines = 2,
                )
            }
            CreateType.SEPA -> {
                Field(
                    form.sepaName, { onForm(form.copy(sepaName = it)) }, R.string.create_f_beneficiary,
                    errors[FormField.SEPA_NAME], caps = KeyboardCapitalization.Words,
                )
                Field(
                    form.sepaIban, { onForm(form.copy(sepaIban = it)) }, R.string.create_f_iban,
                    errors[FormField.SEPA_IBAN], caps = KeyboardCapitalization.Characters,
                )
                Field(
                    form.sepaAmount, { onForm(form.copy(sepaAmount = it)) }, R.string.create_f_amount_eur,
                    errors[FormField.SEPA_AMOUNT], keyboard = KeyboardType.Decimal, caps = KeyboardCapitalization.None,
                )
                Field(form.sepaRemittance, { onForm(form.copy(sepaRemittance = it)) }, R.string.create_f_remittance, null)
                Field(
                    form.sepaBic, { onForm(form.copy(sepaBic = it)) }, R.string.create_f_bic,
                    errors[FormField.SEPA_BIC], caps = KeyboardCapitalization.Characters,
                )
            }
            CreateType.CRYPTO -> {
                Text(stringResource(R.string.create_f_coin), style = MaterialTheme.typography.labelLarge)
                FlowRowChips {
                    CryptoCoin.entries.forEach { c ->
                        FilterChip(
                            selected = c == form.cryptoCoin,
                            onClick = { onForm(form.copy(cryptoCoin = c)) },
                            label = { Text(stringResource(c.stringRes())) },
                        )
                    }
                }
                Field(
                    form.cryptoAddress, { onForm(form.copy(cryptoAddress = it)) }, R.string.create_f_address,
                    errors[FormField.CRYPTO_ADDRESS], caps = KeyboardCapitalization.None,
                )
                if (form.cryptoCoin.supportsAmount) {
                    Field(
                        form.cryptoAmount, { onForm(form.copy(cryptoAmount = it)) }, R.string.create_f_amount_coin,
                        errors[FormField.CRYPTO_AMOUNT], keyboard = KeyboardType.Decimal, caps = KeyboardCapitalization.None,
                    )
                }
                Field(form.cryptoLabel, { onForm(form.copy(cryptoLabel = it)) }, R.string.create_f_label, null)
                Field(form.cryptoMessage, { onForm(form.copy(cryptoMessage = it)) }, R.string.create_f_message, null)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FlowRowChips(content: @Composable () -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { content() }
}

@Composable
private fun Field(
    value: String,
    onValue: (String) -> Unit,
    label: Int,
    error: FormErrorKind?,
    keyboard: KeyboardType = KeyboardType.Text,
    caps: KeyboardCapitalization = KeyboardCapitalization.Sentences,
    singleLine: Boolean = true,
    minLines: Int = 1,
    visual: VisualTransformation = VisualTransformation.None,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValue,
        modifier = Modifier.fillMaxWidth(),
        label = { Text(stringResource(label)) },
        isError = error != null,
        supportingText = error?.let { { Text(stringResource(it.stringRes())) } },
        singleLine = singleLine,
        minLines = minLines,
        visualTransformation = visual,
        keyboardOptions = KeyboardOptions(keyboardType = keyboard, capitalization = caps),
    )
}

/** A date button and, unless [showTime] is false, a time button, using the platform pickers. */
@Composable
private fun DateTimeRow(
    @androidx.annotation.StringRes label: Int,
    date: LocalDate?,
    time: LocalTime?,
    showTime: Boolean,
    error: FormErrorKind?,
    onDate: (LocalDate?) -> Unit,
    onTime: (LocalTime?) -> Unit,
    initialDate: LocalDate? = null,
) {
    val context = LocalContext.current
    val dateFormat = remember { DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM) }
    val timeFormat = remember { DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT) }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(stringResource(label), style = MaterialTheme.typography.labelLarge)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedButton(onClick = {
                val d = date ?: initialDate ?: LocalDate.now()
                android.app.DatePickerDialog(
                    context, { _, y, m, day -> onDate(LocalDate.of(y, m + 1, day)) }, d.year, d.monthValue - 1, d.dayOfMonth,
                ).show()
            }) { Text(date?.format(dateFormat) ?: stringResource(R.string.create_f_pick_date)) }
            if (showTime) {
                OutlinedButton(onClick = {
                    val t = time ?: LocalTime.of(12, 0)
                    android.app.TimePickerDialog(
                        context, { _, h, min -> onTime(LocalTime.of(h, min)) }, t.hour, t.minute,
                        android.text.format.DateFormat.is24HourFormat(context),
                    ).show()
                }) { Text(time?.format(timeFormat) ?: stringResource(R.string.create_f_pick_time)) }
            }
            if (date != null || time != null) {
                androidx.compose.material3.TextButton(onClick = { onDate(null); onTime(null) }) {
                    Text(stringResource(R.string.create_f_clear))
                }
            }
        }
        if (error != null) {
            Text(stringResource(error.stringRes()), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }
    }
}
