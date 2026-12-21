package app.pliko.ui.game

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import app.pliko.ui.components.PlikoIconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.focusable
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.pliko.R
import app.pliko.ui.LocalNavigator
import app.pliko.ui.intro.LogoBlue
import app.pliko.ui.theme.CategoryColors
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/*
 * "Plikowa inwazja": Pliko's hidden mini game (20 taps on the home logo).
 * Rows of file and folder icons march across the screen; the Pliko logo becomes a ship that
 * shoots them down. Everything is drawn on one Canvas and runs on the frame clock.
 */

private enum class Kind(val color: Color, val points: Int) {
    FOLDER(LogoBlue, 40), IMAGE(CategoryColors.photos, 30), VIDEO(CategoryColors.videos, 25), MUSIC(CategoryColors.audio, 20), DOC(CategoryColors.apk, 10)
}

private class Enemy(val kind: Kind, val col: Float, val row: Int) { var alive = true; var hitFlash = 0f }

/** Every 10th level: one big bug that soaks up many hits, sweeps sideways and fires fans of shots. */
private class Boss(var x: Float, var y: Float, val maxHp: Int) {
    var hp = maxHp
    var dir = 1f
    var fireTimer = 1.6f
    var flash = 0f
    var t = 0f
}
private class Shot(var x: Float, var y: Float, val vy: Float, val enemy: Boolean, val spin: Float = Random.nextFloat() * 360f, val vx: Float = 0f)

/** Power-ups dropped by shot-down icons (and the boss). */
private enum class PowerKind(val color: Color, val label: String) {
    TRIPLE(Color(0xFF4DA3FF), "3"),
    RAPID(Color(0xFFFFC93C), "R"),
    SHIELD(Color(0xFF3DDBB4), "S"),
    LIFE(Color(0xFFFF5C8A), "+"),
}
private class PowerUp(val kind: PowerKind, var x: Float, var y: Float)
private class Spark(var x: Float, var y: Float, var vx: Float, var vy: Float, var life: Float, val color: Color, val size: Float)
private class Star(val x: Float, var y: Float, val speed: Float, val size: Float, val alpha: Float)
private class Floater(val x: Float, var y: Float, val text: String, var life: Float)

/** For UI tests: the level a new game starts at. */
object GameDebug { @Volatile var startLevel = 1 }

private enum class Phase { READY, PLAYING, LEVEL_CLEAR, GAME_OVER }

private const val COLS = 7
private const val ROWS = 5

/** All game state in plain fields; [tick] advances it, the Canvas just draws it. */
private class Game(private val sounds: GameSounds) {
    var w = 0f; var h = 0f
    var unit = 0f
    var phase = Phase.READY
    var phaseTime = 0f
    var level = 1
    var score = 0
    var lives = 3
    var shipX = 0.5f
    var targetX = 0.5f
    var firing = false
    var fireCooldown = 0f
    var invulnerable = 0f
    var shake = 0f
    var time = 0f

    val enemies = ArrayList<Enemy>()
    var boss: Boss? = null
    /** Icons in this wave (grows by one every level). */
    var waveSize = ROWS * COLS
    var cols = COLS
    var gridX = 0f; var gridY = 0f; var dir = 1f
    var stepTimer = 0f; var stepFlip = false; var bob = 0f
    val shots = ArrayList<Shot>()
    val sparks = ArrayList<Spark>()
    val floaters = ArrayList<Floater>()
    val stars = ArrayList<Star>()
    var bonusX = -1f; var bonusDir = 1f; var bonusTimer = 12f
    val powerUps = ArrayList<PowerUp>()
    /** Seconds left for each timed power-up. */
    var tripleTime = 0f
    var rapidTime = 0f
    var shieldTime = 0f

    val cellW get() = if (cols <= COLS) unit * 1.15f else ((w - unit * 0.8f) / cols).coerceAtMost(unit * 1.15f)
    val cellH get() = unit * 1.1f
    val shipY get() = h - unit * 1.6f

    fun resize(width: Float, height: Float) {
        if (width == w && height == h) return
        w = width; h = height
        unit = (w / (COLS + 4)).coerceAtMost(h / 13f)
        if (stars.isEmpty()) repeat(70) {
            val layer = it % 3
            stars += Star(Random.nextFloat() * w, Random.nextFloat() * h, 18f + layer * 30f, 1f + layer, 0.3f + layer * 0.25f)
        }
        if (enemies.isEmpty()) newWave()
    }

    /** Each level is 0.7 % faster than the one before. */
    val levelSpeed: Float get() = Math.pow(1.007, (level - 1).toDouble()).toFloat()

    fun newWave() {
        enemies.clear(); shots.clear(); powerUps.clear()
        boss = null
        if (level % 10 == 0) {
            // Boss level: just the bug.
            boss = Boss(w / 2f, unit * 4.4f, 40 + level * 2)
            waveSize = 0
            sounds.play(GameSounds.Fx.BONUS, 0.9f, 0.6f)
            return
        }
        // One more icon every level; extra rows fill up, and very big waves get an extra column.
        waveSize = ROWS * COLS + (level - 1)
        cols = (COLS + (waveSize - 1) / (COLS * 8)).coerceAtMost(10)
        val kinds = listOf(Kind.FOLDER, Kind.IMAGE, Kind.VIDEO, Kind.MUSIC, Kind.DOC)
        var left = waveSize
        var r = 0
        while (left > 0) {
            val n = minOf(cols, left)
            // A partial last row sits in the middle.
            val offset = (cols - n) / 2f
            for (c in 0 until n) enemies += Enemy(kinds[r % kinds.size], offset + c, r)
            left -= n
            r++
        }
        gridX = (w - cols * cellW) / 2f
        gridY = unit * 2.2f + (level - 1).coerceAtMost(4) * unit * 0.3f
        dir = 1f
    }

