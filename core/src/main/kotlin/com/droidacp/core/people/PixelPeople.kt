package com.droidacp.core.people

/**
 * One agent's look, as it chose it once (or a default until it does): the option ids of
 * `sprites.txt`. [letter] goes on the shirt (A-Z, 0-9), or none; [shirt] is a chosen colour,
 * or null for the agent's own. [bottom] is pants, shorts, a skirt or a dress, in
 * [bottomColor] (a dress is the shirt's colour). [agent] isn't chosen: it's whose colours the
 * bar under the person has ([PixelPeople.agentFor], [PixelPeople.bar]), so people from
 * different agents stay apart.
 */
data class Look(
    val skin: String = "light",
    val hair: String = "short",
    val hairColor: String = "brown",
    val accessories: List<String> = emptyList(),
    val letter: Char? = null,
    val shirt: String? = null,
    val agent: String = "unknown",
    val bottom: String = "pants",
    val bottomColor: String = "navy",
)

/** A drawn person, [width] x [height] pixels of ARGB; 0 is transparent. */
class Sprite(val width: Int, val height: Int, val pixels: IntArray)

/**
 * What moves in a pose at one moment ([PixelPeople.moment]): the frame each animated part or
 * sign shows (keyed `part <name>` or `sign <name>`), and whether the eyes are blinking. Two
 * equal moments draw the same picture, so a moment is a cache key. [STILL] is every drawing's
 * first frame with the eyes as the pose has them: the people as they look without animation.
 */
data class Moment(val frames: Map<String, Int> = emptyMap(), val blinking: Boolean = false) {
    companion object {
        val STILL = Moment()
    }
}

/**
 * The Pixel People: small people drawn from `sprites.txt`, one per agent, posed by what the
 * agent is doing. The file's format is described at its top; TabDesk reads the same file, so
 * keep this reader and `tools/pixelpeople/preview.py` in step with it.
 */
