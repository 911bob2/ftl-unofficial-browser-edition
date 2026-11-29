package xyz.znix.xftl.game

import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Where the flight HUD's groups sit on screens of any shape (docs/HUD_LAYOUT.md). Neither FTL on Windows nor on iPad
 * moves its HUD; this is our own setting, off by default.
 *
 * - [Mode.ORIGINAL]: the game's own layout, unchanged (the default). Every group's shift is zero.
 * - [Mode.WIDE]: the picture takes the whole screen; the groups go to its edges and corners and the ships apart.
 * - [Mode.CUSTOM]: the whole screen too; the groups stand where the player put them ([places], the arranger [Editor]).
 *
 * Two layouts: the touch layout (Android, [touch] true: a W x 768 canvas whose controls are a 1024 x 768 block at
 * [TouchMode.hudX]) and the desktop layout (the website: a W x H frame whose HUD is the 1280 x 720 one, its systems bar
 * kept at the bottom and the target box at the right by the HUD code itself). A group's shift is how far it is drawn
 * from that natural place: the drawing code translates the group by it and maps the pointer back by it, so what takes a
 * finger is what is drawn. [beginFrame] works the shifts out once per frame; input between frames uses the last frame's.
 */
object HudLayout {
    enum class Mode(val key: String) {
        ORIGINAL("original"), WIDE("wide"), CUSTOM("custom");

        companion object {
            @JvmStatic
            fun of(key: String?): Mode = entries.firstOrNull { it.key == key } ?: ORIGINAL
        }
    }

    /**
     * A group of the HUD that moves as one. [h] and [v]: its home in Wide (-1 left or top, 0 centre, 1 right or bottom).
     * [inTouch], [inDesktop]: whether the layout has it.
     */
    enum class Group(val id: String, val h: Int, val v: Int, val inTouch: Boolean, val inDesktop: Boolean) {
        /** Hull, shields, evade and oxygen, fuel, missiles, drone parts, scrap, the jump, ship and store buttons. */
        STATUS("status", -1, -1, true, true),
        /** The crew list and its station buttons. */
        CREW("crew", -1, -1, true, true),
        /** The reactor and the system bar with the weapons and drones (their boxes grow out of their systems' bars). */
        SYSTEMS("systems", -1, 1, true, true),
        /** The target box with the enemy ship. */
        ENEMY("enemy", 1, 0, true, true),
        /** Touch: the options button. (The desktop's sits in the top row, with STATUS.) */
        OPTIONS("options", 1, -1, true, false),
        /** Touch: the pause button, the subsystems beside it and the dock above it. */
        PAUSE("pause", 1, 1, true, false),
        /** Desktop: the subsystem panel, which the HUD keeps at the frame's bottom right. (Touch: with PAUSE.) */
        SUBSYSTEMS("subsystems", 1, 1, false, true);

        companion object {
            @JvmStatic
            fun of(id: String): Group? = entries.firstOrNull { it.id == id }
        }
    }

    /**
     * A group's place in Custom, kept apart from the screen's size: the group's corner [ax], [ay] (0 left or top, 0.5
     * centre, 1 right or bottom) sits at the same corner of the screen's safe area, moved by [ox], [oy] units.
     */
    data class Place(val ax: Float, val ay: Float, val ox: Int, val oy: Int)

    /** The setting (the host sets it before a game starts; the website at once too). */
    @JvmField
    @Volatile
    var mode = Mode.ORIGINAL

    /** Custom: each group's place; a group without one stands where Wide puts it. */
    @JvmField
    @Volatile
    var places: Map<Group, Place> = emptyMap()

    /** The screen's edges the groups keep clear of (a camera cutout, rounded corners), in frame units; set by the host. */
    @JvmField
    var safeLeft = 0
    @JvmField
    var safeRight = 0
    @JvmField
    var safeTop = 0
    @JvmField
    var safeBottom = 0

    /** Custom places changed in the arranger ([Editor.done]): the host keeps them ([serialize]). */
    @JvmField
    var onSaved: ((String) -> Unit)? = null

