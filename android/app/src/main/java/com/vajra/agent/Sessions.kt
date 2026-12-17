package com.vajra.agent

import android.graphics.RectF

/**
 * Things Vajra keeps doing while you talk, like a person would:
 *  - Notes: "take notes" opens a new note and everything you say after is written into it
 *    ("take a list of groceries" -> "12 eggs 2 breads 35 kale" -> each on its own line), until "stop".
 *  - Drawing: "create a block diagram of X" in Excalidraw draws the boxes and arrows with real
 *    finger strokes, then "add a box called Y", "connect A to B"... until "stop drawing".
 * Saying "open ...", "go home" or "close ..." ends the session and runs as a normal command.
 */
object Sessions {

    interface Session {
        /** What happened, or null when this utterance isn't for the session (it then ends). */
        fun handle(service: VajraService, c: String): String?
    }

    @Volatile
    var active: Session? = null
        private set

    /** Set by Stop: ends the session and any drawing in progress. */
    @Volatile
    var cancelled = false

    fun stop() { cancelled = true; active = null }

    private fun log(s: String) = LogBus.log(s)
    private fun re(p: String) = Regex(p, RegexOption.IGNORE_CASE)

    private val STOP = re("^(?:stop|done|that's it|that is it|that's all|finish(?:ed)?|end|save(?: (?:it|the note|note))?|close (?:the )?note|stop (?:taking notes|writing|drawing|the note|notes)|i'm done|bas|ho gaya|khatam|band karo|exit)$")
    private val LEAVE = re("^(?:open|launch|go home|go back|home|close|call|message|play|set (?:an )?alarm|turn (?:on|off))\\b")

    fun start(service: VajraService, cmd: Cmd): String {
        active = null
        cancelled = false
        return when (cmd.kind) {
            "notes_start" -> NoteSession.begin(service, cmd["title"], cmd["list"] == "true")
            "draw_start" -> DrawSession.begin(service, cmd["kind"], cmd["about"])
            "sketch" -> DrawSession.begin(service, "", "", sketch = cmd["what"])
            else -> "I can't do that yet."
        }
    }

    // =====================================================================
    // Notes
    // =====================================================================

    class NoteSession private constructor(private val pkg: String, private var list: Boolean) : Session {
        private val chunks = ArrayList<String>()

        companion object {
            private val NOTE_APPS = listOf("com.samsung.android.app.notes", "com.google.android.keep",
                "com.miui.notes", "com.coloros.note", "com.oneplus.note")

            fun begin(service: VajraService, title: String, list: Boolean): String {
                val app = NOTE_APPS.firstNotNullOfOrNull { service.apps.findByPackage(it) }
                    ?: return "I couldn't find a notes app (Samsung Notes or Google Keep). Install one and say \"take notes\" again."
                service.apps.launch(app)
                service.waitForSettle(2500, 300)
                val s = NoteSession(app.packageName, list)
                active = s
                if (!s.openNewNote(service, title)) {
                    log("Notes: couldn't open a new note. Screen:\n" + service.dumpScreen())
                }
                service.waitForSettle(1500, 250)
                if (title.isNotBlank()) {
                    val titleBox = service.findField(re("^title|title$|heading"))
                    if (titleBox != null) service.typeInto(titleBox, title.replaceFirstChar { it.uppercase() }, enter = false)
                    else s.write(service, title.replaceFirstChar { it.uppercase() } + (if (list) ":\n" else "\n"))
                }
                s.focusBody(service)
                return "" // the open note says it all; the ring turns green
            }
        }

        /** Text kept here too, so nothing is lost if the app's editor won't take it (saved on "stop"). */
        private val pending = StringBuilder()
        private var direct = true

