package dev.sid.klefki.ui

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasSetTextAction

// O rótulo de TextField/SearchField vive em SemanticsProperties.Text do próprio nó editável (A11Y-001), não em contentDescription.
fun hasFieldLabel(label: String): SemanticsMatcher =
    hasSetTextAction() and SemanticsMatcher("field label = $label") { node ->
        node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == label }
    }