    /** The arranger is to open the next time the flight HUD is drawn (the host's "Arrange the controls"). */
    @JvmField
    @Volatile
    var arrangeRequested = false

    /** The layout moves anything at all: not Original. */
    @JvmStatic
    val on: Boolean get() = mode != Mode.ORIGINAL

    // ---- the frame ----------------------------------------------------------------------------------------------------
    /** The last frame's layout: touch or desktop, its size and (touch) the block's left edge. */
    var touch = false
        private set
    var frameW = 1280
        private set
    var frameH = 720
        private set
    private var blockX = 0

    private val shiftX = IntArray(Group.entries.size)
    private val shiftY = IntArray(Group.entries.size)

    /** Each group's extent in its layout's base coordinates (x, y, w, h), as the HUD last reported it ([extent]). */
    private val extents = Array(Group.entries.size) { IntArray(4) }
    private val reported = BooleanArray(Group.entries.size)

    /** The base layout's size: the touch block 1024 x 768 or the desktop's 1280 x 720. */
    val baseW: Int get() = if (touch) TouchMode.HUD_W else 1280
    val baseH: Int get() = if (touch) TouchMode.HUD_H else 720

    @JvmStatic
    fun dx(group: Group): Int = shiftX[group.ordinal]

    @JvmStatic
    fun dy(group: Group): Int = shiftY[group.ordinal]

    /**
     * The HUD reports where [group] is drawn this frame, base coordinates. Groups whose size changes (the crew list, the
     * system bar) keep their place by their anchored edge.
     */
    @JvmStatic
    fun extent(group: Group, x: Int, y: Int, w: Int, h: Int) {
        val e = extents[group.ordinal]
        e[0] = x; e[1] = y; e[2] = w; e[3] = h
        reported[group.ordinal] = true
    }

    /**
     * [group]'s base extent: as reported, else its usual size, with the elements Hyperspace and the mods add that move
     * with it ([members], those that widen it: [Member.grows]) inside, as far as the base layout goes.
     */
    fun baseExtent(group: Group): IntArray {
        val e = if (reported[group.ordinal]) extents[group.ordinal] else defaultExtent(group, touch)
        var x0 = e[0]; var y0 = e[1]; var x1 = e[0] + e[2]; var y1 = e[1] + e[3]
        var grown = false
        for (m in members) {
            if (m.group != group || !m.grows) continue
            val mx0 = m.x0.coerceAtLeast(0); val my0 = m.y0.coerceAtLeast(0)
            val mx1 = m.x1.coerceAtMost(baseW); val my1 = m.y1.coerceAtMost(baseH)
            if (mx1 <= mx0 || my1 <= my0) continue
            if (mx0 < x0) { x0 = mx0; grown = true }
            if (my0 < y0) { y0 = my0; grown = true }
            if (mx1 > x1) { x1 = mx1; grown = true }
            if (my1 > y1) { y1 = my1; grown = true }
        }
        return if (grown) intArrayOf(x0, y0, x1 - x0, y1 - y0) else e
    }

    /**
     * An element Hyperspace or a mod adds to the flight HUD that moves with [group] ([key]: what it is, for the
     * arranger's tag: "mod" a script's drawing, "more-info", "event" an event button, "hull" a hull number, "timer"
     * triggered-event boxes, "button" another desktop button): its rectangle in the base layout (x0, y0, x1, y1).
     */
    class Member(@JvmField val key: String, @JvmField val group: Group, @JvmField val x0: Int, @JvmField val y0: Int,
                 @JvmField val x1: Int, @JvmField val y1: Int, @JvmField val grows: Boolean = true)

    /** The last frame's [Member]s. */
    @JvmStatic
    var members: List<Member> = emptyList()
        private set
    private val frameMembers = ArrayList<Member>()

