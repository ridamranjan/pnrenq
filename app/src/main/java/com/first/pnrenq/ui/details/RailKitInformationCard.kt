package com.first.pnrenq.ui.details

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.first.pnrenq.ui.theme.PnrThemeCard
import com.first.pnrenq.ui.theme.ThemeText as Text
import com.google.gson.JsonElement
import com.google.gson.JsonParser

@Composable
internal fun RailKitInformationCard(dataJson: String) {
    var expanded by remember(dataJson) { mutableStateOf(false) }
    PnrThemeCard(Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text("RailKit details", style = MaterialTheme.typography.titleMedium)
            TextButton(onClick = { expanded = !expanded }) {
                Text(if (expanded) "Hide full details" else "Show full details")
            }

            if (expanded) {
                val sections = remember(dataJson) {
                    val data = runCatching { JsonParser.parseString(dataJson).asJsonObject }.getOrNull()
                    data?.entrySet()?.map { (name, value) ->
                        fieldLabel(name) to buildString { appendRailKitValue(value, 0) }
                    }.orEmpty()
                }
                if (sections.isEmpty()) {
                    Text("No additional details are available.")
                }
                for ((name, details) in sections) {
                    Text(name, style = MaterialTheme.typography.titleSmall)
                    Text(details, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
}

private val camelCaseBoundary = Regex("(?<=[a-z0-9])(?=[A-Z])")

private fun fieldLabel(name: String): String =
    name.replace(camelCaseBoundary, " ").replace('_', ' ').replaceFirstChar {
        it.titlecase()
    }

private fun StringBuilder.appendRailKitValue(value: JsonElement, depth: Int) {
    when {
        value.isJsonObject -> {
            val fields = value.asJsonObject.entrySet()
            if (fields.isEmpty()) append("None")
            fields.forEachIndexed { index, (name, child) ->
                if (index > 0) appendLine()
                append("  ".repeat(depth))
                append(fieldLabel(name))
                if (child.isJsonObject || child.isJsonArray) {
                    appendLine()
                    appendRailKitValue(child, depth + 1)
                } else {
                    append(": ")
                    appendRailKitValue(child, depth + 1)
                }
            }
        }

        value.isJsonArray -> {
            val items = value.asJsonArray
            if (items.isEmpty) append("None")
            items.forEachIndexed { index, child ->
                if (index > 0) appendLine()
                append("  ".repeat(depth))
                appendLine("Item ${index + 1}")
                if (child.isJsonPrimitive || child.isJsonNull) {
                    append("  ".repeat(depth + 1))
                }
                appendRailKitValue(child, depth + 1)
            }
        }

        value.isJsonNull -> append("Unavailable")
        else -> append(value.asString)
    }
}