    fun start() {
        level = GameDebug.startLevel; score = 0; lives = 3; shipX = 0.5f; targetX = 0.5f
        tripleTime = 0f; rapidTime = 0f; shieldTime = 0f
        newWave(); sparks.clear(); floaters.clear()
        phase = Phase.PLAYING; phaseTime = 0f; invulnerable = 1.5f
        sounds.play(GameSounds.Fx.START)
    }

    private fun aliveCount() = enemies.count { it.alive }

    fun tick(dt: Float) {
        time += dt; phaseTime += dt
        bob += dt
        shake = (shake - dt * 2.5f).coerceAtLeast(0f)
        stars.forEach { s -> s.y += s.speed * dt * (if (phase == Phase.LEVEL_CLEAR) 6f else 1f); if (s.y > h) s.y -= h }
        sparks.forEach { p -> p.x += p.vx * dt; p.y += p.vy * dt; p.vy += 260f * dt; p.life -= dt }
        sparks.removeAll { it.life <= 0f }
        floaters.forEach { f -> f.y -= 40f * dt; f.life -= dt }
        floaters.removeAll { it.life <= 0f }
        enemies.forEach { e -> e.hitFlash = (e.hitFlash - dt * 4f).coerceAtLeast(0f) }

        when (phase) {
            Phase.READY, Phase.GAME_OVER -> return
            Phase.LEVEL_CLEAR -> {
                if (phaseTime > 2.2f) { level++; newWave(); phase = Phase.PLAYING; phaseTime = 0f; invulnerable = 1f }
                moveShip(dt)
                return
            }
            Phase.PLAYING -> Unit
        }

        moveShip(dt)
        invulnerable = (invulnerable - dt).coerceAtLeast(0f)

        // Ship fire.
        fireCooldown -= dt
        tripleTime = (tripleTime - dt).coerceAtLeast(0f)
        rapidTime = (rapidTime - dt).coerceAtLeast(0f)
        shieldTime = (shieldTime - dt).coerceAtLeast(0f)
        val maxShots = (if (rapidTime > 0f) 6 else 3) * (if (tripleTime > 0f) 3 else 1)
        if (firing && fireCooldown <= 0f && shots.count { !it.enemy } < maxShots) {
            shots += Shot(shipX * w, shipY - unit * 0.6f, -h * 1.1f, enemy = false)
            if (tripleTime > 0f) {
                shots += Shot(shipX * w - unit * 0.25f, shipY - unit * 0.5f, -h * 1.05f, enemy = false, vx = -h * 0.18f)
                shots += Shot(shipX * w + unit * 0.25f, shipY - unit * 0.5f, -h * 1.05f, enemy = false, vx = h * 0.18f)
            }
            fireCooldown = if (rapidTime > 0f) 0.12f else 0.26f
            sounds.play(GameSounds.Fx.SHOOT, 0.6f, 0.95f + Random.nextFloat() * 0.1f)
        }

        // Formation march: a calm start that speeds up gently as icons fall and with each level.
        val alive = aliveCount()
        val cleared = if (waveSize > 0) (waveSize - alive).toFloat() / waveSize else 0f
        val speed = unit * 0.55f * levelSpeed * (1f + cleared * cleared * 1.6f)
        gridX += dir * speed * dt
        val living = enemies.filter { it.alive }
        if (living.isNotEmpty()) {
            val minC = living.minOf { it.col }; val maxC = living.maxOf { it.col }
            val left = gridX + minC * cellW; val right = gridX + (maxC + 1) * cellW
            if ((dir > 0 && right > w - unit * 0.3f) || (dir < 0 && left < unit * 0.3f)) {
                dir = -dir; gridY += unit * 0.22f
            }
            stepTimer -= dt
            if (stepTimer <= 0f) {
                stepTimer = (0.7f - cleared * 0.4f - (level - 1) * 0.03f).coerceAtLeast(0.2f)
                stepFlip = !stepFlip
                sounds.play(if (stepFlip) GameSounds.Fx.STEP_A else GameSounds.Fx.STEP_B, 0.45f)
            }
            // Enemy fire from the lowest icon of a random column.
            val rate = 0.35f * levelSpeed
            if (Random.nextFloat() < rate * dt) {
                val col = living.map { it.col }.distinct().random()
                living.filter { it.col == col }.maxByOrNull { it.row }?.let { e ->
                    val (ex, ey) = enemyPos(e)
                    shots += Shot(ex, ey + cellH * 0.3f, h * 0.3f * levelSpeed, enemy = true)
                }
            }
            // Reaching the ship's row ends the game.
            if (living.any { enemyPos(it).second > shipY - unit * 0.8f }) { lives = 0; loseLife() }
        }

        boss?.let { tickBoss(it, dt) }

        // Bonus: a zip archive crossing the top now and then.
        if (bonusX < 0f) {
            bonusTimer -= dt
            if (bonusTimer <= 0f) { bonusDir = if (Random.nextBoolean()) 1f else -1f; bonusX = if (bonusDir > 0) 0.001f else w - 0.001f; sounds.play(GameSounds.Fx.BONUS, 0.5f) }
        } else {
            bonusX += bonusDir * unit * 2.6f * dt
            if (bonusX <= 0f || bonusX >= w) { bonusX = -1f; bonusTimer = 14f + Random.nextFloat() * 10f }
        }

        // Falling power-ups: catch them with the ship.
        powerUps.forEach { it.y += unit * 2.2f * dt }
        powerUps.removeAll { p ->
            val caught = abs(p.x - shipX * w) < unit * 0.7f && abs(p.y - shipY) < unit * 0.6f
            if (caught) collect(p)
            caught || p.y > h + unit
        }

        // Shots.
        shots.forEach { it.y += it.vy * dt; it.x += it.vx * dt }
        val hitShots = HashSet<Shot>()
        for (s in shots) {
            if (s.enemy) {
                if (invulnerable <= 0f && abs(s.x - shipX * w) < unit * 0.55f && abs(s.y - shipY) < unit * 0.45f) {
                    hitShots += s
                    if (shieldTime > 0f) {
                        // The shield takes the hit instead of the ship.
                        shieldTime = 0f; invulnerable = 1f; shake = 0.5f
                        burst(shipX * w, shipY, PowerKind.SHIELD.color, 30)
                        sounds.play(GameSounds.Fx.HIT, 0.8f, 0.6f)
                    } else {
                        burst(shipX * w, shipY, LogoBlue, 26); loseLife()
                    }
                }
            } else {
                enemies.firstOrNull { e -> e.alive && enemyHit(e, s.x, s.y) }?.let { e ->
                    e.alive = false; hitShots += s
                    val (ex, ey) = enemyPos(e)
                    burst(ex, ey, e.kind.color, 18)
                    val pts = e.kind.points * level
                    score += pts
                    floaters += Floater(ex, ey, "+$pts", 0.8f)
                    sounds.play(GameSounds.Fx.HIT, 0.7f, 0.9f + Random.nextFloat() * 0.25f)
                    maybeDrop(ex, ey)
                }
                val b = boss
                if (b != null && b.hp > 0 && s !in hitShots && bossHit(b, s.x, s.y)) {
                    hitShots += s
                    b.hp--; b.flash = 1f
                    burst(s.x, s.y, Color(0xFF7BE36B), 6)
                    score += 5 * level
                    sounds.play(GameSounds.Fx.HIT, 0.5f, 0.7f + Random.nextFloat() * 0.2f)
                    if (b.hp <= 0) {
                        val pts = 100 * level
                        score += pts
                        floaters += Floater(b.x, b.y, "+$pts", 1.6f)
                        burst(b.x, b.y, Color(0xFF7BE36B), 90); burst(b.x, b.y, Color(0xFFFF4D5E), 60)
                        shake = 1f
                        sounds.play(GameSounds.Fx.GAME_OVER, 0.8f, 1.6f)
                        // The boss always leaves a gift behind.
                        powerUps += PowerUp(PowerKind.LIFE, b.x, b.y)
                        powerUps += PowerUp(listOf(PowerKind.TRIPLE, PowerKind.RAPID, PowerKind.SHIELD).random(), b.x + unit, b.y)
                    }
                }
                if (bonusX >= 0f && abs(s.x - bonusX) < unit * 0.6f && abs(s.y - unit * 1.2f) < unit * 0.45f) {
                    hitShots += s; burst(bonusX, unit * 1.2f, CategoryColors.archives, 30)
                    val pts = 150 * level
                    score += pts; floaters += Floater(bonusX, unit * 1.2f, "+$pts", 1.2f)
                    // The zip archive always unpacks a power-up.
                    powerUps += PowerUp(listOf(PowerKind.TRIPLE, PowerKind.RAPID, PowerKind.SHIELD).random(), bonusX, unit * 1.2f)
                    bonusX = -1f; bonusTimer = 16f
                    sounds.play(GameSounds.Fx.BONUS, 0.8f, 1.3f)
                }
            }
        }
        shots.removeAll { it in hitShots || it.y < -unit || it.y > h + unit }

        if (aliveCount() == 0 && (boss?.hp ?: 0) <= 0 && phase == Phase.PLAYING) {
            phase = Phase.LEVEL_CLEAR; phaseTime = 0f; shots.clear()
            sounds.play(GameSounds.Fx.LEVEL)
        }
    }

