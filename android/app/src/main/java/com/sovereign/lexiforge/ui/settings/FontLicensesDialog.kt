// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The redistribution notices travel inside the APK and are readable offline. */
@Composable
internal fun FontLicensesDialog(onDismiss: () -> Unit) {
    val assets = LocalContext.current.assets
    var licenseText by remember { mutableStateOf("Loading font licenses…") }
    LaunchedEffect(assets) {
        licenseText = withContext(Dispatchers.IO) {
            runCatching {
                assets.open("licenses/fonts-OFL-1.1.txt").bufferedReader().use { it.readText() }
            }.getOrDefault("Font license text could not be loaded.")
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Font licenses") },
        text = {
            Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                SelectionContainer { Text(licenseText) }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}