    /**
     * The HUD reports an element of [group] this frame, base coordinates ([Member]). It widens its group ([Member.grows]) when it stands beside it, its middle outside the group's
     * own extent (a piece the touch HUD puts next to the status bar); one whose middle is inside does not (an image's
     * clear margin or a button's frame reaching a row past the bar: Original has the same group, and a wider box would
     * only be an overlap the screen does not show). [canGrow] false: never (a script's drawing, [HudLuaMap]).
     */
    @JvmStatic
    @JvmOverloads
    fun member(key: String, group: Group, x0: Int, y0: Int, x1: Int, y1: Int, canGrow: Boolean = true) {
        if (x1 <= x0 || y1 <= y0) return
        val e = if (reported[group.ordinal]) extents[group.ordinal] else defaultExtent(group, touch)
        val mx = (x0 + x1) / 2; val my = (y0 + y1) / 2
        val beside = mx < e[0] || my < e[1] || mx >= e[0] + e[2] || my >= e[1] + e[3]
        frameMembers += Member(key, group, x0, y0, x1, y1, canGrow && beside)
    }

    /** Where [m] is drawn now, frame coordinates (x, y, w, h). */
    fun placedMember(m: Member): IntArray {
        val n = natural(m.group)
        val e = baseExtent(m.group)
        // the group's base corner to its natural place, then its shift
        val ox = n[0] - e[0] + dx(m.group)
        val oy = n[1] - e[1] + dy(m.group)
        return intArrayOf(m.x0 + ox, m.y0 + oy, m.x1 - m.x0, m.y1 - m.y0)
    }

    /** The usual extents, base coordinates, before the HUD has reported. */
    @JvmStatic
    fun defaultExtent(group: Group, touch: Boolean): IntArray = if (touch) when (group) {
        Group.STATUS -> intArrayOf(0, 0, 790, 64)
        Group.CREW -> intArrayOf(0, 106, 190, 314)
        Group.SYSTEMS -> intArrayOf(0, 600, 690, 168)
        Group.ENEMY -> intArrayOf(571, 72, 432, 534)
        Group.OPTIONS -> intArrayOf(968, 0, 56, 56)
        Group.PAUSE -> intArrayOf(606, 600, 418, 168)
        Group.SUBSYSTEMS -> intArrayOf(0, 0, 0, 0)
    } else when (group) {
        Group.STATUS -> intArrayOf(0, 0, 860, 140)
        Group.CREW -> intArrayOf(0, 140, 120, 200)
        Group.SYSTEMS -> intArrayOf(0, 500, 780, 220)
        Group.ENEMY -> intArrayOf(852, 45, 428, 560)
        Group.SUBSYSTEMS -> intArrayOf(1015, 633, 265, 87)
        else -> intArrayOf(0, 0, 0, 0)
    }

    /**
     * Where [group] stands with no shift, frame coordinates (x, y, w, h): the touch block's place, or the desktop HUD's
     * own (its system bar at the bottom of a taller frame, its target box at the right of a wider one).
     */
    fun natural(group: Group): IntArray {
        val e = baseExtent(group)
        return if (touch) intArrayOf(e[0] + blockX, e[1], e[2], e[3])
        else when (group) {
            Group.SYSTEMS -> intArrayOf(e[0], e[1] + frameH - 720, e[2], e[3])
            Group.ENEMY -> intArrayOf(e[0] + frameW - 1280, e[1], e[2], e[3])
            Group.SUBSYSTEMS -> intArrayOf(e[0] + frameW - 1280, e[1] + frameH - 720, e[2], e[3])
            else -> e.copyOf()
        }
    }

    /** Where [group] is drawn now, frame coordinates (x, y, w, h). */
    fun placed(group: Group): IntArray = natural(group).also { it[0] += dx(group); it[1] += dy(group) }

    fun groups(): List<Group> = Group.entries.filter { if (touch) it.inTouch else it.inDesktop }