    /** About one icon in twelve drops a power-up; an extra life is rarer. */
    private fun maybeDrop(x: Float, y: Float) {
        if (Random.nextFloat() > 0.085f) return
        val kind = when (Random.nextInt(10)) {
            0 -> PowerKind.LIFE
            in 1..3 -> PowerKind.TRIPLE
            in 4..6 -> PowerKind.RAPID
            else -> PowerKind.SHIELD
        }
        powerUps += PowerUp(kind, x, y)
    }

    private fun collect(p: PowerUp) {
        when (p.kind) {
            PowerKind.TRIPLE -> tripleTime = 10f
            PowerKind.RAPID -> rapidTime = 10f
            PowerKind.SHIELD -> shieldTime = 12f
            PowerKind.LIFE -> lives = (lives + 1).coerceAtMost(5)
        }
        burst(p.x, p.y, p.kind.color, 22)
        floaters += Floater(p.x, p.y - unit * 0.4f, when (p.kind) {
            PowerKind.TRIPLE -> "×3"
            PowerKind.RAPID -> "TURBO"
            PowerKind.SHIELD -> "TARCZA"
            PowerKind.LIFE -> "+1 ♥"
        }, 1.1f)
        sounds.play(GameSounds.Fx.BONUS, 0.8f, 1.5f)
    }