class PixelPeople private constructor(
    private val palette: Map<Char, Int>,
    private val options: Map<String, Map<String, Int>>,
    private val shades: Map<String, Map<String, Int>>,
    private val agentColors: Map<String, List<Int>>,
    private val face: Section,
    private val hairs: Map<String, Section>,
    private val accessoryDefs: Map<String, Section>,
    private val bottomDefs: Map<String, Section>,
    private val parts: Map<String, Grid>,
    private val poseDefs: Map<String, Section>,
    private val signs: Map<String, Grid>,
    private val glyphs: Map<Char, List<String>>,
    private val animations: Map<String, Frames>,
    private val blink: Blink?,
    /** What's wrong with the file's frames or blink: each is drawn still instead. Empty for a good file. */
    val problems: List<String>,
) {
    val poses: Set<String> get() = poseDefs.keys
    val skins: List<String> get() = options["skin"].orEmpty().keys.toList()
    val hairStyles: List<String> get() = hairs.keys.toList()
    val hairColors: List<String> get() = options["haircolor"].orEmpty().keys.toList()
    val accessories: List<String> get() = accessoryDefs.keys.toList()
    val shirts: List<String> get() = options["shirt"].orEmpty().keys.toList()
    val bottoms: List<String> get() = bottomDefs.keys.toList()
    val bottomColors: List<String> get() = options["bottomcolor"].orEmpty().keys.toList()
    val agents: List<String> get() = agentColors.keys.toList()
    val letters: Set<Char> get() = glyphs.keys

    /**
     * What [pose] shows at [nowMs] (the wall clock) for a person whose clock is [phase] ms ahead
     * ([phaseOf] its tab): each animated part's and sign's frame, and whether it's blinking.
     * Worked out from the clock alone, so the phone, the tablet and the laptop show the same
     * frame without talking to each other, and a clock that jumps settles at once.
     */
    fun moment(pose: String, nowMs: Long, phase: Long): Moment {
        val p = poseOf(pose)
        val t = nowMs + phase
        val frames = HashMap<String, Int>()
        for (key in movingIn(p)) {
            val f = animations.getValue(key)
            frames[key] = Math.floorMod(Math.floorDiv(t * f.fps, 1000L), f.all.size.toLong()).toInt()
        }
        val b = blink
        val blinking = b != null && blinks(p) && Math.floorMod(t, b.everyMs) < b.closedMs
        return Moment(frames, blinking)
    }

    /**
     * When (on the wall clock) [pose]'s picture next changes for a person at [phase]: the next
     * frame's edge or the next blink's start or end. Null for a pose where nothing moves, which
     * needs no clock at all.
     */
    fun nextChange(pose: String, nowMs: Long, phase: Long): Long? {
        val p = poseOf(pose)
        val t = nowMs + phase
        var next = Long.MAX_VALUE
        for (key in movingIn(p)) {
            val fps = animations.getValue(key).fps
            val k = Math.floorDiv(t * fps, 1000L) + 1
            next = minOf(next, Math.floorDiv(k * 1000L + fps - 1, fps.toLong()))
        }
        val b = blink
        if (b != null && blinks(p)) {
            val r = Math.floorMod(t, b.everyMs)
            next = minOf(next, t - r + if (r < b.closedMs) b.closedMs else b.everyMs)
        }
        return if (next == Long.MAX_VALUE) null else next - phase
    }

    private fun poseOf(pose: String): Section = poseDefs[pose] ?: poseDefs.getValue(IDLE_POSE)

    // The animated parts and signs a pose draws, as Moment keys.
    private fun movingIn(p: Section): Set<String> = p.lines.mapNotNullTo(LinkedHashSet()) { line ->
        when (line.first()) {
            "use" -> "part ${line[1]}"
            "effect" -> "sign ${line[1]}"
            else -> null
        }?.takeIf { it in animations }
    }

    private fun blinks(p: Section): Boolean = p.pair("head") != null && (p.word("eyes") ?: "open") in blink?.eyes.orEmpty()

    /**
     * [pose] drawn for [look] at [moment] (still unless given); an unknown pose is drawn as
     * [IDLE_POSE], unknown options as their first.
     */
    fun render(pose: String, look: Look, moment: Moment = Moment.STILL): Sprite = renderSection(poseOf(pose), look, moment)

    /**
     * Only [look]'s head, eyes open, with its hair and what it wears there, still:
     * [HEAD_WIDTH]×[HEAD_HEIGHT], the same box for every look, so heads side by side are one
     * size (/msg's list of tabs). As PlasmaLLM draws it: a pose of `head 4 5`, `eyes open` and
     * `@head`, cropped to x 0..19, y 0..17, which fits antlers and earmuffs (4 out) and a
     * crown or beanie (4 up).
     */
    fun head(look: Look): Sprite {
        val whole = renderSection(headOnly, look, Moment.STILL)
        val px = IntArray(HEAD_WIDTH * HEAD_HEIGHT)
        for (y in 0 until HEAD_HEIGHT) System.arraycopy(whole.pixels, y * whole.width, px, y * HEAD_WIDTH, HEAD_WIDTH)
        return Sprite(HEAD_WIDTH, HEAD_HEIGHT, px)
    }

    private val headOnly = Section("pose", "head", emptyList()).apply {
        lines += listOf("head", "4", "5")
        lines += listOf("eyes", "open")
        lines += listOf("@head")
    }

    private fun renderSection(p: Section, look: Look, moment: Moment): Sprite {
        val px = IntArray(SIZE * SIZE)
        val skin = options["skin"]?.get(look.skin) ?: options.getValue("skin").values.first()
        val hairColor = options["haircolor"]?.get(look.hairColor) ?: options.getValue("haircolor").values.first()
        val shirt = look.shirt?.let { options["shirt"]?.get(it) }?.let(::listOf) ?: colorsOf(look.agent)
        // Pants, shorts, a skirt or a dress: its grids stand in for the parts they're named
        // after, in its colour (J j), or the shirt's for a dress.
        val bottom = bottomDefs[look.bottom] ?: bottomDefs.values.firstOrNull()
        val inShirt = bottom?.word("color") == "shirt"
        val bottomColors = options["bottomcolor"].orEmpty()
        val bottomKey = look.bottomColor.takeIf { it in bottomColors } ?: bottomColors.keys.firstOrNull()
        val legs = bottomKey?.let(bottomColors::get) ?: palette.getValue('P')
        val legsShade = bottomKey?.let { shades["bottomcolor"]?.get(it) } ?: if (bottomKey == null) palette.getValue('p') else shade(legs, 0.8)
        val colors = HashMap(palette).apply {
            put('S', skin)
            put('s', shade(skin, 0.85))
            put('r', mix(skin, 0xE0707A, 0.35))
            put('H', hairColor)
            put('h', shade(hairColor, 0.75))
            put('L', if (shirt.map(::luminance).average() > 150) getValue('k') else getValue('W'))
        }

        fun color(ch: Char, y: Int, extra: Map<Char, Int>): Int? = extra[ch] ?: when (ch) {
            'T' -> shirt[y % shirt.size]
            't' -> shade(shirt[y % shirt.size], 0.8)
            'J' -> if (inShirt) shirt[y % shirt.size] else legs
            'j' -> if (inShirt) shade(shirt[y % shirt.size], 0.8) else legsShade
            else -> colors[ch]
        }

        fun stamp(rows: List<String>, ox: Int, oy: Int, extra: Map<Char, Int> = emptyMap()) {
            for ((j, row) in rows.withIndex()) {
                for ((i, ch) in row.withIndex()) {
                    if (ch == '.') continue
                    val x = ox + i
                    val y = oy + j
                    if (x !in 0 until SIZE || y !in 0 until SIZE) continue
                    val c = color(ch, y, extra) ?: continue
                    px[y * SIZE + x] = (0xFF shl 24) or c
                }
            }
        }

        val head = p.pair("head")
        val eyes = if (moment.blinking && blinks(p)) "closed" else p.word("eyes") ?: "open"
        val hair = hairs[look.hair] ?: hairs.values.first()
        if (head != null) {
            hair.grids.filter { it.label == "back" }.forEach { stamp(it.rows, head.first + it.x, head.second + it.y) }
        }
        for (line in p.lines) {
            when (line.first()) {
                // A bottom's grid stands in for a part of its name, and doesn't move.
                "use" -> bottom?.grids?.firstOrNull { it.label == line[1] }?.let {
                    stamp(it.rows, line[2].toInt() + it.x, line[3].toInt() + it.y)
                } ?: parts[line[1]]?.let {
                    stamp(frameOf("part ${line[1]}", it, moment), line[2].toInt() + it.x, line[3].toInt() + it.y)
                }
                "grid" -> p.gridsByLine[line]?.let { stamp(it.rows, it.x, it.y) }
                "@head" -> if (head != null) {
                    val (hx, hy) = head
                    face.grids.forEach { stamp(it.rows, hx + it.x, hy + it.y) }
                    face.lines.firstOrNull { it.first() == "eyes" && it.getOrNull(1) == eyes }?.drop(2)?.forEach { xy ->
                        val (ex, ey) = xy.split(',').map(String::toInt)
                        val x = hx + ex
                        val y = hy + ey
                        if (x in 0 until SIZE && y in 0 until SIZE) px[y * SIZE + x] = (0xFF shl 24) or colors.getValue('E')
                    }
                    hair.grids.filter { it.label == "front" }.forEach { stamp(it.rows, hx + it.x, hy + it.y) }
                    for (name in look.accessories.distinct().take(MAX_ACCESSORIES)) {
                        val acc = accessoryDefs[name] ?: continue
                        val extra = acc.lines.filter { it.first() == "A" || it.first() == "a" }
                            .associate { it.first().single() to it[1].toInt(16) }
                        acc.grids.forEach { stamp(it.rows, hx + it.x, hy + it.y, extra) }
                    }
                }
                "letter" -> look.letter?.uppercaseChar()?.let(glyphs::get)?.let { g ->
                    stamp(g.map { it.replace('#', 'L') }, line[1].toInt(), line[2].toInt())
                }
                "effect" -> signs[line[1]]?.let { stamp(frameOf("sign ${line[1]}", it, moment), line[2].toInt(), line[3].toInt()) }
            }
        }
        return Sprite(SIZE, SIZE, px)
    }

    // The rows of [grid] at [moment]: its own (frame 0) unless the moment says another frame.
    private fun frameOf(key: String, grid: Grid, moment: Moment): List<String> {
        val i = moment.frames[key] ?: return grid.rows
        return animations[key]?.all?.getOrNull(i) ?: grid.rows
    }

    /** The colours of an agent (its `agentFor` id), for its bar and its shirt until it chooses one. */
    private fun colorsOf(agent: String): List<Int> = agentColors[agent] ?: agentColors.getValue("unknown")

    /** [agent]'s colours (0xRRGGBB, its own first), as its bar has them; an agent the file doesn't have is `unknown`. */
    fun agentColors(agent: String): List<Int> = colorsOf(agent)

    /** Whose colours an agent wears, from its ACP `agentInfo` name (or title). */
    fun agentFor(agentName: String?): String {
        val n = agentName?.lowercase() ?: return "unknown"
        val id = AGENT_NAMES.firstOrNull { (key, _) -> key in n }?.second ?: return "unknown"
        return if (id in agentColors) id else "unknown"
    }

    /**
     * The bar under a person: [agent]'s colours side by side, [BAR_WIDTH] x [BAR_HEIGHT],
     * outlined like the people (corners left out; in grey when the colours are as dark as
     * the outline, so it shows on a dark screen) and its lower row shaded.
     */
    fun bar(agent: String): Sprite {
        val colors = colorsOf(agent)
        val outline = palette.getValue(if (colors.map(::luminance).average() < DARK) 'G' else 'k')
        val inner = BAR_WIDTH - 2
        val px = IntArray(BAR_WIDTH * BAR_HEIGHT)
        for (y in 0 until BAR_HEIGHT) {
            for (x in 0 until BAR_WIDTH) {
                val edgeX = x == 0 || x == BAR_WIDTH - 1
                val edgeY = y == 0 || y == BAR_HEIGHT - 1
                if (edgeX && edgeY) continue
                val c = if (edgeX || edgeY) {
                    outline
                } else {
                    val base = colors[(x - 1) * colors.size / inner]
                    if (y == BAR_HEIGHT - 2) shade(base, 0.8) else base
                }
                px[y * BAR_WIDTH + x] = (0xFF shl 24) or c
            }
        }
        return Sprite(BAR_WIDTH, BAR_HEIGHT, px)
    }

    /**
     * A look for an agent that hasn't chosen its own yet: the same every time for [seed] (its
     * project folder, say), so its person doesn't change between restarts or devices.
     */
    fun defaultLook(seed: String, agent: String, letter: Char?): Look {
        var h = 17
        for (c in seed) h = h * 31 + c.code
        val n = h and 0x7FFFFFFF
        val styles = hairStyles.filter { it != "bald" }
        return Look(
            skin = skins[n % skins.size],
            hair = styles[(n / 7) % styles.size],
            hairColor = NATURAL_HAIR.filter { it in hairColors }.let { it[(n / 53) % it.size] },
            letter = letter?.uppercaseChar()?.takeIf { it in glyphs },
            agent = agent,
        )
    }

    /**
     * The look an agent chose ([skin], [hair], ... as option ids), over [default]: a part it
     * didn't choose, or chose with an id this file doesn't have, stays the default's (for the
     * shirt, the agent's own colours). The bar is always the agent's.
     */
    fun chosen(
        default: Look,
        skin: String?,
        hair: String?,
        hairColor: String?,
        accessories: List<String>,
        letter: Char?,
        shirt: String? = null,
        bottom: String? = null,
        bottomColor: String? = null,
    ): Look =
        default.copy(
            skin = skin?.takeIf { it in skins } ?: default.skin,
            hair = hair?.takeIf { it in hairs } ?: default.hair,
            hairColor = hairColor?.takeIf { it in hairColors } ?: default.hairColor,
            accessories = accessories.filter { it in accessoryDefs }.distinct().take(MAX_ACCESSORIES),
            letter = letter?.uppercaseChar()?.takeIf { it in glyphs },
            shirt = shirt?.takeIf { it in shirts },
            bottom = bottom?.takeIf { it in bottomDefs } ?: default.bottom,
            bottomColor = bottomColor?.takeIf { it in bottomColors } ?: default.bottomColor,
        )

    private class Grid(val label: String, val x: Int, val y: Int, val rows: MutableList<String> = mutableListOf())

    /** A part's or sign's frames, each built whole ([all] 0 is its grid), shown [fps] a second. */
    private class Frames(val all: List<List<String>>, val fps: Int)

    /** The face's `blink`: [eyes] close for [closedMs] once every [everyMs]. */
    private class Blink(val closedMs: Long, val everyMs: Long, val eyes: Set<String>)

    private class Section(val kind: String, val name: String, val args: List<String>) {
        val lines = mutableListOf<List<String>>()
        val grids = mutableListOf<Grid>()
        val gridsByLine = HashMap<List<String>, Grid>()
        /** Its `frame` blocks, as written (only what changes). */
        val frames = mutableListOf<Grid>()

        fun pair(key: String): Pair<Int, Int>? {
            val l = lines.firstOrNull { it.first() == key } ?: return null
            if (l.getOrNull(1) == "none") return null
            return l[1].toInt() to l[2].toInt()
        }

        fun word(key: String): String? = lines.firstOrNull { it.first() == key }?.getOrNull(1)
    }

    companion object {
        const val SIZE = 32
        const val HEAD_WIDTH = 20
        const val HEAD_HEIGHT = 18
        const val IDLE_POSE = "sleep"
        const val MAX_ACCESSORIES = 2
        const val BAR_WIDTH = 22
        const val BAR_HEIGHT = 4
        private const val DARK = 60.0
        private const val DEFAULT_FPS = 4
        private const val MAX_FPS = 30

        private val KINDS = setOf("palette", "option", "agent", "face", "hair", "accessory", "bottom", "part", "pose", "sign", "glyph")

        // Agent names (as ACP adapters report them) to their colours; the first that matches wins.
        private val AGENT_NAMES = listOf(
            "claude" to "claude",
            "gemini" to "gemini",
            "codex" to "codex",
            "openai" to "codex",
            "copilot" to "copilot",
            "qwen" to "qwen",
            "mistral" to "mistral",
            "vibe" to "mistral",
            "deepseek" to "deepseek",
            "opencode" to "opencode",
            "goose" to "goose",
            "ollama" to "local",
            "llama" to "local",
            "lmstudio" to "local",
        )

        private val NATURAL_HAIR = listOf("black", "dark-brown", "brown", "auburn", "ginger", "blond", "platinum", "grey")

        /** The people in this library's `sprites.txt`. */
        val default: PixelPeople by lazy {
            // An absolute path: R8 may move this class to another package in a release build.
            val text = PixelPeople::class.java.getResourceAsStream("/com/droidacp/core/people/sprites.txt")
                ?.bufferedReader()?.use { it.readText() }
                ?: error("sprites.txt is missing")
            parse(text)
        }

        fun parse(text: String): PixelPeople {
            val sections = mutableListOf<Section>()
            var cur: Section? = null
            var grid: Grid? = null
            for (raw in text.lines()) {
                if (grid != null) {
                    if (raw.isBlank()) grid = null else grid.rows += raw.trim()
                    continue
                }
                val s = raw.trim()
                if (s.isEmpty() || s.startsWith("#")) continue
                val w = s.split(Regex("\\s+"))
                when {
                    w[0] in KINDS -> {
                        cur = Section(w[0], w.getOrElse(1) { "" }, w.drop(2)).also(sections::add)
                        if (w[0] == "glyph") grid = Grid("glyph", 0, 0).also { cur.grids += it }
                    }
                    w[0] == "grid" -> {
                        val section = cur ?: error("a grid outside a section")
                        grid = Grid(w[1], w[2].toInt(), w[3].toInt())
                        section.grids += grid
                        section.lines += w
                        section.gridsByLine[w] = grid
                    }
                    // Kept apart from the grids, so a part or sign still has one grid.
                    w[0] == "frame" -> grid = Grid("frame", 0, 0).also { (cur ?: error("a frame outside a section")).frames += it }
                    else -> (cur ?: error("\"$s\" outside a section")).lines += w
                }
            }
            val palette = HashMap<Char, Int>()
            val options = LinkedHashMap<String, LinkedHashMap<String, Int>>()
            val shades = HashMap<String, HashMap<String, Int>>()
            val agents = LinkedHashMap<String, List<Int>>()
            val hairs = LinkedHashMap<String, Section>()
            val accessories = LinkedHashMap<String, Section>()
            val bottoms = LinkedHashMap<String, Section>()
            val parts = HashMap<String, Grid>()
            val poses = LinkedHashMap<String, Section>()
            val signs = HashMap<String, Grid>()
            val glyphs = HashMap<Char, List<String>>()
            var face: Section? = null
            val animations = HashMap<String, Frames>()
            val problems = mutableListOf<String>()
            for (sec in sections) {
                if (sec.frames.isNotEmpty()) {
                    if (sec.kind == "part" || sec.kind == "sign") {
                        framesOf(sec, problems)?.let { animations["${sec.kind} ${sec.name}"] = it }
                    } else {
                        problems += "${sec.kind} ${sec.name}: only a part or a sign has frames"
                    }
                }
                when (sec.kind) {
                    "palette" -> sec.lines.forEach { palette[it[0].single()] = it[1].toInt(16) }
                    "option" -> sec.lines.forEach {
                        options.getOrPut(sec.name, ::LinkedHashMap)[it[0]] = it[1].toInt(16)
                        // A colour may say its own shade, else it's worked out.
                        it.getOrNull(2)?.let { shade -> shades.getOrPut(sec.name, ::HashMap)[it[0]] = shade.toInt(16) }
                    }
                    "agent" -> agents[sec.name] = sec.args.map { it.toInt(16) }
                    "face" -> face = sec
                    "hair" -> hairs[sec.name] = sec
                    "accessory" -> accessories[sec.name] = sec
                    "bottom" -> bottoms[sec.name] = sec
                    "part" -> parts[sec.name] = sec.grids.single()
                    "pose" -> poses[sec.name] = sec
                    "sign" -> signs[sec.name] = sec.grids.single()
                    "glyph" -> glyphs[sec.name.single()] = sec.grids.single().rows
                }
            }
            val faceSection = face ?: error("no face in sprites.txt")
            return PixelPeople(
                palette, options, shades, agents, faceSection, hairs, accessories, bottoms, parts, poses,
                signs, glyphs, animations, blinkOf(faceSection, problems), problems,
            )
        }

        /** fnv1a32 of [id]'s UTF-8, unsigned: a person's [moment] phase, the same in every app. */
        fun phaseOf(id: String): Long {
            var h = 0x811c9dc5L
            for (b in id.encodeToByteArray()) {
                h = ((h xor (b.toLong() and 0xFF)) * 0x01000193L) and 0xFFFFFFFFL
            }
            return h
        }

        /**
         * A section's frames built whole: frame n is frame n-1 with the cells its block changes
         * (a letter paints, `.` clears, `_` keeps). Every block is the grid's height by its widest
         * row (shorter rows count as `.`-padded). One block of another size makes the whole
         * section still, since the frames after it build on it.
         */
        private fun framesOf(sec: Section, problems: MutableList<String>): Frames? {
            val base = sec.grids.single().rows
            val w = base.maxOfOrNull { it.length } ?: return null
            var prev = base.map { it.padEnd(w, '.') }
            val all = mutableListOf<List<String>>(base.toList())
            for ((i, f) in sec.frames.withIndex()) {
                if (f.rows.size != base.size || f.rows.any { it.length != w }) {
                    problems += "${sec.kind} ${sec.name}: frame ${i + 1} isn't $w x ${base.size}, so it stays still"
                    return null
                }
                prev = prev.zip(f.rows) { was, row -> String(CharArray(w) { k -> if (row[k] == '_') was[k] else row[k] }) }
                all += prev
            }
            val fps = sec.word("fps")
            val n = fps?.toIntOrNull()?.takeIf { it in 1..MAX_FPS }
            if (fps != null && n == null) problems += "${sec.kind} ${sec.name}: fps $fps isn't 1 to $MAX_FPS, so it's $DEFAULT_FPS"
            return Frames(all, n ?: DEFAULT_FPS)
        }

        // The face's `blink <closed ms> <every ms> <eyes...>`, if it has a good one.
        private fun blinkOf(face: Section, problems: MutableList<String>): Blink? {
            val l = face.lines.firstOrNull { it.first() == "blink" } ?: return null
            val closed = l.getOrNull(1)?.toLongOrNull()
            val every = l.getOrNull(2)?.toLongOrNull()
            val eyes = l.drop(3).toSet()
            val hasClosed = face.lines.any { it.first() == "eyes" && it.getOrNull(1) == "closed" }
            if (closed == null || every == null || closed <= 0 || every <= closed || eyes.isEmpty() || !hasClosed) {
                problems += "face: \"${l.joinToString(" ")}\" isn't blink <closed ms> <every ms> <eyes...> with eyes closed, so no one blinks"
                return null
            }
            return Blink(closed, every, eyes)
        }

        private fun shade(c: Int, f: Double): Int =
            (((c shr 16 and 0xFF) * f).toInt() shl 16) or (((c shr 8 and 0xFF) * f).toInt() shl 8) or ((c and 0xFF) * f).toInt()

        private fun mix(a: Int, b: Int, t: Double): Int {
            fun ch(shift: Int) = ((a shr shift and 0xFF) * (1 - t) + (b shr shift and 0xFF) * t).toInt()
            return (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
        }

        private fun luminance(c: Int): Double = 0.3 * (c shr 16 and 0xFF) + 0.59 * (c shr 8 and 0xFF) + 0.11 * (c and 0xFF)
    }
}