    /**
     * Once per flight frame, before the HUD draws: the layout ([touchLayout]), the frame's size and the shifts.
     * Original: every shift zero, whatever the frame. [canArrange]: no window is open and the ship is not jumping, so a
     * requested arranger may open.
     */
    @JvmStatic
    fun beginFrame(touchLayout: Boolean, w: Int, h: Int, canArrange: Boolean) {
        if (touch != touchLayout) reported.fill(false)
        touch = touchLayout
        frameW = w
        frameH = h
        blockX = if (touchLayout) (w - TouchMode.HUD_W) / 2 else 0
        if (arrangeRequested && mode == Mode.CUSTOM && canArrange) {
            arrangeRequested = false
            editor.open()
        }
        val custom = if (editor.isOpen) editor.working else places
        for (g in Group.entries) {
            var sx = 0
            var sy = 0
            if (mode != Mode.ORIGINAL && (if (touch) g.inTouch else g.inDesktop)) {
                val place = if (mode == Mode.CUSTOM || editor.isOpen) custom[g] else null
                if (place != null) {
                    val n = natural(g)
                    val at = rectFor(place, n[2], n[3])
                    sx = at[0] - n[0]
                    sy = at[1] - n[1]
                } else {
                    sx = wideShiftX(g)
                    sy = wideShiftY(g)
                }
            }
            shiftX[g.ordinal] = sx
            shiftY[g.ordinal] = sy
        }
        HudLuaMap.newFrame()
    }

    /** Once per flight frame after the HUD drew: this frame's members (and the scripts' pieces) are the ones the next uses. */
    @JvmStatic
    fun endFrame() {
        if (!touch) for (c in HudLuaMap.clusters) {
            val g = c.group ?: continue
            // a script's drawing goes with the group its middle lies in (HudLuaMap.groupAt) and does not widen it: its
            // quads carry the images' clear margins (Multiverse's hazard icons reach 2 below the status bar), and Original
            // has none of them, so a wider group would only be an overlap the screen does not show
            member("mod", g, c.base[0].toInt(), c.base[1].toInt(), Math.ceil(c.base[2].toDouble()).toInt(), Math.ceil(c.base[3].toDouble()).toInt(), false)
        }
        members = ArrayList(frameMembers)
        frameMembers.clear()
    }

    /** Wide: left groups to the safe left edge, right groups to the safe right edge, keeping their margins. */
    private fun wideShiftX(g: Group): Int = if (touch) when (g.h) {
        -1 -> safeLeft - blockX
        1 -> frameW - safeRight - TouchMode.HUD_W - blockX
        else -> 0
    } else when (g.h) {
        // the desktop HUD already stands at the left, its target box at the frame's right edge
        -1 -> safeLeft
        1 -> -safeRight
        else -> 0
    }

    /** Wide: on a frame taller than the base the target box stays in the middle (the system bar is at the bottom). */
    private fun wideShiftY(g: Group): Int = if (touch) 0 else when (g.v) {
        -1 -> safeTop
        1 -> -safeBottom
        else -> (frameH - 720) / 2
    }

    /** The frame rectangle (x, y, w, h) a group of [w] x [h] takes at [place]. */
    fun rectFor(place: Place, w: Int, h: Int): IntArray {
        val areaW = frameW - safeLeft - safeRight
        val areaH = frameH - safeTop - safeBottom
        val x = safeLeft + (place.ax * (areaW - w)).roundToInt() + place.ox
        val y = safeTop + (place.ay * (areaH - h)).roundToInt() + place.oy
        return intArrayOf(x.coerceIn(0, maxOf(0, frameW - w)), y.coerceIn(0, maxOf(0, frameH - h)), w, h)
    }

    /** The place that puts a group of [w] x [h] at frame (x, y): its corner is the screen third its middle is in. */
    fun placeFor(x: Int, y: Int, w: Int, h: Int): Place {
        val areaW = frameW - safeLeft - safeRight
        val areaH = frameH - safeTop - safeBottom
        fun anchor(mid: Float, size: Int): Float = when {
            mid < size / 3f -> 0f
            mid > size * 2 / 3f -> 1f
            else -> 0.5f
        }
        val ax = anchor(x - safeLeft + w / 2f, areaW)
        val ay = anchor(y - safeTop + h / 2f, areaH)
        return Place(ax, ay, x - safeLeft - (ax * (areaW - w)).roundToInt(), y - safeTop - (ay * (areaH - h)).roundToInt())
    }

