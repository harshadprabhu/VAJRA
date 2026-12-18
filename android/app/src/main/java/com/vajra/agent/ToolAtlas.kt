package com.vajra.agent

/**
 * What the tools in drawing, whiteboard, notes and photo apps look like, what they're called, and HOW TO USE
 * them (pure, unit-tested). An AI can see an eraser icon and still not know that erasing means: pick the
 * eraser, then rub it over exactly the part to remove, then stop. This guide is given to the AI only when
 * the task or the app is about drawing, writing, colouring or editing a picture.
 */
object ToolAtlas {
    data class Tool(
        val name: String,
        /** Labels and accessibility names apps commonly give it (lowercase). */
        val labels: List<String>,
        /** What its icon usually looks like, for picture-only buttons. */
        val looks: String,
        /** How to use it, step by step, in Vajra's commands. */
        val use: String,
    )

    val TOOLS: List<Tool> = listOf(
        Tool("Pen", listOf("pen", "pencil", "draw", "freedraw", "free draw", "ink", "marker", "sketch", "handwriting"),
            "a pencil or pen nib, often slanted",
            "tap the pen tool, pick colour and size if asked, then one `draw` line per stroke through many points; lift (new line) between separate strokes"),
        Tool("Brush", listOf("brush", "paint", "paintbrush", "airbrush", "watercolor", "watercolour"),
            "a paintbrush",
            "like the pen; to colour an area use `rub` over its box, or `draw` strokes inside its outline"),
        Tool("Highlighter", listOf("highlighter", "highlight"),
            "a thick marker with a slanted tip, often yellow",
            "select it, then `draw` one straight stroke along each line of text, or `rub` over a box"),
        Tool("Eraser", listOf("eraser", "erase", "rubber", "clear ink"),
            "a rectangular rubber block, often slanted, or a pencil end",
            "tap the eraser, make it smaller if the part is small, then `rub` over exactly the box of the part to remove (for example only the eyes), nothing wider; check the screen and rub again if bits remain. Some apps erase a whole stroke with one tap on it"),
        Tool("Fill", listOf("fill", "paint bucket", "bucket", "flood fill"),
            "a tipping paint bucket with a drop",
            "select fill, pick the colour, then `tap X Y` once inside the closed area to colour (inside the petal, not on its outline)"),
        Tool("Colour", listOf("color", "colour", "palette", "color picker", "colour picker", "swatch"),
            "a painter's palette, a filled circle of the current colour, or a row of colour dots",
            "tap it, then tap the wanted colour (or type its name/hex if there's a field), then close the picker"),
        Tool("Eyedropper", listOf("eyedropper", "eye dropper", "pick color", "sample color"),
            "a pipette",
            "select it, then `tap X Y` on the colour to copy"),
        Tool("Stroke size", listOf("size", "stroke", "thickness", "width", "brush size", "pen size", "line width"),
            "lines of different thickness, a dot that grows, or a slider",
            "tap it, then `set #N` the slider or tap a thickness; thin for details (eyes), thick for big areas"),
        Tool("Opacity", listOf("opacity", "transparency", "alpha"), "a checkerboard square or a half-filled circle",
            "tap it, then `set #N` the slider"),
        Tool("Select", listOf("select", "selection", "pointer", "arrow tool", "move"),
            "a mouse pointer arrow",
            "select it, tap an object to select it, then `drag` it to move or use the handles to resize"),
        Tool("Lasso", listOf("lasso", "lasso select", "free select"),
            "a dotted loop with a tail",
            "select it, `draw` a closed loop around the part (end where you started), then move it with `drag` or delete it"),
        Tool("Shapes", listOf("shape", "shapes", "rectangle", "square", "ellipse", "circle", "oval", "triangle", "diamond", "star", "polygon"),
            "a square, circle or triangle outline",
            "pick the shape, then `drag X1 Y1 to X2 Y2` from one corner of where it goes to the opposite corner"),
        Tool("Line and arrow", listOf("line", "arrow", "connector"), "a diagonal line, or a line with an arrowhead",
            "pick it, then `drag` from the start point to the end point"),
        Tool("Text", listOf("text", "add text", "type", "textbox", "text box"), "a letter T or A",
            "pick it, `tap X Y` where the text goes, then `type \"...\"` with only the words to add"),
        Tool("Sticky note", listOf("sticky", "sticky note", "note"), "a square note with a folded corner",
            "pick it, tap where it goes, then type its text"),
        Tool("Undo", listOf("undo"), "a curved arrow pointing left", "tap it once per step to take back"),
        Tool("Redo", listOf("redo"), "a curved arrow pointing right", "tap it once per step to bring back"),
        Tool("Hand", listOf("hand", "pan", "move canvas"), "an open hand", "select it, then `drag` the canvas to move the view"),
        Tool("Zoom", listOf("zoom", "zoom in", "zoom out", "magnifier"), "a magnifying glass with + or -",
            "tap + or -; zoom in before working on small parts like eyes"),
        Tool("Crop", listOf("crop"), "two overlapping right angles",
            "select it, `drag` the corner handles to the new edges, then tap Done or the tick"),
        Tool("Rotate", listOf("rotate", "rotation"), "a circular arrow around a square", "tap it until the picture is turned the right way"),
        Tool("Blur and smudge", listOf("blur", "smudge", "smear", "soften"), "a drop or a finger",
            "select it, then `rub` over the area"),
        Tool("Layers", listOf("layers", "layer"), "stacked sheets", "open it to pick or add a layer before drawing"),
        Tool("Clear", listOf("clear", "clear all", "clear canvas", "delete all", "reset"), "a trash can or a broom",
            "removes EVERYTHING: never use it to erase a part; ask first"),
    )

