package xyz.znix.xftl.game

import xyz.znix.xftl.f
import xyz.znix.xftl.rendering.Colour
import xyz.znix.xftl.rendering.Graphics
import xyz.znix.xftl.rendering.NativeFonts

/**
 * Settings > Screen > Custom's arranger, drawn over the flight screen (HudLayout.Editor holds the places): the game
 * holds still under a veil, each HUD group shows its frame and name and follows a finger or the mouse, snapping to the
 * screen's edges and middle and to the other groups (the guides show where). What Hyperspace and the mods add shows as a
 * thin frame inside the group it moves with. The bar at the top is the title and three buttons, nothing to read: Reset
 * (every group where Wide puts it), Cancel, Done (keeps the places). Escape and Back cancel. Frame coordinates throughout.
 */
object HudArranger {
    private const val BAR_W = 440
    private const val BAR_H = 78
    private const val BUTTON_W = 128
    private const val BUTTON_H = 34

    private val VEIL = Colour(0f, 0f, 0f, 0.45f)
    private val FRAME = Colour(1f, 0.78f, 0.25f, 1f)
    private val FILL = Colour(1f, 0.78f, 0.25f, 0.14f)
    private val HELD = Colour(0.45f, 0.9f, 1f, 1f)
    private val HELD_FILL = Colour(0.45f, 0.9f, 1f, 0.2f)
    private val CLASH = Colour(1f, 0.32f, 0.27f, 1f)
    private val CLASH_FILL = Colour(1f, 0.32f, 0.27f, 0.2f)
    private val GUIDE = Colour(0.45f, 0.9f, 1f, 0.8f)
    private val MEMBER = Colour(0.75f, 0.95f, 0.55f, 0.95f)
    private val PANEL = Colour(0.05f, 0.07f, 0.09f, 0.94f)
    private val PANEL_LINE = Colour(0.62f, 0.68f, 0.71f, 1f)
    private val BUTTON = Colour(0.2f, 0.26f, 0.3f, 1f)
    private val BUTTON_PRIMARY = Colour(0.94f, 0.75f, 0.24f, 1f)
    private val BUTTON_PRESSED = Colour(0.45f, 0.9f, 1f, 1f)
    private val TEXT = Colour(0.92f, 0.96f, 0.9f, 1f)
    private val DARK_TEXT = Colour(0.08f, 0.08f, 0.08f, 1f)

    /** The game was paused by the arranger (it is given back as it was on closing). */
    private var pausedHere = false
    private var wasPaused = false

    /** The button a pointer pressed (0 Reset, 1 Cancel, 2 Done), -1 none. */
    private var pressed = -1
    private var draggingPointer = false

    /** The bar's rectangle, frame coordinates. */
    fun bar(): IntArray {
        val w = HudLayout.frameW
        return intArrayOf((w - BAR_W) / 2, HudLayout.safeTop + 74, BAR_W, BAR_H)
    }

    /** Button [i]'s rectangle (0 Reset, 1 Cancel, 2 Done). */
    fun button(i: Int): IntArray {
        val b = bar()
        val gap = (BAR_W - 3 * BUTTON_W) / 4
        return intArrayOf(b[0] + gap + i * (BUTTON_W + gap), b[1] + BAR_H - BUTTON_H - 10, BUTTON_W, BUTTON_H)
    }

    private fun inside(r: IntArray, x: Int, y: Int) = x >= r[0] && x < r[0] + r[2] && y >= r[1] && y < r[1] + r[3]

    private fun buttonAt(x: Int, y: Int): Int = (0..2).firstOrNull { inside(button(it), x, y) } ?: -1

    /** A finger ([TouchRouter] actions) or the mouse's left button, frame coordinates. */
    fun touch(action: Int, x: Int, y: Int) {
        val editor = HudLayout.editor
        when (action) {
            TouchRouter.DOWN -> {
                pressed = buttonAt(x, y)
                draggingPointer = pressed < 0 && !inside(bar(), x, y) && editor.down(x, y)
            }
            TouchRouter.MOVE -> {
                if (draggingPointer) editor.move(x, y)
                else if (pressed >= 0 && buttonAt(x, y) != pressed) pressed = -1
            }
            TouchRouter.UP -> {
                if (draggingPointer) editor.up()
                draggingPointer = false
                val was = pressed
                pressed = -1
                if (was >= 0 && buttonAt(x, y) == was) when (was) {
                    0 -> editor.reset()
                    1 -> editor.cancel()
                    else -> editor.done()
                }
            }
            else -> {
                if (draggingPointer) editor.up()
                draggingPointer = false
                pressed = -1
            }
        }
    }