    /** Wide's places for every group of the current layout (where the arranger's Reset puts them). */
    fun widePlaces(): Map<Group, Place> = groups().associateWith { g ->
        val n = natural(g)
        placeFor(n[0] + wideShiftX(g), n[1] + wideShiftY(g), n[2], n[3])
    }

    // ---- the player's ship ---------------------------------------------------------------------------------------------
    /**
     * How far the player's ship moves right of its natural place: half the room the groups at the sides made, so it
     * keeps the middle between the crew list and the target box (Custom too; a crew list put on the right or a target
     * box put on the left leaves the screen's edge as that side's bound).
     */
    @JvmStatic
    fun shipShiftX(hasEnemy: Boolean): Int {
        if (mode == Mode.ORIGINAL) return 0
        // Custom may put the crew list on the right or the target box on the left: then the screen's edge bounds the room
        val crew = placed(Group.CREW)
        val left = if (crew[0] + crew[2] / 2 < frameW / 2) crew[0] + crew[2] else safeLeft
        val enemy = placed(Group.ENEMY)
        val right = if (hasEnemy && enemy[0] + enemy[2] / 2 >= frameW / 2) enemy[0] else frameW - safeRight
        val naturalCrew = natural(Group.CREW)
        val naturalLeft = naturalCrew[0] + naturalCrew[2]
        // the desktop ship's own place is made for the 1280 frame's target box, whatever the frame's width
        val naturalRight = when {
            !hasEnemy -> if (touch) blockX + TouchMode.HUD_W else 1280
            touch -> natural(Group.ENEMY)[0]
            else -> baseExtent(Group.ENEMY)[0]
        }
        return ((left + right) - (naturalLeft + naturalRight)) / 2
    }

    /** The ship's vertical move: the middle of a frame taller than the base (desktop). */
    @JvmStatic
    fun shipShiftY(): Int = if (mode == Mode.ORIGINAL || touch) 0 else (frameH - 720) / 2

    // ---- what is under the pointer -------------------------------------------------------------------------------------
    /** The topmost group whose drawn place holds frame (x, y), or null. */
    fun groupAt(x: Int, y: Int): Group? = groups().lastOrNull { g ->
        val r = placed(g)
        x >= r[0] && x < r[0] + r[2] && y >= r[1] && y < r[1] + r[3]
    }

    // ---- keeping the places -----------------------------------------------------------------------------------------
    /** "status:0,0,10,4;crew:..." (group id, ax, ay, ox, oy). */
    @JvmStatic
    fun serialize(places: Map<Group, Place>): String = places.entries.sortedBy { it.key.ordinal }.joinToString(";") { (g, p) ->
        "${g.id}:${fmt(p.ax)},${fmt(p.ay)},${p.ox},${p.oy}"
    }

    private fun fmt(f: Float) = if (f == 0.5f) "0.5" else f.roundToInt().toString()

    /** [serialize]'s text back; anything it cannot read is left out (that group stands where Wide puts it). */
    @JvmStatic
    fun parse(text: String?): Map<Group, Place> {
        if (text.isNullOrBlank()) return emptyMap()
        val out = LinkedHashMap<Group, Place>()
        for (item in text.split(';')) {
            val colon = item.indexOf(':')
            if (colon <= 0) continue
            val g = Group.of(item.substring(0, colon).trim()) ?: continue
            val n = item.substring(colon + 1).split(',')
            if (n.size != 4) continue
            val ax = n[0].trim().toFloatOrNull() ?: continue
            val ay = n[1].trim().toFloatOrNull() ?: continue
            val ox = n[2].trim().toIntOrNull() ?: continue
            val oy = n[3].trim().toIntOrNull() ?: continue
            if (ax !in ANCHORS || ay !in ANCHORS || abs(ox) > 10000 || abs(oy) > 10000) continue
            out[g] = Place(ax, ay, ox, oy)
        }
        return out
    }

    private val ANCHORS = setOf(0f, 0.5f, 1f)

    /** The host's setting at a game's start: [modeKey] ("original", "wide", "custom") and Custom's places. */
    @JvmStatic
    fun configure(modeKey: String?, customPlaces: String?) {
        mode = Mode.of(modeKey)
        places = parse(customPlaces)
    }