    private fun moveShip(dt: Float) {
        val margin = unit * 0.6f / w
        targetX = targetX.coerceIn(margin, 1f - margin)
        shipX += (targetX - shipX) * (1f - kotlin.math.exp(-14f * dt))
    }

    private fun loseLife() {
        lives--
        shake = 1f
        invulnerable = 2f
        sounds.play(GameSounds.Fx.PLAYER_HIT)
        if (lives <= 0) {
            lives = 0
            phase = Phase.GAME_OVER; phaseTime = 0f
            burst(shipX * w, shipY, LogoBlue, 60)
            sounds.play(GameSounds.Fx.GAME_OVER)
        }
    }

    fun enemyPos(e: Enemy): Pair<Float, Float> {
        val wobble = sin(bob * 4f + e.col * 0.7f + e.row) * unit * 0.06f
        return (gridX + (e.col + 0.5f) * cellW) to (gridY + (e.row + 0.5f) * cellH + wobble)
    }

    private fun tickBoss(b: Boss, dt: Float) {
        if (b.hp <= 0) return
        b.t += dt
        b.flash = (b.flash - dt * 5f).coerceAtLeast(0f)
        // Sweeps sideways, a little faster as it gets hurt, and slowly creeps down to the middle.
        val hurt = 1f - b.hp.toFloat() / b.maxHp
        b.x += b.dir * unit * 1.5f * levelSpeed * (1f + hurt * 0.8f) * dt
        if (b.x > w - unit * 1.8f) { b.x = w - unit * 1.8f; b.dir = -1f }
        if (b.x < unit * 1.8f) { b.x = unit * 1.8f; b.dir = 1f }
        b.y = (b.y + unit * 0.06f * dt).coerceAtMost(h * 0.42f)
        b.fireTimer -= dt
        if (b.fireTimer <= 0f) {
            b.fireTimer = (1.5f - hurt * 0.6f) / levelSpeed
            val n = if (hurt > 0.5f) 5 else 3
            repeat(n) { i ->
                val spread = (i - (n - 1) / 2f) * unit * 0.55f
                shots += Shot(b.x + spread, b.y + unit * 0.9f, h * 0.32f * levelSpeed, enemy = true)
            }
            sounds.play(GameSounds.Fx.STEP_A, 0.6f, 0.6f)
        }
    }

    fun bossHit(b: Boss, x: Float, y: Float): Boolean {
        val dx = (x - b.x) / (unit * 1.6f)
        val dy = (y - b.y) / (unit * 1.1f)
        return dx * dx + dy * dy <= 1f
    }

    private fun enemyHit(e: Enemy, x: Float, y: Float): Boolean {
        val (ex, ey) = enemyPos(e)
        return abs(x - ex) < unit * 0.45f && abs(y - ey) < unit * 0.42f
    }

    private fun burst(x: Float, y: Float, color: Color, n: Int) {
        repeat(n) {
            val a = Random.nextFloat() * 2f * PI.toFloat()
            val v = unit * (1.2f + Random.nextFloat() * 3.5f)
            sparks += Spark(x, y, cos(a) * v, sin(a) * v - unit, 0.5f + Random.nextFloat() * 0.6f, if (it % 4 == 0) Color.White else color, unit * (0.05f + Random.nextFloat() * 0.08f))
        }
    }
}

private const val FOLDER_PATH = "M22,34a6,6 0,0 1,6 -6h14l6,6h20a6,6 0,0 1,6 6v24a6,6 0,0 1,-6 6H28a6,6 0,0 1,-6 -6z"

private fun bestScore(context: Context) = context.getSharedPreferences("game", Context.MODE_PRIVATE).getInt("best", 0)
private fun saveBest(context: Context, v: Int) = context.getSharedPreferences("game", Context.MODE_PRIVATE).edit().putInt("best", v).apply()