    /** The mouse (the website): [type] 0 move, 1 press, 2 release of the left button. */
    fun mouse(type: Int, x: Int, y: Int) = touch(when (type) {
        1 -> TouchRouter.DOWN
        2 -> TouchRouter.UP
        else -> TouchRouter.MOVE
    }, x, y)

    /** Escape or Back: the places as they were. */
    fun cancel() {
        HudLayout.editor.cancel()
        pressed = -1
        draggingPointer = false
    }

    /** Holds the game while arranging and gives the pause back after; once per frame from the flight screen. */
    fun frame(game: InGameState) {
        val open = HudLayout.editor.isOpen
        if (open && !pausedHere) {
            pausedHere = true
            wasPaused = game.isPlayerPaused
            game.setPlayerPaused(true)
        } else if (!open && pausedHere) {
            pausedHere = false
            pressed = -1
            draggingPointer = false
            if (!wasPaused) game.setPlayerPaused(false)
        }
    }

    /** Over everything of the flight screen but the tooltip, frame coordinates (no transform). */
    fun draw(game: InGameState, g: Graphics) {
        val editor = HudLayout.editor
        if (!editor.isOpen) return
        val text = words(game, game.translator.language)
        val title = NativeFonts.font(game::getFont, 62)
        val small = NativeFonts.font(game::getFont, 12)
        g.pushTransform()
        g.colour = VEIL
        g.fillRect(0f, 0f, HudLayout.frameW.f, HudLayout.frameH.f)
        val clash = editor.overlapping()
        for (group in HudLayout.groups()) {
            val r = HudLayout.placed(group)
            val held = editor.dragging == group
            val line = when {
                held -> HELD
                group in clash -> CLASH
                else -> FRAME
            }
            g.colour = when {
                held -> HELD_FILL
                group in clash -> CLASH_FILL
                else -> FILL
            }
            g.fillRect(r[0].f, r[1].f, r[2].f, r[3].f)
            g.colour = line
            g.drawRect(r[0].f, r[1].f, r[2] - 1f, r[3] - 1f)
            g.drawRect(r[0] + 1f, r[1] + 1f, r[2] - 3f, r[3] - 3f)
            val name = text.group(group)
            val w = small.measure(name) + 12
            g.colour = line
            // the name tag at the group's top left, kept on the screen when the group is narrower than its name
            val tagX = minOf(r[0] + 2, HudLayout.frameW - w - 2).coerceAtLeast(0)
            g.fillRect(tagX.f, r[1] + 2f, w.f, 18f)
            small.print(tagX + 6f, r[1] + 5f, name, DARK_TEXT)
        }
        // what Hyperspace and the mods add, each inside the group it moves with: a thin frame (the group's name says whose it is)
        val shown = HudLayout.groups().toSet()
        for (m in HudLayout.members) {
            if (m.group !in shown) continue
            val r = HudLayout.placedMember(m)
            g.colour = MEMBER
            g.drawRect(r[0].f, r[1].f, r[2] - 1f, r[3] - 1f)
        }
        g.colour = GUIDE
        for (x in editor.guidesX) g.fillRect(x - 0.5f, 0f, 1f, HudLayout.frameH.f)
        for (y in editor.guidesY) g.fillRect(0f, y - 0.5f, HudLayout.frameW.f, 1f)

        val b = bar()
        g.colour = PANEL
        g.fillRect(b[0].f, b[1].f, b[2].f, b[3].f)
        g.colour = PANEL_LINE
        g.drawRect(b[0].f, b[1].f, b[2] - 1f, b[3] - 1f)
        title.printCenter(b[0] + b[2] / 2f, b[1] + 8f, text.title, TEXT)
        for (i in 0..2) {
            val r = button(i)
            g.colour = when {
                pressed == i -> BUTTON_PRESSED
                i == 2 -> BUTTON_PRIMARY
                else -> BUTTON
            }
            g.fillRect(r[0].f, r[1].f, r[2].f, r[3].f)
            g.colour = PANEL_LINE
            g.drawRect(r[0].f, r[1].f, r[2] - 1f, r[3] - 1f)
            val label = when (i) { 0 -> text.reset; 1 -> text.cancel; else -> text.done }
            title.printButtonLabel(r[0], r[1], r[2], r[3], label, if (i == 2 || pressed == i) DARK_TEXT else TEXT)
        }
        g.popTransform()
    }