    // ---- the arranger ---------------------------------------------------------------------------------------------------
    @JvmField
    val editor = Editor()

    /**
     * Custom's arranger: the game holds still, every group shows its frame and name, a pointer drags a group, which
     * snaps to the screen's (safe) edges and middle and to the other groups' edges and middles. Done keeps the places,
     * Cancel (Escape, Back) drops them, Reset puts every group where Wide has it.
     */
    class Editor {
        var isOpen = false
            private set

        /** The places while arranging (shown at once). */
        var working: Map<Group, Place> = emptyMap()
            private set

        /** The group being dragged, and the guides it snapped to (frame x and y lines). */
        var dragging: Group? = null
            private set
        val guidesX = ArrayList<Int>()
        val guidesY = ArrayList<Int>()

        private var grabX = 0
        private var grabY = 0
        private var startRect = IntArray(4)

        fun open() {
            if (isOpen) return
            isOpen = true
            working = HashMap(widePlaces() + places)
            dragging = null
        }

        fun reset() {
            working = HashMap(widePlaces())
        }

        fun done() {
            if (!isOpen) return
            places = HashMap(working)
            mode = Mode.CUSTOM
            isOpen = false
            dragging = null
            guidesX.clear(); guidesY.clear()
            onSaved?.invoke(serialize(places))
        }

        fun cancel() {
            isOpen = false
            dragging = null
            guidesX.clear(); guidesY.clear()
        }

        /** A pointer came down at frame ([x], [y]): true when it took a group. */
        fun down(x: Int, y: Int): Boolean {
            val g = groupAt(x, y) ?: return false
            dragging = g
            grabX = x
            grabY = y
            startRect = placed(g)
            return true
        }

        /** The held group follows the pointer, snapped. */
        fun move(x: Int, y: Int) {
            val g = dragging ?: return
            val w = startRect[2]
            val h = startRect[3]
            val rawX = startRect[0] + x - grabX
            val rawY = startRect[1] + y - grabY
            guidesX.clear(); guidesY.clear()
            val others = groups().filter { it != g }.map { placed(it) }
            val linesX = ArrayList<Int>().apply {
                add(safeLeft); add(frameW - safeRight); add(frameW / 2)
                for (o in others) { add(o[0]); add(o[0] + o[2]); add(o[0] + o[2] / 2) }
            }
            val linesY = ArrayList<Int>().apply {
                add(safeTop); add(frameH - safeBottom); add(frameH / 2)
                for (o in others) { add(o[1]); add(o[1] + o[3]); add(o[1] + o[3] / 2) }
            }
            val sx = snap(rawX, w, linesX, guidesX)
            val sy = snap(rawY, h, linesY, guidesY)
            val nx = sx.coerceIn(0, maxOf(0, frameW - w))
            val ny = sy.coerceIn(0, maxOf(0, frameH - h))
            working = HashMap(working).also { it[g] = placeFor(nx, ny, w, h) }
        }

        fun up() {
            dragging = null
            guidesX.clear(); guidesY.clear()
        }

        /** Groups that cover each other now (the arranger marks them). */
        fun overlapping(): Set<Group> {
            val out = HashSet<Group>()
            val list = groups()
            for (i in list.indices) for (j in i + 1 until list.size) {
                if (overlaps(placed(list[i]), placed(list[j]))) { out += list[i]; out += list[j] }
            }
            return out
        }
    }

    /** The edge or middle of a span [start, start + size) nearest a line within [SNAP] moves onto it. */
    @JvmStatic
    fun snap(start: Int, size: Int, lines: List<Int>, hit: MutableList<Int>): Int {
        var best = start
        var bestD = SNAP + 1
        for (line in lines) {
            for ((k, edge) in intArrayOf(start, start + size / 2, start + size).withIndex()) {
                val d = abs(line - edge)
                if (d < bestD) {
                    bestD = d
                    best = line - when (k) { 0 -> 0; 1 -> size / 2; else -> size }
                }
            }
        }
        if (bestD <= SNAP) {
            for (line in lines) if (line == best || line == best + size / 2 || line == best + size) if (line !in hit) hit += line
            return best
        }
        return start
    }

