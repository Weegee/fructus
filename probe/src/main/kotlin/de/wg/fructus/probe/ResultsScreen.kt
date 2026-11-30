// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.probe

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import org.json.JSONObject

/** Shows the measurement lines as text, newest first. */
@Composable
fun ResultsScreen(lines: List<String>) {
    val context = LocalContext.current
    val colors = if (isSystemInDarkTheme()) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
    MaterialTheme(colorScheme = colors) {
        Surface(modifier = Modifier.fillMaxSize()) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .safeDrawingPadding()
                    .padding(16.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                Text(stringResource(R.string.results_title), style = MaterialTheme.typography.headlineSmall)
                Spacer(Modifier.height(8.dp))
                if (lines.isEmpty()) {
                    Text(stringResource(R.string.results_empty), style = MaterialTheme.typography.bodyLarge)
                } else {
                    for (line in lines.asReversed()) {
                        Text(
                            summary(line),
                            fontFamily = FontFamily.Monospace,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(vertical = 2.dp),
                        )
                    }
                }
            }
        }
    }
}

private fun summary(line: String): String = try {
    val json = JSONObject(line)
    val parts = mutableListOf(json.optString("point"), json.optString("outcome"))
    val detail = json.optJSONObject("detail")
    if (detail != null) {
        for (key in detail.keys()) {
            parts += "$key=${detail.get(key)}"
        }
    }
    if (!json.isNull("note")) parts += "note=${json.optString("note")}"
    parts.joinToString("  ")
} catch (e: Exception) {
    line
}