    private val CONTEXT = Regex(
        "\\b(?:draw|drawing|sketch|doodle|paint|painting|colou?r(?:ing)?|fill|erase|eraser|rub out|pen|pencil|brush|highlight(?:er)?|" +
            "whiteboard|canvas|excalidraw|scribble|lasso|crop|rotate|blur|smudge|sticker|annotate|signature|sign here|" +
            "eyes|petals?|outline|shade|stroke|layer)\\b", RegexOption.IGNORE_CASE)

    /** Is this task (or the tools on screen) about drawing, writing on a canvas, colouring or editing a picture? */
    fun relevant(goal: String, screenLabels: Collection<String>): Boolean =
        CONTEXT.containsMatchIn(goal) || screenLabels.count { l -> match(l) != null } >= 3

    /** The tool an element's label most likely is, or null. */
    fun match(label: String): Tool? {
        val l = label.lowercase().replace(Regex("[^a-z ]"), " ").replace(Regex("\\s+"), " ").trim()
        if (l.isEmpty() || l.length > 40) return null
        return TOOLS.firstOrNull { t -> t.labels.any { it == l } }
            ?: TOOLS.firstOrNull { t -> t.labels.any { w -> Regex("\\b${Regex.escape(w)}\\b").containsMatchIn(l) } }
    }

    /** The guide the AI gets: general method, then each tool's look and use. */
    fun guide(): String = buildString {
        append("Tool guide (drawing, whiteboard, notes and photo apps):\n")
        append("Method: 1) find the tool by its label or its icon (looks below; zoom the picture if unsure), 2) tap it and check it is selected ")
        append("(highlighted), 3) set colour and size if needed, 4) act exactly on the part named (find its box in the picture first: e.g. the eyes are ")
        append("small boxes inside the face, a petal is one shape around the flower centre), 5) look again and fix what's left. Never use Clear to remove a part.\n")
        for (t in TOOLS) append("- ").append(t.name).append(" (looks like ").append(t.looks).append("): ").append(t.use).append('\n')
    }

    /** Words for IconReader: the names to choose from when naming picture-only buttons in such apps. */
    val ICON_NAMES: String = TOOLS.joinToString(", ") { it.name.lowercase() }
}