    @JvmStatic
    fun overlaps(a: IntArray, b: IntArray): Boolean =
        a[0] < b[0] + b[2] && b[0] < a[0] + a[2] && a[1] < b[1] + b[3] && b[1] < a[1] + a[3]

    /** How close (frame units) an edge comes to a line before it snaps there. */
    const val SNAP = 12

    // ---- the frame's shape --------------------------------------------------------------------------------------------
    /**
     * The desktop layout's frame for a view of [viewW] x [viewH] (any units): 1280 x 720 in Original; otherwise the
     * view's shape at 720 high (wider) or 1280 wide (taller), the shape kept between 4:3 and 32:9 (beyond, borders).
     */
    @JvmStatic
    fun desktopFrame(viewW: Int, viewH: Int): IntArray {
        if (!on || viewW <= 0 || viewH <= 0) return intArrayOf(1280, 720)
        val shape = (viewW / viewH.toDouble()).coerceIn(4.0 / 3.0, 32.0 / 9.0)
        return if (shape >= 16.0 / 9.0) intArrayOf((720 * shape).roundToInt(), 720)
        else intArrayOf(1280, (1280 / shape).roundToInt())
    }

    /**
     * The groups' places for a screen of [w] x [h] frame units in [mode] with Custom's [customPlaces], without touching the
     * running game's layout: for the settings' picture of the screen (usual extents). Touch: the block centred, as in flight.
     */
    @JvmStatic
    fun preview(touchLayout: Boolean, w: Int, h: Int, mode: Mode, customPlaces: Map<Group, Place>, safeL: Int = 0, safeR: Int = 0): Map<Group, IntArray> {
        val blockX0 = if (touchLayout) (w - TouchMode.HUD_W) / 2 else 0
        val out = LinkedHashMap<Group, IntArray>()
        for (g in Group.entries.filter { if (touchLayout) it.inTouch else it.inDesktop }) {
            val e = defaultExtent(g, touchLayout)
            val n = if (touchLayout) intArrayOf(e[0] + blockX0, e[1], e[2], e[3]) else when (g) {
                Group.SYSTEMS -> intArrayOf(e[0], e[1] + h - 720, e[2], e[3])
                Group.ENEMY -> intArrayOf(e[0] + w - 1280, e[1], e[2], e[3])
                Group.SUBSYSTEMS -> intArrayOf(e[0] + w - 1280, e[1] + h - 720, e[2], e[3])
                else -> e.copyOf()
            }
            val r = n.copyOf()
            if (mode != Mode.ORIGINAL) {
                val place = if (mode == Mode.CUSTOM) customPlaces[g] else null
                if (place != null) {
                    val areaW = w - safeL - safeR
                    r[0] = (safeL + (place.ax * (areaW - n[2])).roundToInt() + place.ox).coerceIn(0, maxOf(0, w - n[2]))
                    r[1] = ((place.ay * (h - n[3])).roundToInt() + place.oy).coerceIn(0, maxOf(0, h - n[3]))
                } else if (touchLayout) {
                    r[0] += when (g.h) { -1 -> safeL - blockX0; 1 -> w - safeR - TouchMode.HUD_W - blockX0; else -> 0 }
                } else {
                    r[0] += when (g.h) { -1 -> safeL; 1 -> -safeR; else -> 0 }
                    if (g.v == 0) r[1] += (h - 720) / 2
                }
            }
            out[g] = r
        }
        return out
    }

    /** Tests: back to the defaults. */
    @JvmStatic
    fun reset() {
        mode = Mode.ORIGINAL
        places = emptyMap()
        safeLeft = 0; safeRight = 0; safeTop = 0; safeBottom = 0
        arrangeRequested = false
        editor.cancel()
        reported.fill(false)
        shiftX.fill(0); shiftY.fill(0)
        touch = false
        frameW = 1280; frameH = 720; blockX = 0
        HudLuaMap.reset()
        members = emptyList(); frameMembers.clear()
    }
}
