package com.hojayega.app.phone

/** A plain copy of one node on screen, so the reading rules can be tested without a phone. */
data class UiNode(
    val text: String = "",
    val description: String = "",
    val hint: String = "",
    val className: String = "",
    val clickable: Boolean = false,
    val editable: Boolean = false,
    val scrollable: Boolean = false,
    val password: Boolean = false,
    val visible: Boolean = true,
    val checked: Boolean? = null,
    val children: List<UiNode> = emptyList(),
    val ref: Any? = null,
)

data class Element(val id: Int, val role: String, val label: String, val node: UiNode)

data class Screen(val packageName: String, val elements: List<Element>, val lines: List<String>) {
    fun find(id: Int) = elements.firstOrNull { it.id == id }
    fun render() = "App: $packageName\n" + lines.joinToString("\n").ifEmpty { "(nothing readable on this screen)" }
}

/** Turns the node tree into short numbered lines that a text-only model can act on. */
object ScreenReader {
    private const val MAX_LINES = 140
    private const val MAX_LABEL = 100

    fun read(packageName: String, root: UiNode): Screen {
        val elements = mutableListOf<Element>()
        val lines = mutableListOf<String>()

        fun walk(node: UiNode, covered: Boolean) {
            if (lines.size >= MAX_LINES) return
            var childrenCovered = covered
            when {
                !node.visible -> Unit
                node.password -> lines += "- password field (off limits)"
                node.editable || node.clickable -> {
                    val label = labelOf(node)
                    val role = if (node.editable) "input" else roleOf(node)
                    val element = Element(elements.size + 1, role, label, node)
                    elements += element
                    val state = when (node.checked) { true -> " (on)"; false -> " (off)"; null -> "" }
                    lines += "[${element.id}] $role \"${label.ifEmpty { "no label" }}\"$state"
                    childrenCovered = true
                }
                !covered -> ownText(node).takeIf { it.isNotEmpty() }?.let { lines += "- $it" }
            }
            if (!node.password) node.children.forEach { walk(it, childrenCovered) }
        }
        walk(root, false)
        return Screen(packageName, elements, lines)
    }

    fun labelOf(node: UiNode): String {
        ownText(node).takeIf { it.isNotEmpty() }?.let { return it }
        val parts = mutableListOf<String>()
        fun collect(n: UiNode) {
            for (child in n.children) {
                // Buttons inside a card get their own line, so they are not part of the card's label.
                if (!child.visible || child.password || child.clickable || child.editable) continue
                ownText(child).takeIf { it.isNotEmpty() }?.let(parts::add)
                collect(child)
            }
        }
        collect(node)
        return parts.distinct().joinToString(" ").clean()
    }

    private fun ownText(node: UiNode): String =
        if (node.password) "" else sequenceOf(node.text, node.description, node.hint)
            .firstOrNull { it.isNotBlank() }.orEmpty().clean()

    private fun String.clean() = replace(Regex("\\s+"), " ").replace('"', '\'').replace('<', '‹').replace('>', '›').trim().take(MAX_LABEL)

    private fun roleOf(node: UiNode) = when (node.className.substringAfterLast('.')) {
        "Switch", "CheckBox", "RadioButton", "ToggleButton" -> "switch"
        else -> "button"
    }
}