    /** The characters of [text] the language's fonts 62 (title, buttons) and 12 (names) have no glyph for. */
    fun missingGlyphs(game: InGameState, text: HudLayoutText): Set<Char> {
        val big = NativeFonts.font(game::getFont, 62).font
        val small = NativeFonts.font(game::getFont, 12).font
        val out = LinkedHashSet<Char>()
        for (s in listOf(text.title, text.reset, text.cancel, text.done)) for (c in s) if (c != ' ' && !big.supportsCharacter(c)) out += c
        for (s in HudLayout.Group.entries.map(text::group)) for (c in s) if (c != ' ' && !small.supportsCharacter(c)) out += c
        return out
    }

    private var wordsFor: String? = null
    private var wordsCache: HudLayoutText? = null

    /** [language]'s words, or the English ones when its fonts lack a glyph of them (checked once per language). */
    fun words(game: InGameState, language: String): HudLayoutText {
        if (wordsFor == language) wordsCache?.let { return it }
        val own = HudLayoutText.forLanguage(language)
        val use = if (missingGlyphs(game, own).isEmpty()) own else HudLayoutText.forLanguage("en")
        wordsFor = language
        wordsCache = use
        return use
    }

}

/**
 * The arranger's words in the game's ten languages (the launcher and the website are in English): its title, its three
 * buttons and the groups' names. The game's own text files have nothing for this setting, so they are ours;
 * Translator's language picks them.
 */
class HudLayoutText(
    val title: String, val reset: String, val cancel: String, val done: String,
    private val groups: List<String>,
) {
    /** A group's name: status, crew, systems, enemy, options, pause, subsystems (HudLayout.Group order). */
    fun group(g: HudLayout.Group): String = groups[g.ordinal]

    companion object {
        val ALL: Map<String, HudLayoutText> = mapOf(
            "en" to HudLayoutText("ARRANGE THE CONTROLS", "RESET", "CANCEL", "DONE",
                listOf("Ship status", "Crew", "Systems", "Enemy", "Options", "Pause", "Subsystems")),
            "de" to HudLayoutText("STEUERUNG ANORDNEN", "ZURÜCKSETZEN", "ABBRECHEN", "FERTIG",
                listOf("Schiffsstatus", "Crew", "Systeme", "Gegner", "Optionen", "Pause", "Subsysteme")),
            "es" to HudLayoutText("ORGANIZAR LOS CONTROLES", "RESTABLECER", "CANCELAR", "LISTO",
                listOf("Estado de la nave", "Tripulación", "Sistemas", "Enemigo", "Opciones", "Pausa", "Subsistemas")),
            "fr" to HudLayoutText("DISPOSER LES COMMANDES", "RÉINITIALISER", "ANNULER", "TERMINÉ",
                listOf("État du vaisseau", "Équipage", "Systèmes", "Ennemi", "Options", "Pause", "Sous-systèmes")),
            "it" to HudLayoutText("DISPONI I COMANDI", "RIPRISTINA", "ANNULLA", "FATTO",
                listOf("Stato della nave", "Equipaggio", "Sistemi", "Nemico", "Opzioni", "Pausa", "Sottosistemi")),
            "pl" to HudLayoutText("ROZMIEŚĆ STEROWANIE", "RESETUJ", "ANULUJ", "GOTOWE",
                listOf("Stan statku", "Załoga", "Systemy", "Wróg", "Opcje", "Pauza", "Podsystemy")),
            "pt" to HudLayoutText("ORGANIZAR OS CONTROLES", "REDEFINIR", "CANCELAR", "CONCLUÍDO",
                listOf("Estado da nave", "Tripulação", "Sistemas", "Inimigo", "Opções", "Pausa", "Subsistemas")),
            "ru" to HudLayoutText("РАССТАНОВКА ЭЛЕМЕНТОВ", "СБРОС", "ОТМЕНА", "ГОТОВО",
                listOf("Состояние корабля", "Экипаж", "Системы", "Противник", "Настройки", "Пауза", "Подсистемы")),
            "ja" to HudLayoutText("操作パネルの配置", "リセット", "キャンセル", "完了",
                listOf("船の状態", "クルー", "システム", "敵", "オプション", "ポーズ", "サブシステム")),
            "zh-Hans" to HudLayoutText("布置操作界面", "重置", "取消", "完成",
                listOf("飞船状态", "船员", "系统", "敌舰", "选项", "暂停", "子系统")),
        )

        @JvmStatic
        fun forLanguage(language: String): HudLayoutText = ALL[language] ?: ALL[language.substringBefore('-')] ?: ALL.getValue("en")
    }
}
