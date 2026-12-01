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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import io.github.lucacraft89.mira.R
import io.github.lucacraft89.mira.core.qrgen.WifiAuth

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