@Composable
fun FileInvadersScreen() {
    val context = LocalContext.current
    val navigator = LocalNavigator.current
    val sounds = remember { GameSounds(context.applicationContext) }
    DisposableEffect(Unit) { onDispose { sounds.close() } }
    val game = remember { Game(sounds) }
    var frame by remember { mutableLongStateOf(0L) }
    var muted by remember { mutableStateOf(false) }
    var best by remember { mutableIntStateOf(bestScore(context)) }
    val folder = remember { PathParser().parsePathString(FOLDER_PATH).toPath() }
    BackHandler { navigator.pop() }

    // HUD values are separate states that change only when the game value changes,
    // so the screen recomposes rarely; the Canvas alone redraws every frame.
    var hudScore by remember { mutableIntStateOf(0) }
    var hudLevel by remember { mutableIntStateOf(1) }
    var hudLives by remember { mutableIntStateOf(3) }
    var hudPhase by remember { mutableStateOf(Phase.READY) }
    var showGameOver by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        var last = 0L
        while (true) {
            // An endless animation: the frame clock knows it never settles (tests treat it as idle).
            androidx.compose.animation.core.withInfiniteAnimationFrameNanos { now ->
                val dt = if (last == 0L) 0f else ((now - last) / 1e9f).coerceAtMost(0.05f)
                last = now
                game.tick(dt)
                if (game.phase == Phase.GAME_OVER && game.score > best) { best = game.score; saveBest(context, best) }
                if (hudScore != game.score) hudScore = game.score
                if (hudLevel != game.level) hudLevel = game.level
                if (hudLives != game.lives) hudLives = game.lives
                if (hudPhase != game.phase) hudPhase = game.phase
                val over = game.phase == Phase.GAME_OVER && game.phaseTime > 0.8f
                if (showGameOver != over) showGameOver = over
                frame = now
            }
        }
    }
    fun startGame() {
        game.start()
        hudScore = game.score; hudLevel = game.level; hudLives = game.lives; hudPhase = game.phase; showGameOver = false
    }

    // Remote / keyboard: Left and Right steer (holding repeats), OK fires while held.
    val gameFocus = remember { androidx.compose.ui.focus.FocusRequester() }
    LaunchedEffect(hudPhase) {
        if (hudPhase == Phase.PLAYING) {
            kotlinx.coroutines.delay(80)
            runCatching { gameFocus.requestFocus() }
        }
    }
    Box(
        Modifier.fillMaxSize().background(Color(0xFF060B1A)).testTag("game_screen")
            .onPreviewKeyEvent { e ->
                val playing = game.phase == Phase.PLAYING || game.phase == Phase.LEVEL_CLEAR
                if (!playing) return@onPreviewKeyEvent false
                val down = e.type == KeyEventType.KeyDown
                when (e.key) {
                    Key.DirectionLeft -> { if (down) game.targetX = (game.targetX - 0.045f).coerceIn(0f, 1f); true }
                    Key.DirectionRight -> { if (down) game.targetX = (game.targetX + 0.045f).coerceIn(0f, 1f); true }
                    Key.DirectionCenter, Key.Enter, Key.NumPadEnter, Key.Spacebar -> { game.firing = down; true }
                    else -> false
                }
            }
            .focusRequester(gameFocus)
            .focusable(),
    ) {
        Canvas(
            Modifier.fillMaxSize().pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    if (game.phase == Phase.PLAYING || game.phase == Phase.LEVEL_CLEAR) {
                        game.targetX = down.position.x / size.width
                        game.firing = true
                        do {
                            val ev = awaitPointerEvent()
                            ev.changes.firstOrNull()?.let { c -> game.targetX = c.position.x / size.width; c.consume() }
                        } while (ev.changes.any { it.pressed })
                        game.firing = false
                    }
                }
            },
        ) {
            frame // redraw every frame
            game.resize(size.width, size.height)
            val shakeX = if (game.shake > 0f) sin(game.time * 90f) * game.unit * 0.15f * game.shake else 0f
            translate(shakeX, 0f) { drawGame(game, folder) }
        }

        // HUD
        Row(
            Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PlikoIconButton(onClick = { navigator.pop() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back), tint = Color.White) }
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.game_score, hudScore), color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                Text(stringResource(R.string.game_level_best, hudLevel, best), color = Color.White.copy(alpha = 0.6f), fontSize = 12.sp)
            }
            repeat(hudLives) {
                Canvas(Modifier.padding(horizontal = 2.dp).size(18.dp)) { drawShip(this, size.width / 2f, size.height / 2f, size.width / 1.4f, folder, flame = 0f) }
            }
            PlikoIconButton(onClick = { muted = !muted; sounds.muted = muted }) {
                Icon(if (muted) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp, stringResource(R.string.game_sound), tint = Color.White)
            }
        }

        // Overlays
        when (hudPhase) {
            Phase.READY -> Overlay(stringResource(R.string.game_title), stringResource(R.string.game_how), stringResource(R.string.game_start)) { startGame() }
            Phase.GAME_OVER -> if (showGameOver) Overlay(
                stringResource(R.string.game_over), stringResource(R.string.game_final, hudScore), stringResource(R.string.game_again),
            ) { startGame() }
            Phase.LEVEL_CLEAR -> Text(
                stringResource(R.string.game_level_clear, hudLevel + 1),
                color = Color.White, fontSize = 28.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.align(Alignment.Center),
            )
            Phase.PLAYING -> Unit
        }
    }
}

@Composable
private fun Overlay(title: String, text: String, button: String, onClick: () -> Unit) {
    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.45f)), contentAlignment = Alignment.Center) {
        Column(
            Modifier.padding(32.dp).background(Color(0xFF111A33), RoundedCornerShape(24.dp)).padding(28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Text(title, color = Color.White, fontSize = 28.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(10.dp))
            Text(text, color = Color.White.copy(alpha = 0.75f), fontSize = 15.sp)
            Spacer(Modifier.height(22.dp))
            Button(
                onClick = onClick,
                colors = ButtonDefaults.buttonColors(containerColor = LogoBlue, contentColor = Color.White),
                modifier = Modifier.navigationBarsPadding().testTag("game_button").focusRequester(app.pliko.ui.tv.rememberInitialFocus()),
            ) { Text(button, fontSize = 16.sp) }
        }
    }
}