        /**
         * The "new note" button, found the way a person would: its name, else the round + button
         * at the bottom right, else ask the notes app for a new note directly.
         */
        fun openNewNote(service: VajraService, title: String): Boolean {
            if (service.tapAnyLabel(listOf("create note", "create a note", "new note", "add note", "write a note",
                    "take a note…", "take a note...", "take a note", "new text note", "compose note"), ocrFallback = false) != null) return true
            // Floating + button: small, round, clickable, bottom right.
            val dm = service.resources.displayMetrics
            val fab = service.visibleNodes().filter { n ->
                val r = android.graphics.Rect().also { n.getBoundsInScreen(it) }
                n.isClickable && r.centerX() > dm.widthPixels * 0.6 && r.centerY() > dm.heightPixels * 0.7 &&
                    r.width() < dm.widthPixels * 0.3 && r.height() < dm.heightPixels * 0.15 && !n.isEditable &&
                    !re("search|menu|more|navigate|home|folder|filter|sort").containsMatchIn((n.contentDescription ?: n.text ?: "").toString())
            }.maxByOrNull { val r = android.graphics.Rect().also { x -> it.getBoundsInScreen(x) }; r.bottom + r.right }
            if (fab != null && service.tapNode(fab)) return true
            // Last resort: hand the notes app a new note (it opens straight into it).
            return try {
                service.startActivity(android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/plain")
                    .putExtra(android.content.Intent.EXTRA_TEXT, title.ifBlank { " " }).setPackage(pkg)
                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
                true
            } catch (_: Exception) { false }
        }

        private fun bodyBox(service: VajraService) =
            service.findField(re("note|start writing|text|body|content|write|type something"))
                ?.takeIf { !re("^title").containsMatchIn((it.hintText ?: "").toString()) }
                ?: service.focusedField()?.takeIf { !re("^title").containsMatchIn((it.hintText ?: "").toString()) }
                ?: service.visibleNodes().filter { it.isEditable && !it.isPassword }.drop(1).firstOrNull()

        /** Taps into the note's writing area (below the title), like putting a finger there. */
        fun focusBody(service: VajraService) {
            bodyBox(service)?.let { service.focusField(it); return }
            val dm = service.resources.displayMetrics
            service.tapPoint(dm.widthPixels * 0.5f, dm.heightPixels * 0.30f)
            Thread.sleep(300)
        }

        /**
         * Writes like typing: into the text box if Android lets us, else pastes where the cursor is
         * (Samsung Notes' editor), else keeps it and saves it all as the note when you say "stop".
         */
        fun write(service: VajraService, text: String): Boolean {
            chunks.add(text)
            pending.append(text)
            if (!direct) return true
            bodyBox(service)?.let { if (service.appendText(it, text)) return true }
            if (service.pasteAtCursor(text)) return true
            focusBody(service)
            if (service.pasteAtCursor(text)) return true
            direct = false
            log("Notes: the editor won't take text from Android; keeping it and saving it when you say stop. Screen:\n" + service.dumpScreen(40))
            return true
        }

        private fun finish(service: VajraService): String {
            active = null
            if (!direct && pending.isNotBlank()) {
                // Save everything said as a new note in the notes app.
                service.startActivity(android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/plain")
                    .putExtra(android.content.Intent.EXTRA_TEXT, pending.toString().trim()).setPackage(pkg)
                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
                service.waitForSettle(2000, 300)
                service.tapAnyLabel(listOf("save", "done"), ocrFallback = false)
                return "Note saved."
            }
            service.global("back")
            return "Note saved."
        }

        override fun handle(service: VajraService, c: String): String? {
            if (STOP.matches(c)) return finish(service)
            if (LEAVE.containsMatchIn(c)) { if (!direct) finish(service); active = null; return null }
            val l = c.lowercase().trim()
            when {
                re("^(?:new line|next line|enter|line break|new paragraph|next)$").matches(l) ->
                    return if (write(service, "\n")) "" else "I lost the note's text box."
                re("^(?:undo|scratch that|delete (?:that|the last (?:line|bit|one))|remove (?:that|the last (?:line|one)))$").matches(l) -> {
                    val last = chunks.removeLastOrNull() ?: return "Nothing to undo."
                    if (pending.endsWith(last)) pending.setLength(pending.length - last.length)
                    val box = bodyBox(service)
                    val now = box?.text?.toString().orEmpty()
                    if (box != null && now.endsWith(last)) service.typeInto(box, now.dropLast(last.length), enter = false)
                    return "Removed: ${last.trim()}"
                }
                re("^(?:read (?:it|that|the note) back|read the note|what did i write)$").matches(l) ->
                    return pending.toString().trim().take(600).ifEmpty { "The note is empty." }
            }
            // "take a list of groceries" / "title shopping" inside a note: a heading, then list mode.
            re("^(?:take|make|start|write)?(?: a| the)? ?(?:list|checklist) (?:of|for) (.+)$|^(?:title|heading)[: ]+(.+)$").matchEntire(c)?.let {
                val head = it.groupValues[1].ifEmpty { it.groupValues[2] }.trim().replaceFirstChar { ch -> ch.uppercase() }
                list = it.groupValues[1].isNotEmpty()
                return if (write(service, (if (chunks.isEmpty()) "" else "\n\n") + head + (if (list) ":\n" else "\n"))) "" else "I lost the note's text box."
            }
            val text = if (list) listLines(c) else sentence(c)
            return if (write(service, text)) "" else "I lost the note's text box."
        }

        /** "12 eggs 2 breads and 35 kale" -> one item per line. */
        private fun listLines(c: String): String {
            var items = c.split(re("\\s*,\\s*|\\s*;\\s*|\\s+and\\s+|\\s+aur\\s+")).map { it.trim() }.filter { it.isNotEmpty() }
            // Spoken lists often have no commas: split before each number ("12 eggs 2 breads").
            items = items.flatMap { item ->
                val n = Regex("\\b\\d+(?:\\.\\d+)?\\b").findAll(item).count()
                if (n >= 2) item.split(Regex("\\s+(?=\\d+(?:\\.\\d+)?\\b)")).map { it.trim() }.filter { it.isNotEmpty() } else listOf(item)
            }
            return items.joinToString("") { "• $it\n" }
        }

        private fun sentence(c: String): String {
            val t = c.trim().replaceFirstChar { it.uppercase() }
            val end = if (t.last() in ".!?:") "" else "."
            return (if (chunks.isEmpty() || chunks.last().endsWith("\n")) "" else " ") + t + end
        }
    }

    // =====================================================================
    // Drawing (Excalidraw and similar whiteboards)
    // =====================================================================

    class DrawSession private constructor() : Session {
        /** Boxes drawn so far, by name, in screen pixels. */
        private val boxes = LinkedHashMap<String, RectF>()

        companion object {
            fun begin(service: VajraService, kind: String, about: String, sketch: String = ""): String {
                if (!onWhiteboard(service)) {
                    service.setStatus("Opening Excalidraw...")
                    val app = service.apps.findScored("excalidraw")
                    if (app != null && app.second >= 80) service.apps.launch(app.first) else service.openWeb("https://excalidraw.com")
                    service.waitForSettle(5000, 500)
                    // Close the welcome screen with a tap on the empty canvas.
                    val dm = service.resources.displayMetrics
                    service.tapPoint(dm.widthPixels * 0.5f, dm.heightPixels * 0.6f)
                    Thread.sleep(400)
                }
                val s = DrawSession()
                active = s
                if (sketch.isNotBlank()) return s.sketch(service, sketch)
                if (about.isBlank()) return "Question: What should the diagram show? Say the boxes, like \"customer to order to payment to delivery\"."
                return s.drawPlan(service, plan(service, kind, about))
            }

            private fun onWhiteboard(service: VajraService): Boolean {
                val app = service.currentAppLabel()
                if (re("excalidraw|draw\\.io|diagrams|whiteboard|miro|figjam").containsMatchIn(app)) return true
                return service.visibleNodes().take(200).any { n ->
                    re("excalidraw|rectangle|selection tool|draw\\.io|tldraw").containsMatchIn((n.contentDescription ?: n.text ?: "").toString())
                }
            }

            /** Boxes and arrows: from your words if you listed them, else from the on-device AI. */
            fun plan(service: VajraService, kind: String, about: String): List<Pair<String, String?>> {
                Rules.diagramChain(about)?.let { chain -> return chain.mapIndexed { i, b -> b to chain.getOrNull(i + 1) } }
                if (LocalModel.isDownloaded(service)) try {
                    if (!LocalModel.isLoaded) { service.setStatus("Loading the on-device model..."); LocalModel.load(service) }
                    service.setStatus("Planning the diagram...")
                    val out = LocalModel.chat(
                        "You plan simple $kind diagrams. Reply ONLY with lines like 'Box A -> Box B', one arrow per line. " +
                            "3 to 7 boxes, labels of 1-3 words. No numbering, no other text.",
                        "Diagram of: $about", maxTokens = 160,
                    )
                    val pairs = out.lines().mapNotNull { line ->
                        val p = line.replace(Regex("^[-*\\d.)\\s]+"), "").split(Regex("\\s*(?:->|→|=>)\\s*"))
                        if (p.size >= 2 && p[0].isNotBlank() && p[1].isNotBlank()) p[0].trim().take(30) to p[1].trim().take(30) else null
                    }
                    if (pairs.isNotEmpty()) {
                        val order = LinkedHashSet<String>()
                        pairs.forEach { (a, b) -> order.add(a); order.add(b) }
                        return order.map { it to null } + pairs.map { it.first to it.second }
                    }
                } catch (e: Exception) {
                    log("Diagram planning failed: ${e.message}")
                }
                // No AI: one box with the title; you can add more by voice.
                return listOf(about.replaceFirstChar { it.uppercase() }.take(30) to null)
            }
        }

        /** Draws each box once, then the arrows (a pair with a null second item is just a box). */
        fun drawPlan(service: VajraService, plan: List<Pair<String, String?>>): String {
            val names = LinkedHashSet<String>()
            plan.forEach { (a, b) -> names.add(a); if (b != null) names.add(b) }
            for (n in names) {
                if (cancelled) return "Stopped by you."
                if (n !in boxes) addBox(service, n) ?: return "I couldn't find the rectangle tool on this screen."
            }
            var arrows = 0
            for ((a, b) in plan) if (b != null && connect(service, a, b)) arrows++
            return "Drew ${names.size} boxes and $arrows arrows. Say \"add a box called ...\", \"connect A to B\" or \"stop drawing\"."
        }

        private fun slot(service: VajraService, i: Int): RectF {
            val dm = service.resources.displayMetrics
            val w = dm.widthPixels.toFloat(); val h = dm.heightPixels.toFloat()
            // Column of boxes down the middle; a second column after 5.
            val col = i / 5; val row = i % 5
            val bw = w * 0.36f; val bh = h * 0.065f
            val cx = if (col == 0) w * 0.30f else w * 0.72f
            val top = h * 0.20f + row * h * 0.115f
            return RectF(cx - bw / 2, top, cx + bw / 2, top + bh)
        }

        /**
         * Picks a drawing tool. By its name if the page names it; else Excalidraw's phone toolbar,
         * whose buttons have no names Android can read: [hand, select, pencil, eraser, rectangle,
         * arrow, text, more] along the bottom, found by position like a person would.
         */
        private fun pickTool(service: VajraService, vararg names: String): Boolean {
            if (service.tapAnyLabel(names.toList(), ocrFallback = false) != null) return true
            // Picture buttons: look at the icons (pencil, eraser, rectangle...).
            if (IconReader.tap(service, names.toList()) != null) return true
            val index = when {
                names.any { it.startsWith("rect") } -> 4
                names.any { it.startsWith("arrow") } -> 5
                names.any { it == "text" } -> 6
                names.any { it == "pencil" || it == "draw" || it == "freedraw" } -> 2
                names.any { it == "selection" } -> 1
                names.any { it == "eraser" } -> 3
                else -> return false
            }
            val size = service.screenSize()
            // Toolbar buttons as Android sees them: small, side by side in the bottom strip.
            val bar = service.visibleNodes().filter { n ->
                val r = android.graphics.Rect().also { n.getBoundsInScreen(it) }
                r.centerY() > size.y * 0.85 && r.width() in 1 until (size.x / 6) && r.height() in 1 until (size.y / 12) &&
                    (n.isClickable || n.isCheckable)
            }.distinctBy { val r = android.graphics.Rect().also { x -> it.getBoundsInScreen(x) }; r.centerX() / 20 }
                .sortedBy { val r = android.graphics.Rect().also { x -> it.getBoundsInScreen(x) }; r.centerX() }
            if (bar.size >= 7) {
                val r = android.graphics.Rect().also { bar[index].getBoundsInScreen(it) }
                log("Drawing: tool #$index from the toolbar row")
                return service.tapPoint(r.exactCenterX(), r.exactCenterY())
            }
            // Not readable at all: Excalidraw's phone layout, by where the buttons sit.
            val xs = floatArrayOf(0.093f, 0.211f, 0.326f, 0.442f, 0.558f, 0.673f, 0.79f, 0.906f)
            log("Drawing: tool #$index by its usual position")
            return service.tapPoint(size.x * xs[index], size.y * 0.962f)
        }

        /** Draws a picture ("a sheep") with the pencil, stroke by stroke, in the middle of the canvas. */
        fun sketch(service: VajraService, what: String): String {
            var strokes = Sketches.find(what)
            if (strokes == null && LocalModel.isDownloaded(service)) try {
                if (!LocalModel.isLoaded) LocalModel.load(service)
                val out = LocalModel.chat(
                    "You draw simple line drawings. Reply ONLY with 4 to 15 lines; each line is one pen stroke as points " +
                        "'x,y x,y x,y ...' with x and y from 0 to 100 (y grows downward). Use enough points for curves. No other text.",
                    "Draw: $what", maxTokens = 400,
                )
                strokes = Sketches.parse(out).takeIf { it.isNotEmpty() }
            } catch (e: Exception) { log("Sketch planning failed: ${e.message}") }
            if (strokes == null) return "I can draw: ${Sketches.names.sorted().joinToString(", ")}. (Download the on-device model to draw other things.)"
            if (!pickTool(service, "pencil", "draw", "freedraw")) return "I couldn't find the pencil tool."
            Thread.sleep(250)
            val size = service.screenSize()
            val side = minOf(size.x * 0.8f, size.y * 0.45f)
            val left = (size.x - side) / 2; val top = size.y * 0.25f
            for (s in strokes) {
                if (cancelled) return "Stopped by you."
                val pts = s.map { (x, y) -> left + side * x / 100f to top + side * y / 100f }
                val length = pts.zipWithNext { a, b -> kotlin.math.hypot(b.first - a.first, b.second - a.second) }.sum()
                service.stroke(pts, (length / 1.5f).toLong().coerceIn(200, 4000))
                Thread.sleep(60)
            }
            pickTool(service, "selection")
            return "Drew ${what.removePrefix("a ").removePrefix("an ")}."
        }

        /** Rectangle tool -> drag the box -> double-tap inside -> type the label -> tap away. */
        fun addBox(service: VajraService, name: String): RectF? {
            val r = slot(service, boxes.size)
            if (!pickTool(service, "rectangle", "rectangle — r or 2", "box", "square")) {
                log("Drawing: no rectangle tool. Screen:\n" + service.dumpScreen()); return null
            }
            Thread.sleep(250)
            service.drag(r.left, r.top, r.right, r.bottom, 500)
            Thread.sleep(350)
            service.doubleTap(r.centerX(), r.centerY())
            service.waitForSettle(700, 150)
            val box = service.focusedField() ?: service.findField()
            if (box != null) service.appendText(box, name) else log("Drawing: no text box after double-tap for \"$name\"")
            Thread.sleep(250)
            // Tap empty canvas at the left edge to finish the text.
            val dm = service.resources.displayMetrics
            service.tapPoint(dm.widthPixels * 0.04f, r.centerY())
            Thread.sleep(300)
            boxes[name] = r
            log("Drew box \"$name\"")
            return r
        }

        fun connect(service: VajraService, a: String, b: String): Boolean {
            val ra = boxes.entries.firstOrNull { it.key.equals(a, true) }?.value ?: addBox(service, a) ?: return false
            val rb = boxes.entries.firstOrNull { it.key.equals(b, true) }?.value ?: addBox(service, b) ?: return false
            if (!pickTool(service, "arrow", "arrow — a or 5", "connector", "line")) return false
            Thread.sleep(250)
            val (x1, y1, x2, y2) = when {
                rb.top > ra.bottom -> listOf(ra.centerX(), ra.bottom + 10, rb.centerX(), rb.top - 10)
                rb.bottom < ra.top -> listOf(ra.centerX(), ra.top - 10, rb.centerX(), rb.bottom + 10)
                rb.left > ra.right -> listOf(ra.right + 10, ra.centerY(), rb.left - 10, rb.centerY())
                else -> listOf(ra.left - 10, ra.centerY(), rb.right + 10, rb.centerY())
            }
            service.drag(x1, y1, x2, y2, 500)
            Thread.sleep(300)
            log("Drew arrow $a -> $b")
            return true
        }

        override fun handle(service: VajraService, c: String): String? {
            if (STOP.matches(c)) { active = null; return "Diagram done." }
            if (re("^(?:open|launch|go home|home|close|call|message|play)\\b").containsMatchIn(c)) { active = null; return null }
            re("^(?:connect|link|join|draw (?:an )?arrow from|arrow from) (.+?) (?:to|with|and) (.+)$").matchEntire(c)?.let {
                val a = it.groupValues[1].trim().replaceFirstChar { ch -> ch.uppercase() }
                val b = it.groupValues[2].trim().replaceFirstChar { ch -> ch.uppercase() }
                return if (connect(service, a, b)) "Connected $a to $b." else "I couldn't draw that arrow."
            }
            re("^(?:add|draw|make|create|put)(?: a| another| one more)? (?:box|block|rectangle|step|node)(?: called| named| for| with| saying| labelled| labeled)?\\s*(.+?)(?: (?:below|after|under|next to|connected to|from) (.+))?$").matchEntire(c)?.let {
                val name = it.groupValues[1].trim().replaceFirstChar { ch -> ch.uppercase() }
                addBox(service, name) ?: return "I couldn't find the rectangle tool on this screen."
                val from = it.groupValues[2].trim()
                if (from.isNotEmpty()) connect(service, from.replaceFirstChar { ch -> ch.uppercase() }, name)
                return "Added $name."
            }
            Rules.session(c)?.takeIf { it.kind == "sketch" }?.let { return sketch(service, it["what"]) }
            if (re("^undo$|^undo (?:that|it)$").matches(c)) {
                return if (service.tapAnyLabel(listOf("undo")) != null) "Undone." else "I can't find Undo."
            }
            // Anything else: more boxes and arrows ("payment to delivery"), else a new diagram.
            Rules.diagramChain(c)?.let { chain -> return drawPlan(service, chain.mapIndexed { i, b -> b to chain.getOrNull(i + 1) }) }
            Rules.session(c)?.takeIf { it.kind == "draw_start" && it["about"].isNotBlank() }?.let {
                return drawPlan(service, plan(service, it["kind"], it["about"]))
            }
            if (boxes.isEmpty()) return drawPlan(service, plan(service, "block", c))
            return addBox(service, c.replaceFirstChar { it.uppercase() })?.let { "Added ${c}." } ?: "I couldn't find the rectangle tool."
        }
    }
}