// ---------------------------------------------------------------------- drawing

private fun DrawScope.drawGame(g: Game, folder: Path) {
    // Starfield (three layers, parallax).
    g.stars.forEach { s -> drawCircle(Color.White.copy(alpha = s.alpha), s.size, Offset(s.x, s.y)) }

    // Formation.
    val squash = if (g.stepFlip) 0.94f else 1f
    g.enemies.forEach { e ->
        if (!e.alive) return@forEach
        val (x, y) = g.enemyPos(e)
        drawIcon(e.kind, x, y, g.unit * 0.8f, squash, g.time, folder)
    }

    g.boss?.takeIf { it.hp > 0 }?.let { drawBug(it, g.unit) }

    // Bonus archive.
    if (g.bonusX >= 0f) {
        val y = g.unit * 1.2f
        drawCircle(Brush.radialGradient(listOf(CategoryColors.archives.copy(alpha = 0.5f), Color.Transparent), Offset(g.bonusX, y), g.unit), g.unit, Offset(g.bonusX, y))
        rotate(sin(g.time * 6f) * 10f, Offset(g.bonusX, y)) { drawZip(g.bonusX, y, g.unit * 0.8f) }
    }

    // Shots.
    g.shots.forEach { s ->
        if (s.enemy) {
            rotate(s.spin + g.time * 400f, Offset(s.x, s.y)) {
                drawRect(Color(0xFFFF4D5E), Offset(s.x - g.unit * 0.09f, s.y - g.unit * 0.09f), Size(g.unit * 0.18f, g.unit * 0.18f))
            }
        } else {
            drawLine(
                Brush.verticalGradient(listOf(Color.White, LogoBlue.copy(alpha = 0f)), s.y - g.unit * 0.1f, s.y + g.unit * 0.6f),
                Offset(s.x, s.y), Offset(s.x, s.y + g.unit * 0.6f), strokeWidth = g.unit * 0.12f, cap = StrokeCap.Round,
            )
            drawCircle(Color.White, g.unit * 0.08f, Offset(s.x, s.y))
        }
    }

    // Power-ups: glowing capsules with a letter, gently swinging.
    g.powerUps.forEach { p ->
        val c = Offset(p.x, p.y)
        drawCircle(Brush.radialGradient(listOf(p.kind.color.copy(alpha = 0.55f), Color.Transparent), c, g.unit * 0.8f), g.unit * 0.8f, c)
        rotate(sin(g.time * 5f + p.x) * 14f, c) {
            drawRoundRect(p.kind.color, Offset(p.x - g.unit * 0.32f, p.y - g.unit * 0.24f), Size(g.unit * 0.64f, g.unit * 0.48f), CornerRadius(g.unit * 0.24f))
            drawRoundRect(Color.White.copy(alpha = 0.35f), Offset(p.x - g.unit * 0.26f, p.y - g.unit * 0.2f), Size(g.unit * 0.52f, g.unit * 0.14f), CornerRadius(g.unit * 0.07f))
            drawContext.canvas.nativeCanvas.drawText(
                p.kind.label, p.x, p.y + g.unit * 0.13f,
                android.graphics.Paint().apply {
                    color = android.graphics.Color.WHITE; textSize = g.unit * 0.36f
                    textAlign = android.graphics.Paint.Align.CENTER; isFakeBoldText = true; isAntiAlias = true
                },
            )
        }
    }

    // Ship (blinks while invulnerable).
    if (g.phase != Phase.GAME_OVER && (g.invulnerable <= 0f || (g.time * 12f).toInt() % 2 == 0)) {
        val tilt = (g.targetX - g.shipX) * 60f
        rotate(tilt.coerceIn(-14f, 14f), Offset(g.shipX * g.w, g.shipY)) {
            drawShip(this, g.shipX * g.w, g.shipY, g.unit, folder, flame = 0.6f + 0.4f * sin(g.time * 40f))
        }
        // Shield bubble (flickers in its last two seconds).
        if (g.shieldTime > 0f && (g.shieldTime > 2f || (g.time * 10f).toInt() % 2 == 0)) {
            val c = Offset(g.shipX * g.w, g.shipY)
            val pulse = 1f + 0.05f * sin(g.time * 8f)
            drawCircle(PowerKind.SHIELD.color.copy(alpha = 0.18f), g.unit * 0.85f * pulse, c)
            drawCircle(PowerKind.SHIELD.color.copy(alpha = 0.8f), g.unit * 0.85f * pulse, c, style = androidx.compose.ui.graphics.drawscope.Stroke(g.unit * 0.06f))
        }
    }

    // Active power-ups: small bars along the bottom edge.
    var slot = 0
    listOf(PowerKind.TRIPLE to g.tripleTime / 10f, PowerKind.RAPID to g.rapidTime / 10f, PowerKind.SHIELD to g.shieldTime / 12f).forEach { (k, f) ->
        if (f <= 0f) return@forEach
        val left = g.unit * 0.4f + slot * g.unit * 1.5f
        val top = g.h - g.unit * 0.45f
        drawRoundRect(Color.White.copy(alpha = 0.15f), Offset(left, top), Size(g.unit * 1.3f, g.unit * 0.14f), CornerRadius(g.unit * 0.07f))
        drawRoundRect(k.color, Offset(left, top), Size(g.unit * 1.3f * f.coerceIn(0f, 1f), g.unit * 0.14f), CornerRadius(g.unit * 0.07f))
        slot++
    }

    // Sparks and score pop-ups.
    g.sparks.forEach { p -> drawCircle(p.color.copy(alpha = (p.life * 1.6f).coerceIn(0f, 1f)), p.size, Offset(p.x, p.y)) }
    g.floaters.forEach { f ->
        drawContext.canvas.nativeCanvas.drawText(
            f.text, f.x, f.y,
            android.graphics.Paint().apply {
                color = android.graphics.Color.argb((f.life.coerceIn(0f, 1f) * 255).toInt(), 255, 255, 255)
                textSize = g.unit * 0.35f; textAlign = android.graphics.Paint.Align.CENTER; isFakeBoldText = true; isAntiAlias = true
            },
        )
    }
}

/** Two walking frames of the pixel-art boss bug (legs swap every few steps). */
private val BUG_FRAMES = listOf(
    listOf(
        "....R.......R....",
        ".....D.....D.....",
        "......D...D......",
        ".....DDDDDDD.....",
        "....DEKDDDEKD....",
        "....DDDDDDDDD....",
        "D..GGGGGDGGGGG..D",
        ".DGGLLGGDGGGGGGD.",
        "..GLLGGGDGGGSSG..",
        "DDGGGSSGDGGGSSGDD",
        "..GGGSSGDGGGGGG..",
        ".DGGGGGGDGGSSGGD.",
        "D..GGGGGDGGSSG..D",
        ".....GGGDGGG.....",
    ),
    listOf(
        "...R.........R...",
        ".....D.....D.....",
        "......D...D......",
        ".....DDDDDDD.....",
        "....DEKDDDEKD....",
        "....DDDDDDDDD....",
        ".D.GGGGGDGGGGG.D.",
        "D.GGLLGGDGGGGGG.D",
        "..GLLGGGDGGGSSG..",
        "..GGGSSGDGGGSSG..",
        "DDGGGSSGDGGGGGGDD",
        "..GGGGGGDGGSSGG..",
        ".D.GGGGGDGGSSG.D.",
        "D....GGGDGGG....D",
    ),
)

/** The boss: a big pixel-art bug that walks in two frames, blinks its eyes and flashes white when hit. */
private fun DrawScope.drawBug(b: Boss, unit: Float) {
    val frame = BUG_FRAMES[((b.t * 6f).toInt()) % 2]
    val px = unit * 0.25f
    val cols = frame[0].length
    val left = (b.x - cols * px / 2f).let { kotlin.math.floor(it / px) * px }
    val top = b.y - frame.size * px / 2f - px * 2f
    val flash = b.flash * 0.75f
    val eyeOn = (b.t % 2.4f) < 2.25f // a quick blink now and then
    fun c(base: Color) = lerp(base, Color.White, flash)
    val palette = mapOf(
        'G' to c(Color(0xFF3FBF4A)), 'L' to c(Color(0xFF9BF08C)), 'D' to c(Color(0xFF1E6B2A)),
        'S' to c(Color(0xFF2A8A35)), 'R' to c(Color(0xFFFF4D5E)),
        'E' to if (eyeOn) Color(0xFFFFE066) else c(Color(0xFF1E6B2A)), 'K' to if (eyeOn) Color.Black else c(Color(0xFF1E6B2A)),
    )
    // Soft shadow glow behind the sprite.
    drawCircle(Brush.radialGradient(listOf(Color(0xFF3FBF4A).copy(alpha = 0.25f), Color.Transparent), Offset(b.x, b.y), unit * 2.6f), unit * 2.6f, Offset(b.x, b.y))
    frame.forEachIndexed { r, row ->
        row.forEachIndexed { col, ch ->
            val color = palette[ch] ?: return@forEachIndexed
            // Pixels overlap by a hair so no seams show between them.
            drawRect(color, Offset(left + col * px, top + r * px), Size(px + 0.6f, px + 0.6f))
        }
    }
    // Health bar, chunky like the sprite.
    val barW = unit * 3f
    val barTop = top - px * 2.2f
    val segments = 20
    val filled = kotlin.math.ceil(segments * b.hp.toFloat() / b.maxHp).toInt()
    val segW = barW / segments
    for (k in 0 until segments) {
        drawRect(
            if (k < filled) Color(0xFFFF4D5E) else Color.White.copy(alpha = 0.18f),
            Offset(b.x - barW / 2 + k * segW, barTop), Size(segW - px * 0.25f, px * 0.8f),
        )
    }
}

/** The Pliko logo as a ship: the folder body, the node "cockpit" and engine flames. */
private fun drawShip(scope: DrawScope, x: Float, y: Float, unit: Float, folder: Path, flame: Float) = with(scope) {
    if (flame > 0f) {
        listOf(-0.22f, 0.22f).forEach { dx ->
            val fx = x + dx * unit
            drawLine(
                Brush.verticalGradient(listOf(Color(0xFFFFD36B), Color(0xFFFF6B3D).copy(alpha = 0f)), y + unit * 0.3f, y + unit * (0.5f + 0.4f * flame)),
                Offset(fx, y + unit * 0.3f), Offset(fx, y + unit * (0.45f + 0.35f * flame)), strokeWidth = unit * 0.16f, cap = StrokeCap.Round,
            )
        }
    }
    // Wings.
    val wing = Path().apply {
        moveTo(x - unit * 0.7f, y + unit * 0.3f); lineTo(x - unit * 0.25f, y - unit * 0.05f); lineTo(x - unit * 0.25f, y + unit * 0.3f); close()
        moveTo(x + unit * 0.7f, y + unit * 0.3f); lineTo(x + unit * 0.25f, y - unit * 0.05f); lineTo(x + unit * 0.25f, y + unit * 0.3f); close()
    }
    drawPath(wing, Color(0xFF9CC7FF))
    val s = unit * 0.9f / 60f
    translate(x - 48f * s, y - 50f * s) {
        scale(s, s, pivot = Offset.Zero) {
            drawPath(folder, LogoBlue)
            val c = Offset(48f, 50f)
            listOf(Offset(34f, 60f), Offset(62f, 60f), Offset(62f, 42f)).forEach { n ->
                drawLine(Color.White, c, n, strokeWidth = 2.5f, cap = StrokeCap.Round); drawCircle(Color.White, 3.5f, n)
            }
            drawCircle(Color.White, 5f, c)
        }
    }
}

private fun DrawScope.drawIcon(kind: Kind, x: Float, y: Float, size: Float, squash: Float, time: Float, folder: Path) {
    val glow = 0.18f + 0.08f * sin(time * 3f + x)
    drawCircle(Brush.radialGradient(listOf(kind.color.copy(alpha = glow), Color.Transparent), Offset(x, y), size * 0.9f), size * 0.9f, Offset(x, y))
    scale(1f, squash, pivot = Offset(x, y + size / 2f)) {
        if (kind == Kind.FOLDER) {
            val s = size / 60f
            translate(x - 48f * s, y - 48f * s) { scale(s, s, pivot = Offset.Zero) { drawPath(folder, kind.color) } }
            return@scale
        }
        // File page with a folded corner.
        val w = size * 0.72f; val h = size * 0.9f
        val l = x - w / 2f; val t = y - h / 2f; val fold = w * 0.3f
        val page = Path().apply {
            moveTo(l, t + h * 0.1f); quadraticTo(l, t, l + w * 0.1f, t); lineTo(l + w - fold, t); lineTo(l + w, t + fold)
            lineTo(l + w, t + h - h * 0.1f); quadraticTo(l + w, t + h, l + w - w * 0.1f, t + h); lineTo(l + w * 0.1f, t + h)
            quadraticTo(l, t + h, l, t + h - h * 0.1f); close()
        }
        drawPath(page, kind.color)
        drawPath(Path().apply { moveTo(l + w - fold, t); lineTo(l + w - fold, t + fold); lineTo(l + w, t + fold); close() }, Color.White.copy(alpha = 0.45f))
        val cx = x; val cy = y + h * 0.08f; val r = w * 0.22f
        when (kind) {
            Kind.IMAGE -> {
                drawCircle(Color.White, r * 0.35f, Offset(cx + r * 0.6f, cy - r * 0.6f))
                drawPath(Path().apply { moveTo(cx - r * 1.3f, cy + r); lineTo(cx - r * 0.3f, cy - r * 0.2f); lineTo(cx + r * 0.4f, cy + r * 0.5f); lineTo(cx + r * 0.8f, cy + r * 0.1f); lineTo(cx + r * 1.3f, cy + r); close() }, Color.White)
            }
            Kind.VIDEO -> drawPath(Path().apply { moveTo(cx - r * 0.6f, cy - r); lineTo(cx + r, cy); lineTo(cx - r * 0.6f, cy + r); close() }, Color.White)
            Kind.MUSIC -> {
                drawCircle(Color.White, r * 0.45f, Offset(cx - r * 0.35f, cy + r * 0.6f))
                drawLine(Color.White, Offset(cx + r * 0.08f, cy + r * 0.6f), Offset(cx + r * 0.08f, cy - r), strokeWidth = r * 0.25f)
                drawLine(Color.White, Offset(cx + r * 0.08f, cy - r), Offset(cx + r * 0.8f, cy - r * 0.6f), strokeWidth = r * 0.25f, cap = StrokeCap.Round)
            }
            else -> repeat(3) { i ->
                val yy = cy - r * 0.8f + i * r * 0.8f
                drawLine(Color.White, Offset(cx - r, yy), Offset(cx + r * (if (i == 2) 0.3f else 1f), yy), strokeWidth = r * 0.22f, cap = StrokeCap.Round)
            }
        }
    }
}

private fun DrawScope.drawZip(x: Float, y: Float, size: Float) {
    val w = size * 0.8f; val h = size * 0.9f
    drawRoundRect(CategoryColors.archives, Offset(x - w / 2f, y - h / 2f), Size(w, h), CornerRadius(w * 0.15f))
    repeat(4) { i ->
        val yy = y - h / 2f + h * (0.15f + i * 0.14f)
        drawRect(Color.White.copy(alpha = 0.85f), Offset(x - w * (if (i % 2 == 0) 0.12f else 0f), yy), Size(w * 0.12f, h * 0.08f))
    }
    drawRoundRect(Color.White, Offset(x - w * 0.12f, y + h * 0.12f), Size(w * 0.24f, h * 0.2f), CornerRadius(w * 0.04f))
}
